package com.ecut.campus.data;

import java.util.ArrayList;
import java.util.List;

/** 某一周的「谁有课」矩阵、多人共同空闲，以及单节详情（谁有空 / 谁在上什么课）。纯 Java。 */
public final class FreeTime {

    private FreeTime() {}

    public static final class SlotDetail {
        public final List<String> freeNames = new ArrayList<>();
        public final List<String> busyDetails = new ArrayList<>();
    }

    /** busy[day-1][section-1]：该周该节是否有课。 */
    public static boolean[][] busy(Timetable t, int week, int sections) {
        boolean[][] b = new boolean[7][sections];
        if (t == null) return b;
        for (Timetable.Course c : t.courses) {
            for (Timetable.Session s : c.sessions) {
                if (s.dayOfWeek < 1 || s.dayOfWeek > 7 || !s.isActive(week)) continue;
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

    /** 返回某人指定周、星期、节次正在上的课程摘要列表（含地点，去重）。 */
    public static List<String> coursesAt(Timetable t, int week, int dayOfWeek, int section) {
        List<String> out = new ArrayList<>();
        if (t == null || t.courses == null) return out;
        for (Timetable.Course c : t.courses) {
            if (c == null || c.sessions == null) continue;
            for (Timetable.Session s : c.sessions) {
                if (s.dayOfWeek != dayOfWeek || !s.isActive(week)) continue;
                if (section >= s.startSection && section <= s.endSection) {
                    String name = c.name == null ? "" : c.name.trim();
                    String loc = s.location == null ? "" : s.location.trim();
                    String label = loc.isEmpty() ? name : (name + " · " + loc);
                    if (!label.isEmpty() && !out.contains(label)) out.add(label);
                }
            }
        }
        return out;
    }

    /** 查看某个具体节次中：哪些参与成员有空、哪些人正在上什么课。 */
    public static SlotDetail inspectSlot(List<String> names, List<Timetable> tables,
                                         int[] weeks, int dayOfWeek, int section) {
        SlotDetail detail = new SlotDetail();
        if (names == null || tables == null) return detail;
        int n = Math.min(names.size(), tables.size());
        for (int i = 0; i < n; i++) {
            int w = (weeks != null && i < weeks.length) ? weeks[i] : 1;
            List<String> courses = coursesAt(tables.get(i), w, dayOfWeek, section);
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
