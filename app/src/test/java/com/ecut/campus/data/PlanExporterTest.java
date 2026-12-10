package com.ecut.campus.data;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** 培养方案 Excel (.xlsx) 导出器单测。 */
public class PlanExporterTest {

    private static JSONObject samplePlan() throws Exception {
        JSONArray courses = new JSONArray()
                .put(new JSONObject()
                        .put("system", "通识必修课")
                        .put("code", "010201AB")
                        .put("name", "高等数学A")
                        .put("term", "1")
                        .put("credit", "4.0")
                        .put("hours", "64")
                        .put("nature", "必修")
                        .put("kind", "考试")
                        .put("status", ""))
                .put(new JSONObject()
                        .put("system", "专业核心课")
                        .put("code", "020305CD")
                        .put("name", "交通规划")
                        .put("term", "5")
                        .put("credit", "3.0")
                        .put("hours", "48")
                        .put("nature", "必修")
                        .put("kind", "考试")
                        .put("status", ""))
                .put(new JSONObject()
                        .put("system", "专业选修课")
                        .put("code", "030110EF")
                        .put("name", "智能交通导论")
                        .put("term", "6")
                        .put("credit", "2.0")
                        .put("hours", "32")
                        .put("nature", "选修")
                        .put("kind", "考查")
                        .put("status", ""));
        return new JSONObject()
                .put("planChoice", "2024级示例专业培养方案")
                .put("courses", courses);
    }

    private static PlanProgress sampleProgress() {
        Grades grades = new Grades();
        Grades.SemesterGrades sem = new Grades.SemesterGrades();
        sem.id = "2024-2025-1";
        Grades.CourseGrade cg = new Grades.CourseGrade();
        cg.code = "010201AB";
        cg.name = "高等数学A";
        cg.score = "93";
        cg.credit = 4.0;
        cg.isPassed = true;
        sem.courses.add(cg);
        grades.semesters.add(sem);

        Timetable tt = new Timetable();
        Timetable.Course tc = new Timetable.Course();
        tc.code = "020305CD";
        tc.name = "交通规划";
        tt.courses.add(tc);
        return PlanProgress.index(grades, tt);
    }

    @Test
    public void exportsFullPlanXlsxWithProgressAndSummary() throws Exception {
        byte[] bytes = PlanExporter.toXlsx(samplePlan(), sampleProgress(), "",
                PlanExporter.STATUS_ALL, "", "2026-12-10 21:40");
        assertTrue(bytes.length > 500);
        String xml = readSheet1(bytes);
        assertTrue(xml.contains("驴驴课表 · 培养方案（仅供参考）"));
        assertTrue(xml.contains("2024级示例专业培养方案"));
        assertTrue(xml.contains("010201AB"));
        assertTrue(xml.contains("已通过"));
        assertTrue(xml.contains("93"));
        assertTrue(xml.contains("修读中"));
        assertTrue(xml.contains("未修"));
        assertTrue(xml.contains("第1学期"));
        assertTrue(xml.contains("课程明细（共 3 门）"));
    }

    @Test
    public void respectsTermStatusAndSearchFilters() throws Exception {
        byte[] filtered = PlanExporter.toXlsx(samplePlan(), sampleProgress(), "6",
                PlanExporter.STATUS_UNTAKEN, "智能", "2026-12-10 21:40");
        String xml = readSheet1(filtered);
        assertTrue(xml.contains("智能交通导论"));
        assertFalse(xml.contains("高等数学A"));
        assertFalse(xml.contains("交通规划"));
        assertTrue(xml.contains("第6学期 · 未修 · 关键词「智能」"));

        assertEquals(0, PlanExporter.toXlsx(samplePlan(), sampleProgress(), "8",
                PlanExporter.STATUS_ALL, "", "").length);
        assertEquals("培养方案_全部课程_20261210.xlsx", PlanExporter.suggestedFileName(false, "20261210"));
        assertEquals("培养方案_筛选结果_20261210.xlsx", PlanExporter.suggestedFileName(true, "20261210"));
    }

    private static String readSheet1(byte[] bytes) throws Exception {
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                if ("xl/worksheets/sheet1.xml".equals(e.getName())) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[1024];
                    int n;
                    while ((n = zis.read(buf)) > 0) out.write(buf, 0, n);
                    return out.toString(StandardCharsets.UTF_8.name());
                }
            }
        }
        throw new AssertionError("Missing sheet1.xml");
    }
}
