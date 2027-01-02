package com.ecut.campus;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.ecut.campus.data.SemesterArchive;
import com.ecut.campus.data.Timetable;
import com.ecut.campus.data.TimetableStore;


public class MainActivity extends AppCompatActivity {

    static final String EXTRA_ACTION = "tangli_action";
    static final String EXTRA_VALUE = "tangli_value";

    private static final String INTERNAL_ACTION = "com.ecut.campus.InternalAction";

    static Intent internalAction(android.content.Context context) {
        return new Intent().setClassName(context, INTERNAL_ACTION);
    }

    static void launchAction(Activity from, String action, String value) {
        Intent i = internalAction(from);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra(EXTRA_ACTION, action);
        i.putExtra(EXTRA_VALUE, value);
        from.startActivity(i);
    }

    static final int TAB_TIMETABLE = 0;
    static final int TAB_SETTINGS = 1;

    private View campusFragment;
    private View settingsFragment;
    private TimetableView timetableView;
    private Timetable currentTimetable = new Timetable();
    private ScheduleSettings scheduleSettings = ScheduleSettings.createDefault();

    private CapsuleDock textDock;
    private DockBlurView dockBlur;
    private SettingsTab settings;
    private ViewGroup syncHost;
    private androidx.activity.OnBackPressedCallback settingsBackCallback;
    private final android.os.Handler widgetUpdateHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable pendingWidgetRefresh;
    private final FirstLoginSync.UiListener firstSyncListener = () -> {
        if (isFinishing() || isDestroyed()) return;
        refreshTimetableTab();
        refreshSettingsTab();
    };
    CampusSyncClient activeSync;
    private CampusSyncClient prewarmSync;
    boolean autoLoginBusy;
    int currentTab = TAB_TIMETABLE;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        G.init(this);
        setContentView(R.layout.activity_main);
        EdgeToEdge.enable(this);

        ViewGroup container = findViewById(R.id.content_container);
        syncHost = findViewById(R.id.sync_host);
        LayoutInflater inflater = getLayoutInflater();
        contentContainer = container;
        // 冷启动只建课表页，第一次打开设置时再创建设置页。
        campusFragment = inflater.inflate(R.layout.fragment_campus, container, false);
        container.addView(campusFragment);
        EdgeToEdge.applyTop(campusFragment);

        textDock = findViewById(R.id.text_dock);
        dockBlur = findViewById(R.id.dock_blur);
        EdgeToEdge.applyBottomMargin(textDock, () -> {
            if (timetableView != null) timetableView.setBottomInset(dockInset());
        });
        EdgeToEdge.applyBottomMargin(dockBlur, null);

        settingsBackCallback = new androidx.activity.OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                if (currentTab == TAB_SETTINGS && settings != null && settings.backToRoot()) {
                    updateBackNavigationState();
                }
            }
        };
        getOnBackPressedDispatcher().addCallback(this, settingsBackCallback);
        if (dockBlur != null) {
            // 纸墨的胶囊是实心墨色，用不着模糊层
            if (G.GLASS) dockBlur.setSource(container);
            else dockBlur.setVisibility(View.GONE);
        }
        textDock.setOnTabSelectedListener(tab -> showTab(tab, true));
        // 在课表页再点一次「课表」：回到本周（看别的周看迷路时最顺手的出口）
        textDock.setOnTabReselectedListener(tab -> {
            if (tab != TAB_TIMETABLE) return;
            int actual = actualCurrentWeek();
            if (Prefs.currentWeek(this) == actual) return;
            jumpToWeek(actual);
            GaugeNotice.show(this, "已回到本周（第 " + actual + " 周）");
        });

        bindTimetableTab();
        FirstLoginSync.attachHost(this, syncHost, firstSyncListener,
                () -> (isFinishing() || isDestroyed()) ? null : newWebViewForSync());
        runStartupMigrationsOnce();

        textDock.post(() -> {
            if (timetableView != null) timetableView.setBottomInset(dockInset());
        });

        showTab(TAB_TIMETABLE, false);
        // 冷启动先加载当前课表，再按所属学期定位到现实中的本周，onResume 就不必再刷一遍
        String today = WeekMath.todayDateLabel();
        if (!today.equals(lastShownDay)) {
            lastShownDay = today;
            int actual = actualCurrentWeek();
            if (Prefs.currentWeek(this) != actual) {
                Prefs.setCurrentWeek(this, actual);
                refreshTimetableTab();
            }
        }
        skipNextResumeRefresh = true;
        if (ThemeReveal.restoreTab >= 0) {
            int tab = ThemeReveal.restoreTab, page = ThemeReveal.restorePage;
            ThemeReveal.restoreTab = -1;
            ThemeReveal.restorePage = -1;
            showTab(tab, false);
            if (tab == TAB_SETTINGS && page > 0 && page != R.id.settings_page_root) settings.showPage(page, false);
        }
        ThemeReveal.play(this);
        refreshUpdateBadges();
        // 首次启动先征得用户同意隐私政策，同意前不触发任何联网或后台任务。
        if (Prefs.isPrivacyAccepted(this)) {
            // 首帧画完再静默查更新（Wi-Fi 与流量均可，不弹框，仅刷新红点角标）
            container.postDelayed(() -> {
                if (!isFinishing() && Prefs.isPrivacyAccepted(this)) {
                    Updater.autoCheck(this, this::refreshUpdateBadges);
                    warmUpWebViewAsync();
                }
            }, 1500);
        } else {
            container.post(() -> PrivacyConsent.showFirstLaunchIfNeeded(this, this::onPrivacyAccepted));
        }
        Intent launch = getIntent();
        if (launch != null && launch.hasExtra(EXTRA_ACTION)) {
            if (Prefs.isPrivacyAccepted(this)) {
                container.post(() -> handleExternalIntent(launch));
            } else {
                pendingExternalIntent = new Intent(launch);
            }
        }
    }

    private Intent pendingExternalIntent;

    private static volatile boolean webViewWarmedUp;
    private static long lastSilentPrewarmAt;
    private static final long SILENT_PREWARM_INTERVAL_MS = 10 * 60_000L;

    /** 首帧渲染完成后在后台静默预热 WebView 与会话，消化首次冷启动与会话过期等待。 */
    private void warmUpWebViewAsync() {
        if (!SdjtuCredentials.isSaved(this)) return;
        if (!webViewWarmedUp) {
            webViewWarmedUp = true;
            android.content.Context app = getApplicationContext();
            Bg.run(() -> {
                try {
                    android.webkit.CookieManager.getInstance().getCookie(com.ecut.campus.data.SdjtuPortal.LOGIN);
                    android.webkit.WebSettings.getDefaultUserAgent(app);
                } catch (Throwable ignored) {
                }
            });
        }
        scheduleSilentSessionPrewarm();
    }

    private void scheduleSilentSessionPrewarm() {
        if (isFinishing() || isDestroyed() || !Prefs.isPrivacyAccepted(this)) return;
        if ((activeSync != null && activeSync.isRunning()) || autoLoginBusy) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (lastSilentPrewarmAt > 0 && now - lastSilentPrewarmAt < SILENT_PREWARM_INTERVAL_MS) return;
        lastSilentPrewarmAt = now;

        // 仅做轻量只读存活探测以同步会话状态，不在启动时无人值守静默重登（避免误触发自动登录暂停或半登录态）。
        if (Prefs.hasPortalSession(this) && !Prefs.sessionExpired(this) && SdjtuSessionProbe.hasSchoolCookie(this)) {
            SdjtuSessionProbe.probeAsync(this, state -> {
                if (isFinishing() || isDestroyed()) return;
                if (state == com.ecut.campus.data.SdjtuSessionCheck.State.EXPIRED) {
                    refreshSettingsTab();
                    refreshTimetableTab();
                }
            });
        }
    }

    void cancelPrewarmSync() {
        if (prewarmSync != null) {
            prewarmSync.cancel();
            prewarmSync = null;
        }
    }

    private void onPrivacyAccepted() {
        if (isFinishing() || isDestroyed()) return;
        App.scheduleBackgroundWorkers(this);
        RainWeather.refreshIfNeeded(this, false, () -> {
            if (!isFinishing() && timetableView != null) timetableView.invalidate();
        });
        Updater.autoCheck(this, this::refreshUpdateBadges);
        warmUpWebViewAsync();
        if (pendingExternalIntent != null) {
            Intent pending = pendingExternalIntent;
            pendingExternalIntent = null;
            handleExternalIntent(pending);
        }
    }

    void refreshUpdateBadges() {
        if (textDock != null) {
            textDock.setBadge(TAB_SETTINGS, Updater.hasAvailableUpdate(this));
        }
        if (settings != null) {
            settings.refreshAboutBadge();
        }
    }

    void refreshDockBlur() {
        if (dockBlur != null) dockBlur.markDirty();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleExternalIntent(intent);
    }

    /** 其它页面或桌面组件转过来的动作（同步、切页签）。 */
    private void handleExternalIntent(Intent intent) {
        if (intent == null || isFinishing()) return;
        if (!Prefs.isPrivacyAccepted(this)) {
            pendingExternalIntent = new Intent(intent);
            PrivacyConsent.showFirstLaunchIfNeeded(this, this::onPrivacyAccepted);
            return;
        }
        String action = intent.getStringExtra(EXTRA_ACTION);
        if (action != null) {
            String value = intent.getStringExtra(EXTRA_VALUE);
            intent.removeExtra(EXTRA_ACTION);
            boolean internal = intent.getComponent() != null
                    && INTERNAL_ACTION.equals(intent.getComponent().getClassName());
            if (internal || "open".equals(action)) runHostAction(action, value == null ? "" : value);
        }
    }

    public void runHostAction(String action, String value) {
        if ("sync".equals(action)) {
            showTab(TAB_TIMETABLE);
            if ("grades".equals(value)) syncGrades();
            else if ("history".equals(value)) historySync.start();
            else syncTimetable();
        } else if ("export".equals(action) && "ics".equals(value)) {
            exportIcs();
        } else if ("open".equals(action)) {
            if ("timetable".equals(value) || "today".equals(value)) {
                showTab(TAB_TIMETABLE);
                if ("today".equals(value)) jumpToWeek(actualCurrentWeek());
            } else if ("tomorrow".equals(value)) {
                showTab(TAB_TIMETABLE);
                String todayYmd = ClassPlans.ymd(System.currentTimeMillis());
                String startYmd = WeekMath.normalizeToMonday(Prefs.semesterStartDate(this));
                int tmrWeek = com.ecut.campus.data.WidgetToolbox.tomorrowTargetWeek(
                        startYmd, todayYmd, actualCurrentWeek(), Prefs.totalWeeks(this));
                jumpToWeek(tmrWeek);
                String tmrYmd = com.ecut.campus.data.Dates.addDays(todayYmd, 1);
                String wd = com.ecut.campus.data.Dates.cnDay(com.ecut.campus.data.Dates.dayOfWeek(tmrYmd));
                GaugeNotice.show(this, "明日课表 · " + com.ecut.campus.data.Dates.md(tmrYmd)
                        + " " + wd + "（第 " + tmrWeek + " 周）");
            } else if ("settings".equals(value)) {
                showTab(TAB_SETTINGS);
            } else if ("grades".equals(value)) {
                startActivity(new Intent(this, GradesActivity.class));
            } else if ("exams".equals(value)) {
                startActivity(new Intent(this, SdjtuExamActivity.class));
            } else if ("rooms".equals(value)) {
                startActivity(new Intent(this, SdjtuStudyActivity.class)
                        .putExtra(WebShellActivity.EXTRA_TARGET_KEY, SdjtuAcademicPages.Feature.ROOMS.target));
            }
        }
    }

    private ViewGroup contentContainer;
    private boolean skipNextResumeRefresh;
    private static final String STARTUP_PREFS = "startup_meta";

    /**
     * 学期数据的清理 / 迁移 / 镜像对齐原来每次冷启动都读写 JSON；
     * 它们都是一次性修复，按版本号只跑一次（装新版本后会再跑一遍）。
     */
    private void runStartupMigrationsOnce() {
        android.content.SharedPreferences sp = getSharedPreferences(STARTUP_PREFS, MODE_PRIVATE);
        // 旧版默认作息（08:00 起）未被用户自定义过时，覆盖升级自动切换为交院默认作息
        if (!sp.getBoolean("sdjtu_default_schedule_migrated", false)) {
            ScheduleSettings saved = ScheduleSettingsStore.load(this);
            if (saved.isLegacyDefault()) {
                ScheduleSettingsStore.clear(this);
            }
            sp.edit().putBoolean("sdjtu_default_schedule_migrated", true).apply();
        }
        if (sp.getInt("migrated_vc", 0) == BuildConfig.VERSION_CODE) return;
        // 一次性清理历史学期被全局日期污染的 startDate（有 startDateTouched 标记的不动）
        SemesterArchive.clearUnsetStartDates(this);
        if (!SemesterArchive.migrateSdjtuStartDate(this)) return;
        // 迁移后以归档为准刷新镜像，防止 Prefs/镜像里的旧日期复活
        SemesterArchive.reconcileActiveMeta(this);
        sp.edit().putInt("migrated_vc", BuildConfig.VERSION_CODE).apply();
    }

    private void ensureSettingsTab() {
        if (settingsFragment != null) return;
        settingsFragment = getLayoutInflater().inflate(R.layout.fragment_settings, contentContainer, false);
        contentContainer.addView(settingsFragment);
        EdgeToEdge.apply(this, settingsFragment, false);
        settings = new SettingsTab(this, settingsFragment);
        settings.bind();
    }

    private int tabTransitionToken;

    private void showTab(int tab) {
        showTab(tab, true);
    }

    private void showTab(int tab, boolean animate) {
        int prevTab = currentTab;
        currentTab = tab;
        if (tab == TAB_SETTINGS) ensureSettingsTab();
        View incoming = tab == TAB_TIMETABLE ? campusFragment : settingsFragment;
        View outgoing = tab == TAB_TIMETABLE ? settingsFragment : campusFragment;
        int token = ++tabTransitionToken;

        if (animate && prevTab != tab && GaugeMotion.enabled() && incoming != null) {
            float dir = tab > prevTab ? 1f : -1f;
            float travel = 18f * getResources().getDisplayMetrics().density;
            if (outgoing != null && outgoing.getVisibility() == View.VISIBLE) {
                outgoing.animate().cancel();
                outgoing.animate()
                        .alpha(0f)
                        .translationX(-dir * travel * 0.6f)
                        .setDuration(GaugeMotion.DUR_MICRO)
                        .setInterpolator(GaugeMotion.EASE_EXIT)
                        .withEndAction(() -> {
                            if (tabTransitionToken == token) {
                                outgoing.setVisibility(View.GONE);
                                outgoing.setAlpha(1f);
                                outgoing.setTranslationX(0f);
                            }
                        })
                        .start();
            }
            incoming.animate().cancel();
            incoming.setVisibility(View.VISIBLE);
            incoming.setAlpha(0f);
            incoming.setTranslationX(dir * travel);
            incoming.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .setDuration(GaugeMotion.DUR_STANDARD)
                    .setInterpolator(GaugeMotion.EASE_OUT)
                    .withEndAction(() -> {
                        if (dockBlur != null) dockBlur.markDirty();
                    })
                    .start();
        } else {
            if (campusFragment != null) {
                campusFragment.animate().cancel();
                campusFragment.setAlpha(1f);
                campusFragment.setTranslationX(0f);
                campusFragment.setVisibility(tab == TAB_TIMETABLE ? View.VISIBLE : View.GONE);
            }
            if (settingsFragment != null) {
                settingsFragment.animate().cancel();
                settingsFragment.setAlpha(1f);
                settingsFragment.setTranslationX(0f);
                settingsFragment.setVisibility(tab == TAB_SETTINGS ? View.VISIBLE : View.GONE);
            }
        }

        if (textDock != null && textDock.selectedTab() != tab) textDock.setSelected(tab, animate);
        if (dockBlur != null) dockBlur.markDirty();
        updateBackNavigationState();

        if (tab == TAB_TIMETABLE) refreshTimetableTab();
        else refreshSettingsTab();
    }

    void updateBackNavigationState() {
        if (settingsBackCallback != null) {
            settingsBackCallback.setEnabled(
                    currentTab == TAB_SETTINGS && settings != null && settings.isInSubPage());
        }
    }

    /** 悬浮 Dock 占掉的底部高度（胶囊高 + 离底边距 + 一点呼吸空间）。 */
    private int dockInset() {
        if (textDock == null || textDock.getHeight() == 0) return 0;
        android.view.ViewGroup.MarginLayoutParams lp =
                (android.view.ViewGroup.MarginLayoutParams) textDock.getLayoutParams();
        return textDock.getHeight() + lp.bottomMargin + Math.round(6 * getResources().getDisplayMetrics().density);
    }

    // ==================== 课表 ====================

    private void bindTimetableTab() {
        timetableView = campusFragment.findViewById(R.id.timetable_view);
        if (timetableView != null) {
            timetableView.setOnSessionClickListener(new TimetableView.OnSessionClickListener() {
                @Override
                public void onSessionClick(Timetable.Course course, Timetable.Session session,
                                           boolean activeThisWeek) {
                    openCourseEditor(course, session);
                }

                @Override
                public void onEmptySlotClick(int dayOfWeek, int startSection) {
                    openCourseEditor(null, dayOfWeek, startSection);
                }

                @Override
                public void onEmptyRangeDrawn(int dayOfWeek, int startSection, int endSection) {
                    Intent i = new Intent(MainActivity.this, CourseEditActivity.class);
                    i.putExtra(CourseEditActivity.EXTRA_DEFAULT_DAY, dayOfWeek);
                    i.putExtra(CourseEditActivity.EXTRA_DEFAULT_SECTION, startSection);
                    i.putExtra(CourseEditActivity.EXTRA_DEFAULT_END_SECTION, endSection);
                    i.putExtra(CourseEditActivity.EXTRA_CURRENT_WEEK, currentViewedWeek());
                    startActivity(i);
                }

                @Override
                public void onHint(String message) {
                    GaugeNotice.show(MainActivity.this, message);
                }

                @Override
                public void onWeekSwipe(int delta) {
                    changeWeek(delta);
                }

                @Override
                public void onMarkedClick(Timetable.Course course, Timetable.Session session,
                                          String label, String adjustId, boolean extra) {
                    CourseBlockActions.onMarked(MainActivity.this, course, session, label, adjustId, extra,
                            MainActivity.this::refreshTimetableTab, MainActivity.this::openCourseEditor);
                }

                @Override
                public void onSessionLongPress(Timetable.Course course, Timetable.Session session,
                                               boolean active, String label, String adjustId,
                                               boolean extra, int week) {
                    CourseBlockActions.onLongPress(MainActivity.this, course, session, active, label, adjustId,
                            extra, week, MainActivity.this::refreshTimetableTab,
                            MainActivity.this::openCourseEditor);
                }

                @Override
                public void onExamClick(com.ecut.campus.data.ExamCountdown.Entry exam,
                                        @Nullable Timetable.Course replacedCourse,
                                        @Nullable Timetable.Session replacedSession) {
                    String cd = com.ecut.campus.data.ExamCountdown.countdownLabel(exam, System.currentTimeMillis());
                    StringBuilder msg = new StringBuilder();
                    msg.append("倒计时：").append(cd);
                    if (!exam.timeRaw.isEmpty()) msg.append("\n时间：").append(exam.timeRaw);
                    msg.append("\n考场：").append(exam.room.isEmpty() ? "考场待定" : exam.room);
                    if (!exam.seat.isEmpty()) msg.append("\n座位号：").append(exam.seat);
                    if (!exam.invigilator.isEmpty()) msg.append("\n监考老师：").append(exam.invigilator);
                    if (replacedCourse != null && replacedSession != null) {
                        msg.append("\n\n同时段原课：").append(replacedCourse.name);
                        if (!replacedSession.location.isEmpty()) {
                            msg.append(" · 原教室 ").append(replacedSession.location);
                        }
                        GaugeDialog.info(MainActivity.this, "EXAM · 考试安排", exam.name, msg.toString(),
                                "查看原课程", () -> openCourseEditor(replacedCourse, replacedSession),
                                "关闭", "全部考试", () -> startActivity(new Intent(MainActivity.this, SdjtuExamActivity.class)));
                    } else {
                        GaugeDialog.info(MainActivity.this, "EXAM · 考试安排", exam.name, msg.toString(),
                                "查看全部考试", () -> startActivity(new Intent(MainActivity.this, SdjtuExamActivity.class)),
                                "关闭");
                    }
                }

                @Override
                public void onConflictClick(java.util.List<TimetableView.ConflictItem> items,
                                            Timetable.Course tappedCourse, int week) {
                    CourseBlockActions.onConflictClick(MainActivity.this, items, tappedCourse, week,
                            MainActivity.this::refreshTimetableTab, MainActivity.this::openCourseEditor);
                }

                @Override
                public void onTodoBadgeClick(Timetable.Course course) {
                    if (course != null && course.name != null && !course.name.isEmpty()) {
                        CourseBlockActions.showTodoDialog(MainActivity.this, course.name,
                                MainActivity.this::refreshTimetableTab);
                    }
                }

                @Override
                public void onWeekSettling(int delta) {
                    // 手指一松就先翻标题，带方向轻滚，不等吸附动画结束
                    int total = Prefs.totalWeeks(MainActivity.this);
                    int next = Math.max(1, Math.min(total, currentViewedWeek() + delta));
                    TextView title = campusFragment.findViewById(R.id.tv_week_title);
                    if (title != null) GaugeMotion.rollText(title, gaugeWeekTitle(next, total), delta);
                }
            });
            timetableView.setOnVerticalScrollListener(() -> {
                if (dockBlur != null) dockBlur.markDirty();
            });
        }

        WeekTitleView scrubTitle = campusFragment.findViewById(R.id.tv_week_title);
        if (scrubTitle != null) {
            scrubTitle.bind(new WeekScrubber.Host() {
                @Override public int viewedWeek() { return currentViewedWeek(); }
                @Override public int actualWeek() { return actualCurrentWeek(); }
                @Override public int totalWeeks() { return Prefs.totalWeeks(MainActivity.this); }
                @Override public void previewWeek(int week) {
                    scrubTitle.setText(gaugeWeekTitle(week, Prefs.totalWeeks(MainActivity.this)));
                    if (timetableView != null) timetableView.setCurrentWeek(week);
                }
                @Override public void commitWeek(int week) {
                    Prefs.setCurrentWeek(MainActivity.this, week);
                    refreshTimetableTab();
                }
            });
        }

        View backToCurrent = campusFragment.findViewById(R.id.btn_back_to_current_week);
        if (backToCurrent != null) {
            backToCurrent.setOnClickListener(v -> jumpToWeek(actualCurrentWeek()));
            GaugeMotion.attachPress(backToCurrent, GaugeMotion.PRESS_CHIP);
        }

        View syncBtn = campusFragment.findViewById(R.id.btn_sync_timetable);
        if (syncBtn != null) {
            syncBtn.setOnClickListener(v -> syncTimetable());
            GaugeMotion.attachPress(syncBtn, GaugeMotion.PRESS_ICON);
        }

        View addBtn = campusFragment.findViewById(R.id.btn_add_course);
        if (addBtn != null) {
            addBtn.setOnClickListener(v -> {
                int day = WeekMath.todayDayOfWeek();
                if (Prefs.displayDays(this) == 5) day = Math.min(5, day);
                openCourseEditor(null, day, 1);
            });
            GaugeMotion.attachPress(addBtn, GaugeMotion.PRESS_ICON);
        }

        View moreBtn = campusFragment.findViewById(R.id.btn_more);
        if (moreBtn != null) {
            moreBtn.setOnClickListener(this::showTimetableMenu);
            GaugeMotion.attachPress(moreBtn, GaugeMotion.PRESS_ICON);
        }
    }

    /** 「⋯」：保留高频项，作业待办全局汇总与分享/设置一键直达。 */
    private void showTimetableMenu(View anchor) {
        int pendingTodos = CourseTodoStore.load(this).pendingTotalCount();
        String todoTitle = pendingTodos > 0 ? "作业与待办 (" + pendingTodos + ")" : "作业与待办";
        new GaugeMenu(this)
                .add("同步课表")
                .add("切换学期")
                .add(todoTitle)
                .divider()
                .add("分享课表")
                .add("课表设置")
                .show(anchor, title -> {
                    if ("同步课表".equals(title)) syncTimetable();
                    else if ("切换学期".equals(title)) semesterPicker.show();
                    else if (title.startsWith("作业与待办")) startActivity(CourseTodoActivity.intent(this, ""));
                    else if ("分享课表".equals(title)) showShareMenu(anchor);
                    else startActivity(new Intent(this, TimetableSettingsActivity.class));
                });
    }

    private void showShareMenu(View anchor) {
        anchor.post(() -> new GaugeMenu(this)
                .add("课表图片 / 二维码")
                .divider()
                .add("导出到日历 (ICS)")
                .show(anchor, title -> {
                    if (title.contains("二维码")) startActivity(new Intent(this, ShareActivity.class));
                    else exportIcs();
                }));
    }

    final SemesterPicker semesterPicker = new SemesterPicker(this);
    private final HistorySync historySync = new HistorySync(this);

    /** 点击左上角周数：打开旋钮选周。 */
    private void showWeekMenu(View anchor) {
        WeekPickerDialog.show(this, currentViewedWeek(), Prefs.totalWeeks(this), actualCurrentWeek());
    }

    /** 跳到某周并重画（选周旋钮、回本周按钮共用），带方向感轻滑与周数里程表轻滚。 */
    void jumpToWeek(int week) {
        int prev = currentViewedWeek();
        int total = Prefs.totalWeeks(this);
        int clamped = Math.max(1, Math.min(total, week));
        int dir = Integer.compare(clamped, prev);
        Prefs.setCurrentWeek(this, clamped);
        refreshTimetableTab();
        if (dir != 0) {
            TextView weekTitle = campusFragment == null ? null : campusFragment.findViewById(R.id.tv_week_title);
            if (weekTitle != null) GaugeMotion.rollText(weekTitle, gaugeWeekTitle(clamped, total), dir);
            if (timetableView != null) timetableView.animateWeekArrival(dir);
        }
    }


    private void changeWeek(int delta) {
        int total = Prefs.totalWeeks(this);
        int current = currentViewedWeek();
        int next = Math.max(1, Math.min(total, current + delta));
        if (next == current) return;
        Prefs.setCurrentWeek(this, next);
        refreshTimetableTab();
    }

    private int currentViewedWeek() {
        if (!Prefs.hasCurrentWeek(this)) {
            int actual = actualCurrentWeek();
            Prefs.setCurrentWeek(this, actual);
            return actual;
        }
        return Prefs.currentWeek(this);
    }

    /** 本进程最后一次「对齐到本周」的日期；冷启动为空，所以一打开就对齐。 */
    private static String lastShownDay = "";

    private int actualCurrentWeek() {
        String start = effectiveStart();
        if (start.isEmpty()) return 1;
        return WeekMath.currentWeek(start, Prefs.totalWeeks(this));
    }

    private String effectiveStart() {
        return WeekMath.normalizeToMonday(Prefs.semesterStartDate(this));
    }

    private CharSequence gaugeWeekTitle(int week, int total) {
        return MainSyncHelper.gaugeWeekTitle(this, week);
    }

    private String staleHint() {
        return MainSyncHelper.staleHint(this);
    }

    void refreshSettingsTab() {
        if (settings != null) settings.refresh();
    }

    void refreshTimetableTab() {
        currentTimetable = TimetableStore.load(this);
        scheduleSettings = ScheduleSettingsStore.load(this);
        // 导入的课用到了后面的节次就自动扩展，只增不减。
        int usedMax = ScheduleSettings.maxSectionUsed(currentTimetable);
        if (scheduleSettings.ensureCovers(usedMax) && ScheduleSettingsStore.save(this, scheduleSettings)) {
            GaugeNotice.showLong(this, "课表用到了第 " + usedMax + " 节，已改成每天 " + usedMax + " 节");
        }
        int week = currentViewedWeek();
        int total = Prefs.totalWeeks(this);
        String start = effectiveStart();
        if (week > total) {
            week = total;
            Prefs.setCurrentWeek(this, week);
        }

        TextView weekTitle = campusFragment.findViewById(R.id.tv_week_title);
        if (weekTitle != null) {
            weekTitle.setText(gaugeWeekTitle(week, total));
            weekTitle.setOnClickListener(this::showWeekMenu);
        }

        TextView backToCurrentBtn = campusFragment.findViewById(R.id.btn_back_to_current_week);
        if (backToCurrentBtn != null) {
            int actual = actualCurrentWeek();
            boolean showBack = !start.isEmpty() && week != actual;
            if (showBack) {
                backToCurrentBtn.setText(String.format(java.util.Locale.US, "回第 %02d 周", actual));
                backToCurrentBtn.setTextColor(G.alarm());
                backToCurrentBtn.setOnClickListener(v -> {
                    v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                    jumpToWeek(actual);
                });
            } else {
                backToCurrentBtn.setOnClickListener(null);
            }
            GaugeMotion.setVisible(backToCurrentBtn, showBack, -8f, 0f, 0.88f);
        }

        TextView subtitle = campusFragment.findViewById(R.id.tv_semester_subtitle);
        if (subtitle != null) {
            int until = WeekMath.daysUntilStart(start);
            boolean needStart = start.isEmpty();
            boolean needLogin = !needStart && com.ecut.campus.data.SessionNotice.needsAction(
                    com.ecut.campus.data.SessionNotice.of(Prefs.sessionExpired(this),
                            SdjtuCredentials.isSaved(this), SdjtuAutoLogin.isPaused(this), false));
            String makeupSummary = needStart ? ""
                    : com.ecut.campus.data.Holidays.weekNoticeSummary(currentTimetable, start, week);
            if (needStart) {
                subtitle.setOnClickListener(v -> startActivity(new Intent(this, TimetableSettingsActivity.class)));
                subtitle.setClickable(true);
            } else if (needLogin) {
                subtitle.setOnClickListener(v -> WebShellActivity.startManualLoginForSync(
                        this, WebShellActivity.REQ_SDJTU_TIMETABLE, "课表", null));
                subtitle.setClickable(true);
            } else if (!makeupSummary.isEmpty()) {
                final int w = week;
                subtitle.setOnClickListener(v -> showMakeupDialog(start, w));
                subtitle.setClickable(true);
            } else {
                subtitle.setOnClickListener(null);
                subtitle.setClickable(false);
            }
            String extraHint = staleHint();
            if (!makeupSummary.isEmpty() && extraHint.isEmpty()) {
                extraHint = "  ·  " + makeupSummary;
            }
            subtitle.setText(needStart
                    ? "还没设第 1 周周一 · 点这里设置"
                    : (until > 0 ? "距开学 " + until + " 天 · "
                            : (week != actualCurrentWeek() ? "本周是第 " + actualCurrentWeek() + " 周 · " : ""))
                            + WeekMath.weekRangeLabel(start, week)
                            + extraHint);
        }

        if (timetableView != null) {
            timetableView.setSchedule(scheduleSettings);
            timetableView.setSemesterStartDate(start);
            timetableView.setDisplayDays(Prefs.displayDays(this));
            timetableView.setTotalWeeks(total);
            timetableView.setShowInactiveCourses(Prefs.showInactiveCourses(this));
            timetableView.setShowCourseCode(Prefs.showCourseCode(this));
            timetableView.setDimPastItems(Prefs.dimPastCourses(this));
            timetableView.setHiddenLocationPhrases(Prefs.hiddenLocationPhrases(this));
            timetableView.setFitAllSections(Prefs.fitAllSections(this));
            timetableView.setWarnCourses(com.ecut.campus.fun.FunPrefs.absenceWarnings(this, currentTimetable, total));
            com.ecut.campus.data.CourseTodo todoBook = CourseTodoStore.load(this);
            timetableView.setTodoCounts(todoBook.pendingCounts());
            timetableView.setUrgentTodoCourses(todoBook.urgentCourseKeys(System.currentTimeMillis()));
            timetableView.setExamEntries(Prefs.examInTimetable(this)
                    ? ExamReminder.entriesForTerm(this, currentTimetable) : java.util.Collections.emptyList());
            timetableView.setTimetable(currentTimetable, week);
            updateOverflowExamsBanner(week);
            if (textDock != null && textDock.getHeight() > 0) {
                timetableView.setBottomInset(dockInset());
            }
        }
        if (dockBlur != null) dockBlur.markDirty();
        if (Prefs.isPrivacyAccepted(this)) {
            RainWeather.refreshIfNeeded(this, false, () -> {
                if (!isFinishing() && timetableView != null) timetableView.invalidate();
            });
        }
    }

    private void updateOverflowExamsBanner(int week) {
        if (campusFragment == null || timetableView == null) return;
        TextView bar = campusFragment.findViewById(R.id.tv_overflow_exams);
        if (bar == null) return;
        java.util.List<com.ecut.campus.data.ExamCountdown.Entry> overflowExams =
                Prefs.examInTimetable(this) ? timetableView.overflowExamsForWeek(week) : java.util.Collections.emptyList();
        java.util.List<com.ecut.campus.data.TimetableLayout.DisplayBlock> overflowCourses =
                timetableView.overflowCustomCoursesForWeek(week);
        int total = overflowExams.size() + overflowCourses.size();
        if (total == 0) {
            GaugeMotion.setVisible(bar, false, 0f, -6f, 1f);
            bar.setOnClickListener(null);
            return;
        }
        String label;
        if (!overflowExams.isEmpty() && overflowCourses.isEmpty()) {
            String first = overflowExams.get(0).name;
            label = overflowExams.size() == 1
                    ? "● 本周另有 1 场网格外考试：" + first + "（点此查看）"
                    : "● 本周另有 " + overflowExams.size() + " 场网格外考试（" + first + " 等 · 点此查看）";
        } else if (overflowExams.isEmpty()) {
            com.ecut.campus.data.TimetableLayout.DisplayBlock first = overflowCourses.get(0);
            String tStr = first.displaySession.timeStart + "–" + first.displaySession.timeEnd;
            label = overflowCourses.size() == 1
                    ? "● 本周另有 1 门非标准时段课程：" + first.course.name + " " + tStr + "（点此查看）"
                    : "● 本周另有 " + overflowCourses.size() + " 门非标准时段课程（" + first.course.name + " 等 · 点此查看）";
        } else {
            label = "● 本周另有 " + overflowExams.size() + " 场考试与 " + overflowCourses.size() + " 门网格外课程（点此查看）";
        }
        bar.setText(label);
        GaugeMotion.setVisible(bar, true, 0f, -6f, 1f);
        bar.setOnClickListener(v -> {
            StringBuilder sb = new StringBuilder();
            long now = System.currentTimeMillis();
            for (int i = 0; i < overflowExams.size(); i++) {
                com.ecut.campus.data.ExamCountdown.Entry ex = overflowExams.get(i);
                if (sb.length() > 0) sb.append("\n\n");
                sb.append("[考试] ").append(ex.name)
                        .append("（").append(com.ecut.campus.data.ExamCountdown.countdownLabel(ex, now)).append("）");
                if (!ex.timeRaw.isEmpty()) sb.append("\n时间：").append(ex.timeRaw);
                sb.append("\n考场：").append(ex.room.isEmpty() ? "考场待定" : ex.room);
                if (!ex.seat.isEmpty()) sb.append(" · 座位 ").append(ex.seat);
            }
            for (int i = 0; i < overflowCourses.size(); i++) {
                com.ecut.campus.data.TimetableLayout.DisplayBlock b = overflowCourses.get(i);
                if (sb.length() > 0) sb.append("\n\n");
                sb.append("[课程] ").append(b.course.name)
                        .append("\n时间：").append(com.ecut.campus.data.Dates.cnDay(b.displaySession.dayOfWeek))
                        .append(" ").append(b.displaySession.timeStart).append("–").append(b.displaySession.timeEnd);
                if (b.displaySession.location != null && !b.displaySession.location.isEmpty()) {
                    sb.append("\n地点：").append(b.displaySession.location);
                }
            }
            String primaryLabel = overflowCourses.size() == 1 && overflowExams.isEmpty()
                    ? "编辑课程" : (!overflowExams.isEmpty() ? "查看全部考试" : "知道了");
            Runnable primaryAct = overflowCourses.size() == 1 && overflowExams.isEmpty()
                    ? () -> openCourseEditor(overflowCourses.get(0).course, overflowCourses.get(0).primarySession)
                    : (!overflowExams.isEmpty()
                            ? () -> startActivity(new Intent(MainActivity.this, SdjtuExamActivity.class))
                            : null);
            GaugeDialog.info(MainActivity.this, "EXTRA · 网格外安排", "第 " + week + " 周其他安排",
                    sb.toString(), primaryLabel, primaryAct, "关闭");
        });
    }

    private void openCourseEditor(@Nullable Timetable.Course course, Timetable.Session session) {
        Intent i = new Intent(this, CourseEditActivity.class);
        if (course != null) {
            i.putExtra(CourseEditActivity.EXTRA_COURSE_KEY, course.key);
            i.putExtra(CourseEditActivity.EXTRA_SESSION_INDEX, course.sessions.indexOf(session));
        }
        i.putExtra(CourseEditActivity.EXTRA_CURRENT_WEEK, currentViewedWeek());
        startActivity(i);
    }

    private void openCourseEditor(@Nullable Timetable.Course course, int day, int startSection) {
        Intent i = new Intent(this, CourseEditActivity.class);
        if (course != null) {
            i.putExtra(CourseEditActivity.EXTRA_COURSE_KEY, course.key);
        } else {
            i.putExtra(CourseEditActivity.EXTRA_DEFAULT_DAY, day);
            i.putExtra(CourseEditActivity.EXTRA_DEFAULT_SECTION, startSection);
        }
        i.putExtra(CourseEditActivity.EXTRA_CURRENT_WEEK, currentViewedWeek());
        startActivity(i);
    }


    void openPortal() {
        WebShellActivity.openManualPortal(this);
    }

    void exportIcs() {
        TimetableFiles.exportIcs(this, currentTimetable, scheduleSettings);
    }


    void syncTimetable() {
        startSilentSync(CampusSyncClient.Kind.TIMETABLE);
    }

    void autoLogin() {
        MainSyncHelper.startAutoLogin(this);
    }

    private android.animation.ObjectAnimator syncSpinAnim;

    void refreshTimetableSyncButton() {
        if (campusFragment == null) return;
        View btn = campusFragment.findViewById(R.id.btn_sync_timetable);
        if (btn == null) return;
        boolean busy = activeSync != null && activeSync.isRunning();
        btn.setEnabled(!busy);
        btn.animate().alpha(busy ? 0.55f : 1f).setDuration(GaugeMotion.DUR_MICRO)
                .setInterpolator(GaugeMotion.EASE_OUT).start();
        if (busy) {
            if (GaugeMotion.enabled() && syncSpinAnim == null) {
                float startDeg = btn.getRotation() % 360f;
                syncSpinAnim = android.animation.ObjectAnimator.ofFloat(btn, View.ROTATION, startDeg, startDeg + 360f);
                syncSpinAnim.setDuration(860L);
                syncSpinAnim.setRepeatCount(android.animation.ValueAnimator.INFINITE);
                syncSpinAnim.setInterpolator(new android.view.animation.LinearInterpolator());
                syncSpinAnim.start();
            }
        } else {
            boolean wasSpinning = syncSpinAnim != null;
            if (syncSpinAnim != null) {
                syncSpinAnim.cancel();
                syncSpinAnim = null;
            }
            if (wasSpinning) {
                GaugeMotion.settleRotationToZero(btn);
            } else {
                btn.setRotation(0f);
            }
        }
    }

    private void syncGrades() {
        startSilentSync(CampusSyncClient.Kind.GRADES);
    }

    private void startSilentSync(CampusSyncClient.Kind kind) {
        MainSyncHelper.startSilentSync(this, kind, true);
    }


    WebView newWebViewForSync() {
        WebView view = new WebView(this);
        view.setLayoutParams(new ViewGroup.LayoutParams(1, 1));
        // 保持 VISIBLE 但完全透明：INVISIBLE 可能让 WebView 暂停渲染与定时器。
        view.setAlpha(0f);
        syncHost.addView(view);
        return view;
    }

    @Override
    protected void onDestroy() {
        FirstLoginSync.detachHost(firstSyncListener);
        cancelPendingWidgetRefresh();
        if (syncSpinAnim != null) {
            syncSpinAnim.cancel();
            syncSpinAnim = null;
        }
        if (activeSync != null) {
            activeSync.cancel();
            activeSync = null;
        }
        cancelPrewarmSync();
        PrivacyConsent.dismissIfShowing(this);
        if (semesterPicker != null) semesterPicker.dismiss();
        if (settings != null) settings.releasePreviewBitmap();
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == WebShellActivity.REQ_SDJTU_TIMETABLE || requestCode == WebShellActivity.REQ_SDJTU_GRADES) {
            if (resultCode == Activity.RESULT_OK) {
                CampusSyncClient.Kind kind = requestCode == WebShellActivity.REQ_SDJTU_TIMETABLE
                        ? CampusSyncClient.Kind.TIMETABLE : CampusSyncClient.Kind.GRADES;
                FirstLoginSync.triggerIfEligible(this,
                        () -> MainSyncHelper.startSilentSync(this, kind, false));
            }
        } else if (requestCode == TimetableFiles.REQ_IMPORT_JSON && resultCode == Activity.RESULT_OK && data != null) {
            TimetableFiles.importFrom(this, data.getData(), () -> {
                refreshTimetableTab();
                refreshSettingsTab();
            });
        } else if (requestCode == AppBackupManager.REQ_RESTORE && resultCode == Activity.RESULT_OK && data != null) {
            AppBackupManager.handleRestoreUri(this, data.getData(), () -> {
                refreshTimetableTab();
                refreshSettingsTab();
            });
        } else if (requestCode == WidgetBg.REQ_PICK && resultCode == Activity.RESULT_OK && data != null) {
            android.net.Uri picked = data.getData();
            if (settings != null) settings.onWidgetImagePicked(picked);
            else if (picked != null) {
                long generation = WidgetBg.beginImport();
                Bg.run(() -> {
                    if (WidgetBg.importFrom(getApplicationContext(), picked, generation, null))
                        ClassWidget.updateAll(getApplicationContext());
                });
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == CalendarSyncManager.REQ_CALENDAR_PERM) {
            CalendarSyncManager.onPermissionResult(this, grantResults, this::refreshSettingsTab);
        }
    }

    private void showMakeupDialog(String start, int week) {
        java.util.List<String> lines = com.ecut.campus.data.Holidays.weekMakeupNotices(currentTimetable, start, week);
        if (lines.isEmpty()) return;
        GaugeDialog.info(this, "HOLIDAY · 法定调休", "第 " + week + " 周调休安排",
                android.text.TextUtils.join("\n", lines)
                        + "\n\n课表已按法定调休自动调整，学校另有通知时可长按课块单独修改。",
                "知道了", null, null);
    }

    private void cancelPendingWidgetRefresh() {
        if (pendingWidgetRefresh != null) {
            widgetUpdateHandler.removeCallbacks(pendingWidgetRefresh);
            pendingWidgetRefresh = null;
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        cancelPendingWidgetRefresh();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // 离开 App 时重排课前提醒；桌面小组件刷新延迟到桌面返回动画结束后再下发，
        // 避免 Android 12+ / OriginOS 小组件回弹缩放动画中途收到 RemoteViews 更新导致黑杠/闪烁。
        ClassReminder.reschedule(this);
        ExamReminder.reschedule(this);
        TodoReminder.reschedule(this);
        cancelPendingWidgetRefresh();
        android.content.Context app = getApplicationContext();
        pendingWidgetRefresh = () -> {
            pendingWidgetRefresh = null;
            Bg.run(() -> ClassWidget.updateAll(app));
        };
        widgetUpdateHandler.postDelayed(pendingWidgetRefresh, 750L);
    }


    @Override
    protected void onResume() {
        super.onResume();
        // 每次进 App（或跨天回来）都先回到现实中的本周，不停在上次翻到的周
        String today = WeekMath.todayDateLabel();
        boolean dayChanged = !today.equals(lastShownDay);
        if (dayChanged) {
            lastShownDay = today;
            Prefs.setCurrentWeek(this, actualCurrentWeek());
        }
        refreshUpdateBadges();
        boolean justCreated = skipNextResumeRefresh;
        skipNextResumeRefresh = false;
        if (!Prefs.isPrivacyAccepted(this)) {
            PrivacyConsent.showFirstLaunchIfNeeded(this, this::onPrivacyAccepted);
        } else {
            if (!justCreated) {
                Updater.autoCheck(this, this::refreshUpdateBadges);
                // 用户从系统设置重新开启通知权限或单个通知渠道返回后，立刻恢复提醒排程
                ClassReminder.reschedule(this);
                ExamReminder.reschedule(this);
                TodoReminder.reschedule(this);
            }
            if ((activeSync == null || !activeSync.isRunning()) && !autoLoginBusy) {
                FirstLoginSync.triggerIfEligible(this);
            }
        }
        // onCreate 刚刷新过一遍，冷启动不重复读盘重绘
        if (justCreated && !dayChanged) return;
        if (currentTab == TAB_TIMETABLE) refreshTimetableTab();
        else refreshSettingsTab();
    }
}
