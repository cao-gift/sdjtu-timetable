package com.ecut.campus;

import android.Manifest;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.ecut.campus.data.ExamCountdown;
import com.ecut.campus.data.IcsExporter;
import com.ecut.campus.data.SemesterArchive;
import com.ecut.campus.data.Timetable;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 系统日历直写与自动更新：
 * - 使用独立本地日历账户「驴驴课表」（ACCOUNT_TYPE_LOCAL），只管理由本应用写入的课程与考试事件，
 *   保留用户在该日历下手动添加的个人备注与日程；
 * - 所有同步入口经由同一个串行执行队列与锁执行，并将并发异步请求合并为一次待执行任务，杜绝重复日程；
 * - 区分浏览学期与日历同步目标学期，浏览历史学期或单独同步考试时绝不误替换当前学期课程。
 */
final class CalendarSyncManager {

    static final int REQ_CALENDAR_PERM = 42;
    private static final String ACCOUNT_NAME = "lvlv_timetable";
    private static final String CALENDAR_NAME = "驴驴课表";
    private static final String TZ = "Asia/Shanghai";
    private static final String SYNC_PREFIX_CLASS = "lvlv:cls:";
    private static final String SYNC_PREFIX_EXAM = "lvlv:exam:";

    private static final Object SYNC_LOCK = new Object();
    private static final ExecutorService SERIAL_EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "lvlv-calendar-sync");
        t.setDaemon(true);
        return t;
    });
    private static final Object QUEUE_LOCK = new Object();
    private static boolean asyncRunning;
    private static boolean pendingFullSync;
    private static boolean pendingExamsOnly;

    private static boolean pendingAutoEnable;

    private CalendarSyncManager() {}

    static boolean hasPermission(Context c) {
        return ContextCompat.checkSelfPermission(c, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
                && ContextCompat.checkSelfPermission(c, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED;
    }

    static void showMenu(MainActivity a, Runnable onUpdated) {
        boolean auto = Prefs.calendarAutoSync(a);
        String[] items = {
                "一键写入系统日历（课表 + 考试）",
                "课表更新时自动同步日历：" + (auto ? "已开启" : "已关闭"),
                "导出 .ics 日历文件"
        };
        new AlertDialog.Builder(a)
                .setTitle("手机日历")
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        pendingAutoEnable = false;
                        requestOrSync(a, onUpdated);
                    } else if (which == 1) {
                        if (auto) {
                            Prefs.setCalendarAutoSync(a, false);
                            GaugeNotice.show(a, "已关闭自动同步系统日历");
                            if (onUpdated != null) onUpdated.run();
                        } else {
                            pendingAutoEnable = true;
                            requestOrSync(a, onUpdated);
                        }
                    } else {
                        a.exportIcs();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static void requestOrSync(Activity a, Runnable onUpdated) {
        if (!hasPermission(a)) {
            a.requestPermissions(new String[]{
                    Manifest.permission.READ_CALENDAR,
                    Manifest.permission.WRITE_CALENDAR
            }, REQ_CALENDAR_PERM);
            return;
        }
        if (pendingAutoEnable) {
            Prefs.setCalendarAutoSync(a, true);
            pendingAutoEnable = false;
        }
        runSyncWithFeedback(a, onUpdated);
    }

    static void onPermissionResult(MainActivity a, int[] grantResults, Runnable onUpdated) {
        boolean ok = grantResults != null && grantResults.length > 0;
        if (ok) {
            for (int r : grantResults) {
                if (r != PackageManager.PERMISSION_GRANTED) { ok = false; break; }
            }
        }
        if (!ok) {
            pendingAutoEnable = false;
            GaugeNotice.showLong(a, "未授予日历权限，可改用「导出 .ics 日历文件」");
            return;
        }
        if (pendingAutoEnable) {
            Prefs.setCalendarAutoSync(a, true);
            pendingAutoEnable = false;
        }
        runSyncWithFeedback(a, onUpdated);
    }

    private static void runSyncWithFeedback(Activity a, Runnable onUpdated) {
        GaugeNotice.show(a, "正在写入系统日历…");
        Context app = a.getApplicationContext();
        SERIAL_EXEC.execute(() -> {
            Result res = syncInternal(app, true, false);
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                if (res.error != null) {
                    GaugeNotice.showLong(a, res.error);
                } else {
                    String msg = "已写入系统日历：" + res.classCount + " 节课程"
                            + (res.examCount > 0 ? "、" + res.examCount + " 场考试" : "");
                    GaugeNotice.showLong(a, msg);
                }
                if (onUpdated != null) onUpdated.run();
            });
        });
    }

    /** 开启自动更新且有权限时，在后台串行静默刷新「驴驴课表」系统日历（并发请求自动合并）。 */
    static void syncIfEnabledAsync(Context ctx) {
        enqueueAsync(ctx, false);
    }

    /** 同学期考试可能替代课程或被撤回，需同时更新已托管课程。 */
    static void syncExamsIfEnabledAsync(Context ctx) {
        enqueueAsync(ctx, true);
    }

    private static void enqueueAsync(Context ctx, boolean examsOnly) {
        if (ctx == null || !Prefs.calendarAutoSync(ctx) || !hasPermission(ctx)) return;
        Context app = ctx.getApplicationContext();
        boolean launch;
        synchronized (QUEUE_LOCK) {
            if (examsOnly) pendingExamsOnly = true;
            else pendingFullSync = true;
            launch = !asyncRunning;
            if (launch) asyncRunning = true;
        }
        if (!launch) return;
        SERIAL_EXEC.execute(() -> {
            while (true) {
                boolean doFull;
                boolean doExams;
                synchronized (QUEUE_LOCK) {
                    doFull = pendingFullSync;
                    doExams = pendingExamsOnly;
                    pendingFullSync = false;
                    pendingExamsOnly = false;
                    if (!doFull && !doExams) {
                        asyncRunning = false;
                        return;
                    }
                }
                try {
                    if (doFull) {
                        Result r = syncInternal(app, false, false);
                        if (doExams && !r.includedExams) {
                            syncInternal(app, false, true);
                        }
                    } else {
                        syncInternal(app, false, true);
                    }
                } catch (Throwable t) {
                    DiagLog.error(app, "calendar", "后台串行日历同步异常", t);
                }
            }
        });
    }

    static final class Result {
        int classCount;
        int examCount;
        boolean includedExams;
        String error;
    }

    /** 串行执行全量系统日历同步（含并发锁，外部直接调用亦不会产生重复日程）。 */
    static Result syncNow(Context ctx) {
        return syncInternal(ctx, true, false);
    }

    private static Result syncInternal(Context ctx, boolean manualTrigger, boolean examsOnly) {
        synchronized (SYNC_LOCK) {
            Result res = new Result();
            if (!hasPermission(ctx)) {
                res.error = "缺少系统日历权限";
                return res;
            }

            JSONObject examSnap = SdjtuStudyStore.load(ctx, SdjtuAcademicPages.Feature.EXAMS);
            JSONObject examData = examSnap == null ? null : examSnap.optJSONObject("data");
            String examTerm = examData == null ? "" : examData.optString("term", "").trim();
            List<ExamCountdown.Entry> exams = ExamCountdown.parseAll(examData);
            Timetable t = resolveTargetTimetable(ctx, manualTrigger);
            boolean sameTerm = shouldIncludeExamsForTimetable(t, examTerm);
            if (examsOnly && sameTerm && t != null && !Prefs.calendarTargetSemesterId(ctx).isEmpty()
                    && !WeekMath.normalizeToMonday(t.semester.startDate).isEmpty()) {
                examsOnly = false;
            }
            // 缺失或损坏的快照不代表教务确认撤回全部考试。
            boolean usableExams = examData != null && (exams.isEmpty()
                    || exams.stream().anyMatch(ExamCountdown.Entry::hasExactStart));
            if (examsOnly && !usableExams) {
                res.error = "考试安排不可读，已保留原日程";
                return res;
            }
            boolean includeExams = usableExams && (examsOnly || sameTerm);
            List<IcsExporter.CalendarEvent> events = new ArrayList<>();
            if (!examsOnly) {
                if (t == null || (t.courses.isEmpty() && !confirmedEmpty(ctx, t))) {
                    res.error = "当前还没有本地课表可写入";
                    return res;
                }
                if (!t.courses.isEmpty()) {
                    String rawStart = t.semester.startDate.isEmpty() ? Prefs.semesterStartDate(ctx) : t.semester.startDate;
                    String start = WeekMath.normalizeToMonday(rawStart);
                    if (start.isEmpty()) {
                        res.error = "请先在「课表设置」中设置第 1 周开学日期";
                        return res;
                    }
                    t.semester.startDate = start;
                    if (t.semester.totalWeeks <= 0) t.semester.totalWeeks = Prefs.storedTotalWeeks(ctx);
                    events = IcsExporter.collectEvents(t, ScheduleSettingsStore.load(ctx),
                            includeExams ? exams : Collections.emptyList());
                }
            }
            res.includedExams = includeExams;

            ContentResolver cr = ctx.getContentResolver();
            List<Long> newClassIds = new ArrayList<>();
            List<Long> newExamIds = new ArrayList<>();
            try {
                long calId = ensureLocalCalendar(cr);
                if (calId < 0) {
                    res.error = "无法创建或访问系统本地日历，可改用导出 .ics";
                    return res;
                }

                // 仅收集由本应用托管的旧事件 ID，绝不触碰用户手动添加到日历里的个人备注/安排。
                // 课程与考试分别维护迁移状态，避免仅同步考试误标课程已迁移造成重复课程（#129）。
                boolean hadPriorSync = Prefs.calendarSyncedAt(ctx) > 0;
                boolean needClassLegacy = !examsOnly && !Prefs.calendarClassMigrated(ctx) && hadPriorSync;
                boolean needExamLegacy = includeExams && !Prefs.calendarExamMigrated(ctx) && hadPriorSync;

                Set<String> classExactSigs = buildClassEventSignatures(events);
                Set<String> classCourseNames = buildCourseNames(t);
                Set<String> examExactSigs = buildExamEventSignatures(exams);

                List<Long> oldClassIds = examsOnly ? new ArrayList<>()
                        : listManagedEventIds(ctx, cr, calId, "class", SYNC_PREFIX_CLASS,
                        needClassLegacy, classExactSigs, classCourseNames);
                List<Long> oldExamIds = includeExams
                        ? listManagedEventIds(ctx, cr, calId, "exam", SYNC_PREFIX_EXAM,
                        needExamLegacy, examExactSigs, Collections.emptySet())
                        : new ArrayList<>();

                boolean writeFailed = false;
                Uri syncUri = syncAdapterEventsUri();

                if (!examsOnly) {
                    int remindMin = Prefs.classRemind(ctx) ? Prefs.classRemindLead(ctx) : 10;
                    for (int i = 0; i < events.size(); i++) {
                        IcsExporter.CalendarEvent ev = events.get(i);
                        ContentValues v = new ContentValues();
                        v.put(CalendarContract.Events.CALENDAR_ID, calId);
                        v.put(CalendarContract.Events.TITLE, ev.summary);
                        v.put(CalendarContract.Events.EVENT_LOCATION, ev.location);
                        v.put(CalendarContract.Events.DESCRIPTION, ev.description);
                        v.put(CalendarContract.Events.DTSTART, ev.startMillis);
                        v.put(CalendarContract.Events.DTEND, ev.endMillis);
                        v.put(CalendarContract.Events.EVENT_TIMEZONE, TZ);
                        String syncKey = SYNC_PREFIX_CLASS + ev.ymd + "_" + ev.startMinutes + "_" + i;
                        Uri inserted = insertManagedEvent(cr, syncUri, v, syncKey);
                        if (inserted == null) {
                            writeFailed = true;
                            break;
                        }
                        long eventId = ContentUris.parseId(inserted);
                        newClassIds.add(eventId);
                        res.classCount++;
                        addReminder(cr, eventId, remindMin);
                    }
                }

                if (!writeFailed && includeExams) {
                    for (int i = 0; i < exams.size(); i++) {
                        ExamCountdown.Entry ex = exams.get(i);
                        if (!ex.hasExactStart()) continue;
                        ContentValues v = new ContentValues();
                        v.put(CalendarContract.Events.CALENDAR_ID, calId);
                        v.put(CalendarContract.Events.TITLE, "[考试] " + ex.name);
                        v.put(CalendarContract.Events.EVENT_LOCATION, ex.room);
                        StringBuilder d = new StringBuilder();
                        if (!ex.timeRaw.isEmpty()) d.append(ex.timeRaw);
                        if (ex.endEstimated) d.append(d.length() > 0 ? " · " : "").append("结束时间待公布（按2小时估算）");
                        if (!ex.seat.isEmpty()) d.append(d.length() > 0 ? " · " : "").append("座位号 ").append(ex.seat);
                        if (!ex.invigilator.isEmpty()) d.append(d.length() > 0 ? " · " : "").append("监考老师 ").append(ex.invigilator);
                        v.put(CalendarContract.Events.DESCRIPTION, d.toString());
                        v.put(CalendarContract.Events.DTSTART, ex.startMillis);
                        long endMs = ex.endMillis > ex.startMillis ? ex.endMillis : (ex.startMillis + 2 * 3600_000L);
                        v.put(CalendarContract.Events.DTEND, endMs);
                        v.put(CalendarContract.Events.EVENT_TIMEZONE, TZ);
                        String syncKey = SYNC_PREFIX_EXAM + ex.stableId() + "_" + i;
                        Uri inserted = insertManagedEvent(cr, syncUri, v, syncKey);
                        if (inserted == null) {
                            writeFailed = true;
                            break;
                        }
                        long eventId = ContentUris.parseId(inserted);
                        newExamIds.add(eventId);
                        res.examCount++;
                        addReminder(cr, eventId, 60);
                        addReminder(cr, eventId, 24 * 60);
                    }
                }

                if (writeFailed) {
                    deleteEventIds(cr, newClassIds);
                    deleteEventIds(cr, newExamIds);
                    res.classCount = 0;
                    res.examCount = 0;
                    res.error = "写入系统日历未完成，已保留原有日程，请重试";
                    DiagLog.log(ctx, "calendar", "系统日历写入中断，已回滚新事件并保留旧日程");
                    return res;
                }

                // 删除旧的托管事件并保存新托管 ID 集合
                if (!examsOnly) {
                    deleteEventIds(cr, oldClassIds);
                    Prefs.setCalendarManagedIds(ctx, "class", toStringSet(newClassIds));
                    if (t != null && t.semester != null && !t.semester.id.isEmpty()) {
                        Prefs.setCalendarTargetSemesterId(ctx, t.semester.id);
                    }
                    Prefs.setCalendarClassMigrated(ctx, true);
                }
                if (includeExams) {
                    deleteEventIds(cr, oldExamIds);
                    Prefs.setCalendarManagedIds(ctx, "exam", toStringSet(newExamIds));
                    Prefs.setCalendarExamMigrated(ctx, true);
                }
                if (Prefs.calendarClassMigrated(ctx) && Prefs.calendarExamMigrated(ctx)) {
                    Prefs.setCalendarManagedMigrated(ctx, true);
                }
                Prefs.setCalendarSyncedAt(ctx, System.currentTimeMillis());
                DiagLog.log(ctx, "calendar", "系统日历已更新: 课=" + res.classCount
                        + " 考=" + res.examCount + (examsOnly ? " (仅考试)" : ""));
            } catch (Throwable e) {
                // 写入中途异常（如撤权、存储满等）时尽力回滚已插入的新事件，避免残留半份重复日程
                deleteEventIds(cr, newClassIds);
                deleteEventIds(cr, newExamIds);
                res.classCount = 0;
                res.examCount = 0;
                DiagLog.error(ctx, "calendar", "写入系统日历失败", e);
                res.error = "写入系统日历失败：" + e.getMessage();
            }
            return res;
        }
    }

    /** 手动触发同步当前正在查看的学期；后台自动同步始终锚定已选定的日历目标学期，避免查看历史学期时误替换当前课表。 */
    private static boolean confirmedEmpty(Context ctx, Timetable t) {
        String id = Prefs.calendarTargetSemesterId(ctx);
        return !id.isEmpty() && t.semester != null && id.equals(t.semester.id);
    }

    private static Timetable resolveTargetTimetable(Context ctx, boolean manualTrigger) {
        return SemesterArchive.loadForCalendar(ctx, manualTrigger ? "" : Prefs.calendarTargetSemesterId(ctx));
    }

    /** 仅当考试所属学期与课表学期一致（或考试数据未标注学期）时才一并写入，防止不同学期课程与考试混写。 */
    static boolean shouldIncludeExamsForTimetable(Timetable t, String examTerm) {
        if (examTerm == null || examTerm.trim().isEmpty()) return true;
        if (t == null || t.semester == null || t.semester.id == null || t.semester.id.trim().isEmpty()) return true;
        return examTerm.trim().equals(t.semester.id.trim());
    }

    private static Uri syncAdapterEventsUri() {
        return CalendarContract.Events.CONTENT_URI.buildUpon()
                .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
                .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, ACCOUNT_NAME)
                .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
                .build();
    }

    private static Uri insertManagedEvent(ContentResolver cr, Uri syncUri, ContentValues base, String syncId) {
        try {
            ContentValues tagged = new ContentValues(base);
            tagged.put(CalendarContract.Events._SYNC_ID, syncId);
            Uri uri = cr.insert(syncUri, tagged);
            if (uri != null) return uri;
        } catch (Throwable ignored) {}
        return cr.insert(CalendarContract.Events.CONTENT_URI, base);
    }

    private static Set<String> toStringSet(List<Long> ids) {
        Set<String> out = new LinkedHashSet<>();
        for (Long id : ids) if (id != null && id > 0) out.add(String.valueOf(id));
        return out;
    }

    public static String eventSignature(String title, long dtStart, long dtEnd, String location) {
        String t = title == null ? "" : title.trim();
        String loc = location == null ? "" : location.trim();
        return t + "|" + dtStart + "|" + dtEnd + "|" + loc;
    }

    private static Set<String> buildClassEventSignatures(List<IcsExporter.CalendarEvent> events) {
        Set<String> sigs = new LinkedHashSet<>();
        if (events == null) return sigs;
        for (IcsExporter.CalendarEvent ev : events) {
            if (ev == null) continue;
            sigs.add(eventSignature(ev.summary, ev.startMillis, ev.endMillis, ev.location));
        }
        return sigs;
    }

    private static Set<String> buildCourseNames(Timetable t) {
        Set<String> names = new LinkedHashSet<>();
        if (t == null || t.courses == null) return names;
        for (Timetable.Course c : t.courses) {
            if (c != null && c.name != null && !c.name.trim().isEmpty()) {
                names.add(c.name.trim());
            }
        }
        return names;
    }

    private static Set<String> buildExamEventSignatures(List<ExamCountdown.Entry> exams) {
        Set<String> sigs = new LinkedHashSet<>();
        if (exams == null) return sigs;
        for (ExamCountdown.Entry ex : exams) {
            if (ex == null || !ex.hasExactStart()) continue;
            long endMs = ex.endMillis > ex.startMillis ? ex.endMillis : (ex.startMillis + 2 * 3600_000L);
            sigs.add(eventSignature("[考试] " + ex.name, ex.startMillis, endMs, ex.room));
        }
        return sigs;
    }

    /**
     * 判断一条无托管标记的日历事件是否确属旧版驴驴课表写入（用于安全迁移与 #129 去重）：
     * - 严禁仅因标题以「[考试] 」开头就删除用户自建事件（#108-R）；
     * - 考试事件必须精确匹配「标题 + 起止时间 + 考场」才可归为旧托管考试；
     * - 课程事件必须精确匹配当前课表签名，或同时满足旧版周次描述格式且标题属于当前课表课程名。
     */
    public static boolean isConfirmedLegacyAppEvent(String kindKey,
                                             String title,
                                             String desc,
                                             long dtStart,
                                             long dtEnd,
                                             String location,
                                             Set<String> exactSignatures,
                                             Set<String> knownCourseNames) {
        String sig = eventSignature(title, dtStart, dtEnd, location);
        if (exactSignatures != null && exactSignatures.contains(sig)) {
            return true;
        }
        if ("class".equals(kindKey)) {
            String safeDesc = desc == null ? "" : desc.trim();
            String safeTitle = title == null ? "" : title.trim();
            if (safeDesc.matches("^第 \\d+ 周 周[一二三四五六日].*")
                    && knownCourseNames != null && knownCourseNames.contains(safeTitle)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 只列出由本应用托管的日程 ID：
     * 1. _SYNC_ID 带本应用前缀（lvlv:cls: / lvlv:exam:）；
     * 2. 或在本地 Prefs 托管 ID 集合中；
     * 3. 首次从旧版迁移时，仅清理经名称/时间/地点严格核对确认的旧课表或旧考试事件，无法确认的一律保留。
     */
    private static List<Long> listManagedEventIds(Context ctx, ContentResolver cr, long calId,
                                                  String kindKey, String syncPrefix,
                                                  boolean allowLegacyMatch,
                                                  Set<String> exactSignatures,
                                                  Set<String> knownCourseNames) {
        List<Long> ids = new ArrayList<>();
        Set<String> tracked = Prefs.calendarManagedIds(ctx, kindKey);
        String[] proj = {
                CalendarContract.Events._ID,
                CalendarContract.Events._SYNC_ID,
                CalendarContract.Events.TITLE,
                CalendarContract.Events.DESCRIPTION,
                CalendarContract.Events.DTSTART,
                CalendarContract.Events.DTEND,
                CalendarContract.Events.EVENT_LOCATION
        };
        String sel = CalendarContract.Events.CALENDAR_ID + "=? AND "
                + CalendarContract.Events.DELETED + "=0";
        try (Cursor c = cr.query(CalendarContract.Events.CONTENT_URI, proj, sel,
                new String[]{String.valueOf(calId)}, null)) {
            if (c != null) {
                while (c.moveToNext()) {
                    long id = c.getLong(0);
                    String syncId = c.isNull(1) ? "" : c.getString(1);
                    String title = c.isNull(2) ? "" : c.getString(2);
                    String desc = c.isNull(3) ? "" : c.getString(3);
                    long dtStart = c.isNull(4) ? 0L : c.getLong(4);
                    long dtEnd = c.isNull(5) ? 0L : c.getLong(5);
                    String loc = c.isNull(6) ? "" : c.getString(6);
                    if (syncId != null && syncId.startsWith(syncPrefix)) {
                        ids.add(id);
                    } else if (tracked.contains(String.valueOf(id))) {
                        ids.add(id);
                    } else if (allowLegacyMatch && (syncId == null || syncId.isEmpty())) {
                        if (isConfirmedLegacyAppEvent(kindKey, title, desc, dtStart, dtEnd, loc,
                                exactSignatures, knownCourseNames)) {
                            ids.add(id);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        return ids;
    }

    private static void deleteEventIds(ContentResolver cr, java.util.List<Long> ids) {
        if (ids == null || ids.isEmpty()) return;
        for (Long id : ids) {
            if (id == null || id <= 0) continue;
            try {
                // 带 CALLER_IS_SYNCADAPTER=true 触发物理删除，避免在本地日历中无限堆积 DELETED=1 墓碑行
                Uri syncDelUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id)
                        .buildUpon()
                        .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
                        .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, ACCOUNT_NAME)
                        .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
                        .build();
                int removed = cr.delete(syncDelUri, null, null);
                if (removed <= 0) {
                    cr.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), null, null);
                }
            } catch (Throwable ignored) {}
        }
    }

    private static void addReminder(ContentResolver cr, long eventId, int minutes) {
        try {
            ContentValues r = new ContentValues();
            r.put(CalendarContract.Reminders.EVENT_ID, eventId);
            r.put(CalendarContract.Reminders.MINUTES, minutes);
            r.put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT);
            cr.insert(CalendarContract.Reminders.CONTENT_URI, r);
        } catch (Throwable ignored) {
        }
    }

    private static long ensureLocalCalendar(ContentResolver cr) {
        String[] proj = {CalendarContract.Calendars._ID};
        String sel = CalendarContract.Calendars.ACCOUNT_NAME + "=? AND "
                + CalendarContract.Calendars.ACCOUNT_TYPE + "=?";
        String[] args = {ACCOUNT_NAME, CalendarContract.ACCOUNT_TYPE_LOCAL};
        try (Cursor c = cr.query(CalendarContract.Calendars.CONTENT_URI, proj, sel, args, null)) {
            if (c != null && c.moveToFirst()) return c.getLong(0);
        }
        Uri syncUri = CalendarContract.Calendars.CONTENT_URI.buildUpon()
                .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
                .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, ACCOUNT_NAME)
                .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
                .build();
        ContentValues v = new ContentValues();
        v.put(CalendarContract.Calendars.ACCOUNT_NAME, ACCOUNT_NAME);
        v.put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL);
        v.put(CalendarContract.Calendars.NAME, ACCOUNT_NAME);
        v.put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, CALENDAR_NAME);
        v.put(CalendarContract.Calendars.CALENDAR_COLOR, 0xFF111111);
        v.put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER);
        v.put(CalendarContract.Calendars.OWNER_ACCOUNT, ACCOUNT_NAME);
        v.put(CalendarContract.Calendars.CALENDAR_TIME_ZONE, TZ);
        v.put(CalendarContract.Calendars.SYNC_EVENTS, 1);
        v.put(CalendarContract.Calendars.VISIBLE, 1);
        Uri created = cr.insert(syncUri, v);
        return created == null ? -1L : ContentUris.parseId(created);
    }
}
