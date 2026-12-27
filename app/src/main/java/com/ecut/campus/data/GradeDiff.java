package com.ecut.campus.data;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 对比两次成绩同步，找出新公布成绩及由占位/未通过状态转为正式有效分数的成绩。
 */
public final class GradeDiff {

    private GradeDiff() {}

    public static String key(Grades.SemesterGrades s, Grades.CourseGrade c) {
        return key(s == null ? "" : s.id, c);
    }

    /** 成绩记录唯一键：包含学期、课程号（或课名）及考试性质（区分同课正考/补考/重修）。 */
    public static String key(String semesterId, Grades.CourseGrade c) {
        String sem = semesterId == null ? "" : semesterId.trim();
        String id = c == null ? "" : (c.code == null || c.code.isEmpty() ? c.name : c.code);
        String exam = (c == null || c.examType == null) ? "" : c.examType.trim();
        if (exam.isEmpty()) return sem + "|" + id;
        return sem + "|" + id + "|" + exam;
    }

    /** 旧版兼容键（不含考试性质，用于识别历史版本写入的未读标记）。 */
    public static String legacyKey(String semesterId, Grades.CourseGrade c) {
        String sem = semesterId == null ? "" : semesterId.trim();
        String id = c == null ? "" : (c.code == null || c.code.isEmpty() ? c.name : c.code);
        return sem + "|" + id;
    }

    /**
     * remote 相对 local 值得提醒的新成绩：
     * 1. remote 新增课程；
     * 2. 原先为待公布/空白/缓考等占位成绩，现已公布正式分数；
     * 3. 原先未通过（如 F / 45 分）现成绩已更新（如补考/复核改分）。
     * local 为空（首次同步）时返回空列表，避免一次推几十条。
     */
    public static List<Grades.CourseGrade> newGrades(Grades local, Grades remote) {
        List<Grades.CourseGrade> out = new ArrayList<>();
        if (local == null || remote == null || local.semesters.isEmpty()) return out;
        Map<String, Grades.CourseGrade> oldMap = byKey(local);
        for (Grades.SemesterGrades s : remote.semesters) {
            for (Grades.CourseGrade c : s.courses) {
                if (isNotifiableChange(oldMap.get(key(s, c)), c)) {
                    out.add(c);
                }
            }
        }
        return out;
    }

    public static List<String> newKeys(Grades local, Grades remote) {
        List<String> out = new ArrayList<>();
        if (local == null || remote == null || local.semesters.isEmpty()) return out;
        Map<String, Grades.CourseGrade> oldMap = byKey(local);
        for (Grades.SemesterGrades s : remote.semesters) {
            for (Grades.CourseGrade c : s.courses) {
                String k = key(s, c);
                if (isNotifiableChange(oldMap.get(k), c)) {
                    out.add(k);
                }
            }
        }
        return out;
    }

    /** 返回当前有效成绩表中全部成绩键（用于撤回成绩后同步清理失效未读标记）。 */
    public static Set<String> allKeys(Grades g) {
        Set<String> set = new HashSet<>();
        if (g == null || g.semesters == null) return set;
        for (Grades.SemesterGrades s : g.semesters) {
            if (s == null || s.courses == null) continue;
            for (Grades.CourseGrade c : s.courses) {
                if (c != null) set.add(key(s, c));
            }
        }
        return set;
    }

    /**
     * 迁移旧版未读成绩标记并清理真正已撤回/消失的成绩键（#130）：
     * - 已匹配新版完整键（sem|id|examType）：直接保留；
     * - 旧版两段键（sem|id）或纯课程号/课名键（id）：查最新成绩表转换为新版完整键；
     *   若同课程存在多条记录（如正考+补考），采取保守遮挡策略保留全部匹配项，防止剧透未查看成绩；
     * - 已撤回、重新待审或未公布的成绩不保留未读标记。
     */
    public static Set<String> migrateAndPruneUnreadKeys(Set<String> existingKeys, Grades latestGrades) {
        Set<String> out = new HashSet<>();
        if (existingKeys == null || existingKeys.isEmpty()
                || latestGrades == null || latestGrades.semesters == null) {
            return out;
        }
        Set<String> validFull = new HashSet<>();
        Map<String, List<String>> byLegacy = new HashMap<>();
        Map<String, List<String>> byBareId = new HashMap<>();
        for (Grades.SemesterGrades s : latestGrades.semesters) {
            if (s == null || s.courses == null) continue;
            for (Grades.CourseGrade c : s.courses) {
                if (c == null) continue;
                if (Grades.isScorePending(c.score, c.scoreValue)) continue;
                String full = key(s, c);
                validFull.add(full);
                String leg = legacyKey(s.id, c);
                byLegacy.computeIfAbsent(leg, k -> new ArrayList<>()).add(full);
                if (c.code != null && !c.code.trim().isEmpty()) {
                    byBareId.computeIfAbsent(c.code.trim(), k -> new ArrayList<>()).add(full);
                }
                if (c.name != null && !c.name.trim().isEmpty()) {
                    byBareId.computeIfAbsent(c.name.trim(), k -> new ArrayList<>()).add(full);
                }
            }
        }
        for (String raw : existingKeys) {
            if (raw == null || raw.trim().isEmpty()) continue;
            String k = raw.trim();
            if (validFull.contains(k)) {
                out.add(k);
            } else if (byLegacy.containsKey(k)) {
                out.addAll(byLegacy.get(k));
            } else if (byBareId.containsKey(k)) {
                out.addAll(byBareId.get(k));
            }
        }
        return out;
    }

    /** 按未读成绩键集合从最新成绩表中还原对应的课程记录（用于撤回部分成绩后静默更新通知 #148）。 */
    public static List<Grades.CourseGrade> coursesForKeys(Grades latestGrades, Set<String> unreadKeys) {
        List<Grades.CourseGrade> out = new ArrayList<>();
        if (latestGrades == null || latestGrades.semesters == null
                || unreadKeys == null || unreadKeys.isEmpty()) {
            return out;
        }
        for (Grades.SemesterGrades s : latestGrades.semesters) {
            if (s == null || s.courses == null) continue;
            for (Grades.CourseGrade c : s.courses) {
                if (c != null && unreadKeys.contains(key(s, c))) {
                    out.add(c);
                }
            }
        }
        return out;
    }

    private static boolean isNotifiableChange(Grades.CourseGrade old, Grades.CourseGrade cur) {
        if (cur == null) return false;
        // 缓考/待考/待公布/空白成绩不是正式出分，无论是首次出现还是更新都不推送“出成绩了”提醒（#146）
        boolean curPending = Grades.isScorePending(cur.score, cur.scoreValue);
        if (curPending) return false;
        if (old == null) return true;
        // 占位成绩（空白/缓考/待公布等）转为正式有效成绩
        boolean oldPending = Grades.isScorePending(old.score, old.scoreValue);
        if (oldPending) return true;
        // 两者均为正式成绩：数值可解析时按数值比较（避免 "82" 与 "82.0" 格式变化误报 #147）
        return !sameEffectiveScore(old, cur);
    }

    /** 判断两条正式成绩是否表示相同分数：数字按数值比较，等级按规范化文本比较。 */
    static boolean sameEffectiveScore(Grades.CourseGrade a, Grades.CourseGrade b) {
        if (a == null || b == null) return false;
        Double va = a.scoreValue != null ? a.scoreValue : Grades.tryParseDouble(a.score);
        Double vb = b.scoreValue != null ? b.scoreValue : Grades.tryParseDouble(b.score);
        if (va != null && vb != null && Double.isFinite(va) && Double.isFinite(vb)) {
            return Math.abs(va - vb) < 1e-4;
        }
        String sa = normalizeGradeText(a.score);
        String sb = normalizeGradeText(b.score);
        return sa.equals(sb);
    }

    private static String normalizeGradeText(String s) {
        if (s == null) return "";
        return s.trim().replaceAll("\\s+", " ").toUpperCase(java.util.Locale.ROOT);
    }

    private static Map<String, Grades.CourseGrade> byKey(Grades g) {
        Map<String, Grades.CourseGrade> map = new HashMap<>();
        for (Grades.SemesterGrades s : g.semesters) {
            for (Grades.CourseGrade c : s.courses) {
                map.put(key(s, c), c);
            }
        }
        return map;
    }

    static Set<String> keys(Grades g) {
        return allKeys(g);
    }
}
