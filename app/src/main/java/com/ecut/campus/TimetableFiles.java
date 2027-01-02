package com.ecut.campus;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import com.ecut.campus.data.IcsExporter;
import com.ecut.campus.data.Timetable;
import com.ecut.campus.data.TimetableStore;

import com.ecut.campus.data.AppBackup;
import com.ecut.campus.data.SemesterArchive;
import android.content.Context;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 课表文件进出（从 MainActivity 拆出）：JSON 备份 / 从备份导入 / 导出 ICS。 */
final class TimetableFiles {
    private TimetableFiles() {}

    static final int REQ_IMPORT_JSON = 2001;

    static void exportJson(Activity a) {
        Timetable t = TimetableStore.load(a);
        if (t.courses.isEmpty()) {
            GaugeNotice.show(a, "当前本地课表为空，请先同步或添加课程");
            return;
        }
        try {
            byte[] bytes = TimetableStore.exportJson(t).getBytes(StandardCharsets.UTF_8);
            String date = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date());
            String fileName = "timetable_" + date + ".json";

            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
            v.put(MediaStore.Downloads.MIME_TYPE, "application/json");
            v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/驴驴课表");
            v.put(MediaStore.Downloads.IS_PENDING, 1);
            ContentResolver cr = a.getContentResolver();
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri != null) {
                try {
                    try (OutputStream os = cr.openOutputStream(uri)) {
                        if (os == null) throw new IllegalStateException("无法写入下载目录");
                        os.write(bytes);
                        os.flush();
                    }
                    v.clear();
                    v.put(MediaStore.Downloads.IS_PENDING, 0);
                    cr.update(uri, v, null, null);
                    GaugeNotice.showLong(a, "已导出至：Download/驴驴课表/" + fileName);
                    return;
                } catch (Exception e) {
                    cr.delete(uri, null, null);
                    throw e;
                }
            }
            File dir = a.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (dir == null) dir = a.getFilesDir();
            File outFile = new File(dir, fileName);
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                fos.write(bytes);
                fos.flush();
            }
            GaugeNotice.showLong(a, "已导出至：" + outFile.getAbsolutePath());
        } catch (Exception e) {
            GaugeNotice.show(a, "导出失败：" + e.getMessage());
        }
    }

    static void pickImport(Activity a) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            a.startActivityForResult(intent, REQ_IMPORT_JSON);
        } catch (Exception e) {
            GaugeNotice.show(a, "无法打开文件选择器");
        }
    }

    /** 读选中的 JSON 备份并合并进当前课表或保存为独立学期。若会导致课程大幅减少则先弹窗确认。 */
    static void importFrom(Activity a, Uri uri, Runnable onImported) {
        if (uri == null) return;
        Context app = a.getApplicationContext();
        Bg.io(() -> {
            try (InputStream in = app.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new java.io.IOException("无法读取文件");
                String json = new String(AppBackup.readLimited(in, AppBackup.MAX_TABLE_BYTES), StandardCharsets.UTF_8);
                Timetable incoming = TimetableStore.importJson(json);
                if (incoming.courses.isEmpty()) throw new java.io.IOException("课表没有有效课程");
                return SemesterArchive.withArchiveLock(() -> new ImportPlan(app, incoming));
            } catch (Exception e) {
                DiagLog.error(app, "import", "读取课表失败", e);
                return new ImportPlan(e.getMessage());
            }
        }, plan -> {
            if (a.isFinishing() || a.isDestroyed()) return;
            if (plan.merged == null) {
                GaugeNotice.showLong(a, "无法导入：" + plan.message);
                return;
            }
            Runnable save = () -> Bg.io(() -> {
                try {
                    return CampusSyncClient.commitCourseEdit(() -> {
                        if (!plan.unchanged(app)) return "本地课表已变化，请重新选择文件";
                        if (!SemesterArchive.saveSemester(app, plan.merged, true)) return "保存失败，原课表已保留";
                        CampusSyncClient.invalidateInFlightSyncs();
                        return "";
                    });
                } catch (Exception e) {
                    DiagLog.error(app, "import", "保存课表失败", e);
                    return "保存失败，请重试";
                }
            }, error -> {
                if (error.isEmpty()) {
                    CalendarSyncManager.syncIfEnabledAsync(app);
                    ClassReminder.reschedule(app);
                    ClassWidget.updateAll(app);
                }
                if (a.isFinishing() || a.isDestroyed()) return;
                GaugeNotice.showLong(a, error.isEmpty() ? "已导入 " + plan.merged.courses.size() + " 门课程" : error);
                if (error.isEmpty() && onImported != null) onImported.run();
            });
            if (plan.before == null) save.run();
            else GaugeDialog.confirm(a, "IMPORT · 导入确认", "确认更新目标学期", plan.message, "确认导入", true, save);
        });
    }

    static final class ImportPlan {
        Timetable previous, merged;
        String active, target, before, message;

        ImportPlan(String error) { message = error; }

        ImportPlan(Context app, Timetable incoming) throws Exception {
            Timetable current = TimetableStore.load(app);
            active = current.semester.id;
            target = incoming.semester.id.trim();
            if (target.isEmpty()) target = active;
            if (target.isEmpty()) target = "custom_" + System.currentTimeMillis();
            incoming.semester.id = target;
            previous = SemesterArchive.loadSemester(app, target);
            before = previous == null ? null : previous.toJson().toString();
            merged = previous == null ? incoming : TimetableStore.merge(previous, incoming);
            if (previous != null) {
                StringBuilder removed = new StringBuilder();
                int count = 0;
                java.util.Set<String> retained = new java.util.HashSet<>();
                for (Timetable.Course course : merged.courses) retained.add(course.key);
                for (Timetable.Course course : previous.courses) {
                    if (!retained.contains(course.key)) {
                        if (++count <= 4) removed.append("、").append(course.name);
                    }
                }
                message = "目标学期 " + target + "，原有 " + previous.courses.size() + " 门，导入后 "
                        + merged.courses.size() + " 门。将更新同标识课程和调课信息。"
                        + (count == 0 ? "" : "将移除 " + count + " 门课及其备注，包括 " + removed.substring(1) + "。")
                        + (target.equals(active) ? "" : "导入后切换至该学期。");
            }
        }

        // 网页导入历史学期只更新对应归档，不切走当前学期，也不刷新当前课表的同步时间。
        boolean historical() {
            return !active.isEmpty() && !active.equals(target);
        }

        String saveFromPortal(Context app) throws Exception {
            return CampusSyncClient.commitCourseEdit(() -> {
                if (!unchanged(app)) return "本地课表已变化，请重新预览后导入";
                if (!SemesterArchive.saveSemester(app, merged, !historical())) return "课表写入本地失败";
                CampusSyncClient.invalidateInFlightSyncs();
                long now = System.currentTimeMillis();
                Prefs.setSemesterSyncedAt(app, target, now);
                if (!historical()) {
                    Prefs.setTimetableSyncedAt(app, now);
                    Prefs.setLastSyncTime(app, new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US)
                            .format(new java.util.Date(now)));
                }
                Prefs.setPortalSession(app, true);
                Prefs.setSessionExpired(app, false);
                return "";
            });
        }

        boolean unchanged(Context app) throws Exception {
            if (!active.equals(TimetableStore.load(app).semester.id)) return false;
            Timetable latest = SemesterArchive.loadSemester(app, target);
            return java.util.Objects.equals(before, latest == null ? null : latest.toJson().toString());
        }
    }

    /** 导出当前学期课表为 ICS 并弹出系统分享。 */
    static void exportIcs(Activity a, Timetable t, ScheduleSettings schedule) {
        if (t == null || t.semester == null) {
            GaugeNotice.show(a, "暂无可导出的课表");
            return;
        }
        String start = WeekMath.normalizeToMonday(t.semester.startDate);
        if (start == null || start.isEmpty()) {
            GaugeNotice.showLong(a, "先在「课表设置」里设置第一周日期，才能导出日历");
            return;
        }
        String label = t.semester.name + " · 驴驴课表";
        String origStart = t.semester.startDate;
        String ics;
        try {
            t.semester.startDate = start;
            ics = IcsExporter.export(t, schedule, label);
        } finally {
            t.semester.startDate = origStart;
        }
        if (ics == null || ics.isEmpty()) {
            GaugeNotice.show(a, "导出失败：课表为空或日期无效");
            return;
        }
        try {
            String safeName = t.semester.id.replaceAll("[^A-Za-z0-9_-]", "_");
            File out = ShareFiles.exportFile(a, "lvlv_" + safeName + ".ics");
            try (FileOutputStream fos = new FileOutputStream(out)) {
                fos.write(ics.getBytes(StandardCharsets.UTF_8));
            }
            ShareFiles.send(a, out, "text/calendar", null, "分享课表日历");
        } catch (Exception e) {
            GaugeNotice.showLong(a, "导出失败：" + e.getMessage());
        }
    }
}
