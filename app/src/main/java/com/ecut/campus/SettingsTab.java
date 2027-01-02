package com.ecut.campus;

import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.ecut.campus.data.Grades;
import com.ecut.campus.data.GradesStore;
import com.ecut.campus.data.SdjtuPortal;
import com.ecut.campus.data.Timetable;
import com.ecut.campus.data.TimetableStore;

import java.util.Locale;

/** 「设置」页签（从 MainActivity 拆出）：一级入口、两个二级页、学校/账号状态、外观与通知。 */
final class SettingsTab {

    private final MainActivity a;
    private final View settingsFragment;
    private boolean probingSession;
    private com.ecut.campus.data.SdjtuSessionCheck.State lastProbeState =
            com.ecut.campus.data.SdjtuSessionCheck.State.UNKNOWN;

    SettingsTab(MainActivity a, View root) {
        this.a = a;
        this.settingsFragment = root;
    }

    void bind() {
        View scroll = settingsFragment.findViewById(R.id.settings_scroll);
        if (scroll != null) {
            scroll.setOnScrollChangeListener((v, sx, sy, osx, osy) -> a.refreshDockBlur());
        }
        TextView versionTv = settingsFragment.findViewById(R.id.tv_about_version);
        if (versionTv != null) {
            versionTv.setText(versionTv.getContext().getString(R.string.text_settings_tab_version_tv, BuildConfig.VERSION_NAME));
        }
        refreshAboutBadge();
        View aboutCard = settingsFragment.findViewById(R.id.card_about);
        if (aboutCard != null) aboutCard.setOnClickListener(v ->
                a.startActivity(new Intent(a, AboutActivity.class)));
        View starTv = settingsFragment.findViewById(R.id.tv_about_star);
        if (starTv != null) {
            starTv.setVisibility(Updater.hasReleaseRepository() ? View.VISIBLE : View.GONE);
            starTv.setOnClickListener(v -> Updater.open(a, Updater.REPO_URL));
        }

        // ===== 0.4：一级只放入口，二级页在 fragment 内切换 =====
        TextView schoolName = settingsFragment.findViewById(R.id.tv_settings_school_name);
        schoolName.setText(SdjtuPortal.NAME);
        android.widget.ImageView seal = settingsFragment.findViewById(R.id.iv_settings_sdjtu_seal);
        // Recover the red ink from the supplied seal's grey preview background.
        seal.setColorFilter(new android.graphics.ColorMatrixColorFilter(new float[]{
                0, 0, 0, 0, 152,
                0, 0, 0, 0, 0,
                0, 0, 0, 0, 0,
                255f / 152, -255f / 152, 0, 0, 0}));
        View rooms = settingsFragment.findViewById(R.id.row_settings_classrooms);
        rooms.setOnClickListener(v -> openStudy(SdjtuAcademicPages.Feature.ROOMS));
        settingsFragment.findViewById(R.id.row_settings_plan)
                .setOnClickListener(v -> openStudy(SdjtuAcademicPages.Feature.PLAN));
        settingsFragment.findViewById(R.id.row_settings_exams)
                .setOnClickListener(v -> a.startActivity(new Intent(a, SdjtuExamActivity.class)));
        View mateRow = settingsFragment.findViewById(R.id.row_settings_classmates);
        if (mateRow != null) mateRow.setOnClickListener(v ->
                a.startActivity(new Intent(a, ClassmatesActivity.class)));
        View ttRow = settingsFragment.findViewById(R.id.row_settings_timetable_page);
        if (ttRow != null) ttRow.setOnClickListener(v -> showPage(R.id.settings_page_timetable));
        View funRow = settingsFragment.findViewById(R.id.row_settings_fun);
        if (funRow != null) funRow.setOnClickListener(v ->
                a.startActivity(new Intent(a, com.ecut.campus.fun.FunActivity.class)));
        View genRow = settingsFragment.findViewById(R.id.row_settings_general_page);
        if (genRow != null) genRow.setOnClickListener(v -> showPage(R.id.settings_page_general));
        View gradesCard = settingsFragment.findViewById(R.id.card_settings_grades);
        if (gradesCard != null) {
            gradesCard.setOnClickListener(v ->
                    a.startActivity(new Intent(a, GradesActivity.class)));
        }
        View autoLoginNowBtn = settingsFragment.findViewById(R.id.btn_settings_auto_login);
        if (autoLoginNowBtn != null) {
            autoLoginNowBtn.setOnClickListener(v -> a.autoLogin());
            GaugeMotion.attachPress(autoLoginNowBtn, GaugeMotion.PRESS_BUTTON);
        }

        View openPortalBtn = settingsFragment.findViewById(R.id.btn_settings_open_portal);
        if (openPortalBtn != null) {
            openPortalBtn.setOnClickListener(v -> a.openPortal());
            GaugeMotion.attachPress(openPortalBtn, GaugeMotion.PRESS_BUTTON);
        }

        View credBtn = settingsFragment.findViewById(R.id.btn_sdjtu_auto_login);
        credBtn.setOnClickListener(v -> SdjtuCredentialsDialog.show(a, this::refresh));
        GaugeMotion.attachPress(credBtn, GaugeMotion.PRESS_BUTTON);
    }

    private void bindTimetablePage() {
        View backTt = settingsFragment.findViewById(R.id.btn_settings_back_tt);
        if (backTt != null) backTt.setOnClickListener(v -> showPage(R.id.settings_page_root));
        View icsRow = settingsFragment.findViewById(R.id.row_export_ics);
        if (icsRow != null) icsRow.setOnClickListener(v -> CalendarSyncManager.showMenu(a, this::refresh));
        com.google.android.material.materialswitch.MaterialSwitch rainSw =
                settingsFragment.findViewById(R.id.switch_rain_hint);
        if (rainSw != null) {
            rainSw.setChecked(Prefs.rainHint(a));
            rainSw.setOnCheckedChangeListener((b, on) -> {
                Prefs.setRainHint(a, on);
                if (on) {
                    RainWeather.refreshIfNeeded(a, false, () -> {
                        a.refreshTimetableTab();
                        renderRainHintSub();
                    }, this::renderRainHintSub);
                }
                renderRainHintSub();
                a.refreshTimetableTab();
                ClassWidget.updateAll(a.getApplicationContext());
            });
            View rainRow = settingsFragment.findViewById(R.id.row_rain_hint);
            if (rainRow != null) {
                rainRow.setOnClickListener(v -> showRainCampusPicker(rainSw));
            }
            renderRainHintSub();
        }
        View scheduleCard = settingsFragment.findViewById(R.id.card_settings_schedule);
        if (scheduleCard != null) {
            scheduleCard.setOnClickListener(v ->
                    a.startActivity(new Intent(a, ScheduleSettingsActivity.class)));
        }

        View timetableCard = settingsFragment.findViewById(R.id.card_settings_timetable);
        if (timetableCard != null) {
            timetableCard.setOnClickListener(v ->
                    a.startActivity(new Intent(a, TimetableSettingsActivity.class)));
        }
        View exportBtn = settingsFragment.findViewById(R.id.btn_export_timetable);
        if (exportBtn != null) exportBtn.setOnClickListener(v -> TimetableFiles.exportJson(a));

        View importBtn = settingsFragment.findViewById(R.id.btn_import_timetable);
        if (importBtn != null) importBtn.setOnClickListener(v -> TimetableFiles.pickImport(a));
    }

    private void bindGeneralPage() {
        View backGen = settingsFragment.findViewById(R.id.btn_settings_back_general);
        if (backGen != null) backGen.setOnClickListener(v -> showPage(R.id.settings_page_root));
        bindClassRemind();
        bindNextClassNotice();
        com.google.android.material.materialswitch.MaterialSwitch gradeSw =
                settingsFragment.findViewById(R.id.switch_grade_notify);
        if (gradeSw != null) {
            gradeSw.setChecked(Prefs.gradeNotify(a));
            gradeSw.setOnCheckedChangeListener((b, on) -> {
                Prefs.setGradeNotify(a, on);
                GradeCheckWorker.schedule(a);
                if (on) Notify.requestPermissionIfNeeded(a);
            });
            View gradeRow = settingsFragment.findViewById(R.id.row_grade_notify);
            if (gradeRow != null) gradeRow.setOnClickListener(v -> gradeSw.toggle());
        }
        com.google.android.material.materialswitch.MaterialSwitch schedChangeSw =
                settingsFragment.findViewById(R.id.switch_schedule_change_notify);
        if (schedChangeSw != null) {
            schedChangeSw.setChecked(Prefs.scheduleChangeNotify(a));
            schedChangeSw.setOnCheckedChangeListener((b, on) -> {
                Prefs.setScheduleChangeNotify(a, on);
                TimetableCheckWorker.schedule(a);
                if (on) Notify.requestPermissionIfNeeded(a);
            });
            View schedChangeRow = settingsFragment.findViewById(R.id.row_schedule_change_notify);
            if (schedChangeRow != null) schedChangeRow.setOnClickListener(v -> schedChangeSw.toggle());
        }
        renderThemeSegment();
        renderNightSegment();
        bindWidget();
        View backupBtn = settingsFragment.findViewById(R.id.btn_full_backup);
        if (backupBtn != null) backupBtn.setOnClickListener(v -> AppBackupManager.exportBackup(a));

        View restoreBtn = settingsFragment.findViewById(R.id.btn_full_restore);
        if (restoreBtn != null) restoreBtn.setOnClickListener(v -> AppBackupManager.pickRestore(a));

        View diagRow = settingsFragment.findViewById(R.id.row_export_diag);
        if (diagRow != null) diagRow.setOnClickListener(v -> DiagLog.export(a));

        View advToggle = settingsFragment.findViewById(R.id.row_advanced_toggle);
        View advBody = settingsFragment.findViewById(R.id.box_advanced_body);
        TextView advChev = settingsFragment.findViewById(R.id.tv_advanced_chevron);
        if (advToggle != null && advBody != null) {
            if (advChev != null) {
                advChev.setText("▸");
                advChev.setRotation(advBody.getVisibility() == View.VISIBLE ? 90f : 0f);
            }
            advToggle.setOnClickListener(v -> {
                boolean open = advBody.getVisibility() != View.VISIBLE;
                GaugeMotion.expandCollapse(advBody, open, a::refreshDockBlur);
                if (advChev != null) {
                    if (GaugeMotion.enabled()) {
                        advChev.animate().rotation(open ? 90f : 0f)
                                .setDuration(GaugeMotion.DUR_STANDARD)
                                .setInterpolator(GaugeMotion.EASE_OUT)
                                .start();
                    } else {
                        advChev.setRotation(open ? 90f : 0f);
                    }
                }
                v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                a.refreshDockBlur();
            });
        }

        View clearDataBtn = settingsFragment.findViewById(R.id.btn_clear_local_data);
        if (clearDataBtn != null) {
            clearDataBtn.setOnClickListener(v -> GaugeDialog.confirm(a,
                    "DANGER · 清空数据", "清空本地数据",
                    "将清空课表（含损坏隔离副本）、成绩、空教室、培养方案、考试安排、作业待办、上课时间、通知栏旧提醒与门户登录会话，并删除本机保存的自动登录账号密码。清空后无法恢复。",
                    "清空", true, () -> {
                        if (!AppBackupManager.checkIdle(a)) return;
                        if (!BackupRecovery.cancelForClear(a)) {
                            GaugeNotice.showLong(a, "无法清除待回滚的恢复点，已取消清空");
                            return;
                        }
                        CampusSyncClient.invalidateInFlightSyncs();
                        boolean credentialsCleared = SdjtuCredentials.clear(a);
                        Prefs.setPortalSession(a, false);
                        Prefs.setSessionExpired(a, false);
                        try {
                            android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
                            cm.removeAllCookies(null);
                            cm.flush();
                        } catch (Throwable ignored) {}
                        TimetableStore.clear(a);
                        GradesStore.clear(a);
                        SdjtuStudyStore.clear(a);
                        FreeRoomWidgetStore.clear(a);
                        CourseTodoStore.clear(a);
                        ScheduleSettingsStore.clear(a);
                        RainWeather.clearCache(a);
                        a.getSharedPreferences("friends", android.content.Context.MODE_PRIVATE).edit().clear().apply();
                        a.getSharedPreferences("fun", android.content.Context.MODE_PRIVATE).edit().clear().apply();
                        WidgetPrefs.clearAll(a);
                        WidgetBg.clear(a, true);
                        clearPreviewBitmap();
                        ShareFiles.clearExportDir(a);
                        deleteDirFiles(new java.io.File(a.getFilesDir(), "diag"));
                        Prefs.setLastSyncTime(a, "");
                        Prefs.setInitialSyncDone(a, false);
                        Prefs.setTimetableSyncedAt(a, 0L);
                        Prefs.setGradesSyncedAt(a, 0L);
                        Prefs.setGradesDemo(a, false);
                        Prefs.setNewGradeKeys(a, java.util.Collections.emptySet());
                        Prefs.setSemesterStartDate(a, "");
                        Prefs.setCurrentWeek(a, 1);
                        Prefs.setShareName(a, "");
                        Prefs.setHiddenLocationPhrases(a, "");
                        Prefs.setSdjtuAcademicBase(a, "");
                        Prefs.clearStudyRoomPlace(a);
                        Prefs.setCalendarAutoSync(a, false);
                        Prefs.setCalendarSyncedAt(a, 0L);
                        Prefs.setCalendarClassMigrated(a, false);
                        Prefs.setCalendarExamMigrated(a, false);
                        Prefs.setCalendarManagedMigrated(a, false);
                        Prefs.setCalendarTargetSemesterId(a, "");
                        Prefs.setCalendarManagedIds(a, "class", java.util.Collections.emptySet());
                        Prefs.setCalendarManagedIds(a, "exam", java.util.Collections.emptySet());
                        android.content.SharedPreferences mainSp = a.getApplicationContext()
                                .getSharedPreferences("ecut_campus", android.content.Context.MODE_PRIVATE);
                        android.content.SharedPreferences.Editor semEd = mainSp.edit();
                        for (String k : mainSp.getAll().keySet()) {
                            if (k != null && k.startsWith("semester_synced_at_")) semEd.remove(k);
                        }
                        semEd.apply();
                        ClassReminder.clearState(a);
                        Notify.cancelAllBusiness(a);
                        GradeCheckWorker.schedule(a.getApplicationContext());
                        TimetableCheckWorker.schedule(a.getApplicationContext());
                        ClassWidget.updateAll(a.getApplicationContext());
                        ClassReminder.reschedule(a.getApplicationContext());
                        ExamReminder.reschedule(a.getApplicationContext());
                        TodoReminder.reschedule(a.getApplicationContext());
                        NextClassNotice.update(a.getApplicationContext());
                        a.refreshTimetableTab();
                        refresh();
                        GaugeNotice.showLong(a, credentialsCleared ? "本地数据与门户会话已清空" : "已清空教务数据与会话，凭据清除失败");
                    }));
        }
    }

    private static void deleteDirFiles(java.io.File dir) {
        if (dir == null || !dir.isDirectory()) return;
        java.io.File[] fs = dir.listFiles();
        if (fs == null) return;
        for (java.io.File f : fs) {
            if (f == null) continue;
            if (f.isDirectory()) deleteDirFiles(f);
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    private int settingsPage = R.id.settings_page_root;
    private int pageTransitionToken;

    void showPage(int pageId) {
        showPage(pageId, true);
    }

    void showPage(int pageId, boolean animate) {
        // 主页只创建可见内容，进入子页时才加载布局、预览图并绑定监听器。
        int stubId = pageId == R.id.settings_page_timetable ? R.id.settings_timetable_stub
                : pageId == R.id.settings_page_general ? R.id.settings_general_stub : 0;
        if (stubId != 0) {
            android.view.ViewStub stub = settingsFragment.findViewById(stubId);
            if (stub != null) {
                stub.inflate();
                if (pageId == R.id.settings_page_timetable) bindTimetablePage();
                else bindGeneralPage();
                refresh();
            }
        }
        int prevPage = settingsPage;
        int token = ++pageTransitionToken;
        int[] pages = {R.id.settings_page_root, R.id.settings_page_timetable, R.id.settings_page_general};
        boolean forward = pageId != R.id.settings_page_root;
        float d = a.getResources().getDisplayMetrics().density;
        boolean doAnim = animate && prevPage != pageId && GaugeMotion.enabled();

        for (int id : pages) {
            View p = settingsFragment.findViewById(id);
            if (p == null) continue;
            p.animate().cancel();
            if (id == pageId) {
                p.setVisibility(View.VISIBLE);
                if (doAnim) {
                    p.setAlpha(0f);
                    p.setTranslationX((forward ? 1f : -1f) * 28f * d);
                    p.animate()
                            .alpha(1f)
                            .translationX(0f)
                            .setDuration(GaugeMotion.DUR_STANDARD)
                            .setInterpolator(GaugeMotion.EASE_OUT)
                            .withEndAction(a::refreshDockBlur)
                            .start();
                } else {
                    p.setAlpha(1f);
                    p.setTranslationX(0f);
                }
            } else if (doAnim && id == prevPage && p.getVisibility() == View.VISIBLE) {
                p.animate()
                        .alpha(0f)
                        .translationX((forward ? -1f : 1f) * 14f * d)
                        .setDuration(GaugeMotion.DUR_MICRO)
                        .setInterpolator(GaugeMotion.EASE_EXIT)
                        .withEndAction(() -> {
                            if (pageTransitionToken == token) {
                                p.setVisibility(View.GONE);
                                p.setAlpha(1f);
                                p.setTranslationX(0f);
                            }
                        })
                        .start();
            } else {
                p.setVisibility(View.GONE);
                p.setAlpha(1f);
                p.setTranslationX(0f);
            }
        }
        settingsPage = pageId;
        a.updateBackNavigationState();
        View scroll = settingsFragment.findViewById(R.id.settings_scroll);
        if (scroll != null) {
            scroll.scrollTo(0, 0);
            scroll.post(a::refreshDockBlur);
        }
        a.refreshDockBlur();
    }

    /** 主题两段：纸墨 / 磨砂玻璃。切换时从点的位置圆形扩散。 */
    private void renderThemeSegment() {
        renderSegment(R.id.seg_theme, new String[]{"纸墨", "磨砂玻璃"}, Prefs.theme(a), (v, theme) -> {
            if (theme == Prefs.theme(a)) return;
            v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            ThemeReveal.capture(a, v, a.currentTab, settingsPage);
            Prefs.setTheme(a, theme);
            a.recreate();
        });
    }

    /** 深色模式三段：跟随系统 / 浅色 / 深色。 */
    private void renderNightSegment() {
        renderSegment(R.id.seg_night_mode, new String[]{"跟随系统", "浅色", "深色"}, Prefs.nightMode(a), (v, mode) -> {
            if (mode == Prefs.nightMode(a)) return;
            ThemeReveal.capture(a, v, a.currentTab, settingsPage);
            Prefs.setNightMode(a, mode);
            ClassWidget.updateAll(a.getApplicationContext()); // 桌面小组件跟着换深浅色
            App.applyNightMode(mode); // 会重建 Activity
        });
    }

    private interface SegmentPick { void pick(View v, int index); }

    /** 分段选择器：外框（纸墨发丝描边 / 玻璃浅底）+ 弹性滑行墨块。主题、深色模式共用。 */
    private void renderSegment(int segId, String[] labels, int cur, SegmentPick onPick) {
        LinearLayout seg = settingsFragment.findViewById(segId);
        if (seg == null) return;
        com.ecut.campus.view.GaugeSegmentBar bar;
        if (seg.getChildCount() == 1 && seg.getChildAt(0) instanceof com.ecut.campus.view.GaugeSegmentBar) {
            bar = (com.ecut.campus.view.GaugeSegmentBar) seg.getChildAt(0);
        } else {
            seg.removeAllViews();
            seg.setBackground(null);
            seg.setPadding(0, 0, 0, 0);
            bar = new com.ecut.campus.view.GaugeSegmentBar(a);
            bar.setStyle(12.5f, false, true, 8);
            seg.addView(bar, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        bar.setItems(labels, cur, onPick::pick);
    }

    boolean isInSubPage() {
        return settingsPage != R.id.settings_page_root;
    }

    /** 返回键：在二级页时先回一级页，返回 true 表示已处理。 */
    boolean backToRoot() {
        if (settingsPage == R.id.settings_page_root) return false;
        showPage(R.id.settings_page_root);
        return true;
    }

    private void renderRainHintSub() {
        if (a.isFinishing() || a.isDestroyed()) return;
        TextView sub = settingsFragment.findViewById(R.id.tv_rain_hint_sub);
        if (sub == null) return;
        com.ecut.campus.data.RainForecast.Campus c = RainWeather.currentCampus(a);
        if (!Prefs.rainHint(a)) {
            sub.setText(sub.getContext().getString(R.string.text_settings_tab_sub, c.name, c.region));
            return;
        }
        long fetchedAt = Prefs.rainFetchedAt(a);
        if (fetchedAt > 0L && RainWeather.current(a) != null) {
            String at = com.ecut.campus.data.SyncTimeFormat.format(fetchedAt, System.currentTimeMillis());
            sub.setText(sub.getContext().getString(R.string.text_settings_tab_sub_2, c.name, at));
            return;
        }
        String err = Prefs.rainLastError(a);
        if (!err.isEmpty()) {
            sub.setText(sub.getContext().getString(R.string.text_settings_tab_sub_3, c.name));
            return;
        }
        sub.setText(sub.getContext().getString(R.string.text_settings_tab_sub, c.name, c.region));
    }

    private void showRainCampusPicker(com.google.android.material.materialswitch.MaterialSwitch rainSw) {
        com.ecut.campus.data.RainForecast.Campus[] all = com.ecut.campus.data.RainForecast.Campus.values();
        String[] labels = new String[all.length];
        String curId = Prefs.rainCampus(a);
        int checked = 0;
        for (int i = 0; i < all.length; i++) {
            labels[i] = all[i].displayLabel();
            if (all[i].id.equals(curId)) checked = i;
        }
        GaugeDialog.pickList(a, "WEATHER · 校区预报", "选择下雨预报校区", labels, checked, which -> {
            com.ecut.campus.data.RainForecast.Campus chosen = all[which];
            boolean changed = !chosen.id.equals(Prefs.rainCampus(a));
            Prefs.setRainCampus(a, chosen.id);
            Prefs.syncStudyRoomFromRainCampus(a, chosen);
            if (!Prefs.rainHint(a)) {
                Prefs.setRainHint(a, true);
                rainSw.setChecked(true);
            }
            if (changed) RainWeather.clearCache(a);
            renderRainHintSub();
            RainWeather.refreshIfNeeded(a, true, () -> {
                a.refreshTimetableTab();
                renderRainHintSub();
            }, this::renderRainHintSub);
            GaugeNotice.show(a, changed ? ("已切换为" + chosen.name + "天气") : ("正在刷新" + chosen.name + "天气"));
        });
    }

    private int refreshGeneration;

    private static final class Summary {
        final Grades grades;
        final int courses;
        final int gradeCount;
        final int unread;
        final int snapshots;
        final ScheduleSettings schedule;

        Summary(android.content.Context context, boolean needCourses, boolean needSchedule) {
            grades = GradesStore.load(context);
            gradeCount = grades.totalCourseCount();
            // 只计算显示值。成绩暂时不可读时，不能清空磁盘上的未读标记。
            unread = com.ecut.campus.data.GradeDiff.migrateAndPruneUnreadKeys(
                    Prefs.newGradeKeys(context), grades).size();
            snapshots = DiagLog.snapshotCount(context);
            courses = needCourses ? TimetableStore.load(context).courses.size() : 0;
            schedule = needSchedule ? ScheduleSettingsStore.load(context) : null;
        }
    }

    void refresh() {
        if (settingsFragment == null || a.isDestroyed() || a.isFinishing()) return;
        int generation = ++refreshGeneration;
        android.content.Context app = a.getApplicationContext();
        boolean needCourses = settingsFragment.findViewById(R.id.tv_settings_data_summary) != null;
        boolean needSchedule = settingsFragment.findViewById(R.id.tv_settings_schedule_summary) != null;
        Bg.io(() -> new Summary(app, needCourses, needSchedule), snapshot -> {
            if (generation != refreshGeneration || a.isFinishing() || a.isDestroyed()) return;
            renderSummary(snapshot);
        });

        TextView timetableSummary = settingsFragment.findViewById(R.id.tv_settings_timetable_summary);
        if (timetableSummary != null) {
            String start = Prefs.semesterStartDate(a);
            timetableSummary.setText(timetableSummary.getContext().getString(R.string.text_course_block_actions_name_tv,
                    (Prefs.displayDays(a) == 5 ? "五天模式" : "七天模式"),
                    (start.isEmpty() ? "  ·  未设开学日期" : "")));
        }
        com.google.android.material.materialswitch.MaterialSwitch rainSw =
                settingsFragment.findViewById(R.id.switch_rain_hint);
        if (rainSw != null && rainSw.isChecked() != Prefs.rainHint(a)) {
            rainSw.setChecked(Prefs.rainHint(a));
        }
        renderRainHintSub();
        renderClassRemindSub();

        bindAccountStatus();
        refreshAboutBadge();

        TextView icsSub = settingsFragment.findViewById(R.id.tv_ics_sub);
        if (icsSub != null) {
            icsSub.setText(Prefs.calendarAutoSync(a)
                    ? "已开启自动更新 · 点击写入或导出 .ics"
                    : "一键写入系统日历，或导出 .ics");
        }
    }

    private void renderSummary(Summary snapshot) {
        TextView diagSub = settingsFragment.findViewById(R.id.tv_diag_sub);
        if (diagSub != null) {
            int snaps = snapshot.snapshots;
            diagSub.setText(snaps > 0
                    ? "含 " + snaps + " 份解析失败快照 · 不含账号密码"
                    : "运行日志与页面结构样本 · 不含账号密码");
        }
        Grades grades = snapshot.grades;
        TextView gradeSummary = settingsFragment.findViewById(R.id.tv_settings_grade_summary);
        if (gradeSummary != null) {
            if (snapshot.gradeCount == 0) {
                gradeSummary.setText("尚未同步成绩");
            } else {
                gradeSummary.setText(String.format(Locale.US, "GPA %.2f  ·  加权 %.1f%s",
                        grades.summary.gpa, grades.summary.weightedScore,
                        Prefs.isGradesDemo(a) ? "  ·  演示数据" : ""));
            }
        }

        TextView gradeNew = settingsFragment.findViewById(R.id.tv_settings_grade_new);
        if (gradeNew != null) {
            int n = snapshot.unread;
            if (n > 0) {
                gradeNew.setText(gradeNew.getContext().getString(R.string.text_settings_tab_grade_new, n));
                gradeNew.setTextSize(11f);
                gradeNew.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                gradeNew.setTextColor(G.alarm());
            } else {
                gradeNew.setText("›");
                gradeNew.setTextSize(22f);
                gradeNew.setTypeface(Typeface.DEFAULT);
                gradeNew.setTextColor(G.MUTE);
            }
        }

        TextView scheduleSummary = settingsFragment.findViewById(R.id.tv_settings_schedule_summary);
        if (scheduleSummary != null && snapshot.schedule != null) {
            ScheduleSettings s = snapshot.schedule;
            int n = s.sectionCount();
            scheduleSummary.setText(scheduleSummary.getContext().getString(R.string.text_settings_tab_schedule_summary, n, s.firstClassStart, s.endTime(n)));
        }

        TextView summaryTv = settingsFragment.findViewById(R.id.tv_settings_data_summary);
        if (summaryTv != null) {
            String sync = Prefs.lastSyncTime(a);
            summaryTv.setText(summaryTv.getContext().getString(R.string.text_settings_tab_summary_tv,
                    snapshot.courses,
                    snapshot.gradeCount,
                    (sync.isEmpty() ? "" : ("  ·  更新于 " + sync))));
        }
    }

    void refreshAboutBadge() {
        if (settingsFragment == null) return;
        TextView badge = settingsFragment.findViewById(R.id.tv_about_update_badge);
        if (badge == null) return;
        String tag = Updater.availableUpdateTag(a);
        if (!tag.isEmpty()) {
            badge.setText(badge.getContext().getString(R.string.text_settings_tab_badge, tag));
            badge.setTextColor(G.alarm());
            badge.setVisibility(View.VISIBLE);
        } else {
            badge.setVisibility(View.GONE);
        }
    }

    private void openStudy(SdjtuAcademicPages.Feature feature) {
        a.startActivity(new Intent(a, SdjtuStudyActivity.class)
                .putExtra(WebShellActivity.EXTRA_TARGET_KEY, feature.target));
    }

    private void bindAccountStatus() {
        TextView autoLoginBtn = settingsFragment.findViewById(R.id.btn_settings_auto_login);
        TextView autoLogin = settingsFragment.findViewById(R.id.btn_sdjtu_auto_login);
        TextView status = settingsFragment.findViewById(R.id.host_status_text);
        TextView badge = settingsFragment.findViewById(R.id.tv_settings_node_badge);
        if (autoLoginBtn != null) {
            autoLoginBtn.setEnabled(!a.autoLoginBusy && !SdjtuCredentials.isUpdating());
            autoLoginBtn.setText(a.autoLoginBusy ? "同步中…" : "自动登录");
        }
        if (a.autoLoginBusy) {
            status.setText("正在自动登录…");
            badge.setText("○ 登录中");
            badge.setTextColor(G.alarm());
            autoLogin.setEnabled(false);
            return;
        }
        if (Prefs.hasPortalSession(a) && !SdjtuSessionProbe.hasSchoolCookie(a)) {
            Prefs.setPortalSession(a, false);
            Prefs.setSessionExpired(a, true);
        }
        boolean saved = SdjtuCredentials.isSaved(a);
        boolean connected = Prefs.hasPortalSession(a);
        boolean expired = Prefs.sessionExpired(a);
        boolean paused = SdjtuAutoLogin.isPaused(a);
        autoLogin.setText(saved ? "管理自动登录" : "设置自动登录");
        autoLogin.setEnabled(!SdjtuCredentials.isUpdating());

        long verifiedAt = Prefs.portalSessionVerifiedAt(a);
        long age = verifiedAt > 0 ? Math.max(0L, System.currentTimeMillis() - verifiedAt) : Long.MAX_VALUE;
        if (connected && !expired && !probingSession && age > SdjtuSessionProbe.RECHECK_INTERVAL_MS) {
            probingSession = true;
            SdjtuSessionProbe.probeAsync(a, state -> {
                probingSession = false;
                lastProbeState = state;
                if (a.isFinishing() || a.isDestroyed()) return;
                bindAccountStatus();
                if (state == com.ecut.campus.data.SdjtuSessionCheck.State.EXPIRED) {
                    a.refreshTimetableTab();
                }
            });
        }

        if (expired) {
            com.ecut.campus.data.SessionNotice.Kind kind =
                    com.ecut.campus.data.SessionNotice.of(true, saved, paused, false);
            String stText = com.ecut.campus.data.SessionNotice.status(kind);
            String bdText = com.ecut.campus.data.SessionNotice.badge(kind);
            if (kind == com.ecut.campus.data.SessionNotice.Kind.VERIFY) {
                String pr = SdjtuAutoLogin.pauseReason(a);
                if (SdjtuAutoLogin.REASON_WRONG_CREDENTIALS.equals(pr)) {
                    stText = "账号或密码有误，请点击下方修改";
                    bdText = "● 密码有误";
                } else if (SdjtuAutoLogin.REASON_CAPTCHA.equals(pr)) {
                    stText = "门户需验证码，请先手动登录一次";
                    bdText = "● 需验证码";
                } else if (SdjtuAutoLogin.REASON_LOCKED.equals(pr)) {
                    stText = "账号受限，请稍后或手动登录";
                    bdText = "● 账号受限";
                }
            }
            status.setText(stText);
            badge.setText(bdText);
            badge.setTextColor(G.alarm());
        } else if (connected) {
            if (probingSession && age > SdjtuSessionProbe.STALE_THRESHOLD_MS) {
                status.setText(saved ? "已启用自动登录，正在校验会话…" : "正在校验登录状态…");
                badge.setText("○ 校验中");
                badge.setTextColor(G.MUTE);
            } else if (lastProbeState == com.ecut.campus.data.SdjtuSessionCheck.State.UNKNOWN
                    && age > SdjtuSessionProbe.OFFLINE_STALE_MS) {
                status.setText(saved ? "已启用自动登录，暂无法联网校验" : "暂无法联网确认登录状态");
                badge.setText("○ 待确认");
                badge.setTextColor(G.MUTE);
            } else {
                status.setText(saved ? "已启用自动登录，可直接同步" : "会话有效，可直接同步");
                badge.setText("● 已登录");
                badge.setTextColor(G.INK);
            }
        } else if (saved) {
            status.setText("已启用自动登录，可直接同步");
            badge.setText("○ 待同步");
            badge.setTextColor(G.INK);
        } else {
            status.setText("登录后可同步课表与成绩");
            badge.setText("○ 待连接");
            badge.setTextColor(G.MUTE);
        }
    }

    private static final int[] REMIND_LEADS = {5, 10, 15, 20};

    private com.ecut.campus.view.RulerDialView widgetMaskDial;
    private android.graphics.Bitmap widgetPreviewPhoto;
    private long widgetPreviewPhotoMtime = -1L;

    // ===== 桌面组件：小组件中心 + 统一外观预览 + 刻度遮罩 =====
    private void bindWidget() {
        View pin = settingsFragment.findViewById(R.id.row_widget_pin);
        if (pin != null) pin.setOnClickListener(v -> a.startActivity(WidgetCenterActivity.intent(a)));
        View allow = settingsFragment.findViewById(R.id.row_widget_bg_allow);
        if (allow != null) allow.setOnClickListener(v -> BgAllow.show(a));
        View reset = settingsFragment.findViewById(R.id.btn_widget_bg_reset);
        if (reset != null) reset.setOnClickListener(v -> {
            WidgetBg.clear(a, true);
            com.ecut.campus.data.WidgetStyle.Config gc = WidgetPrefs.loadGlobal(a);
            gc.style = com.ecut.campus.data.WidgetStyle.STYLE_PAPER_LIGHT;
            WidgetPrefs.saveGlobal(a, gc);
            clearPreviewBitmap();
            ClassWidget.updateAll(a.getApplicationContext());
            renderWidgetBg();
            GaugeNotice.show(a, "组件背景已恢复默认");
        });
        android.widget.FrameLayout dialHost = settingsFragment.findViewById(R.id.container_widget_mask_dial);
        if (dialHost != null) {
            dialHost.removeAllViews();
            widgetMaskDial = new com.ecut.campus.view.RulerDialView(a);
            widgetMaskDial.setCompact(true);
            widgetMaskDial.configureScaled(0, 85, Prefs.widgetMask(a), 1, 5, 10, "%");
            widgetMaskDial.setOnValueChanged(p -> {
                TextView tv = settingsFragment.findViewById(R.id.tv_widget_mask);
                if (tv != null) tv.setText(tv.getContext().getString(R.string.text_settings_tab_tv, p));
                renderWidgetPreview(p);
            });
            widgetMaskDial.setOnValueSettled(p -> {
                Prefs.setWidgetMask(a, p);
                ClassWidget.updateAll(a.getApplicationContext()); // 松手就刷新桌面上的小组件
                renderWidgetBg();
            });
            dialHost.addView(widgetMaskDial, new ViewGroup.LayoutParams(-1, -2));
        }
        renderWidgetBg();
    }

    void releasePreviewBitmap() {
        clearPreviewBitmap();
    }

    private void clearPreviewBitmap() {
        if (settingsFragment != null) {
            android.widget.FrameLayout host = settingsFragment.findViewById(R.id.box_widget_live_preview);
            if (host != null) host.removeAllViews();
        }
        if (widgetPreviewPhoto != null && !widgetPreviewPhoto.isRecycled()) {
            widgetPreviewPhoto.recycle();
        }
        widgetPreviewPhoto = null;
        widgetPreviewPhotoMtime = -1L;
    }

    /** 实时 1:1 渲染设置页内嵌的桌面小组件预览卡（拖动遮罩刻度时实时反映背景与文字对比度）。 */
    private void renderWidgetPreview(int maskPercent) {
        android.widget.FrameLayout host = settingsFragment.findViewById(R.id.box_widget_live_preview);
        if (host == null) return;
        host.removeAllViews();

        float d = a.getResources().getDisplayMetrics().density;
        boolean img = WidgetBg.active(a);
        int theme = ClassWidget.theme(a);
        boolean night = ClassWidget.isNight(a, theme);
        float radius = (G.GLASS ? 20f : 12f) * d;

        android.widget.FrameLayout card = new android.widget.FrameLayout(a);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setCornerRadius(radius);
        int baseColor = G.GLASS
                ? (night ? 0xB8171716 : 0xCCF8F7F3)
                : (night ? 0xFF171716 : 0xFFF8F7F3);
        cardBg.setColor(baseColor);
        cardBg.setStroke(Math.max(1, Math.round(d)), night ? 0x26FFFFFF : 0x1A000000);
        card.setBackground(cardBg);
        card.setClipToOutline(true);

        boolean darkText = !night;
        if (img) {
            java.io.File f = WidgetBg.file(a);
            long mt = f.lastModified();
            if (widgetPreviewPhoto == null || widgetPreviewPhoto.isRecycled() || mt != widgetPreviewPhotoMtime) {
                clearPreviewBitmap();
                widgetPreviewPhoto = WidgetBg.loadSource(a, Math.round(280 * d), Math.round(156 * d));
                widgetPreviewPhotoMtime = mt;
            }
            if (widgetPreviewPhoto != null) {
                android.widget.ImageView bgIv = new android.widget.ImageView(a);
                bgIv.setImageBitmap(widgetPreviewPhoto);
                bgIv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                card.addView(bgIv, new android.widget.FrameLayout.LayoutParams(-1, -1));

                int maskColor = WidgetBg.maskColor(night);
                View maskView = new View(a);
                int alpha = Math.round(255 * (float) com.ecut.campus.data.WidgetLook.maskAlpha(maskPercent));
                maskView.setBackgroundColor(maskColor | (alpha << 24));
                card.addView(maskView, new android.widget.FrameLayout.LayoutParams(-1, -1));

                double hg = WidgetBg.headerGray(widgetPreviewPhoto, 280, 156);
                darkText = com.ecut.campus.data.WidgetLook.darkText(
                        hg, com.ecut.campus.data.WidgetLook.gray(maskColor), maskPercent);
            }
        }

        int ink = darkText ? ClassWidget.INK_ON_LIGHT : ClassWidget.INK_ON_DARK;
        int sub = darkText ? ClassWidget.SUB_ON_LIGHT : ClassWidget.SUB_ON_DARK;
        int accent = darkText ? ClassWidget.ACCENT_ON_LIGHT : ClassWidget.ACCENT_ON_DARK;

        LinearLayout inner = new LinearLayout(a);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setPadding(Math.round(14 * d), Math.round(12 * d), Math.round(14 * d), Math.round(12 * d));

        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView headTitle = new TextView(a);
        headTitle.setTextSize(14f);
        headTitle.setTypeface(Typeface.DEFAULT_BOLD);
        headTitle.setTextColor(ink);
        TextView headTag = new TextView(a);
        headTag.setTextSize(10.5f);
        headTag.setTypeface(Typeface.MONOSPACE);
        headTag.setTextColor(sub);

        com.ecut.campus.data.WidgetDay.Card wd = ClassWidget.card(a, System.currentTimeMillis(), 2, com.ecut.campus.data.WidgetDay.WIDE);
        String previewTitle = (wd != null && wd.title != null && !wd.title.isEmpty())
                ? wd.title : "今日周二，还有 2 门课要上";
        headTitle.setText(previewTitle);
        headTag.setText(img ? "PREVIEW · 遮罩 " + maskPercent + "%" : "PREVIEW · 实时预览");
        head.addView(headTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        head.addView(headTag);
        inner.addView(head);

        TextView dateTv = new TextView(a);
        dateTv.setText(wd != null && wd.sub != null && !wd.sub.isEmpty() ? wd.sub : "第 14 周 · 11月29日");
        dateTv.setTextSize(11f);
        dateTv.setTypeface(Typeface.MONOSPACE);
        dateTv.setTextColor(sub);
        dateTv.setPadding(0, Math.round(2 * d), 0, Math.round(8 * d));
        inner.addView(dateTv);

        // 两条实时或示例课程条（严格按 DESIGN.md 仅用通识课名）
        java.util.List<String[]> rows = new java.util.ArrayList<>();
        if (wd != null && !wd.chips.isEmpty()) {
            for (int i = 0; i < Math.min(2, wd.chips.size()); i++) {
                com.ecut.campus.data.WidgetDay.Chip r = wd.chips.get(i);
                rows.add(new String[]{r.name, r.line, String.valueOf(r.colorIndex)});
            }
        } else {
            rows.add(new String[]{"高等数学 A", "08:30–10:05 · 1号楼 203", "0"});
            rows.add(new String[]{"大学英语", "10:25–12:00 · 2号楼 401", "2"});
        }
        int chipAlpha = img ? Math.max(175, Math.min(242, 165 + maskPercent)) : 255;
        for (int i = 0; i < rows.size(); i++) {
            String[] r = rows.get(i);
            int cIdx = 0;
            try { cIdx = Math.abs(Integer.parseInt(r[2])) % TimetableView.PALETTE_BG.length; } catch (Exception ignored) {}
            LinearLayout chip = new LinearLayout(a);
            chip.setOrientation(LinearLayout.HORIZONTAL);
            chip.setGravity(android.view.Gravity.CENTER_VERTICAL);
            chip.setPadding(Math.round(10 * d), Math.round(6 * d), Math.round(10 * d), Math.round(6 * d));
            GradientDrawable cbg = new GradientDrawable();
            cbg.setCornerRadius(Math.round(8 * d));
            int chipFill = TimetableView.paletteBg(cIdx, night);
            cbg.setColor(G.alpha(chipFill, chipAlpha));
            chip.setBackground(cbg);

            int chipFg = TimetableView.paletteFg(cIdx, night);
            TextView cn = new TextView(a);
            cn.setText(r[0]);
            cn.setTextSize(12.5f);
            cn.setTypeface(Typeface.DEFAULT_BOLD);
            cn.setTextColor(chipFg);
            cn.setSingleLine(true);
            cn.setEllipsize(android.text.TextUtils.TruncateAt.END);
            chip.addView(cn, new LinearLayout.LayoutParams(0, -2, 1f));

            TextView cd = new TextView(a);
            cd.setText(r[1]);
            cd.setTextSize(10.5f);
            cd.setTypeface(Typeface.MONOSPACE);
            cd.setTextColor(i == 0 ? (night ? ClassWidget.ACCENT_ON_DARK : ClassWidget.ACCENT_ON_LIGHT) : chipFg);
            cd.setSingleLine(true);
            cd.setPadding(Math.round(8 * d), 0, 0, 0);
            chip.addView(cd);

            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) clp.topMargin = Math.round(6 * d);
            inner.addView(chip, clp);
        }

        card.addView(inner, new android.widget.FrameLayout.LayoutParams(-1, -1));
        host.addView(card, new android.widget.FrameLayout.LayoutParams(-1, -1));
    }

    /** 组件背景一栏：实时预览卡、分段（默认 / 选一张图片）、刻度遮罩尺、按图亮度给的提示。 */
    void renderWidgetBg() {
        boolean img = WidgetBg.active(a);
        int mask = Prefs.widgetMask(a);
        renderSegment(R.id.seg_widget_bg, new String[]{"默认", "选一张图片"}, img ? 1 : 0, (v, i) -> {
            if (i == 1) {
                WidgetBg.pick(a); // 已经有图时再点也能换一张
            } else if (WidgetBg.active(a)) {
                WidgetBg.clear(a, false);
                com.ecut.campus.data.WidgetStyle.Config gc = WidgetPrefs.loadGlobal(a);
                if (gc.style == com.ecut.campus.data.WidgetStyle.STYLE_PHOTO) {
                    gc.style = Prefs.theme(a) == G.THEME_GLASS
                            ? com.ecut.campus.data.WidgetStyle.STYLE_GLASS
                            : com.ecut.campus.data.WidgetStyle.STYLE_PAPER_LIGHT;
                    WidgetPrefs.saveGlobal(a, gc);
                }
                clearPreviewBitmap();
                ClassWidget.updateAll(a.getApplicationContext());
                renderWidgetBg();
            }
        });
        View box = settingsFragment.findViewById(R.id.box_widget_mask);
        if (box != null) box.setVisibility(img ? View.VISIBLE : View.GONE);
        if (widgetMaskDial != null) widgetMaskDial.setValueQuiet(mask);
        TextView mtv = settingsFragment.findViewById(R.id.tv_widget_mask);
        if (mtv != null) mtv.setText(mtv.getContext().getString(R.string.text_settings_tab_tv, mask));
        TextView sub = settingsFragment.findViewById(R.id.tv_widget_bg_sub);
        if (sub != null) {
            com.ecut.campus.data.WidgetStyle.Config gc = WidgetPrefs.loadGlobal(a);
            sub.setText(img && gc.style == com.ecut.campus.data.WidgetStyle.STYLE_PHOTO
                    ? "自定义壁纸 · 遮罩 " + mask + "%"
                    : ("统一风格：" + com.ecut.campus.data.WidgetStyle.styleName(gc.style)
                    + (gc.style == com.ecut.campus.data.WidgetStyle.STYLE_TRANSPARENT ? "" : " · 不透明度 " + gc.bgOpacity + "%")));
        }
        renderWidgetPreview(mask);
        TextView hint = settingsFragment.findViewById(R.id.tv_widget_bg_hint);
        if (hint != null && img) {
            double g = WidgetBg.headerGray(a);
            boolean night = (a.getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    == android.content.res.Configuration.UI_MODE_NIGHT_YES;
            double mg = com.ecut.campus.data.WidgetLook.gray(WidgetBg.maskColor(night));
            int want = g < 0 ? mask : com.ecut.campus.data.WidgetLook.suggestedMask(g, mg, mask);
            hint.setText(want > mask
                    ? "标题处明暗混杂，建议遮罩调至 " + want + "%"
                    : "遮罩越高字越清，文字深浅自动适配");
        }
        TextView pinSub = settingsFragment.findViewById(R.id.tv_widget_pin_sub);
        if (pinSub != null) {
            int n = ClassWidget.placedCount(a);
            pinSub.setText(n > 0
                    ? "已添加 " + n + " 个 · 14 款组件实时预览、6 种外观与独立配置"
                    : "智能卡 · 作业 · 空教室 · 明日 · 考试 · 学期进度 · 工具箱 · 时间轴 · 天气");
        }
        TextView allowSub = settingsFragment.findViewById(R.id.tv_widget_bg_allow_sub);
        if (allowSub != null) allowSub.setText(BgAllow.status(a));
    }

    /** 选完图片回来：后台复制缩小，好了刷新小组件和这一栏。 */
    void onWidgetImagePicked(android.net.Uri uri) {
        GaugeNotice.show(a, "正在处理图片…");
        android.content.Context app = a.getApplicationContext();
        long generation = WidgetBg.beginImport();
        Bg.io(() -> {
            boolean ok = WidgetBg.importFrom(app, uri, generation, () -> {
                com.ecut.campus.data.WidgetStyle.Config gc = WidgetPrefs.loadGlobal(app);
                gc.style = com.ecut.campus.data.WidgetStyle.STYLE_PHOTO;
                WidgetPrefs.saveGlobal(app, gc);
            });
            if (ok) ClassWidget.updateAll(app);
            return ok;
        }, ok -> {
            if (a.isFinishing() || a.isDestroyed()) return;
            renderWidgetBg();
            GaugeNotice.show(a, ok ? "组件背景换好了" : "这张图读不了，换一张试试");
        });
    }

    private void renderClassRemindSub() {
        TextView sub = settingsFragment == null ? null : settingsFragment.findViewById(R.id.tv_class_remind_sub);
        if (sub == null) return;
        sub.setText(ClassReminder.nextScheduleSummary(a, System.currentTimeMillis()));
    }

    private void bindClassRemind() {
        com.google.android.material.materialswitch.MaterialSwitch sw =
                settingsFragment.findViewById(R.id.switch_class_remind);
        View row = settingsFragment.findViewById(R.id.row_class_remind);
        if (sw == null) return;
        sw.setOnCheckedChangeListener(null);
        sw.setChecked(Prefs.classRemind(a));
        renderClassRemindSub();
        sw.setOnCheckedChangeListener((b, on) -> {
            Prefs.setClassRemind(a, on);
            if (on) Notify.requestPermissionIfNeeded(a);
            ClassReminder.reschedule(a);
            renderClassRemindSub();
        });
        if (row != null) row.setOnClickListener(v -> {
            if (!Prefs.classRemind(a)) { sw.setChecked(true); return; }
            String[] items = new String[REMIND_LEADS.length];
            int checked = 1;
            for (int i = 0; i < REMIND_LEADS.length; i++) {
                items[i] = "提前 " + REMIND_LEADS[i] + " 分钟";
                if (REMIND_LEADS[i] == Prefs.classRemindLead(a)) checked = i;
            }
            GaugeDialog.pickList(a, "REMIND · 课前提醒", "上课前多久提醒", items, checked, w -> {
                Prefs.setClassRemindLead(a, REMIND_LEADS[w]);
                ClassReminder.reschedule(a);
                renderClassRemindSub();
            });
        });
    }
    // ===== 1.2.7：通知栏常驻「下一节课」（默认关） =====
    private void bindNextClassNotice() {
        com.google.android.material.materialswitch.MaterialSwitch sw =
                settingsFragment.findViewById(R.id.switch_next_class_notice);
        TextView sub = settingsFragment.findViewById(R.id.tv_next_class_notice_sub);
        View row = settingsFragment.findViewById(R.id.row_next_class_notice);
        if (sw == null) return;
        sw.setOnCheckedChangeListener(null);
        sw.setChecked(Prefs.nextClassNotice(a));
        renderNextClassNoticeSub(sub);
        sw.setOnCheckedChangeListener((b, on) -> {
            Prefs.setNextClassNotice(a, on);
            if (on) Notify.requestPermissionIfNeeded(a);
            NextClassNotice.update(a.getApplicationContext());
            renderNextClassNoticeSub(sub);
        });
        if (row != null) row.setOnClickListener(v -> sw.toggle());
    }

    private void renderNextClassNoticeSub(TextView sub) {
        if (sub == null) return;
        String t = "常驻静音通知，显示课名与教室";
        if (Prefs.nextClassNotice(a) && !ClassReminder.canNotify(a)) t = "通知未开启，无法显示";
        sub.setText(t);
    }
}
