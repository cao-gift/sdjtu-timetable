package com.ecut.campus.data;

import java.util.ArrayList;
import java.util.List;

/**
 * 桌面小组件「今日课程」要显示什么：标题、日期行、一排课程条（正在上 / 快上课的带倒计时）、兜底一句话。
 * 同一个小组件拉成 2×2 时按 {@link #NARROW} 收紧。
 * 纯 Java，不碰 Android，方便单测。读课表、画界面由 ClassWidget 负责。
 */
public final class WidgetDay {

    private WidgetDay() {}

    /** 课表状态 */
    public static final int OK = 0, NO_TIMETABLE = 1, NO_START = 2, BEFORE = 3, AFTER = 4;

    public static final class Chip {
        public String name = "";
        /** 「10:00 - 11:40  3-518」（没教室就只有时间） */
        public String line = "";
        /** 右上角小字：「进行中」「明天」「+2」「考试」「2待办」或空 */
        public String tag = "";
        public boolean ongoing;
        public boolean isExam;
        public int todoCount;
        public boolean todoUrgent;
        public int colorIndex;
        /** 雨级：0=不下雨，1=小雨，2=中雨，3=大雨 */
        public int rainLevel;
        /** 倒计时：无 / 「还剩 mm:ss」（正在上，到下课）/ 「mm:ss 后上课」（下一门，开始前 60 分钟内） */
        public static final int CD_NONE = 0, CD_LEFT = 1, CD_SOON = 2;
        public int cdKind = CD_NONE;
        /** 倒计时到今天第几分钟（下课或上课）；没有为 -1 */
        public int cdMin = -1;
    }

    public static final class Card {
        public String title = "";
        /** 标题里要标朱砂色的那段 [numStart, numEnd)；没有为 -1 */
        public int numStart = -1, numEnd = -1;
        public String sub = "";
        public final List<Chip> chips = new ArrayList<>();
        /** 没有课程条时的一句话；有课程条时为空 */
        public String note = "";
        /** 放不下、没显示出来的课数 */
        public int more;
        /** 当前视角是否为手动切换的「明天」模式。 */
        public boolean viewingTomorrow;
    }

    /** 今天还没下课的课（正在上 + 还没开始），保持原顺序。 */
    public static List<DayPlan.Item> remaining(List<DayPlan.Item> items, int nowMin) {
        List<DayPlan.Item> out = new ArrayList<>();
        if (items == null) return out;
        for (DayPlan.Item it : items) if (it.endMin > nowMin) out.add(it);
        return out;
    }

    /** 下一个要刷新的时刻（今天的分钟数）：最近的上课或下课；今天没有了返回 -1。 */
    public static int nextBoundary(List<DayPlan.Item> items, int nowMin) {
        int best = -1;
        if (items == null) return best;
        for (DayPlan.Item it : items) {
            if (it.startMin > nowMin && (best < 0 || it.startMin < best)) best = it.startMin;
            if (it.endMin > nowMin && (best < 0 || it.endMin < best)) best = it.endMin;
        }
        return best;
    }

    /** 「10.27」 */
    public static String dot(String ymd) {
        String[] p = ymd == null ? new String[0] : ymd.split("-");
        if (p.length != 3) return ymd == null ? "" : ymd;
        try {
            return Integer.parseInt(p[1]) + "." + p[2];
        } catch (NumberFormatException e) {
            return ymd;
        }
    }

    /** 「10:00 - 11:40  3-518」 */
    public static String line(DayPlan.Item it) {
        String t = Timetable.Session.formatHm(it.startMin) + " - " + Timetable.Session.formatHm(it.endMin);
        return it.location == null || it.location.isEmpty() ? t : t + "  " + it.location;
    }

    /**
     * @param state     OK / NO_TIMETABLE / NO_START / BEFORE / AFTER
     * @param ymd       今天 yyyy-MM-dd
     * @param week      今天是第几周（state=OK 时 ≥1）
     * @param start     第 1 周周一（BEFORE 时用来说哪天开学）
     * @param today     今天全部的课（DayPlan.of），按开始时间排好
     * @param tomorrow  明天全部的课
     * @param nowMin    现在是今天第几分钟
     * @param cap       最多显示几条（≥1）
     */
    public static Card build(int state, String ymd, int week, String start,
                             List<DayPlan.Item> today, List<DayPlan.Item> tomorrow, int nowMin, int cap) {
        return build(state, ymd, week, start, today, tomorrow, nowMin, cap, WIDE);
    }

    /** @param level {@link #WIDE} / {@link #MID} / {@link #NARROW}，其余参数同上 */
    public static Card build(int state, String ymd, int week, String start,
                             List<DayPlan.Item> today, List<DayPlan.Item> tomorrow, int nowMin, int cap, int level) {
        return buildInternal(state, ymd, week, start, today, tomorrow, nowMin, cap, level, null, "", false);
    }

    /**
     * 完整上下文版（供桌面小组件使用）：
     * 开学前自动显示「距开学 N 天」，法定假期/学期结束后显示假期倒计时，临近作业截止时附带提醒。
     */
    public static Card buildWithContext(int state, String ymd, int week, String start,
                                        List<DayPlan.Item> today, List<DayPlan.Item> tomorrow,
                                        int nowMin, int cap, int level,
                                        Holidays.BreakInfo holidayBreak, String todoHint) {
        return buildInternal(state, ymd, week, start, today, tomorrow, nowMin, cap, level,
                holidayBreak, todoHint == null ? "" : todoHint.trim(), true);
    }

    /**
     * 升级版「今日课程」构建器：
     * 支持手动切换今天/明天（dayOffset=0/1）、课程待办角标、当日考试融合、连续课程换教室/跨楼提示与显示开关。
     */
    public static Card buildEnhanced(int state, String todayYmd, int todayWeek, String start,
                                     List<DayPlan.Item> today, List<DayPlan.Item> tomorrow,
                                     int nowMin, int cap, int level,
                                     Holidays.BreakInfo holidayBreak, String todoHint,
                                     int dayOffset,
                                     List<ExamCountdown.Entry> allExams,
                                     java.util.Map<String, Integer> pendingTodosByCourse,
                                     java.util.Set<String> urgentTodoCourses,
                                     WidgetStyle.Config cfg) {
        WidgetStyle.Config style = cfg != null ? cfg : new WidgetStyle.Config();
        boolean showTomorrow = (dayOffset == 1);
        String targetYmd = showTomorrow ? Dates.addDays(todayYmd, 1) : todayYmd;
        int targetWeek = Dates.valid(start) && Dates.valid(targetYmd)
                ? Dates.weekOf(start, targetYmd) : todayWeek;

        // 收集当日考试（开启考试融合时）
        List<ExamCountdown.Entry> dayExams = new ArrayList<>();
        if (style.showExams && allExams != null && Dates.valid(targetYmd)) {
            for (ExamCountdown.Entry ex : allExams) {
                if (ex == null || !targetYmd.equals(ex.date)) continue;
                if (!showTomorrow && style.hideFinished && isExamFinished(ex, nowMin)) {
                    continue;
                }
                dayExams.add(ex);
            }
        }

        if (state != OK && dayExams.isEmpty()) {
            return buildWithContext(state, todayYmd, todayWeek, start, today, tomorrow,
                    nowMin, cap, level, holidayBreak, style.showTodos ? todoHint : "");
        }
        if (state != OK) targetWeek = 0;
        if (showTomorrow) {
            return buildTomorrowTab(targetYmd, targetWeek, tomorrow, dayExams, todoHint, cap, level,
                    pendingTodosByCourse, urgentTodoCourses, style);
        }

        // 今天模式：先筛选未结束（或保留全部）
        List<DayPlan.Item> baseCourses = new ArrayList<>();
        int remainingCourses = 0;
        if (today != null) {
            for (DayPlan.Item it : today) {
                if (it.endMin > nowMin) remainingCourses++;
                if (!style.hideFinished || it.endMin > nowMin) baseCourses.add(it);
            }
        }
        int remainingExams = 0;
        for (ExamCountdown.Entry ex : dayExams) {
            if (!isExamFinished(ex, nowMin)) remainingExams++;
        }
        int remainingTotal = remainingCourses + remainingExams;

        // 今天既没有课也没有考试（或开启了隐藏已结束且全部上完）时：
        // 统一走增强版自动预告明天逻辑，合并明日考试并严格遵守 showRoom/showCourseCode/showTeacher/hideSeat（#149/#150）。
        if (baseCourses.isEmpty() && dayExams.isEmpty()) {
            String safeTodo = style.showTodos && todoHint != null ? todoHint.trim() : "";
            if (holidayBreak != null && (today == null || today.isEmpty())) {
                return buildInternal(state, todayYmd, todayWeek, start, today, tomorrow,
                        nowMin, cap, level, holidayBreak, safeTodo, true);
            }
            return buildTodayDoneCard(todayYmd, todayWeek, today, tomorrow, allExams,
                    safeTodo, cap, level, pendingTodosByCourse, urgentTodoCourses, style);
        }

        Card c = new Card();
        String wd = Dates.cnDay(Dates.dayOfWeek(todayYmd));
        c.sub = dot(todayYmd) + (state == OK ? " / 第" + Math.max(1, todayWeek) + "周" : "");
        if (style.showTodos && todoHint != null && !todoHint.trim().isEmpty() && level == WIDE) {
            c.sub = c.sub + " · " + todoHint.trim();
        }
        if (remainingTotal == 0) {
            // 关闭「隐藏已结束课程」后，列表中仍展示已结束课程，但标题绝不能误统计为“还有 N 门课要上”（#153）
            c.title = level == NARROW
                    ? (wd.isEmpty() ? "已上完" : wd + " · 已上完")
                    : "今日课程已全部结束";
            c.numStart = 0;
            c.numEnd = 0;
        } else {
            String head = level == NARROW
                    ? (wd.isEmpty() ? "" : wd + " · ") + "还有 "
                    : "今日" + wd + "，还有 ";
            String n = String.valueOf(remainingTotal);
            String unit = remainingExams == 0 ? (level == NARROW ? " 门" : " 门课要上")
                    : (level == NARROW ? " 项" : " 项安排");
            c.title = head + n + unit;
            c.numStart = head.length();
            c.numEnd = head.length() + n.length();
        }

        cap = Math.max(1, cap);
        if (level == NARROW) cap = Math.min(cap, 2);

        // 融合课程与考试并按开始时间排序
        List<Chip> merged = mergeCoursesAndExams(baseCourses, dayExams, nowMin, level, false,
                style, pendingTodosByCourse, urgentTodoCourses);
        int shown = Math.min(cap, merged.size());
        c.more = merged.size() - shown;
        for (int i = 0; i < shown; i++) c.chips.add(merged.get(i));
        if (c.more > 0 && !c.chips.isEmpty()) {
            Chip last = c.chips.get(c.chips.size() - 1);
            last.tag = last.tag.isEmpty() ? "+" + c.more : last.tag + " · +" + c.more;
        }
        return c;
    }

    private static boolean isExamFinished(ExamCountdown.Entry ex, int nowMin) {
        if (ex == null || !ex.hasExactStart()) return false;
        int end = ex.displayEndMin();
        return end > 0 && end <= nowMin;
    }

    private static Card buildTodayDoneCard(String todayYmd, int todayWeek,
                                           List<DayPlan.Item> today,
                                           List<DayPlan.Item> tomorrow,
                                           List<ExamCountdown.Entry> allExams,
                                           String todoHint, int cap, int level,
                                           java.util.Map<String, Integer> pendingTodosByCourse,
                                           java.util.Set<String> urgentTodoCourses,
                                           WidgetStyle.Config style) {
        Card c = new Card();
        c.sub = dot(todayYmd) + " / 第" + Math.max(1, todayWeek) + "周";
        boolean hadToday = today != null && !today.isEmpty();
        boolean hadExam = style.showExams && allExams != null && allExams.stream()
                .anyMatch(ex -> ex != null && ex.date.equals(todayYmd));
        c.title = hadExam ? "今天的安排已结束" : hadToday ? "今天的课上完了" : "今天没课";
        if (!todoHint.isEmpty() && level == WIDE) {
            c.sub = c.sub + " · " + todoHint;
        }
        if (!style.autoTomorrowEvening) {
            c.note = hadExam ? "点击右上角可看明日安排"
                    : hadToday ? "今日课程已全部结束，点击右上角可看明日课表"
                    : "今天无课，点击右上角可看明日课表";
            return c;
        }

        String tomorrowYmd = Dates.valid(todayYmd) ? Dates.addDays(todayYmd, 1) : "";
        List<ExamCountdown.Entry> tomorrowExams = new ArrayList<>();
        if (style.showExams && allExams != null && Dates.valid(tomorrowYmd)) {
            for (ExamCountdown.Entry ex : allExams) {
                if (ex != null && tomorrowYmd.equals(ex.date)) {
                    tomorrowExams.add(ex);
                }
            }
        }
        List<DayPlan.Item> tmrCourses = tomorrow == null ? java.util.Collections.emptyList() : tomorrow;
        if (tmrCourses.isEmpty() && tomorrowExams.isEmpty()) {
            c.note = todoHint.isEmpty() ? "明天也没课，好好休息" : todoHint;
            return c;
        }

        if (!tomorrowExams.isEmpty()) {
            c.sub = "明天有 " + tomorrowExams.size() + " 场考试 · " + dot(todayYmd);
        }
        cap = Math.max(1, cap);
        if (level == NARROW) cap = Math.min(cap, 2);
        List<Chip> merged = mergeCoursesAndExams(tmrCourses, tomorrowExams, -1, level, true,
                style, pendingTodosByCourse, urgentTodoCourses);
        int shown = Math.min(cap, merged.size());
        c.more = merged.size() - shown;
        for (int i = 0; i < shown; i++) {
            Chip ch = merged.get(i);
            ch.tag = ch.tag.isEmpty() ? "明天" : ("明天 · " + ch.tag);
            c.chips.add(ch);
        }
        if (c.more > 0 && !c.chips.isEmpty()) {
            Chip last = c.chips.get(c.chips.size() - 1);
            last.tag = last.tag + " · +" + c.more;
        }
        return c;
    }

    private static Card buildTomorrowTab(String tomorrowYmd, int tomorrowWeek,
                                         List<DayPlan.Item> tomorrow,
                                         List<ExamCountdown.Entry> tomorrowExams,
                                         String todoHint, int cap, int level,
                                         java.util.Map<String, Integer> pendingTodosByCourse,
                                         java.util.Set<String> urgentTodoCourses,
                                         WidgetStyle.Config style) {
        Card c = new Card();
        c.viewingTomorrow = true;
        String wd = Dates.cnDay(Dates.dayOfWeek(tomorrowYmd));
        c.sub = "明天 " + dot(tomorrowYmd) + (tomorrowWeek >= 1 ? (" / 第" + tomorrowWeek + "周") : "");
        if (style.showTodos && todoHint != null && !todoHint.trim().isEmpty() && level == WIDE) {
            c.sub = c.sub + " · " + todoHint.trim();
        }
        int total = (tomorrow == null ? 0 : tomorrow.size()) + (tomorrowExams == null ? 0 : tomorrowExams.size());
        if (total == 0) {
            c.title = "明天" + wd + "没课";
            c.note = "明天没有课程或考试安排，好好休息";
            return c;
        }
        String head = level == NARROW ? ("明天" + wd + " · ") : ("明天" + wd + "，共 ");
        String n = String.valueOf(total);
        c.title = head + n + (tomorrowExams != null && !tomorrowExams.isEmpty() ? " 项安排" : " 门课");
        c.numStart = head.length();
        c.numEnd = head.length() + n.length();

        cap = Math.max(1, cap);
        if (level == NARROW) cap = Math.min(cap, 2);
        List<Chip> merged = mergeCoursesAndExams(
                tomorrow == null ? java.util.Collections.emptyList() : tomorrow,
                tomorrowExams == null ? java.util.Collections.emptyList() : tomorrowExams,
                -1, level, true, style, pendingTodosByCourse, urgentTodoCourses);
        int shown = Math.min(cap, merged.size());
        c.more = merged.size() - shown;
        for (int i = 0; i < shown; i++) c.chips.add(merged.get(i));
        if (c.more > 0 && !c.chips.isEmpty()) {
            Chip last = c.chips.get(c.chips.size() - 1);
            last.tag = last.tag.isEmpty() ? "+" + c.more : last.tag + " · +" + c.more;
        }
        return c;
    }

    private static List<Chip> mergeCoursesAndExams(List<DayPlan.Item> courses,
                                                   List<ExamCountdown.Entry> exams,
                                                   int nowMin, int level, boolean isTomorrow,
                                                   WidgetStyle.Config style,
                                                   java.util.Map<String, Integer> pendingTodosByCourse,
                                                   java.util.Set<String> urgentTodoCourses) {
        final class EntryBox {
            final int startMin;
            final boolean exam;
            final DayPlan.Item course;
            final ExamCountdown.Entry examEntry;
            EntryBox(int s, DayPlan.Item c) { startMin = s; exam = false; course = c; examEntry = null; }
            EntryBox(int s, ExamCountdown.Entry e) { startMin = s; exam = true; course = null; examEntry = e; }
        }
        List<EntryBox> boxes = new ArrayList<>();
        for (DayPlan.Item it : courses) boxes.add(new EntryBox(it.startMin, it));
        for (ExamCountdown.Entry ex : exams) boxes.add(new EntryBox(ex.startMin >= 0 ? ex.startMin : 0, ex));
        boxes.sort((a, b) -> {
            if (a.startMin != b.startMin) return Integer.compare(a.startMin, b.startMin);
            if (a.exam != b.exam) return a.exam ? -1 : 1;
            return 0;
        });

        List<Chip> out = new ArrayList<>();
        boolean soonDone = false;
        String prevLoc = "";
        int prevEnd = -1;
        for (EntryBox box : boxes) {
            if (box.exam) {
                ExamCountdown.Entry ex = box.examEntry;
                Chip ch = new Chip();
                ch.isExam = true;
                ch.name = ex.name;
                ch.tag = "考试";
                StringBuilder line = new StringBuilder();
                if (ex.hasClock()) {
                    line.append(Timetable.Session.formatHm(ex.startMin)).append(" - ")
                            .append(Timetable.Session.formatHm(ex.endMin));
                } else if (ex.hasExactStart()) {
                    line.append(Timetable.Session.formatHm(ex.startMin)).append(" 开考 · 结束待定");
                } else {
                    line.append("时间待定");
                }
                if (level == WIDE && style.showRoom && ex.room != null && !ex.room.isEmpty()) {
                    line.append("  ").append(ex.room);
                }
                if (level == WIDE && !style.hideSeat && ex.seat != null && !ex.seat.isEmpty()) {
                    line.append(" 座").append(ex.seat);
                }
                ch.line = line.toString();
                if (!isTomorrow && ex.hasExactStart()) {
                    if (isExamFinished(ex, nowMin)) {
                        ch.tag = "已结束";
                    } else if (ex.startMin <= nowMin && (ex.endMin < 0 || nowMin < ex.endMin)) {
                        ch.ongoing = true;
                        ch.tag = ex.endEstimated ? "已开考" : "考试中";
                        if (ex.hasClock() && ex.endMin > nowMin) {
                            ch.cdKind = Chip.CD_LEFT;
                            ch.cdMin = ex.endMin;
                        }
                    } else if (!soonDone && ex.startMin > nowMin && ex.startMin - nowMin <= SOON_MIN) {
                        soonDone = true;
                        ch.cdKind = Chip.CD_SOON;
                        ch.cdMin = ex.startMin;
                    }
                }
                prevLoc = ex.room == null ? "" : ex.room;
                prevEnd = ex.hasClock() ? ex.endMin : -1;
                out.add(ch);
            } else {
                DayPlan.Item it = box.course;
                Chip ch = buildStyledChip(it, level, style);
                if (!isTomorrow) {
                    ch.ongoing = it.startMin <= nowMin && nowMin < it.endMin;
                    if (it.endMin <= nowMin) {
                        ch.tag = "已结束";
                    } else if (ch.ongoing) {
                        ch.tag = level == NARROW ? "" : "进行中";
                        ch.cdKind = Chip.CD_LEFT;
                        ch.cdMin = it.endMin;
                    } else if (!soonDone && it.startMin > nowMin) {
                        soonDone = true;
                        if (it.startMin - nowMin <= SOON_MIN) {
                            ch.cdKind = Chip.CD_SOON;
                            ch.cdMin = it.startMin;
                        }
                    }
                    if (level == NARROW && ch.cdKind != Chip.CD_NONE) ch.line = "";
                } else if (!it.tag.isEmpty()) {
                    ch.tag = it.tag;
                }

                // 连续两节课（间隔 ≤ 60 分钟）换教室/跨楼提示
                if (prevEnd > 0 && it.startMin >= prevEnd && (it.startMin - prevEnd) <= 60) {
                    String chg = WidgetStyle.roomChangeHint(prevLoc, it.location);
                    if (!chg.isEmpty() && level == WIDE) {
                        ch.line = ch.line.isEmpty() ? chg : (ch.line + " · " + chg);
                    }
                }

                // 课程待办角标
                attachTodoBadge(ch, it.name, style, pendingTodosByCourse, urgentTodoCourses);

                prevLoc = it.location == null ? "" : it.location;
                prevEnd = it.endMin;
                out.add(ch);
            }
        }
        return out;
    }

    private static Chip buildStyledChip(DayPlan.Item it, int level, WidgetStyle.Config style) {
        Chip ch = new Chip();
        ch.name = (style.showCourseCode && it.courseCode != null && !it.courseCode.isEmpty())
                ? (it.name + " [" + it.courseCode + "]") : it.name;
        ch.colorIndex = it.colorIndex;
        ch.rainLevel = it.rainLevel;
        StringBuilder sb = new StringBuilder(timeRange(it));
        if (level == WIDE && style.showRoom && it.location != null && !it.location.isEmpty()) {
            sb.append("  ").append(it.location);
        }
        if (level == WIDE && style.showTeacher && it.teacher != null && !it.teacher.isEmpty()) {
            sb.append(" · ").append(it.teacher);
        }
        ch.line = sb.toString();
        return ch;
    }

    private static void attachTodoBadge(Chip ch, String courseName, WidgetStyle.Config style,
                                        java.util.Map<String, Integer> pendingTodosByCourse,
                                        java.util.Set<String> urgentTodoCourses) {
        if (!style.showTodos || pendingTodosByCourse == null || courseName == null || courseName.isEmpty()) return;
        String key = CourseTodo.normalizeCourseKey(courseName);
        Integer cnt = pendingTodosByCourse.get(key);
        if (cnt == null || cnt <= 0) return;
        ch.todoCount = cnt;
        ch.todoUrgent = urgentTodoCourses != null && urgentTodoCourses.contains(key);
        String badge = ch.todoUrgent ? ("!" + cnt + "待办") : (cnt + "待办");
        ch.tag = ch.tag.isEmpty() ? badge : (ch.tag + " · " + badge);
    }

    private static void enrichCourseChips(List<Chip> chips, List<DayPlan.Item> source,
                                          WidgetStyle.Config style,
                                          java.util.Map<String, Integer> pendingTodosByCourse,
                                          java.util.Set<String> urgentTodoCourses) {
        if (chips == null || source == null) return;
        for (int i = 0; i < chips.size() && i < source.size(); i++) {
            attachTodoBadge(chips.get(i), source.get(i).name, style, pendingTodosByCourse, urgentTodoCourses);
        }
    }

    private static Card buildInternal(int state, String ymd, int week, String start,
                                      List<DayPlan.Item> today, List<DayPlan.Item> tomorrow,
                                      int nowMin, int cap, int level,
                                      Holidays.BreakInfo holidayBreak, String todoHint,
                                      boolean semesterCountdown) {
        Card c = new Card();
        String wd = Dates.cnDay(Dates.dayOfWeek(ymd));
        c.sub = state == OK && week >= 1 ? dot(ymd) + " / 第" + week + "周" : dot(ymd) + (wd.isEmpty() ? "" : " " + wd);
        switch (state) {
            case NO_TIMETABLE:
                c.title = "还没有课表";
                c.note = "打开驴驴课表同步一下，这里就会列出今天的课";
                return c;
            case NO_START:
                c.title = "还不知道哪天开学";
                c.note = "在驴驴课表里设一下开学日期就能显示";
                return c;
            case BEFORE:
                if (semesterCountdown && Dates.valid(start) && Dates.valid(ymd)) {
                    int days = (int) Math.max(1L, Dates.epochDay(start) - Dates.epochDay(ymd));
                    String head = "距开学 ";
                    String n = String.valueOf(days);
                    c.title = head + n + " 天";
                    c.numStart = head.length();
                    c.numEnd = head.length() + n.length();
                    c.note = "第 1 周从 " + dot(start) + " 开始";
                    return c;
                }
                c.title = "还没开学";
                c.note = Dates.valid(start) ? "开学见，第 1 周从 " + dot(start) + " 开始" : "开学见";
                return c;
            case AFTER:
                if (semesterCountdown) {
                    c.title = "假期中";
                    c.note = "本学期课程已结束，新学期课表同步后自动切换";
                    return c;
                }
                c.title = "这学期的课上完啦";
                c.note = "放假愉快，新学期课表同步后会显示在这";
                return c;
            default:
                break;
        }
        if (semesterCountdown && holidayBreak != null && (today == null || today.isEmpty())) {
            String head = holidayBreak.label + "假期 · 剩 ";
            String n = String.valueOf(holidayBreak.daysLeft);
            c.title = head + n + " 天";
            c.numStart = head.length();
            c.numEnd = head.length() + n.length();
            c.note = "共 " + holidayBreak.totalDays + " 天假"
                    + (todoHint.isEmpty() ? "，好好休息" : " · " + todoHint);
            return c;
        }
        cap = Math.max(1, cap);
        if (level == NARROW) cap = Math.min(cap, 2);
        List<DayPlan.Item> left = remaining(today, nowMin);
        if (!left.isEmpty()) {
            String head = level == NARROW ? (wd.isEmpty() ? "" : wd + " · ") + "还有 " : "今日" + wd + "，还有 ";
            String n = String.valueOf(left.size());
            c.title = head + n + (level == NARROW ? " 门" : " 门课要上");
            c.numStart = head.length();
            c.numEnd = head.length() + n.length();
            if (!todoHint.isEmpty() && level == WIDE) {
                c.sub = c.sub + " · " + todoHint;
            }
            int shown = Math.min(cap, left.size());
            c.more = left.size() - shown;
            boolean soonDone = false;
            for (int i = 0; i < shown; i++) {
                DayPlan.Item it = left.get(i);
                Chip ch = chip(it, level);
                ch.ongoing = it.startMin <= nowMin;
                if (ch.ongoing) {
                    ch.tag = level == NARROW ? "" : "进行中";
                    ch.cdKind = Chip.CD_LEFT;
                    ch.cdMin = it.endMin;
                } else if (!soonDone) {
                    soonDone = true; // 只给最近要上的那一门
                    if (it.startMin - nowMin <= SOON_MIN) {
                        ch.cdKind = Chip.CD_SOON;
                        ch.cdMin = it.startMin;
                    }
                }
                // 窄的时候倒计时单占第二行，时间让给它
                if (level == NARROW && ch.cdKind != Chip.CD_NONE) ch.line = "";
                c.chips.add(ch);
            }
            if (c.more > 0) {
                Chip last = c.chips.get(c.chips.size() - 1);
                last.tag = last.tag.isEmpty() ? "+" + c.more : last.tag + " · +" + c.more;
            }
            return c;
        }
        c.title = today == null || today.isEmpty() ? "今天没课" : "今天的课上完了";
        if (!todoHint.isEmpty() && level == WIDE) {
            c.sub = c.sub + " · " + todoHint;
        }
        if (tomorrow == null || tomorrow.isEmpty()) {
            c.note = todoHint.isEmpty() ? "明天也没课，好好休息" : todoHint;
        } else {
            int shown = Math.min(cap, tomorrow.size());
            c.more = tomorrow.size() - shown;
            for (int i = 0; i < shown; i++) {
                Chip ch = chip(tomorrow.get(i), level);
                ch.tag = "明天";
                c.chips.add(ch);
            }
            if (c.more > 0) {
                Chip last = c.chips.get(c.chips.size() - 1);
                last.tag = "明天 · +" + c.more;
            }
        }
        return c;
    }

    private static Chip chip(DayPlan.Item it, int level) {
        Chip ch = new Chip();
        ch.name = it.name;
        ch.line = level == WIDE ? line(it) : timeRange(it); // 先丢教室，时间留着
        ch.colorIndex = it.colorIndex;
        ch.rainLevel = it.rainLevel;
        return ch;
    }
    /** 「10:00 - 11:40」 */
    public static String timeRange(DayPlan.Item it) {
        return Timetable.Session.formatHm(it.startMin) + " - " + Timetable.Session.formatHm(it.endMin);
    }

    // ===== 宽度档位：同一个「今日课程」拉宽拉窄 =====

    /**
     * 宽（4×2 及以上）：完整标题、「时间  教室」；中：去掉教室；窄（拉成 2×2）：标题缩成「周二 · 还有 N 门」、
     * 不要日期行、最多 2 条、倒计时单占第二行，正在上的不再写「进行中」（朱砂色的「还剩」已经说明了，课名放得下）。
     */
    public static final int WIDE = 0, MID = 1, NARROW = 2;

    /** 按小组件竖屏宽度（dp）和字号定档。 */
    public static int widthLevel(int wDp, float fontScale) {
        float fs = Math.max(1f, fontScale);
        if (wDp <= 0) return WIDE;
        if (wDp >= 230 * fs) return WIDE;
        if (wDp >= 185 * fs) return MID;
        return NARROW;
    }

    // ===== 倒计时 =====

    /** 正在上的课离下课、或下一门离上课在这么多分钟以内才显示倒计时。 */
    public static final int SOON_MIN = 60;

    /**
     * 下一个要刷新的时刻（今天的分钟数）：上课、下课，以及上课前 {@link #SOON_MIN} 分钟（那时开始显示「mm:ss 后上课」）；
     * 今天没有了返回 -1。
     */
    public static int nextRefreshMin(List<DayPlan.Item> items, int nowMin) {
        int best = nextBoundary(items, nowMin);
        if (items == null) return best;
        for (DayPlan.Item it : items) {
            int t = it.startMin - SOON_MIN;
            if (t > nowMin && (best < 0 || t < best)) best = t;
        }
        return best;
    }

    /** 倒计时的静态兜底文字（系统不支持倒计时控件时用）：「还剩 34 分钟」「12 分钟后上课」。 */
    public static String countdownText(int kind, int targetMin, int nowMin) {
        int m = Math.max(0, targetMin - nowMin);
        if (kind == Chip.CD_LEFT) return "还剩 " + m + " 分钟";
        if (kind == Chip.CD_SOON) return m + " 分钟后上课";
        return "";
    }
}
