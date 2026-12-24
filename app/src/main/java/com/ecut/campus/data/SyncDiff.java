package com.ecut.campus.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 重新同步教务后，课表和上次相比变了什么（只看教务课程，按课程号/稳定标识与逐时段地点比对）。 */
public final class SyncDiff {

    private SyncDiff() {}

    /** 一句话一行；没变化或第一次同步返回空串。 */
    public static String summarize(Timetable before, Timetable after) {
        if (before == null || after == null) return "";
        Map<String, Timetable.Course> old = byIdentity(before), now = byIdentity(after);
        if (old.isEmpty()) return "";
        Map<String, Integer> nameCounts = countNames(old, now);
        List<String> lines = new ArrayList<>();
        List<String> added = new ArrayList<>(), removed = new ArrayList<>();
        for (Map.Entry<String, Timetable.Course> e : now.entrySet()) {
            if (!old.containsKey(e.getKey())) added.add(displayName(e.getValue(), nameCounts));
        }
        for (Map.Entry<String, Timetable.Course> e : old.entrySet()) {
            if (!now.containsKey(e.getKey())) removed.add(displayName(e.getValue(), nameCounts));
        }
        if (!added.isEmpty()) lines.add("新增：" + String.join("、", added));
        if (!removed.isEmpty()) lines.add("教务已取消：" + String.join("、", removed));
        for (Map.Entry<String, Timetable.Course> e : now.entrySet()) {
            Timetable.Course o = old.get(e.getKey());
            if (o == null) continue;
            Timetable.Course c = e.getValue();
            String label = displayName(c, nameCounts);

            String oldSlots = slots(o), newSlots = slots(c);
            String oldBound = boundSlots(o), newBound = boundSlots(c);
            if (!oldSlots.equals(newSlots)) {
                lines.add(label + " 时间：" + oldSlots + " → " + newSlots);
            }
            if (!oldBound.equals(newBound)) {
                String oldRooms = orderedRooms(o), newRooms = orderedRooms(c);
                if (!oldRooms.equals(newRooms)) {
                    lines.add(label + " 教室：" + oldRooms + " → " + newRooms);
                } else if (oldSlots.equals(newSlots)) {
                    // 同一组地点在不同时段之间发生了调换
                    lines.add(label + " 教室：" + oldBound + " → " + newBound);
                }
            }
        }
        return String.join("\n", lines);
    }

    /** 变动条目数（按非空行计）。 */
    public static int changeCount(String summary) {
        if (summary == null || summary.trim().isEmpty()) return 0;
        int n = 0;
        for (String line : summary.split("\n")) {
            if (!line.trim().isEmpty()) n++;
        }
        return n;
    }

    /** 摘要首行，用于通知收起态预览。 */
    public static String firstLine(String summary) {
        if (summary == null) return "";
        for (String line : summary.split("\n")) {
            String t = line.trim();
            if (!t.isEmpty()) return t;
        }
        return "";
    }

    private static Map<String, Timetable.Course> byIdentity(Timetable t) {
        Map<String, Timetable.Course> m = new LinkedHashMap<>();
        if (t == null || t.courses == null) return m;
        for (Timetable.Course c : t.courses) {
            if (c == null || !Timetable.SOURCE_JWGLXT.equals(c.source)) continue;
            String base = identityBase(c);
            String id = base;
            int seq = 2;
            while (m.containsKey(id)) {
                id = base + "#" + seq++;
            }
            m.put(id, c);
        }
        return m;
    }

    private static String identityBase(Timetable.Course c) {
        String code = c.code == null ? "" : c.code.trim();
        String name = c.name == null ? "" : c.name.trim();
        String teacher = c.teacher == null ? "" : c.teacher.trim();
        if (!code.isEmpty()) {
            return "C:" + code + "|" + name + "|" + teacher;
        }
        return "N:" + name + "|" + teacher;
    }

    private static Map<String, Integer> countNames(Map<String, Timetable.Course> oldMap,
                                                   Map<String, Timetable.Course> newMap) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        java.util.Set<String> seenKeys = new java.util.HashSet<>();
        for (Map.Entry<String, Timetable.Course> e : oldMap.entrySet()) {
            seenKeys.add(e.getKey());
            String n = e.getValue().name == null ? "" : e.getValue().name.trim();
            counts.put(n, counts.getOrDefault(n, 0) + 1);
        }
        for (Map.Entry<String, Timetable.Course> e : newMap.entrySet()) {
            if (!seenKeys.add(e.getKey())) continue;
            String n = e.getValue().name == null ? "" : e.getValue().name.trim();
            counts.put(n, counts.getOrDefault(n, 0) + 1);
        }
        return counts;
    }

    private static String displayName(Timetable.Course c, Map<String, Integer> nameCounts) {
        String n = c.name == null ? "" : c.name.trim();
        String code = c.code == null ? "" : c.code.trim();
        if (!code.isEmpty() && nameCounts.getOrDefault(n, 0) > 1) {
            return n + "(" + code + ")";
        }
        return n;
    }

    private static String slotTimeKey(Timetable.Session s) {
        String w = WeekRange.weekExpr(s.weeks);
        String span = s.hasCustomTime()
                ? (s.timeStart + "-" + s.timeEnd)
                : (s.startSection + "-" + s.endSection + "节");
        return Dates.cnDay(s.dayOfWeek) + span + (w.isEmpty() ? "" : (" " + w + "周"));
    }

    private static String sortableSlotPrefix(Timetable.Session s) {
        int st = s.hasCustomTime() ? Math.max(0, Timetable.Session.minutesOf(s.timeStart)) : s.startSection;
        int en = s.hasCustomTime() ? Math.max(0, Timetable.Session.minutesOf(s.timeEnd)) : s.endSection;
        return String.format(java.util.Locale.US, "%d|%04d|%04d|%s",
                s.dayOfWeek, st, en, WeekRange.compress(s.weeks));
    }

    /** 归一化后的时段顺序下的教室列表（不受原始数组顺序颠倒影响）。 */
    private static String orderedRooms(Timetable.Course c) {
        List<Timetable.Session> sorted = sortedSessions(c);
        List<String> r = new ArrayList<>();
        for (Timetable.Session s : sorted) {
            String loc = s.location == null ? "" : s.location.trim();
            r.add(loc.isEmpty() ? "无" : loc);
        }
        if (r.isEmpty()) return "无";
        boolean allSame = true;
        for (int i = 1; i < r.size(); i++) {
            if (!r.get(i).equals(r.get(0))) { allSame = false; break; }
        }
        return allSame ? r.get(0) : String.join("/", r);
    }

    /** 绑定「时间 + 地点」的归一化表示，防止多时段换教室被去重掩盖或因顺序翻转误报。 */
    private static String boundSlots(Timetable.Course c) {
        List<Timetable.Session> sorted = sortedSessions(c);
        List<String> r = new ArrayList<>();
        for (Timetable.Session s : sorted) {
            String loc = s.location == null ? "" : s.location.trim();
            String item = slotTimeKey(s) + "@" + (loc.isEmpty() ? "无" : loc);
            if (!r.contains(item)) r.add(item);
        }
        return String.join("，", r);
    }

    private static List<Timetable.Session> sortedSessions(Timetable.Course c) {
        List<Timetable.Session> list = new ArrayList<>();
        if (c != null && c.sessions != null) list.addAll(c.sessions);
        list.sort((a, b) -> {
            int cmp = sortableSlotPrefix(a).compareTo(sortableSlotPrefix(b));
            if (cmp != 0) return cmp;
            String la = a.location == null ? "" : a.location.trim();
            String lb = b.location == null ? "" : b.location.trim();
            return la.compareTo(lb);
        });
        return list;
    }

    private static String slots(Timetable.Course c) {
        List<String> r = new ArrayList<>();
        for (Timetable.Session s : sortedSessions(c)) {
            String x = slotTimeKey(s);
            if (!r.contains(x)) r.add(x);
        }
        Collections.sort(r);
        return String.join("，", r);
    }
}
