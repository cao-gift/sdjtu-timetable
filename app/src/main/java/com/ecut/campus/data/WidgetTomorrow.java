package com.ecut.campus.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * #04 桌面小组件「明日课表」纯 Java 数据模型（无 Android 依赖，便于 JVM 单测）。
 *
 * - 优先展示明日考试（时间 + 考场/座位），随后按时间排布明日课程；
 * - 自动检测早八（首节 ≤ 08:30）、跨教学楼提醒、首末节时间与总门数；
 * - 明日无课时展示休息提示并保留临近作业提示。
 */
public final class WidgetTomorrow {

    /** 08:30 = 510 分钟，早于等于此时间提示「早八」。 */
    public static final int EARLY_EIGHT_MIN = 8 * 60 + 30;

    private WidgetTomorrow() {}

    public static final class Row {
        public String name = "";
        public String timeText = "";
        public String subText = "";
        public String tag = "";
        public int colorIndex = 0;
        public boolean isExam = false;
        public int startMin = 0;
        public int endMin = 0;
    }

    public static final class Card {
        public String headerLeft = "明天";
        public String headerRight = "";
        /** 智能醒目标签（如 "早八" / "有考试" / "需跨楼"），空串表示隐藏。 */
        public String alertTag = "";
        public boolean alertUrgent = false;
        public String footer = "";
        public String emptyNote = "";
        public boolean hasEarlyEight = false;
        public boolean hasExam = false;
        public boolean crossBuilding = false;
        public int courseCount = 0;
        public int examCount = 0;
        public int more = 0;
        public final List<Row> rows = new ArrayList<>();
    }

    public static Card build(int semState,
                             String tomorrowYmd,
                             int tomorrowWeek,
                             List<DayPlan.Item> tomorrowCourses,
                             List<ExamCountdown.Entry> allExams,
                             String todoHint,
                             int cap,
                             WidgetStyle.Config cfg) {
        WidgetStyle.Config c = cfg != null ? cfg : new WidgetStyle.Config();
        Card card = new Card();
        String wd = Dates.valid(tomorrowYmd) ? Dates.cnDay(Dates.dayOfWeek(tomorrowYmd)) : "";
        String md = Dates.valid(tomorrowYmd) ? formatCnDate(tomorrowYmd) : "";
        card.headerLeft = "明天" + (md.isEmpty() ? "" : " · " + md);
        card.headerRight = wd + (semState == WidgetDay.OK && tomorrowWeek >= 1 ? (" · 第" + tomorrowWeek + "周") : "");

        // 独立收集明日考试（即使没有课表或未设开学日期，也必须展示已同步的明日考试 #152）
        List<Row> combined = new ArrayList<>();
        Set<String> buildings = new HashSet<>();
        int earliest = Integer.MAX_VALUE;
        int latestConfirmed = -1;

        if (c.showExams && allExams != null && Dates.valid(tomorrowYmd)) {
            for (ExamCountdown.Entry ex : allExams) {
                if (ex == null || !tomorrowYmd.equals(ex.date)) continue;
                Row r = new Row();
                r.isExam = true;
                r.name = ex.name;
                r.tag = "考试";
                // 仅在存在确切开始/结束时刻时写入，禁止捏造 00:00 或 09:00–09:00 零分钟考试（#151）
                r.startMin = ex.hasExactStart() ? ex.startMin : Integer.MAX_VALUE;
                r.endMin = ex.hasClock() ? ex.endMin : -1;
                r.timeText = ex.hasExactStart() ? Timetable.Session.formatHm(ex.startMin) : "待定";
                StringBuilder sub = new StringBuilder();
                if (ex.hasClock()) {
                    sub.append(Timetable.Session.formatHm(ex.startMin)).append("–")
                            .append(Timetable.Session.formatHm(ex.endMin));
                } else if (ex.hasExactStart()) {
                    sub.append(Timetable.Session.formatHm(ex.startMin)).append(" 开考 · 结束待定");
                } else {
                    sub.append("时间待定");
                }
                if (c.showRoom && ex.room != null && !ex.room.isEmpty()) {
                    if (sub.length() > 0) sub.append(" · ");
                    sub.append(ex.room);
                    String b = WidgetStyle.buildingOf(ex.room);
                    if (!b.isEmpty()) buildings.add(b);
                }
                if (!c.hideSeat && ex.seat != null && !ex.seat.isEmpty()) {
                    if (sub.length() > 0) sub.append(" · ");
                    sub.append("座").append(ex.seat);
                }
                r.subText = sub.toString();
                combined.add(r);
                card.examCount++;
                if (ex.hasExactStart()) {
                    earliest = Math.min(earliest, ex.startMin);
                }
                if (ex.hasClock()) {
                    latestConfirmed = Math.max(latestConfirmed, ex.endMin);
                }
            }
        }

        if (combined.isEmpty()) {
            if (semState == WidgetDay.NO_TIMETABLE) {
                card.emptyNote = "还没有课表，打开驴驴课表同步即可查看明日安排";
                card.footer = "点击打开课表";
                return card;
            }
            if (semState == WidgetDay.NO_START) {
                card.emptyNote = "设置开学日期后即可自动预览明日课表";
                card.footer = "点击校准开学日期";
                return card;
            }
        }

        // 收集明日课程
        if (semState == WidgetDay.OK && tomorrowCourses != null) {
            String prevLoc = "";
            for (DayPlan.Item it : tomorrowCourses) {
                Row r = new Row();
                r.isExam = false;
                r.name = (c.showCourseCode && it.courseCode != null && !it.courseCode.isEmpty())
                        ? (it.name + " [" + it.courseCode + "]") : it.name;
                r.colorIndex = it.colorIndex;
                r.startMin = it.startMin;
                r.endMin = it.endMin;
                r.timeText = Timetable.Session.formatHm(it.startMin);
                StringBuilder sub = new StringBuilder();
                if (c.showRoom && it.location != null && !it.location.isEmpty()) {
                    sub.append(it.location);
                    String b = WidgetStyle.buildingOf(it.location);
                    if (!b.isEmpty()) buildings.add(b);
                }
                if (c.showTeacher && it.teacher != null && !it.teacher.isEmpty()) {
                    if (sub.length() > 0) sub.append(" · ");
                    sub.append(it.teacher);
                }
                if (sub.length() == 0) {
                    sub.append(Timetable.Session.formatHm(it.startMin))
                            .append("–").append(Timetable.Session.formatHm(it.endMin));
                }
                r.subText = sub.toString();
                String chg = WidgetStyle.roomChangeHint(prevLoc, it.location);
                if (!it.tag.isEmpty()) {
                    r.tag = it.tag;
                } else if ("需换楼".equals(chg)) {
                    r.tag = "换楼";
                }
                prevLoc = it.location == null ? "" : it.location;
                combined.add(r);
                card.courseCount++;
                earliest = Math.min(earliest, it.startMin);
                latestConfirmed = Math.max(latestConfirmed, it.endMin);
            }
        }

        // 考试优先排前，其次按开始时间
        Collections.sort(combined, (a, b) -> {
            if (a.isExam != b.isExam) return a.isExam ? -1 : 1;
            if (a.startMin != b.startMin) return Integer.compare(a.startMin, b.startMin);
            return a.name.compareTo(b.name);
        });

        card.hasExam = card.examCount > 0;
        card.hasEarlyEight = earliest <= EARLY_EIGHT_MIN && earliest < Integer.MAX_VALUE;
        card.crossBuilding = buildings.size() >= 2;

        if (card.hasExam) {
            card.alertTag = "明日考试";
            card.alertUrgent = true;
        } else if (card.hasEarlyEight) {
            card.alertTag = "早八提醒";
            card.alertUrgent = true;
        } else if (card.crossBuilding) {
            card.alertTag = "需跨楼";
            card.alertUrgent = false;
        }

        if (combined.isEmpty()) {
            String safeTodo = todoHint == null ? "" : todoHint.trim();
            card.emptyNote = semState == WidgetDay.BEFORE ? "尚未开学，好好享受假期"
                    : (semState == WidgetDay.AFTER ? "本学期课程已结束，假期愉快"
                    : "明天没有课，可以睡个懒觉");
            card.footer = safeTodo.isEmpty() ? "明天全天空闲" : safeTodo;
            return card;
        }

        int limit = Math.max(1, cap);
        int shown = Math.min(limit, combined.size());
        card.more = combined.size() - shown;
        for (int i = 0; i < shown; i++) {
            card.rows.add(combined.get(i));
        }

        StringBuilder foot = new StringBuilder();
        if (card.examCount > 0 && card.courseCount > 0) {
            foot.append(card.examCount).append("场考试 · ").append(card.courseCount).append("门课");
        } else if (card.examCount > 0) {
            foot.append("共 ").append(card.examCount).append(" 场考试");
        } else {
            foot.append("共 ").append(card.courseCount).append(" 门课");
        }
        if (earliest < Integer.MAX_VALUE && latestConfirmed > earliest) {
            foot.append(" · ").append(Timetable.Session.formatHm(earliest))
                    .append("–").append(Timetable.Session.formatHm(latestConfirmed));
        } else if (earliest < Integer.MAX_VALUE) {
            foot.append(" · ").append(Timetable.Session.formatHm(earliest)).append(" 开考（结束待定）");
        }
        if (card.crossBuilding && !card.alertTag.equals("需跨楼")) {
            foot.append(" · 跨楼");
        }
        if (card.more > 0) {
            foot.append(" · +").append(card.more);
        }
        card.footer = foot.toString();
        return card;
    }

    private static String formatCnDate(String ymd) {
        String[] p = ymd.split("-");
        if (p.length != 3) return ymd;
        try {
            return Integer.parseInt(p[1]) + "月" + Integer.parseInt(p[2]) + "日";
        } catch (NumberFormatException e) {
            return ymd;
        }
    }
}
