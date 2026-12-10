package com.ecut.campus.data;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * 离线数据「上次成功同步」统一时间表达（纯 Java，无 Android 依赖，便于 JVM 单测）。
 * 沿用空教室页的等宽具体时间表达：今天 HH:mm / 昨天 HH:mm / MM-dd HH:mm / yyyy-MM-dd HH:mm。
 */
public final class SyncTimeFormat {

    private SyncTimeFormat() {}

    public static String format(long syncedAtMs, long nowMs) {
        if (syncedAtMs <= 0L) return "";
        Calendar sync = Calendar.getInstance();
        sync.setTimeInMillis(syncedAtMs);
        Calendar now = Calendar.getInstance();
        now.setTimeInMillis(nowMs);

        String hm = String.format(Locale.US, "%02d:%02d",
                sync.get(Calendar.HOUR_OF_DAY), sync.get(Calendar.MINUTE));
        if (sameDay(sync, now)) {
            return "今天 " + hm;
        }
        Calendar yesterday = (Calendar) now.clone();
        yesterday.add(Calendar.DAY_OF_YEAR, -1);
        if (sameDay(sync, yesterday)) {
            return "昨天 " + hm;
        }
        if (sync.get(Calendar.YEAR) == now.get(Calendar.YEAR)) {
            return String.format(Locale.US, "%02d-%02d %s",
                    sync.get(Calendar.MONTH) + 1, sync.get(Calendar.DAY_OF_MONTH), hm);
        }
        return String.format(Locale.US, "%04d-%02d-%02d %s",
                sync.get(Calendar.YEAR), sync.get(Calendar.MONTH) + 1, sync.get(Calendar.DAY_OF_MONTH), hm);
    }

    public static String formatLabel(long syncedAtMs, long nowMs) {
        if (syncedAtMs <= 0L) return "尚未同步";
        return "上次同步 " + format(syncedAtMs, nowMs);
    }

    /** 兼容解析 grades.json 的 updatedAt（ISO-8601 或 yyyy-MM-dd HH:mm）为毫秒时间戳。 */
    public static long parseIsoMillis(String raw) {
        if (raw == null) return 0L;
        String s = raw.trim();
        if (s.isEmpty()) return 0L;
        String[] patterns = {
                "yyyy-MM-dd'T'HH:mm:ssXXX",
                "yyyy-MM-dd'T'HH:mm:ssZ",
                "yyyy-MM-dd'T'HH:mm:ss",
                "yyyy-MM-dd HH:mm:ss",
                "yyyy-MM-dd HH:mm"
        };
        for (String p : patterns) {
            try {
                SimpleDateFormat fmt = new SimpleDateFormat(p, Locale.US);
                fmt.setLenient(false);
                Date d = fmt.parse(s);
                if (d != null) return d.getTime();
            } catch (Throwable ignored) {}
        }
        return 0L;
    }

    private static boolean sameDay(Calendar a, Calendar b) {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR)
                && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
    }
}
