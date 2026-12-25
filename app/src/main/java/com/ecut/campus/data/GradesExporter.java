package com.ecut.campus.data;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 学业成绩导出器（纯 Java，无 Android 依赖，便于 JVM 单测）。
 *
 * 支持导出包含 GPA、加权平均分、各学期汇总与逐门成绩的：
 * 1. Excel 表格（.xlsx，微信文件传输助手 / WPS / Excel 可直接打开，自适应列宽不截断）
 * 2. CSV 表格（带 UTF-8 BOM）与纯文本成绩单（微信文字分享）
 */
public final class GradesExporter {

    private static final String UTF8_BOM = "\uFEFF";
    public static final String MIME_XLSX = XlsxWriter.MIME_XLSX;

    private GradesExporter() {}

    private static final class Scope {
        final String label;
        final boolean allSemesters;
        final double gpa;
        final double weightedScore;
        final double totalCredit;
        final int passedCount;
        final int failedCount;
        final List<Grades.SemesterGrades> semesters;
        final List<TaggedCourse> rows;

        Scope(String label, boolean allSemesters, double gpa, double weightedScore,
              double totalCredit, int passedCount, int failedCount,
              List<Grades.SemesterGrades> semesters, List<TaggedCourse> rows) {
            this.label = label;
            this.allSemesters = allSemesters;
            this.gpa = gpa;
            this.weightedScore = weightedScore;
            this.totalCredit = totalCredit;
            this.passedCount = passedCount;
            this.failedCount = failedCount;
            this.semesters = semesters;
            this.rows = rows;
        }
    }

    private static final class TaggedCourse {
        final String semesterId;
        final Grades.CourseGrade course;

        TaggedCourse(String semesterId, Grades.CourseGrade course) {
            this.semesterId = semesterId == null ? "" : semesterId;
            this.course = course;
        }
    }

    /** 导出范围可读标签（「全部学期」或具体学期 ID）。 */
    public static String scopeLabel(Grades grades, String semesterFilter) {
        if (semesterFilter == null || semesterFilter.isEmpty() || "ALL".equals(semesterFilter)) {
            return "全部学期";
        }
        if (grades != null) {
            for (Grades.SemesterGrades s : grades.semesters) {
                if (semesterFilter.equals(s.id)) {
                    return s.id;
                }
            }
        }
        return semesterFilter;
    }

    /** 生成可读的中文默认文件名（过滤系统非法路径字符）。 */
    public static String suggestedFileName(String semesterFilter, String ext, String dateStamp) {
        String scope = (semesterFilter == null || semesterFilter.isEmpty() || "ALL".equals(semesterFilter))
                ? "全部学期"
                : semesterFilter.trim().replaceAll("[\\\\/:*?\"<>|\\s]+", "");
        if (scope.isEmpty()) scope = "全部学期";
        String stamp = dateStamp == null ? "" : dateStamp.replaceAll("[^0-9_-]", "");
        String cleanExt = (ext == null || ext.isEmpty()) ? "xlsx" : ext.replaceAll("[^A-Za-z0-9]", "");
        return stamp.isEmpty()
                ? "学业成绩_" + scope + "." + cleanExt
                : "学业成绩_" + scope + "_" + stamp + "." + cleanExt;
    }

    /** 导出标准 Excel (.xlsx) 字节数组，微信可直接打开预览；范围内无课程时返回空数组。 */
    public static byte[] toXlsx(Grades grades, String semesterFilter, int sortMode, String exportedAt) {
        Scope sc = resolveScope(grades, semesterFilter, sortMode);
        if (sc == null || sc.rows.isEmpty()) return new byte[0];

        XlsxWriter wb = new XlsxWriter();
        XlsxWriter.Sheet sheet = wb.addSheet("学业成绩")
                .minColumnWidths(14, 14, 24, 14, 9, 10, 9, 12, 10);

        sheet.addTitleRow("驴驴课表 · 学业成绩单（仅供参考）", 9);
        sheet.addRow(22.0, false,
                XlsxWriter.Cell.text("导出范围", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.text(sc.label, XlsxWriter.STYLE_SUMMARY_TEXT),
                XlsxWriter.Cell.text("导出时间", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.text(safe(exportedAt), XlsxWriter.STYLE_SUMMARY_TEXT));
        sheet.addRow(22.0, false,
                XlsxWriter.Cell.text("GPA", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.number(sc.gpa, XlsxWriter.STYLE_SUMMARY_NUM_2),
                XlsxWriter.Cell.text("加权平均分", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.number(sc.weightedScore, XlsxWriter.STYLE_SUMMARY_NUM_1),
                XlsxWriter.Cell.text("已修学分", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.number(sc.totalCredit, XlsxWriter.STYLE_SUMMARY_NUM_1),
                XlsxWriter.Cell.text("课程门数", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.integer(sc.rows.size(), XlsxWriter.STYLE_NUM_INT),
                XlsxWriter.Cell.text("通过 " + sc.passedCount + " / 未通过 " + sc.failedCount, XlsxWriter.STYLE_CELL));

        if (sc.allSemesters && sc.semesters.size() > 1) {
            sheet.addBlankRow();
            sheet.addSectionRow("各学期汇总", 5);
            sheet.addHeaderRow("学期", "GPA", "加权平均分", "已修学分", "课程门数");
            for (Grades.SemesterGrades s : sc.semesters) {
                sheet.addRow(20.0, false,
                        XlsxWriter.Cell.text(safe(s.id), XlsxWriter.STYLE_CELL),
                        XlsxWriter.Cell.number(s.gpa, XlsxWriter.STYLE_NUM_2),
                        XlsxWriter.Cell.number(s.weightedScore, XlsxWriter.STYLE_NUM_1),
                        XlsxWriter.Cell.number(s.totalCredit, XlsxWriter.STYLE_NUM_1),
                        XlsxWriter.Cell.integer(s.courses.size(), XlsxWriter.STYLE_NUM_INT));
            }
        }

        sheet.addBlankRow();
        sheet.addSectionRow("成绩明细", 9);
        sheet.addHeaderRow("学期", "课程编号", "课程名称", "课程性质", "学分", "成绩", "绩点", "考核方式", "是否通过");
        for (TaggedCourse tc : sc.rows) {
            Grades.CourseGrade c = tc.course;
            String scoreStr = safe(c.score);
            XlsxWriter.Cell scoreCell = parsePureNumber(scoreStr) != null
                    ? XlsxWriter.Cell.number(parsePureNumber(scoreStr),
                    scoreStr.contains(".") ? XlsxWriter.STYLE_NUM_1 : XlsxWriter.STYLE_NUM_INT)
                    : XlsxWriter.Cell.text(scoreStr, XlsxWriter.STYLE_CELL);
            XlsxWriter.Cell gpCell = c.gradePoint != null
                    ? XlsxWriter.Cell.number(c.gradePoint, XlsxWriter.STYLE_NUM_2)
                    : XlsxWriter.Cell.text("", XlsxWriter.STYLE_CELL);
            Grades.DisplayStatus st = Grades.classifyStatus(c);
            String stLabel = Grades.statusLabel(c);
            int stStyle = (st == Grades.DisplayStatus.PASSED || st == Grades.DisplayStatus.EXEMPT)
                    ? XlsxWriter.STYLE_STATUS_OK
                    : ((st == Grades.DisplayStatus.FAILED || st == Grades.DisplayStatus.ABSENT)
                    ? XlsxWriter.STYLE_STATUS_FAIL : XlsxWriter.STYLE_CELL);
            sheet.addRow(20.0, false,
                    XlsxWriter.Cell.text(tc.semesterId, XlsxWriter.STYLE_CELL),
                    XlsxWriter.Cell.text(safe(c.code), XlsxWriter.STYLE_CELL),
                    XlsxWriter.Cell.text(safe(c.name), XlsxWriter.STYLE_CELL),
                    XlsxWriter.Cell.text(safe(c.nature), XlsxWriter.STYLE_CELL),
                    XlsxWriter.Cell.number(c.credit, XlsxWriter.STYLE_NUM_1),
                    scoreCell,
                    gpCell,
                    XlsxWriter.Cell.text(safe(c.examType), XlsxWriter.STYLE_CELL),
                    XlsxWriter.Cell.text(stLabel, stStyle));
        }
        return wb.toBytes();
    }

    /** 导出带 UTF-8 BOM 的 CSV 表格文本；范围内无课程时返回空串。 */
    public static String toCsv(Grades grades, String semesterFilter, int sortMode, String exportedAt) {
        Scope sc = resolveScope(grades, semesterFilter, sortMode);
        if (sc == null || sc.rows.isEmpty()) return "";

        StringBuilder sb = new StringBuilder();
        sb.append(UTF8_BOM);
        csvRow(sb, "驴驴课表 · 学业成绩单（仅供参考）");
        csvRow(sb, "导出范围", sc.label, "导出时间", safe(exportedAt));
        csvRow(sb,
                "GPA", fmt2(sc.gpa),
                "加权平均分", fmt1(sc.weightedScore),
                "已修学分", fmt1(sc.totalCredit),
                "课程门数", String.valueOf(sc.rows.size()),
                "通过", String.valueOf(sc.passedCount),
                "未通过", String.valueOf(sc.failedCount));

        if (sc.allSemesters && sc.semesters.size() > 1) {
            sb.append("\r\n");
            csvRow(sb, "各学期汇总");
            csvRow(sb, "学期", "GPA", "加权平均分", "已修学分", "课程门数");
            for (Grades.SemesterGrades s : sc.semesters) {
                csvRow(sb,
                        safe(s.id),
                        fmt2(s.gpa),
                        fmt1(s.weightedScore),
                        fmt1(s.totalCredit),
                        String.valueOf(s.courses.size()));
            }
        }

        sb.append("\r\n");
        csvRow(sb, "成绩明细");
        csvRow(sb, "学期", "课程编号", "课程名称", "课程性质", "学分", "成绩", "绩点", "考核方式", "是否通过");
        for (TaggedCourse tc : sc.rows) {
            Grades.CourseGrade c = tc.course;
            csvRow(sb,
                    tc.semesterId,
                    safe(c.code),
                    safe(c.name),
                    safe(c.nature),
                    fmtCredit(c.credit),
                    safe(c.score),
                    c.gradePoint != null ? fmt2(c.gradePoint) : "",
                    safe(c.examType),
                    Grades.statusLabel(c));
        }
        return sb.toString();
    }

    /** 导出适合微信文字分享或 TXT 预览的纯文本成绩单；范围内无课程时返回空串。 */
    public static String toPlainText(Grades grades, String semesterFilter, int sortMode, String exportedAt) {
        Scope sc = resolveScope(grades, semesterFilter, sortMode);
        if (sc == null || sc.rows.isEmpty()) return "";

        StringBuilder sb = new StringBuilder();
        sb.append("【学业成绩单 · ").append(sc.label).append("】\n");
        sb.append("GPA：").append(fmt2(sc.gpa))
                .append("  |  加权平均分：").append(fmt1(sc.weightedScore)).append('\n');
        sb.append("已修学分：").append(fmt1(sc.totalCredit))
                .append("  |  共 ").append(sc.rows.size()).append(" 门");
        if (sc.failedCount > 0) {
            sb.append("（通过 ").append(sc.passedCount).append(" · 未通过 ").append(sc.failedCount).append("）");
        } else {
            sb.append("（全部通过）");
        }
        sb.append('\n');
        if (exportedAt != null && !exportedAt.trim().isEmpty()) {
            sb.append("导出时间：").append(exportedAt.trim()).append("（仅供参考）\n");
        } else {
            sb.append("仅供参考\n");
        }

        if (sc.allSemesters && sc.semesters.size() > 1) {
            sb.append("\n── 各学期 GPA 汇总 ──\n");
            for (Grades.SemesterGrades s : sc.semesters) {
                sb.append(safe(s.id))
                        .append("  ·  GPA ").append(fmt2(s.gpa))
                        .append("  ·  加权 ").append(fmt1(s.weightedScore))
                        .append("  ·  ").append(fmt1(s.totalCredit)).append(" 学分（")
                        .append(s.courses.size()).append(" 门）\n");
            }
        }

        if (sc.allSemesters && sortMode == GradeSort.DEFAULT) {
            for (Grades.SemesterGrades s : sc.semesters) {
                sb.append("\n── ").append(safe(s.id))
                        .append("（GPA ").append(fmt2(s.gpa))
                        .append(" · 加权 ").append(fmt1(s.weightedScore))
                        .append("）──\n");
                int idx = 0;
                for (Grades.CourseGrade c : s.courses) {
                    idx++;
                    appendCourseLine(sb, idx, c, null);
                }
            }
        } else {
            String sortNote = sortMode == GradeSort.SCORE_DESC ? "（按分数降序）"
                    : (sortMode == GradeSort.SCORE_ASC ? "（按分数升序）" : "");
            sb.append("\n── 成绩明细").append(sortNote).append(" ──\n");
            int idx = 0;
            for (TaggedCourse tc : sc.rows) {
                idx++;
                appendCourseLine(sb, idx, tc.course, sc.allSemesters ? tc.semesterId : null);
            }
        }
        return sb.toString();
    }

    private static void appendCourseLine(StringBuilder sb, int idx, Grades.CourseGrade c, String semTag) {
        String gp = c.gradePoint != null ? fmt2(c.gradePoint) : "—";
        String score = safe(c.score).isEmpty() ? "—" : safe(c.score);
        String nature = safe(c.nature);
        sb.append(String.format(Locale.US, "%02d. ", idx))
                .append(safe(c.name))
                .append("  |  成绩 ").append(score)
                .append("  |  绩点 ").append(gp)
                .append("  |  ").append(fmtCredit(c.credit)).append(" 学分");
        if (!nature.isEmpty()) sb.append("  |  ").append(nature);
        Grades.DisplayStatus st = Grades.classifyStatus(c);
        if (st != Grades.DisplayStatus.PASSED && st != Grades.DisplayStatus.EXEMPT) {
            sb.append("  |  ").append(Grades.statusLabel(c));
        }
        if (semTag != null && !semTag.isEmpty()) sb.append("  [").append(semTag).append(']');
        sb.append('\n');
    }

    private static Scope resolveScope(Grades grades, String semesterFilter, int sortMode) {
        if (grades == null || grades.semesters == null || grades.semesters.isEmpty()) return null;
        grades.recomputeAll();
        boolean isAll = semesterFilter == null || semesterFilter.isEmpty() || "ALL".equals(semesterFilter);

        List<Grades.SemesterGrades> activeSemesters = new ArrayList<>();
        if (isAll) {
            for (Grades.SemesterGrades s : grades.semesters) {
                if (s != null && s.courses != null && !s.courses.isEmpty()) {
                    s.recompute();
                    activeSemesters.add(s);
                }
            }
        } else {
            for (Grades.SemesterGrades s : grades.semesters) {
                if (s != null && semesterFilter.equals(s.id) && s.courses != null && !s.courses.isEmpty()) {
                    s.recompute();
                    activeSemesters.add(s);
                    break;
                }
            }
            if (activeSemesters.isEmpty()) return null;
        }
        if (activeSemesters.isEmpty()) return null;

        List<TaggedCourse> rows = new ArrayList<>();
        int passed = 0, failed = 0;
        for (Grades.SemesterGrades s : activeSemesters) {
            for (Grades.CourseGrade c : s.courses) {
                if (c == null) continue;
                rows.add(new TaggedCourse(s.id, c));
                if (c.isPassed) passed++;
                else {
                    Grades.DisplayStatus st = Grades.classifyStatus(c);
                    if (st == Grades.DisplayStatus.FAILED || st == Grades.DisplayStatus.ABSENT) failed++;
                }
            }
        }
        if (rows.isEmpty()) return null;

        if (sortMode != GradeSort.DEFAULT && rows.size() > 1) {
            rows.sort((ta, tb) -> compareCourses(ta.course, tb.course, sortMode));
        }

        double gpa, weighted, credit;
        String label;
        if (isAll) {
            gpa = grades.summary.gpa;
            weighted = grades.summary.weightedScore;
            credit = grades.summary.totalCredit;
            label = "全部学期";
        } else {
            Grades.SemesterGrades s = activeSemesters.get(0);
            gpa = s.gpa;
            weighted = s.weightedScore;
            credit = s.totalCredit;
            label = safe(s.id);
        }
        return new Scope(label, isAll, gpa, weighted, credit, passed, failed, activeSemesters, rows);
    }

    private static int compareCourses(Grades.CourseGrade a, Grades.CourseGrade b, int mode) {
        double ra = GradeSort.rankOf(a);
        double rb = GradeSort.rankOf(b);
        int cmp = mode == GradeSort.SCORE_DESC ? Double.compare(rb, ra) : Double.compare(ra, rb);
        if (cmp != 0) return cmp;
        double ga = a.gradePoint != null ? a.gradePoint : -1.0;
        double gb = b.gradePoint != null ? b.gradePoint : -1.0;
        cmp = mode == GradeSort.SCORE_DESC ? Double.compare(gb, ga) : Double.compare(ga, gb);
        if (cmp != 0) return cmp;
        cmp = Double.compare(b.credit, a.credit);
        if (cmp != 0) return cmp;
        return safe(a.name).compareTo(safe(b.name));
    }

    private static void csvRow(StringBuilder sb, String... cols) {
        for (int i = 0; i < cols.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(csvCell(cols[i]));
        }
        sb.append("\r\n");
    }

    private static String csvCell(String raw) {
        String s = raw == null ? "" : raw;
        // 防止 Excel/WPS 将以 =/+/-/@/Tab/CR 开头的字段（含真实待出分占位符 "-" / "--"）误解析为公式
        if (!s.isEmpty()) {
            char first = s.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
                s = "'" + s;
            }
        }
        if (s.indexOf(',') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    private static Double parsePureNumber(String s) {
        if (s == null || !s.matches("^[0-9]+(?:\\.[0-9]+)?$")) return null;
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String safe(String s) { return s == null ? "" : s.trim(); }

    private static String fmt2(double v) { return String.format(Locale.US, "%.2f", v); }

    private static String fmt1(double v) { return String.format(Locale.US, "%.1f", v); }

    private static String fmtCredit(double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-6) {
            return String.format(Locale.US, "%.1f", v);
        }
        return String.format(Locale.US, "%.2f", v).replaceAll("0+$", "").replaceAll("\\.$", "");
    }
}
