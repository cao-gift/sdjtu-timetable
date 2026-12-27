package com.ecut.campus.data;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 成绩数据模型。
 *
 * 结构严格遵循 docs/DATA-SCHEMA.md 的 grades.json 规范，
 * 同时兼容真机 jqGrid tabGrid DOM 抓取（39 列索引映射）。
 */
public final class Grades {

    public static final int SCHEMA_VERSION = 1;

    public static final class Summary {
        public double gpa = 0.0;
        public double weightedScore = 0.0;
        public double totalCredit = 0.0;
        public int passedCount = 0;
        public int failedCount = 0;

        public JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("gpa", round2(gpa));
            o.put("weightedScore", round2(weightedScore));
            o.put("totalCredit", round2(totalCredit));
            o.put("passedCount", passedCount);
            o.put("failedCount", failedCount);
            return o;
        }

        public static Summary fromJson(JSONObject o) {
            Summary s = new Summary();
            if (o == null) return s;
            s.gpa = o.optDouble("gpa", 0.0);
            s.weightedScore = o.optDouble("weightedScore", 0.0);
            s.totalCredit = o.optDouble("totalCredit", 0.0);
            s.passedCount = o.optInt("passedCount", 0);
            s.failedCount = o.optInt("failedCount", 0);
            return s;
        }
    }

    public static final class CourseGrade {
        public String code = "";
        public String name = "";
        public String score = "";
        public Double scoreValue = null;
        public double credit = 0.0;
        public Double gradePoint = null;
        public String nature = "";
        public String examType = "";
        public String teacher = "";
        public String college = "";
        public String category = "";
        public boolean isPassed = true;

        public JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("code", code);
            o.put("name", name);
            o.put("score", score);
            if (scoreValue != null) o.put("scoreValue", round2(scoreValue));
            else o.put("scoreValue", JSONObject.NULL);
            o.put("credit", round2(credit));
            if (gradePoint != null) o.put("gradePoint", round2(gradePoint));
            else o.put("gradePoint", JSONObject.NULL);
            o.put("nature", nature);
            o.put("examType", examType);
            o.put("teacher", teacher);
            o.put("college", college);
            o.put("category", category);
            o.put("isPassed", isPassed);
            return o;
        }

        public static CourseGrade fromJson(JSONObject o) {
            CourseGrade c = new CourseGrade();
            if (o == null) return c;
            c.code = o.optString("code", "").trim();
            c.name = o.optString("name", "");
            c.score = o.optString("score", "");
            if (!o.isNull("scoreValue") && o.has("scoreValue")) {
                double v = o.optDouble("scoreValue", Double.NaN);
                if (!Double.isNaN(v)) c.scoreValue = v;
            }
            c.credit = o.optDouble("credit", 0.0);
            if (!o.isNull("gradePoint") && o.has("gradePoint")) {
                double g = o.optDouble("gradePoint", Double.NaN);
                if (!Double.isNaN(g)) c.gradePoint = g;
            }
            c.nature = o.optString("nature", "");
            c.examType = o.optString("examType", "");
            c.teacher = o.optString("teacher", "");
            c.college = o.optString("college", "");
            c.category = o.optString("category", "");
            boolean passed = evaluatePassed(c.score, c.scoreValue);
            c.isPassed = o.optBoolean("isPassed", passed)
                    || (c.scoreValue == null && passed && (c.score.startsWith("已")
                    || c.score.contains("(") || c.score.contains("（")));
            if (isScorePending(c.score, c.scoreValue)) {
                c.isPassed = false;
                c.gradePoint = null;
            }
            return c;
        }
    }

    public static final class SemesterGrades {
        public String id = "";
        public String name = "";
        public double gpa = 0.0;
        public double weightedScore = 0.0;
        public double totalCredit = 0.0;
        public List<CourseGrade> courses = new ArrayList<>();

        public void recompute() {
            double gpWeightSum = 0.0;
            double gpCreditSum = 0.0;
            double scoreWeightSum = 0.0;
            double scoreCreditSum = 0.0;
            double creditSum = 0.0;
            for (CourseGrade c : courses) {
                double cr = Math.max(0.0, c.credit);
                if (c.isPassed) {
                    creditSum += cr;
                }
                if (c.gradePoint != null && cr > 0) {
                    gpWeightSum += c.gradePoint * cr;
                    gpCreditSum += cr;
                }
                if (c.scoreValue != null && cr > 0) {
                    scoreWeightSum += c.scoreValue * cr;
                    scoreCreditSum += cr;
                }
            }
            this.totalCredit = round2(creditSum);
            this.gpa = gpCreditSum > 0 ? round2(gpWeightSum / gpCreditSum) : 0.0;
            this.weightedScore = scoreCreditSum > 0 ? round2(scoreWeightSum / scoreCreditSum) : 0.0;
        }

        public JSONObject toJson() throws JSONException {
            recompute();
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("name", name);
            o.put("gpa", round2(gpa));
            o.put("weightedScore", round2(weightedScore));
            o.put("totalCredit", round2(totalCredit));
            JSONArray arr = new JSONArray();
            for (CourseGrade c : courses) arr.put(c.toJson());
            o.put("courses", arr);
            return o;
        }

        public static SemesterGrades fromJson(JSONObject o) {
            SemesterGrades s = new SemesterGrades();
            if (o == null) return s;
            s.id = o.optString("id", "");
            s.name = o.optString("name", "");
            s.gpa = o.optDouble("gpa", 0.0);
            s.weightedScore = o.optDouble("weightedScore", 0.0);
            s.totalCredit = o.optDouble("totalCredit", 0.0);
            JSONArray arr = o.optJSONArray("courses");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject co = arr.optJSONObject(i);
                    if (co != null) s.courses.add(CourseGrade.fromJson(co));
                }
            }
            s.recompute();
            return s;
        }
    }

    public String updatedAt = "";
    public Summary summary = new Summary();
    public List<SemesterGrades> semesters = new ArrayList<>();

    public Grades() {}

    public void sortSemestersDescending() {
        semesters.sort((a, b) -> {
            String ia = a.id == null ? "" : a.id;
            String ib = b.id == null ? "" : b.id;
            return ib.compareTo(ia);
        });
    }

    public void recomputeAll() {
        double gpWeightSum = 0.0;
        double gpCreditSum = 0.0;
        double scoreWeightSum = 0.0;
        double scoreCreditSum = 0.0;
        double totalCredit = 0.0;
        int passed = 0;
        int failed = 0;

        for (SemesterGrades sem : semesters) {
            sem.recompute();
            for (CourseGrade c : sem.courses) {
                double cr = Math.max(0.0, c.credit);
                if (c.isPassed) {
                    passed++;
                    totalCredit += cr;
                } else {
                    DisplayStatus st = classifyStatus(c);
                    if (st == DisplayStatus.FAILED || st == DisplayStatus.ABSENT) {
                        failed++;
                    }
                }
                if (c.gradePoint != null && cr > 0) {
                    gpWeightSum += c.gradePoint * cr;
                    gpCreditSum += cr;
                }
                if (c.scoreValue != null && cr > 0) {
                    scoreWeightSum += c.scoreValue * cr;
                    scoreCreditSum += cr;
                }
            }
        }
        summary.totalCredit = round2(totalCredit);
        summary.passedCount = passed;
        summary.failedCount = failed;
        summary.gpa = gpCreditSum > 0 ? round2(gpWeightSum / gpCreditSum) : 0.0;
        summary.weightedScore = scoreCreditSum > 0 ? round2(scoreWeightSum / scoreCreditSum) : 0.0;
        if (updatedAt == null || updatedAt.isEmpty()) {
            updatedAt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(new Date());
        }
    }

    public int totalCourseCount() {
        int n = 0;
        for (SemesterGrades s : semesters) n += s.courses.size();
        return n;
    }

    public JSONObject toJson() throws JSONException {
        recomputeAll();
        JSONObject o = new JSONObject();
        o.put("schemaVersion", SCHEMA_VERSION);
        o.put("updatedAt", updatedAt);
        o.put("summary", summary.toJson());
        JSONArray sa = new JSONArray();
        for (SemesterGrades s : semesters) sa.put(s.toJson());
        o.put("semesters", sa);
        return o;
    }

    public static Grades fromJson(JSONObject o) throws JSONException {
        int ver = o.optInt("schemaVersion", 0);
        if (ver > SCHEMA_VERSION) {
            throw new JSONException("成绩数据版本 " + ver + " 高于当前支持版本 " + SCHEMA_VERSION + "，请升级 App");
        }
        Grades g = new Grades();
        g.updatedAt = o.optString("updatedAt", "");
        JSONObject sum = o.optJSONObject("summary");
        if (sum != null) g.summary = Summary.fromJson(sum);
        JSONArray sa = o.optJSONArray("semesters");
        if (sa != null) {
            for (int i = 0; i < sa.length(); i++) {
                JSONObject so = sa.optJSONObject(i);
                if (so != null) g.semesters.add(SemesterGrades.fromJson(so));
            }
        }
        g.recomputeAll();
        return g;
    }

    public static Grades fromJson(String json) throws JSONException {
        return fromJson(new JSONObject(json));
    }

    /** 成绩展示状态：明确区分已通过、未通过、缓考待考、成绩待公布、缺考、免修，避免缓考误标未通过。 */
    public enum DisplayStatus {
        PASSED,
        FAILED,
        DEFERRED,
        PENDING,
        ABSENT,
        EXEMPT
    }

    public static DisplayStatus classifyStatus(CourseGrade cg) {
        if (cg == null) return DisplayStatus.PENDING;
        String raw = cg.score == null ? "" : cg.score.trim();
        if (raw.contains("免修")) return DisplayStatus.EXEMPT;
        if (raw.replace("缓考通过", "").contains("缓考") || raw.contains("暂缓")) return DisplayStatus.DEFERRED;
        if (isScorePending(raw, cg.scoreValue)) return DisplayStatus.PENDING;
        if (raw.contains("缺考") || raw.contains("旷考")) return DisplayStatus.ABSENT;
        if (cg.scoreValue != null) {
            return cg.scoreValue >= 60.0 ? DisplayStatus.PASSED : DisplayStatus.FAILED;
        }
        return cg.isPassed ? DisplayStatus.PASSED : DisplayStatus.FAILED;
    }

    public static String statusLabel(CourseGrade cg) {
        DisplayStatus st = classifyStatus(cg);
        String raw = cg == null || cg.score == null ? "" : cg.score.trim();
        switch (st) {
            case DEFERRED: return "缓考待考";
            case PENDING: return raw.contains("未录入") ? "尚未录入" : "成绩待公布";
            case ABSENT: return "缺考";
            case EXEMPT: return "免修";
            case FAILED: return "未通过";
            default: return "已通过";
        }
    }

    /** 判断成绩是否尚未正式出分（空白、占位符、缓考、待公布等）。 */
    public static boolean isScorePending(String scoreText, Double scoreVal) {
        if (scoreVal != null) return false;
        if (scoreText == null) return true;
        String s = scoreText.trim();
        if (s.isEmpty() || "-".equals(s) || "--".equals(s) || "—".equals(s) || "无".equals(s)) {
            return true;
        }
        return s.replace("缓考通过", "").contains("缓考") || s.contains("待考") || s.contains("待公布")
                || s.contains("未公布") || s.contains("暂缓") || s.contains("未录入")
                || s.contains("待审核") || s.contains("未发布") || s.contains("未出分")
                || s.endsWith("中") && !s.equals("中");
    }

    public static boolean evaluatePassed(String scoreText, Double scoreVal) {
        if (scoreVal != null) {
            return scoreVal >= 60.0;
        }
        if (isScorePending(scoreText, null)) return false;
        String s = scoreText.trim();
        String upper = s.toUpperCase(Locale.ROOT);
        if (s.contains("不及格") || s.contains("不合格") || s.contains("未通过") || s.contains("未达标")
                || s.contains("缺考") || s.contains("作弊") || s.contains("违纪") || s.contains("取消")
                || "F".equals(upper) || "E".equals(upper) || "NP".equals(upper) || "FAIL".equals(upper)) {
            return false;
        }
        s = s.replaceFirst("\\s*[（(](?:补考|重修|缓考通过|正考|重考)[）)]$", "").trim();
        upper = s.toUpperCase(Locale.ROOT);
        if (s.matches("缓考通过|已通过|已合格|优|优秀|良|良好|中|中等|及格|合格|通过|免修")
                || "P".equals(upper) || "PASS".equals(upper)
                || upper.matches("[ABCD][+-]?")) {
            return true;
        }
        return false;
    }

    public static Double tryParseDouble(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (t.isEmpty()) return null;
        try {
            return Double.parseDouble(t);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
