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

    private static CourseTodo parseStored(JSONObject obj) throws org.json.JSONException {
        return com.ecut.campus.data.AppBackup.validateTodos(obj);
    }

    private static boolean verifyFile(File file) {
        try {
            String raw = new String(ArchiveQuarantine.readAllBytes(file), StandardCharsets.UTF_8);
            JSONObject obj = new JSONObject(raw);
            parseStored(obj);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static final class LoadResult {
        public final CourseTodo book;
        public final boolean corrupted;
        public final String quarantineFile;

        public LoadResult(CourseTodo book, boolean corrupted, String quarantineFile) {
            this.book = book;
            this.corrupted = corrupted;
            this.quarantineFile = quarantineFile == null ? "" : quarantineFile;
        }
    }

    static final Object IO_LOCK = new Object();
    private static volatile boolean lastCorrupted;
    private static volatile String lastQuarantineFile = "";

    /** 对最新磁盘待办副本执行原子增量更新，防止页面旧内存覆盖桌面小组件的修改。 */
    public interface Mutator {
        /** @return true 表示需要写回磁盘；false 表示无需写入 */
        boolean mutate(CourseTodo latest);
    }

    public static final class MutateResult {
        public final boolean saved;
        public final boolean changed;
        public final CourseTodo book;

        public MutateResult(boolean saved, boolean changed, CourseTodo book) {
            this.saved = saved;
            this.changed = changed;
            this.book = book;
        }
    }

    public static MutateResult mutate(Context ctx, Mutator mutator) {
        synchronized (IO_LOCK) {
            LoadResult read = loadDetailed(ctx);
            CourseTodo latest = read.book;
            if (read.corrupted) return new MutateResult(false, false, latest);
            if (mutator == null) return new MutateResult(true, false, latest);
            boolean changed = mutator.mutate(latest);
            if (!changed) return new MutateResult(true, false, latest);
            boolean saved = save(ctx, latest);
            return new MutateResult(saved, true, saved ? latest : load(ctx));
        }
    }

    public static boolean wasLastLoadCorrupted() { return lastCorrupted; }
    public static String lastQuarantineFileName() { return lastQuarantineFile; }

    public static CourseTodo load(Context ctx) {
        return loadDetailed(ctx).book;
    }

    public static LoadResult loadDetailed(Context ctx) {
        synchronized (IO_LOCK) {
            if (ctx == null) return new LoadResult(new CourseTodo(), false, "");
            File f = new File(ctx.getApplicationContext().getFilesDir(), FILE);
            ArchiveQuarantine.recoverInterruptedReplace(f, CourseTodoStore::verifyFile, ArchiveQuarantine.DEFAULT_OPS);
            if (!f.exists()) {
                // 备用文件仍在说明自愈没有成功，不能当作首次安装的空列表。
                if (new File(f.getParentFile(), BAK).exists()) {
                    lastCorrupted = true;
                    lastQuarantineFile = "";
                    return new LoadResult(new CourseTodo(), true, "");
                }
                lastCorrupted = false;
                lastQuarantineFile = "";
                return new LoadResult(new CourseTodo(), false, "");
            }
            String raw = null;
            try (FileInputStream in = new FileInputStream(f);
                 ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                raw = bos.toString("UTF-8");
                JSONObject obj = new JSONObject(raw);
                CourseTodo parsed = parseStored(obj);
                lastCorrupted = false;
                lastQuarantineFile = "";
                return new LoadResult(parsed, false, "");
            } catch (Throwable e) {
                // 损坏时先隔离原始字节，避免下一次保存静默覆盖掉原始待办
                File saved = ArchiveQuarantine.quarantineRaw(
                        quarantineDir(ctx), "todos", raw != null ? raw : "", System.currentTimeMillis());
                String qName = saved != null ? saved.getName() : "";
                lastCorrupted = true;
                lastQuarantineFile = qName;
                DiagLog.error(ctx, "todo", "course_todos.json 读取失败"
                        + (!qName.isEmpty() ? "（原文件已隔离至 " + qName + "）" : ""), e);
                return new LoadResult(new CourseTodo(), true, qName);
            }
        }
    }

    public static boolean save(Context ctx, CourseTodo book) {
        synchronized (IO_LOCK) {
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
    }

    static void deletePhotoIfUnused(Context context, String filename) {
        synchronized (IO_LOCK) {
            LoadResult snapshot = loadDetailed(context);
            if (snapshot.corrupted) return;
            for (CourseTodo.Item item : snapshot.book.items) {
                if (item.photos.contains(filename)) return;
            }
            TodoPhotoStore.delete(context, filename);
        }
    }

    public static void clear(Context ctx) {
        synchronized (IO_LOCK) {
            if (ctx == null) return;
            File dir = ctx.getApplicationContext().getFilesDir();
            new File(dir, FILE).delete();
            new File(dir, TMP).delete();
            new File(dir, BAK).delete();
            TodoPhotoStore.clearAll(ctx);
        }
    }
}
