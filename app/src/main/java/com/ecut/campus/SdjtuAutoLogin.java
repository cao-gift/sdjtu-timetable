package com.ecut.campus;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.webkit.WebView;

import java.util.function.BooleanSupplier;

/** 交院统一认证 CAS 自动提交状态机与单次重试保护，供后台同步与门户页共用。 */
final class SdjtuAutoLogin {
    interface Callback {
        void waitMore(long delayMs);
        void manual(String message);
        void busy(String message);
        default void onSubmitted() {}
    }

    static final String WRONG_CREDENTIALS_MESSAGE =
            "统一门户提示账号或密码错误，已暂停自动登录，请重新核对并保存账号密码";
    static final String LOCKED_MESSAGE =
            "学校统一门户提示账号受限或密码尝试次数过多，已暂停自动登录，请稍后或打开统一门户核对";
    static final String CAPTCHA_MESSAGE =
            "学校统一门户出现图形验证码，暂时无法自动登录，请打开统一门户手动登录完成一次验证";

    static final String REASON_WRONG_CREDENTIALS = "wrong_credentials";
    static final String REASON_LOCKED = "locked";
    static final String REASON_CAPTCHA = "captcha";
    static final String REASON_MANUAL = "manual";

    static boolean isWrongCredentialsMessage(String message) {
        return com.ecut.campus.data.AutoLoginDecision.classify(message)
                == com.ecut.campus.data.AutoLoginDecision.Reason.WRONG_CREDENTIALS;
    }

    static boolean isLockedMessage(String message) {
        return com.ecut.campus.data.AutoLoginDecision.classify(message)
                == com.ecut.campus.data.AutoLoginDecision.Reason.LOCKED;
    }

    static boolean isCaptchaMessage(String message) {
        return com.ecut.campus.data.AutoLoginDecision.classify(message)
                == com.ecut.campus.data.AutoLoginDecision.Reason.CAPTCHA;
    }

    private static final String PAUSED_GENERATION = "pausedGeneration";
    private static final String PAUSED_REASON = "pausedReason";
    private static final String MANUAL_FAIL_COUNT = "manualFailCount";
    // All WebView callbacks run on the main thread.
    private static SdjtuAutoLogin signingIn;

    private final Context context;
    private final long generation;
    private final SharedPreferences attempts;
    private final boolean pausedWhenStarted;
    private boolean attempted;
    private boolean explicitPause;
    private boolean stopped;
    private boolean formScriptInstalled;
    private boolean preloadingAccount;
    private boolean preloadAttempted;
    private SdjtuCredentials.Account preloadedAccount;
    private long submittedAt;
    private long readySince;
    private long manualSince;
    private long busySince;

    SdjtuAutoLogin(Context context) {
        this.context = context.getApplicationContext();
        this.generation = SdjtuCredentials.generation(this.context);
        this.attempts = this.context.getSharedPreferences("sdjtu_login_state", Context.MODE_PRIVATE);
        this.pausedWhenStarted = attempts.getLong(PAUSED_GENERATION, -1) == generation;
    }

    static boolean isPaused(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences("sdjtu_login_state", Context.MODE_PRIVATE)
                .getLong(PAUSED_GENERATION, -1) == SdjtuCredentials.generation(context);
    }

    static boolean canAttempt(Context context) {
        return SdjtuCredentials.isSaved(context) && !isPaused(context);
    }

    static void clearPause(Context context) {
        context.getApplicationContext()
                .getSharedPreferences("sdjtu_login_state", Context.MODE_PRIVATE)
                .edit().remove(PAUSED_GENERATION).remove(PAUSED_REASON).apply();
    }

    static String pauseReason(Context context) {
        if (!isPaused(context)) return "";
        return context.getApplicationContext()
                .getSharedPreferences("sdjtu_login_state", Context.MODE_PRIVATE)
                .getString(PAUSED_REASON, REASON_MANUAL);
    }

    static int consecutiveManualFailures(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences("sdjtu_login_state", Context.MODE_PRIVATE)
                .getInt(MANUAL_FAIL_COUNT, 0);
    }

    static void setConsecutiveManualFailures(Context context, int count) {
        context.getApplicationContext()
                .getSharedPreferences("sdjtu_login_state", Context.MODE_PRIVATE)
                .edit().putInt(MANUAL_FAIL_COUNT, Math.max(0, count)).apply();
    }

    static void resetManualFailures(Context context) {
        setConsecutiveManualFailures(context, 0);
    }

    void resetPage() {
        readySince = 0;
        manualSince = 0;
        busySince = 0;
        formScriptInstalled = false;
    }

    boolean credentialsChanged() {
        boolean changed = SdjtuCredentials.isUpdating() || generation != SdjtuCredentials.generation(context);
        if (changed) preloadedAccount = null;
        return changed;
    }

    boolean attempted() {
        return attempted;
    }

    /** 进入 CAS 登录页时在后台提前完成 Keystore 解密，避免表单就绪时阻塞主线程。 */
    private void preloadAccountAsync() {
        if (stopped || attempted || preloadAttempted || preloadingAccount || preloadedAccount != null) return;
        preloadAttempted = true;
        preloadingAccount = true;
        long expectedGen = generation;
        Bg.run(() -> {
            SdjtuCredentials.Account acc = SdjtuCredentials.load(context);
            Bg.main(() -> {
                preloadingAccount = false;
                if (!stopped && !attempted && !SdjtuCredentials.isUpdating()
                        && expectedGen == SdjtuCredentials.generation(context)) {
                    preloadedAccount = acc;
                }
            });
        });
    }

    void inspectAndSubmit(WebView web, long pageSince, BooleanSupplier stillSamePage, Callback cb) {
        long now = SystemClock.elapsedRealtime();
        if (!attempted) {
            if (signingIn != null && signingIn != this) {
                if (busySince == 0) busySince = now;
                if (now - busySince < 6_000) {
                    cb.waitMore(150);
                } else {
                    cb.busy("另一项同步正在登录统一门户，请稍后再同步");
                }
                return;
            }
            busySince = 0;
            if (!SdjtuCredentials.isSaved(context)) {
                cb.manual("请登录山东交通学院统一门户，或在设置中保存门户账号密码");
                return;
            }
            if (attempts.getLong(PAUSED_GENERATION, -1) == generation) {
                cb.manual("自动登录已暂停，请手动登录统一门户，或在设置中更新账号密码");
                return;
            }
            preloadAccountAsync();
        }
        boolean installed = formScriptInstalled;
        SdjtuLoginForm.inspect(web, installed, state -> {
            if (!stillSamePage.getAsBoolean()) return;
            formScriptInstalled = true;
            onForm(web, state, pageSince, stillSamePage, cb);
        });
    }

    private void onForm(WebView web, String state, long pageSince, BooleanSupplier stillSamePage, Callback cb) {
        long now = SystemClock.elapsedRealtime();
        if (SdjtuLoginForm.LOCKED.equals(state)) {
            pause(REASON_LOCKED);
            cb.manual(LOCKED_MESSAGE);
            return;
        }
        if (SdjtuLoginForm.WRONG_CREDENTIALS.equals(state)) {
            if (!attempted) {
                if (manualSince == 0) manualSince = now;
                if (now - manualSince < 450 && now - pageSince < 2_500) {
                    cb.waitMore(80);
                    return;
                }
            }
            pause(REASON_WRONG_CREDENTIALS);
            cb.manual(WRONG_CREDENTIALS_MESSAGE);
            return;
        }
        if (SdjtuLoginForm.CAPTCHA.equals(state) || SdjtuLoginForm.MANUAL.equals(state)) {
            // 无论提交前（Angular 水合）还是提交后（锐捷 CAS 错误提示可能晚于验证码或容器 100-400ms 渲染），
            // 都保留短暂确认窗口，避免把紧随其后的「密码错误 / 锁号」误判为普通手动验证。
            if (manualSince == 0) manualSince = now;
            long confirmWindow = attempted ? 500 : 900;
            long maxPageWait = attempted ? 4_000 : 4_000;
            if (now - manualSince < confirmWindow && now - pageSince < maxPageWait) {
                cb.waitMore(80);
                return;
            }
            if (SdjtuLoginForm.CAPTCHA.equals(state)) {
                pause(REASON_CAPTCHA);
                cb.manual(CAPTCHA_MESSAGE);
            } else {
                pause(REASON_MANUAL);
                cb.manual("学校要求手动验证或核对账号密码，请打开统一门户继续");
            }
            return;
        }
        manualSince = 0;
        if (attempted) {
            if (now - submittedAt < 18_000) cb.waitMore(100);
            else {
                pause();
                cb.manual("登录后仍停留在认证页面，请打开统一门户完成验证或更新保存的密码");
            }
            return;
        }
        if (!SdjtuLoginForm.READY.equals(state)) {
            readySince = 0;
            if (now - pageSince < 18_000) cb.waitMore(60);
            else cb.manual("认证页面未显示可用的账号密码表单，请打开统一门户继续");
            return;
        }
        if (readySince == 0) {
            readySince = now;
            cb.waitMore(30);
            return;
        }
        if (now - readySince < 25) {
            cb.waitMore(30 - (now - readySince));
            return;
        }
        if (signingIn != null && signingIn != this) {
            if (busySince == 0) busySince = now;
            if (now - busySince < 6_000) {
                cb.waitMore(150);
            } else {
                cb.busy("另一项同步正在登录统一门户，请稍后再同步");
            }
            return;
        }
        if (attempts.getLong(PAUSED_GENERATION, -1) == generation) {
            cb.manual("自动登录已暂停，请手动登录统一门户，或在设置中更新账号密码");
            return;
        }
        if (preloadedAccount == null && preloadingAccount) {
            cb.waitMore(30);
            return;
        }
        SdjtuCredentials.Account account = preloadedAccount != null
                ? preloadedAccount : SdjtuCredentials.load(context);
        preloadedAccount = null;
        if (account == null) {
            cb.manual("请登录山东交通学院统一门户，或在设置中保存门户账号密码");
            return;
        }
        if (!stillSamePage.getAsBoolean()) return;
        // Record the guard before sending a password, including across abrupt process death.
        if (!attempts.edit().putLong(PAUSED_GENERATION, generation).commit()) {
            cb.manual("无法保存自动登录状态，请在统一门户中登录");
            return;
        }
        signingIn = this;
        attempted = true;
        explicitPause = false;
        submittedAt = now;
        SdjtuLoginForm.submit(web, account.username, account.password, submission -> {
            if (!stillSamePage.getAsBoolean()) return;
            if (SdjtuLoginForm.SUBMITTED.equals(submission)) {
                cb.onSubmitted();
                cb.waitMore(100);
            } else {
                pause();
                cb.manual("门户登录表单已变化，请打开统一门户完成验证");
            }
        });
    }

    void pause() {
        pause(REASON_MANUAL);
    }

    void pause(String reason) {
        explicitPause = true;
        preloadedAccount = null;
        if (SdjtuCredentials.isSaved(context)) {
            attempts.edit()
                    .putLong(PAUSED_GENERATION, generation)
                    .putString(PAUSED_REASON, reason == null || reason.isEmpty() ? REASON_MANUAL : reason)
                    .apply();
        }
    }

    void onSuccess() {
        explicitPause = false;
        preloadedAccount = null;
        SharedPreferences.Editor ed = attempts.edit().putInt(MANUAL_FAIL_COUNT, 0);
        if ((attempted || pausedWhenStarted) && (signingIn == null || signingIn == this)
                && attempts.getLong(PAUSED_GENERATION, -1) == generation) {
            ed.remove(PAUSED_GENERATION).remove(PAUSED_REASON);
        }
        ed.apply();
    }

    void stop() {
        stopped = true;
        preloadedAccount = null;
        if (signingIn == this) {
            // 用户中途退出或网络超时取消（非认证拒登）时，解除进程防重标记，避免下次自动登录被误锁。
            if (attempted && !explicitPause
                    && attempts.getLong(PAUSED_GENERATION, -1) == generation) {
                attempts.edit().remove(PAUSED_GENERATION).apply();
            }
            signingIn = null;
        }
    }
}
