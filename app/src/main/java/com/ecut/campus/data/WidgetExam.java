package com.ecut.campus.data;

import java.util.ArrayList;
import java.util.List;

/**
 * 桌面小组件「考试倒计时」纯 Java 数据模型（无 Android 依赖，便于 JVM 单测）。
 */
public final class WidgetExam {

    private WidgetExam() {}

    public static final class Snapshot {
        public final String badge;
        public final String readout;
        public final String title;
        public final String detail;
        public final String secondary;
        public final boolean urgent;
        public final int totalUpcoming;
        public final int currentIndex;
        public final boolean finishedAll;

        public Snapshot(String badge, String readout, String title, String detail,
                        String secondary, boolean urgent) {
            this(badge, readout, title, detail, secondary, urgent, 0, 0, false);
        }

        public Snapshot(String badge, String readout, String title, String detail,
                        String secondary, boolean urgent, int totalUpcoming, int currentIndex,
                        boolean finishedAll) {
            this.badge = badge == null ? "" : badge;
            this.readout = readout == null ? "" : readout;
            this.title = title == null ? "" : title;
            this.detail = detail == null ? "" : detail;
            this.secondary = secondary == null ? "" : secondary;
            this.urgent = urgent;
            this.totalUpcoming = Math.max(0, totalUpcoming);
            this.currentIndex = Math.max(0, currentIndex);
            this.finishedAll = finishedAll;
        }
    }

    public static Snapshot build(List<ExamCountdown.Entry> entries, long nowMs) {
        return build(entries, nowMs, 0L, 0, false);
    }

    /** 区分「尚未同步考试」与「已同步但本学期暂无考试（0 场）」。 */
    public static Snapshot build(List<ExamCountdown.Entry> entries, long nowMs, long syncedAtMs) {
        return build(entries, nowMs, syncedAtMs, 0, false);
    }

    /**
     * 升级版：支持多场考试切换（selectedIndex 越界自动取模）、座位号隐藏、剩余考试数量与全部考完状态。
     */
    public static Snapshot build(List<ExamCountdown.Entry> entries, long nowMs, long syncedAtMs,
                                 int selectedIndex, boolean hideSeat) {
        if (entries == null || entries.isEmpty()) {
            if (syncedAtMs > 0L) {
                return new Snapshot("EXAM · 考试倒计时", "0 场", "本学期暂无考试",
                        SyncTimeFormat.formatLabel(syncedAtMs, nowMs), "", false, 0, 0, false);
            }
            return new Snapshot("EXAM · 考试倒计时", "暂无", "未同步考试安排",
                    "点击打开考试页同步", "", false, 0, 0, false);
        }
        List<ExamCountdown.Entry> sorted = ExamCountdown.sortTimeline(entries, nowMs);
        List<ExamCountdown.Entry> upcoming = new ArrayList<>();
        for (ExamCountdown.Entry e : sorted) {
            if (e != null && e.hasDate() && e.endMillis > nowMs) {
                upcoming.add(e);
            }
        }
        if (upcoming.isEmpty()) {
            for (ExamCountdown.Entry e : sorted) {
                if (e != null && !e.hasDate()) {
                    return new Snapshot("EXAM · 考试倒计时", "待公布", e.name,
                            "考试时间尚未公布 · 点击刷新", "", false, 0, 0, false);
                }
            }
            return new Snapshot("EXAM · 考试已结束", "已考完", "本学期考试已全部结束",
                    "共 " + sorted.size() + " 场考试 · 辛苦了", "", false, 0, 0, true);
        }

        int n = upcoming.size();
        int idx = ((selectedIndex % n) + n) % n;
        ExamCountdown.Entry cur = upcoming.get(idx);
        String badge;
        if (n <= 1) {
            badge = "EXAM · 最近考试";
        } else if (idx == 0) {
            badge = "EXAM · 还有 " + n + " 场";
        } else {
            badge = "EXAM · 第 " + (idx + 1) + "/" + n + " 场";
        }
        String cd = ExamCountdown.countdownLabel(cur, nowMs);
        String readout = compactReadout(cd);
        boolean urgent = "进行中".equals(cd) || "今天".equals(cd) || "明天".equals(cd)
                || cd.contains("分") || cd.contains("小时")
                || (cur.startMillis - nowMs <= 3L * ExamCountdown.ONE_DAY_MS);

        StringBuilder det = new StringBuilder();
        if (!cur.timeRaw.isEmpty()) det.append(shortTime(cur));
        if (!cur.room.isEmpty()) {
            if (det.length() > 0) det.append(" · ");
            det.append(cur.room);
        }
        if (!hideSeat && !cur.seat.isEmpty()) {
            if (det.length() > 0) det.append(" · ");
            det.append("座").append(cur.seat);
        }

        String secondary = "";
        if (n >= 2) {
            ExamCountdown.Entry next2 = upcoming.get((idx + 1) % n);
            secondary = "下场：" + next2.name + "（" + ExamCountdown.countdownLabel(next2, nowMs) + "）";
        }
        return new Snapshot(badge, readout, cur.name, det.toString(), secondary, urgent, n, idx, false);
    }

    private static String compactReadout(String cd) {
        if (cd == null || cd.isEmpty()) return "--";
        if (cd.startsWith("剩 ")) return cd.substring(2);
        return cd;
    }

    private static String shortTime(ExamCountdown.Entry e) {
        if (e.hasDate()) {
            String md = Dates.md(e.date);
            if (e.startMin >= 0) {
                return md + " " + Timetable.Session.formatHm(e.startMin);
            }
            return md;
        }
        return e.timeRaw;
    }
}
