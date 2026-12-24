package com.ecut.campus;

import android.content.Context;

import com.ecut.campus.data.ArchiveQuarantine;
import com.ecut.campus.data.CourseTodo;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;

/** 课程作业与待办本地持久化（filesDir/course_todos.json，带 .bak 原子替换与损坏隔离）。 */
public final class CourseTodoStore {

    private static final String FILE = "course_todos.json";
    private static final String TMP = "course_todos.json.tmp";
    private static final String BAK = "course_todos.json.bak";

    private CourseTodoStore() {}

    private static File quarantineDir(Context ctx) {
        return new File(new File(ctx.getApplicationContext().getFilesDir(), "diag"), "archive_quarantine");
    }

    private static boolean verifyFile(File file) {
        try {
            String raw = new String(ArchiveQuarantine.readAllBytes(file), StandardCharsets.UTF_8);
            JSONObject obj = new JSONObject(raw);
            if (obj.has("items") && !obj.isNull("items") && obj.optJSONArray("items") == null) {
                return false;
            }
            CourseTodo.fromJson(obj);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static CourseTodo load(Context ctx) {
        if (ctx == null) return new CourseTodo();
        File f = new File(ctx.getApplicationContext().getFilesDir(), FILE);
        ArchiveQuarantine.recoverInterruptedReplace(f, CourseTodoStore::verifyFile, ArchiveQuarantine.DEFAULT_OPS);
        if (!f.exists()) return new CourseTodo();
        String raw = null;
        try (FileInputStream in = new FileInputStream(f);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            raw = bos.toString("UTF-8");
            JSONObject obj = new JSONObject(raw);
            if (obj.has("items") && !obj.isNull("items") && obj.optJSONArray("items") == null) {
                throw new org.json.JSONException("course_todos items 字段损坏");
            }
            return CourseTodo.fromJson(obj);
        } catch (Throwable e) {
            // 损坏时先隔离原始字节，避免下一次保存静默覆盖掉原始待办
            File saved = ArchiveQuarantine.quarantineRaw(
                    quarantineDir(ctx), "todos", raw != null ? raw : "", System.currentTimeMillis());
            DiagLog.error(ctx, "todo", "course_todos.json 读取失败"
                    + (saved != null ? "（原文件已隔离至 " + saved.getName() + "）" : ""), e);
            return new CourseTodo();
        }
    }

    public static boolean save(Context ctx, CourseTodo book) {
        if (ctx == null || book == null) return false;
        File dst = new File(ctx.getApplicationContext().getFilesDir(), FILE);
        try {
            byte[] bytes = book.toJson().toString().getBytes(StandardCharsets.UTF_8);
            return ArchiveQuarantine.replaceFileSafely(dst, bytes,
                    CourseTodoStore::verifyFile, ArchiveQuarantine.DEFAULT_OPS);
        } catch (Throwable e) {
            DiagLog.error(ctx, "todo", "保存作业待办失败", e);
            return false;
        }
    }

    public static void clear(Context ctx) {
        if (ctx == null) return;
        File dir = ctx.getApplicationContext().getFilesDir();
        new File(dir, FILE).delete();
        new File(dir, TMP).delete();
        new File(dir, BAK).delete();
        TodoPhotoStore.clearAll(ctx);
    }
}
