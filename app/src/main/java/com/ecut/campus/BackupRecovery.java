package com.ecut.campus;

import android.content.Context;
import android.content.SharedPreferences;

import com.ecut.campus.data.AppBackup;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 恢复事务只有一个提交点：删除 pending.json。首次写入前先发布恢复清单。
 * 被跟踪的文件均以替换方式写入，旧 inode 可以保留到提交，回放中断也能重试。
 */
final class BackupRecovery {
    private static final String[] FILES = {"timetable_semesters.json", "timetable.json",
            "schedule_settings.json", "course_todos.json"};
    private static final String[] PREFS = {"ecut_campus", "friends", "fun", "widget_style_prefs"};
    final File directory;
    private final File pending;
    private JSONObject state;

    private BackupRecovery(Context c) {
        directory = new File(c.getNoBackupFilesDir(), "restore-transaction");
        pending = new File(directory, "pending.json");
    }

    BackupRecovery(Context c, Set<String> incoming) throws Exception {
        this(c);
        if (pending.exists()) throw new IOException("上次恢复未完成，请重启应用后重试");
        discard();
        if (!directory.mkdir()) throw new IOException("无法建立恢复点");
        try {
            JSONArray records = new JSONArray();
            for (String key : FILES) {
                snapshot(records, new File(c.getFilesDir(), key), false);
                snapshot(records, new File(c.getFilesDir(), key + ".bak"), false);
            }
            for (String name : incoming) {
                if (!AppBackup.isSafePhotoFilename(name)) throw new IOException("附图名称无效");
                snapshot(records, TodoPhotoStore.fileOf(c, name), true);
            }
            state = new JSONObject().put("files", records);
            for (String name : PREFS) {
                JSONObject prefs = new JSONObject();
                for (Map.Entry<String, ?> e : c.getSharedPreferences(name, 0).getAll().entrySet()) {
                    if (!tracked(name, e.getKey())) continue;
                    Object v = e.getValue();
                    if (v instanceof Set) v = new JSONArray((Set<?>) v);
                    else if (v instanceof Long) v = new JSONObject().put("long", v.toString());
                    else if (!(v instanceof String || v instanceof Integer || v instanceof Boolean))
                        throw new IOException("偏好数据类型异常");
                    prefs.put(e.getKey(), v);
                }
                state.put(name, prefs);
            }
            File draft = new File(directory, "manifest.part");
            try (FileOutputStream out = new FileOutputStream(draft)) {
                out.write(state.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            replace(draft, pending);
        } finally {
            if (!pending.exists()) discard();
        }
    }

    // 仅记录恢复会修改的偏好，绝不保存或回滚登录凭据和隐私授权。
    private static boolean tracked(String file, String key) {
        if (key == null) return false;
        switch (file) {
            case "friends": return key.equals("list");
            case "fun": return key.equals("grade_verdict") || key.equals("tuition") || key.startsWith("absence_");
            case "widget_style_prefs": return key.startsWith("g_") || key.equals("fav_rooms") || key.equals("ver");
            case "ecut_campus": return APP_KEYS.contains(key);
            default: return false;
        }
    }

    private static final Set<String> APP_KEYS = new LinkedHashSet<>(Arrays.asList(
            "semester_start_date", "current_week", "semester_total_weeks", "ui_theme", "night_mode",
            "display_days", "show_inactive_courses", "show_course_code", "hidden_location_phrases",
            "fit_all_sections", "rain_hint", "rain_campus", "study_room_campus_val", "study_room_campus_lbl",
            "study_room_building_val", "study_room_building_lbl", "class_remind", "class_remind_lead",
            "next_class_notice", "grade_notify", "grade_notify_privacy", "schedule_change_notify",
            "exam_remind", "exam_in_timetable", "share_name", "update_auto", "update_wifi_bg",
            "widget_mask", "widget_bg_ver"));

    private void snapshot(JSONArray records, File src, boolean photo) throws Exception {
        if (src == null || (src.exists() && !src.isFile())) throw new IOException("恢复目标异常");
        long size = src.isFile() ? src.length() : -1;
        if (size >= 0) linkOrCopy(src, new File(directory, "old-" + records.length()));
        records.put(new JSONArray().put(src.getName()).put(photo).put(size));
    }

    private static void linkOrCopy(File from, File to) throws IOException {
        try {
            Files.createLink(to.toPath(), from.toPath());
        } catch (UnsupportedOperationException | IOException unavailable) {
            try (FileOutputStream out = new FileOutputStream(to)) {
                if (Files.copy(from.toPath(), out) != from.length()) throw new IOException("恢复点复制不完整");
                out.getFD().sync();
            }
        }
    }

    private static void replace(File tmp, File target) throws IOException {
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    static boolean cancelForClear(Context c) {
        BackupRecovery point = new BackupRecovery(c);
        if (point.pending.exists() && !point.pending.delete()) return false;
        point.discard();
        return !point.directory.exists();
    }

    static void recoverInterrupted(Context c) {
        BackupRecovery point = new BackupRecovery(c);
        if (!point.directory.exists()) return;
        if (point.pending.exists()) point.rollback(c);
        else point.discard();
    }

    boolean rollback(Context c) {
        try {
            if (state == null) state = new JSONObject(new String(
                    Files.readAllBytes(pending.toPath()), StandardCharsets.UTF_8));
            JSONArray records = state.getJSONArray("files");
            for (int i = 0; i < records.length(); i++) {
                JSONArray row = records.getJSONArray(i);
                String name = row.getString(0);
                File dst;
                if (row.getBoolean(1)) {
                    if (!AppBackup.isSafePhotoFilename(name)) throw new IOException("附图记录异常");
                    dst = TodoPhotoStore.fileOf(c, name);
                } else {
                    String key = name.endsWith(".bak") ? name.substring(0, name.length() - 4) : name;
                    if (!Arrays.asList(FILES).contains(key)) throw new IOException("恢复记录异常");
                    dst = new File(c.getFilesDir(), name);
                }
                long size = row.getLong(2);
                if (size == -1) {
                    if (dst.exists() && !dst.delete()) throw new IOException("无法移除新增文件");
                    continue;
                }
                File old = new File(directory, "old-" + i);
                if (!old.isFile() || old.length() != size) throw new IOException("恢复点不完整");
                if (dst.exists() && Files.isSameFile(old.toPath(), dst.toPath())) continue;
                File tmp = new File(directory, "replay.part");
                Files.deleteIfExists(tmp.toPath());
                linkOrCopy(old, tmp);
                replace(tmp, dst);
                if (!dst.isFile() || dst.length() != size) throw new IOException("回滚校验失败");
            }
            for (String name : PREFS) restorePrefs(c, name, state.getJSONObject(name));
            commit();
            discard();
            return true;
        } catch (Exception | OutOfMemoryError e) {
            DiagLog.error(c, "backup", "恢复点已保留，下次启动继续回滚", e);
            return false;
        }
    }

    private static void restorePrefs(Context c, String name, JSONObject prefs) throws Exception {
        SharedPreferences sp = c.getSharedPreferences(name, 0);
        SharedPreferences.Editor edit = sp.edit();
        for (String key : sp.getAll().keySet()) {
            if (tracked(name, key) && !prefs.has(key)) edit.remove(key);
        }
        for (java.util.Iterator<String> it = prefs.keys(); it.hasNext();) {
            String key = it.next();
            if (!tracked(name, key)) throw new IOException("偏好记录异常");
            Object v = prefs.get(key);
            if (v instanceof JSONArray) {
                JSONArray array = (JSONArray) v;
                Set<String> set = new LinkedHashSet<>();
                for (int j = 0; j < array.length(); j++) set.add(array.getString(j));
                edit.putStringSet(key, set);
            } else if (v instanceof JSONObject) edit.putLong(key, Long.parseLong(((JSONObject) v).getString("long")));
            else if (v instanceof Integer) edit.putInt(key, (Integer) v);
            else if (v instanceof Boolean) edit.putBoolean(key, (Boolean) v);
            else if (v instanceof String) edit.putString(key, (String) v);
            else throw new IOException("偏好记录类型异常");
        }
        if (!edit.commit()) throw new IOException("偏好回滚失败");
    }

    void commit() throws IOException {
        if (!pending.delete()) throw new IOException("无法提交恢复");
    }

    void pruneReplacedPhotos(Context c, Set<String> keep) throws Exception {
        // 只清理旧待办持有的附图，保留未提交的草稿和相机原图。
        File old = new File(directory, "old-" + 2 * Arrays.asList(FILES).indexOf("course_todos.json"));
        if (!old.exists()) return;
        JSONObject previous = new JSONObject(new String(Files.readAllBytes(old.toPath()), StandardCharsets.UTF_8));
        AppBackup.validateTodos(previous);
        for (String name : AppBackup.referencedPhotoNames(previous)) {
            if (!keep.contains(name)) TodoPhotoStore.delete(c, name);
        }
    }

    void discard() {
        if (pending.exists()) return;
        File[] files = directory.listFiles();
        if (files != null) for (File file : files) file.delete();
        directory.delete();
    }
}
