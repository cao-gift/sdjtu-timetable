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

        public Snapshot(String badge, String readout, String title, String detail,
                        String secondary, boolean urgent) {
            this.badge = badge == null ? "" : badge;
            this.readout = readout == null ? "" : readout;
            this.title = title == null ? "" : title;
            this.detail = detail == null ? "" : detail;
            this.secondary = secondary == null ? "" : secondary;
            this.urgent = urgent;
        }
    }

    public static Snapshot build(List<ExamCountdown.Entry> entries, long nowMs) {
        if (entries == null || entries.isEmpty()) {
            return new Snapshot("EXAM · 考试倒计时", "暂无", "未同步考试安排",
                    "点击打开考试页同步", "", false);
        }
        List<ExamCountdown.Entry> sorted = ExamCountdown.sortTimeline(entries, nowMs);
        List<ExamCountdown.Entry> upcoming = new ArrayList<>();
        for (ExamCountdown.Entry e : sorted) {
            if (e != null && e.hasDate() && e.endMillis > nowMs) {
                upcoming.add(e);
            }
        }
        if (upcoming.isEmpty()) {
            // 检查是否还有待公布的考试
            for (ExamCountdown.Entry e : sorted) {
                if (e != null && !e.hasDate()) {
                    return new Snapshot("EXAM · 考试倒计时", "待公布", e.name,
                            "考试时间尚未公布 · 点击刷新", "", false);
                }
            }
            return new Snapshot("EXAM · 考试倒计时", "已考完", "本学期考试已结束",
                    "共 " + sorted.size() + " 场考试 · 辛苦了", "", false);
        }

        ExamCountdown.Entry first = upcoming.get(0);
        String badge = upcoming.size() > 1
                ? "EXAM · 还有 " + upcoming.size() + " 场"
                : "EXAM · 最近考试";
        String cd = ExamCountdown.countdownLabel(first, nowMs);
        String readout = compactReadout(cd);
        boolean urgent = "进行中".equals(cd) || "今天".equals(cd) || "明天".equals(cd)
                || cd.contains("分") || cd.contains("小时")
                || (first.startMillis - nowMs <= 3L * ExamCountdown.ONE_DAY_MS);

        StringBuilder det = new StringBuilder();
        if (!first.timeRaw.isEmpty()) det.append(shortTime(first));
        if (!first.room.isEmpty()) {
            if (det.length() > 0) det.append(" · ");
            det.append(first.room);
        }
        if (!first.seat.isEmpty()) {
            if (det.length() > 0) det.append(" · ");
            det.append("座").append(first.seat);
        }

        String secondary = "";
        if (upcoming.size() >= 2) {
            ExamCountdown.Entry next2 = upcoming.get(1);
            secondary = "下场：" + next2.name + "（" + ExamCountdown.countdownLabel(next2, nowMs) + "）";
        }
        return new Snapshot(badge, readout, first.name, det.toString(), secondary, urgent);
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
