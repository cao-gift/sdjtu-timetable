package com.ecut.campus.data;

import com.ecut.campus.ScheduleSettings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 本周七天负担概览纯 Java 模型（无 Android 依赖，便于 JVM 单测）：
 * 每天分别统计「上课节数」「考试场数」「截止作业数」并保留明细，不强行合并成单一分值。
 */
public final class WeekLoadSummary {

    private WeekLoadSummary() {}

    public static final class DayLoad {
        public final String dateYmd;
        public final String weekdayShort;
        public final String dayOfMonth;
        public final boolean isToday;
        public final int classSections;
        public final List<String> classDetails;
        public final int examCount;
        public final List<String> examDetails;
        public final int dueTodoCount;
        public final List<String> dueTodoDetails;

        public DayLoad(String dateYmd, String weekdayShort, String dayOfMonth, boolean isToday,
                       int classSections, List<String> classDetails,
                       int examCount, List<String> examDetails,
                       int dueTodoCount, List<String> dueTodoDetails) {
            this.dateYmd = dateYmd;
            this.weekdayShort = weekdayShort;
            this.dayOfMonth = dayOfMonth;
            this.isToday = isToday;
            this.classSections = classSections;
            this.classDetails = Collections.unmodifiableList(classDetails);
            this.examCount = examCount;
            this.examDetails = Collections.unmodifiableList(examDetails);
            this.dueTodoCount = dueTodoCount;
            this.dueTodoDetails = Collections.unmodifiableList(dueTodoDetails);
        }

        public boolean isEmpty() {
            return classSections == 0 && examCount == 0 && dueTodoCount == 0;
        }
    }

    private static final String[] SHORT_DAYS = {"一", "二", "三", "四", "五", "六", "日"};

    /** 构建 todayYmd 所在自然周（周一至周日）的七天负担概览。 */
    public static List<DayLoad> build(Timetable timetable,
                                      ScheduleSettings schedule,
                                      String semesterStartDate,
                                      List<ExamCountdown.Entry> exams,
                                      CourseTodo todos,
                                      String todayYmd) {
        List<DayLoad> out = new ArrayList<>(7);
        if (!Dates.valid(todayYmd)) return out;
        int dow = Dates.dayOfWeek(todayYmd);
        String mondayYmd = Dates.addDays(todayYmd, -(dow - 1));
        ScheduleSettings sched = schedule == null ? ScheduleSettings.createDefault() : schedule;
        int secCount = sched.sectionCount();
        int[] secStart = new int[secCount + 1];
        int[] secEnd = new int[secCount + 1];
        for (int s = 1; s <= secCount; s++) {
            secStart[s] = sched.startMinutes(s);
            secEnd[s] = sched.endMinutes(s);
        }

        for (int i = 0; i < 7; i++) {
            String ymd = Dates.addDays(mondayYmd, i);
            String dom = ymd.length() >= 10 ? String.valueOf(Integer.parseInt(ymd.substring(8, 10))) : "";
            boolean isToday = ymd.equals(todayYmd);

            // 1. 当天课程节数与明细（沿用 DayPlan，自动遵循法定节假日、调休与停调课）
            int classSections = 0;
            List<String> classDetails = new ArrayList<>();
            if (timetable != null && Dates.valid(semesterStartDate)) {
                int week = Dates.weekOf(semesterStartDate, ymd);
                if (week >= 1) {
                    List<DayPlan.Item> dayItems = DayPlan.of(timetable, semesterStartDate, ymd, secStart, secEnd);
                    for (DayPlan.Item it : dayItems) {
                        classSections += sectionSpan(it);
                        StringBuilder sb = new StringBuilder();
                        sb.append(Timetable.Session.formatHm(it.startMin))
                                .append("–")
                                .append(Timetable.Session.formatHm(it.endMin))
                                .append("  ").append(it.name);
                        if (it.sections != null && !it.sections.isEmpty()) {
                            sb.append("（").append(it.sections).append("）");
                        }
                        if (it.location != null && !it.location.isEmpty()) {
                            sb.append(" · ").append(it.location);
                        }
                        classDetails.add(sb.toString());
                    }
                }
            }

            // 2. 当天考试场数与明细
            List<String> examDetails = new ArrayList<>();
            if (exams != null) {
                for (ExamCountdown.Entry ex : exams) {
                    if (ex == null || !ymd.equals(ex.date)) continue;
                    StringBuilder sb = new StringBuilder();
                    if (ex.hasClock()) {
                        sb.append(Timetable.Session.formatHm(ex.startMin))
                                .append("–").append(Timetable.Session.formatHm(ex.endMin)).append("  ");
                    }
                    sb.append(ex.name);
                    if (!ex.room.isEmpty()) sb.append(" · 考场 ").append(ex.room);
                    if (!ex.seat.isEmpty()) sb.append(" · 座").append(ex.seat);
                    examDetails.add(sb.toString());
                }
            }

            // 3. 当天截止未完成作业数与明细
            List<String> todoDetails = new ArrayList<>();
            if (todos != null && todos.items != null) {
                for (CourseTodo.Item it : todos.items) {
                    if (it == null || it.done || !ymd.equals(it.dueDate)) continue;
                    String prefix = (it.courseName != null && !it.courseName.isEmpty())
                            ? it.courseName + " · " : "";
                    todoDetails.add(prefix + it.title);
                }
            }

            out.add(new DayLoad(ymd, SHORT_DAYS[i], dom, isToday,
                    classSections, classDetails,
                    examDetails.size(), examDetails,
                    todoDetails.size(), todoDetails));
        }
        return out;
    }

    /** 从 DayPlan.Item 的 sections（如「1-2节」「3节」）解析该课节数，解析不出时按时长估算。 */
    static int sectionSpan(DayPlan.Item it) {
        if (it == null) return 0;
        if (it.sections != null && !it.sections.isEmpty()) {
            int[] range = SdjtuStudyFormat.parsePeriodRange(it.sections);
            if (range != null && range[1] >= range[0]) {
                return range[1] - range[0] + 1;
            }
        }
        int dur = Math.max(0, it.endMin - it.startMin);
        if (dur <= 0) return 1;
        return Math.max(1, Math.round(dur / 50f));
    }
}
