package com.ecut.campus.data;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** 学业成绩与 GPA 导出器单元测试（CSV / 纯文本 / 筛选 / 排序 / 空态）。 */
public class GradesExporterTest {

    private static Grades.CourseGrade course(String code, String name, String score, Double val,
                                             double credit, Double gp, String nature, String examType, boolean passed) {
        Grades.CourseGrade c = new Grades.CourseGrade();
        c.code = code;
        c.name = name;
        c.score = score;
        c.scoreValue = val;
        c.credit = credit;
        c.gradePoint = gp;
        c.nature = nature;
        c.examType = examType;
        c.isPassed = passed;
        return c;
    }

    private static Grades sampleGrades() {
        Grades g = new Grades();

        Grades.SemesterGrades s2 = new Grades.SemesterGrades();
        s2.id = "2026-2027-1";
        s2.name = "2026-2027 学年第一学期";
        s2.courses.add(course("M101", "高等数学A", "92", 92.0, 4.0, 4.2, "必修", "考试", true));
        s2.courses.add(course("E102", "大学英语,口语", "优秀", null, 2.0, null, "必修", "考查", true));

        Grades.SemesterGrades s1 = new Grades.SemesterGrades();
        s1.id = "2025-2026-2";
        s1.name = "2025-2026 学年第二学期";
        s1.courses.add(course("P201", "大学物理", "78", 78.0, 3.0, 2.8, "必修", "考试", true));
        s1.courses.add(course("C202", "程序\"设计\"", "55", 55.0, 2.0, 0.0, "限选", "考试", false));

        g.semesters.add(s2);
        g.semesters.add(s1);
        g.recomputeAll();
        return g;
    }

    @Test
    public void exportsAllSemestersCsvWithBomGpaSummaryAndEscaping() {
        Grades g = sampleGrades();
        String csv = GradesExporter.toCsv(g, "ALL", GradeSort.DEFAULT, "2026-12-10 20:50");
        assertTrue(csv.startsWith("\uFEFF"));
        assertTrue(csv.contains("导出范围,全部学期"));
        assertTrue(csv.contains("GPA,2.80"));
        assertTrue(csv.contains("加权平均分,79.1"));
        assertTrue(csv.contains("各学期汇总"));
        assertTrue(csv.contains("2026-2027-1,4.20,92.0,6.0,2"));
        assertTrue(csv.contains("2025-2026-2,1.68,68.8,3.0,2"));
        // 含逗号与引号的课程名按 RFC 4180 转义
        assertTrue(csv.contains("\"大学英语,口语\""));
        assertTrue(csv.contains("\"程序\"\"设计\"\"\""));
        assertTrue(csv.contains("未通过"));
    }

    @Test
    public void exportsSingleSemesterAndHonorsScoreSorting() {
        Grades g = sampleGrades();
        String txt = GradesExporter.toPlainText(g, "2025-2026-2", GradeSort.SCORE_ASC, "2026-12-10 20:50");
        assertTrue(txt.contains("【学业成绩单 · 2025-2026-2】"));
        assertTrue(txt.contains("GPA：1.68"));
        assertTrue(txt.contains("加权平均分：68.8"));
        assertFalse(txt.contains("高等数学A"));
        // 升序：55 分在 78 分之前
        int posLow = txt.indexOf("程序\"设计\"");
        int posHigh = txt.indexOf("大学物理");
        assertTrue(posLow > 0 && posHigh > posLow);
    }

    @Test
    public void exportsAllSemestersPlainTextWithPerSemesterGpaAndAllCourses() {
        Grades g = sampleGrades();
        String txt = GradesExporter.toPlainText(g, "ALL", GradeSort.DEFAULT, "2026-12-10 20:50");
        assertTrue(txt.contains("【学业成绩单 · 全部学期】"));
        assertTrue(txt.contains("GPA：2.80"));
        assertTrue(txt.contains("各学期 GPA 汇总"));
        assertTrue(txt.contains("高等数学A"));
        assertTrue(txt.contains("绩点 4.20"));
        assertTrue(txt.contains("绩点 —"));
        assertTrue(txt.contains("未通过"));
    }

    @Test
    public void exportsAllSemestersXlsxValidZipAndWording() throws Exception {
        Grades g = sampleGrades();
        byte[] xlsx = GradesExporter.toXlsx(g, "ALL", GradeSort.DEFAULT, "2026-12-10 21:30");
        assertTrue(xlsx.length > 500);
        // ZIP 魔数 PK\x03\x04
        assertEquals('P', (char) xlsx[0]);
        assertEquals('K', (char) xlsx[1]);

        String sheetXml = readZipEntry(xlsx, "xl/worksheets/sheet1.xml");
        assertTrue(sheetXml.contains("驴驴课表 · 学业成绩单（仅供参考）"));
        assertFalse(sheetXml.contains("口径仅供参考"));
        assertTrue(sheetXml.contains("2026-12-10 21:30"));
        assertTrue(sheetXml.contains("各学期汇总"));
        assertTrue(sheetXml.contains("高等数学A"));
        assertTrue(sheetXml.contains("M101"));
        assertTrue(sheetXml.contains("未通过"));
        assertTrue(sheetXml.contains("<cols>"));
        assertTrue(sheetXml.contains("<mergeCell ref=\"A1:I1\"/>"));
    }

    @Test
    public void handlesEmptyGradesAndGeneratesSafeFileNames() {
        assertEquals("", GradesExporter.toCsv(new Grades(), "ALL", GradeSort.DEFAULT, ""));
        assertEquals("", GradesExporter.toPlainText(null, "ALL", GradeSort.DEFAULT, ""));
        assertEquals(0, GradesExporter.toXlsx(new Grades(), "ALL", GradeSort.DEFAULT, "").length);
        assertEquals("", GradesExporter.toCsv(sampleGrades(), "2099-2100-1", GradeSort.DEFAULT, ""));
        assertEquals("学业成绩_全部学期_20261210.xlsx",
                GradesExporter.suggestedFileName("ALL", null, "20261210"));
        assertEquals("学业成绩_全部学期_20261210.xlsx",
                GradesExporter.suggestedFileName("ALL", "xlsx", "20261210"));
        assertEquals("学业成绩_2025-2026-2_20261210.xlsx",
                GradesExporter.suggestedFileName("2025-2026-2", "xlsx", "20261210"));
        // 核验纯文本与 CSV 也改为「仅供参考」
        String csv = GradesExporter.toCsv(sampleGrades(), "ALL", GradeSort.DEFAULT, "2026-12-10 20:50");
        assertTrue(csv.contains("（仅供参考）"));
        assertFalse(csv.contains("口径仅供参考"));
        String txt = GradesExporter.toPlainText(sampleGrades(), "ALL", GradeSort.DEFAULT, "2026-12-10 20:50");
        assertTrue(txt.contains("（仅供参考）"));
        assertFalse(txt.contains("口径仅供参考"));
    }

    private static String readZipEntry(byte[] zipBytes, String name) throws Exception {
        try (java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(
                new java.io.ByteArrayInputStream(zipBytes))) {
            java.util.zip.ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                if (name.equals(e.getName())) {
                    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[1024];
                    int n;
                    while ((n = zis.read(buf)) > 0) out.write(buf, 0, n);
                    return out.toString(java.nio.charset.StandardCharsets.UTF_8.name());
                }
            }
        }
        throw new AssertionError("Missing zip entry: " + name);
    }
}
