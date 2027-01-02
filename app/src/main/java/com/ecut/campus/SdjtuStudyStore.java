package com.ecut.campus;

import android.content.Context;
import android.util.AtomicFile;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** 上一次成功读取的交院教务结果；一个功能一个快照，包含其实际查询条件。 */
public final class SdjtuStudyStore {
    private SdjtuStudyStore() {}

    // 每个功能独立排序。考试的两次查询共享同一轮，清空、恢复和切换账号都会使旧结果失效。
    private static final long[] latest = new long[SdjtuAcademicPages.Feature.values().length];

    static final class Query {
        private final int index;
        private final long request;
        private final long epoch;
        private final long account;

        Query(Context ctx, SdjtuAcademicPages.Feature feature) {
            epoch = CampusSyncClient.dataEpoch();
            account = SdjtuCredentials.generation(ctx);
            index = feature.ordinal();
            synchronized (latest) {
                request = ++latest[index];
            }
        }

        boolean current(Context ctx) {
            if (epoch != CampusSyncClient.dataEpoch() || account != SdjtuCredentials.generation(ctx)) return false;
            synchronized (latest) {
                return request == latest[index];
            }
        }
    }

    /** 读取本地已同步的培养方案数据对象（供小工具等跨包模块联动学分用）。 */
    public static synchronized JSONObject loadPlanData(Context ctx) {
        JSONObject snap = load(ctx, SdjtuAcademicPages.Feature.PLAN);
        return snap == null ? null : snap.optJSONObject("data");
    }

    private static AtomicFile file(Context ctx, SdjtuAcademicPages.Feature feature) {
        return new AtomicFile(new File(ctx.getNoBackupFilesDir(), feature.target + ".json"));
    }

    static boolean valid(SdjtuAcademicPages.Feature feature, JSONObject data) {
        if (feature == SdjtuAcademicPages.Feature.PORTAL || data == null) return false;
        if (feature == SdjtuAcademicPages.Feature.EXAMS) return SdjtuExamSchedule.valid(data);
        boolean rooms = feature == SdjtuAcademicPages.Feature.ROOMS;
        JSONArray rows = data.optJSONArray(rooms ? "rooms" : "courses");
        if (rows == null) return false;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null || !(row.opt("name") instanceof String)
                    || row.optString("name").trim().isEmpty()) return false;
            if (rooms) {
                String state = row.optString("state");
                if (!"free".equals(state) && !"busy".equals(state) && !"unknown".equals(state)) return false;
            }
        }
        return true;
    }

    static synchronized JSONObject load(Context ctx, SdjtuAcademicPages.Feature feature) {
        if (feature == SdjtuAcademicPages.Feature.PORTAL) return null;
        try {
            JSONObject snapshot = new JSONObject(new String(file(ctx, feature).readFully(), StandardCharsets.UTF_8));
            if (snapshot.optLong("syncedAt") > 0 && valid(feature, snapshot.optJSONObject("data"))) return snapshot;
        } catch (FileNotFoundException ignored) {
            // 首次使用。
        } catch (IOException | JSONException | OutOfMemoryError e) {
            Log.w("SdjtuStudy", "无法读取本地同步结果");
        }
        return null;
    }

    static synchronized boolean save(Context ctx, SdjtuAcademicPages.Feature feature, JSONObject data, long syncedAt) {
        if (syncedAt <= 0 || !valid(feature, data)) return false;
        try {
            JSONObject snapshot = new JSONObject().put("syncedAt", syncedAt).put("data", data);
            return writeSnapshot(ctx, feature, snapshot);
        } catch (JSONException e) {
            Log.w("SdjtuStudy", "无法序列化同步结果");
            return false;
        }
    }

    /** 判断空教室缓存日期是否仍属于今天（纯 Java 便于 JVM 单测）。 */
    static boolean isSameCacheDay(String cacheDate, String todayYmd) {
        if (cacheDate == null || todayYmd == null) return false;
        String c = cacheDate.trim();
        String t = todayYmd.trim();
        return !c.isEmpty() && c.equals(t);
    }

    /** 缓存本日空教室查询结果，附带日期标记与查询条件，次日读取时自动清除。 */
    static synchronized boolean saveRoomsForDay(Context ctx, JSONObject data,
                                                @androidx.annotation.Nullable JSONObject request,
                                                long syncedAt, String cacheDate) {
        if (syncedAt <= 0 || cacheDate == null || cacheDate.trim().isEmpty()
                || !valid(SdjtuAcademicPages.Feature.ROOMS, data)) {
            return false;
        }
        try {
            JSONObject snapshot = new JSONObject()
                    .put("syncedAt", syncedAt)
                    .put("cacheDate", cacheDate.trim())
                    .put("data", data);
            if (request != null) snapshot.put("request", request);
            return writeSnapshot(ctx, SdjtuAcademicPages.Feature.ROOMS, snapshot);
        } catch (JSONException e) {
            Log.w("SdjtuStudy", "无法序列化空教室当日缓存");
            return false;
        }
    }

    /** 读取本日空教室缓存；若非本日或损坏则自动清除并返回 null。 */
    static synchronized JSONObject loadRoomsForDay(Context ctx, String todayYmd) {
        if (todayYmd == null || todayYmd.trim().isEmpty()) return null;
        try {
            JSONObject snapshot = new JSONObject(
                    new String(file(ctx, SdjtuAcademicPages.Feature.ROOMS).readFully(), StandardCharsets.UTF_8));
            if (snapshot.optLong("syncedAt") > 0
                    && isSameCacheDay(snapshot.optString("cacheDate", ""), todayYmd)
                    && valid(SdjtuAcademicPages.Feature.ROOMS, snapshot.optJSONObject("data"))) {
                return snapshot;
            }
            // 跨天或旧格式缓存：立即自动清除
            clearRooms(ctx);
        } catch (FileNotFoundException ignored) {
            // 尚无缓存。
        } catch (IOException | JSONException | OutOfMemoryError e) {
            Log.w("SdjtuStudy", "无法读取空教室当日缓存，已自动清除");
            clearRooms(ctx);
        }
        return null;
    }

    private static boolean writeSnapshot(Context ctx, SdjtuAcademicPages.Feature feature, JSONObject snapshot) {
        AtomicFile dst = file(ctx, feature);
        FileOutputStream out = null;
        try {
            byte[] bytes = snapshot.toString().getBytes(StandardCharsets.UTF_8);
            out = dst.startWrite();
            out.write(bytes);
            out.getFD().sync();
            dst.finishWrite(out);
            out = null;
            // AtomicFile.finishWrite 没有返回提交结果，避免旧快照仍在时误报成功。
            try (java.io.InputStream in = dst.openRead()) {
                byte[] block = new byte[8192];
                int offset = 0;
                for (int n; (n = in.read(block)) > 0;) {
                    if (n > bytes.length - offset) return false;
                    for (int j = 0; j < n; j++) if (block[j] != bytes[offset++]) return false;
                }
                return offset == bytes.length;
            }
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            if (out != null) dst.failWrite(out);
            Log.w("SdjtuStudy", "无法保存同步结果");
            return false;
        }
    }

    static synchronized boolean hasSnapshotFile(Context c, SdjtuAcademicPages.Feature feature) {
        File base = file(c, feature).getBaseFile();
        return base.exists() || new File(base.getPath() + ".bak").exists();
    }

    static synchronized boolean hasAnySnapshot(Context ctx) {
        return file(ctx, SdjtuAcademicPages.Feature.ROOMS).getBaseFile().exists()
                || file(ctx, SdjtuAcademicPages.Feature.PLAN).getBaseFile().exists()
                || file(ctx, SdjtuAcademicPages.Feature.EXAMS).getBaseFile().exists();
    }

    static synchronized void clearRooms(Context ctx) {
        file(ctx, SdjtuAcademicPages.Feature.ROOMS).delete();
    }

    static synchronized void clear(Context ctx) {
        synchronized (latest) {
            for (int i = 0; i < latest.length; i++) latest[i]++;
        }
        SdjtuStudyRoute.clear(ctx);
        file(ctx, SdjtuAcademicPages.Feature.ROOMS).delete();
        file(ctx, SdjtuAcademicPages.Feature.PLAN).delete();
        file(ctx, SdjtuAcademicPages.Feature.EXAMS).delete();
    }
}
