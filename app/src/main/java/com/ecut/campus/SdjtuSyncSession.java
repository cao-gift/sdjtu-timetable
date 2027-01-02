package com.ecut.campus;

import android.content.Context;
import android.os.Handler;
import android.os.SystemClock;
import android.webkit.WebView;

import com.ecut.campus.data.QiangzhiGrades;
import com.ecut.campus.data.QiangzhiSource;
import com.ecut.campus.data.SdjtuPortal;
import com.ecut.campus.data.SyncTiming;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URI;
import java.util.Locale;

/** Drives an existing WebView from a saved school session or the WebVPN portal to a Qiangzhi query. */
final class SdjtuSyncSession {
    interface Listener {
        void ready();
        void fail(String message, boolean loginRequired);
        default boolean isSuperseded() { return false; }
        default void onSuperseded() {}
    }

    private final WebView web;
    private final Handler handler;
    private final Context context;
    private final Listener listener;
    private final CampusSyncClient.Kind kind;
    private final boolean directTimetableXhr;
    private final SyncTiming timing;
    private final SdjtuAutoLogin autoLogin;
    private final Runnable poll = this::inspect;
    private String portalScript;
    private String base;
    private boolean portalOpened;
    private boolean ssoOpened;
    private int ssoAttempts;
    private boolean targetAfterSso;
    private boolean stopped;
    private boolean reading;
    private boolean evaluating;
    private boolean fastAcademicProbeStarted;
    private int document;
    private long pageSince;

    SdjtuSyncSession(WebView web, Handler handler, CampusSyncClient.Kind kind,
                     boolean directTimetableXhr, SyncTiming timing, Listener listener) {
        this.web = web;
        this.handler = handler;
        this.kind = kind;
        this.directTimetableXhr = directTimetableXhr;
        this.timing = timing;
        this.listener = listener;
        context = web.getContext().getApplicationContext();
        autoLogin = new SdjtuAutoLogin(context);
    }

    private void markTiming(String stage) {
        if (timing != null) timing.mark(stage, SystemClock.elapsedRealtime());
    }

    static boolean loginPaused(Context context) {
        return SdjtuAutoLogin.isPaused(context);
    }

    void start(String cachedBase) {
        if (!current()) return;
        try {
            portalScript = SdjtuAcademicPages.read(web, "sdjtu-portal.js");
        } catch (IOException e) {
            listener.fail("无法加载学校门户适配，请重新打开应用后重试", false);
            return;
        }
        String home = SdjtuPortal.studentHome(cachedBase);
        base = SdjtuPortal.academicBase(SdjtuPortal.isSchoolUrl(home) ? home : SdjtuPortal.STUDENT_HOME);
        // 明确未登录、缺少学校 Cookie、会话已过期或用户主动点「自动登录」时直接走统一门户，省去无效跳转。
        if (kind == CampusSyncClient.Kind.LOGIN || !Prefs.hasPortalSession(context)
                || Prefs.sessionExpired(context) || !SdjtuSessionProbe.hasSchoolCookie(context)) {
            openPortal();
        } else {
            web.loadUrl(target());
        }
    }

    boolean usedAutoLogin() {
        return autoLogin.attempted();
    }

    boolean current() {
        if (stopped) return false;
        if (listener.isSuperseded()) {
            stop();
            listener.onSuperseded();
            return false;
        }
        if (autoLogin.credentialsChanged()) {
            listener.fail("保存的门户账号已更改，请重新同步", false);
            return false;
        }
        return true;
    }

    String currentBase() {
        return base;
    }

    private String target() {
        return base + (kind == CampusSyncClient.Kind.TIMETABLE ? QiangzhiSource.TIMETABLE_PATH : QiangzhiGrades.GRADES_PATH);
    }

    /** Match the real document path. The CAS service query can contain the full timetable URL. */
    static boolean targetPage(String url, CampusSyncClient.Kind kind) {
        if (!SdjtuPortal.isSchoolUrl(url) || SdjtuPortal.academicBase(url).isEmpty()) return false;
        String path = URI.create(url).getRawPath();
        return kind == CampusSyncClient.Kind.TIMETABLE
                ? path.matches(".*/jsxsd/xskb/xskb_list(?:\\.(?:do|htmlx|jsp))?/?")
                : path.matches(".*/jsxsd/kscj/cjcx_list(?:\\.(?:do|htmlx|jsp))?/?");
    }

    void pageStarted(String url) {
        if (!current()) return;
        document++;
        evaluating = false;
        autoLogin.resetPage();
        pageSince = SystemClock.elapsedRealtime();
        handler.removeCallbacks(poll);
        if (!SdjtuPortal.isSchoolUrl(url)) {
            listener.fail("同步跳转到了学校 HTTPS 入口以外的页面，请打开统一门户核对", true);
            return;
        }
        if (SdjtuLoginForm.isLoginPage(url)) {
            markTiming("cas");
        } else if (ssoOpened && ssoAttempts < 2
                && url.toLowerCase(Locale.ROOT).contains("fingerprint")) {
            // 若直跳 ACADEMIC_SSO 被 WebVPN 指纹校验拦截，允许回到门户后再重试一次 SSO。
            ssoOpened = false;
        } else if (kind == CampusSyncClient.Kind.LOGIN && ssoOpened && !fastAcademicProbeStarted) {
            String fastBase = SdjtuPortal.academicBase(url);
            if (!fastBase.isEmpty() && SdjtuPortal.isSchoolUrl(fastBase)) {
                // SSO 已 302 落地到强智教务：不等整套多 frame 页面渲染完，并行轻量校验一次即可结束登录。
                fastAcademicProbeStarted = true;
                try { android.webkit.CookieManager.getInstance().flush(); } catch (Throwable ignored) {}
                int probeDoc = document;
                SdjtuSessionProbe.probeUrlOnceAsync(url, state -> {
                    if (!current() || reading || probeDoc != document) return;
                    if (state == com.ecut.campus.data.SdjtuSessionCheck.State.ACTIVE) {
                        base = fastBase;
                        if (!base.equals(Prefs.sdjtuAcademicBase(context))) Prefs.setSdjtuAcademicBase(context, base);
                        success();
                        markTiming("acad");
                        reading = true;
                        listener.ready();
                    }
                });
            }
        }
        if (!reading) {
            schedule(50);
        }
    }

    void pageFinished(String url) {
        if (current() && !reading && url != null && url.equals(web.getUrl())) schedule(20);
    }

    private void schedule(long delay) {
        handler.removeCallbacks(poll);
        handler.postDelayed(poll, delay);
    }

    private boolean samePage(int id, String url) {
        if (!current() || id != document) return false;
        if (url.equals(web.getUrl())) return true;
        // The dashboard is a single-page app. A hash/history change can race a JS result
        // without onPageStarted (which normally resets the in-flight flag).
        evaluating = false;
        schedule(80);
        return false;
    }

    private void inspect() {
        String url = web.getUrl();
        if (!current() || reading || evaluating || !SdjtuPortal.isSchoolUrl(url)) return;
        int id = document;
        evaluating = true;
        if (SdjtuLoginForm.isLoginPage(url)) {
            markTiming("cas");
            autoLogin.inspectAndSubmit(web, pageSince, () -> samePage(id, url), new SdjtuAutoLogin.Callback() {
                @Override public void waitMore(long delayMs) {
                    evaluating = false;
                    schedule(delayMs);
                }

                @Override public void onSubmitted() {
                    markTiming("submit");
                }

                @Override public void manual(String message) {
                    evaluating = false;
                    requireLogin(message);
                }

                @Override public void busy(String message) {
                    evaluating = false;
                    listener.fail(message, false);
                }
            });
            return;
        }

        URI uri = URI.create(url);
        String path = uri.getRawPath();
        // 首次到达门户主页直接跳转 ACADEMIC_SSO；若 SSO 被退回门户主页，则启用脚本点击「教务系统」卡片兜底。
        boolean dashboard = SdjtuPortal.isDashboard(url);
        boolean navigateInJs = dashboard && ssoOpened;
        String js = "(function(){if(document.readyState==='loading'||!document.body)return {};"
                + "if(!document.__lvlvSyncPortal)document.__lvlvSyncPortal=" + portalScript
                + ";return document.__lvlvSyncPortal('portal'," + navigateInJs + ",false,null,{sync:true});})()";
        web.evaluateJavascript(js, raw -> {
            if (!samePage(id, url)) return;
            evaluating = false;
            JSONObject result;
            try {
                result = new JSONObject(WebShellActivity.unwrapJsString(raw));
            } catch (JSONException e) {
                schedule(80);
                return;
            }
            String stage = result.optString("stage");
            if ("login".equals(stage)) {
                // WebVPN fingerprint and ticket redirects can briefly look like login pages.
                long grace = path != null && path.toLowerCase(Locale.ROOT).contains("fingerprint") ? 10_000 : 1_200;
                if (SystemClock.elapsedRealtime() - pageSince < grace) schedule(100);
                else if (!portalOpened) openPortal();
                else requireLogin("门户需要你完成身份验证，请打开统一门户继续");
                return;
            }
            if ("ip_blocked".equals(stage)) {
                listener.fail(com.ecut.campus.data.PortalError.IP_BLOCKED_MESSAGE, false);
                return;
            }
            if ("error".equals(stage)) {
                if (!portalOpened && !autoLogin.attempted()) openPortal();
                else listener.fail("学校教务暂时无法提供查询，请稍后重试", false);
                return;
            }
            if (stage.isEmpty()) { schedule(80); return; }

            if (dashboard) {
                portalOpened = true;
                markTiming("dash");
                // 已登录到 WebVPN 资源主页，说明 CAS 认证已通过，立刻解除自动登录防重锁。
                autoLogin.onSuccess();
            }
            String found = SdjtuPortal.academicBase(result.optString("base"));
            if (!found.isEmpty() && SdjtuPortal.isSchoolUrl(found)) {
                base = found;
                if (!base.equals(Prefs.sdjtuAcademicBase(context))) Prefs.setSdjtuAcademicBase(context, base);
                success();
            }
            long elapsed = SystemClock.elapsedRealtime() - pageSince;
            if (targetPage(url, kind)) {
                if (found.isEmpty() && elapsed < 350) {
                    schedule(80);
                    return;
                }
                markTiming("acad");
                reading = true;
                listener.ready();
            } else if (!found.isEmpty() && SdjtuPortal.isSchoolUrl(found)) {
                if (kind == CampusSyncClient.Kind.GRADES || kind == CampusSyncClient.Kind.LOGIN
                        || (kind == CampusSyncClient.Kind.TIMETABLE && directTimetableXhr)) {
                    // 建立教务根路径与 Cookie 后即可直接同源 XHR 读取，不必再渲染目标页。
                    markTiming("acad");
                    reading = true;
                    listener.ready();
                } else if (!targetAfterSso) {
                    targetAfterSso = true;
                    web.loadUrl(target());
                }
            } else if (dashboard && !ssoOpened) {
                // 到达 WebVPN 主页且 DOM 已就绪后直达教务 SSO；若回跳门户，下轮会自动点「教务系统」卡片兜底。
                ssoOpened = true;
                ssoAttempts++;
                web.loadUrl(SdjtuPortal.ACADEMIC_SSO);
            } else if (dashboard && elapsed > 12_000) {
                requireLogin("未能从门户资源页进入教务系统，请在统一门户中打开「教务系统」");
            } else if (!dashboard && !portalOpened && !autoLogin.attempted() && elapsed > 2_500) {
                openPortal();
            } else {
                schedule(100);
            }
        });
    }

    private void openPortal() {
        portalOpened = true;
        targetAfterSso = false;
        web.loadUrl(SdjtuPortal.LOGIN);
    }

    /** Some installations serve the login/redirect page under the timetable URL with HTTP 200. */
    boolean reopenPortalForMissingTable() {
        if (!current()) return false;
        if (kind == CampusSyncClient.Kind.TIMETABLE && directTimetableXhr && !targetAfterSso
                && base != null && !base.isEmpty()) {
            // 同源 XHR 从 xsMain.jsp 未取到课表时，兜底打开一次完整 xskb_list.do 页面再抓。
            targetAfterSso = true;
            reading = false;
            web.loadUrl(target());
            return true;
        }
        if (portalOpened || autoLogin.attempted()) return false;
        reading = false;
        openPortal();
        return true;
    }

    void navigationError(String url, int status) {
        if (!current() || url == null) return;
        String currentUrl = web.getUrl();
        // 首跳断网时 web.getUrl() 可能仍为 null 或 about:blank，必须放行避免静默丢弃错误干等 65s 超时
        if (currentUrl != null && !currentUrl.isEmpty() && !"about:blank".equals(currentUrl)
                && !url.equals(currentUrl)) return;
        if (!portalOpened && !autoLogin.attempted() && !SdjtuPortal.academicBase(url).isEmpty()) {
            openPortal();
        } else if (status == 401 && SdjtuLoginForm.isLoginPage(url)) {
            // 锐捷 / Apereo CAS 密码错误时常以 HTTP 401 返回带错误文案的登录页，继续由脚本读取具体原因。
            schedule(80);
        } else if (status == 401) {
            requireLogin("门户需要重新登录，请打开统一门户继续");
        } else if (status == 403) {
            int errDoc = document;
            web.evaluateJavascript(
                    "(function(){return document.body&&document.body.innerText?document.body.innerText.slice(0,480):'';})()",
                    raw -> {
                        if (!current() || errDoc != document || reading) return;
                        String bodyText = WebShellActivity.unwrapJsString(raw);
                        if (com.ecut.campus.data.PortalError.isIpBlocked(bodyText)) {
                            listener.fail(com.ecut.campus.data.PortalError.IP_BLOCKED_MESSAGE, false);
                        } else if (!portalOpened) {
                            openPortal();
                        } else if (SdjtuPortal.ACADEMIC_SSO.equals(url)) {
                            // 直连 ACADEMIC_SSO 返回非 IP 限制的 403 时，回到门户页点击「教务系统」卡片兜底。
                            ssoOpened = true;
                            web.loadUrl(SdjtuPortal.LOGIN);
                        } else {
                            listener.fail("学校门户返回 HTTP 403，请稍后重试或打开统一门户核对", false);
                        }
                    });
        } else {
            listener.fail(status > 0 ? "学校门户返回 HTTP " + status + "，请稍后重试"
                    : "无法连接学校门户，请检查网络后重试", false);
        }
    }

    private void requireLogin(String message) {
        // 若已有更晚发起的同步成功刷新了会话，绝不允许旧请求污染登录态或触发自动登录暂停（#142）
        if (listener.isSuperseded()) {
            stop();
            listener.onSuperseded();
            return;
        }
        if (autoLogin.attempted()) autoLogin.pause();
        Prefs.setPortalSession(context, false);
        Prefs.setSessionExpired(context, true);
        listener.fail(message, true);
    }

    void success() {
        String validBase = SdjtuPortal.academicBase(base);
        if (!validBase.isEmpty() && !validBase.equals(Prefs.sdjtuAcademicBase(context))) {
            Prefs.setSdjtuAcademicBase(context, validBase);
        }
        autoLogin.onSuccess();
    }

    void stop() {
        stopped = true;
        autoLogin.stop();
        handler.removeCallbacks(poll);
    }
}
