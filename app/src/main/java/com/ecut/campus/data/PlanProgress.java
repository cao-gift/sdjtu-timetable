package com.ecut.campus.data;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 培养方案 × 本地成绩 × 当前课表 联动匹配器（纯 Java，无 Android 依赖）。
 * 优先按课程号（code）精确匹配，兜底按规范化课程名匹配，避免因强智方案页缺少修读列导致无法估算毕业学分进度。
 */
public final class PlanProgress {

    public enum Status {
        PASSED,
        IN_PROGRESS,
        FAILED,
        UNTAKEN
    }

    public static final class CourseMatch {
        public final Status status;
        public final String scoreLabel;

        public CourseMatch(Status status, String scoreLabel) {
            this.status = status;
            this.scoreLabel = scoreLabel == null ? "" : scoreLabel;
        }
    }

    public static final class Summary {
        public final int totalCourses;
        public final double totalCredits;
        public final double earnedCredits;
        public final double inProgressCredits;
        public final int passedCount;
        public final int inProgressCount;
        public final int untakenCount;
        public final int requiredCount;
        public final boolean linkedLocalData;

        public Summary(int totalCourses, double totalCredits, double earnedCredits, double inProgressCredits,
                       int passedCount, int inProgressCount, int untakenCount, int requiredCount,
                       boolean linkedLocalData) {
            this.totalCourses = totalCourses;
            this.totalCredits = totalCredits;
            this.earnedCredits = earnedCredits;
            this.inProgressCredits = inProgressCredits;
            this.passedCount = passedCount;
            this.inProgressCount = inProgressCount;
            this.untakenCount = untakenCount;
            this.requiredCount = requiredCount;
            this.linkedLocalData = linkedLocalData;
        }

        public double completionRatio() {
            if (totalCredits <= 0.0) return 0.0;
            return Math.max(0.0, Math.min(1.0, earnedCredits / totalCredits));
        }
    }

    private final Map<String, Grades.CourseGrade> passedByCode = new HashMap<>();
    private final Map<String, Grades.CourseGrade> passedByName = new HashMap<>();
    private final Map<String, Grades.CourseGrade> failedByCode = new HashMap<>();
    private final Map<String, Grades.CourseGrade> failedByName = new HashMap<>();
    private final Set<String> activeCodes = new HashSet<>();
    private final Set<String> activeNames = new HashSet<>();
    private final boolean hasLocalData;

    private PlanProgress(Grades grades, Timetable timetable) {
        boolean any = false;
        if (grades != null && grades.semesters != null) {
            for (Grades.SemesterGrades sem : grades.semesters) {
                if (sem == null || sem.courses == null) continue;
                for (Grades.CourseGrade cg : sem.courses) {
                    if (cg == null) continue;
                    any = true;
                    String code = normCode(cg.code);
                    String name = normName(cg.name);
                    if (cg.isPassed) {
                        if (!code.isEmpty()) passedByCode.putIfAbsent(code, cg);
                        if (!name.isEmpty()) passedByName.putIfAbsent(name, cg);
                    } else {
                        if (!code.isEmpty()) failedByCode.putIfAbsent(code, cg);
                        if (!name.isEmpty()) failedByName.putIfAbsent(name, cg);
                    }
                }
            }
        }
        if (timetable != null && timetable.courses != null) {
            for (Timetable.Course c : timetable.courses) {
                if (c == null) continue;
                any = true;
                String code = normCode(c.code);
                String name = normName(c.name);
                if (!code.isEmpty()) activeCodes.add(code);
                if (!name.isEmpty()) activeNames.add(name);
            }
        }
        this.hasLocalData = any;
    }

    public static PlanProgress index(Grades grades, Timetable timetable) {
        return new PlanProgress(grades, timetable);
    }

    /** 判定单门培养方案课程的综合修读状态（本地成绩 > 当前在读课表 > 教务原状态文本）。 */
    public CourseMatch match(String code, String name, String rawStatus) {
        String c = normCode(code);
        String n = normName(name);

        Grades.CourseGrade passed = !c.isEmpty() ? passedByCode.get(c) : null;
        if (passed == null && !n.isEmpty()) passed = passedByName.get(n);
        if (passed != null) {
            String sc = passed.score == null ? "" : passed.score.trim();
            return new CourseMatch(Status.PASSED, sc.isEmpty() ? "已通过" : sc);
        }

        if ((!c.isEmpty() && activeCodes.contains(c)) || (!n.isEmpty() && activeNames.contains(n))) {
            return new CourseMatch(Status.IN_PROGRESS, "修读中");
        }

        Grades.CourseGrade failed = !c.isEmpty() ? failedByCode.get(c) : null;
        if (failed == null && !n.isEmpty()) failed = failedByName.get(n);
        if (failed != null) {
            String sc = failed.score == null ? "" : failed.score.trim();
            return new CourseMatch(Status.FAILED, sc.isEmpty() ? "未通过" : sc);
        }

        String raw = rawStatus == null ? "" : rawStatus.trim();
        if (raw.contains("已修") || raw.contains("通过") || raw.contains("免修")) {
            return new CourseMatch(Status.PASSED, raw);
        }
        if (raw.contains("在修") || raw.contains("修读中") || raw.contains("选修中")) {
            return new CourseMatch(Status.IN_PROGRESS, raw);
        }
        return new CourseMatch(Status.UNTAKEN, "");
    }

    /** 汇总整份培养方案的毕业学分完成度。 */
    public Summary summarize(JSONArray courses) {
        int totalCourses = 0;
        double totalCredits = 0.0;
        double earnedCredits = 0.0;
        double inProgressCredits = 0.0;
        int passedCount = 0;
        int inProgressCount = 0;
        int untakenCount = 0;
        int requiredCount = 0;
        if (courses != null) {
            for (int i = 0; i < courses.length(); i++) {
                JSONObject c = courses.optJSONObject(i);
                if (c == null) continue;
                totalCourses++;
                double cr = SdjtuStudyFormat.parseCredit(c.optString("credit"));
                totalCredits += cr;
                String nature = c.optString("nature") + c.optString("kind") + c.optString("system");
                if (nature.contains("必修")) requiredCount++;
                CourseMatch m = match(c.optString("code"), c.optString("name"), c.optString("status"));
                if (m.status == Status.PASSED) {
                    passedCount++;
                    earnedCredits += cr;
                } else if (m.status == Status.IN_PROGRESS) {
                    inProgressCount++;
                    inProgressCredits += cr;
                } else {
                    untakenCount++;
                }
            }
        }
        return new Summary(totalCourses, round1(totalCredits), round1(earnedCredits), round1(inProgressCredits),
                passedCount, inProgressCount, untakenCount, requiredCount, hasLocalData);
    }

    private static String normCode(String code) {
        if (code == null) return "";
        return code.trim().toUpperCase(Locale.ROOT);
    }

    /** 兼容全半角括号与大小写差异（如「大学英语（二）」与「大学英语(二)」）。 */
    static String normName(String name) {
        return CourseColorAssigner.normalizeName(name)
                .replace('（', '(')
                .replace('）', ')')
                .replace('－', '-')
                .toLowerCase(Locale.ROOT);
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }
}
