package com.ecut.campus.data;

import com.ecut.campus.ScheduleSettings;

import java.util.ArrayList;
import java.util.List;

/**
 * 某一周的「谁有课」矩阵、多人共同空闲，以及单节详情（叠加停调课与放假补课）。
 * 支持按真实分钟区间比对不同作息与自定义时间，并正确区分尚未开学（week <= 0）。纯 Java。
 */
public final class FreeTime {

    private FreeTime() {}

    public static final class SlotDetail {
        public final List<String> freeNames = new ArrayList<>();
        public final List<String> busyDetails = new ArrayList<>();
    }

    /** 按自然周对齐另一位同学的教学周；若对方在该周尚未开学，返回 <=0（绝不回退套用自己的周次）。 */
    public static int alignWeek(String myStart, int myWeek, String theirStart) {
        if (myStart == null || myStart.isEmpty() || theirStart == null || theirStart.isEmpty()
                || myStart.equals(theirStart)) {
            return myWeek;
        }
        String monday = Dates.dateOf(myStart, myWeek, 1);
        if (!Dates.valid(monday) || !Dates.valid(theirStart)) return myWeek;
        long diffDays = Dates.epochDay(monday) - Dates.epochDay(theirStart);
        if (diffDays < 0) return 0; // 尚未开学
        return (int) (diffDays / 7) + 1;
    }

    /** 计算某个时段的真实分钟区间 [startMin, endMin]：自定义时间优先于节次号。 */
    public static int[] sessionMinutes(Timetable.Session s, ScheduleSettings personSched) {
        if (s == null) return null;
        if (s.hasCustomTime()) {
            int a = Timetable.Session.minutesOf(s.timeStart);
            int b = Timetable.Session.minutesOf(s.timeEnd);
            if (a >= 0 && b > a) return new int[]{a, b};
        }
        ScheduleSettings sched = personSched != null ? personSched : ScheduleSettings.createDefault();
        int maxSec = sched.sectionCount();
        int st = Math.max(1, Math.min(maxSec, s.startSection));
        int en = Math.max(st, Math.min(maxSec, s.endSection));
        return new int[]{sched.startMinutes(st), sched.endMinutes(en)};
    }

    /** 按真实分钟区间判断某人是否占用基准作息表 baseSched 的各个节次（解决不同作息与午间自定义课误标问题）。 */
    public static boolean[][] busyOnBaseSchedule(Timetable t, String semesterStart, int week,
                                                 ScheduleSettings personSched, ScheduleSettings baseSched) {
        ScheduleSettings ref = baseSched != null ? baseSched : ScheduleSettings.createDefault();
        int sections = ref.sectionCount();
        boolean[][] b = new boolean[7][sections];
        if (t == null || week <= 0) return b;
        ScheduleSettings own = personSched != null ? personSched : ref;
        WeekOverlay ov = WeekOverlay.build(t, semesterStart == null ? "" : semesterStart, week);
        for (Timetable.Course c : t.courses) {
            for (Timetable.Session s : c.sessions) {
                if (s.dayOfWeek < 1 || s.dayOfWeek > 7 || !s.isActive(week)) continue;
                if (ov.cancelled.containsKey(s)) continue;
                markOverlappingSections(b[s.dayOfWeek - 1], sessionMinutes(s, own), ref);
            }
        }
        for (WeekOverlay.Extra ex : ov.extras) {
            Timetable.Session s = ex.session;
            if (s.dayOfWeek < 1 || s.dayOfWeek > 7) continue;
            markOverlappingSections(b[s.dayOfWeek - 1], sessionMinutes(s, own), ref);
        }
        return b;
    }

    private static void markOverlappingSections(boolean[] dayRow, int[] range, ScheduleSettings ref) {
        if (range == null || range[1] <= range[0]) return;
        for (int sec = 1; sec <= dayRow.length; sec++) {
            int sStart = ref.startMinutes(sec);
            int sEnd = ref.endMinutes(sec);
            if (range[0] < sEnd && range[1] > sStart) {
                dayRow[sec - 1] = true;
            }
        }
    }

    /** busy[day-1][section-1]：该周该节是否有课（含停课/调课；未开学 week<=0 返回全空）。 */
    public static boolean[][] busy(Timetable t, int week, int sections) {
        return busy(t, "", week, sections);
    }

    /** busy[day-1][section-1]：该周该节是否有课（结合开学日期应用放假/补课/停调课）。 */
    public static boolean[][] busy(Timetable t, String semesterStart, int week, int sections) {
        boolean[][] b = new boolean[7][sections];
        if (t == null || week <= 0) return b;
        ScheduleSettings def = ScheduleSettings.createDefault();
        WeekOverlay ov = WeekOverlay.build(t, semesterStart == null ? "" : semesterStart, week);
        for (Timetable.Course c : t.courses) {
            for (Timetable.Session s : c.sessions) {
                if (s.dayOfWeek < 1 || s.dayOfWeek > 7 || !s.isActive(week)) continue;
                if (ov.cancelled.containsKey(s)) continue;
                if (s.hasCustomTime()) {
                    markOverlappingSections(b[s.dayOfWeek - 1], sessionMinutes(s, def), def);
                } else {
                    for (int sec = Math.max(1, s.startSection); sec <= Math.min(sections, s.endSection); sec++) {
                        b[s.dayOfWeek - 1][sec - 1] = true;
                    }
                }
            }
        }
        for (WeekOverlay.Extra ex : ov.extras) {
            Timetable.Session s = ex.session;
            if (s.dayOfWeek < 1 || s.dayOfWeek > 7) continue;
            if (s.hasCustomTime()) {
                markOverlappingSections(b[s.dayOfWeek - 1], sessionMinutes(s, def), def);
            } else {
                for (int sec = Math.max(1, s.startSection); sec <= Math.min(sections, s.endSection); sec++) {
                    b[s.dayOfWeek - 1][sec - 1] = true;
                }
            }
        }
        return b;
    }

    /** 所有人都没课的格子。 */
    public static boolean[][] commonFree(List<Timetable> people, int week, int sections) {
        boolean[][] free = new boolean[7][sections];
        for (int d = 0; d < 7; d++) for (int s = 0; s < sections; s++) free[d][s] = true;
        for (Timetable t : people) {
            boolean[][] b = busy(t, week, sections);
            for (int d = 0; d < 7; d++) for (int s = 0; s < sections; s++) if (b[d][s]) free[d][s] = false;
        }
        return free;
    }

    /** 返回某人指定周、星期、节次正在上的课程摘要列表（含停调课与地点，去重）。 */
    public static List<String> coursesAt(Timetable t, int week, int dayOfWeek, int section) {
        return coursesAt(t, "", week, dayOfWeek, section);
    }

    /** 返回某人指定周、星期、节次正在上的课程摘要列表（含放假/补课/停调课与地点，去重）。 */
    public static List<String> coursesAt(Timetable t, String semesterStart, int week, int dayOfWeek, int section) {
        return coursesAtOnBaseSchedule(t, semesterStart, week, null, null, dayOfWeek, section);
    }

    /** 按真实分钟区间查询某人在基准作息第 section 节正在上的课程。 */
    public static List<String> coursesAtOnBaseSchedule(Timetable t, String semesterStart, int week,
                                                       ScheduleSettings personSched, ScheduleSettings baseSched,
                                                       int dayOfWeek, int section) {
        List<String> out = new ArrayList<>();
        if (t == null || t.courses == null || week <= 0) return out;
        ScheduleSettings ref = baseSched != null ? baseSched : ScheduleSettings.createDefault();
        ScheduleSettings own = personSched != null ? personSched : ref;
        int sec = Math.max(1, Math.min(ref.sectionCount(), section));
        int refStart = ref.startMinutes(sec);
        int refEnd = ref.endMinutes(sec);
        boolean useInterval = personSched != null || baseSched != null;

        WeekOverlay ov = WeekOverlay.build(t, semesterStart == null ? "" : semesterStart, week);
        for (Timetable.Course c : t.courses) {
            if (c == null || c.sessions == null) continue;
            for (Timetable.Session s : c.sessions) {
                if (s.dayOfWeek != dayOfWeek || !s.isActive(week)) continue;
                if (ov.cancelled.containsKey(s)) continue;
                boolean hit;
                if (s.hasCustomTime() || useInterval) {
                    int[] r = sessionMinutes(s, own);
                    hit = r != null && r[0] < refEnd && r[1] > refStart;
                } else {
                    hit = section >= s.startSection && section <= s.endSection;
                }
                if (hit) addCourseLabel(out, c.name, s.location);
            }
        }
        for (WeekOverlay.Extra ex : ov.extras) {
            Timetable.Session s = ex.session;
            if (s.dayOfWeek != dayOfWeek) continue;
            boolean hit;
            if (s.hasCustomTime() || useInterval) {
                int[] r = sessionMinutes(s, own);
                hit = r != null && r[0] < refEnd && r[1] > refStart;
            } else {
                hit = section >= s.startSection && section <= s.endSection;
            }
            if (hit) addCourseLabel(out, ex.course.name, s.location);
        }
        return out;
    }

    private static void addCourseLabel(List<String> out, String rawName, String rawLoc) {
        String name = rawName == null ? "" : rawName.trim();
        String loc = rawLoc == null ? "" : rawLoc.trim();
        String label = loc.isEmpty() ? name : (name + " · " + loc);
        if (!label.isEmpty() && !out.contains(label)) out.add(label);
    }

    /** 查看某个具体节次中：哪些参与成员有空、哪些人正在上什么课。 */
    public static SlotDetail inspectSlot(List<String> names, List<Timetable> tables,
                                         int[] weeks, int dayOfWeek, int section) {
        return inspectSlot(names, tables, null, null, null, weeks, dayOfWeek, section);
    }

    /** 查看某个具体节次中：哪些参与成员有空、哪些人正在上什么课（带各自开学日期以应用放假/补课）。 */
    public static SlotDetail inspectSlot(List<String> names, List<Timetable> tables,
                                         String[] semesterStarts, int[] weeks, int dayOfWeek, int section) {
        return inspectSlot(names, tables, semesterStarts, null, null, weeks, dayOfWeek, section);
    }

    /** 按各自作息表与真实分钟区间查看某个具体节次中谁有空（含尚未开学标注）、谁在上课。 */
    public static SlotDetail inspectSlot(List<String> names, List<Timetable> tables,
                                         String[] semesterStarts,
                                         List<ScheduleSettings> personSchedules,
                                         ScheduleSettings baseSchedule,
                                         int[] weeks, int dayOfWeek, int section) {
        SlotDetail detail = new SlotDetail();
        if (names == null || tables == null) return detail;
        int n = Math.min(names.size(), tables.size());
        for (int i = 0; i < n; i++) {
            int w = (weeks != null && i < weeks.length) ? weeks[i] : 1;
            if (w <= 0) {
                detail.freeNames.add(names.get(i) + "（尚未开学）");
                continue;
            }
            String start = (semesterStarts != null && i < semesterStarts.length) ? semesterStarts[i] : "";
            ScheduleSettings pSched = (personSchedules != null && i < personSchedules.size())
                    ? personSchedules.get(i) : null;
            List<String> courses = coursesAtOnBaseSchedule(
                    tables.get(i), start, w, pSched, baseSchedule, dayOfWeek, section);
            if (courses.isEmpty()) {
                detail.freeNames.add(names.get(i));
            } else {
                StringBuilder sb = new StringBuilder();
                sb.append(names.get(i)).append("：");
                for (int j = 0; j < courses.size(); j++) {
                    if (j > 0) sb.append(" / ");
                    sb.append(courses.get(j));
                }
                detail.busyDetails.add(sb.toString());
            }
        }
        return detail;
    }
}
