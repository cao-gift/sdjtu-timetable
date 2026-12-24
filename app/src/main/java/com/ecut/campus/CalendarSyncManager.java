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
import com.ecut.campus.data.Timetable;
import com.ecut.campus.data.TimetableStore;

import java.util.List;

/**
 * 系统日历直写与自动更新：
 * 使用独立本地日历账户「驴驴课表」（ACCOUNT_TYPE_LOCAL），每次更新只替换本应用日历下的日程，
 * 绝不碰用户的其他个人日历事件。同时保留 .ics 文件导出作为兜底。
 */
final class CalendarSyncManager {

    static final int REQ_CALENDAR_PERM = 42;
    private static final String ACCOUNT_NAME = "lvlv_timetable";
    private static final String CALENDAR_NAME = "驴驴课表";
    private static final String TZ = "Asia/Shanghai";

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
        Bg.io(() -> syncNow(app), res -> {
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
    }

    /** 开启自动更新且有权限时，在后台静默刷新「驴驴课表」系统日历。 */
    static void syncIfEnabledAsync(Context ctx) {
        if (ctx == null || !Prefs.calendarAutoSync(ctx) || !hasPermission(ctx)) return;
        Context app = ctx.getApplicationContext();
        Bg.run(() -> syncNow(app));
    }

    static final class Result {
        int classCount;
        int examCount;
        String error;
    }

    static Result syncNow(Context ctx) {
        Result res = new Result();
        if (!hasPermission(ctx)) {
            res.error = "缺少系统日历权限";
            return res;
        }
        Timetable t = TimetableStore.load(ctx);
        if (t == null || t.courses.isEmpty()) {
            res.error = "当前还没有本地课表可写入";
            return res;
        }
        String start = WeekMath.normalizeToMonday(Prefs.semesterStartDate(ctx));
        if (start.isEmpty()) {
            res.error = "请先在「课表设置」中设置第 1 周开学日期";
            return res;
        }
        t.semester.startDate = start;
        t.semester.totalWeeks = Prefs.storedTotalWeeks(ctx);
        ScheduleSettings sched = ScheduleSettingsStore.load(ctx);
        List<IcsExporter.CalendarEvent> events = IcsExporter.collectEvents(t, sched);
        List<ExamCountdown.Entry> exams = ExamReminder.loadEntries(ctx);

        try {
            ContentResolver cr = ctx.getContentResolver();
            long calId = ensureLocalCalendar(cr);
            if (calId < 0) {
                res.error = "无法创建或访问系统本地日历，可改用导出 .ics";
                return res;
            }
            // 先记录旧事件 ID；先写入全部新事件，全部成功后再删除旧事件，避免中途失败留下半份日历
            java.util.List<Long> oldEventIds = listEventIds(cr, calId);
            java.util.List<Long> newEventIds = new java.util.ArrayList<>();
            boolean writeFailed = false;

            int remindMin = Prefs.classRemind(ctx) ? Prefs.classRemindLead(ctx) : 10;
            for (IcsExporter.CalendarEvent ev : events) {
                ContentValues v = new ContentValues();
                v.put(CalendarContract.Events.CALENDAR_ID, calId);
                v.put(CalendarContract.Events.TITLE, ev.summary);
                v.put(CalendarContract.Events.EVENT_LOCATION, ev.location);
                v.put(CalendarContract.Events.DESCRIPTION, ev.description);
                v.put(CalendarContract.Events.DTSTART, ev.startMillis);
                v.put(CalendarContract.Events.DTEND, ev.endMillis);
                v.put(CalendarContract.Events.EVENT_TIMEZONE, TZ);
                Uri inserted = cr.insert(CalendarContract.Events.CONTENT_URI, v);
                if (inserted == null) {
                    writeFailed = true;
                    break;
                }
                long eventId = ContentUris.parseId(inserted);
                newEventIds.add(eventId);
                res.classCount++;
                addReminder(cr, eventId, remindMin);
            }

            if (!writeFailed) {
                for (ExamCountdown.Entry ex : exams) {
                    if (!ex.hasExactStart()) continue;
                    ContentValues v = new ContentValues();
                    v.put(CalendarContract.Events.CALENDAR_ID, calId);
                    v.put(CalendarContract.Events.TITLE, "[考试] " + ex.name);
                    v.put(CalendarContract.Events.EVENT_LOCATION, ex.room);
                    StringBuilder d = new StringBuilder();
                    if (!ex.timeRaw.isEmpty()) d.append(ex.timeRaw);
                    if (!ex.seat.isEmpty()) d.append(d.length() > 0 ? " · " : "").append("座位号 ").append(ex.seat);
                    if (!ex.invigilator.isEmpty()) d.append(d.length() > 0 ? " · " : "").append("监考老师 ").append(ex.invigilator);
                    v.put(CalendarContract.Events.DESCRIPTION, d.toString());
                    v.put(CalendarContract.Events.DTSTART, ex.startMillis);
                    long endMs = ex.endMillis > ex.startMillis ? ex.endMillis : (ex.startMillis + 2 * 3600_000L);
                    v.put(CalendarContract.Events.DTEND, endMs);
                    v.put(CalendarContract.Events.EVENT_TIMEZONE, TZ);
                    Uri inserted = cr.insert(CalendarContract.Events.CONTENT_URI, v);
                    if (inserted == null) {
                        writeFailed = true;
                        break;
                    }
                    long eventId = ContentUris.parseId(inserted);
                    newEventIds.add(eventId);
                    res.examCount++;
                    addReminder(cr, eventId, 60);
                    addReminder(cr, eventId, 24 * 60);
                }
            }

            if (writeFailed) {
                deleteEventIds(cr, newEventIds);
                res.classCount = 0;
                res.examCount = 0;
                res.error = "写入系统日历未完成，已保留原有日程，请重试";
                DiagLog.log(ctx, "calendar", "系统日历写入中断，已回滚新事件并保留旧日程");
                return res;
            }

            deleteEventIds(cr, oldEventIds);
            Prefs.setCalendarSyncedAt(ctx, System.currentTimeMillis());
            DiagLog.log(ctx, "calendar", "系统日历已更新: 课=" + res.classCount + " 考=" + res.examCount);
        } catch (Throwable e) {
            DiagLog.error(ctx, "calendar", "写入系统日历失败", e);
            res.error = "写入系统日历失败：" + e.getMessage();
        }
        return res;
    }

    private static java.util.List<Long> listEventIds(ContentResolver cr, long calId) {
        java.util.List<Long> ids = new java.util.ArrayList<>();
        String[] proj = {CalendarContract.Events._ID};
        String sel = CalendarContract.Events.CALENDAR_ID + "=?";
        try (Cursor c = cr.query(CalendarContract.Events.CONTENT_URI, proj, sel,
                new String[]{String.valueOf(calId)}, null)) {
            if (c != null) {
                while (c.moveToNext()) ids.add(c.getLong(0));
            }
        } catch (Throwable ignored) {}
        return ids;
    }

    private static void deleteEventIds(ContentResolver cr, java.util.List<Long> ids) {
        if (ids == null || ids.isEmpty()) return;
        for (Long id : ids) {
            try {
                cr.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), null, null);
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
