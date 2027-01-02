package com.ecut.campus;

import android.content.Context;
import android.content.SharedPreferences;

import com.ecut.campus.data.SemesterMetaPolicy;

/** 简单偏好设置封装 */
public final class Prefs {

    private static final String FILE = "ecut_campus";
    private static final String KEY_PORTAL_SESSION = "portal_session_ready";
    private static final String KEY_CURRENT_WEEK = "current_week";
    private static final String KEY_LAST_SYNC_TIME = "last_sync_time";
    private static final String KEY_DISPLAY_DAYS = "display_days";
    private static final String KEY_SHOW_INACTIVE = "show_inactive_courses";
    private static final String KEY_SHOW_COURSE_CODE = "show_course_code";
    private static final String KEY_DIM_PAST_COURSES = "dim_past_courses";
    private static final String KEY_HIDDEN_LOCATION_PHRASES = "hidden_location_phrases";
    private static final String KEY_SEMESTER_START = "semester_start_date";
    private static final String KEY_TOTAL_WEEKS = "semester_total_weeks";
    private static final String KEY_GRADES_DEMO = "grades_demo";

    private Prefs() {}

    private static SharedPreferences sp(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    // ===== 1.6.2：隐私政策同意状态 =====
    public static boolean isPrivacyAccepted(Context ctx) {
        return sp(ctx).getBoolean("privacy_policy_accepted_v1", false);
    }

    public static void setPrivacyAccepted(Context ctx, boolean accepted) {
        sp(ctx).edit().putBoolean("privacy_policy_accepted_v1", accepted).apply();
    }

    // ===== 1.0：检查更新 =====
    public static boolean updateAutoCheck(Context ctx) {
        return sp(ctx).getBoolean("update_auto", true);
    }

    public static void setUpdateAutoCheck(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean("update_auto", on).apply();
    }

    public static long updateCheckedAt(Context ctx) {
        return sp(ctx).getLong("update_checked_at", 0L);
    }

    public static void setUpdateCheckedAt(Context ctx, long t) {
        sp(ctx).edit().putLong("update_checked_at", t).apply();
    }

    public static String updateSkippedTag(Context ctx) {
        return sp(ctx).getString("update_skipped", "");
    }

    public static void setUpdateSkippedTag(Context ctx, String tag) {
        sp(ctx).edit().putString("update_skipped", tag).apply();
    }

    /** 静默检查发现的可更新版本标签与版本号（仅用于设置与关于页红点角标提示）。 */
    public static String availableUpdateTag(Context ctx) {
        return sp(ctx).getString("update_available_tag", "");
    }

    public static int availableUpdateCode(Context ctx) {
        return sp(ctx).getInt("update_available_code", 0);
    }

    public static void setAvailableUpdate(Context ctx, String tag, int versionCode) {
        sp(ctx).edit()
                .putString("update_available_tag", tag == null ? "" : tag)
                .putInt("update_available_code", Math.max(0, versionCode))
                .apply();
    }

    /** 是否已经在设置页完成统一门户/办事大厅会话初始化 */
    public static boolean hasPortalSession(Context ctx) {
        return sp(ctx).getBoolean(KEY_PORTAL_SESSION, false);
    }

    public static void setPortalSession(Context ctx, boolean ready) {
        SharedPreferences.Editor ed = sp(ctx).edit().putBoolean(KEY_PORTAL_SESSION, ready);
        ed.putLong("portal_session_verified_at", ready ? System.currentTimeMillis() : 0L);
        ed.apply();
    }

    /** 最近一次确认统一门户/教务会话有效的时间戳（毫秒）。 */
    public static long portalSessionVerifiedAt(Context ctx) {
        return sp(ctx).getLong("portal_session_verified_at", 0L);
    }

    public static void setPortalSessionVerifiedAt(Context ctx, long timeMs) {
        sp(ctx).edit().putLong("portal_session_verified_at", Math.max(0L, timeMs)).apply();
    }

    /** 用户当前查看/锚定的教学周 */
    public static int currentWeek(Context ctx) {
        return sp(ctx).getInt(KEY_CURRENT_WEEK, 1);
    }

    public static boolean hasCurrentWeek(Context ctx) {
        return sp(ctx).contains(KEY_CURRENT_WEEK);
    }

    public static void setCurrentWeek(Context ctx, int week) {
        sp(ctx).edit().putInt(KEY_CURRENT_WEEK,
                Math.max(1, Math.min(WeekMath.OPEN_WEEKS_MAX, week))).apply();
    }

    /** 上次同步成功的时间戳文本 */
    public static String lastSyncTime(Context ctx) {
        return sp(ctx).getString(KEY_LAST_SYNC_TIME, "");
    }

    public static void setLastSyncTime(Context ctx, String text) {
        sp(ctx).edit().putString(KEY_LAST_SYNC_TIME, text == null ? "" : text).apply();
    }

    /** 首次登录后是否已执行过一次性自动后台同步（清空本地数据后重置）。 */
    public static boolean initialSyncDone(Context ctx) {
        return sp(ctx).getBoolean("initial_login_sync_done_v1", false);
    }

    public static void setInitialSyncDone(Context ctx, boolean done) {
        sp(ctx).edit().putBoolean("initial_login_sync_done_v1", done).apply();
    }

    /** 课表显示天数：7 或 5，默认七天 */
    public static int displayDays(Context ctx) {
        return sp(ctx).getInt(KEY_DISPLAY_DAYS, 7) == 5 ? 5 : 7;
    }

    public static void setDisplayDays(Context ctx, int days) {
        sp(ctx).edit().putInt(KEY_DISPLAY_DAYS, days == 5 ? 5 : 7).apply();
    }

    /** 是否显示非本周课程，默认关闭 */
    public static boolean showInactiveCourses(Context ctx) {
        return sp(ctx).getBoolean(KEY_SHOW_INACTIVE, false);
    }

    public static void setShowInactiveCourses(Context ctx, boolean show) {
        sp(ctx).edit().putBoolean(KEY_SHOW_INACTIVE, show).apply();
    }

    public static boolean showCourseCode(Context ctx) {
        return sp(ctx).getBoolean(KEY_SHOW_COURSE_CODE, false);
    }

    public static void setShowCourseCode(Context ctx, boolean show) {
        sp(ctx).edit().putBoolean(KEY_SHOW_COURSE_CODE, show).apply();
    }

    /** 是否将已过去的课程和考试卡片自动变灰（默认开启）。 */
    public static boolean dimPastCourses(Context ctx) {
        return sp(ctx).getBoolean(KEY_DIM_PAST_COURSES, true);
    }

    public static void setDimPastCourses(Context ctx, boolean dim) {
        sp(ctx).edit().putBoolean(KEY_DIM_PAST_COURSES, dim).apply();
    }

    public static String hiddenLocationPhrases(Context ctx) {
        return sp(ctx).getString(KEY_HIDDEN_LOCATION_PHRASES, "");
    }

    public static void setHiddenLocationPhrases(Context ctx, String phrases) {
        sp(ctx).edit().putString(KEY_HIDDEN_LOCATION_PHRASES, phrases).apply();
    }

    /**
     * 兼容缓存：主源是 timetable_semesters.json。
     * 只允许 SemesterArchive 刷新，业务代码应读写归档。
     */
    public static String semesterStartDate(Context ctx) {
        return sp(ctx).getString(KEY_SEMESTER_START, "");
    }

    /** 仅供 SemesterArchive 镜像同步；业务代码不要调用。 */
    public static void setSemesterStartDate(Context ctx, String date) {
        sp(ctx).edit().putString(KEY_SEMESTER_START, date == null ? "" : date).apply();
    }

    /**
     * 界面上可用的周跨度。不再让用户设定「学期总周数」：
     * 只看开学日期，周次一直往后排（见 WeekMath.openWeekSpan）。
     */
    public static int totalWeeks(Context ctx) {
        return WeekMath.openWeekSpan(WeekMath.normalizeToMonday(semesterStartDate(ctx)));
    }

    /** 归档里存的旧周数字段，只用于原样回写，不参与界面。 */
    public static int storedTotalWeeks(Context ctx) {
        return SemesterMetaPolicy.clampWeeks(
                sp(ctx).getInt(KEY_TOTAL_WEEKS, SemesterMetaPolicy.DEFAULT_WEEKS));
    }

    /** 仅供 SemesterArchive 镜像同步；业务代码不要调用。 */
    public static void setTotalWeeks(Context ctx, int weeks) {
        sp(ctx).edit().putInt(KEY_TOTAL_WEEKS,
                SemesterMetaPolicy.clampWeeks(weeks)).apply();
    }

    /** 当前成绩是否为主动载入的演示数据 */
    public static boolean isGradesDemo(Context ctx) {
        return sp(ctx).getBoolean(KEY_GRADES_DEMO, false);
    }

    public static void setGradesDemo(Context ctx, boolean demo) {
        sp(ctx).edit().putBoolean(KEY_GRADES_DEMO, demo).apply();
    }

    // ===== 0.4：外观、同步状态、新成绩 =====
    /** 一屏显示全部 10 节（压缩课块高度）。 */
    public static boolean fitAllSections(Context ctx) { return sp(ctx).getBoolean("fit_all_sections", false); }
    public static void setFitAllSections(Context ctx, boolean v) { sp(ctx).edit().putBoolean("fit_all_sections", v).apply(); }

    /** 0 纸墨，1 磨砂玻璃（默认）。 */
    public static int theme(Context ctx) { return sp(ctx).getInt("ui_theme", G.THEME_GLASS); }
    public static void setTheme(Context ctx, int t) { sp(ctx).edit().putInt("ui_theme", t).apply(); }

    /** 深色模式：0 跟随系统，1 浅色（默认），2 深色。 */
    public static int nightMode(Context ctx) { return sp(ctx).getInt("night_mode", 1); }
    public static void setNightMode(Context ctx, int m) { sp(ctx).edit().putInt("night_mode", m).apply(); }

    /** 上次成功同步课表的时间戳（毫秒）。 */
    public static long timetableSyncedAt(Context ctx) { return sp(ctx).getLong("tt_synced_at", 0L); }
    public static void setTimetableSyncedAt(Context ctx, long t) { sp(ctx).edit().putLong("tt_synced_at", t).apply(); }
    /** 上次成功同步成绩的时间戳（毫秒）。 */
    public static long gradesSyncedAt(Context ctx) { return sp(ctx).getLong("grades_synced_at", 0L); }
    public static void setGradesSyncedAt(Context ctx, long t) { sp(ctx).edit().putLong("grades_synced_at", t).apply(); }

    /** 门户/零信任登录是否已失效（同步时检测到跳回登录页）。 */
    public static boolean sessionExpired(Context ctx) { return sp(ctx).getBoolean("session_expired", false); }
    public static void setSessionExpired(Context ctx, boolean v) { sp(ctx).edit().putBoolean("session_expired", v).apply(); }

    /** 新出、尚未查看的成绩 key（GradeDiff.key），用 \n 分隔。 */
    public static java.util.Set<String> newGradeKeys(Context ctx) {
        String raw = sp(ctx).getString("new_grade_keys", "");
        java.util.Set<String> set = new java.util.HashSet<>();
        for (String k : raw.split("\n")) if (!k.isEmpty()) set.add(k);
        return set;
    }
    public static void setNewGradeKeys(Context ctx, java.util.Collection<String> keys) {
        sp(ctx).edit().putString("new_grade_keys", String.join("\n", keys)).apply();
    }

    public static boolean gradeNotify(Context ctx) { return sp(ctx).getBoolean("grade_notify", true); }
    public static void setGradeNotify(Context ctx, boolean v) { sp(ctx).edit().putBoolean("grade_notify", v).apply(); }

    /** 课表变动（调课/换教室）后台提醒，默认开启。 */
    public static boolean scheduleChangeNotify(Context ctx) { return sp(ctx).getBoolean("schedule_change_notify", true); }
    public static void setScheduleChangeNotify(Context ctx, boolean v) { sp(ctx).edit().putBoolean("schedule_change_notify", v).apply(); }

    /** 课前提醒，默认关。 */
    public static boolean classRemind(Context ctx) { return sp(ctx).getBoolean("class_remind", false); }
    public static void setClassRemind(Context ctx, boolean v) { sp(ctx).edit().putBoolean("class_remind", v).apply(); }
    /** 提前几分钟提醒（5/10/15/20），默认 10。 */
    public static int classRemindLead(Context ctx) { return sp(ctx).getInt("class_remind_lead", 10); }
    public static void setClassRemindLead(Context ctx, int m) { sp(ctx).edit().putInt("class_remind_lead", m).apply(); }

    public static String shareName(Context ctx) { return sp(ctx).getString("share_name", ""); }
    public static void setShareName(Context ctx, String n) { sp(ctx).edit().putString("share_name", n).apply(); }

    /** 课表变动后自动同步写入系统日历「驴驴课表」（默认关）。 */
    public static boolean calendarAutoSync(Context ctx) { return sp(ctx).getBoolean("calendar_auto_sync", false); }
    public static void setCalendarAutoSync(Context ctx, boolean v) { sp(ctx).edit().putBoolean("calendar_auto_sync", v).apply(); }
    public static long calendarSyncedAt(Context ctx) { return sp(ctx).getLong("calendar_synced_at", 0L); }
    public static void setCalendarSyncedAt(Context ctx, long t) { sp(ctx).edit().putLong("calendar_synced_at", t).apply(); }

    /**
     * 判断升级前的本地状态是否属于非交院学校（需要清理旧校会话、成绩缓存与未读提醒）。
     * 纯 Java 可测，便于覆盖单校升级与跨校迁移边界。
     */
    static boolean isForeignSchoolState(String previousSchoolId,
                                        boolean hasPortalHost,
                                        boolean hasCustomSchool,
                                        boolean hasCalendarImg,
                                        boolean hasPortalSession,
                                        long timetableSyncedAt,
                                        String lastSyncTime,
                                        boolean hasGradesFile,
                                        boolean hasUnreadGrades,
                                        String sdjtuAcademicBase,
                                        boolean hasSdjtuCredentials,
                                        boolean hasSdjtuStudyData,
                                        boolean hasQiangzhiTimetable,
                                        boolean hasForeignTimetable) {
        String previous = previousSchoolId == null ? "" : previousSchoolId.trim();
        if (!previous.isEmpty()) {
            return !"sdjtu".equals(previous);
        }
        boolean hasForeignArtifact = hasPortalHost || hasCustomSchool || hasCalendarImg || hasForeignTimetable;
        if (hasForeignArtifact) {
            return true;
        }
        boolean hasSdjtuSignal = !com.ecut.campus.data.SdjtuPortal.academicBase(sdjtuAcademicBase).isEmpty()
                || hasSdjtuCredentials || hasSdjtuStudyData || hasQiangzhiTimetable;
        if (hasSdjtuSignal) {
            return false;
        }
        return hasPortalSession
                || timetableSyncedAt > 0
                || (lastSyncTime != null && !lastSyncTime.isEmpty())
                || hasGradesFile
                || hasUnreadGrades;
    }

    /** 兼容从尚未清理 grades.json 的早期 1.3.14 覆盖升级：仅在确认尚未同步交院时补清旧校成绩与通知。 */
    static boolean shouldClearGradesOnFollowUp(boolean alreadyMigratedSchool,
                                               boolean alreadyMigratedGrades,
                                               boolean preserveLegacyDates,
                                               boolean hasPortalSession,
                                               String sdjtuAcademicBase,
                                               String lastSyncTime) {
        if (!alreadyMigratedSchool || alreadyMigratedGrades) return false;
        if (!preserveLegacyDates) return false;
        boolean syncedOnSdjtu = hasPortalSession
                || !com.ecut.campus.data.SdjtuPortal.academicBase(sdjtuAcademicBase).isEmpty()
                || (lastSyncTime != null && !lastSyncTime.isEmpty());
        return !syncedOnSdjtu;
    }

    /** 只迁移旧版学校入口、身份状态与非交院成绩缓存；课表归档、手动设置及本机交院凭据保留。 */
    static void migrateSchoolSettings(Context ctx) {
        SharedPreferences prefs = sp(ctx);
        boolean migratedSchool = prefs.getBoolean("sdjtu_only_migrated", false);
        boolean migratedGrades = prefs.getBoolean("sdjtu_only_grades_migrated", false);
        if (migratedSchool && migratedGrades) return;

        if (migratedSchool) {
            boolean clearForeignGrades = shouldClearGradesOnFollowUp(
                    true, false, preserveLegacySemesterDates(ctx),
                    hasPortalSession(ctx), sdjtuAcademicBase(ctx), lastSyncTime(ctx));
            SharedPreferences.Editor edit = prefs.edit();
            boolean done = true;
            if (clearForeignGrades) {
                com.ecut.campus.data.GradesStore.clear(ctx);
                Notify.cancelNewGrades(ctx);
                edit.remove("new_grade_keys").remove(KEY_GRADES_DEMO);
                done = !com.ecut.campus.data.GradesStore.exists(ctx);
            }
            if (done) edit.putBoolean("sdjtu_only_grades_migrated", true);
            edit.apply();
            return;
        }

        String previous = prefs.getString("school_id", "");
        boolean hasPortalHost = prefs.contains("portal_host");
        boolean hasCustomSchool = !prefs.getString("custom_school", "").trim().isEmpty();
        boolean hasCalendarImg = !prefs.getString("calendar_img", "").trim().isEmpty();
        boolean hasGradesFile = com.ecut.campus.data.GradesStore.exists(ctx);
        boolean hasUnreadGrades = !newGradeKeys(ctx).isEmpty();
        boolean hasSdjtuCreds = false;
        boolean hasSdjtuStudy = false;
        int origin = SemesterMetaPolicy.ORIGIN_NONE;
        if (previous.trim().isEmpty()) {
            hasSdjtuCreds = SdjtuCredentials.hasAnyState(ctx);
            hasSdjtuStudy = SdjtuStudyStore.hasAnySnapshot(ctx) || SdjtuStudyRoute.hasAnyRoute(ctx);
            origin = com.ecut.campus.data.SemesterArchive.inspectJwglxtOrigin(ctx);
        }
        boolean foreign = isForeignSchoolState(
                previous, hasPortalHost, hasCustomSchool, hasCalendarImg,
                hasPortalSession(ctx), timetableSyncedAt(ctx), lastSyncTime(ctx),
                hasGradesFile, hasUnreadGrades, sdjtuAcademicBase(ctx),
                hasSdjtuCreds, hasSdjtuStudy,
                (origin & SemesterMetaPolicy.ORIGIN_QIANGZHI) != 0,
                (origin & SemesterMetaPolicy.ORIGIN_FOREIGN) != 0);

        SharedPreferences.Editor edit = prefs.edit()
                .remove("school_id").remove("custom_school").remove("targets_json")
                .remove("portal_host").remove("calendar_img");
        boolean gradesDone = true;
        if (foreign) {
            com.ecut.campus.data.GradesStore.clear(ctx);
            Notify.cancelNewGrades(ctx);
            gradesDone = !com.ecut.campus.data.GradesStore.exists(ctx);
            edit.remove(KEY_PORTAL_SESSION).remove("session_expired")
                    .remove("sdjtu_academic_base").remove(KEY_LAST_SYNC_TIME)
                    .remove("tt_synced_at").remove("new_grade_keys")
                    .remove(KEY_GRADES_DEMO)
                    .putBoolean("preserve_legacy_semester_dates", true);
        }
        edit.putBoolean("sdjtu_only_migrated", true);
        if (gradesDone) edit.putBoolean("sdjtu_only_grades_migrated", true);
        edit.apply();
    }

    public static boolean preserveLegacySemesterDates(Context ctx) {
        return sp(ctx).getBoolean("preserve_legacy_semester_dates", false);
    }

    static String sdjtuAcademicBase(Context ctx) {
        return sp(ctx).getString("sdjtu_academic_base", "");
    }

    static void setSdjtuAcademicBase(Context ctx, String base) {
        sp(ctx).edit().putString("sdjtu_academic_base", base).apply();
    }

    /** 小组件背景：false = 默认纸色，true = 自选图片（files/widget_bg.jpg）。版本号每换一次图 / 改一次遮罩就变，用来刷新缓存。 */
    public static boolean widgetBgImage(Context ctx) { return sp(ctx).getBoolean("widget_bg_image", false); }
    public static void setWidgetBgImage(Context ctx, boolean on) { sp(ctx).edit().putBoolean("widget_bg_image", on).putLong("widget_bg_ver", System.currentTimeMillis()).apply(); }
    public static long widgetBgVer(Context ctx) { return sp(ctx).getLong("widget_bg_ver", 0L); }
    /** 遮罩强度 %，默认 35（见 data/WidgetLook）。 */
    public static int widgetMask(Context ctx) { return com.ecut.campus.data.WidgetLook.clampMask(sp(ctx).getInt("widget_mask", com.ecut.campus.data.WidgetLook.MASK_DEFAULT)); }
    public static void setWidgetMask(Context ctx, int p) { sp(ctx).edit().putInt("widget_mask", com.ecut.campus.data.WidgetLook.clampMask(p)).putLong("widget_bg_ver", System.currentTimeMillis()).apply(); }
    // ===== 1.2.7 =====
    /** 通知栏常驻「下一节课」，默认关。 */
    public static boolean nextClassNotice(Context ctx) { return sp(ctx).getBoolean("next_class_notice", false); }
    public static void setNextClassNotice(Context ctx, boolean v) { sp(ctx).edit().putBoolean("next_class_notice", v).apply(); }
    static String legacyLauncherAlias(Context ctx) {
        String saved = sp(ctx).getString("app_icon", "");
        if ("art".equals(saved)) return "com.ecut.campus.LauncherArt";
        if ("benben".equals(saved)) return "com.ecut.campus.LauncherBenben";
        return "com.ecut.campus.LauncherPear";
    }
    /** 小组件上次「不靠打开 App」自己刷新的时间（闹钟 / 兜底 / 系统），诊断日志用。 */
    public static long widgetBgRefreshAt(Context ctx) { return sp(ctx).getLong("widget_bg_refresh_at", 0L); }
    public static void markWidgetBgRefresh(Context ctx) { sp(ctx).edit().putLong("widget_bg_refresh_at", System.currentTimeMillis()).apply(); }

    // ===== 1.2.10：课块下雨提示 =====
    /** 课块下雨提示开关，默认开启。 */
    public static boolean rainHint(Context ctx) { return sp(ctx).getBoolean("rain_hint", true); }
    public static void setRainHint(Context ctx, boolean on) { sp(ctx).edit().putBoolean("rain_hint", on).apply(); }
    /** 下雨预报对应校区（wuyingshan / changqing / weihai），默认无影山校区。 */
    public static String rainCampus(Context ctx) {
        return sp(ctx).getString("rain_campus", com.ecut.campus.data.RainForecast.Campus.WUYINGSHAN.id);
    }
    public static void setRainCampus(Context ctx, String campusId) {
        sp(ctx).edit().putString("rain_campus", com.ecut.campus.data.RainForecast.Campus.byId(campusId).id).apply();
    }
    /** 上次成功拉取天气预报的时间戳（毫秒）。 */
    public static long rainFetchedAt(Context ctx) { return sp(ctx).getLong("rain_fetched_at", 0L); }
    public static void setRainFetchedAt(Context ctx, long t) { sp(ctx).edit().putLong("rain_fetched_at", t).apply(); }
    /** 上次成功拉取天气预报的数据源标识（official / open-meteo）。 */
    public static String rainSource(Context ctx) { return sp(ctx).getString("rain_source", ""); }
    public static void setRainSource(Context ctx, String src) {
        sp(ctx).edit().putString("rain_source", src == null ? "" : src).apply();
    }
    /** 最近一次天气拉取失败摘要（成功后清空），用于设置页提示与诊断日志。 */
    public static String rainLastError(Context ctx) { return sp(ctx).getString("rain_last_error", ""); }
    public static void setRainLastError(Context ctx, String err) {
        sp(ctx).edit().putString("rain_last_error", err == null ? "" : err).apply();
    }

    // ===== 1.6.1：查空教室常用校区与教学楼记忆（与天气校区双向联动） =====
    public static String studyRoomCampusValue(Context ctx) {
        return sp(ctx).getString("study_room_campus_val", "");
    }

    public static String studyRoomCampusLabel(Context ctx) {
        return sp(ctx).getString("study_room_campus_lbl", "");
    }

    public static String studyRoomBuildingValue(Context ctx) {
        return sp(ctx).getString("study_room_building_val", "");
    }

    public static String studyRoomBuildingLabel(Context ctx) {
        return sp(ctx).getString("study_room_building_lbl", "");
    }

    /** 查空教室默认校区提示词：优先用上次查询记住的校区，未查过时跟随天气校区偏好。 */
    public static String effectiveStudyRoomCampusHint(Context ctx) {
        String saved = studyRoomCampusLabel(ctx).trim();
        if (!saved.isEmpty()) return saved;
        return com.ecut.campus.data.RainForecast.Campus.byId(rainCampus(ctx)).name;
    }

    /** 查空教室默认教学楼提示词：优先用上次同校区记住的教学楼，否则按校区给默认教学楼提示。 */
    public static String effectiveStudyRoomBuildingHint(Context ctx) {
        String savedBld = studyRoomBuildingLabel(ctx).trim();
        if (!savedBld.isEmpty()) return savedBld;
        return com.ecut.campus.data.SdjtuStudyFormat.defaultBuildingHintForCampus(
                effectiveStudyRoomCampusHint(ctx));
    }

    /**
     * 记住用户查询的空教室校区与教学楼；若识别出交院三大校区且与当前天气校区不同，同步更新天气校区并返回 true。
     */
    public static boolean saveStudyRoomPlace(Context ctx, String campusVal, String campusLbl,
                                             String buildingVal, String buildingLbl) {
        String cVal = campusVal == null ? "" : campusVal.trim();
        String cLbl = campusLbl == null ? "" : campusLbl.trim();
        String bVal = buildingVal == null ? "" : buildingVal.trim();
        String bLbl = buildingLbl == null ? "" : buildingLbl.trim();
        if (cVal.isEmpty() && cLbl.isEmpty()) return false;
        SharedPreferences.Editor ed = sp(ctx).edit()
                .putString("study_room_campus_val", cVal)
                .putString("study_room_campus_lbl", cLbl)
                .putString("study_room_building_val", bVal)
                .putString("study_room_building_lbl", bLbl);
        com.ecut.campus.data.RainForecast.Campus matched =
                com.ecut.campus.data.RainForecast.Campus.matchLabel(cLbl);
        boolean rainChanged = matched != null && !matched.id.equals(rainCampus(ctx));
        if (rainChanged) {
            ed.putString("rain_campus", matched.id);
        }
        ed.apply();
        return rainChanged;
    }

    /** 用户在设置中切换天气校区时，若尚未记住该校区的教学楼，联动更新查空教室默认校区。 */
    public static void syncStudyRoomFromRainCampus(Context ctx, com.ecut.campus.data.RainForecast.Campus chosen) {
        if (chosen == null) return;
        String savedLbl = studyRoomCampusLabel(ctx);
        com.ecut.campus.data.RainForecast.Campus savedCampus =
                com.ecut.campus.data.RainForecast.Campus.matchLabel(savedLbl);
        if (savedLbl.isEmpty() || savedCampus != chosen) {
            sp(ctx).edit()
                    .putString("study_room_campus_val", "")
                    .putString("study_room_campus_lbl", chosen.name)
                    .putString("study_room_building_val", "")
                    .putString("study_room_building_lbl",
                            com.ecut.campus.data.SdjtuStudyFormat.defaultBuildingHintForCampus(chosen.name))
                    .apply();
        }
    }

    public static void clearStudyRoomPlace(Context ctx) {
        sp(ctx).edit()
                .remove("study_room_campus_val")
                .remove("study_room_campus_lbl")
                .remove("study_room_building_val")
                .remove("study_room_building_lbl")
                .apply();
    }

    // ===== 1.3.20：考试倒计时、Wi-Fi 后台更新 =====
    /** 考前一天与考前一小时提醒，默认开启。 */
    public static boolean examRemind(Context ctx) { return sp(ctx).getBoolean("exam_remind", true); }
    public static void setExamRemind(Context ctx, boolean on) { sp(ctx).edit().putBoolean("exam_remind", on).apply(); }
    /** 是否把考试安排叠加显示在课表中，默认开启。 */
    public static boolean examInTimetable(Context ctx) { return sp(ctx).getBoolean("exam_in_timetable", true); }
    public static void setExamInTimetable(Context ctx, boolean on) { sp(ctx).edit().putBoolean("exam_in_timetable", on).apply(); }
    /** 检测到 Wi-Fi 时自动后台下载新版本安装包，默认关闭。 */
    public static boolean updateWifiBackground(Context ctx) { return sp(ctx).getBoolean("update_wifi_bg", false); }
    public static void setUpdateWifiBackground(Context ctx, boolean on) { sp(ctx).edit().putBoolean("update_wifi_bg", on).apply(); }

    // ===== 按学期独立记录课表同步时间（避免历史同步覆盖当前学期时间戳） =====
    public static long semesterSyncedAt(Context ctx, String semesterId) {
        if (semesterId == null || semesterId.trim().isEmpty()) return 0L;
        return sp(ctx).getLong("semester_synced_at_" + semesterId.trim(), 0L);
    }
    public static void setSemesterSyncedAt(Context ctx, String semesterId, long timeMs) {
        if (semesterId == null || semesterId.trim().isEmpty()) return;
        sp(ctx).edit().putLong("semester_synced_at_" + semesterId.trim(), Math.max(0L, timeMs)).apply();
    }

    // ===== 成绩通知隐私等级（默认隐藏分数，避免翻牌前剧透） =====
    public static final int GRADE_NOTIFY_FULL = 0;
    public static final int GRADE_NOTIFY_HIDE_SCORE = 1;
    public static final int GRADE_NOTIFY_HIDE_COURSE = 2;
    public static final int GRADE_NOTIFY_PRIVATE = 3;

    public static int gradeNotifyPrivacy(Context ctx) {
        return sp(ctx).getInt("grade_notify_privacy", GRADE_NOTIFY_HIDE_SCORE);
    }
    public static void setGradeNotifyPrivacy(Context ctx, int level) {
        int clamped = Math.max(GRADE_NOTIFY_FULL, Math.min(GRADE_NOTIFY_PRIVATE, level));
        sp(ctx).edit().putInt("grade_notify_privacy", clamped).apply();
    }

    // ===== 系统日历同步目标学期与托管事件 ID 追踪 =====
    public static String calendarTargetSemesterId(Context ctx) {
        return sp(ctx).getString("calendar_target_semester_id", "");
    }
    public static void setCalendarTargetSemesterId(Context ctx, String semId) {
        sp(ctx).edit().putString("calendar_target_semester_id", semId == null ? "" : semId.trim()).apply();
    }
    public static java.util.Set<String> calendarManagedIds(Context ctx, String kindKey) {
        java.util.Set<String> s = sp(ctx).getStringSet("calendar_managed_" + kindKey, null);
        return s == null ? new java.util.LinkedHashSet<>() : new java.util.LinkedHashSet<>(s);
    }
    public static void setCalendarManagedIds(Context ctx, String kindKey, java.util.Set<String> ids) {
        sp(ctx).edit().putStringSet("calendar_managed_" + kindKey,
                ids == null ? new java.util.LinkedHashSet<>() : new java.util.LinkedHashSet<>(ids)).apply();
    }
    public static boolean calendarManagedMigrated(Context ctx) {
        return sp(ctx).getBoolean("calendar_managed_migrated_v1", false);
    }
    public static void setCalendarManagedMigrated(Context ctx, boolean migrated) {
        sp(ctx).edit().putBoolean("calendar_managed_migrated_v1", migrated).apply();
    }
    public static boolean calendarClassMigrated(Context ctx) {
        return sp(ctx).getBoolean("calendar_class_migrated_v2", false);
    }
    public static void setCalendarClassMigrated(Context ctx, boolean migrated) {
        sp(ctx).edit().putBoolean("calendar_class_migrated_v2", migrated).apply();
    }
    public static boolean calendarExamMigrated(Context ctx) {
        return sp(ctx).getBoolean("calendar_exam_migrated_v2", false);
    }
    public static void setCalendarExamMigrated(Context ctx, boolean migrated) {
        sp(ctx).edit().putBoolean("calendar_exam_migrated_v2", migrated).apply();
    }
}
