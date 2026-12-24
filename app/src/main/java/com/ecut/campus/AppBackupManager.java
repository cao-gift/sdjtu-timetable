package com.ecut.campus;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.ecut.campus.data.AppBackup;
import com.ecut.campus.data.ArchiveQuarantine;
import com.ecut.campus.data.CourseTodo;
import com.ecut.campus.data.SemesterArchive;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 全量本地数据打包备份与一键恢复：
 * - 导出为 ZIP 包（backup.json + 被待办引用的 todo_photos/*）；
 * - 恢复兼容新版 ZIP 与旧版纯 JSON；
 * - 恢复前完整校验并展示「项目｜本机｜备份」三列对比弹窗，课表归档替换带 .bak 自动回滚。
 * - 不导出任何门户账号密码或 Cookie。
 */
final class AppBackupManager {

    static final int REQ_RESTORE = 2002;
    private static final String ARCHIVE_FILE = "timetable_semesters.json";

    private AppBackupManager() {}

    static void exportBackup(Activity a) {
        try {
            JSONObject archive = readJsonObject(new File(a.getFilesDir(), ARCHIVE_FILE));
            JSONObject schedule = ScheduleSettingsStore.load(a).toJson();
            JSONObject prefs = exportPrefs(a);
            JSONArray friends = new JSONArray(
                    a.getSharedPreferences("friends", Context.MODE_PRIVATE).getString("list", "[]"));
            JSONObject todos = CourseTodoStore.load(a).toJson();
            JSONObject fun = exportFun(a);

            // 收集所有被作业待办引用的照片文件
            Map<String, byte[]> photos = new LinkedHashMap<>();
            Set<String> refNames = AppBackup.referencedPhotoNames(todos);
            for (String fn : refNames) {
                File pf = TodoPhotoStore.fileOf(a, fn);
                if (pf != null && pf.isFile() && pf.length() > 0) {
                    try {
                        photos.put(fn, ArchiveQuarantine.readAllBytes(pf));
                    } catch (Throwable e) {
                        DiagLog.error(a, "backup", "读取待办附图失败: " + fn, e);
                    }
                }
            }

            String now = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date());
            JSONObject bundle = AppBackup.build(BuildConfig.VERSION_NAME, now,
                    archive, schedule, prefs, friends, todos, fun);
            bundle.put("todoPhotoCount", photos.size());

            String stamp = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date());
            File out = ShareFiles.exportFile(a, "lvlv_backup_" + stamp + ".zip");
            try (FileOutputStream fos = new FileOutputStream(out)) {
                AppBackup.writeZipBundle(fos, bundle, photos);
                fos.flush();
            }
            ShareFiles.send(a, out, "application/zip",
                    "驴驴课表全量备份 v" + BuildConfig.VERSION_NAME, "导出全量备份");
        } catch (Exception e) {
            DiagLog.error(a, "backup", "导出全量备份失败", e);
            GaugeNotice.showLong(a, "备份失败：" + e.getMessage());
        }
    }

    static void pickRestore(Activity a) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            a.startActivityForResult(intent, REQ_RESTORE);
        } catch (Exception e) {
            GaugeNotice.show(a, "无法打开文件选择器");
        }
    }

    static void handleRestoreUri(Activity a, Uri uri, Runnable onRestored) {
        if (uri == null) return;
        try {
            byte[] raw = readUriBytes(a, uri);
            AppBackup.Bundle bundle = AppBackup.readBundle(raw);
            AppBackup.validateBeforeRestore(bundle.json);

            AppBackup.LocalSnapshot local = captureLocalSnapshot(a);
            List<AppBackup.CompareRow> rows = AppBackup.buildComparison(local, bundle);
            View table = buildCompareView(a, bundle, rows);

            String ver = bundle.json.optString("appVersion", "?");
            String at = bundle.json.optString("exportedAt", "");
            String meta = "来自 v" + ver + (at.isEmpty() ? "" : " · " + at)
                    + (bundle.zipArchive ? " · 完整备份包" : " · 旧版 JSON");

            GaugeDialog.centerCustom(a,
                    "RESTORE · 恢复确认",
                    "确认覆盖本机数据",
                    meta,
                    table,
                    "一键恢复",
                    () -> {
                        if (applyRestore(a, bundle)) {
                            GaugeNotice.show(a, "备份已恢复");
                            if (onRestored != null) onRestored.run();
                        } else {
                            GaugeNotice.showLong(a, "恢复未完成，原课表已自动保留，请重试");
                        }
                    },
                    "取消",
                    null,
                    true);
        } catch (Exception e) {
            DiagLog.error(a, "backup", "恢复备份解析失败", e);
            DiagLog.failDialog(a, "备份文件无法恢复", "原因：" + e.getMessage());
        }
    }

    private static AppBackup.LocalSnapshot captureLocalSnapshot(Context c) {
        JSONObject localArch = readJsonObject(new File(c.getFilesDir(), ARCHIVE_FILE));
        int[] sc = AppBackup.countSemestersAndCourses(localArch);
        CourseTodo localTodos = CourseTodoStore.load(c);
        int localTodoCount = localTodos.items.size();
        int localPhotoCount = 0;
        try {
            for (String fn : AppBackup.referencedPhotoNames(localTodos.toJson())) {
                File f = TodoPhotoStore.fileOf(c, fn);
                if (f != null && f.isFile() && f.length() > 0) localPhotoCount++;
            }
        } catch (Throwable ignored) {}
        int localFriends = 0;
        try {
            localFriends = new JSONArray(
                    c.getSharedPreferences("friends", Context.MODE_PRIVATE).getString("list", "[]")).length();
        } catch (Throwable ignored) {}
        int localSecs = ScheduleSettingsStore.load(c).sectionCount();
        return new AppBackup.LocalSnapshot(sc[0], sc[1], localTodoCount, localPhotoCount, localFriends, localSecs);
    }

    /** 构造纸墨三列对比表（项目｜本机｜备份），只列备份实际包含的条目。 */
    private static View buildCompareView(Activity a, AppBackup.Bundle bundle,
                                         List<AppBackup.CompareRow> rows) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int padH = Ui.dp(a, 20);
        box.setPadding(padH, Ui.dp(a, 4), padH, Ui.dp(a, 14));

        // 表头：项目 | 本机 | 备份
        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 6));
        head.addView(colText(a, "项目", 11f, G.MUTE, true, Gravity.START),
                new LinearLayout.LayoutParams(0, -2, 1.0f));
        head.addView(colText(a, "本机", 11f, G.MUTE, true, Gravity.END),
                new LinearLayout.LayoutParams(0, -2, 1.1f));
        head.addView(colText(a, "备份", 11f, G.INK, true, Gravity.END),
                new LinearLayout.LayoutParams(0, -2, 1.1f));
        box.addView(head);

        View topHair = new View(a);
        topHair.setBackgroundColor(G.STROKE);
        box.addView(topHair, new LinearLayout.LayoutParams(-1, 1));

        for (int i = 0; i < rows.size(); i++) {
            AppBackup.CompareRow r = rows.get(i);
            if (i > 0) {
                View hair = new View(a);
                hair.setBackgroundColor(G.LINE);
                box.addView(hair, new LinearLayout.LayoutParams(-1, 1));
            }
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Ui.dp(a, 8), 0, r.note.isEmpty() ? Ui.dp(a, 8) : Ui.dp(a, 3));

            row.addView(colText(a, r.item, 13f, G.INK, true, Gravity.START),
                    new LinearLayout.LayoutParams(0, -2, 1.0f));
            row.addView(colText(a, r.localText, 12f, G.SUB, false, Gravity.END),
                    new LinearLayout.LayoutParams(0, -2, 1.1f));
            boolean diff = !r.localText.equals(r.backupText);
            int bakColor = !r.note.isEmpty() ? G.WARN : (diff ? G.INK : G.SUB);
            row.addView(colText(a, r.backupText, 12f, bakColor, diff, Gravity.END),
                    new LinearLayout.LayoutParams(0, -2, 1.1f));
            box.addView(row);

            if (!r.note.isEmpty()) {
                TextView noteTv = new TextView(a);
                noteTv.setText(r.note);
                noteTv.setTextSize(11.5f);
                noteTv.setTextColor(G.WARN);
                noteTv.setPadding(0, 0, 0, Ui.dp(a, 8));
                box.addView(noteTv);
            }
        }

        TextView foot = new TextView(a);
        foot.setText("不含门户账号密码；仅覆盖上方列出的项目。若课表替换失败会自动回滚。");
        foot.setTextSize(11.5f);
        foot.setTextColor(G.MUTE);
        foot.setPadding(0, Ui.dp(a, 10), 0, 0);
        box.addView(foot);
        return box;
    }

    private static TextView colText(Activity a, String text, float sp, int color, boolean bold, int gravity) {
        TextView tv = new TextView(a);
        tv.setText(text);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        tv.setGravity(gravity);
        tv.setTypeface(bold ? Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) : Typeface.MONOSPACE);
        return tv;
    }

    private static boolean applyRestore(Context c, AppBackup.Bundle bundle) {
        try {
            JSONObject backup = bundle.json;
            // 1. 写入任何文件前先做完整校验
            AppBackup.validateBeforeRestore(backup);

            // 2. 先安全替换课表归档（带 .bak 自动回滚与回读校验）；失败直接中止，不动其余数据
            JSONObject arch = backup.optJSONObject("timetableArchive");
            if (arch != null) {
                File dst = new File(c.getFilesDir(), ARCHIVE_FILE);
                byte[] bytes = arch.toString().getBytes(StandardCharsets.UTF_8);
                boolean replaced = AppBackup.replaceArchiveSafely(dst, bytes, ArchiveQuarantine.DEFAULT_OPS);
                if (!replaced) {
                    DiagLog.log(c, "backup", "课表归档替换或回读校验失败，已回滚原课表并中止恢复");
                    return false;
                }
                // 确认归档可读并同步镜像
                String activeId = SemesterArchive.activeSemesterId(c);
                if (!activeId.isEmpty() && SemesterArchive.loadSemester(c, activeId) == null) {
                    DiagLog.log(c, "backup", "替换后无法读取当前学期，中止恢复");
                    return false;
                }
                SemesterArchive.ensureActiveMirror(c);
            }

            // 3. 归档安全落盘后再恢复其余数据，逐项校验写入结果，绝不静默吞失败
            JSONObject sched = backup.optJSONObject("schedule");
            if (sched != null) {
                ScheduleSettings parsedSched = ScheduleSettings.fromJson(sched.toString());
                if (!ScheduleSettingsStore.save(c, parsedSched)) {
                    DiagLog.log(c, "backup", "恢复上课时间配置写入失败");
                    return false;
                }
            }
            JSONObject todos = backup.optJSONObject("todos");
            if (todos != null) {
                if (!restoreTodoPhotos(c, bundle.todoPhotos)) {
                    DiagLog.log(c, "backup", "恢复作业附图写入失败");
                    return false;
                }
                if (!CourseTodoStore.save(c, CourseTodo.fromJson(todos))) {
                    DiagLog.log(c, "backup", "恢复作业待办写入失败");
                    return false;
                }
            }
            String oldRainCampus = Prefs.rainCampus(c);
            boolean oldRainHint = Prefs.rainHint(c);
            JSONObject prefs = backup.optJSONObject("prefs");
            if (prefs != null) restorePrefs(c, prefs);
            JSONArray friends = backup.optJSONArray("friends");
            if (friends != null) {
                if (!c.getSharedPreferences("friends", Context.MODE_PRIVATE)
                        .edit().putString("list", friends.toString()).commit()) {
                    DiagLog.log(c, "backup", "恢复同学课表写入失败");
                    return false;
                }
            }
            JSONObject fun = backup.optJSONObject("fun");
            if (fun != null) restoreFun(c, fun);

            // 同步刷新天气缓存、所有提醒与后台周期任务
            if (!oldRainCampus.equals(Prefs.rainCampus(c)) || oldRainHint != Prefs.rainHint(c)) {
                RainWeather.clearCache(c);
                if (Prefs.rainHint(c)) RainWeather.refreshIfNeeded(c, true, null);
            }
            ClassReminder.reschedule(c);
            ExamReminder.reschedule(c);
            TodoReminder.reschedule(c);
            GradeCheckWorker.schedule(c);
            TimetableCheckWorker.schedule(c);
            NextClassNotice.update(c.getApplicationContext());
            ClassWidget.updateAll(c.getApplicationContext());
            return true;
        } catch (Throwable t) {
            DiagLog.error(c, "backup", "应用全量备份失败", t);
            return false;
        }
    }

    private static boolean restoreTodoPhotos(Context c, Map<String, byte[]> photos) {
        if (photos == null || photos.isEmpty()) return true;
        for (Map.Entry<String, byte[]> e : photos.entrySet()) {
            String name = e.getKey();
            byte[] data = e.getValue();
            if (!AppBackup.isSafePhotoFilename(name) || data == null || data.length == 0) continue;
            File dst = TodoPhotoStore.fileOf(c, name);
            if (dst == null) return false;
            boolean ok = ArchiveQuarantine.replaceFileSafely(dst, data,
                    f -> f.isFile() && f.length() == data.length,
                    ArchiveQuarantine.DEFAULT_OPS);
            if (!ok) return false;
        }
        return true;
    }

    private static JSONObject exportPrefs(Context c) throws Exception {
        JSONObject o = new JSONObject();
        o.put("theme", Prefs.theme(c));
        o.put("nightMode", Prefs.nightMode(c));
        o.put("displayDays", Prefs.displayDays(c));
        o.put("showInactiveCourses", Prefs.showInactiveCourses(c));
        o.put("showCourseCode", Prefs.showCourseCode(c));
        o.put("hiddenLocationPhrases", Prefs.hiddenLocationPhrases(c));
        o.put("fitAllSections", Prefs.fitAllSections(c));
        o.put("rainHint", Prefs.rainHint(c));
        o.put("rainCampus", Prefs.rainCampus(c));
        o.put("studyRoomCampusValue", Prefs.studyRoomCampusValue(c));
        o.put("studyRoomCampusLabel", Prefs.studyRoomCampusLabel(c));
        o.put("studyRoomBuildingValue", Prefs.studyRoomBuildingValue(c));
        o.put("studyRoomBuildingLabel", Prefs.studyRoomBuildingLabel(c));
        o.put("classRemind", Prefs.classRemind(c));
        o.put("classRemindLead", Prefs.classRemindLead(c));
        o.put("nextClassNotice", Prefs.nextClassNotice(c));
        o.put("gradeNotify", Prefs.gradeNotify(c));
        o.put("examRemind", Prefs.examRemind(c));
        o.put("examInTimetable", Prefs.examInTimetable(c));
        o.put("shareName", Prefs.shareName(c));
        o.put("updateAutoCheck", Prefs.updateAutoCheck(c));
        o.put("updateWifiBackground", Prefs.updateWifiBackground(c));
        return o;
    }

    private static void restorePrefs(Context c, JSONObject o) {
        if (o.has("theme")) Prefs.setTheme(c, o.optInt("theme", G.THEME_GLASS));
        if (o.has("nightMode")) {
            int nm = o.optInt("nightMode", 1);
            Prefs.setNightMode(c, nm);
            App.applyNightMode(nm);
        }
        if (o.has("displayDays")) Prefs.setDisplayDays(c, o.optInt("displayDays", 7));
        if (o.has("showInactiveCourses")) Prefs.setShowInactiveCourses(c, o.optBoolean("showInactiveCourses", false));
        if (o.has("showCourseCode")) Prefs.setShowCourseCode(c, o.optBoolean("showCourseCode", false));
        if (o.has("hiddenLocationPhrases")) Prefs.setHiddenLocationPhrases(c, o.optString("hiddenLocationPhrases", ""));
        if (o.has("fitAllSections")) Prefs.setFitAllSections(c, o.optBoolean("fitAllSections", false));
        if (o.has("rainHint")) Prefs.setRainHint(c, o.optBoolean("rainHint", true));
        if (o.has("rainCampus")) Prefs.setRainCampus(c, o.optString("rainCampus", ""));
        if (o.has("studyRoomCampusLabel") || o.has("studyRoomCampusValue")) {
            Prefs.saveStudyRoomPlace(c,
                    o.optString("studyRoomCampusValue", ""),
                    o.optString("studyRoomCampusLabel", ""),
                    o.optString("studyRoomBuildingValue", ""),
                    o.optString("studyRoomBuildingLabel", ""));
        }
        if (o.has("classRemind")) Prefs.setClassRemind(c, o.optBoolean("classRemind", false));
        if (o.has("classRemindLead")) Prefs.setClassRemindLead(c, o.optInt("classRemindLead", 10));
        if (o.has("nextClassNotice")) Prefs.setNextClassNotice(c, o.optBoolean("nextClassNotice", false));
        if (o.has("gradeNotify")) Prefs.setGradeNotify(c, o.optBoolean("gradeNotify", true));
        if (o.has("examRemind")) Prefs.setExamRemind(c, o.optBoolean("examRemind", true));
        if (o.has("examInTimetable")) Prefs.setExamInTimetable(c, o.optBoolean("examInTimetable", true));
        if (o.has("shareName")) Prefs.setShareName(c, o.optString("shareName", ""));
        if (o.has("updateAutoCheck")) Prefs.setUpdateAutoCheck(c, o.optBoolean("updateAutoCheck", true));
        if (o.has("updateWifiBackground")) Prefs.setUpdateWifiBackground(c, o.optBoolean("updateWifiBackground", false));
    }

    private static JSONObject exportFun(Context c) throws Exception {
        SharedPreferences sp = c.getSharedPreferences("fun", Context.MODE_PRIVATE);
        JSONObject o = new JSONObject();
        o.put("grade_verdict", sp.getBoolean("grade_verdict", true));
        o.put("tuition", sp.getString("tuition", ""));
        JSONObject absences = new JSONObject();
        for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
            if (e.getKey() != null && e.getKey().startsWith("absence_") && e.getValue() instanceof String) {
                absences.put(e.getKey(), e.getValue());
            }
        }
        o.put("absences", absences);
        return o;
    }

    private static void restoreFun(Context c, JSONObject o) {
        SharedPreferences.Editor ed = c.getSharedPreferences("fun", Context.MODE_PRIVATE).edit();
        if (o.has("grade_verdict")) ed.putBoolean("grade_verdict", o.optBoolean("grade_verdict", true));
        if (o.has("tuition")) ed.putString("tuition", o.optString("tuition", ""));
        JSONObject absences = o.optJSONObject("absences");
        if (absences != null) {
            Iterator<String> keys = absences.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                if (k.startsWith("absence_")) ed.putString(k, absences.optString(k, ""));
            }
        }
        ed.apply();
    }

    private static JSONObject readJsonObject(File f) {
        if (!f.exists()) return null;
        try (FileInputStream in = new FileInputStream(f);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new JSONObject(bos.toString("UTF-8"));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static byte[] readUriBytes(Context c, Uri uri) throws Exception {
        try (InputStream is = c.getContentResolver().openInputStream(uri);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            if (is != null) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        }
    }
}
