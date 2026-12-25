package com.ecut.campus.data;

import java.util.ArrayList;
import java.util.List;

/**
 * #09 桌面小组件「课程时间轴」（4×4）纯 Java 数据模型（无 Android 依赖，便于 JVM 单测）。
 *
 * - 过去的课程自动淡化（STATUS_PAST）；
 * - 当前课程突出显示并带实时进度百分比（STATUS_LIVE）；
 * - 即将开始（≤ 60 分钟）显示倒计时（STATUS_SOON）；
 * - 课程之间自动插入休息/午休时段（STATUS_BREAK）；
 * - 当日考试采用独立样式融入时间轴。
 */
public final class WidgetTimeline {

    public static final int STATUS_PAST = 0;
    public static final int STATUS_LIVE = 1;
    public static final int STATUS_SOON = 2;
    public static final int STATUS_UPCOMING = 3;
    public static final int STATUS_BREAK = 4;

    /** 课间间隔 ≥ 25 分钟时在时间轴中展示休息条。 */
    public static final int MIN_BREAK_DISPLAY_MIN = 25;

    private WidgetTimeline() {}

    public static final class Node {
        public String timeText = "";
        public String title = "";
        public String subText = "";
        public String rightBadge = "";
        public int status = STATUS_UPCOMING;
        /** 进行中进度 0..100，非进行中为 -1。 */
        public int progress = -1;
        public boolean isExam = false;
        public int startMin = 0;
        public int endMin = 0;
    }

    public static final class Card {
        public String headerLeft = "";
        public String headerRight = "";
        public String emptyNote = "";
        public final List<Node> nodes = new ArrayList<>();
    }

    public static Card build(int semState,
                             String todayYmd,
                             int week,
                             List<DayPlan.Item> todayCourses,
                             List<ExamCountdown.Entry> allExams,
                             int nowMin,
                             WidgetStyle.Config cfg) {
        WidgetStyle.Config c = cfg != null ? cfg : new WidgetStyle.Config();
        Card card = new Card();
        String md = Dates.valid(todayYmd) ? formatCnDate(todayYmd) : "今日时间轴";
        String wd = Dates.valid(todayYmd) ? Dates.cnDay(Dates.dayOfWeek(todayYmd)) : "";
        card.headerLeft = md;
        card.headerRight = wd + (semState == WidgetDay.OK && week >= 1 ? (" · 第" + week + "周") : "");

        // 分别收集今日课程（仅正常学期状态）与今日考试（无课表/未设开学日时仍独立展示已同步考试 #152）
        List<Node> timed = new ArrayList<>();
        List<Node> tbdExams = new ArrayList<>();
        if (semState == WidgetDay.OK && todayCourses != null) {
            for (DayPlan.Item it : todayCourses) {
                Node n = new Node();
                n.isExam = false;
                n.startMin = it.startMin;
                n.endMin = it.endMin;
                n.timeText = Timetable.Session.formatHm(it.startMin);
                n.title = (c.showCourseCode && it.courseCode != null && !it.courseCode.isEmpty())
                        ? (it.name + " [" + it.courseCode + "]") : it.name;
                n.subText = buildCourseSub(it, nowMin, c);
                classifyNode(n, nowMin);
                timed.add(n);
            }
        }
        if (c.showExams && allExams != null && Dates.valid(todayYmd)) {
            for (ExamCountdown.Entry ex : allExams) {
                if (ex == null || !todayYmd.equals(ex.date)) continue;
                Node n = new Node();
                n.isExam = true;
                n.title = ex.name;
                StringBuilder sb = new StringBuilder("考试");
                if (c.showRoom && !ex.room.isEmpty()) sb.append(" · ").append(ex.room);
                if (!c.hideSeat && !ex.seat.isEmpty()) sb.append(" · 座").append(ex.seat);
                n.subText = sb.toString();

                if (!ex.hasExactStart()) {
                    // 时间待定考试绝不捏造 08:00–10:00 区间，也不参与任何空闲/午休时长计算（#151）
                    n.startMin = -1;
                    n.endMin = -1;
                    n.timeText = "待定";
                    n.status = STATUS_UPCOMING;
                    n.rightBadge = "时间待定";
                    n.progress = -1;
                    tbdExams.add(n);
                } else if (ex.endEstimated || !ex.hasClock()) {
                    // 仅开始时间明确、结束时间待定：不估算 2 小时进度，不据此推算后续午休（#151）
                    n.startMin = ex.startMin;
                    n.endMin = -1;
                    n.timeText = Timetable.Session.formatHm(ex.startMin);
                    n.progress = -1;
                    if (nowMin < ex.startMin) {
                        int diff = ex.startMin - nowMin;
                        n.status = diff <= 60 ? STATUS_SOON : STATUS_UPCOMING;
                        n.rightBadge = diff <= 60 ? (diff + "分后") : "结束待定";
                    } else {
                        n.status = STATUS_LIVE;
                        n.rightBadge = "已开考 · 结束待定";
                    }
                    timed.add(n);
                } else {
                    n.startMin = ex.startMin;
                    n.endMin = ex.endMin;
                    n.timeText = Timetable.Session.formatHm(ex.startMin);
                    classifyNode(n, nowMin);
                    timed.add(n);
                }
            }
        }

        if (timed.isEmpty() && tbdExams.isEmpty()) {
            if (semState == WidgetDay.NO_TIMETABLE) {
                card.emptyNote = "还没有课表 · 打开驴驴课表同步";
            } else if (semState == WidgetDay.NO_START) {
                card.emptyNote = "设置开学日期后即可展示今日课程时间轴";
            } else if (semState == WidgetDay.BEFORE) {
                card.emptyNote = "尚未开学 · 享受假期时光";
            } else if (semState == WidgetDay.AFTER) {
                card.emptyNote = "本学期课程已全部结束";
            } else {
                card.emptyNote = "今天没有课程与考试安排 · 自由支配一整天";
            }
            return card;
        }

        // 待定时间考试单独置顶，不插入虚拟午休/空闲条（#151）
        tbdExams.sort((a, b) -> a.title.compareTo(b.title));
        card.nodes.addAll(tbdExams);

        if (timed.isEmpty()) {
            return card;
        }

        timed.sort((a, b) -> {
            if (a.startMin != b.startMin) return Integer.compare(a.startMin, b.startMin);
            if (a.isExam != b.isExam) return a.isExam ? -1 : 1;
            return a.title.compareTo(b.title);
        });

        // 先按已确定结束时刻的最大值合并重叠/嵌套区间，再计算真实空闲时段（#135 & #151）
        Node first = timed.get(0);
        int maxEnd = first.endMin > first.startMin ? first.endMin : -1;
        String maxEndSub = first.subText;
        card.nodes.add(first);
        for (int i = 1; i < timed.size(); i++) {
            Node cur = timed.get(i);
            if (maxEnd > 0) {
                int gap = cur.startMin - maxEnd;
                if (gap >= MIN_BREAK_DISPLAY_MIN) {
                    Node brk = new Node();
                    brk.status = STATUS_BREAK;
                    brk.startMin = maxEnd;
                    brk.endMin = cur.startMin;
                    brk.timeText = Timetable.Session.formatHm(maxEnd);
                    boolean isNoon = maxEnd <= 13 * 60 && cur.startMin >= 12 * 60 + 30 && gap >= 60;
                    brk.title = (isNoon ? "午休 " : "空闲 ") + WidgetSmartCard.formatDuration(gap);
                    String chg = WidgetStyle.roomChangeHint(extractRoom(maxEndSub), extractRoom(cur.subText));
                    brk.subText = chg.isEmpty() ? "" : ("下节" + chg);
                    card.nodes.add(brk);
                }
            }
            card.nodes.add(cur);
            if (cur.endMin <= cur.startMin) {
                // 遇到结束时间待定的考试：后续空闲起点不再确定，不捏造确定性休息条
                maxEnd = -1;
            } else if (cur.endMin > maxEnd) {
                maxEnd = cur.endMin;
                maxEndSub = cur.subText;
            }
        }
        return card;
    }

    private static void classifyNode(Node n, int nowMin) {
        if (n.endMin <= nowMin) {
            n.status = STATUS_PAST;
            n.rightBadge = "已结束";
        } else if (n.startMin <= nowMin) {
            n.status = STATUS_LIVE;
            int dur = Math.max(1, n.endMin - n.startMin);
            int elapsed = Math.max(0, Math.min(dur, nowMin - n.startMin));
            n.progress = Math.round(elapsed * 100f / dur);
            n.rightBadge = n.progress + "%";
        } else if (n.startMin - nowMin <= 60) {
            n.status = STATUS_SOON;
            n.rightBadge = (n.startMin - nowMin) + "分后";
        } else {
            n.status = STATUS_UPCOMING;
            n.rightBadge = Timetable.Session.formatHm(n.endMin) + "止";
        }
    }

    private static String buildCourseSub(DayPlan.Item it, int nowMin, WidgetStyle.Config c) {
        if (it.endMin <= nowMin) {
            return c.showRoom && !it.location.isEmpty() ? (it.location + " · 已结束") : "已结束";
        }
        StringBuilder sb = new StringBuilder();
        if (c.showRoom && it.location != null && !it.location.isEmpty()) sb.append(it.location);
        if (c.showTeacher && it.teacher != null && !it.teacher.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(it.teacher);
        }
        if (it.startMin <= nowMin) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("正在上课");
        }
        if (sb.length() == 0) {
            sb.append(Timetable.Session.formatHm(it.startMin)).append("–")
                    .append(Timetable.Session.formatHm(it.endMin));
        }
        return sb.toString();
    }

    private static String extractRoom(String sub) {
        if (sub == null) return "";
        int p = sub.indexOf(" · ");
        return p > 0 ? sub.substring(0, p).trim() : sub.trim();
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
