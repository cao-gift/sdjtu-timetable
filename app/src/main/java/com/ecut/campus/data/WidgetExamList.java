package com.ecut.campus.data;

import java.util.ArrayList;
import java.util.List;

/**
 * #05 桌面小组件「近期考试安排」纯 Java 数据模型（无 Android 依赖，便于 JVM 单测）。
 *
 * - 展示未来 3–5 场考试（含日期、时间、地点、可选座位号）；
 * - 已结束考试自动移出；同一天多场考试分别展示；
 * - 时间待定考试单独标记；考试当天突出显示（urgent）。
 */
public final class WidgetExamList {

    private WidgetExamList() {}

    public static final class Row {
        public String dateShort = "";
        public String name = "";
        public String detail = "";
        public String countdown = "";
        public boolean isToday = false;
        public boolean isPendingTime = false;
    }

    public static final class Card {
        public String headerLeft = "近期考试";
        public String headerRight = "0 场";
        public String emptyNote = "";
        public int remainingCount = 0;
        public int more = 0;
        public final List<Row> rows = new ArrayList<>();
    }

    public static Card build(List<ExamCountdown.Entry> entries,
                             long nowMs,
                             long syncedAtMs,
                             int cap,
                             boolean hideSeat) {
        Card card = new Card();
        if (entries == null || entries.isEmpty()) {
            card.headerRight = syncedAtMs > 0L ? "0 场" : "未同步";
            card.emptyNote = syncedAtMs > 0L
                    ? "本学期暂无考试安排"
                    : "尚未同步考试安排 · 点击打开考试页同步";
            return card;
        }

        List<ExamCountdown.Entry> sorted = ExamCountdown.sortTimeline(entries, nowMs);
        List<ExamCountdown.Entry> active = new ArrayList<>();
        for (ExamCountdown.Entry e : sorted) {
            if (e == null) continue;
            if (e.hasDate() && e.endMillis <= nowMs) continue; // 已结束自动移出
            active.add(e);
        }

        if (active.isEmpty()) {
            card.headerRight = "已考完";
            card.emptyNote = "本学期 " + sorted.size() + " 场考试已全部结束，辛苦了";
            return card;
        }

        card.remainingCount = active.size();
        card.headerRight = "剩 " + active.size() + " 场";
        int limit = Math.max(1, Math.min(cap, active.size()));
        card.more = active.size() - limit;
        String todayYmd = ExamCountdown.cnYmd(nowMs);

        for (int i = 0; i < limit; i++) {
            ExamCountdown.Entry e = active.get(i);
            Row r = new Row();
            r.name = e.name;
            r.isPendingTime = !e.hasDate() || !e.hasExactStart();
            r.dateShort = e.hasDate() ? Dates.md(e.date) : "待定";
            String cd = ExamCountdown.countdownLabel(e, nowMs);
            r.countdown = cd;
            // 按真实本地日历日期判断是否属于「今天」，避免 23:00 查看次日 01:00 跨午夜考试时被误标为今天（#156）
            r.isToday = e.hasDate() && todayYmd.equals(e.date);

            StringBuilder det = new StringBuilder();
            if (e.hasClock()) {
                det.append(Timetable.Session.formatHm(e.startMin)).append("–")
                        .append(Timetable.Session.formatHm(e.endMin));
            } else if (e.hasExactStart()) {
                det.append(Timetable.Session.formatHm(e.startMin)).append(" 开考（结束待定）");
            } else {
                det.append("时间待定");
            }
            if (!e.room.isEmpty()) {
                det.append(" · ").append(e.room);
            }
            if (!hideSeat && !e.seat.isEmpty()) {
                det.append(" · 座").append(e.seat);
            }
            r.detail = det.toString();
            card.rows.add(r);
        }
        return card;
    }
}
