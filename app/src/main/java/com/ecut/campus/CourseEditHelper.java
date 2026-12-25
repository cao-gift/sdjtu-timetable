package com.ecut.campus;

import com.ecut.campus.data.Timetable;
import com.ecut.campus.data.WeekRange;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 课程编辑页纯逻辑辅助（从 CourseEditActivity 拆出）：周次模式识别、表达式生成、自定义时间换算节次。 */
final class CourseEditHelper {

    private CourseEditHelper() {}

    private static boolean isFullParity(java.util.Collection<Integer> weeks, int totalWeeks, boolean odd) {
        if (weeks == null || weeks.isEmpty() || totalWeeks <= 0) return false;
        int expected = 0;
        for (int w = odd ? 1 : 2; w <= totalWeeks; w += 2) {
            if (!weeks.contains(w)) return false;
            expected++;
        }
        return weeks.size() == expected;
    }

    static int detectWeekMode(Timetable.Session s, int storedTotalWeeks) {
        if (s != null && s.weeks != null && !s.weeks.isEmpty()) {
            if (isFullParity(s.weeks, storedTotalWeeks, true)) return 2;
            if (isFullParity(s.weeks, storedTotalWeeks, false)) return 3;
            boolean allFull = s.weeks.size() == storedTotalWeeks;
            if (allFull) {
                for (int w = 1; w <= storedTotalWeeks; w++) {
                    if (!s.weeks.contains(w)) { allFull = false; break; }
                }
                if (allFull) return 0;
            }
            List<Integer> sorted = new ArrayList<>(s.weeks);
            sorted.sort(Integer::compareTo);
            boolean contiguous = sorted.size() >= 2;
            for (int i = 1; i < sorted.size(); i++) {
                if (sorted.get(i) != sorted.get(i - 1) + 1) { contiguous = false; break; }
            }
            return contiguous ? 1 : 4;
        }
        String raw = s == null || s.weeksRaw == null ? "" : s.weeksRaw;
        if (raw.equals("1-" + storedTotalWeeks) || raw.equals("1-" + storedTotalWeeks + "周")) return 0;
        if (raw.contains(",") || raw.contains("，")) return 4;
        if (raw.contains("-")) return 1;
        return 4;
    }

    static String formatWeeksText(int weekMode, Set<Integer> selectedWeeks, int storedTotalWeeks) {
        if (selectedWeeks.isEmpty()) return "";
        if (weekMode == 0 && selectedWeeks.size() >= storedTotalWeeks) {
            return "1-" + storedTotalWeeks;
        }
        if (weekMode == 2 && isFullParity(selectedWeeks, storedTotalWeeks, true)) {
            return "1-" + storedTotalWeeks + "周(单)";
        }
        if (weekMode == 3 && isFullParity(selectedWeeks, storedTotalWeeks, false)) {
            return "1-" + storedTotalWeeks + "周(双)";
        }
        List<Integer> sorted = new ArrayList<>(selectedWeeks);
        sorted.sort(Integer::compareTo);
        return WeekRange.weekExpr(sorted) + "周";
    }

    static void applyWeeksToSession(Timetable.Session s, int weekMode,
                                    Set<Integer> selectedWeeks, int storedTotalWeeks) {
        List<Integer> sorted = new ArrayList<>(selectedWeeks);
        sorted.sort(Integer::compareTo);
        if (weekMode == 2 && isFullParity(sorted, storedTotalWeeks, true)) {
            s.weeksRaw = "1-" + storedTotalWeeks + "周(单)";
        } else if (weekMode == 3 && isFullParity(sorted, storedTotalWeeks, false)) {
            s.weeksRaw = "1-" + storedTotalWeeks + "周(双)";
        } else {
            s.weeksRaw = WeekRange.weekExpr(sorted);
            if (!s.weeksRaw.isEmpty()) s.weeksRaw += "周";
        }
        s.weeks.clear();
        s.weeks.addAll(sorted);
    }

    /** 将节次或自定义时间写回 Session。 */
    static void applySectionsTo(Timetable.Session s, boolean customTime,
                                String timeStart, String timeEnd,
                                int selectedStart, int selectedEnd,
                                ScheduleSettings sched) {
        int maxSec = sched == null ? ScheduleSettings.DEFAULT_SECTION_COUNT : sched.sectionCount();
        if (customTime && Timetable.Session.minutesOf(timeStart) >= 0
                && Timetable.Session.minutesOf(timeEnd) > Timetable.Session.minutesOf(timeStart)) {
            int a = Timetable.Session.minutesOf(timeStart);
            int b = Timetable.Session.minutesOf(timeEnd);
            int first = maxSec, last = 1;
            for (int sec = 1; sec <= maxSec; sec++) {
                if (sched != null && sched.endMinutes(sec) > a && sched.startMinutes(sec) < b) {
                    first = Math.min(first, sec);
                    last = Math.max(last, sec);
                }
            }
            if (first > last) {
                // 自定义时间未与任何标准节次重叠：不回落到过期的原选节次，按真实时间方向落位
                if (sched != null && a >= sched.endMinutes(maxSec)) {
                    first = Math.min(ScheduleSettings.MAX_SECTIONS, maxSec + 1);
                    last = first;
                } else if (sched != null && b <= sched.startMinutes(1)) {
                    first = 1;
                    last = 1;
                } else {
                    first = selectedStart;
                    last = selectedEnd;
                }
            }
            s.startSection = first;
            s.endSection = last;
            s.timeStart = timeStart;
            s.timeEnd = timeEnd;
        } else {
            s.startSection = selectedStart;
            s.endSection = Math.max(selectedStart, selectedEnd);
            s.timeStart = "";
            s.timeEnd = "";
        }
    }
}
