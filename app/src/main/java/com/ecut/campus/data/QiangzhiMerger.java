package com.ecut.campus.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** 强智重叠课程与按周换老师/换地点合并逻辑（从 QiangzhiSource 拆出，纯 Java）。 */
final class QiangzhiMerger {

    private QiangzhiMerger() {}

    /**
     * 合并同课名和课号在同节次、同一天且周次重叠的上课安排。
     * 若两段地点不同且周次仅部分重叠，按周拆分为不串地点的区间（仅 A / 交集 A+B / 仅 B），避免地点扩散到其他周。
     */
    static int mergeOverlaps(List<Timetable.Course> courses) {
        int merged = 0;
        for (int i = 0; i < courses.size(); i++) {
            Timetable.Course a = courses.get(i);
            for (int j = i; j < courses.size(); j++) {
                Timetable.Course b = courses.get(j);
                if (!a.name.equals(b.name) || !a.code.equals(b.code)) continue;
                for (int si = 0; si < a.sessions.size(); si++) {
                    Timetable.Session x = a.sessions.get(si);
                    int start = (a == b) ? si + 1 : 0;
                    for (int sj = start; sj < b.sessions.size(); sj++) {
                        Timetable.Session y = b.sessions.get(sj);
                        if (x.dayOfWeek != y.dayOfWeek || x.startSection != y.startSection
                                || x.endSection != y.endSection || !intersects(x.weeks, y.weeks)) continue;

                        boolean sameLoc = x.location.equals(y.location)
                                || x.location.isEmpty() || y.location.isEmpty();
                        if (sameLoc || sameWeeks(x.weeks, y.weeks)) {
                            mergeTeachers(x, y, a.teacher, b.teacher);
                            boolean added = false;
                            for (Integer w : y.weeks) if (!x.weeks.contains(w)) { x.weeks.add(w); added = true; }
                            Collections.sort(x.weeks);
                            if (added && !y.weeksRaw.isEmpty() && !x.weeksRaw.equals(y.weeksRaw)) {
                                x.weeksRaw = x.weeksRaw.isEmpty() ? y.weeksRaw : x.weeksRaw + "," + y.weeksRaw;
                            }
                            x.location = joinDistinct(x.location, y.location, " / ");
                            b.sessions.remove(sj);
                            sj--;
                            merged++;
                        } else {
                            // 地点不同且周次部分重叠：拆成「仅 x」「交集」「仅 y」，避免地点串周
                            List<Integer> onlyX = new ArrayList<>();
                            List<Integer> both = new ArrayList<>();
                            List<Integer> onlyY = new ArrayList<>();
                            for (Integer w : x.weeks) {
                                if (y.weeks.contains(w)) both.add(w);
                                else onlyX.add(w);
                            }
                            for (Integer w : y.weeks) {
                                if (!x.weeks.contains(w)) onlyY.add(w);
                            }
                            if (both.isEmpty()) continue;

                            Timetable.Session common = x.copy();
                            common.weeks.clear();
                            common.weeks.addAll(both);
                            Collections.sort(common.weeks);
                            common.weeksRaw = WeekRange.weekExpr(common.weeks) + "周";
                            common.location = joinDistinct(x.location, y.location, " / ");
                            Timetable.Session yForCommon = y.copy();
                            yForCommon.weeks.clear();
                            yForCommon.weeks.addAll(both);
                            mergeTeachers(common, yForCommon, a.teacher, b.teacher);

                            if (!onlyX.isEmpty()) {
                                x.weeks.clear();
                                x.weeks.addAll(onlyX);
                                Collections.sort(x.weeks);
                                x.weeksRaw = WeekRange.weekExpr(x.weeks) + "周";
                                pruneWeekTeachers(x);
                                a.sessions.add(si + 1, common);
                                if (a == b) sj++;
                                si++;
                            } else {
                                a.sessions.set(si, common);
                                x = common;
                            }

                            if (!onlyY.isEmpty()) {
                                y.weeks.clear();
                                y.weeks.addAll(onlyY);
                                Collections.sort(y.weeks);
                                y.weeksRaw = WeekRange.weekExpr(y.weeks) + "周";
                                pruneWeekTeachers(y);
                            } else {
                                b.sessions.remove(sj);
                                sj--;
                            }
                            merged++;
                        }
                    }
                }
            }
        }
        for (int i = courses.size() - 1; i >= 0; i--) {
            if (courses.get(i).sessions.isEmpty()) courses.remove(i);
        }
        return merged;
    }

    private static void pruneWeekTeachers(Timetable.Session s) {
        if (s.weekTeachers.isEmpty()) return;
        s.weekTeachers.keySet().removeIf(w -> !s.weeks.contains(w));
    }

    private static boolean sameWeeks(List<Integer> a, List<Integer> b) {
        if (a.size() != b.size()) return false;
        for (Integer w : a) if (!b.contains(w)) return false;
        return true;
    }

    private static void mergeTeachers(Timetable.Session x, Timetable.Session y,
                                      String courseTeacherX, String courseTeacherY) {
        String tx = x.teacher.isEmpty() ? courseTeacherX : x.teacher;
        String ty = y.teacher.isEmpty() ? courseTeacherY : y.teacher;
        if (ty == null || ty.isEmpty() || ty.equals(tx)) {
            for (Map.Entry<Integer, String> e : y.weekTeachers.entrySet()) {
                x.weekTeachers.putIfAbsent(e.getKey(), e.getValue());
            }
            return;
        }
        if (y.weeks.size() <= x.weeks.size() || x.weeks.isEmpty()) {
            for (Integer w : y.weeks) x.weekTeachers.put(w, ty);
        } else {
            for (Integer w : x.weeks) x.weekTeachers.putIfAbsent(w, tx);
            x.teacher = ty;
        }
        for (Map.Entry<Integer, String> e : y.weekTeachers.entrySet()) {
            x.weekTeachers.put(e.getKey(), e.getValue());
        }
    }

    private static boolean intersects(List<Integer> a, List<Integer> b) {
        for (Integer w : a) if (b.contains(w)) return true;
        return false;
    }

    private static String joinDistinct(String a, String b, String sep) {
        if (b == null || b.isEmpty()) return a == null ? "" : a;
        if (a == null || a.isEmpty()) return b;
        for (String p : a.split(Pattern.quote(sep))) if (p.equals(b)) return a;
        return a + sep + b;
    }
}
