package com.ecut.campus;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 仅供 #03「当前空闲教室」桌面小组件使用的独立短时结果存储（不污染 SdjtuStudyStore 实时查询策略）：
 * - 保存实际查询目标日期（queryYmd）、教学周（queryWeek）、星期（queryDay）、学期 ID 与查询时间戳；
 * - 超过 30 分钟或跨日/非当日结果由 WidgetFreeRoom 自动判定为过期（#133）；
 * - 维护代次计数器 EPOCH，清空本地数据、退出/切换账号时递增代次并删文件，拦截在途响应写回（#134）；
 * - 记录最近一次主动刷新时间，防连点高频访问教务系统（15 秒冷却）。
 */
final class FreeRoomWidgetStore {

    private static final String FILE = "free_room_widget_snap.json";
    private static final long MIN_REFRESH_COOLDOWN_MS = 15_000L;
    private static volatile long lastManualRequestAt = 0L;
    private static final AtomicLong EPOCH = new AtomicLong(0L);
    private static final Object IO_LOCK = new Object();

    private FreeRoomWidgetStore() {}

    static final class Snapshot {
        final JSONObject data;
        final long queriedAt;
        final boolean loginExpired;
        final String queryYmd;
        final int queryWeek;
        final int queryDay;
        final String semesterId;

        Snapshot(JSONObject data, long queriedAt, boolean loginExpired,
                 String queryYmd, int queryWeek, int queryDay, String semesterId) {
            this.data = data;
            this.queriedAt = queriedAt;
            this.loginExpired = loginExpired;
            this.queryYmd = queryYmd == null ? "" : queryYmd;
            this.queryWeek = queryWeek;
            this.queryDay = queryDay;
            this.semesterId = semesterId == null ? "" : semesterId;
        }
    }

    private static File file(Context c) {
        return new File(c.getApplicationContext().getFilesDir(), FILE);
    }

    static long currentEpoch() {
        return EPOCH.get();
    }

    static void invalidate() {
        EPOCH.incrementAndGet();
        lastManualRequestAt = 0L;
    }

    static boolean canManualRefresh(long nowMs) {
        return lastManualRequestAt <= 0L || nowMs < lastManualRequestAt
                || (nowMs - lastManualRequestAt) >= MIN_REFRESH_COOLDOWN_MS;
    }

    static void markManualRequest(long nowMs) {
        lastManualRequestAt = nowMs;
    }

    static void save(Context c, JSONObject data, long queriedAtMs,
                     String queryYmd, int queryWeek, int queryDay, String semesterId,
                     long expectedEpoch) {
        if (c == null || data == null) return;
        synchronized (IO_LOCK) {
            if (expectedEpoch >= 0L && EPOCH.get() != expectedEpoch) return; // 在途请求已被清空/切号作废
            try {
                JSONObject root = new JSONObject();
                root.put("queriedAt", Math.max(0L, queriedAtMs));
                root.put("loginExpired", false);
                root.put("queryYmd", queryYmd == null ? "" : queryYmd.trim());
                root.put("queryWeek", queryWeek);
                root.put("queryDay", queryDay);
                root.put("semesterId", semesterId == null ? "" : semesterId.trim());
                root.put("data", data);
                writeRaw(c, root.toString());
            } catch (Throwable ignored) {
            }
        }
    }

    static void markLoginExpired(Context c) {
        if (c == null) return;
        synchronized (IO_LOCK) {
            try {
                Snapshot prev = load(c);
                JSONObject root = new JSONObject();
                root.put("queriedAt", prev.queriedAt);
                root.put("loginExpired", true);
                root.put("queryYmd", prev.queryYmd);
                root.put("queryWeek", prev.queryWeek);
                root.put("queryDay", prev.queryDay);
                root.put("semesterId", prev.semesterId);
                if (prev.data != null) root.put("data", prev.data);
                writeRaw(c, root.toString());
            } catch (Throwable ignored) {
            }
        }
    }

    static Snapshot load(Context c) {
        if (c == null) return new Snapshot(null, 0L, false, "", 0, 0, "");
        synchronized (IO_LOCK) {
            File f = file(c);
            com.ecut.campus.data.ArchiveQuarantine.recoverInterruptedReplace(
                    f, null, com.ecut.campus.data.ArchiveQuarantine.DEFAULT_OPS);
            if (!f.isFile()) return new Snapshot(null, 0L, false, "", 0, 0, "");
            try (FileInputStream in = new FileInputStream(f);
                 ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                JSONObject root = new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
                return new Snapshot(
                        root.optJSONObject("data"),
                        root.optLong("queriedAt", 0L),
                        root.optBoolean("loginExpired", false),
                        root.optString("queryYmd", ""),
                        root.optInt("queryWeek", 0),
                        root.optInt("queryDay", 0),
                        root.optString("semesterId", ""));
            } catch (Throwable ignored) {
                return new Snapshot(null, 0L, false, "", 0, 0, "");
            }
        }
    }

    static void clear(Context c) {
        synchronized (IO_LOCK) {
            invalidate();
            if (c == null) return;
            try { file(c).delete(); } catch (Throwable ignored) {}
            try { new File(file(c).getPath() + ".tmp").delete(); } catch (Throwable ignored) {}
            try { new File(file(c).getPath() + ".bak").delete(); } catch (Throwable ignored) {}
        }
    }

    private static void writeRaw(Context c, String raw) {
        File dst = file(c);
        com.ecut.campus.data.ArchiveQuarantine.replaceFileSafely(
                dst, raw.getBytes(StandardCharsets.UTF_8), null,
                com.ecut.campus.data.ArchiveQuarantine.DEFAULT_OPS);
    }
}
