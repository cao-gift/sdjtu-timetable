package com.ecut.campus;

import android.content.Context;
import android.util.Log;

import com.ecut.campus.data.ArchiveQuarantine;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** 作息配置原子读写（filesDir/schedule_settings.json，带 .bak 回滚）。 */
public final class ScheduleSettingsStore {

    private static final String TAG = "ScheduleSettingsStore";
    private static final String FILE_NAME = "schedule_settings.json";
    private static final String TMP_NAME = "schedule_settings.json.tmp";
    private static final String BAK_NAME = "schedule_settings.json.bak";
    static final Object IO_LOCK = new Object();

    private ScheduleSettingsStore() {}

    private static boolean verifyFile(File f) {
        try {
            ScheduleSettings parsed = ScheduleSettings.fromJsonStrict(
                    new String(ArchiveQuarantine.readAllBytes(f), StandardCharsets.UTF_8));
            return parsed != null && parsed.sectionCount() > 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    /** 导出时不能用屏幕展示的默认作息替换已损坏的本地配置。 */
    static ScheduleSettings loadForBackup(Context ctx) throws Exception {
        synchronized (IO_LOCK) {
            File f = new File(ctx.getFilesDir(), FILE_NAME);
            ArchiveQuarantine.recoverInterruptedReplace(f, ScheduleSettingsStore::verifyFile,
                    ArchiveQuarantine.DEFAULT_OPS);
            if (!f.exists() && new File(f.getParentFile(), BAK_NAME).exists())
                throw new java.io.IOException("作息备用文件未能恢复，已停止导出");
            if (!f.exists()) return ScheduleSettings.createDefault();
            return ScheduleSettings.fromJsonStrict(readAll(new FileInputStream(f)));
        }
    }

    public static ScheduleSettings load(Context ctx) {
        synchronized (IO_LOCK) {
            File f = new File(ctx.getFilesDir(), FILE_NAME);
            ArchiveQuarantine.recoverInterruptedReplace(f, ScheduleSettingsStore::verifyFile,
                    ArchiveQuarantine.DEFAULT_OPS);
            if (!f.exists()) return ScheduleSettings.createDefault();
            try {
                String json = readAll(new FileInputStream(f));
                return ScheduleSettings.fromJson(json);
            } catch (Exception e) {
                Log.e(TAG, "作息配置损坏，回落默认值", e);
                return ScheduleSettings.createDefault();
            }
        }
    }

    public static boolean save(Context ctx, ScheduleSettings settings) {
        if (ctx == null || settings == null) return false;
        synchronized (IO_LOCK) {
            File dst = new File(ctx.getFilesDir(), FILE_NAME);
            try {
                byte[] bytes = settings.toJson().toString().getBytes(StandardCharsets.UTF_8);
                return ArchiveQuarantine.replaceFileSafely(dst, bytes,
                        ScheduleSettingsStore::verifyFile, ArchiveQuarantine.DEFAULT_OPS);
            } catch (Exception e) {
                Log.e(TAG, "保存作息配置失败", e);
                return false;
            }
        }
    }

    public static void clear(Context ctx) {
        synchronized (IO_LOCK) {
            File dir = ctx.getFilesDir();
            new File(dir, FILE_NAME).delete();
            new File(dir, TMP_NAME).delete();
            new File(dir, BAK_NAME).delete();
        }
    }

    private static String readAll(InputStream is) throws Exception {
        try (InputStream in = is; ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toString("UTF-8");
        }
    }
}
