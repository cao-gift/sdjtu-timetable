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
            File filesDir = a.getFilesDir();
            File archFile = new File(filesDir, ARCHIVE_FILE);
            File mirrorFile = new File(filesDir, "timetable.json");
            // 若上次原子替换被中断，先尝试从 .bak 自动自愈
            ArchiveQuarantine.recoverInterruptedReplace(archFile, f -> {
                try {
                    JSONObject o = new JSONObject(new String(ArchiveQuarantine.readAllBytes(f), StandardCharsets.UTF_8));
                    AppBackup.validateArchiveObject(o);
                    return true;
                } catch (Throwable ignored) {
                    return false;
                }
            }, ArchiveQuarantine.DEFAULT_OPS);

            JSONObject archive = null;
            if (archFile.exists()) {
                try {
                    archive = readJsonObjectStrict(archFile);
                    AppBackup.validateArchiveObject(archive);
                } catch (Throwable e) {
                    DiagLog.error(a, "backup", "导出前校验课表归档失败，拒绝生成残缺全量备份", e);
                    DiagLog.failDialog(a, "无法导出全量备份",
                            "检测到本地课表归档损坏或无法读取，为避免生成缺少课表的残缺备份包，已停止导出。请先重新同步课表或从有效备份恢复。\n\n详情：" + e.getMessage());
                    return;
                }
            } else if (mirrorFile.exists()) {
                // 仅有旧镜像尚未归档时，先触发一次归档导入或报错，避免静默导出无课表备份
                try {
                    com.ecut.campus.data.TimetableStore.load(a);
                    if (archFile.exists()) {
                        archive = readJsonObjectStrict(archFile);
                        AppBackup.validateArchiveObject(archive);
                    }
                } catch (Throwable e) {
                    DiagLog.error(a, "backup", "迁移旧课表镜像失败", e);
                    DiagLog.failDialog(a, "无法导出全量备份", "读取本地课表失败：" + e.getMessage());
                    return;
                }
            }

            CourseTodoStore.LoadResult todoLoad = CourseTodoStore.loadDetailed(a);
            if (todoLoad.corrupted) {
                DiagLog.failDialog(a, "无法导出全量备份",
                        "检测到本地作业待办文件损坏，已停止导出，避免生成缺少作业记录的备份包。");
                return;
            }

            JSONObject schedule = ScheduleSettingsStore.load(a).toJson();
            JSONObject prefs = exportPrefs(a);
            JSONArray friends = new JSONArray(
                    a.getSharedPreferences("friends", Context.MODE_PRIVATE).getString("list", "[]"));
            JSONObject todos = todoLoad.book.toJson();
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

            long nowMs = System.currentTimeMillis();
            String now = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date(nowMs));
            JSONObject bundle = AppBackup.build(BuildConfig.VERSION_NAME, now,
                    archive, schedule, prefs, friends, todos, fun);
            bundle.put("todoPhotoCount", photos.size());

            File exportDir = ShareFiles.exportFile(a, "placeholder").getParentFile();
            String finalName = AppBackup.uniqueBackupFileName(exportDir, nowMs);
            File out = ShareFiles.exportFile(a, finalName);
            File tmpOut = new File(out.getParentFile(), finalName + ".tmp");
            try {
                try (FileOutputStream fos = new FileOutputStream(tmpOut)) {
                    AppBackup.writeZipBundle(fos, bundle, photos);
                    fos.flush();
                }
                // 导出后回读校验 ZIP 完整性及学期/课程/附图数量
                byte[] written = ArchiveQuarantine.readAllBytes(tmpOut);
                AppBackup.Bundle verify = AppBackup.readBundle(written);
                AppBackup.validateBeforeRestore(verify.json);
                int[] expectedSc = AppBackup.countSemestersAndCourses(archive);
                int[] actualSc = AppBackup.countSemestersAndCourses(verify.json.optJSONObject("timetableArchive"));
                if (expectedSc[0] != actualSc[0] || expectedSc[1] != actualSc[1]) {
                    throw new IllegalStateException("导出回读校验不一致（预期 " + expectedSc[1] + " 门课，实际 " + actualSc[1] + " 门）");
                }
                if (!tmpOut.renameTo(out)) {
                    throw new IllegalStateException("无法写入目标备份文件");
                }
            } catch (Exception e) {
                //noinspection ResultOfMethodCallIgnored
                tmpOut.delete();
                throw e;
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
            AppBackup.validateBundleBeforeRestore(bundle);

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
                        RestoreOutcome outcome = applyRestoreDetailed(a, bundle);
                        if (outcome.status == RestoreStatus.SUCCESS) {
                            GaugeNotice.show(a, "备份已完整恢复");
                            if (onRestored != null) onRestored.run();
                        } else if (outcome.status == RestoreStatus.ROLLED_BACK) {
                            GaugeNotice.showLong(a, "恢复失败（" + outcome.detail + "），原数据已完整回滚保留");
                        } else {
                            DiagLog.failDialog(a, "恢复失败且回滚不完整",
                                    "失败原因：" + outcome.detail + "\n请保留当前备份文件并检查课表与待办数据。");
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

    enum RestoreStatus {
        SUCCESS,
        ROLLED_BACK,
        ROLLBACK_FAILED
    }

    static final class RestoreOutcome {
        final RestoreStatus status;
        final String detail;

        RestoreOutcome(RestoreStatus status, String detail) {
            this.status = status;
            this.detail = detail == null ? "" : detail;
        }
    }

    /** 恢复前的完整快照恢复点：保存关键数据文件与 SharedPreferences，任一步失败时统一回滚并核验。 */
    private static final class RecoveryPoint {
        private final File filesDir;
        private final Map<String, byte[]> fileSnapshots = new LinkedHashMap<>();
        private final Map<String, Boolean> fileExisted = new LinkedHashMap<>();
        private final Map<String, byte[]> photoSnapshots = new LinkedHashMap<>();
        private final Map<String, Map<String, ?>> prefSnapshots = new LinkedHashMap<>();
        private static final String[] TRACKED_FILES = {
                ARCHIVE_FILE, "timetable.json", "schedule_settings.json", "course_todos.json"
        };
        private static final String[] TRACKED_PREFS = {"ecut_campus", "friends", "fun"};

        private RecoveryPoint(Context c) throws Exception {
            this.filesDir = c.getApplicationContext().getFilesDir();
            for (String name : TRACKED_FILES) {
                File f = new File(filesDir, name);
                boolean exists = f.isFile();
                fileExisted.put(name, exists);
                if (exists) {
                    fileSnapshots.put(name, ArchiveQuarantine.readAllBytes(f));
                }
            }
            File photoDir = TodoPhotoStore.dir(c);
            File[] pFiles = photoDir.listFiles(File::isFile);
            if (pFiles != null) {
                for (File pf : pFiles) {
                    photoSnapshots.put(pf.getName(), ArchiveQuarantine.readAllBytes(pf));
                }
            }
            for (String spName : TRACKED_PREFS) {
                SharedPreferences sp = c.getApplicationContext().getSharedPreferences(spName, Context.MODE_PRIVATE);
                prefSnapshots.put(spName, new LinkedHashMap<>(sp.getAll()));
            }
        }

        /** 回滚全部已修改文件与偏好，并返回回滚后核验是否全部完整恢复。 */
        boolean rollback(Context c) {
            boolean ok = true;
            for (String name : TRACKED_FILES) {
                File f = new File(filesDir, name);
                boolean existed = Boolean.TRUE.equals(fileExisted.get(name));
                if (existed) {
                    byte[] orig = fileSnapshots.get(name);
                    if (orig == null || !ArchiveQuarantine.replaceFileSafely(f, orig,
                            file -> file.isFile() && file.length() == orig.length,
                            ArchiveQuarantine.DEFAULT_OPS)) {
                        ok = false;
                    }
                } else if (f.exists() && !f.delete()) {
                    ok = false;
                }
            }
            // 恢复 todo_photos 目录：删除恢复过程新增的文件，还原原有照片
            File photoDir = TodoPhotoStore.dir(c);
            File[] curPhotos = photoDir.listFiles(File::isFile);
            if (curPhotos != null) {
                for (File pf : curPhotos) {
                    if (!photoSnapshots.containsKey(pf.getName()) && !pf.delete()) {
                        ok = false;
                    }
                }
            }
            for (Map.Entry<String, byte[]> pe : photoSnapshots.entrySet()) {
                File pf = TodoPhotoStore.fileOf(c, pe.getKey());
                byte[] orig = pe.getValue();
                if (pf == null || !ArchiveQuarantine.replaceFileSafely(pf, orig,
                        file -> file.isFile() && file.length() == orig.length,
                        ArchiveQuarantine.DEFAULT_OPS)) {
                    ok = false;
                }
            }
            for (Map.Entry<String, Map<String, ?>> se : prefSnapshots.entrySet()) {
                SharedPreferences sp = c.getApplicationContext().getSharedPreferences(se.getKey(), Context.MODE_PRIVATE);
                SharedPreferences.Editor ed = sp.edit().clear();
                for (Map.Entry<String, ?> kv : se.getValue().entrySet()) {
                    Object v = kv.getValue();
                    if (v instanceof Boolean) ed.putBoolean(kv.getKey(), (Boolean) v);
                    else if (v instanceof Integer) ed.putInt(kv.getKey(), (Integer) v);
                    else if (v instanceof Long) ed.putLong(kv.getKey(), (Long) v);
                    else if (v instanceof Float) ed.putFloat(kv.getKey(), (Float) v);
                    else if (v instanceof String) ed.putString(kv.getKey(), (String) v);
                    else if (v instanceof Set) {
                        @SuppressWarnings("unchecked")
                        Set<String> ss = (Set<String>) v;
                        ed.putStringSet(kv.getKey(), new java.util.LinkedHashSet<>(ss));
                    }
                }
                if (!ed.commit()) ok = false;
            }
            // 核验课表归档与待办文件确已回到原字节
            if (Boolean.TRUE.equals(fileExisted.get(ARCHIVE_FILE))) {
                try {
                    byte[] after = ArchiveQuarantine.readAllBytes(new File(filesDir, ARCHIVE_FILE));
                    if (!java.util.Arrays.equals(after, fileSnapshots.get(ARCHIVE_FILE))) ok = false;
                } catch (Throwable ignored) {
                    ok = false;
                }
            }
            if (Boolean.TRUE.equals(fileExisted.get("course_todos.json"))) {
                try {
                    byte[] after = ArchiveQuarantine.readAllBytes(new File(filesDir, "course_todos.json"));
                    if (!java.util.Arrays.equals(after, fileSnapshots.get("course_todos.json"))) ok = false;
                } catch (Throwable ignored) {
                    ok = false;
                }
            }
            return ok;
        }
    }

    private static boolean applyRestore(Context c, AppBackup.Bundle bundle) {
        return applyRestoreDetailed(c, bundle).status == RestoreStatus.SUCCESS;
    }

    private static RestoreOutcome applyRestoreDetailed(Context c, AppBackup.Bundle bundle) {
        RecoveryPoint rp;
        try {
            // 1. 写入任何文件前先做完整校验
            AppBackup.validateBundleBeforeRestore(bundle);
            // 2. 建立当前数据的全量恢复点
            rp = new RecoveryPoint(c);
        } catch (Throwable t) {
            DiagLog.error(c, "backup", "恢复前校验或建立恢复点失败", t);
            return new RestoreOutcome(RestoreStatus.ROLLED_BACK, t.getMessage());
        }

        String failStep = null;
        try {
            JSONObject backup = bundle.json;
            JSONObject arch = backup.optJSONObject("timetableArchive");
            if (arch != null) {
                File dst = new File(c.getFilesDir(), ARCHIVE_FILE);
                byte[] bytes = arch.toString().getBytes(StandardCharsets.UTF_8);
                if (!AppBackup.replaceArchiveSafely(dst, bytes, ArchiveQuarantine.DEFAULT_OPS)) {
                    failStep = "课表归档写入校验失败";
                } else {
                    String activeId = SemesterArchive.activeSemesterId(c);
                    if (!activeId.isEmpty() && SemesterArchive.loadSemester(c, activeId) == null) {
                        failStep = "恢复后无法读取当前学期课表";
                    } else if (!activeId.isEmpty() && !SemesterArchive.ensureActiveMirror(c)) {
                        failStep = "同步当前学期镜像失败";
                    }
                }
            }

            if (failStep == null) {
                JSONObject sched = backup.optJSONObject("schedule");
                if (sched != null) {
                    ScheduleSettings parsedSched = ScheduleSettings.fromJsonStrict(sched);
                    if (!ScheduleSettingsStore.save(c, parsedSched)) {
                        failStep = "上课时间配置写入失败";
                    }
                }
            }

            if (failStep == null) {
                JSONObject todos = backup.optJSONObject("todos");
                if (todos != null) {
                    if (!restoreTodoPhotos(c, bundle.todoPhotos)) {
                        failStep = "作业附图写入失败";
                    } else if (!CourseTodoStore.save(c, CourseTodo.fromJson(todos))) {
                        failStep = "作业待办写入失败";
                    }
                }
            }

            String oldRainCampus = Prefs.rainCampus(c);
            boolean oldRainHint = Prefs.rainHint(c);
            if (failStep == null) {
                JSONObject prefs = backup.optJSONObject("prefs");
                if (prefs != null && !restorePrefs(c, prefs)) {
                    failStep = "应用偏好写入失败";
                }
            }
            if (failStep == null) {
                JSONArray friends = backup.optJSONArray("friends");
                if (friends != null && !c.getSharedPreferences("friends", Context.MODE_PRIVATE)
                        .edit().putString("list", friends.toString()).commit()) {
                    failStep = "同学课表写入失败";
                }
            }
            if (failStep == null) {
                JSONObject fun = backup.optJSONObject("fun");
                if (fun != null && !restoreFun(c, fun)) {
                    failStep = "小工具记录写入失败";
                }
            }

            if (failStep != null) {
                DiagLog.log(c, "backup", "恢复中止（" + failStep + "），开始全量回滚");
                boolean rolled = rp.rollback(c);
                DiagLog.log(c, "backup", "全量回滚结果: " + rolled);
                return new RestoreOutcome(
                        rolled ? RestoreStatus.ROLLED_BACK : RestoreStatus.ROLLBACK_FAILED,
                        failStep);
            }

            // 全部写入提交并核验通过：使在途同步请求失效，防止旧网络请求覆盖刚恢复的数据
            CampusSyncClient.invalidateInFlightSyncs();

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
            CalendarSyncManager.syncIfEnabledAsync(c.getApplicationContext());
            return new RestoreOutcome(RestoreStatus.SUCCESS, "");
        } catch (Throwable t) {
            DiagLog.error(c, "backup", "应用全量备份异常，开始全量回滚", t);
            boolean rolled = rp.rollback(c);
            return new RestoreOutcome(
                    rolled ? RestoreStatus.ROLLED_BACK : RestoreStatus.ROLLBACK_FAILED,
                    t.getMessage() == null ? "未知错误" : t.getMessage());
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
        o.put("scheduleChangeNotify", Prefs.scheduleChangeNotify(c));
        o.put("examRemind", Prefs.examRemind(c));
        o.put("examInTimetable", Prefs.examInTimetable(c));
        o.put("shareName", Prefs.shareName(c));
        o.put("updateAutoCheck", Prefs.updateAutoCheck(c));
        o.put("updateWifiBackground", Prefs.updateWifiBackground(c));
        return o;
    }

    private static boolean restorePrefs(Context c, JSONObject o) {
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
        if (o.has("scheduleChangeNotify")) {
            Prefs.setScheduleChangeNotify(c, o.optBoolean("scheduleChangeNotify", false));
        }
        if (o.has("examRemind")) Prefs.setExamRemind(c, o.optBoolean("examRemind", true));
        if (o.has("examInTimetable")) Prefs.setExamInTimetable(c, o.optBoolean("examInTimetable", true));
        if (o.has("shareName")) Prefs.setShareName(c, o.optString("shareName", ""));
        if (o.has("updateAutoCheck")) Prefs.setUpdateAutoCheck(c, o.optBoolean("updateAutoCheck", true));
        if (o.has("updateWifiBackground")) Prefs.setUpdateWifiBackground(c, o.optBoolean("updateWifiBackground", false));
        return true;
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

    private static boolean restoreFun(Context c, JSONObject o) {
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
        return ed.commit();
    }

    private static JSONObject readJsonObjectStrict(File f) throws Exception {
        try (FileInputStream in = new FileInputStream(f);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new JSONObject(bos.toString("UTF-8"));
        }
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
