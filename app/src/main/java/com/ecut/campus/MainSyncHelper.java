package com.ecut.campus;

import android.content.Context;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

/** 主页标题排版与后台静默同步协调器（从 MainActivity 拆出）。 */
final class MainSyncHelper {

    private MainSyncHelper() {}

    /** 刻度标题：小字「第」+ 巨大等宽周数 + 「周」。 */
    static CharSequence gaugeWeekTitle(Context ctx, int week) {
        String num = week < 10 ? "0" + week : String.valueOf(week);
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append("第 ");
        int a = sb.length();
        sb.append(num);
        int b = sb.length();
        sb.append(" 周");
        float d = ctx.getResources().getDisplayMetrics().scaledDensity;
        sb.setSpan(new AbsoluteSizeSpan(Math.round(13 * d)), 0, a, 0);
        sb.setSpan(new ForegroundColorSpan(G.MUTE), 0, a, 0);
        sb.setSpan(new AbsoluteSizeSpan(Math.round(46 * d)), a, b, 0);
        sb.setSpan(new TypefaceSpan("monospace"), a, b, 0);
        sb.setSpan(new StyleSpan(Typeface.BOLD), a, b, 0);
        sb.setSpan(new AbsoluteSizeSpan(Math.round(13 * d)), b, sb.length(), 0);
        sb.setSpan(new ForegroundColorSpan(G.MUTE), b, sb.length(), 0);
        sb.setSpan(new TypefaceSpan("monospace"), b, sb.length(), 0);
        return sb;
    }

    /** 展示上次成功同步课表的具体时间（沿用空教室页时间表达），登录失效时优先提示重新登录。 */
    static String staleHint(Context ctx) {
        if (Prefs.sessionExpired(ctx)) {
            String hint = com.ecut.campus.data.SessionNotice.subtitleHint(
                    com.ecut.campus.data.SessionNotice.of(true, SdjtuCredentials.isSaved(ctx),
                            SdjtuAutoLogin.isPaused(ctx), false));
            if (!hint.isEmpty()) return hint;
        }
        long at = Prefs.timetableSyncedAt(ctx);
        if (at <= 0) return "";
        String formatted = com.ecut.campus.data.SyncTimeFormat.format(at, System.currentTimeMillis());
        return formatted.isEmpty() ? "" : "  ·  上次同步 " + formatted;
    }

    static void startSilentSync(MainActivity a, CampusSyncClient.Kind kind) {
        startSilentSync(a, kind, true);
    }

    static void startAutoLogin(MainActivity a) {
        if (a.activeSync != null && a.activeSync.isRunning()) {
            GaugeNotice.show(a, "正在同步，请稍候");
            return;
        }
        a.cancelPrewarmSync();
        if (!SdjtuCredentials.isSaved(a)) {
            SdjtuCredentialsDialog.show(a, () -> {
                a.refreshSettingsTab();
                if (SdjtuCredentials.isSaved(a)) {
                    startAutoLogin(a);
                }
            });
            return;
        }
        SdjtuAutoLogin.clearPause(a);
        a.autoLoginBusy = true;
        a.refreshSettingsTab();
        GaugeNotice.show(a, "正在自动登录…");
        a.activeSync = CampusSyncClient.startLazy(a,
                () -> (a.isFinishing() || a.isDestroyed()) ? null : a.newWebViewForSync(),
                CampusSyncClient.Kind.LOGIN,
                new CampusSyncClient.Callback() {
                    @Override
                    public void onSuccess(int count) {
                        a.activeSync = null;
                        a.autoLoginBusy = false;
                        SdjtuAutoLogin.resetManualFailures(a);
                        a.refreshSettingsTab();
                        a.refreshTimetableTab();
                        GaugeNotice.show(a, "自动登录完成，已连接教务系统");
                    }

                    @Override
                    public void onLoginRequired(String message) {
                        a.activeSync = null;
                        a.autoLoginBusy = false;
                        a.refreshSettingsTab();
                        a.refreshTimetableTab();
                        if (a.isFinishing() || a.isDestroyed()) return;
                        com.ecut.campus.data.AutoLoginDecision.Outcome out =
                                com.ecut.campus.data.AutoLoginDecision.decide(
                                        message, SdjtuAutoLogin.consecutiveManualFailures(a));
                        switch (out.action) {
                            case SHOW_WRONG_CREDENTIALS_DIALOG:
                                SdjtuAutoLogin.resetManualFailures(a);
                                GaugeDialog.info(a, "AUTO LOGIN · 校验失败", "账号或密码错误",
                                        "统一门户提示账号或密码错误，已暂停自动登录，避免多次重试触发验证码或锁号。",
                                        "修改账号密码", () -> SdjtuCredentialsDialog.show(a, () -> {
                                            a.refreshSettingsTab();
                                            if (SdjtuCredentials.isSaved(a)) {
                                                startAutoLogin(a);
                                            }
                                        }),
                                        "取消",
                                        "手动登录", () -> WebShellActivity.openManualPortalDirect(a));
                                return;
                            case SHOW_LOCKED_DIALOG:
                                SdjtuAutoLogin.resetManualFailures(a);
                                GaugeDialog.info(a, "AUTO LOGIN · 账号受限", "账号已受限",
                                        "学校统一门户提示账号已锁定或密码尝试次数过多，已暂停自动登录。请稍后再试或前往统一门户核对。",
                                        "前往验证", () -> WebShellActivity.openManualPortalDirect(a),
                                        "取消",
                                        "修改账号密码", () -> SdjtuCredentialsDialog.show(a, a::refreshSettingsTab));
                                return;
                            case TOAST_RETRY_ONCE:
                                SdjtuAutoLogin.setConsecutiveManualFailures(a, out.nextConsecutiveManualFailures);
                                GaugeNotice.showLong(a, com.ecut.campus.data.AutoLoginDecision.firstFailureToast(out.reason));
                                return;
                            case SHOW_VERIFY_DIALOG:
                            default:
                                SdjtuAutoLogin.resetManualFailures(a);
                                boolean isCaptcha = out.reason == com.ecut.campus.data.AutoLoginDecision.Reason.CAPTCHA;
                                String title = isCaptcha ? "统一门户需要验证码" : "需要前往统一门户验证";
                                String body = isCaptcha
                                        ? "统一门户当前需要输入图形验证码（通常因多次密码错误触发），自动登录暂不可用。\n\n请先前往统一门户手动输入正确密码与验证码登录一次以解除验证码限制；若本机保存的密码有误，请同步更新。"
                                        : "连续两次自动登录均未完成，请前往统一门户完成手动验证并进入「教务系统」，或核对本机保存的账号密码。";
                                GaugeDialog.info(a, "AUTO LOGIN · 手动验证", title, body,
                                        "前往验证", () -> WebShellActivity.openManualPortalDirect(a),
                                        "取消",
                                        "修改账号密码", () -> SdjtuCredentialsDialog.show(a, () -> {
                                            a.refreshSettingsTab();
                                            if (SdjtuCredentials.isSaved(a)) {
                                                startAutoLogin(a);
                                            }
                                        }));
                                return;
                        }
                    }

                    @Override
                    public void onFailure(String message) {
                        a.activeSync = null;
                        a.autoLoginBusy = false;
                        a.refreshSettingsTab();
                        a.refreshTimetableTab();
                        DiagLog.failDialog(a, "自动登录未成功", message);
                    }

                    @Override
                    public void onSuperseded() {
                        a.activeSync = null;
                        a.autoLoginBusy = false;
                        a.refreshSettingsTab();
                        a.refreshTimetableTab();
                    }
                });
    }

    static void startSilentSync(MainActivity a, CampusSyncClient.Kind kind, boolean allowLoginRedirect) {
        if (a.activeSync != null && a.activeSync.isRunning()) {
            GaugeNotice.show(a, "正在同步，请稍候");
            return;
        }
        a.cancelPrewarmSync();
        int requestCode = kind == CampusSyncClient.Kind.TIMETABLE
                ? WebShellActivity.REQ_SDJTU_TIMETABLE : WebShellActivity.REQ_SDJTU_GRADES;
        if (allowLoginRedirect && WebShellActivity.needsManualLoginFirst(a)) {
            WebShellActivity.startManualLoginForSync(a, requestCode, kind.label, null);
            return;
        }
        boolean autoLogin = !Prefs.hasPortalSession(a) || Prefs.sessionExpired(a);
        GaugeNotice.show(a, autoLogin
                        ? "正在自动登录并同步" + kind.label + "…"
                        : "正在同步" + kind.label + "…");
        a.activeSync = CampusSyncClient.startLazy(a,
                () -> (a.isFinishing() || a.isDestroyed()) ? null : a.newWebViewForSync(), kind,
                new CampusSyncClient.Callback() {
                    @Override
                    public void onSuccess(int count) {
                        a.activeSync = null;
                        a.refreshTimetableSyncButton();
                        a.refreshTimetableTab();
                        a.refreshSettingsTab();
                        if (kind == CampusSyncClient.Kind.TIMETABLE) {
                            CalendarSyncManager.syncIfEnabledAsync(a);
                        }
                        String diff = kind == CampusSyncClient.Kind.TIMETABLE
                                ? CampusSyncClient.lastTimetableDiff : "";
                        CampusSyncClient.lastTimetableDiff = "";
                        if (diff != null && !diff.isEmpty()) {
                            new AlertDialog.Builder(a)
                                    .setTitle("课表有变化")
                                    .setMessage(diff)
                                    .setPositiveButton("知道了", null)
                                    .show();
                        } else {
                            GaugeNotice.show(a, kind.label + "已更新：" + count + " 门");
                        }
                    }

                    @Override
                    public void onLoginRequired(String message) {
                        a.activeSync = null;
                        a.refreshTimetableSyncButton();
                        a.refreshSettingsTab();
                        if (a.isFinishing() || a.isDestroyed()) return;
                        if (SdjtuAutoLogin.isWrongCredentialsMessage(message)) {
                            GaugeDialog.info(a, "AUTO LOGIN · 校验失败", "账号或密码错误",
                                    "统一门户提示账号或密码错误，已暂停自动登录，避免多次重试触发验证码或锁号。修改后将自动重试同步" + kind.label + "。",
                                    "修改账号密码", () -> SdjtuCredentialsDialog.show(a, () -> {
                                        a.refreshSettingsTab();
                                        if (SdjtuCredentials.isSaved(a)) {
                                            startSilentSync(a, kind, allowLoginRedirect);
                                        }
                                    }),
                                    "取消",
                                    "手动登录", () -> WebShellActivity.launchManualLoginForSync(
                                            a, requestCode, kind.label, null));
                            return;
                        }
                        if (SdjtuAutoLogin.isLockedMessage(message) || SdjtuAutoLogin.isCaptchaMessage(message)) {
                            boolean isCaptcha = SdjtuAutoLogin.isCaptchaMessage(message);
                            GaugeDialog.info(a,
                                    isCaptcha ? "AUTO LOGIN · 需验证码" : "AUTO LOGIN · 账号受限",
                                    isCaptcha ? "统一门户需要验证码" : "账号已受限",
                                    isCaptcha
                                            ? "统一门户当前需要输入图形验证码（通常因多次密码错误触发），请先手动登录完成一次验证，完成后将自动继续同步" + kind.label + "。"
                                            : "学校统一门户提示账号已锁定或尝试次数过多，请稍后或前往统一门户核对。",
                                    "前往验证", () -> WebShellActivity.launchManualLoginForSync(
                                            a, requestCode, kind.label, null),
                                    "取消",
                                    "修改账号密码", () -> SdjtuCredentialsDialog.show(a, a::refreshSettingsTab));
                            return;
                        }
                        if (allowLoginRedirect) {
                            WebShellActivity.startManualLoginForSync(a, requestCode, kind.label, message);
                        } else {
                            WebShellActivity.offerSdjtuLogin(a, kind, message);
                        }
                    }

                    @Override
                    public void onFailure(String message) {
                        a.activeSync = null;
                        a.refreshTimetableSyncButton();
                        a.refreshSettingsTab();
                        a.refreshTimetableTab();
                        DiagLog.failDialog(a, kind.label + "没同步成功", message);
                    }

                    @Override
                    public void onSuperseded() {
                        a.activeSync = null;
                        a.refreshTimetableSyncButton();
                        a.refreshSettingsTab();
                        a.refreshTimetableTab();
                    }
                });
        a.refreshTimetableSyncButton();
    }
}
