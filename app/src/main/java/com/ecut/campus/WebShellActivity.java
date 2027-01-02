package com.ecut.campus;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Message;
import android.util.Log;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.ecut.campus.data.PageSample;
import com.ecut.campus.data.SemesterArchive;
import com.ecut.campus.data.SyncDiff;
import com.ecut.campus.data.TermStartProbe;
import com.ecut.campus.data.QiangzhiGrades;
import com.ecut.campus.data.QiangzhiSource;
import com.ecut.campus.data.SdjtuPortal;
import com.ecut.campus.data.Timetable;
import com.ecut.campus.data.SemesterMetaPolicy;

import org.json.JSONTokener;


/** 山东交通学院统一门户、教务页面与手动课表导入。 */
public class WebShellActivity extends AppCompatActivity {

    private static final String TAG = "WebShell";
    public static final String EXTRA_TARGET_KEY = "target_key";
    /** 可选：进入页面后在底部浮窗显示的提示。 */
    public static final String EXTRA_HINT = "hint";
    static final String EXTRA_LOCATE_STUDY = "locate_study";
    static final String EXTRA_STUDY_SAVED = "study_saved";
    static final String EXTRA_RETURN_AFTER_SDJTU_LOGIN = "return_after_sdjtu_login";
    static final String EXTRA_LOGIN_PROMPT = "login_prompt";
    /** 手动登录/前往验证时设为 true：不在可见门户页自动提交已保存密码，避免误提错误密码触发验证码或锁号。 */
    static final String EXTRA_MANUAL_AUTH = "manual_auth";

    static final int REQ_SDJTU_TIMETABLE = 4071;
    static final int REQ_SDJTU_GRADES = 4072;

    static final String MANUAL_PORTAL_PROMPT =
            "登录统一门户后，请点击进入「教务系统」，待教务页面加载完成后再返回应用，登录状态才会生效。";
    private static final String MANUAL_PORTAL_HINT =
            "登录统一门户后，请点击进入「教务系统」，页面加载完成后返回即可。";

    /** 纯逻辑判断：未登录（或会话已过期）且无法使用自动登录时，先走手动登录。 */
    static boolean shouldOpenManualLoginFirst(boolean hasSession, boolean sessionExpired,
                                              boolean hasSavedCredentials, boolean autoLoginPaused) {
        boolean sessionReady = hasSession && !sessionExpired;
        boolean canAutoLogin = hasSavedCredentials && !autoLoginPaused;
        return !sessionReady && !canAutoLogin;
    }

    /** 未登录且无法自动登录时，点击同步应直接引导登录，而不是后台空等失败。 */
    static boolean needsManualLoginFirst(android.content.Context ctx) {
        return shouldOpenManualLoginFirst(
                Prefs.hasPortalSession(ctx),
                Prefs.sessionExpired(ctx),
                SdjtuCredentials.isSaved(ctx),
                SdjtuAutoLogin.isPaused(ctx));
    }

    /** 设置页「手动登录」：先弹框提示操作步骤与隐私说明，再打开统一门户。 */
    static void openManualPortal(Activity caller) {
        if (caller.isFinishing() || caller.isDestroyed()) return;
        GaugeDialog.info(caller, "PORTAL · 统一门户", "登录提示",
                MANUAL_PORTAL_PROMPT + "\n\n登录后数据仅保存在本机，继续即表示您已阅读并同意《隐私政策》。",
                "前往登录", () -> openManualPortalDirect(caller),
                "取消",
                "隐私政策", () -> PrivacyConsent.showFullPolicy(caller));
    }

    /** 直接打开统一门户进行手动登录/验证（禁用该页面自动填密，避免错误密码重复提交触发验证码）。 */
    static void openManualPortalDirect(Activity caller) {
        if (caller.isFinishing() || caller.isDestroyed()) return;
        Intent portal = new Intent(caller, WebShellActivity.class);
        portal.putExtra(EXTRA_TARGET_KEY, "login");
        portal.putExtra(EXTRA_MANUAL_AUTH, true);
        portal.putExtra(EXTRA_HINT, MANUAL_PORTAL_HINT);
        caller.startActivity(portal);
    }

    /** 同步前需要登录：若因自动登录密码错误/锁号/验证码触发，先给出精准纸墨提示卡；否则打开统一门户并进入教务后自动返回继续同步。 */
    static void startManualLoginForSync(Activity caller, int requestCode, String syncLabel,
                                        @Nullable String reason) {
        if (caller.isFinishing() || caller.isDestroyed()) return;
        if (SdjtuAutoLogin.isWrongCredentialsMessage(reason)) {
            GaugeDialog.info(caller, "AUTO LOGIN · 校验失败", "账号或密码错误",
                    "统一门户提示账号或密码错误，已暂停自动登录，避免多次重试触发验证码或锁号。请重新核对并保存后重试。",
                    "修改账号密码", () -> SdjtuCredentialsDialog.show(caller, null),
                    "取消",
                    "手动登录", () -> launchManualLoginForSync(caller, requestCode, syncLabel, null));
            return;
        }
        if (SdjtuAutoLogin.isLockedMessage(reason)) {
            GaugeDialog.info(caller, "AUTO LOGIN · 账号受限", "账号已受限",
                    "学校统一门户提示账号已锁定或尝试次数过多，已暂停自动登录。请稍后或前往统一门户核对。",
                    "前往验证", () -> launchManualLoginForSync(caller, requestCode, syncLabel, null),
                    "取消",
                    "修改账号密码", () -> SdjtuCredentialsDialog.show(caller, null));
            return;
        }
        if (SdjtuAutoLogin.isCaptchaMessage(reason)) {
            GaugeDialog.info(caller, "AUTO LOGIN · 需验证码", "统一门户需要验证码",
                    "统一门户当前需要输入图形验证码（通常因多次密码错误触发），请先手动登录完成一次验证，完成后将自动继续同步。",
                    "前往验证", () -> launchManualLoginForSync(caller, requestCode, syncLabel, null),
                    "取消",
                    "修改账号密码", () -> SdjtuCredentialsDialog.show(caller, null));
            return;
        }
        launchManualLoginForSync(caller, requestCode, syncLabel, reason);
    }

    static void launchManualLoginForSync(Activity caller, int requestCode, String syncLabel,
                                         @Nullable String reason) {
        if (caller.isFinishing() || caller.isDestroyed()) return;
        String target = (syncLabel == null || syncLabel.isEmpty()) ? "数据" : syncLabel;
        String prompt = (reason != null && !reason.isEmpty() ? reason + "\n\n" : "")
                + "登录统一门户后，请点击进入「教务系统」，页面加载完成后会自动返回并继续同步" + target + "。";
        Intent portal = new Intent(caller, WebShellActivity.class);
        portal.putExtra(EXTRA_TARGET_KEY, "login");
        portal.putExtra(EXTRA_MANUAL_AUTH, true);
        portal.putExtra(EXTRA_RETURN_AFTER_SDJTU_LOGIN, true);
        portal.putExtra(EXTRA_LOGIN_PROMPT, prompt);
        portal.putExtra(EXTRA_HINT, "登录统一门户后，请点击进入「教务系统」，加载完成将自动返回同步。");
        caller.startActivityForResult(portal, requestCode);
    }

    static void offerSdjtuLogin(Activity caller, CampusSyncClient.Kind kind, String message) {
        if (caller.isFinishing() || caller.isDestroyed()) return;
        int req = kind == CampusSyncClient.Kind.TIMETABLE ? REQ_SDJTU_TIMETABLE : REQ_SDJTU_GRADES;
        if (SdjtuAutoLogin.isWrongCredentialsMessage(message)) {
            GaugeDialog.info(caller, "AUTO LOGIN · 校验失败", "账号或密码错误",
                    "统一门户提示账号或密码错误，已暂停自动登录，避免多次重试触发验证码或锁号。请重新核对并保存后重试。",
                    "修改账号密码", () -> SdjtuCredentialsDialog.show(caller, null),
                    "稍后",
                    "手动登录", () -> launchManualLoginForSync(caller, req, kind.label, null));
            return;
        }
        if (SdjtuAutoLogin.isLockedMessage(message) || SdjtuAutoLogin.isCaptchaMessage(message)) {
            boolean isCaptcha = SdjtuAutoLogin.isCaptchaMessage(message);
            GaugeDialog.info(caller,
                    isCaptcha ? "AUTO LOGIN · 需验证码" : "AUTO LOGIN · 账号受限",
                    isCaptcha ? "统一门户需要验证码" : "账号已受限",
                    isCaptcha
                            ? "统一门户当前需要输入图形验证码（通常因多次密码错误触发），请先前往统一门户完成一次手动登录，完成后将自动继续同步" + kind.label + "。"
                            : "学校统一门户提示账号已锁定或尝试次数过多，请稍后或前往统一门户核对。",
                    "前往验证", () -> launchManualLoginForSync(caller, req, kind.label, null),
                    "稍后",
                    "修改账号密码", () -> SdjtuCredentialsDialog.show(caller, null));
            return;
        }
        GaugeDialog.info(caller, "PORTAL · 登录统一门户", "请登录统一门户",
                message + "\n\n登录统一门户后请点击进入「教务系统」，页面加载完成后会自动返回并继续同步" + kind.label + "。",
                "前往验证", () -> launchManualLoginForSync(caller, req, kind.label, null),
                "稍后");
    }

    private WebView webView;
    private ProgressBar progress;
    private TextView webTitle;
    private MaterialButton toggleFitBtn;

    private WebView popupWindow;
    private String targetUrl;
    private ValueCallback<Uri[]> fileCallback;
    private static final int REQ_FILE = 3001;
    private int retryCount = 0;
    private boolean importing = false;
    private SdjtuAcademicPages sdjtuPages;
    private SdjtuAcademicPages.Feature academicFeature = SdjtuAcademicPages.Feature.PORTAL;
    private boolean webResumed;
    private boolean loginForStudySync, locatingStudy, academicNotified;
    private boolean ipBlockDialogShown;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        G.init(this);
        setContentView(R.layout.activity_web);
        EdgeToEdge.applyContent(this, true);
        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (popupWindow != null) {
                    closePopup();
                } else if (webView != null && webView.canGoBack()) {
                    webView.goBack();
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });

        webView = findViewById(R.id.webview);
        progress = findViewById(R.id.progress);
        webTitle = findViewById(R.id.web_title);
        toggleFitBtn = findViewById(R.id.btn_toggle_fit);

        View backBtn = findViewById(R.id.btn_web_back);
        if (backBtn != null) {
            backBtn.setOnClickListener(v -> finish());
        }
        View refreshBtn = findViewById(R.id.btn_web_refresh);
        if (refreshBtn != null) {
            refreshBtn.setOnClickListener(v -> {
                if (webView != null) webView.reload();
            });
        }
        View importBtn = findViewById(R.id.btn_import_page);
        importBtn.setOnClickListener(v -> importThisPage());

        configureWebView();
        bindIntent(getIntent(), savedInstanceState == null);
    }

    private void bindIntent(Intent intent, boolean showPrompt) {
        if (intent == null) return;
        if (sdjtuPages != null) {
            sdjtuPages.destroy();
            sdjtuPages = null;
        }
        academicNotified = false;
        ipBlockDialogShown = false;
        retryCount = 0;

        String key = intent.getStringExtra(EXTRA_TARGET_KEY);
        academicFeature = SdjtuAcademicPages.Feature.fromTarget(key);
        loginForStudySync = intent.getBooleanExtra(EXTRA_RETURN_AFTER_SDJTU_LOGIN, false);
        locatingStudy = isAcademicLookup() && intent.getBooleanExtra(EXTRA_LOCATE_STUDY, false);
        boolean manualAuth = intent.getBooleanExtra(EXTRA_MANUAL_AUTH, false);

        toggleFitBtn.setEnabled(true);
        sdjtuPages = new SdjtuAcademicPages(webView, academicFeature, loginForStudySync, locatingStudy, manualAuth, new SdjtuAcademicPages.Listener() {
            @Override public void onAcademic() {
                CookieManager.getInstance().flush();
                if (loginForStudySync) {
                    setResult(RESULT_OK);
                    if (!academicNotified) {
                        academicNotified = true;
                        GaugeNotice.show(WebShellActivity.this, "已进入教务系统，正在继续同步…");
                    }
                    finish();
                    return;
                }
                if (!academicNotified) {
                    academicNotified = true;
                    View hintBox = findViewById(R.id.web_hint);
                    if (hintBox != null) hintBox.setVisibility(View.GONE);
                    FirstLoginSync.triggerIfEligible(getApplicationContext());
                    GaugeNotice.showLong(WebShellActivity.this, "已进入教务系统，登录状态已保存，现在可以返回了");
                }
                if (!isAcademicLookup()) findViewById(R.id.btn_import_page).setVisibility(View.VISIBLE);
            }

            @Override public void onStage(String stage) {
                if (locatingStudy) return;
                TextView info = findViewById(R.id.web_hint_text);
                if ("form".equals(stage)) {
                    findViewById(R.id.web_hint).setVisibility(View.GONE);
                } else if ("official".equals(stage)) {
                    info.setText("如有多份培养方案，请先在教务页面选择自己的专业或方案。");
                } else if ("plan".equals(stage) || "results".equals(stage)) {
                    findViewById(R.id.web_hint).setVisibility(View.GONE);
                }
            }
        });

        String title = loginForStudySync ? "山东交通学院统一门户"
                : isAcademicLookup() ? academicFeature.title : SdjtuPortal.NAME;
        if (webTitle != null) webTitle.setText(title);
        targetUrl = initialUrl(key);

        String hint = intent.getStringExtra(EXTRA_HINT);
        View hintBox = findViewById(R.id.web_hint);
        if (hintBox != null) {
            if (hint != null && !hint.isEmpty()) {
                ((android.widget.TextView) findViewById(R.id.web_hint_text)).setText(hint);
                hintBox.setAlpha(1f);
                hintBox.setVisibility(View.VISIBLE);
                hintBox.setTranslationY(dpPx(120));
                hintBox.animate().translationY(0f).setStartDelay(400).setDuration(320)
                        .setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)).start();
                findViewById(R.id.web_hint_close).setOnClickListener(v ->
                        hintBox.animate().translationY(hintBox.getHeight() + dpPx(32)).alpha(0f)
                                .setStartDelay(0).setDuration(220)
                                .withEndAction(() -> hintBox.setVisibility(View.GONE)).start());
            } else {
                hintBox.setVisibility(View.GONE);
            }
        }

        if (locatingStudy) {
            toggleFitBtn.setVisibility(View.VISIBLE);
            toggleFitBtn.setText("读取此页");
            toggleFitBtn.setOnClickListener(v -> captureStudy());
        } else if (isAcademicLookup()) {
            toggleFitBtn.setVisibility(View.VISIBLE);
            toggleFitBtn.setText(academicFeature == SdjtuAcademicPages.Feature.ROOMS ? "定位查询" : "定位方案");
            toggleFitBtn.setOnClickListener(v -> sdjtuPages.start(true));
        } else {
            toggleFitBtn.setVisibility(View.GONE);
            toggleFitBtn.setOnClickListener(null);
        }
        findViewById(R.id.btn_import_page).setVisibility(View.GONE);

        if (webView != null && targetUrl != null && !targetUrl.isEmpty()) {
            webView.loadUrl(targetUrl);
        }

        if (showPrompt) {
            String loginPrompt = intent.getStringExtra(EXTRA_LOGIN_PROMPT);
            if (loginPrompt != null && !loginPrompt.isEmpty()) {
                GaugeDialog.info(this, "PORTAL · 登录提示", "登录提示", loginPrompt, "知道了", null, null);
            }
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent == null) return;
        setIntent(intent);
        bindIntent(intent, true);
    }

    private void captureStudy() {
        SdjtuAcademicPages pages = sdjtuPages;
        if (pages == null || academicFeature == null) return;
        SdjtuStudyStore.Query guard = new SdjtuStudyStore.Query(this, academicFeature);
        toggleFitBtn.setEnabled(false);
        pages.capture(result -> {
            if (isFinishing() || isDestroyed() || pages != sdjtuPages) return;
            toggleFitBtn.setEnabled(true);
            if (!guard.current(this)) return;
            boolean hasEntry = SdjtuStudyRoute.remember(this, academicFeature, result.optString("entryPage"));
            if ("done".equals(result.optString("stage"))) {
                if (SdjtuStudyStore.save(this, academicFeature, result.optJSONObject("data"), System.currentTimeMillis())) {
                    if (academicFeature == SdjtuAcademicPages.Feature.EXAMS) {
                        ExamReminder.reschedule(getApplicationContext());
                        ClassWidget.updateAll(getApplicationContext());
                        ClassReminder.reschedule(getApplicationContext());
                        NextClassNotice.update(getApplicationContext());
                        CalendarSyncManager.syncExamsIfEnabledAsync(getApplicationContext());
                    }
                    setResult(RESULT_OK, new Intent().putExtra(EXTRA_STUDY_SAVED, true));
                    finish();
                } else GaugeNotice.show(this, "本次结果未能保存，请重试。");
            } else if (hasEntry) {
                setResult(RESULT_OK);
                finish();
            } else {
                GaugeNotice.showLong(this, "请先在教务页面打开对应功能并显示查询结果，再点「读取此页」。");
            }
        });
    }

    private boolean isAcademicLookup() {
        return academicFeature != SdjtuAcademicPages.Feature.PORTAL;
    }

    private String initialUrl(String key) {
        if (locatingStudy) {
            return SdjtuPortal.STUDENT_HOME;
        }
        if (loginForStudySync || "login".equals(key) || "portal".equals(key)) {
            return SdjtuPortal.LOGIN;
        }
        if (Prefs.hasPortalSession(this) && ("timetable".equals(key) || "grades".equals(key))) {
            String base = SdjtuPortal.academicBase(SdjtuPortal.studentHome(Prefs.sdjtuAcademicBase(this)));
            if (SdjtuPortal.isSchoolUrl(base)) {
                return base + ("timetable".equals(key) ? QiangzhiSource.TIMETABLE_PATH : QiangzhiGrades.GRADES_PATH);
            }
        }
        return SdjtuPortal.LOGIN;
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configureWebView() {
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setUserAgentString(s.getUserAgentString().replace("; wv", ""));

        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setSavePassword(false);
        s.setSaveFormData(false);
        webView.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                sdjtuPages.stop();
                findViewById(R.id.btn_import_page).setVisibility(View.GONE);
                progress.setVisibility(View.VISIBLE);
                progress.setProgress(0);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                progress.setVisibility(View.GONE);
                if (webResumed && SdjtuPortal.isSchoolUrl(url)) {
                    sdjtuPages.start(false);
                    checkIpBlockedNotice(view);
                }
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request,
                                            android.webkit.WebResourceResponse errorResponse) {
                if (request.isForMainFrame() && errorResponse != null && errorResponse.getStatusCode() == 403
                        && SdjtuPortal.isSchoolUrl(request.getUrl().toString())) {
                    // 仅当页面正文确实命中学校 IP 限制提示时才弹窗，避免将其他 403 页面误判为 IP 被封。
                    view.postDelayed(() -> checkIpBlockedNotice(view), 180);
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                if ("about:blank".equals(url) && !request.isForMainFrame()) return false;
                if (SdjtuPortal.isSchoolUrl(url)) return false;
                if (request.isForMainFrame()) GaugeNotice.show(WebShellActivity.this, "仅支持校内 HTTPS 页面");
                return true;
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        WebResourceError error) {
                if (request.isForMainFrame()) {
                    Log.w(TAG, "main frame error: " + error.getDescription());
                    retryOnce();
                }
            }

            @Override
            public void onReceivedSslError(WebView view, android.webkit.SslErrorHandler handler,
                                           android.net.http.SslError error) {
                handler.cancel();
                if (!isFinishing() && !isDestroyed()) {
                    GaugeNotice.showLong(WebShellActivity.this, "学校页面证书校验失败，已拦截不安全连接");
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                progress.setProgress(newProgress);
                if (newProgress >= 100) progress.setVisibility(View.GONE);
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog,
                                          boolean isUserGesture, Message resultMsg) {
                if (popupWindow != null) closePopup();
                WebView temp = new WebView(WebShellActivity.this);
                popupWindow = temp;
                temp.getSettings().setAllowFileAccess(false);
                temp.getSettings().setAllowContentAccess(false);
                temp.getSettings().setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
                temp.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
                temp.setWebViewClient(new WebViewClient() {
                    private void open(String url) {
                        if (temp != popupWindow || url == null || url.isEmpty() || "about:blank".equals(url)) return;
                        closePopup();
                        if (SdjtuPortal.isSchoolUrl(url)) webView.loadUrl(url);
                    }

                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                        if (request.isForMainFrame()) open(request.getUrl().toString());
                        return true;
                    }

                    @Override
                    public void onPageStarted(WebView v, String url, Bitmap icon) {
                        open(url);
                    }
                });
                WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(temp);
                resultMsg.sendToTarget();
                return true;
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> cb,
                                             FileChooserParams params) {
                if (fileCallback != null) {
                    fileCallback.onReceiveValue(null);
                    fileCallback = null;
                }
                fileCallback = cb;
                try {
                    startActivityForResult(params.createIntent(), REQ_FILE);
                } catch (Exception e) {
                    fileCallback = null;
                    return false;
                }
                return true;
            }
        });
    }

    private void closePopup() {
        if (popupWindow == null) return;
        WebView temp = popupWindow;
        popupWindow = null;
        temp.setWebViewClient(new WebViewClient());
        temp.stopLoading();
        // A popup WebView is never attached, so schedule destruction on the UI thread.
        new android.os.Handler(android.os.Looper.getMainLooper()).post(temp::destroy);
    }

    private void importThisPage() {
        if (importing || webView == null || !SdjtuPortal.isSchoolUrl(webView.getUrl())) return;
        importing = true;
        GaugeNotice.show(this, "正在读取强智教务课表…");
        webView.evaluateJavascript(QiangzhiSource.extractionJs(null, null), raw -> {
            importing = false;
            if (webView == null || isFinishing() || !SdjtuPortal.isSchoolUrl(webView.getUrl())) return;
            QiangzhiSource.Result res = QiangzhiSource.parseHtml(unwrapJsString(raw));
            if (res.failedWeekExpr > 0) {
                GaugeNotice.showLong(this, "部分课程周次无法识别，已保留本地课表");
                return;
            }
            if (!res.ok()) {
                showUnsupported();
                return;
            }
            probeTermStart(res, () -> showImportPreview(res));
        });
    }

    private void probeTermStart(QiangzhiSource.Result res, Runnable next) {
        SemesterMetaPolicy.fillSdjtuStartDate(res.timetable);
        String have = res.timetable.semester.startDate;
        if (have != null && !have.isEmpty()) { next.run(); return; }
        webView.evaluateJavascript(TermStartProbe.probeJs(res.timetable.semester.id), raw -> {
            if (webView == null || isFinishing()) return;
            String monday = TermStartProbe.detect(unwrapJsString(raw), WeekMath.todayDateLabel());
            DiagLog.log(this, "import", "开学日探测: " + (monday.isEmpty() ? "没找到" : monday));
            if (!monday.isEmpty()) res.timetable.semester.startDate = monday;
            next.run();
        });
    }

    private void showImportPreview(QiangzhiSource.Result res) {
        android.content.Context app = getApplicationContext();
        Bg.io(() -> {
            try {
                return SemesterArchive.withArchiveLock(() -> new TimetableFiles.ImportPlan(app, res.timetable));
            } catch (Exception e) {
                DiagLog.error(app, "import", "无法生成网页课表预览", e);
                return null;
            }
        }, plan -> {
            if (isFinishing() || isDestroyed()) return;
            if (plan == null) {
                GaugeNotice.showLong(this, "无法读取本地课表，已停止导入");
                return;
            }
            confirmImport(res, plan);
        });
    }

    private void confirmImport(QiangzhiSource.Result res, TimetableFiles.ImportPlan plan) {
        boolean otherSemester = plan.historical();
        Timetable merged = plan.merged;
        SemesterMetaPolicy.fillSdjtuStartDate(merged);
        String diff = SyncDiff.summarize(plan.previous == null ? new Timetable() : plan.previous, merged);
        StringBuilder msg = new StringBuilder();
        String semName = res.timetable.semester.name;
        msg.append("学期：").append(semName == null || semName.isEmpty() ? "没认出来（沿用当前学期）" : semName).append('\n');
        msg.append("共 ").append(res.courseCount).append(" 门课：");
        int shown = 0;
        for (Timetable.Course c : res.timetable.courses) {
            if (shown == 12) { msg.append(" 等"); break; }
            if (shown > 0) msg.append("、");
            msg.append(c.name);
            shown++;
        }
        com.ecut.campus.data.ImportCheck.Result check = com.ecut.campus.data.ImportCheck.check(res.timetable);
        String crowd = com.ecut.campus.data.ImportCheck.warning(check);
        if (!crowd.isEmpty()) {
            msg.append("\n\n").append(crowd);
            DiagLog.log(this, "import", "自检: 拥挤时段 " + check.crowdedSlots + " 最多同时 " + check.maxTogether
                    + " 门 · 最大节次 " + check.maxSection);
        }
        boolean offerLog = !crowd.isEmpty();
        if (diff != null && !diff.isEmpty()) msg.append("\n\n和现在的课表相比：\n").append(diff);
        String start = merged.semester.startDate;
        msg.append("\n\n第 1 周周一：").append(start == null || start.isEmpty()
                ? "没从教务读到，导入后请在课表设置里选一下" : start);
        if (otherSemester) msg.append("\n\n这不是当前学期，会存到历史学期里，当前课表不变。");
        msg.append("\n\n导入会替换之前从教务导入的课程，你自己添加的课程会保留。");
        android.content.Context app = getApplicationContext();
        Runnable doImport = () -> Bg.io(() -> {
            try {
                return plan.saveFromPortal(app);
            } catch (Exception e) {
                DiagLog.error(app, "import", "网页课表写入失败", e);
                return "课表写入失败，请重试";
            }
        }, error -> {
            if (error.isEmpty()) {
                SemesterArchive.unifyColors(app);
                ClassWidget.updateAll(app);
                ClassReminder.reschedule(app);
                NextClassNotice.update(app);
                if (!otherSemester) CalendarSyncManager.syncIfEnabledAsync(app);
                DiagLog.log(app, "import", "已导入 " + merged.courses.size() + " 门");
            }
            if (!isFinishing() && !isDestroyed()) {
                GaugeNotice.showLong(this, error.isEmpty() ? "已导入 " + res.courseCount + " 门课" : error);
            }
        });
        if (offerLog) {
            GaugeDialog.info(this, "IMPORT · 课表预览", "导入这份课表？", msg.toString(),
                    "导入", doImport, "取消", "反馈上游", this::exportPageSample);
        } else {
            GaugeDialog.info(this, "IMPORT · 课表预览", "导入这份课表？", msg.toString(),
                    "导入", doImport, "取消");
        }
    }

    private void showUnsupported() {
        if (isFinishing() || isDestroyed()) return;
        String msg = QiangzhiSource.EMPTY_HINT + "\n\n"
                + "可点「反馈上游」向原项目维护者提交适配反馈：会附一份页面结构样本，"
                + "只记网页用了哪些标签和字段名，不含姓名、学号等文字。";
        GaugeDialog.info(this, "IMPORT · 无法识别", "没读到课表", msg,
                "反馈上游", this::exportPageSample, "关闭");
    }

    private void exportPageSample() {
        if (webView == null) return;
        webView.evaluateJavascript(PageSample.collectJs(), raw -> {
            String sample = PageSample.sanitize(unwrapJsString(raw));
            if (sample.isEmpty()) {
                GaugeNotice.show(this, "没能读取页面结构");
                return;
            }
            DiagLog.savePageSample(this, sample);
            DiagLog.log(this, "import", "已保存页面结构样本 " + sample.length() + " 字");
            DiagLog.upload(this);
        });
    }

    /** 将 evaluateJavascript 返回的 JSON 编码字符串还原为原始字符串 */
    static String unwrapJsString(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || "null".equals(trimmed) || "\"\"".equals(trimmed)) return "";
        try {
            Object val = new JSONTokener(trimmed).nextValue();
            return val != null ? val.toString() : "";
        } catch (Exception e) {
            if (trimmed.startsWith("\"") && trimmed.endsWith("\"") && trimmed.length() >= 2) {
                return trimmed.substring(1, trimmed.length() - 1)
                        .replace("\\\"", "\"")
                        .replace("\\\\", "\\");
            }
            return trimmed;
        }
    }

    private void checkIpBlockedNotice(WebView view) {
        if (view == null || ipBlockDialogShown || isFinishing() || isDestroyed()) return;
        view.evaluateJavascript(
                "(function(){return document.body&&document.body.innerText?document.body.innerText.slice(0,480):'';})()",
                raw -> {
                    if (isFinishing() || isDestroyed() || ipBlockDialogShown) return;
                    if (com.ecut.campus.data.PortalError.isIpBlocked(unwrapJsString(raw))) {
                        showIpBlockedNotice();
                    }
                });
    }

    private void showIpBlockedNotice() {
        if (ipBlockDialogShown || isFinishing() || isDestroyed()) return;
        ipBlockDialogShown = true;
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(com.ecut.campus.data.PortalError.IP_BLOCKED_TITLE)
                .setMessage(com.ecut.campus.data.PortalError.IP_BLOCKED_MESSAGE)
                .setNegativeButton("返回", (d, w) -> finish())
                .setPositiveButton("重新加载", (d, w) -> {
                    ipBlockDialogShown = false;
                    if (webView != null) webView.loadUrl(targetUrl);
                })
                .setOnCancelListener(d -> ipBlockDialogShown = false)
                .show();
    }

    private void retryOnce() {
        if (retryCount >= 2) return;
        retryCount++;
        webView.postDelayed(() -> {
            if (webView == null) return;
            String u = webView.getUrl();
            webView.loadUrl(SdjtuPortal.isSchoolUrl(u) ? u : targetUrl);
        }, 800);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_FILE && fileCallback != null) {
            Uri[] results = null;
            if (resultCode == Activity.RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int n = data.getClipData().getItemCount();
                    results = new Uri[n];
                    for (int i = 0; i < n; i++) {
                        results[i] = data.getClipData().getItemAt(i).getUri();
                    }
                } else if (data.getData() != null) {
                    results = new Uri[]{data.getData()};
                }
            }
            fileCallback.onReceiveValue(results);
            fileCallback = null;
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        webResumed = false;
        if (sdjtuPages != null) sdjtuPages.stop();
        if (webView != null) webView.onPause();
        CookieManager.getInstance().flush();
    }

    @Override
    protected void onResume() {
        super.onResume();
        webResumed = true;
        if (webView != null) webView.onResume();
        if (sdjtuPages != null && webView.getProgress() == 100) sdjtuPages.start(false);
    }

    @Override
    protected void onDestroy() {
        if (sdjtuPages != null) sdjtuPages.destroy();
        closePopup();
        CookieManager.getInstance().flush();
        if (webView != null) {
            webView.loadUrl("about:blank");
            if (webView.getParent() instanceof android.view.ViewGroup) {
                ((android.view.ViewGroup) webView.getParent()).removeView(webView);
            }
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    private float dpPx(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}
