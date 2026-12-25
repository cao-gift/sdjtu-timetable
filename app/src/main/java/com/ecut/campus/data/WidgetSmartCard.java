package com.ecut.campus.data;

import java.util.ArrayList;
import java.util.List;

/**
 * #01 桌面旗舰小组件「智能校园信息卡」纯 Java 情境决策模型（无 Android 依赖，便于 JVM 单测）。
 *
 * 自动根据当前时刻、考试、上课、课间、空闲、作业与假期状态切换主视图：
 * 正在考试 → 即将考试 → 正在上课 → 即将上课/课间 → 长时间空闲 → 今日课毕（明日首节 + 作业） → 假期/未开学。
 */
public final class WidgetSmartCard {

    public static final int STATE_EXAM_LIVE = 1;
    public static final int STATE_EXAM_SOON = 2;
    public static final int STATE_CLASS_LIVE = 3;
    public static final int STATE_CLASS_SOON = 4;
    public static final int STATE_LONG_FREE = 5;
    public static final int STATE_DAY_DONE = 6;
    public static final int STATE_TODO_FOCUS = 7;
    public static final int STATE_SEMESTER = 8;
    public static final int STATE_EMPTY = 9;

    /** 点击卡片或底部动作栏的跳转目标。 */
    public static final String TARGET_TIMETABLE = "timetable";
    public static final String TARGET_EXAMS = "exams";
    public static final String TARGET_TODOS = "todos";
    public static final String TARGET_ROOMS = "rooms";

    /** 距开考多少小时内判定为「即将考试」（默认 24 小时）。 */
    public static final long EXAM_SOON_WINDOW_MS = 24L * 60 * 60 * 1000;
    /** 距上课多少分钟内判定为「即将上课 / 课间休息」。 */
    public static final int CLASS_SOON_MIN = 60;

    private WidgetSmartCard() {}

    public static final class Snapshot {
        public int state = STATE_EMPTY;
        /** 顶栏左侧：日期 + 星期（或 EXAM / HOLIDAY 标识）。 */
        public String headerLeft = "";
        /** 顶栏右侧：第 X 周（或状态胶囊）。 */
        public String headerRight = "";
        /** 主状态角标（如 ● 正在上课 / EXAM · 即将考试 / 课间休息）。 */
        public String statusBadge = "";
        /** 主标题（课名 / 考试名 / 明日首节 / 作业标题）。 */
        public String mainTitle = "";
        /** 右侧大号等宽读数（或 Chronometer 兜底文本）。 */
        public String readout = "";
        /** 主说明行（教室 / 考场与座位 / 明日时间地点）。 */
        public String mainSub = "";
        /** 进度条 0..100，-1 表示隐藏进度条。 */
        public int progress = -1;
        /** 底部预告/附加行（下一节课 / 作业截止提醒 / 空教室入口）。 */
        public String footer = "";
        /** 是否处于「此刻 / 紧急」态（遵循 DESIGN.md：仅此刻使用朱砂）。 */
        public boolean urgent = false;
        /** 若需 Chronometer 倒计时，目标绝对时间戳（毫秒）；否则 -1。 */
        public long countdownTargetMs = -1L;
        /** 若需按当天分钟数倒计时（上课/下课），当天分钟数；否则 -1。 */
        public int countdownMin = -1;
        /** Chronometer 格式串（如 "%s" 或 "剩 %s"）。 */
        public String countdownFormat = "%s";
        /** 主区域点击跳转目标。 */
        public String primaryTarget = TARGET_TIMETABLE;
        /** 底部栏点击跳转目标。 */
        public String footerTarget = TARGET_TIMETABLE;
    }

    public static Snapshot build(int semState,
                                 String ymd,
                                 int week,
                                 String semesterStart,
                                 List<DayPlan.Item> today,
                                 List<DayPlan.Item> tomorrow,
                                 List<ExamCountdown.Entry> exams,
                                 CourseTodo todos,
                                 Holidays.BreakInfo holidayBreak,
                                 long nowMs,
                                 int nowMin,
                                 int remindLeadMin,
                                 WidgetStyle.Config cfg) {
        WidgetStyle.Config c = cfg != null ? cfg : new WidgetStyle.Config();
        Snapshot s = new Snapshot();
        String md = Dates.valid(ymd) ? formatCnDate(ymd) : "";
        String wd = Dates.valid(ymd) ? Dates.cnDay(Dates.dayOfWeek(ymd)) : "";
        s.headerLeft = md.isEmpty() ? "驴驴课表" : (md + (wd.isEmpty() ? "" : " " + wd));
        s.headerRight = semState == WidgetDay.OK && week >= 1 ? ("第" + week + "周") : "";

        // 1. 预处理考试、课程与作业上下文
        ExamCountdown.Entry liveExam = null;
        ExamCountdown.Entry soonExam = null;
        ExamCountdown.Entry todayTbdExam = null;
        int upcomingExamCount = 0;
        if (c.showExams && exams != null && !exams.isEmpty()) {
            List<ExamCountdown.Entry> sorted = ExamCountdown.sortTimeline(exams, nowMs);
            for (ExamCountdown.Entry ex : sorted) {
                if (ex == null || !ex.hasDate() || ex.endMillis <= nowMs) continue;
                upcomingExamCount++;
                if (ex.hasExactStart() && nowMs >= ex.startMillis && nowMs < ex.endMillis) {
                    if (liveExam == null) liveExam = ex;
                } else if (ex.hasExactStart() && ex.startMillis > nowMs
                        && ex.startMillis - nowMs <= EXAM_SOON_WINDOW_MS) {
                    if (soonExam == null) soonExam = ex;
                } else if (!ex.hasExactStart() && Dates.valid(ymd) && ymd.equals(ex.date)) {
                    if (todayTbdExam == null) todayTbdExam = ex;
                }
            }
            if (soonExam == null && todayTbdExam != null) {
                soonExam = todayTbdExam;
            }
        }

        DayPlan.Item liveClass = null;
        DayPlan.Item nextClass = null;
        DayPlan.Item prevFinished = null;
        if (semState == WidgetDay.OK && today != null) {
            for (DayPlan.Item it : today) {
                if (it.endMin <= nowMin) {
                    prevFinished = it;
                } else if (it.startMin <= nowMin) {
                    if (liveClass == null) liveClass = it;
                } else {
                    if (nextClass == null) nextClass = it;
                }
            }
        }

        List<CourseTodo.Item> urgentTodos = new ArrayList<>();
        int pendingTodos = 0;
        if (c.showTodos && todos != null) {
            for (CourseTodo.Item it : todos.allPending()) {
                pendingTodos++;
                int d = CourseTodo.daysUntilDue(it, nowMs);
                if (d <= 2) urgentTodos.add(it);
            }
        }
        String todoFooter = buildTodoFooter(urgentTodos, pendingTodos, nowMs);

        // 2. 最高优先：正在考试（不受课表状态阻断）
        if (liveExam != null) {
            return fillExamLive(s, liveExam, upcomingExamCount, nowMs, c);
        }

        // 3. 根据优先级策略决定「即将考试」「作业优先」「正在上课」的相对顺位
        boolean examBeforeClass = c.smartPriority != WidgetStyle.SMART_PRIO_CLASS;
        boolean todoBeforeIdle = c.smartPriority == WidgetStyle.SMART_PRIO_TODO;

        // 3a. 即将考试（24h 内；若设置为课表优先，正在上课时先展示正在上课）
        if (soonExam != null && (examBeforeClass || liveClass == null)) {
            return fillExamSoon(s, soonExam, upcomingExamCount, nowMs, todoFooter, c);
        }

        // 3b. 无课表 / 未设开学日 / 开学前 / 假期
        if (semState == WidgetDay.NO_TIMETABLE) {
            if (!urgentTodos.isEmpty()) return fillTodoFocus(s, urgentTodos, pendingTodos, nowMs);
            s.state = STATE_EMPTY;
            s.statusBadge = "TIMETABLE · 待同步";
            s.mainTitle = "还没有课表";
            s.readout = "—";
            s.mainSub = "打开驴驴课表同步教务或添加课程";
            s.footer = upcomingExamCount > 0 ? ("还有 " + upcomingExamCount + " 场考试安排") : "点击开始使用";
            return s;
        }
        if (semState == WidgetDay.NO_START) {
            s.state = STATE_EMPTY;
            s.statusBadge = "SETUP · 开学日期";
            s.mainTitle = "请设置开学日期";
            s.readout = "—";
            s.mainSub = "校准第 1 周周一后自动切换智能日程";
            s.footer = todoFooter.isEmpty() ? "点击前往课表设置" : todoFooter;
            return s;
        }
        if (semState == WidgetDay.BEFORE && Dates.valid(semesterStart) && Dates.valid(ymd)) {
            int days = (int) Math.max(1L, Dates.epochDay(semesterStart) - Dates.epochDay(ymd));
            s.state = STATE_SEMESTER;
            s.headerRight = "未开学";
            s.statusBadge = "OPENING · 假期倒计时";
            s.mainTitle = "距离新学期开学";
            s.readout = days + " 天";
            s.urgent = days <= 3;
            s.mainSub = semesterStart.replace('-', '.') + " · 第 1 周周一开学";
            s.footer = todoFooter.isEmpty() ? "新学期课表已就绪 · 点击预览" : todoFooter;
            s.footerTarget = todoFooter.isEmpty() ? TARGET_TIMETABLE : TARGET_TODOS;
            return s;
        }
        if (semState == WidgetDay.AFTER) {
            if (todoBeforeIdle && !urgentTodos.isEmpty()) {
                return fillTodoFocus(s, urgentTodos, pendingTodos, nowMs);
            }
            s.state = STATE_SEMESTER;
            s.headerRight = "假期中";
            s.statusBadge = "VACATION · 本学期已结束";
            s.mainTitle = "放假愉快";
            s.readout = "休";
            s.mainSub = "新学期同步课表后将自动切换日程";
            s.footer = todoFooter.isEmpty() ? "点击查看课表或成绩" : todoFooter;
            s.footerTarget = todoFooter.isEmpty() ? TARGET_TIMETABLE : TARGET_TODOS;
            return s;
        }
        if (holidayBreak != null && (today == null || today.isEmpty())) {
            s.state = STATE_SEMESTER;
            s.statusBadge = "HOLIDAY · " + holidayBreak.label + "假期";
            s.mainTitle = holidayBreak.label + "放假中";
            s.readout = "剩 " + holidayBreak.daysLeft + " 天";
            s.mainSub = "共 " + holidayBreak.totalDays + " 天假期 · 好好休息";
            s.footer = todoFooter.isEmpty() ? "点击查看节后课表" : todoFooter;
            s.footerTarget = todoFooter.isEmpty() ? TARGET_TIMETABLE : TARGET_TODOS;
            return s;
        }

        // 4. 正在上课
        if (liveClass != null) {
            s.state = STATE_CLASS_LIVE;
            s.urgent = true;
            s.statusBadge = "● 正在上课";
            s.mainTitle = formatCourseTitle(liveClass, c);
            int rem = Math.max(1, liveClass.endMin - nowMin);
            s.readout = rem + "分";
            s.countdownMin = liveClass.endMin;
            s.countdownFormat = "%s";
            int dur = Math.max(1, liveClass.endMin - liveClass.startMin);
            int elapsed = Math.max(0, Math.min(dur, nowMin - liveClass.startMin));
            s.progress = Math.round(elapsed * 100f / dur);
            s.mainSub = buildClassSub(liveClass, c, Timetable.Session.formatHm(liveClass.endMin) + " 下课");
            if (nextClass != null) {
                String chg = WidgetStyle.roomChangeHint(liveClass.location, nextClass.location);
                s.footer = "下一节 " + Timetable.Session.formatHm(nextClass.startMin) + " · " + nextClass.name
                        + (chg.isEmpty() ? "" : "（" + chg + "）");
                s.footerTarget = TARGET_TIMETABLE;
            } else if (!todoFooter.isEmpty()) {
                s.footer = todoFooter;
                s.footerTarget = TARGET_TODOS;
            } else {
                s.footer = "本节结束后今日无课";
                s.footerTarget = TARGET_TIMETABLE;
            }
            return s;
        }

        // 5. 即将上课 / 课间休息（≤ 60 分钟）
        if (nextClass != null && nextClass.startMin - nowMin <= CLASS_SOON_MIN) {
            int diff = Math.max(1, nextClass.startMin - nowMin);
            String chg = prevFinished != null
                    ? WidgetStyle.roomChangeHint(prevFinished.location, nextClass.location) : "";
            boolean isBreak = prevFinished != null && (nowMin - prevFinished.endMin) <= 35;
            s.state = STATE_CLASS_SOON;
            s.urgent = diff <= Math.max(10, remindLeadMin);
            s.statusBadge = isBreak ? "● 课间休息" : "NEXT · 即将上课";
            s.mainTitle = formatCourseTitle(nextClass, c);
            s.readout = diff + "分";
            s.countdownMin = nextClass.startMin;
            s.countdownFormat = "%s";
            String depart = buildDepartHint(nextClass.startMin, nowMin, remindLeadMin);
            StringBuilder sub = new StringBuilder();
            if (c.showRoom && !nextClass.location.isEmpty()) sub.append(nextClass.location);
            if (!chg.isEmpty()) {
                if (sub.length() > 0) sub.append(" · ");
                sub.append(chg);
            }
            if (!depart.isEmpty()) {
                if (sub.length() > 0) sub.append(" · ");
                sub.append(depart);
            }
            if (sub.length() == 0) {
                sub.append(Timetable.Session.formatHm(nextClass.startMin)).append(" 上课");
            }
            s.mainSub = sub.toString();
            s.footer = !todoFooter.isEmpty() ? todoFooter
                    : (Timetable.Session.formatHm(nextClass.startMin) + "–" + Timetable.Session.formatHm(nextClass.endMin));
            s.footerTarget = !todoFooter.isEmpty() ? TARGET_TODOS : TARGET_TIMETABLE;
            return s;
        }

        // 6. 作业优先模式且有紧急作业
        if (todoBeforeIdle && !urgentTodos.isEmpty()) {
            return fillTodoFocus(s, urgentTodos, pendingTodos, nowMs);
        }

        // 7. 长时间空闲（今天后面还有课，但超过 60 分钟）
        if (nextClass != null) {
            int gap = Math.max(1, nextClass.startMin - nowMin);
            s.state = STATE_LONG_FREE;
            s.statusBadge = "FREE · 空闲时段";
            s.mainTitle = "空闲 " + formatDuration(gap);
            s.readout = Timetable.Session.formatHm(nextClass.startMin);
            s.mainSub = "下一节 " + nextClass.name
                    + (c.showRoom && !nextClass.location.isEmpty() ? " · " + nextClass.location : "");
            s.footer = !todoFooter.isEmpty() ? todoFooter : "查此刻空教室去自习 ›";
            s.footerTarget = !todoFooter.isEmpty() ? TARGET_TODOS : TARGET_ROOMS;
            return s;
        }

        // 8. 今日课程已结束 / 今日无课
        s.state = STATE_DAY_DONE;
        boolean hadToday = today != null && !today.isEmpty();
        s.statusBadge = hadToday ? "DONE · 今日课程已结束" : "FREE · 今日无课";
        if (tomorrow != null && !tomorrow.isEmpty()) {
            DayPlan.Item first = tomorrow.get(0);
            s.mainTitle = "明天 " + first.name;
            s.readout = Timetable.Session.formatHm(first.startMin);
            StringBuilder sub = new StringBuilder();
            if (first.startMin <= 510) sub.append("早八 · ");
            sub.append(Timetable.Session.formatHm(first.startMin))
                    .append("–").append(Timetable.Session.formatHm(first.endMin));
            if (c.showRoom && !first.location.isEmpty()) sub.append(" · ").append(first.location);
            s.mainSub = sub.toString();
        } else if (!urgentTodos.isEmpty()) {
            return fillTodoFocus(s, urgentTodos, pendingTodos, nowMs);
        } else {
            s.mainTitle = "明天也没课";
            s.readout = "✓";
            s.mainSub = hadToday ? "今天共 " + today.size() + " 门课已全部上完" : "好好休息，享受自由时间";
        }
        if (!todoFooter.isEmpty()) {
            s.footer = todoFooter;
            s.footerTarget = TARGET_TODOS;
        } else if (upcomingExamCount > 0) {
            s.footer = "近期还有 " + upcomingExamCount + " 场考试 · 点击查看";
            s.footerTarget = TARGET_EXAMS;
        } else if (tomorrow != null && tomorrow.size() > 1) {
            s.footer = "明天共 " + tomorrow.size() + " 门课 · 点击看明日课表";
            s.footerTarget = TARGET_TIMETABLE;
        } else {
            s.footer = "点击查看完整课表";
            s.footerTarget = TARGET_TIMETABLE;
        }
        return s;
    }

    private static Snapshot fillExamLive(Snapshot s, ExamCountdown.Entry ex, int totalUpcoming,
                                         long nowMs, WidgetStyle.Config c) {
        s.state = STATE_EXAM_LIVE;
        s.urgent = true;
        s.headerRight = "EXAM";
        s.mainTitle = ex.name;
        s.mainSub = formatExamLoc(ex, c.hideSeat, c.showRoom);
        if (ex.endEstimated || !ex.hasClock()) {
            // 仅有开考时刻、结束时间为推算参考时，禁止用估算结束时间做精确倒计时或进度条（#151）
            s.statusBadge = "● 已开考";
            s.readout = "已开考";
            s.countdownTargetMs = -1L;
            s.progress = -1;
            s.footer = ex.hasExactStart()
                    ? (Timetable.Session.formatHm(ex.startMin) + " 开考 · 结束时间待定")
                    : "已开考 · 结束时间待定";
        } else {
            s.statusBadge = "● 正在考试";
            long remMin = Math.max(1L, (ex.endMillis - nowMs + 59_999L) / 60_000L);
            s.readout = remMin + "分";
            s.countdownTargetMs = ex.endMillis;
            s.countdownFormat = "剩 %s";
            if (ex.endMillis > ex.startMillis) {
                s.progress = (int) Math.max(0, Math.min(100,
                        Math.round((nowMs - ex.startMillis) * 100.0 / (ex.endMillis - ex.startMillis))));
            }
            s.footer = totalUpcoming > 1 ? ("本学期还剩 " + totalUpcoming + " 场考试") : "沉着作答 · 考试顺利";
        }
        s.primaryTarget = TARGET_EXAMS;
        s.footerTarget = TARGET_EXAMS;
        return s;
    }

    private static Snapshot fillExamSoon(Snapshot s, ExamCountdown.Entry ex, int totalUpcoming,
                                         long nowMs, String todoFooter, WidgetStyle.Config c) {
        s.state = STATE_EXAM_SOON;
        s.urgent = true;
        s.headerRight = "EXAM";
        s.mainTitle = ex.name;
        s.mainSub = formatExamLoc(ex, c.hideSeat, c.showRoom);
        if (!ex.hasExactStart()) {
            s.statusBadge = "EXAM · 今日考试";
            s.readout = "时间待定";
            s.countdownTargetMs = -1L;
            s.footer = (ex.hasDate() ? Dates.md(ex.date) + " · " : "") + "考试时间待定";
        } else {
            s.statusBadge = "EXAM · 即将考试";
            String cd = ExamCountdown.countdownLabel(ex, nowMs);
            s.readout = cd.startsWith("剩 ") ? cd.substring(2) : cd;
            if (ex.startMillis - nowMs <= 3L * ExamCountdown.ONE_HOUR_MS) {
                s.countdownTargetMs = ex.startMillis;
                s.countdownFormat = "%s";
            }
            String timeStr = ex.hasClock()
                    ? (Timetable.Session.formatHm(ex.startMin) + "–" + Timetable.Session.formatHm(ex.endMin))
                    : (Timetable.Session.formatHm(ex.startMin) + " 开考 · 结束时间待定");
            s.footer = !timeStr.isEmpty() ? timeStr
                    : (!todoFooter.isEmpty() ? todoFooter : ("共 " + totalUpcoming + " 场待考"));
        }
        s.primaryTarget = TARGET_EXAMS;
        s.footerTarget = TARGET_EXAMS;
        return s;
    }

    private static Snapshot fillTodoFocus(Snapshot s, List<CourseTodo.Item> urgentTodos,
                                          int totalPending, long nowMs) {
        CourseTodo.Item first = urgentTodos.get(0);
        int days = CourseTodo.daysUntilDue(first, nowMs);
        s.state = STATE_TODO_FOCUS;
        s.urgent = days <= 0;
        s.statusBadge = days < 0 ? "● 作业已逾期" : (days == 0 ? "● 今日作业截止" : "TODO · 作业临近");
        s.mainTitle = first.title;
        s.readout = CourseTodo.dueLabel(first, nowMs);
        s.mainSub = first.courseName.isEmpty() ? ("共 " + totalPending + " 项待办未完成")
                : (first.courseName + " · 共 " + totalPending + " 项未完成");
        s.footer = urgentTodos.size() > 1
                ? ("⚑ 还有 " + (urgentTodos.size() - 1) + " 项临近截止 · 点击查看")
                : "点击进入作业待办清单";
        s.primaryTarget = TARGET_TODOS;
        s.footerTarget = TARGET_TODOS;
        return s;
    }

    private static String formatCourseTitle(DayPlan.Item it, WidgetStyle.Config c) {
        if (c.showCourseCode && it.courseCode != null && !it.courseCode.isEmpty()) {
            return it.name + " [" + it.courseCode + "]";
        }
        return it.name;
    }

    private static String buildClassSub(DayPlan.Item it, WidgetStyle.Config c, String fallback) {
        StringBuilder sb = new StringBuilder();
        if (c.showRoom && it.location != null && !it.location.isEmpty()) sb.append(it.location);
        if (c.showTeacher && it.teacher != null && !it.teacher.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(it.teacher);
        }
        if (fallback != null && !fallback.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(fallback);
        }
        return sb.toString();
    }

    private static String formatExamLoc(ExamCountdown.Entry ex, boolean hideSeat, boolean showRoom) {
        StringBuilder sb = new StringBuilder();
        if (showRoom && ex.room != null && !ex.room.isEmpty()) sb.append(ex.room);
        if (!hideSeat && ex.seat != null && !ex.seat.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(ex.seat).append("号座");
        }
        if (sb.length() == 0) {
            return showRoom ? (ex.timeRaw.isEmpty() ? "考场待公布" : ex.timeRaw) : "已隐藏教室";
        }
        return sb.toString();
    }

    public static String buildDepartHint(int startMin, int nowMin, int leadMin) {
        int lead = Math.max(5, Math.min(30, leadMin <= 0 ? 10 : leadMin));
        int diff = startMin - nowMin;
        if (diff <= 0 || diff > CLASS_SOON_MIN) return "";
        if (diff <= lead) return "该出发了";
        int departAt = startMin - lead;
        return "建议 " + Timetable.Session.formatHm(departAt) + " 出发";
    }

    private static String buildTodoFooter(List<CourseTodo.Item> urgent, int totalPending, long nowMs) {
        if (!urgent.isEmpty()) {
            if (urgent.size() == 1) {
                CourseTodo.Item it = urgent.get(0);
                return "⚑ " + it.title + "（" + CourseTodo.dueLabel(it, nowMs) + "）";
            }
            return "⚑ 还有 " + urgent.size() + " 项作业即将截止";
        }
        if (totalPending > 0) {
            return "待办作业 " + totalPending + " 项";
        }
        return "";
    }

    public static String formatDuration(int minutes) {
        int m = Math.max(0, minutes);
        int h = m / 60;
        int rem = m % 60;
        if (h <= 0) return rem + " 分钟";
        if (rem == 0) return h + " 小时";
        return h + "h" + rem + "m";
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
