package com.ecut.campus;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import com.ecut.campus.data.SdjtuPortal;
import com.ecut.campus.data.SdjtuWebResourceFilter;
import com.ecut.campus.data.SyncTiming;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** 在与统一门户共享 Cookie 的临时 WebView 中完成一次交院教务查询。所有调用在主线程。 */
final class SdjtuStudySync {
    interface Callback {
        void onSuccess(JSONObject data);
        void onFailure(String message, boolean loginRequired);
        void onChoose(String message, JSONObject data);
    }

    private final Activity activity;
    private final ViewGroup host;
    private final SdjtuAcademicPages.Feature feature;
    private final Callback callback;
    private final SdjtuAutoLogin autoLogin;
    private final SyncTiming timing = new SyncTiming(SystemClock.elapsedRealtime());
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable inspect = this::inspectDocument;
    private final Runnable retryEntry = this::useNextEntry;
    private final Runnable submitTimeout = () -> fail(
            "已提交教务查询，但长时间未返回结果，请检查条件或重试。", false);
    private final SdjtuStudyStore.Query requestGuard;
    private final JSONObject rawQuery;
    private final String options;
    private final java.util.concurrent.atomic.AtomicBoolean directCancelled =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private FrameLayout window;
    private WebView web;
    private String install;
    private JSONObject submittedContext;
    private enum Entry { SAVED_PAGE, STUDENT_HOME, PORTAL }
    private Entry entry;
    private boolean finished, submitted, installed, evaluating, sawAcademic, ssoOpened, completedCleanly;
    private int document, route, ssoAttempts;
    private long loginSince, pageSince, evalSince;
    private String lastStage = "", lastJsAlert = "";

    static SdjtuStudySync start(Activity activity, ViewGroup host, SdjtuAcademicPages.Feature feature,
                                JSONObject query, Callback callback) {
        return start(activity, host, feature, query, new SdjtuStudyStore.Query(activity, feature), callback);
    }

    static SdjtuStudySync start(Activity activity, ViewGroup host, SdjtuAcademicPages.Feature feature,
                                JSONObject query, SdjtuStudyStore.Query guard, Callback callback) {
        SdjtuStudySync sync = new SdjtuStudySync(activity, host, feature, query, guard, callback);
        // 即使设备缺少 WebView，回调也在页面保存本次同步引用之后执行。
        sync.handler.post(sync::begin);
        return sync;
    }

    private SdjtuStudySync(Activity activity, ViewGroup host, SdjtuAcademicPages.Feature feature,
                           JSONObject query, SdjtuStudyStore.Query guard, Callback callback) {
        this.requestGuard = guard;
        this.activity = activity;
        this.host = host;
        this.feature = feature;
        this.rawQuery = query == null ? new JSONObject() : query;
        this.options = this.rawQuery.toString();
        this.callback = callback;
        this.autoLogin = new SdjtuAutoLogin(activity);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void begin() {
        if (!active()) return;
        if (feature == SdjtuAcademicPages.Feature.PORTAL) {
            fail("无法识别教务查询类型", false);
            return;
        }
        if (host.findViewWithTag(SdjtuStudySync.class) != null) {
            fail("当前查询正在同步", false);
            return;
        }
        // 查空教室与培养方案在会话有效时优先走 HTTP 直连通道（命中时亚秒级出结果，完全跳过 WebView 冷启动）；
        // 会话失效或需要登录时直接走稳定的隐藏 WebView 自动登录，避免纯 HTTP 触发 WebVPN 指纹拦截或 403 误报。
        if (feature == SdjtuAcademicPages.Feature.ROOMS || feature == SdjtuAcademicPages.Feature.PLAN) {
            boolean hasSession = Prefs.hasPortalSession(activity)
                    && !Prefs.sessionExpired(activity)
                    && SdjtuSessionProbe.hasSchoolCookie(activity);
            if (hasSession) {
                tryDirectStudy();
                return;
            }
        }
        beginWebView();
    }

    private void tryDirectStudy() {
        if (!active()) return;
        SdjtuDirectStudy.fetchStudyAsync(activity, feature, rawQuery, directCancelled, out -> {
            if (!active()) return;
            switch (out.status) {
                case SUCCESS:
                    Prefs.setPortalSession(activity, true);
                    Prefs.setSessionExpired(activity, false);
                    completedCleanly = true;
                    cancel();
                    callback.onSuccess(out.data);
                    return;
                case CHOOSE:
                    Prefs.setPortalSession(activity, true);
                    Prefs.setSessionExpired(activity, false);
                    completedCleanly = true;
                    cancel();
                    callback.onChoose(out.message.isEmpty() ? "请选择查询条件后同步" : out.message, out.data);
                    return;
                case IP_BLOCKED:
                    fail(out.message, false);
                    return;
                case EXPIRED:
                    Prefs.setPortalSession(activity, false);
                    Prefs.setSessionExpired(activity, true);
                    beginWebView();
                    return;
                default:
                    beginWebView();
            }
        });
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void beginWebView() {
        if (!active()) return;
        try {
            install = "document.__lvlvStudySync={portal:" + read("sdjtu-portal.js") + ",reader:"
                    + read(feature.asset) + "};";
            window = new FrameLayout(activity);
            window.setTag(SdjtuStudySync.class);
            window.setAlpha(0f);
            window.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            host.addView(window, 0, new ViewGroup.LayoutParams(1, 1));
            web = new WebView(activity);
            web.setFocusable(false);
            // 保持 VISIBLE 并给网页正常尺寸，否则强智会收起菜单或给结果 iframe 零宽高。
            android.util.DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
            window.addView(web, new FrameLayout.LayoutParams(metrics.widthPixels, metrics.heightPixels));
            WebSettings settings = web.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(true);
            settings.setUseWideViewPort(true);
            settings.setLoadWithOverviewMode(true);
            settings.setAllowFileAccess(false);
            settings.setAllowContentAccess(false);
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            settings.setSavePassword(false);
            settings.setSaveFormData(false);
            web.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            // 将学校菜单的 target=_blank 和 window.open 作为同一窗口的导航，保留表单 POST。
            settings.setSupportMultipleWindows(false);
            settings.setJavaScriptCanOpenWindowsAutomatically(true);
            settings.setUserAgentString(settings.getUserAgentString().replace("; wv", ""));
            CookieManager cookies = CookieManager.getInstance();
            cookies.setAcceptCookie(true);
            cookies.setAcceptThirdPartyCookies(web, true);
            web.setWebChromeClient(new WebChromeClient() {
                @Override public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
                    lastJsAlert = message == null ? "" : message.trim();
                    DiagLog.log(activity, "study", feature.name() + " JS alert: " + lastJsAlert);
                    if (result != null) result.confirm();
                    return true;
                }

                @Override public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
                    lastJsAlert = message == null ? "" : message.trim();
                    DiagLog.log(activity, "study", feature.name() + " JS confirm: " + lastJsAlert);
                    if (result != null) result.confirm();
                    return true;
                }

                @Override public boolean onJsPrompt(WebView view, String url, String message, String defaultValue,
                                                    JsPromptResult result) {
                    lastJsAlert = message == null ? "" : message.trim();
                    DiagLog.log(activity, "study", feature.name() + " JS prompt: " + lastJsAlert);
                    if (result != null) result.cancel();
                    return true;
                }
            });
            web.setWebViewClient(new Client());
            String saved = SdjtuStudyRoute.load(activity, feature);
            boolean needPortalLogin = !Prefs.hasPortalSession(activity) || Prefs.sessionExpired(activity)
                    || !SdjtuSessionProbe.hasSchoolCookie(activity);
            long overallTimeoutMs = needPortalLogin ? 45_000L : 30_000L;
            handler.postDelayed(() -> fail(sawAcademic
                    ? "已进入旧版强智教务，但未取得查询结果，请打开教务原页核对。"
                    : "同步超时，请检查学校门户连接后重试。",
                    !sawAcademic && (!Prefs.hasPortalSession(activity) || Prefs.sessionExpired(activity))),
                    overallTimeoutMs);
            if (needPortalLogin) {
                loadEntry(Entry.PORTAL, SdjtuPortal.LOGIN);
            } else if (saved != null && !saved.isEmpty()) {
                loadEntry(Entry.SAVED_PAGE, saved);
            } else {
                openStudentHome();
            }
        } catch (IOException | RuntimeException e) {
            fail("无法启动教务同步，请检查系统 WebView 后重试", false);
        }
    }

    private String read(String name) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                activity.getAssets().open(name), StandardCharsets.UTF_8))) {
            StringBuilder result = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) result.append(line).append('\n');
            return result.toString();
        }
    }

    private boolean active() {
        if (finished) return false;
        if (activity.isFinishing() || activity.isDestroyed()) {
            cancel();
            return false;
        }
        if (!requestGuard.current(activity)) {
            completedCleanly = true;
            cancel();
            callback.onFailure("本次查询已过期，请重新查询", false);
            return false;
        }
        return true;
    }

    private boolean allowed(String url) {
        return SdjtuPortal.isSchoolUrl(url);
    }

    private final class Client extends WebViewClient {
        @Override public void onReceivedSslError(WebView view, android.webkit.SslErrorHandler ssl,
                                                  android.net.http.SslError error) {
            ssl.cancel();
            fail("学校门户证书校验失败，已停止连接", false);
        }

        @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            if (request != null && SdjtuWebResourceFilter.shouldBlockInHiddenSync(
                    request.getUrl() != null ? request.getUrl().toString() : null, request.isForMainFrame())) {
                return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
            }
            return super.shouldInterceptRequest(view, request);
        }

        @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            String url = request.getUrl().toString();
            if (allowed(url) || ("about:blank".equals(url) && !request.isForMainFrame())) return false;
            if (request.isForMainFrame()) fail("学校门户跳转到了无法用于同步的页面", false);
            return true;
        }

        @Override public void onPageStarted(WebView view, String url, Bitmap icon) {
            if (!active()) return;
            document++;
            installed = evaluating = false;
            autoLogin.resetPage();
            loginSince = 0;
            pageSince = SystemClock.elapsedRealtime();
            handler.removeCallbacks(inspect);
            if (!allowed(url)) {
                fail("学校门户跳转到了无法用于同步的页面", false);
                return;
            }
            if (SdjtuLoginForm.isLoginPage(url)) {
                timing.mark("cas", SystemClock.elapsedRealtime());
            } else if (ssoOpened && ssoAttempts < 2
                    && url.toLowerCase(java.util.Locale.ROOT).contains("fingerprint")) {
                ssoOpened = false;
            }
            schedule(60);
        }

        @Override public void onPageFinished(WebView view, String url) {
            if (!finished && allowed(view.getUrl())) schedule(20);
        }

        @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (request.isForMainFrame()) navigationFailed(request, "无法连接学校教务，请检查网络后重试", false);
        }

        @Override public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
            if (!request.isForMainFrame() || response.getStatusCode() < 400) return;
            int code = response.getStatusCode();
            if (code == 403) {
                int errDoc = document, errRoute = route;
                String reqUrl = request.getUrl().toString();
                web.evaluateJavascript(
                        "(function(){return document.body&&document.body.innerText?document.body.innerText.slice(0,480):'';})()",
                        raw -> {
                            if (!active() || errRoute != route || errDoc != document) return;
                            String bodyText = WebShellActivity.unwrapJsString(raw);
                            if (com.ecut.campus.data.PortalError.isIpBlocked(bodyText)) {
                                fail(com.ecut.campus.data.PortalError.IP_BLOCKED_MESSAGE, false);
                            } else if (SdjtuPortal.ACADEMIC_SSO.equals(reqUrl)) {
                                ssoOpened = true;
                                web.loadUrl(SdjtuPortal.LOGIN);
                            } else {
                                navigationFailed(request, "学校教务返回错误（HTTP 403），请稍后重试", false);
                            }
                        });
                return;
            }
            boolean login = code == 401;
            if (login && SdjtuLoginForm.isLoginPage(request.getUrl().toString())) {
                // CAS 密码错误返回 401 登录页时，交由脚本检测具体错误或验证码提示。
                schedule(80);
                return;
            }
            navigationFailed(request, login ? "请先登录山东交通学院统一门户" :
                    "学校教务返回错误（HTTP " + code + "），请稍后重试", login);
        }

        private void navigationFailed(WebResourceRequest request, String message, boolean login) {
            if (!active()) return;
            String curUrl = web == null ? null : web.getUrl();
            if (curUrl != null && !curUrl.isEmpty() && !"about:blank".equals(curUrl)
                    && !request.getUrl().toString().equals(curUrl)) return;
            if (entry != Entry.PORTAL && !submitted) {
                if (login) loadEntry(Entry.PORTAL, SdjtuPortal.LOGIN);
                else useNextEntry();
            } else {
                fail(message, login);
            }
        }
    }

    private void useNextEntry() {
        if (!active() || submitted) return;
        if (entry == Entry.SAVED_PAGE) openStudentHome();
        else if (entry == Entry.STUDENT_HOME) loadEntry(Entry.PORTAL, SdjtuPortal.LOGIN);
    }

    private void openStudentHome() {
        loadEntry(Entry.STUDENT_HOME, SdjtuPortal.studentHome(Prefs.sdjtuAcademicBase(activity)));
    }

    private void loadEntry(Entry next, String url) {
        entry = next;
        if (next == Entry.PORTAL) ssoOpened = false;
        route++;
        document++;
        installed = evaluating = false;
        loginSince = 0;
        pageSince = SystemClock.elapsedRealtime();
        handler.removeCallbacks(inspect);
        handler.removeCallbacks(retryEntry);
        if (next != Entry.PORTAL) handler.postDelayed(retryEntry, 10_000L);
        web.loadUrl(url);
    }

    private void schedule(long delay) {
        handler.removeCallbacks(inspect);
        handler.postDelayed(inspect, delay);
    }

    private void inspectDocument() {
        String url = web == null ? null : web.getUrl();
        if (!active() || !allowed(url)) return;
        if (evaluating) {
            if (evalSince > 0 && SystemClock.elapsedRealtime() - evalSince > 4_000L) {
                evaluating = false;
            } else {
                return;
            }
        }
        if (autoLogin.credentialsChanged()) {
            fail("保存的门户账号已更改，请重新同步", false);
            return;
        }
        int currentDocument = document, currentRoute = route;
        if (SdjtuLoginForm.isLoginPage(url)) {
            timing.mark("cas", SystemClock.elapsedRealtime());
            handler.removeCallbacks(retryEntry);
            evaluating = true;
            autoLogin.inspectAndSubmit(web, pageSince, () -> {
                if (!active() || currentRoute != route || currentDocument != document) return false;
                if (url.equals(web.getUrl())) return true;
                evaluating = false;
                schedule(80);
                return false;
            }, new SdjtuAutoLogin.Callback() {
                        @Override public void waitMore(long delayMs) {
                            evaluating = false;
                            schedule(delayMs);
                        }

                        @Override public void onSubmitted() {
                            timing.mark("submit", SystemClock.elapsedRealtime());
                        }

                        @Override public void manual(String message) {
                            evaluating = false;
                            fail(message, true);
                        }

                        @Override public void busy(String message) {
                            evaluating = false;
                            fail(message, false);
                        }
                    });
            return;
        }
        try {
            JSONObject request = new JSONObject(options);
            String mode;
            if (feature == SdjtuAcademicPages.Feature.EXAMS) {
                mode = "early".equals(request.optString("examKind")) ? "examEarly" : "examFinal";
            } else {
                mode = feature == SdjtuAcademicPages.Feature.ROOMS ? "rooms" : "plan";
            }
            request.put("sync", true);
            request.put("submitted", submitted);
            if (submittedContext != null) request.put("context", submittedContext);
            String arguments = request.toString().replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
            boolean navigateInJs = !(SdjtuPortal.isDashboard(url) && !ssoOpened);
            String js = "(function(){if(document.readyState==='loading'||!document.body)return {};"
                    + "if(location.protocol!=='https:'||!/(^|\\.)sdjtu\\.edu\\.cn$/i"
                    + ".test(location.hostname))return {};"
                    + (installed ? "" : install)
                    + "var a=document.__lvlvStudySync;return a?a.portal('" + mode
                    + "'," + navigateInJs + ",false,a.reader," + arguments + "):{stage:'install'};})()";
            evaluating = true;
            evalSince = SystemClock.elapsedRealtime();
            web.evaluateJavascript(js, raw -> {
                if (!active() || currentRoute != route) return;
                JSONObject result;
                try {
                    result = new JSONObject(WebShellActivity.unwrapJsString(raw));
                } catch (JSONException ignored) {
                    result = new JSONObject();
                }
                String stage = result.optString("stage");
                lastStage = stage;
                // 点击查询可能立即替换顶层文档。该提交针对整轮同步，只确认一次。
                if ("submitted".equals(stage) || (feature == SdjtuAcademicPages.Feature.EXAMS && "examPage".equals(stage))) {
                    submitted = true;
                    JSONObject context = result.optJSONObject("data");
                    if (context != null) submittedContext = context;
                    handler.removeCallbacks(retryEntry);
                    handler.removeCallbacks(submitTimeout);
                    handler.postDelayed(submitTimeout, 15_000L);
                }
                // 已停留在目标查询表单页并正在加载联动选项时，取消 10s 入口重试避免中途打断 AJAX。
                if (!result.optString("entryPage").isEmpty() && entry == Entry.SAVED_PAGE) {
                    handler.removeCallbacks(retryEntry);
                }
                if (currentDocument != document) return;
                evaluating = false;
                evalSince = 0;
                installed = result.length() > 0 && !"install".equals(stage);
                accept(result, stage);
            });
        } catch (JSONException | RuntimeException e) {
            fail("无法读取教务查询条件或结果", false);
        }
    }

    private void accept(JSONObject result, String stage) {
        if ("login".equals(stage)) {
            long now = SystemClock.elapsedRealtime();
            if (loginSince == 0) loginSince = now;
            // WebVPN 会在指纹页与 CAS 之间自动跳转，稳定停留在登录墙才要求操作。
            String currentUrl = web == null ? "" : web.getUrl();
            boolean fingerprint = currentUrl != null
                    && currentUrl.toLowerCase(java.util.Locale.ROOT).contains("fingerprint");
            long grace = autoLogin.attempted() ? 10_000L : (fingerprint ? 8_000L : 1_000L);
            if (now - loginSince >= grace) {
                // 会话已过期时直接跳统一门户，不再绕道 STUDENT_HOME 浪费一次超时。
                if (entry != Entry.PORTAL && !submitted) loadEntry(Entry.PORTAL, SdjtuPortal.LOGIN);
                else fail("请先登录山东交通学院统一门户，完成验证后再同步", true);
                return;
            }
        } else {
            loginSince = 0;
        }
        String base = SdjtuPortal.academicBase(result.optString("base"));
        if (!base.isEmpty()) {
            if (!sawAcademic) {
                sawAcademic = true;
                timing.mark("acad", SystemClock.elapsedRealtime());
                autoLogin.onSuccess();
                Prefs.setPortalSession(activity, true);
                Prefs.setSessionExpired(activity, false);
                CookieManager.getInstance().flush();
            }
            if (!base.equals(Prefs.sdjtuAcademicBase(activity))) Prefs.setSdjtuAcademicBase(activity, base);
        } else if (SdjtuPortal.isDashboard(web.getUrl()) && !"login".equals(stage) && !"error".equals(stage)
                && !"ip_blocked".equals(stage)
                && !stage.isEmpty() && !ssoOpened) {
            timing.mark("dash", SystemClock.elapsedRealtime());
            autoLogin.onSuccess();
            ssoOpened = true;
            ssoAttempts++;
            handler.removeCallbacks(retryEntry);
            web.loadUrl(SdjtuPortal.ACADEMIC_SSO);
            return;
        }
        SdjtuStudyRoute.remember(activity, feature, result.optString("entryPage"));
        JSONObject data = result.optJSONObject("data");
        switch (stage) {
            case "done":
                if (!SdjtuStudyStore.valid(feature, data)) {
                    fail("教务返回的数据格式暂时无法识别", false);
                    return;
                }
                long doneNow = SystemClock.elapsedRealtime();
                timing.mark("data", doneNow);
                DiagLog.log(activity, "study", feature.name() + " 成功 · " + timing.formatSummary(doneNow));
                Prefs.setPortalSession(activity, true);
                Prefs.setSessionExpired(activity, false);
                CookieManager.getInstance().flush();
                completedCleanly = true;
                cancel();
                callback.onSuccess(data);
                return;
            case "choose":
                if (data == null) {
                    fail("未能读取学校提供的查询选项", false);
                } else {
                    completedCleanly = true;
                    cancel();
                    callback.onChoose(result.optString("message","请选择查询条件后同步"), data);
                }
                return;
            case "ip_blocked":
                fail(com.ecut.campus.data.PortalError.IP_BLOCKED_MESSAGE, false);
                return;
            case "error":
                if (entry == Entry.SAVED_PAGE && !submitted) useNextEntry();
                else fail(result.optString("message","教务暂未返回可识别的结果"), false);
                return;
            default:
                schedule(stage.isEmpty() ? 80 : 140);
        }
    }

    private void fail(String message, boolean loginRequired) {
        if (!active()) return;
        String diagInfo = "entry=" + entry + " stage=" + lastStage + " submitted=" + submitted
                + (lastJsAlert.isEmpty() ? "" : " alert=" + lastJsAlert);
        DiagLog.log(activity, "study", feature.name() + " 失败: " + message + " (" + diagInfo + ")");
        if (loginRequired) {
            Prefs.setPortalSession(activity, false);
            Prefs.setSessionExpired(activity, true);
        } else {
            // 页面结构无法识别时留一份脱敏快照（只含原因与去参数的页面路径），供诊断包收录。
            String page = "";
            try { page = web == null ? "" : String.valueOf(web.getUrl()); } catch (Throwable ignored) {}
            String hint = (page.isEmpty() || "null".equals(page) ? "" : "page=" + page + " ") + diagInfo;
            DiagLog.saveParseFailureSnapshot(activity, "STUDY_" + feature.name(), message, "", hint.trim());
        }
        completedCleanly = true;
        cancel();
        callback.onFailure(message, loginRequired);
    }

    String submittedTerm() {
        return submittedContext == null ? "" : submittedContext.optString("term");
    }

    void cancel() {
        if (finished) return;
        if (!completedCleanly && web != null) {
            long elapsed = timing.totalMs(SystemClock.elapsedRealtime());
            DiagLog.log(activity, "study", feature.name() + " 已取消: entry=" + entry
                    + " stage=" + lastStage + " submitted=" + submitted + " elapsed=" + elapsed + "ms"
                    + (lastJsAlert.isEmpty() ? "" : " alert=" + lastJsAlert));
        }
        finished = true;
        directCancelled.set(true);
        autoLogin.stop();
        handler.removeCallbacksAndMessages(null);
        if (web != null) {
            web.setWebViewClient(new WebViewClient());
            web.setWebChromeClient(null);
            web.stopLoading();
            window.removeView(web);
            web.destroy();
            web = null;
        }
        if (window != null) host.removeView(window);
    }
}
