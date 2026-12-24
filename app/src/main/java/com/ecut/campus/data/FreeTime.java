package com.ecut.campus.data;

import java.util.ArrayList;
import java.util.List;

/** 某一周的「谁有课」矩阵、多人共同空闲，以及单节详情（谁有空 / 谁在上什么课，叠加停调课与放假补课）。纯 Java。 */
public final class FreeTime {

    private FreeTime() {}

    public static final class SlotDetail {
        public final List<String> freeNames = new ArrayList<>();
        public final List<String> busyDetails = new ArrayList<>();
    }

    /** busy[day-1][section-1]：该周该节是否有课（含停课/调课）。 */
    public static boolean[][] busy(Timetable t, int week, int sections) {
        return busy(t, "", week, sections);
    }

    /** busy[day-1][section-1]：该周该节是否有课（结合开学日期应用放假/补课/停调课）。 */
    public static boolean[][] busy(Timetable t, String semesterStart, int week, int sections) {
        boolean[][] b = new boolean[7][sections];
        if (t == null) return b;
        WeekOverlay ov = WeekOverlay.build(t, semesterStart == null ? "" : semesterStart, week);
        for (Timetable.Course c : t.courses) {
            for (Timetable.Session s : c.sessions) {
                if (s.dayOfWeek < 1 || s.dayOfWeek > 7 || !s.isActive(week)) continue;
                if (ov.cancelled.containsKey(s)) continue;
                for (int sec = Math.max(1, s.startSection); sec <= Math.min(sections, s.endSection); sec++) {
                    b[s.dayOfWeek - 1][sec - 1] = true;
                }
            }
        }
        for (WeekOverlay.Extra ex : ov.extras) {
            Timetable.Session s = ex.session;
            if (s.dayOfWeek < 1 || s.dayOfWeek > 7) continue;
            for (int sec = Math.max(1, s.startSection); sec <= Math.min(sections, s.endSection); sec++) {
                b[s.dayOfWeek - 1][sec - 1] = true;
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
        List<String> out = new ArrayList<>();
        if (t == null || t.courses == null) return out;
        WeekOverlay ov = WeekOverlay.build(t, semesterStart == null ? "" : semesterStart, week);
        for (Timetable.Course c : t.courses) {
            if (c == null || c.sessions == null) continue;
            for (Timetable.Session s : c.sessions) {
                if (s.dayOfWeek != dayOfWeek || !s.isActive(week)) continue;
                if (ov.cancelled.containsKey(s)) continue;
                if (section >= s.startSection && section <= s.endSection) {
                    addCourseLabel(out, c.name, s.location);
                }
            }
        }
        for (WeekOverlay.Extra ex : ov.extras) {
            Timetable.Session s = ex.session;
            if (s.dayOfWeek != dayOfWeek) continue;
            if (section >= s.startSection && section <= s.endSection) {
                addCourseLabel(out, ex.course.name, s.location);
            }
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
        return inspectSlot(names, tables, null, weeks, dayOfWeek, section);
    }

    /** 查看某个具体节次中：哪些参与成员有空、哪些人正在上什么课（带各自开学日期以应用放假/补课）。 */
    public static SlotDetail inspectSlot(List<String> names, List<Timetable> tables,
                                         String[] semesterStarts, int[] weeks, int dayOfWeek, int section) {
        SlotDetail detail = new SlotDetail();
        if (names == null || tables == null) return detail;
        int n = Math.min(names.size(), tables.size());
        for (int i = 0; i < n; i++) {
            int w = (weeks != null && i < weeks.length) ? weeks[i] : 1;
            String start = (semesterStarts != null && i < semesterStarts.length) ? semesterStarts[i] : "";
            List<String> courses = coursesAt(tables.get(i), start, w, dayOfWeek, section);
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
