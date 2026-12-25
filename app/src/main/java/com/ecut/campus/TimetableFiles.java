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

import java.io.ByteArrayOutputStream;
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
        try (InputStream is = a.getContentResolver().openInputStream(uri);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            if (is != null) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            }
            String json = bos.toString("UTF-8");
            Timetable imported = TimetableStore.importJson(json);
            Timetable local = TimetableStore.load(a);

            // 空课表保护：避免误导空文件替换掉本地已有的教务课程
            if (imported.courses.isEmpty() && !local.courses.isEmpty()) {
                GaugeNotice.showLong(a, "导入文件中不包含任何有效课程，已保留原课表");
                return;
            }

            String localSem = local.semester != null && local.semester.id != null ? local.semester.id.trim() : "";
            String importSem = imported.semester != null && imported.semester.id != null ? imported.semester.id.trim() : "";
            boolean crossSemester = !localSem.isEmpty() && !importSem.isEmpty() && !localSem.equals(importSem);

            if (crossSemester) {
                Timetable existingTarget = com.ecut.campus.data.SemesterArchive.loadSemester(a, importSem);
                Timetable mergedTarget = existingTarget != null
                        ? TimetableStore.merge(existingTarget, imported)
                        : imported;
                if (!com.ecut.campus.data.SemesterArchive.saveSemester(a, mergedTarget, true)) {
                    GaugeNotice.showLong(a, "保存导入学期失败，原课表已保留");
                    return;
                }
                CampusSyncClient.invalidateInFlightSyncs();
                GaugeNotice.showLong(a, "已导入并切换至 " + mergedTarget.semester.name
                        + "（共 " + mergedTarget.courses.size() + " 门课）");
                if (onImported != null) onImported.run();
                return;
            }

            Timetable merged = TimetableStore.merge(local, imported);
            int localCount = local.courses.size();
            int mergedCount = merged.courses.size();
            Runnable commitImport = () -> {
                if (!TimetableStore.save(a, merged)) {
                    GaugeNotice.showLong(a, "保存课表失败，原课表已保留");
                    return;
                }
                CampusSyncClient.invalidateInFlightSyncs();
                GaugeNotice.show(a, "导入成功：共 " + merged.courses.size() + " 门课程");
                if (onImported != null) onImported.run();
            };

            if (localCount > 0 && mergedCount < localCount) {
                int removed = localCount - mergedCount;
                String msg = "当前课表 " + localCount + " 门，导入后将变为 " + mergedCount + " 门（减少 " + removed + " 门）。\n\n确认使用该文件覆盖当前学期课表吗？";
                GaugeDialog.confirm(a, "IMPORT · 导入确认", "确认导入课表", msg, "确认导入", true, commitImport);
                return;
            }
            commitImport.run();
        } catch (Exception e) {
            DiagLog.error(a, "import", "课表文件导入失败", e);
            DiagLog.failDialog(a, "课表文件没导进来", "原因：" + e.getMessage());
        }
    }

    /** 兼容旧调用方：同步导入（无大幅减课确认弹窗）。 */
    static boolean importFrom(Activity a, Uri uri) {
        if (uri == null) return false;
        try (InputStream is = a.getContentResolver().openInputStream(uri);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            if (is != null) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            }
            String json = bos.toString("UTF-8");
            Timetable imported = TimetableStore.importJson(json);
            Timetable local = TimetableStore.load(a);
            if (imported.courses.isEmpty() && !local.courses.isEmpty()) {
                GaugeNotice.showLong(a, "导入文件中不包含任何有效课程，已保留原课表");
                return false;
            }
            String localSem = local.semester != null && local.semester.id != null ? local.semester.id.trim() : "";
            String importSem = imported.semester != null && imported.semester.id != null ? imported.semester.id.trim() : "";
            boolean crossSemester = !localSem.isEmpty() && !importSem.isEmpty() && !localSem.equals(importSem);
            if (crossSemester) {
                Timetable existingTarget = com.ecut.campus.data.SemesterArchive.loadSemester(a, importSem);
                Timetable mergedTarget = existingTarget != null
                        ? TimetableStore.merge(existingTarget, imported)
                        : imported;
                if (!com.ecut.campus.data.SemesterArchive.saveSemester(a, mergedTarget, true)) {
                    GaugeNotice.showLong(a, "保存导入学期失败，原课表已保留");
                    return false;
                }
                CampusSyncClient.invalidateInFlightSyncs();
                GaugeNotice.showLong(a, "已导入并切换至 " + mergedTarget.semester.name
                        + "（共 " + mergedTarget.courses.size() + " 门课）");
                return true;
            }
            Timetable merged = TimetableStore.merge(local, imported);
            if (!TimetableStore.save(a, merged)) {
                GaugeNotice.showLong(a, "保存课表失败，原课表已保留");
                return false;
            }
            CampusSyncClient.invalidateInFlightSyncs();
            GaugeNotice.show(a, "导入成功：共 " + merged.courses.size() + " 门课程");
            return true;
        } catch (Exception e) {
            DiagLog.error(a, "import", "课表文件导入失败", e);
            DiagLog.failDialog(a, "课表文件没导进来", "原因：" + e.getMessage());
            return false;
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
