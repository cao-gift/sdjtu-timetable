package com.ecut.campus;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.webkit.CookieManager;
import android.net.http.SslError;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.SslErrorHandler;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import com.ecut.campus.data.Grades;
import com.ecut.campus.data.GradesStore;
import com.ecut.campus.data.SdjtuPortal;
import com.ecut.campus.data.SdjtuWebResourceFilter;
import com.ecut.campus.data.QiangzhiGrades;
import com.ecut.campus.data.QiangzhiSource;
import com.ecut.campus.data.SyncTiming;
import com.ecut.campus.data.TermStartProbe;
import com.ecut.campus.data.SemesterArchive;
import com.ecut.campus.data.Timetable;
import com.ecut.campus.data.SemesterMetaPolicy;
import com.ecut.campus.data.TimetableStore;
import com.ecut.campus.data.SyncDiff;

import java.io.ByteArrayInputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 使用山东交通学院 WebVPN 会话同步强智课表和成绩。 */
public final class CampusSyncClient {

    public enum Kind {
        TIMETABLE("课表"),
        GRADES("成绩"),
        LOGIN("自动登录");

        final String label;

        Kind(String label) {
            this.label = label;
        }
    }

    /** 最近一次当前学期课表同步的变化摘要（UI 取走后清空）。 */
    public static volatile String lastTimetableDiff = "";

    public interface Callback {
        void onSuccess(int count);
        void onFailure(String message);
        default void onLoginRequired(String message) { onFailure(message); }
        /** 当本次同步因更晚发起的同步已完成或本地数据已被重置而失效时触发，供界面解除加载态并刷新本地数据（#131）。 */
        default void onSuperseded() {}
    }

    private static final String TAG = "CampusSync";
    private static final long SDJTU_NAVIGATION_TIMEOUT_MS = 65_000L;
    private static final long DATA_TIMEOUT_MS = 25_000L;
    /** 清空本地数据、恢复备份或导入课表时递增，拦截所有在途直连/WebView 响应写回。 */
    private static final java.util.concurrent.atomic.AtomicLong DATA_EPOCH =
            new java.util.concurrent.atomic.AtomicLong(0);
    /** 全局单调递增同步请求序号：保证同一数据范围下较早发起的慢请求绝不能覆盖较晚已提交的结果。 */
    private static final java.util.concurrent.atomic.AtomicLong REQUEST_SEQ =
            new java.util.concurrent.atomic.AtomicLong(0);
    private static final java.util.Map<String, Long> LAST_COMMITTED_SEQ =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** 最近一次确认门户会话有效的同步序号：防止乱序迟到的旧失败响应把新会话标成已过期（#142）。 */
    private static volatile long LAST_SESSION_VALID_SEQ = 0L;
    private static final Object COMMIT_LOCK = new Object();

    // 保持与同步提交相同的加锁顺序，避免编辑插入同步的读取与写入之间。
    static <T> T commitCourseEdit(java.util.concurrent.Callable<T> edit) throws Exception {
        synchronized (COMMIT_LOCK) {
            return SemesterArchive.withArchiveLock(edit);
        }
    }

    public static void invalidateInFlightSyncs() {
        DATA_EPOCH.incrementAndGet();
        FreeRoomWidgetStore.invalidate();
        long mark = REQUEST_SEQ.incrementAndGet();
        synchronized (COMMIT_LOCK) {
            LAST_COMMITTED_SEQ.clear();
            LAST_COMMITTED_SEQ.put("__GLOBAL__", mark);
            if (mark > LAST_SESSION_VALID_SEQ) LAST_SESSION_VALID_SEQ = mark;
        }
    }

    /** 纯判定逻辑（便于单测）：请求是否已被更晚成功的同步、凭据变更或数据重置取代（#142）。 */
    static boolean isSupersededByNewerSession(long reqSeq, long lastValidSeq,
                                              long reqCredGen, long curCredGen,
                                              long reqEpoch, long curEpoch) {
        return reqSeq < lastValidSeq || reqCredGen != curCredGen || reqEpoch != curEpoch;
    }

    private void markSessionValidLocked() {
        if (requestSeq > LAST_SESSION_VALID_SEQ) {
            LAST_SESSION_VALID_SEQ = requestSeq;
        }
    }

    private boolean isSessionSuperseded() {
        return isSupersededByNewerSession(requestSeq, LAST_SESSION_VALID_SEQ,
                startCredGeneration, SdjtuCredentials.generation(appContext),
                startDataEpoch, DATA_EPOCH.get());
    }

    private final Context appContext;
    private final java.util.function.Supplier<WebView> webViewFactory;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Kind kind;
    private final Callback callback;
    private final String targetXnm;
    private final String targetXqm;
    private final boolean notifyTimetableDiff;
    private final boolean backgroundMode;
    private final long startCredGeneration;
    private final long startDataEpoch;
    private final long requestSeq;
    private final java.util.concurrent.atomic.AtomicBoolean directCancelled =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private final SyncTiming timing = new SyncTiming(android.os.SystemClock.elapsedRealtime());

    private WebView webView;
    private SdjtuSyncSession sdjtu;
    private boolean webViewStarted;
    private boolean finished;
    private java.util.function.BooleanSupplier stopped = () -> false;
    private boolean dataRequested;
    private boolean updatedActiveTimetable;

    private final Runnable timeout = () -> fail("同步超时，请确认统一门户登录仍有效");

    private CampusSyncClient(Context ctx, WebView existingView,
                             java.util.function.Supplier<WebView> webViewFactory,
                             Kind kind, String xnm, String xqm, boolean notifyTimetableDiff, Callback callback) {
        this.appContext = ctx.getApplicationContext();
        this.webView = existingView;
        this.webViewFactory = webViewFactory;
        this.kind = kind;
        this.callback = callback;
        this.targetXnm = xnm;
        this.targetXqm = xqm;
        this.notifyTimetableDiff = notifyTimetableDiff;
        this.backgroundMode = notifyTimetableDiff;
        this.startCredGeneration = SdjtuCredentials.generation(this.appContext);
        this.startDataEpoch = DATA_EPOCH.get();
        this.requestSeq = REQUEST_SEQ.incrementAndGet();
    }

    private boolean isScopeSuperseded(String scope) {
        synchronized (COMMIT_LOCK) {
            long globalMark = LAST_COMMITTED_SEQ.getOrDefault("__GLOBAL__", 0L);
            if (requestSeq < globalMark) return true;
            long scopeMark = LAST_COMMITTED_SEQ.getOrDefault(scope, 0L);
            return requestSeq < scopeMark;
        }
    }

    static long dataEpoch() { return DATA_EPOCH.get(); }

    private boolean isStale() {
        return finished || stopped.getAsBoolean()
                || (backgroundMode && (!Prefs.isPrivacyAccepted(appContext)
                || (kind == Kind.GRADES ? !Prefs.gradeNotify(appContext) || Prefs.isGradesDemo(appContext)
                : !Prefs.scheduleChangeNotify(appContext))))
                || startCredGeneration != SdjtuCredentials.generation(appContext)
                || startDataEpoch != DATA_EPOCH.get()
                || (sdjtu != null && !sdjtu.current());
    }

    /** 必须在主线程调用，并先把 WebView 附着到当前 Activity 的不可见容器。 */
    public static CampusSyncClient start(WebView view, Kind kind, Callback callback) {
        return start(view, kind, null, null, callback);
    }

    /**
     * 延迟创建 WebView 的同步入口：成绩同步在会话仍有效时优先走直连 HTTP 通道，
     * 命中则完全免去 WebView 冷启动与页面渲染开销；仅在需要登录或兜底时才调用工厂创建 WebView。
     */
    public static CampusSyncClient startLazy(Context ctx, java.util.function.Supplier<WebView> webViewFactory,
                                             Kind kind, Callback callback) {
        CampusSyncClient client = new CampusSyncClient(ctx, null, webViewFactory, kind, null, null, false, callback);
        DiagLog.log(ctx, "sync", "开始同步 " + kind.label + " · " + SdjtuPortal.NAME);
        client.load();
        return client;
    }

    /** 同步历史指定学期的延迟 WebView 入口：优先走直连 HTTP，仅在会话过期或解析回退时才创建 WebView。 */
    public static CampusSyncClient startLazy(Context ctx, java.util.function.Supplier<WebView> webViewFactory,
                                             Kind kind, String xnm, String xqm, Callback callback) {
        CampusSyncClient client = new CampusSyncClient(ctx, null, webViewFactory, kind, xnm, xqm, false, callback);
        DiagLog.log(ctx, "sync", "开始同步 " + kind.label + " (" + xnm + "/" + xqm + ") · " + SdjtuPortal.NAME);
        client.load();
        return client;
    }

    /** 后台静默同步入口（如定时调课检查）：课表发生时间/地点变动时自动发通知并刷新小组件与提醒。 */
    public static CampusSyncClient startLazyBackground(Context ctx, java.util.function.Supplier<WebView> webViewFactory,
                                                       Kind kind, Callback callback) {
        return startLazyBackground(ctx, webViewFactory, kind, callback, () -> false);
    }

    static CampusSyncClient startLazyBackground(Context ctx, java.util.function.Supplier<WebView> webViewFactory,
                                                 Kind kind, Callback callback,
                                                 java.util.function.BooleanSupplier stopped) {
        CampusSyncClient client = new CampusSyncClient(ctx, null, webViewFactory, kind, null, null, true, callback);
        client.stopped = stopped;
        DiagLog.log(ctx, "sync", "后台静默同步 " + kind.label + " · " + SdjtuPortal.NAME);
        client.load();
        return client;
    }

    /**
     * 指定学年学期同步。xnm/xqm 为教务参数（如 2025 / 3），
     * 传 null 时跟随教务页面当前选中的学期。
     */
    public static CampusSyncClient start(WebView view, Kind kind,
                                         String xnm, String xqm, Callback callback) {
        CampusSyncClient client = new CampusSyncClient(view.getContext(), view, null, kind, xnm, xqm, false, callback);
        DiagLog.log(view.getContext(), "sync", "开始同步 " + kind.label
                + (xnm != null ? " xnm=" + xnm + " xqm=" + xqm : "")
                + " · " + SdjtuPortal.NAME);
        client.load();
        return client;
    }

    static boolean sdjtuLoginPaused(Context context) {
        return SdjtuSyncSession.loginPaused(context);
    }

    public boolean isRunning() {
        return !finished;
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configure() {
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        // 将 WebVPN 门户资源卡的 target=_blank 与 window.open 直接落在同一隐藏会话中，继续经 shouldOverrideUrlLoading 校验。
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setUserAgentString(s.getUserAgentString().replace("; wv", ""));
        s.setSavePassword(false);
        s.setSaveFormData(false);
        webView.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        android.util.DisplayMetrics metrics = webView.getResources().getDisplayMetrics();
        // The host clips this invisible child. Give portal forms and cards a usable viewport.
        ViewGroup.LayoutParams layout = webView.getLayoutParams();
        if (layout != null) {
            layout.width = metrics.widthPixels;
            layout.height = metrics.heightPixels;
            webView.setLayoutParams(layout);
        } else {
            webView.measure(View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY));
            webView.layout(0, 0, metrics.widthPixels, metrics.heightPixels);
        }
        webView.setFocusable(false);
        webView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (request != null && SdjtuWebResourceFilter.shouldBlockInHiddenSync(
                        request.getUrl() != null ? request.getUrl().toString() : null,
                        request.isForMainFrame())) {
                    return new WebResourceResponse("text/plain", "utf-8",
                            new ByteArrayInputStream(new byte[0]));
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (!finished) sdjtu.pageStarted(url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (!finished) sdjtu.pageFinished(url);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        android.webkit.WebResourceError error) {
                if (!finished && request.isForMainFrame()) sdjtu.navigationError(request.getUrl().toString(), 0);
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
                if (!finished && request.isForMainFrame() && response.getStatusCode() >= 400) {
                    sdjtu.navigationError(request.getUrl().toString(), response.getStatusCode());
                }
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler ssl, SslError error) {
                ssl.cancel();
                if (!finished) fail("学校门户证书验证失败，请稍后重试");
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                if ("about:blank".equals(url) && !request.isForMainFrame()) return false;
                if (SdjtuPortal.isSchoolUrl(url)) return false;
                if (request.isForMainFrame() && !finished && sdjtu.current()) {
                    fail("门户跳转到无法用于同步的地址，请打开统一门户核对", true);
                }
                return true;
            }
        });

        webView.setWebChromeClient(new WebChromeClient());
    }

    private void load() {
        boolean canTryDirect = Prefs.hasPortalSession(appContext)
                && !Prefs.sessionExpired(appContext)
                && SdjtuSessionProbe.hasSchoolCookie(appContext);
        if (kind == Kind.GRADES && canTryDirect) {
            startDirectGrades(Prefs.sdjtuAcademicBase(appContext));
            return;
        }
        if (kind == Kind.TIMETABLE && canTryDirect) {
            startDirectTimetable(Prefs.sdjtuAcademicBase(appContext));
            return;
        }
        startWebViewSync();
    }

    private void startDirectGrades(String academicBase) {
        handler.removeCallbacks(timeout);
        handler.postDelayed(timeout, DATA_TIMEOUT_MS);
        SdjtuDirectGrades.fetchAsync(appContext, academicBase, directCancelled, outcome -> {
            if (isStale() || isSessionSuperseded()) {
                finishSuperseded("忽略已过期的直连成绩响应 seq=" + requestSeq);
                return;
            }
            dlog("GRADE_DIRECT(pre): " + outcome.status + " " + outcome.detail);
            switch (outcome.status) {
                case SUCCESS:
                    timing.mark("direct", android.os.SystemClock.elapsedRealtime());
                    saveGrades(outcome.grades);
                    return;
                case EMPTY_CONFIRMED:
                    fail("成绩表是空的：这个账号暂时还没有成绩", false);
                    return;
                case NO_PERMISSION:
                    fail("教务系统没开放成绩查询（可能评教没做完或查询未开放），在教务网页里能查到后再同步", false);
                    return;
                case IP_BLOCKED:
                    fail(com.ecut.campus.data.PortalError.IP_BLOCKED_MESSAGE, false);
                    return;
                case EXPIRED:
                    if (isSessionSuperseded()) {
                        finishSuperseded("忽略乱序迟到的登录失效响应 seq=" + requestSeq);
                        return;
                    }
                    Prefs.setPortalSession(appContext, false);
                    Prefs.setSessionExpired(appContext, true);
                    if (WebShellActivity.needsManualLoginFirst(appContext)) {
                        fail("教务登录已失效，请重新登录统一门户", true);
                        return;
                    }
                    startWebViewSync();
                    return;
                default:
                    startWebViewSync();
            }
        });
    }

    private void startDirectTimetable(String academicBase) {
        handler.removeCallbacks(timeout);
        handler.postDelayed(timeout, DATA_TIMEOUT_MS);
        boolean needStartProbe = (targetXnm == null || targetXnm.isEmpty());
        SdjtuDirectTimetable.fetchAsync(appContext, academicBase,
                targetXnm, targetXqm, needStartProbe, directCancelled, outcome -> {
                    if (isStale() || isSessionSuperseded()) {
                        finishSuperseded("忽略已过期的直连课表响应 seq=" + requestSeq);
                        return;
                    }
                    dlog("TIMETABLE_DIRECT(pre): " + outcome.status + " " + outcome.detail);
                    switch (outcome.status) {
                        case SUCCESS:
                            timing.mark("direct", android.os.SystemClock.elapsedRealtime());
                            handleDirectTimetable(outcome);
                            return;
                        case IP_BLOCKED:
                            fail(com.ecut.campus.data.PortalError.IP_BLOCKED_MESSAGE, false);
                            return;
                        case EXPIRED:
                            if (isSessionSuperseded()) {
                                finishSuperseded("忽略乱序迟到的课表登录失效响应 seq=" + requestSeq);
                                return;
                            }
                            Prefs.setPortalSession(appContext, false);
                            Prefs.setSessionExpired(appContext, true);
                            if (WebShellActivity.needsManualLoginFirst(appContext)) {
                                fail("教务登录已失效，请重新登录统一门户", true);
                                return;
                            }
                            startWebViewSync();
                            return;
                        default:
                            startWebViewSync();
                    }
                });
    }

    private void handleDirectTimetable(SdjtuDirectTimetable.Outcome outcome) {
        if (finished || outcome == null || outcome.result == null || !outcome.result.ok()) {
            startWebViewSync();
            return;
        }
        QiangzhiSource.Result result = outcome.result;
        Timetable currentActive = (targetXnm == null || targetXnm.isEmpty())
                ? TimetableStore.load(appContext) : null;
        String activeId = currentActive != null ? currentActive.semester.id
                : SemesterArchive.activeSemesterId(appContext);
        QiangzhiSource.SyncTarget target = QiangzhiSource.resolveSyncTarget(
                targetXnm, targetXqm, result.timetable.semester.id, activeId, currentCalendarTerm());
        if (target.action == QiangzhiSource.SyncTarget.Action.SKIP) {
            DiagLog.log(appContext, "sync", "课表跳过保存(direct): " + target.skipReason);
            fail(target.skipReason);
            return;
        }
        SemesterMetaPolicy.fillSdjtuStartDate(result.timetable);
        if ((result.timetable.semester.startDate == null || result.timetable.semester.startDate.isEmpty())
                && !outcome.probedMonday.isEmpty()) {
            result.timetable.semester.startDate = outcome.probedMonday;
        }
        saveTimetable(result, target);
    }

    private void startWebViewSync() {
        if (finished || webViewStarted) return;
        webViewStarted = true;
        if (webView == null && webViewFactory != null) {
            webView = webViewFactory.get();
        }
        if (webView == null) {
            cancel();
            return;
        }
        boolean directTimetableXhr = (targetXnm == null || targetXnm.isEmpty());
        sdjtu = new SdjtuSyncSession(webView, handler, kind, directTimetableXhr, timing,
                new SdjtuSyncSession.Listener() {
                    @Override public void ready() { requestData(); }
                    @Override public void fail(String message, boolean loginRequired) {
                        CampusSyncClient.this.fail(message, loginRequired);
                    }
                    @Override public boolean isSuperseded() {
                        return CampusSyncClient.this.isSessionSuperseded();
                    }
                    @Override public void onSuperseded() {
                        finishSuperseded("WebView 同步已被更新的成功请求取代 seq=" + requestSeq);
                    }
                });
        configure();
        timing.mark("wv", android.os.SystemClock.elapsedRealtime());
        handler.removeCallbacks(timeout);
        handler.postDelayed(timeout, SDJTU_NAVIGATION_TIMEOUT_MS);
        handler.post(() -> { if (!finished && sdjtu != null) sdjtu.start(Prefs.sdjtuAcademicBase(appContext)); });
    }

    private void requestData() {
        if (dataRequested) return;
        dataRequested = true;
        handler.removeCallbacksAndMessages(null);
        handler.postDelayed(timeout, DATA_TIMEOUT_MS);

        if (kind == Kind.LOGIN) {
            Prefs.setPortalSession(appContext, true);
            finishSuccess(0);
        } else if (kind == Kind.TIMETABLE) {
            extractTimetable();
        } else {
            extractGrades();
        }
    }

    private void extractTimetable() {
        String js = QiangzhiSource.extractionJs(targetXnm, targetXqm);
        webView.evaluateJavascript(js, raw -> {
            if (finished || !sdjtu.current()) return;
            String text = WebShellActivity.unwrapJsString(raw);
            if (text == null || text.isEmpty() || text.startsWith("ERR:")) {
                fail("课表接口没有返回数据");
                return;
            }
            if (text.startsWith("NOTABLE") && retrySdjtuAfterMissingTable()) return;
            QiangzhiSource.Result result = QiangzhiSource.parseHtml(text);
            DiagLog.log(appContext, "sync", "强智课表解析: 学期="
                    + result.timetable.semester.id
                    + " 原始=" + result.rawRecords + " 课程=" + result.courseCount
                    + " 周次失败=" + result.failedWeekExpr + " 合并重复=" + result.mergedDuplicates
                    + (result.warnings.isEmpty() ? "" : " " + result.warnings));
            if (!result.ok()) {
                String msg = result.failedWeekExpr > 0 ? "部分课程周次无法识别，已保留本地课表"
                        : text.startsWith("NOTABLE") ? "没找到课表，可能需要重新登录教务系统"
                        : "课表解析为空，请稍后重试";
                captureParseSnapshotThenFail(msg, text.startsWith("NOTABLE"), text);
                return;
            }
            Timetable currentActive = (targetXnm == null || targetXnm.isEmpty())
                    ? TimetableStore.load(appContext) : null;
            String activeId = currentActive != null ? currentActive.semester.id
                    : SemesterArchive.activeSemesterId(appContext);
            QiangzhiSource.SyncTarget target = QiangzhiSource.resolveSyncTarget(
                    targetXnm, targetXqm, result.timetable.semester.id, activeId, currentCalendarTerm());
            if (target.action == QiangzhiSource.SyncTarget.Action.SKIP) {
                DiagLog.log(appContext, "sync", "课表跳过保存: " + target.skipReason);
                fail(target.skipReason);
                return;
            }
            probeTermStartThenSave(result, target);
        });
    }

    private static String currentCalendarTerm() {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        return HistorySync.currentTermId(cal.get(java.util.Calendar.YEAR),
                cal.get(java.util.Calendar.MONTH) + 1);
    }

    /** 还没有开学日期时，先从教务推出第 1 周周一，再落盘；探测失败不影响课表保存。 */
    private void probeTermStartThenSave(QiangzhiSource.Result result, QiangzhiSource.SyncTarget target) {
        if (SemesterMetaPolicy.fillSdjtuStartDate(result.timetable)) {
            saveTimetable(result, target);
            return;
        }
        String semId = target.semesterId;
        Timetable local = SemesterArchive.loadSemester(appContext, semId);
        boolean localHasStart = local != null && local.semester != null
                && semId.equals(local.semester.id)
                && local.semester.startDate != null && !local.semester.startDate.isEmpty();
        if (localHasStart) {
            saveTimetable(result, target);
            return;
        }
        webView.evaluateJavascript(TermStartProbe.probeJs(semId), raw -> {
            if (finished) return;
            String monday = TermStartProbe.detect(WebShellActivity.unwrapJsString(raw),
                    WeekMath.todayDateLabel());
            dlog("开学日探测: " + (monday.isEmpty() ? "没找到" : monday));
            if (!monday.isEmpty()) result.timetable.semester.startDate = monday;
            saveTimetable(result, target);
        });
    }

    private void saveTimetable(QiangzhiSource.Result result, QiangzhiSource.SyncTarget target) {
        if (isStale()) { finishSuperseded("丢弃过期课表同步响应（epoch/凭据已变更） seq=" + requestSeq); return; }
        if (target == null || target.action == QiangzhiSource.SyncTarget.Action.SKIP
                || target.semesterId.isEmpty()) {
            fail(target != null && !target.skipReason.isEmpty() ? target.skipReason : "课表学期无效，已跳过保存");
            return;
        }
        String scope = "TIMETABLE:" + target.semesterId;
        Timetable merged;
        synchronized (COMMIT_LOCK) {
            if (isStale() || isScopeSuperseded(scope)) {
                finishSuperseded("丢弃过期课表同步响应 seq=" + requestSeq + " scope=" + scope);
                return;
            }
            updatedActiveTimetable = false;
            if (target.action == QiangzhiSource.SyncTarget.Action.SAVE_ARCHIVE) {
                // 历史学期：合并进归档里该学期的既有数据，不动当前学期及其同步时间。
                Timetable existing = SemesterArchive.loadSemester(appContext, target.semesterId);
                merged = TimetableStore.merge(
                        existing != null ? existing : new Timetable(), result.timetable);
                if (!SemesterArchive.saveSemester(appContext, merged, false)) {
                    fail("历史课表写入归档失败");
                    return;
                }
            } else {
                Timetable currentActive = TimetableStore.load(appContext);
                String currentActiveId = currentActive != null && currentActive.semester != null
                        && currentActive.semester.id != null ? currentActive.semester.id : "";
                // 后台自动检查不擅自切走用户手动停留的自建/历史学期，只静默更新目标归档
                boolean keepActivePointer = backgroundMode
                        && !currentActiveId.isEmpty()
                        && !currentActiveId.equals(target.semesterId);
                Timetable before = target.semesterId.equals(currentActiveId)
                        ? currentActive : SemesterArchive.loadSemester(appContext, target.semesterId);
                if (before == null) before = new Timetable();

                int oldJwCount = countJwCourses(before);
                int newJwCount = countJwCourses(result.timetable);
                boolean bgDropBlocked = backgroundMode && oldJwCount >= 2 && newJwCount < oldJwCount
                        && (newJwCount * 3 <= oldJwCount * 2 || result.failedWeekExpr > 0 || !result.warnings.isEmpty());
                boolean fgSevereDropBlocked = !backgroundMode && oldJwCount >= 3 && newJwCount > 0
                        && newJwCount * 2 <= oldJwCount;
                if (bgDropBlocked || fgSevereDropBlocked) {
                    DiagLog.log(appContext, "sync", "课表记录异常减少(" + oldJwCount + "→" + newJwCount
                            + ", bg=" + backgroundMode + ")，已保留原课表");
                    fail("返回的课表记录异常偏少（" + oldJwCount + "→" + newJwCount + " 门），已保留原课表，请核对后重试");
                    return;
                }

                // 课程数减少前先保留最近一次完整课表快照，由 TimetableStore 统一管理生命周期（#140）
                if (oldJwCount > 0 && newJwCount < oldJwCount) {
                    if (!TimetableStore.saveLastGoodSnapshot(appContext, before)) {
                        fail("课表记录减少且无法保存原课表快照，已保留原数据");
                        return;
                    }
                }

                merged = TimetableStore.merge(before, result.timetable);
                lastTimetableDiff = SyncDiff.summarize(before, merged);
                if (isStale()) {
                    finishSuperseded("课表写入前任务已停止");
                    return;
                }
                if (!SemesterArchive.saveSemester(appContext, merged, !keepActivePointer)) {
                    fail("课表写入本地失败");
                    return;
                }
                updatedActiveTimetable = !keepActivePointer;
                // 独立判断是否发送调课通知：即使当前正在浏览历史学期（keepActivePointer=true），
                // 后台更新了本学期归档并检测到变动，也必须发送调课通知，不能永久漏发（#143）。
                if (notifyTimetableDiff && lastTimetableDiff != null && !lastTimetableDiff.isEmpty()) {
                    Notify.scheduleChanged(appContext, lastTimetableDiff);
                }
                if (updatedActiveTimetable && notifyTimetableDiff) {
                    CalendarSyncManager.syncIfEnabledAsync(appContext);
                    ClassReminder.reschedule(appContext);
                    ClassWidget.updateAll(appContext);
                }
            }
            LAST_COMMITTED_SEQ.put(scope, requestSeq);
            markSessionValidLocked();
        }
        SemesterArchive.unifyColors(appContext);
        long nowTs = System.currentTimeMillis();
        Prefs.setSemesterSyncedAt(appContext, target.semesterId, nowTs);
        if (updatedActiveTimetable) {
            Prefs.setLastSyncTime(appContext, now());
        }
        dlog("Timetable saved: " + merged.courses.size()
                + " courses (" + result.rawRecords + " records, activeUpdated=" + updatedActiveTimetable + ")");
        Prefs.setPortalSession(appContext, true);
        finishSuccess(merged.courses.size());
    }

    private static int countJwCourses(Timetable t) {
        if (t == null || t.courses == null) return 0;
        int n = 0;
        for (Timetable.Course c : t.courses) {
            if (c != null && Timetable.SOURCE_JWGLXT.equals(c.source)) n++;
        }
        return n;
    }

    private void extractGrades() {
        CookieManager.getInstance().flush();
        // 刚经由隐藏 WebView 自动登录完成时，WebView 内已持有最新内存 Cookie 与长连接，
        // 直接在 WebView 内发同源 XHR 避免 CookieManager 异步落盘竞态与额外建连。
        if (sdjtu != null && sdjtu.usedAutoLogin()) {
            extractGradesViaWebView();
            return;
        }
        String activeBase = sdjtu != null ? sdjtu.currentBase() : Prefs.sdjtuAcademicBase(appContext);
        SdjtuDirectGrades.fetchAsync(appContext, activeBase, directCancelled, outcome -> {
            if (isStale() || isSessionSuperseded()) {
                finishSuperseded("忽略已过期的登录后直连成绩响应 seq=" + requestSeq);
                return;
            }
            dlog("GRADE_DIRECT(post): " + outcome.status + " " + outcome.detail);
            switch (outcome.status) {
                case SUCCESS:
                    saveGrades(outcome.grades);
                    return;
                case EMPTY_CONFIRMED:
                    fail("成绩表是空的：这个账号暂时还没有成绩", false);
                    return;
                case NO_PERMISSION:
                    fail("教务系统没开放成绩查询（可能评教没做完或查询未开放），在教务网页里能查到后再同步", false);
                    return;
                case PARTIAL:
                    fail("成绩记录异常或超出上限，已保留上次完整成绩，请稍后重试", false);
                    return;
                case IP_BLOCKED:
                    fail(com.ecut.campus.data.PortalError.IP_BLOCKED_MESSAGE, false);
                    return;
                default:
                    handler.removeCallbacks(timeout);
                    handler.postDelayed(timeout, DATA_TIMEOUT_MS);
                    extractGradesViaWebView();
            }
        });
    }

    private void extractGradesViaWebView() {
        if (isStale() || isSessionSuperseded()) {
            finishSuperseded("忽略已过期的 WebView 成绩同步 seq=" + requestSeq);
            return;
        }
        if (webView == null) return;
        evaluateGradeScript(QiangzhiGrades.extractionJs());
    }

    private void evaluateGradeScript(String script) {
        if (webView == null || isStale()) return;
        if (isSessionSuperseded()) {
            finishSuperseded("成绩会话已更新");
            return;
        }
        webView.evaluateJavascript(script, raw -> {
            if (isStale() || isSessionSuperseded()) {
                finishSuperseded("忽略已过期的 WebView 成绩响应 seq=" + requestSeq);
                return;
            }
            String html = WebShellActivity.unwrapJsString(raw);
            if ("__LOADING__".equals(html)) {
                handler.postDelayed(() -> evaluateGradeScript(QiangzhiGrades.pollJs()), 100);
                return;
            }
            if ("__NOPERM__".equals(html)) {
                fail("教务系统没开放成绩查询（可能评教没做完或查询未开放），在教务网页里能查到后再同步");
                return;
            }
            if (html != null && html.startsWith("__PARTIAL__:")) {
                dlog("GRADE_PARTIAL: " + html);
                fail("成绩分页未完整加载，已保留上次完整成绩，请稍后重试", false);
                return;
            }
            if (html != null && html.startsWith("NOTABLE") && retrySdjtuAfterMissingTable()) return;
            if (html == null || html.isEmpty() || html.startsWith("ERR:") || html.startsWith("NOTABLE")) {
                // 请求失败、空白页和导航中断都不能证明会话失效。
                captureParseSnapshotThenFail("成绩页未完整返回，已保留上次成绩，请重试", false, html);
                return;
            }
            QiangzhiGrades.ParseResult pr = QiangzhiGrades.parseHtmlDetailed(html);
            if (pr.malformed) {
                fail("成绩表列结构异常，已保留上次完整成绩", false);
                return;
            }
            if (pr.truncated) {
                dlog("GRADE_TRUNCATED: page, size or row limit");
                fail("成绩页数、大小或记录数超出解析上限，已保留上次完整成绩", false);
                return;
            }
            Grades parsed = pr.grades;
            dlog("GRADE_ROWS(qiangzhi): " + html.length() + " chars, courses="
                    + parsed.totalCourseCount() + ", semesters=" + parsed.semesters.size());
            if (parsed.totalCourseCount() <= 0) {
                String msg = html.contains("dataList") ? "成绩表是空的：这个账号暂时还没有成绩"
                        : "成绩解析为空，请稍后重试";
                captureParseSnapshotThenFail(msg, false, html);
                return;
            }
            saveGrades(parsed);
        });
    }

    private boolean retrySdjtuAfterMissingTable() {
        if (sdjtu == null || !sdjtu.reopenPortalForMissingTable()) return false;
        dataRequested = false;
        handler.removeCallbacks(timeout);
        handler.postDelayed(timeout, SDJTU_NAVIGATION_TIMEOUT_MS);
        return true;
    }

    private void saveGrades(Grades parsed) {
        if (isStale()) { finishSuperseded("丢弃过期成绩同步响应（epoch/凭据已变更） seq=" + requestSeq); return; }
        String scope = "GRADES";
        synchronized (COMMIT_LOCK) {
            if (isStale() || isScopeSuperseded(scope)) {
                finishSuperseded("丢弃过期成绩同步响应 seq=" + requestSeq);
                return;
            }
            // 教务成绩是全量权威数据。先算出增量差异，必须等写盘成功后再更新未读键与发通知。
            parsed.updatedAt = new SimpleDateFormat(
                    "yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(new Date());
            parsed.recomputeAll();
            boolean wasDemo = Prefs.isGradesDemo(appContext);
            java.util.List<Grades.CourseGrade> fresh = java.util.Collections.emptyList();
            java.util.List<String> newKeys = java.util.Collections.emptyList();
            try {
                if (!wasDemo) {
                    Grades before = backgroundMode
                            ? GradesStore.loadForBackground(appContext) : GradesStore.load(appContext);
                    if (backgroundMode && parsed.totalCourseCount() < before.totalCourseCount()) {
                        fail("后台返回的成绩数量减少，已保留本机成绩，请手动同步核对");
                        return;
                    }
                    fresh = com.ecut.campus.data.GradeDiff.newGrades(before, parsed);
                    if (!fresh.isEmpty()) {
                        newKeys = com.ecut.campus.data.GradeDiff.newKeys(before, parsed);
                    }
                }
            } catch (Exception e) {
                if (backgroundMode) {
                    fail("无法核验原成绩，已跳过后台覆盖");
                    return;
                }
                Log.w(TAG, "grade diff failed", e);
            }
            if (isStale()) {
                finishSuperseded("成绩写入前任务已停止");
                return;
            }
            if (!GradesStore.save(appContext, parsed)) {
                fail("成绩写入本地失败");
                return;
            }
            LAST_COMMITTED_SEQ.put(scope, requestSeq);
            markSessionValidLocked();
            if (wasDemo) {
                Prefs.setNewGradeKeys(appContext, java.util.Collections.emptySet());
                Notify.cancelNewGrades(appContext);
            } else {
                // 先迁移旧版未读键（M1 / sem|M1 → sem|M1|examType），再清除真正被教务撤回的无效键（#130）
                java.util.Set<String> oldKeys = Prefs.newGradeKeys(appContext);
                java.util.Set<String> migrated = com.ecut.campus.data.GradeDiff.migrateAndPruneUnreadKeys(oldKeys, parsed);
                boolean changed = !migrated.equals(oldKeys);
                if (!fresh.isEmpty()) {
                    migrated.addAll(newKeys);
                    Prefs.setNewGradeKeys(appContext, migrated);
                    Notify.newGrades(appContext, fresh);
                } else if (changed) {
                    Prefs.setNewGradeKeys(appContext, migrated);
                    if (migrated.isEmpty()) {
                        Notify.cancelNewGrades(appContext);
                    } else if (migrated.size() < oldKeys.size()) {
                        // 部分成绩被撤回但仍有其他未读成绩：静默更新通知内容，不取消剩余未读提醒（#148）
                        java.util.List<Grades.CourseGrade> remaining =
                                com.ecut.campus.data.GradeDiff.coursesForKeys(parsed, migrated);
                        Notify.updateUnreadGradesSilently(appContext, remaining);
                    }
                }
            }
        }
        Prefs.setGradesDemo(appContext, false);
        Prefs.setLastSyncTime(appContext, now());
        dlog("Grades replaced: " + parsed.totalCourseCount()
                + " courses in " + parsed.semesters.size() + " semesters");
        Prefs.setPortalSession(appContext, true);
        finishSuccess(parsed.totalCourseCount());
    }

    private void finishSuccess(int count) {
        if (finished) return;
        synchronized (COMMIT_LOCK) {
            markSessionValidLocked();
        }
        if (sdjtu != null) sdjtu.success();
        finished = true;
        Prefs.setSessionExpired(appContext, false);
        long nowMs = android.os.SystemClock.elapsedRealtime();
        timing.mark("data", nowMs);
        DiagLog.log(appContext, "sync", kind.label + " 成功: " + count
                + " · " + timing.formatSummary(nowMs));
        if (kind == Kind.TIMETABLE && updatedActiveTimetable) {
            Prefs.setTimetableSyncedAt(appContext, System.currentTimeMillis());
        }
        if (kind == Kind.GRADES) Prefs.setGradesSyncedAt(appContext, System.currentTimeMillis());
        cleanup();
        callback.onSuccess(count);
    }

    private void dlog(String m) {
        Log.i(TAG, DiagLog.scrub(m));
        DiagLog.log(appContext, "sync", m);
    }

    /** 解析失败时在释放 WebView 前抓一份脱敏页面结构快照，方便学校改版时直接做成测试用例。 */
    private void captureParseSnapshotThenFail(String message, boolean loginRequired, String rawHint) {
        if (finished) return;
        if (webView == null) {
            DiagLog.saveParseFailureSnapshot(appContext, kind.name(), message, "", rawHint);
            fail(message, loginRequired);
            return;
        }
        try {
            webView.evaluateJavascript(com.ecut.campus.data.PageSample.collectJs(), raw -> {
                if (finished) return;
                String sample = WebShellActivity.unwrapJsString(raw);
                DiagLog.saveParseFailureSnapshot(appContext, kind.name(), message, sample, rawHint);
                fail(message, loginRequired);
            });
        } catch (Throwable t) {
            DiagLog.saveParseFailureSnapshot(appContext, kind.name(), message, "", rawHint);
            fail(message, loginRequired);
        }
    }

    private void fail(String message) {
        fail(message, false);
    }

    private void fail(String message, boolean loginRequired) {
        if (finished) return;
        // 若更晚的同步已成功刷新会话，或凭据/数据代次已变更，绝不允许旧失败请求污染登录状态或弹重登引导（#142）
        if (isSessionSuperseded() || isStale()) {
            finishSuperseded("忽略已被更新请求取代的失败响应 seq=" + requestSeq + " msg=" + message);
            return;
        }
        finished = true;
        Log.w(TAG, kind.label + " failed: " + message);
        DiagLog.log(appContext, "sync", kind.label + " 失败: " + message
                + " · " + timing.formatSummary(android.os.SystemClock.elapsedRealtime()));
        if (loginRequired || (message != null && message.contains("登录已失效"))) {
            Prefs.setPortalSession(appContext, false);
            Prefs.setSessionExpired(appContext, true);
        }
        cleanup();
        if (loginRequired) callback.onLoginRequired(message);
        else callback.onFailure(message);
    }

    private void cleanup() {
        directCancelled.set(true);
        if (sdjtu != null) sdjtu.stop();
        handler.removeCallbacksAndMessages(null);
        if (webView != null) {
            webView.setWebViewClient(new WebViewClient());
            webView.setWebChromeClient(null);
            webView.stopLoading();
            CookieManager.getInstance().flush();
            if (webView.getParent() instanceof android.view.ViewGroup) {
                ((android.view.ViewGroup) webView.getParent()).removeView(webView);
            }
            webView.loadUrl("about:blank");
            webView.destroy();
            webView = null;
        }
    }

    /** Activity 销毁时静默取消，不触发失败回调，避免向已销毁页面弹 Toast。 */
    // Worker 停止可能早于主线程处理 cancel，先中止响应读取。
    void stopReading() { directCancelled.set(true); }

    public void cancel() {
        if (finished) return;
        finished = true;
        cleanup();
    }

    /** 请求已被更新的同步替代或本地已重置：释放资源并通知调用方解除加载态（#131）。 */
    private void finishSuperseded(String reason) {
        if (finished) return;
        finished = true;
        dlog(reason);
        cleanup();
        handler.post(callback::onSuperseded);
    }

    private static String now() {
        return new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date());
    }
}
