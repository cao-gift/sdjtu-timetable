package com.ecut.campus.data;

import java.util.Locale;

/**
 * 课前提醒「下一次实际安排」文案格式化器（纯 Java，无 Android 依赖，便于 JVM 单测）。
 * 清晰区分：提醒开关关闭 / 通知权限被关闭 / 本周无课 / 下一次实际提醒时间（含闹钟降级提示）。
 */
public final class ReminderPreview {

    private ReminderPreview() {}

    public static final class NextEvent {
        public final String dateYmd;
        public final int fireMin;
        public final int classStartMin;
        public final String courseName;

        public NextEvent(String dateYmd, int fireMin, int classStartMin, String courseName) {
            this.dateYmd = dateYmd == null ? "" : dateYmd;
            this.fireMin = fireMin;
            this.classStartMin = classStartMin;
            this.courseName = courseName == null ? "" : courseName.trim();
        }
    }

    public static String describe(boolean enabled,
                                  boolean notifyAllowed,
                                  boolean exactAlarmAllowed,
                                  int leadMinutes,
                                  NextEvent next,
                                  String todayYmd) {
        int lead = Math.max(1, leadMinutes);
        if (!enabled) {
            return "提醒已关闭 · 开启后提前 " + lead + " 分钟提醒";
        }
        if (!notifyAllowed) {
            return "通知已关闭 · 请在系统设置开启通知权限";
        }
        if (next == null || next.courseName.isEmpty()) {
            return "本周暂无待提醒课程 · 提前 " + lead + " 分钟 · 点此改时间";
        }
        String dayPrefix = relativeDayLabel(todayYmd, next.dateYmd);
        String fireHm = formatHm(next.fireMin);
        String classHm = formatHm(next.classStartMin);
        String base = dayPrefix + " " + fireHm + " 提醒 · " + classHm + " " + next.courseName;
        if (!exactAlarmAllowed) {
            return base + "（未开精确闹钟，可能延迟1-2分）";
        }
        return base;
    }

    static String relativeDayLabel(String todayYmd, String targetYmd) {
        long t = Dates.epochDay(todayYmd);
        long d = Dates.epochDay(targetYmd);
        if (t == Long.MIN_VALUE || d == Long.MIN_VALUE) return "";
        long diff = d - t;
        if (diff == 0) return "今天";
        if (diff == 1) return "明天";
        if (diff == 2) return "后天";
        if (diff >= 7 || diff < 0) return Dates.md(targetYmd) + " " + Dates.cnDay(Dates.dayOfWeek(targetYmd));
        return Dates.cnDay(Dates.dayOfWeek(targetYmd));
    }

    private static String formatHm(int minutes) {
        int m = ((minutes % 1440) + 1440) % 1440;
        return String.format(Locale.US, "%02d:%02d", m / 60, m % 60);
    }
}
