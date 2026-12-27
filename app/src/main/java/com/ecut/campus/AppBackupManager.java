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
        if (a == null || a.isFinishing() || a.isDestroyed()) return;
        android.app.Dialog progress = showBusyDialog(a, "BACKUP · 正在打包", "正在导出全量备份…");
        Context app = a.getApplicationContext();
        Bg.run(() -> {
            File outFile = null;
            String dialogTitle = null;
            String dialogMsg = null;
            String toastErr = null;
            try {
                File filesDir = app.getFilesDir();
                File archFile = new File(filesDir, ARCHIVE_FILE);
                File mirrorFile = new File(filesDir, "timetable.json");
                JSONObject archive = null;
                final String[] archErrTitle = {null};
                final String[] archErrMsg = {null};
                archive = SemesterArchive.withArchiveLock(() -> {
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

                    if (archFile.exists()) {
                        try {
                            JSONObject aObj = readJsonObjectStrict(archFile);
                            AppBackup.validateArchiveObject(aObj);
                            return aObj;
                        } catch (Throwable e) {
                            DiagLog.error(app, "backup", "导出前校验课表归档失败，拒绝生成残缺全量备份", e);
                            archErrTitle[0] = "无法导出全量备份";
                            archErrMsg[0] = "检测到本地课表归档损坏或无法读取，为避免生成缺少课表的残缺备份包，已停止导出。请先重新同步课表或从有效备份恢复。\n\n详情：" + e.getMessage();
                            return null;
                        }
                    } else if (mirrorFile.exists()) {
                        try {
                            com.ecut.campus.data.TimetableStore.load(app);
                            if (archFile.exists()) {
                                JSONObject aObj = readJsonObjectStrict(archFile);
                                AppBackup.validateArchiveObject(aObj);
                                return aObj;
                            }
                            throw new java.io.IOException("旧版课表镜像无法迁移，已保留原文件");
                        } catch (Throwable e) {
                            DiagLog.error(app, "backup", "迁移旧课表镜像失败", e);
                            archErrTitle[0] = "无法导出全量备份";
                            archErrMsg[0] = "读取本地课表失败：" + e.getMessage();
                            return null;
                        }
                    }
                    return null;
                });
                dialogTitle = archErrTitle[0];
                dialogMsg = archErrMsg[0];

                if (dialogTitle == null) {
                    CourseTodoStore.LoadResult todoLoad = CourseTodoStore.loadDetailed(app);
                    if (todoLoad.corrupted) {
                        dialogTitle = "无法导出全量备份";
                        dialogMsg = "检测到本地作业待办文件损坏，已停止导出，避免生成缺少作业记录的备份包。";
                    } else {
                        JSONObject schedule = ScheduleSettingsStore.loadForBackup(app).toJson();
                        JSONObject prefs = exportPrefs(app);
                        JSONArray friends = new JSONArray(
                                app.getSharedPreferences("friends", Context.MODE_PRIVATE).getString("list", "[]"));
                        JSONObject todos = todoLoad.book.toJson();
                        JSONObject fun = exportFun(app);
                        JSONObject widgetPrefs = WidgetPrefs.exportGlobalJson(app);

                        Map<String, byte[]> photos = readPhotos(app, todos);

                        long nowMs = System.currentTimeMillis();
                        String now = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date(nowMs));
                        JSONObject bundle = AppBackup.build(BuildConfig.VERSION_NAME, now,
                                archive, schedule, prefs, friends, todos, fun);
                        bundle.put("widgetPrefs", widgetPrefs);
                        bundle.put("todoPhotoCount", photos.size());

                        File exportDir = ShareFiles.exportFile(app, "placeholder").getParentFile();
                        String finalName = AppBackup.uniqueBackupFileName(exportDir, nowMs);
                        File out = ShareFiles.exportFile(app, finalName);
                        File tmpOut = new File(out.getParentFile(), finalName + ".tmp");
                        try {
                            try (FileOutputStream fos = new FileOutputStream(tmpOut)) {
                                AppBackup.writeZipBundle(fos, bundle, photos);
                                fos.flush();
                            }
                            photos.clear();
                            AppBackup.Bundle verify;
                            try (InputStream in = new FileInputStream(tmpOut)) {
                                verify = AppBackup.readStream(in);
                            }
                            AppBackup.validateBundleBeforeRestore(verify);
                            int[] expectedSc = AppBackup.countSemestersAndCourses(archive);
                            int[] actualSc = AppBackup.countSemestersAndCourses(verify.json.optJSONObject("timetableArchive"));
                            if (expectedSc[0] != actualSc[0] || expectedSc[1] != actualSc[1]) {
                                throw new IllegalStateException("导出回读校验不一致（预期 " + expectedSc[1] + " 门课，实际 " + actualSc[1] + " 门）");
                            }
                            if (!tmpOut.renameTo(out)) {
                                throw new IllegalStateException("无法写入目标备份文件");
                            }
                            outFile = out;
                        } catch (Exception e) {
                            //noinspection ResultOfMethodCallIgnored
                            tmpOut.delete();
                            throw e;
                        }
                    }
                }
            } catch (Exception e) {
                DiagLog.error(app, "backup", "导出全量备份失败", e);
                toastErr = "备份失败：" + e.getMessage();
            }

            File readyFile = outFile;
            String fTitle = dialogTitle, fMsg = dialogMsg, fErr = toastErr;
            Bg.main(() -> {
                dismissQuietly(progress);
                if (a.isFinishing() || a.isDestroyed()) return;
                if (fTitle != null) {
                    DiagLog.failDialog(a, fTitle, fMsg);
                } else if (fErr != null) {
                    GaugeNotice.showLong(a, fErr);
                } else if (readyFile != null) {
                    ShareFiles.send(a, readyFile, "application/zip",
                            "驴驴课表全量备份 v" + BuildConfig.VERSION_NAME, "导出全量备份");
                }
            });
        });
    }

    static Map<String, byte[]> readPhotos(Context app, JSONObject todos) throws Exception {
        Map<String, byte[]> photos = new LinkedHashMap<>();
        Set<String> refNames = AppBackup.referencedPhotoNames(todos);
        int remaining = AppBackup.MAX_TOTAL_PHOTO_BYTES;
        for (String fn : refNames) {
            File pf = TodoPhotoStore.fileOf(app, fn);
            if (pf == null || !pf.isFile() || pf.length() == 0)
                throw new java.io.IOException("作业附图缺失，已停止备份：" + fn);
            try (InputStream in = new FileInputStream(pf)) {
                byte[] photo = AppBackup.readLimited(in, Math.min(remaining, AppBackup.MAX_PHOTO_BYTES));
                remaining -= photo.length;
                photos.put(fn, photo);
            }
        }
        return photos;
    }

    private static android.app.Dialog showBusyDialog(Activity a, String caption, String title) {
        TextView tv = new TextView(a);
        tv.setText("请勿关闭应用，正在校验数据完整性…");
        tv.setTextSize(13.5f);
        tv.setTextColor(G.SUB);
        int p = Ui.dp(a, 20);
        tv.setPadding(p, Ui.dp(a, 4), p, Ui.dp(a, 16));
        return GaugeDialog.centerCustom(a, caption, title, null, tv, null, null, null, null, false);
    }

    private static void dismissQuietly(android.app.Dialog d) {
        if (d != null && d.isShowing()) {
            try { d.dismiss(); } catch (Throwable ignored) {}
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
        if (uri == null || a == null || a.isFinishing() || a.isDestroyed()) return;
        android.app.Dialog readingDlg = showBusyDialog(a, "RESTORE · 读取校验", "正在校验备份文件…");
        Context app = a.getApplicationContext();
        Bg.run(() -> {
            AppBackup.Bundle parsed = null;
            AppBackup.LocalSnapshot localSnap = null;
            List<AppBackup.CompareRow> compareRows = null;
            Exception err = null;
            try {
                try (InputStream input = app.getContentResolver().openInputStream(uri)) {
                    parsed = AppBackup.readStream(input);
                }
                AppBackup.validateBundleBeforeRestore(parsed);
                localSnap = captureLocalSnapshot(app);
                compareRows = AppBackup.buildComparison(localSnap, parsed);
            } catch (Exception e) {
                DiagLog.error(app, "backup", "恢复备份解析失败", e);
                err = e;
            }
            AppBackup.Bundle finalBundle = parsed;
            List<AppBackup.CompareRow> finalRows = compareRows;
            Exception finalErr = err;
            Bg.main(() -> {
                dismissQuietly(readingDlg);
                if (a.isFinishing() || a.isDestroyed()) return;
                if (finalErr != null || finalBundle == null) {
                    DiagLog.failDialog(a, "备份文件无法恢复", "原因：" + (finalErr == null ? "未知错误" : finalErr.getMessage()));
                    return;
                }
                View table = buildCompareView(a, finalBundle, finalRows);
                String ver = finalBundle.json.optString("appVersion", "?");
                String at = finalBundle.json.optString("exportedAt", "");
                String meta = "来自 v" + ver + (at.isEmpty() ? "" : " · " + at)
                        + (finalBundle.zipArchive ? " · 完整备份包" : " · 旧版 JSON");

                GaugeDialog.centerCustom(a,
                        "RESTORE · 恢复确认",
                        "确认覆盖本机数据",
                        meta,
                        table,
                        "一键恢复",
                        () -> {
                            android.app.Dialog writingDlg = showBusyDialog(a, "RESTORE · 正在恢复", "正在写入并核验数据…");
                            Bg.run(() -> {
                                RestoreOutcome outcome = applyRestoreDetailed(app, finalBundle);
                                Bg.main(() -> {
                                    dismissQuietly(writingDlg);
                                    if (a.isFinishing() || a.isDestroyed()) return;
                                    if (outcome.status == RestoreStatus.SUCCESS) {
                                        App.applyNightMode(Prefs.nightMode(a));
                                        GaugeNotice.show(a, "备份已完整恢复");
                                        if (onRestored != null) onRestored.run();
                                    } else if (outcome.status == RestoreStatus.ROLLED_BACK) {
                                        GaugeNotice.showLong(a, "恢复失败（" + outcome.detail + "），原数据已完整回滚保留");
                                    } else {
                                        DiagLog.failDialog(a, "恢复失败且回滚不完整",
                                                "失败原因：" + outcome.detail + "\n请保留当前备份文件并检查课表与待办数据。");
                                    }
                                });
                            });
                        },
                        "取消",
                        null,
                        true);
            });
        });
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
        private final Map<String, File> photoSnapshots = new LinkedHashMap<>();
        private final Map<String, Map<String, ?>> prefSnapshots = new LinkedHashMap<>();
        private static final String[] TRACKED_FILES = {
                ARCHIVE_FILE, "timetable.json", "schedule_settings.json", "course_todos.json"
        };
        private static final String[] TRACKED_PREFS = {"ecut_campus", "friends", "fun", "widget_style_prefs"};

        private RecoveryPoint(Context c, Set<String> incoming) throws Exception {
            this.filesDir = c.getApplicationContext().getFilesDir();
            for (String name : TRACKED_FILES) {
                File f = new File(filesDir, name);
                boolean exists = f.isFile();
                fileExisted.put(name, exists);
                if (exists) {
                    fileSnapshots.put(name, ArchiveQuarantine.readAllBytes(f));
                }
            }
            for (String spName : TRACKED_PREFS) {
                SharedPreferences sp = c.getApplicationContext().getSharedPreferences(spName, Context.MODE_PRIVATE);
                prefSnapshots.put(spName, new LinkedHashMap<>(sp.getAll()));
            }
            // 仅保存可能被覆盖的文件。恢复点放在私有目录，避免同时持有两套照片。
            try {
                for (String name : incoming) {
                    File photo = TodoPhotoStore.fileOf(c, name);
                    if (photo == null) throw new java.io.IOException("无效的附图文件名");
                    File copy = photo.exists() ? File.createTempFile("todo_restore_", ".tmp", c.getNoBackupFilesDir()) : null;
                    photoSnapshots.put(name, copy);
                    if (copy != null) java.nio.file.Files.copy(photo.toPath(), copy.toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (Exception error) {
                discard();
                throw error;
            }
        }

        void discard() {
            for (File copy : photoSnapshots.values()) {
                if (copy != null && copy.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    copy.delete();
                }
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
            for (Map.Entry<String, File> pe : photoSnapshots.entrySet()) {
                File dest = TodoPhotoStore.fileOf(c, pe.getKey());
                File copy = pe.getValue();
                try {
                    if (dest == null) ok = false;
                    else if (copy == null) {
                        if (dest.exists() && !dest.delete()) ok = false;
                    } else {
                        java.nio.file.Files.move(copy.toPath(), dest.toPath(),
                                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    }
                } catch (Exception failed) {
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
        try {
            AppBackup.validateBundleBeforeRestore(bundle);
            String oldRainCampus = Prefs.rainCampus(c);
            boolean oldRainHint = Prefs.rainHint(c);
            RestoreOutcome outcome = CampusSyncClient.commitCourseEdit(() -> {
                CampusSyncClient.invalidateInFlightSyncs();
                synchronized (CourseTodoStore.IO_LOCK) {
                    synchronized (ScheduleSettingsStore.IO_LOCK) {
                        return restoreLocked(c, bundle);
                    }
                }
            });
            if (outcome.status == RestoreStatus.SUCCESS) {
                try {
                    refreshAfterRestore(c, oldRainCampus, oldRainHint);
                } catch (Exception e) {
                    DiagLog.error(c, "backup", "数据已恢复，刷新提醒或组件失败", e);
                }
            }
            return outcome;
        } catch (Exception e) {
            DiagLog.error(c, "backup", "备份校验失败", e);
            return new RestoreOutcome(RestoreStatus.ROLLED_BACK, e.getMessage());
        }
    }

    // 刷新失败不能回滚已经提交的待办和照片。不要在归档锁内调用系统服务。
    private static void refreshAfterRestore(Context c, String oldRainCampus, boolean oldRainHint) {
        ClassReminder.clearState(c);
        FreeRoomWidgetStore.clear(c);
        WidgetPrefs.clearTransientStates(c);

        if (!oldRainCampus.equals(Prefs.rainCampus(c)) || oldRainHint != Prefs.rainHint(c)) {
            RainWeather.clearCache(c);
            if (Prefs.rainHint(c)) RainWeather.refreshIfNeeded(c, true, null);
        }
        ClassReminder.reschedule(c);
        ExamReminder.reschedule(c);
        TodoReminder.reschedule(c);
        GradeCheckWorker.schedule(c);
        TimetableCheckWorker.schedule(c);
        ClassWidget.updateAll(c.getApplicationContext());
        CalendarSyncManager.syncIfEnabledAsync(c.getApplicationContext());
    }

    private static RestoreOutcome restoreLocked(Context c, AppBackup.Bundle bundle) {
        RecoveryPoint rp;
        try {
            rp = new RecoveryPoint(c, bundle.todoPhotos.keySet());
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
                failStep = SemesterArchive.withArchiveLock(() -> {
                    if (!AppBackup.replaceArchiveSafely(dst, bytes, ArchiveQuarantine.DEFAULT_OPS)) {
                        return "课表归档写入校验失败";
                    }
                    String activeId = SemesterArchive.activeSemesterId(c);
                    if (activeId.isEmpty()) {
                        // 备份内课表归档为空时，清空陈旧 timetable.json 镜像避免旧课表“复活”
                        SemesterArchive.clearActiveMirrors(c);
                    } else if (SemesterArchive.loadSemester(c, activeId) == null) {
                        return "恢复后无法读取当前学期课表";
                    } else if (!SemesterArchive.ensureActiveMirror(c)) {
                        return "同步当前学期镜像失败";
                    }
                    return null;
                });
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
                    CourseTodo book = AppBackup.validateTodos(todos);
                    if (!bundle.zipArchive) {
                        // 老版 JSON 不含附图，保留本机同名有效文件，避免留下无法再次备份的悬空引用。
                        for (CourseTodo.Item item : book.items) {
                            item.photos.removeIf(name -> {
                                File local = TodoPhotoStore.fileOf(c, name);
                                return local == null || !local.isFile() || local.length() == 0;
                            });
                        }
                    }
                    if (!restoreTodoPhotos(c, bundle.todoPhotos)) {
                        failStep = "作业附图写入失败";
                    } else if (!CourseTodoStore.save(c, book)) {
                        failStep = "作业待办写入失败";
                    }
                }
            }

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
                JSONObject widgetPrefs = backup.optJSONObject("widgetPrefs");
                if (widgetPrefs != null && !WidgetPrefs.restoreGlobalJson(c, widgetPrefs)) {
                    failStep = "桌面小组件配置写入失败";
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

            // 提交全部通过后，清理不再被恢复后待办引用的旧附图与陈旧临时运行态
            JSONObject restoredTodos = backup.optJSONObject("todos");
            if (restoredTodos != null) {
                pruneOrphanedTodoPhotos(c, AppBackup.referencedPhotoNames(restoredTodos));
            }
            rp.discard();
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

    private static void pruneOrphanedTodoPhotos(Context c, Set<String> keep) {
        try {
            File dir = TodoPhotoStore.dir(c);
            File[] fs = dir.listFiles(File::isFile);
            if (fs == null) return;
            for (File f : fs) {
                if (!keep.contains(f.getName())) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        } catch (Throwable ignored) {}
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
        o.put("gradeNotifyPrivacy", Prefs.gradeNotifyPrivacy(c));
        o.put("scheduleChangeNotify", Prefs.scheduleChangeNotify(c));
        o.put("examRemind", Prefs.examRemind(c));
        o.put("examInTimetable", Prefs.examInTimetable(c));
        o.put("shareName", Prefs.shareName(c));
        o.put("updateAutoCheck", Prefs.updateAutoCheck(c));
        o.put("updateWifiBackground", Prefs.updateWifiBackground(c));
        o.put("widgetMask", Prefs.widgetMask(c));
        return o;
    }

    private static boolean restorePrefs(Context c, JSONObject o) {
        SharedPreferences.Editor ed = c.getApplicationContext()
                .getSharedPreferences("ecut_campus", Context.MODE_PRIVATE).edit();
        if (o.has("theme")) ed.putInt("ui_theme", o.optInt("theme", G.THEME_GLASS));
        if (o.has("nightMode")) ed.putInt("night_mode", o.optInt("nightMode", 1));
        if (o.has("displayDays")) ed.putInt("display_days", o.optInt("displayDays", 7) == 5 ? 5 : 7);
        if (o.has("showInactiveCourses")) ed.putBoolean("show_inactive_courses", o.optBoolean("showInactiveCourses", false));
        if (o.has("showCourseCode")) ed.putBoolean("show_course_code", o.optBoolean("showCourseCode", false));
        if (o.has("hiddenLocationPhrases")) ed.putString("hidden_location_phrases", o.optString("hiddenLocationPhrases", ""));
        if (o.has("fitAllSections")) ed.putBoolean("fit_all_sections", o.optBoolean("fitAllSections", false));
        if (o.has("rainHint")) ed.putBoolean("rain_hint", o.optBoolean("rainHint", true));
        if (o.has("rainCampus")) {
            ed.putString("rain_campus", com.ecut.campus.data.RainForecast.Campus.byId(o.optString("rainCampus", "")).id);
        }
        if (o.has("studyRoomCampusLabel") || o.has("studyRoomCampusValue")) {
            String cv = o.optString("studyRoomCampusValue", "").trim();
            String cl = o.optString("studyRoomCampusLabel", "").trim();
            String bv = o.optString("studyRoomBuildingValue", "").trim();
            String bl = o.optString("studyRoomBuildingLabel", "").trim();
            ed.putString("study_room_campus_val", cv);
            ed.putString("study_room_campus_lbl", cl);
            ed.putString("study_room_building_val", bv);
            ed.putString("study_room_building_lbl", bl);
        }
        if (o.has("classRemind")) ed.putBoolean("class_remind", o.optBoolean("classRemind", false));
        if (o.has("classRemindLead")) {
            int lead = Math.max(5, Math.min(60, o.optInt("classRemindLead", 10)));
            ed.putInt("class_remind_lead", lead);
        }
        if (o.has("nextClassNotice")) ed.putBoolean("next_class_notice", o.optBoolean("nextClassNotice", false));
        if (o.has("gradeNotify")) ed.putBoolean("grade_notify", o.optBoolean("gradeNotify", true));
        if (o.has("gradeNotifyPrivacy")) {
            int lv = Math.max(Prefs.GRADE_NOTIFY_FULL, Math.min(Prefs.GRADE_NOTIFY_PRIVATE,
                    o.optInt("gradeNotifyPrivacy", Prefs.GRADE_NOTIFY_HIDE_SCORE)));
            ed.putInt("grade_notify_privacy", lv);
        }
        if (o.has("scheduleChangeNotify")) {
            ed.putBoolean("schedule_change_notify", o.optBoolean("scheduleChangeNotify", true));
        }
        if (o.has("examRemind")) ed.putBoolean("exam_remind", o.optBoolean("examRemind", true));
        if (o.has("examInTimetable")) ed.putBoolean("exam_in_timetable", o.optBoolean("examInTimetable", true));
        if (o.has("shareName")) ed.putString("share_name", o.optString("shareName", "").trim());
        if (o.has("updateAutoCheck")) ed.putBoolean("update_auto", o.optBoolean("updateAutoCheck", true));
        if (o.has("updateWifiBackground")) ed.putBoolean("update_wifi_bg", o.optBoolean("updateWifiBackground", false));
        if (o.has("widgetMask")) {
            ed.putInt("widget_mask", com.ecut.campus.data.WidgetLook.clampMask(
                    o.optInt("widgetMask", com.ecut.campus.data.WidgetLook.MASK_DEFAULT)));
            ed.putLong("widget_bg_ver", System.currentTimeMillis());
        }
        return ed.commit();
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
        SharedPreferences sp = c.getSharedPreferences("fun", Context.MODE_PRIVATE);
        SharedPreferences.Editor ed = sp.edit();
        if (o.has("absences")) {
            // 先清空旧的 absence_* 键，防止恢复前残留的其他学期缺勤记录混入
            for (String existingKey : sp.getAll().keySet()) {
                if (existingKey != null && existingKey.startsWith("absence_")) {
                    ed.remove(existingKey);
                }
            }
        }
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
}
