package com.ecut.campus.data;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 培养方案 × 本地成绩 × 当前课表 联动匹配器（纯 Java，无 Android 依赖）。
 * 优先按课程号（code）精确匹配，兜底按规范化课程名匹配，并保留完整匹配溯源信息
 * （命中学期、课程号、课程名、成绩来源以及老记录缺课号/同名多记录提示）。
 */
public final class PlanProgress {

    public enum Status {
        PASSED,
        IN_PROGRESS,
        FAILED,
        UNTAKEN
    }

    public enum MatchSource {
        GRADES_BY_CODE,
        GRADES_BY_NAME,
        TIMETABLE_BY_CODE,
        TIMETABLE_BY_NAME,
        PLAN_RAW_STATUS,
        NONE
    }

    /** 单条本地成绩或课表候选记录（用于修读状态溯源解释）。 */
    public static final class TraceRecord {
        public final String origin;     // "本地成绩" | "当前课表"
        public final String termId;
        public final String termName;
        public final String code;
        public final String name;
        public final String score;
        public final boolean passed;

        public TraceRecord(String origin, String termId, String termName,
                           String code, String name, String score, boolean passed) {
            this.origin = origin == null ? "" : origin;
            this.termId = termId == null ? "" : termId.trim();
            this.termName = termName == null ? "" : termName.trim();
            this.code = code == null ? "" : code.trim();
            this.name = name == null ? "" : name.trim();
            this.score = score == null ? "" : score.trim();
            this.passed = passed;
        }

        public String termDisplay() {
            if (!termName.isEmpty() && !termName.equals(termId)) {
                return termId.isEmpty() ? termName : termId + "（" + termName + "）";
            }
            return termId.isEmpty() ? "未标明学期" : termId;
        }
    }

    public static final class CourseMatch {
        public final Status status;
        public final String scoreLabel;
        public final MatchSource source;
        public final TraceRecord matchedRecord;
        public final List<TraceRecord> candidates;
        public final boolean legacyMissingCode;

        public CourseMatch(Status status, String scoreLabel) {
            this(status, scoreLabel, MatchSource.NONE, null, Collections.emptyList(), false);
        }

        public CourseMatch(Status status, String scoreLabel, MatchSource source,
                           TraceRecord matchedRecord, List<TraceRecord> candidates,
                           boolean legacyMissingCode) {
            this.status = status;
            this.scoreLabel = scoreLabel == null ? "" : scoreLabel;
            this.source = source == null ? MatchSource.NONE : source;
            this.matchedRecord = matchedRecord;
            this.candidates = candidates == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(candidates));
            this.legacyMissingCode = legacyMissingCode;
        }

        /** 生成清晰可读的匹配依据说明，重点提示老记录缺课号与同名多条候选。 */
        public String explanation() {
            switch (source) {
                case GRADES_BY_CODE:
                    return "按课程号精确匹配到本地成绩";
                case GRADES_BY_NAME:
                    if (legacyMissingCode && candidates.size() > 1) {
                        return "本地成绩记录缺少课程号，按课程名回退匹配（共发现 " + candidates.size() + " 条同名记录，请核对）";
                    }
                    if (legacyMissingCode) {
                        return "本地成绩记录缺少课程号，已按课程名回退匹配";
                    }
                    if (candidates.size() > 1) {
                        return "按课程名匹配到本地成绩（共发现 " + candidates.size() + " 条同名记录，优先展示已通过记录）";
                    }
                    return "课程号未命中，已按课程名匹配到本地成绩";
                case TIMETABLE_BY_CODE:
                    return "按课程号精确匹配到当前学期课表";
                case TIMETABLE_BY_NAME:
                    if (legacyMissingCode) {
                        return "本地课表记录缺少课程号，已按课程名回退匹配";
                    }
                    if (candidates.size() > 1) {
                        return "按课程名匹配到当前学期课表（共 " + candidates.size() + " 条同名课）";
                    }
                    return "按课程名匹配到当前学期课表";
                case PLAN_RAW_STATUS:
                    return "来自教务培养方案原始修读状态文本";
                default:
                    return "暂未在本地成绩或当前课表中匹配到修读记录";
            }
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

    private final Map<String, List<TraceRecord>> passedByCode = new HashMap<>();
    private final Map<String, List<TraceRecord>> passedByName = new HashMap<>();
    private final Map<String, List<TraceRecord>> failedByCode = new HashMap<>();
    private final Map<String, List<TraceRecord>> failedByName = new HashMap<>();
    private final Map<String, List<TraceRecord>> activeByCode = new HashMap<>();
    private final Map<String, List<TraceRecord>> activeByName = new HashMap<>();
    private final Map<String, List<TraceRecord>> pendingByCode = new HashMap<>();
    private final Map<String, List<TraceRecord>> pendingByName = new HashMap<>();
    private final boolean hasLocalData;

    private PlanProgress(Grades grades, Timetable timetable) {
        boolean any = false;
        if (grades != null && grades.semesters != null) {
            for (Grades.SemesterGrades sem : grades.semesters) {
                if (sem == null || sem.courses == null) continue;
                String termId = sem.id == null ? "" : sem.id;
                String termName = sem.name == null ? "" : sem.name;
                for (Grades.CourseGrade cg : sem.courses) {
                    if (cg == null) continue;
                    any = true;
                    String code = normCode(cg.code);
                    String name = normName(cg.name);
                    TraceRecord rec = new TraceRecord("本地成绩", termId, termName,
                            cg.code, cg.name, cg.score, cg.isPassed);
                    Grades.DisplayStatus status = Grades.classifyStatus(cg);
                    if (status == Grades.DisplayStatus.DEFERRED || status == Grades.DisplayStatus.PENDING) {
                        if (!code.isEmpty()) addTo(pendingByCode, code, rec);
                        if (!name.isEmpty()) addTo(pendingByName, name, rec);
                    } else if (cg.isPassed) {
                        if (!code.isEmpty()) addTo(passedByCode, code, rec);
                        if (!name.isEmpty()) addTo(passedByName, name, rec);
                    } else {
                        if (!code.isEmpty()) addTo(failedByCode, code, rec);
                        if (!name.isEmpty()) addTo(failedByName, name, rec);
                    }
                }
            }
        }
        if (timetable != null && timetable.courses != null) {
            String termId = timetable.semester == null ? "" : timetable.semester.id;
            String termName = timetable.semester == null ? "" : timetable.semester.name;
            for (Timetable.Course c : timetable.courses) {
                if (c == null) continue;
                any = true;
                String code = normCode(c.code);
                String name = normName(c.name);
                TraceRecord rec = new TraceRecord("当前课表", termId, termName,
                        c.code, c.name, "修读中", false);
                if (!code.isEmpty()) addTo(activeByCode, code, rec);
                if (!name.isEmpty()) addTo(activeByName, name, rec);
            }
        }
        this.hasLocalData = any;
    }

    private static void addTo(Map<String, List<TraceRecord>> map, String key, TraceRecord rec) {
        map.computeIfAbsent(key, k -> new ArrayList<>()).add(rec);
    }

    public static PlanProgress index(Grades grades, Timetable timetable) {
        return new PlanProgress(grades, timetable);
    }

    /** 判定单门培养方案课程的综合修读状态并附带完整溯源（课程号精确匹配 > 缺课号老记录同名回退 > 教务原状态文本）。 */
    public CourseMatch match(String code, String name, String rawStatus) {
        String c = normCode(code);
        String n = normName(name);

        // 1. 先完成按课程号的精确匹配（已通过 > 修读中 > 未通过），避免同名异号课程互相借分
        if (!c.isEmpty()) {
            List<TraceRecord> passedCodeList = passedByCode.get(c);
            if (passedCodeList != null && !passedCodeList.isEmpty()) {
                TraceRecord best = passedCodeList.get(0);
                String sc = best.score.isEmpty() ? "已通过" : best.score;
                return new CourseMatch(Status.PASSED, sc, MatchSource.GRADES_BY_CODE,
                        best, passedCodeList, false);
            }
            List<TraceRecord> pending = pendingByCode.get(c);
            if (pending != null && !pending.isEmpty()) {
                return new CourseMatch(Status.IN_PROGRESS, pendingLabel(pending.get(0)), MatchSource.GRADES_BY_CODE,
                        pending.get(0), pending, false);
            }
            List<TraceRecord> activeCodeList = activeByCode.get(c);
            if (activeCodeList != null && !activeCodeList.isEmpty()) {
                return new CourseMatch(Status.IN_PROGRESS, "修读中", MatchSource.TIMETABLE_BY_CODE,
                        activeCodeList.get(0), activeCodeList, false);
            }
            List<TraceRecord> failedCodeList = failedByCode.get(c);
            if (failedCodeList != null && !failedCodeList.isEmpty()) {
                TraceRecord best = failedCodeList.get(0);
                String sc = best.score.isEmpty() ? "未通过" : best.score;
                return new CourseMatch(Status.FAILED, sc, MatchSource.GRADES_BY_CODE,
                        best, failedCodeList, false);
            }
        }

        // 2. 同名回退：若方案有课程号，仅回退匹配缺课号的老记录，禁止借用其他明确不同课号的同名课
        if (!n.isEmpty()) {
            TraceRecord passedByNameHit = pickNameCandidate(passedByName.get(n), c);
            if (passedByNameHit != null) {
                String sc = passedByNameHit.score.isEmpty() ? "已通过" : passedByNameHit.score;
                return new CourseMatch(Status.PASSED, sc, MatchSource.GRADES_BY_NAME,
                        passedByNameHit, combineSameName(n), passedByNameHit.code.isEmpty());
            }
            TraceRecord pending = pickNameCandidate(pendingByName.get(n), c);
            if (pending != null) {
                return new CourseMatch(Status.IN_PROGRESS, pendingLabel(pending), MatchSource.GRADES_BY_NAME,
                        pending, combineSameName(n), pending.code.isEmpty());
            }
            TraceRecord activeByNameHit = pickNameCandidate(activeByName.get(n), c);
            if (activeByNameHit != null) {
                return new CourseMatch(Status.IN_PROGRESS, "修读中", MatchSource.TIMETABLE_BY_NAME,
                        activeByNameHit, combineSameName(n), activeByNameHit.code.isEmpty());
            }
            TraceRecord failedByNameHit = pickNameCandidate(failedByName.get(n), c);
            if (failedByNameHit != null) {
                String sc = failedByNameHit.score.isEmpty() ? "未通过" : failedByNameHit.score;
                return new CourseMatch(Status.FAILED, sc, MatchSource.GRADES_BY_NAME,
                        failedByNameHit, combineSameName(n), failedByNameHit.code.isEmpty());
            }
        }

        // 3. 培养方案原始修读状态文本：先判否定词再判肯定词，避免「未通过」误命中「通过」
        String raw = rawStatus == null ? "" : rawStatus.trim();
        if (!raw.isEmpty()) {
            if (raw.contains("未通过") || raw.contains("不及格") || raw.contains("不合格")
                    || raw.contains("挂科") || raw.contains("未达标")) {
                return new CourseMatch(Status.FAILED, raw, MatchSource.PLAN_RAW_STATUS, null,
                        Collections.emptyList(), false);
            }
            if (raw.contains("未修") || raw.contains("未选") || raw.contains("待修")) {
                return new CourseMatch(Status.UNTAKEN, raw, MatchSource.PLAN_RAW_STATUS, null,
                        Collections.emptyList(), false);
            }
            if (raw.contains("在修") || raw.contains("修读中") || raw.contains("选修中")) {
                return new CourseMatch(Status.IN_PROGRESS, raw, MatchSource.PLAN_RAW_STATUS, null,
                        Collections.emptyList(), false);
            }
            if (raw.contains("已修") || raw.contains("通过") || raw.contains("免修") || raw.contains("合格")) {
                return new CourseMatch(Status.PASSED, raw, MatchSource.PLAN_RAW_STATUS, null,
                        Collections.emptyList(), false);
            }
        }
        return new CourseMatch(Status.UNTAKEN, "", MatchSource.NONE, null, Collections.emptyList(), false);
    }

    /** 同名回退：方案有课号时只匹配缺课号的老记录，拒绝编号明确冲突的同名课。 */
    private static String pendingLabel(TraceRecord record) {
        return record.score.isEmpty() ? "成绩待公布" : record.score;
    }

    private static TraceRecord pickNameCandidate(List<TraceRecord> list, String planNormCode) {
        if (list == null || list.isEmpty()) return null;
        if (!planNormCode.isEmpty()) {
            for (TraceRecord r : list) {
                if (r.code.isEmpty()) return r;
            }
            return null;
        }
        return list.get(0);
    }

    private List<TraceRecord> combineSameName(String normName) {
        List<TraceRecord> all = new ArrayList<>();
        List<TraceRecord> p = passedByName.get(normName);
        if (p != null) all.addAll(p);
        if (pendingByName.containsKey(normName)) all.addAll(pendingByName.get(normName));
        List<TraceRecord> a = activeByName.get(normName);
        if (a != null) all.addAll(a);
        List<TraceRecord> f = failedByName.get(normName);
        if (f != null) all.addAll(f);
        return all;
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
