package com.ecut.campus.data;

import com.ecut.campus.ScheduleSettings;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.Assert.*;

/** 针对本轮全量审计修复（批次 1~3）的核心纯 Java 回归测试。 */
public class AuditRegressionTest {

    @Test
    public void gradesMergePreservesMakeupAndRetakeWithSameCourseCode() {
        Grades oldG = new Grades();
        Grades.SemesterGrades sOld = new Grades.SemesterGrades();
        sOld.id = "2025-2026-1";
        sOld.name = "2025-2026-1";
        Grades.CourseGrade normal = new Grades.CourseGrade();
        normal.code = "MATH101";
        normal.name = "高等数学 A";
        normal.score = "52";
        normal.scoreValue = 52.0;
        normal.credit = 4.0;
        normal.examType = "正常考试";
        sOld.courses.add(normal);
        oldG.semesters.add(sOld);

        Grades addG = new Grades();
        Grades.SemesterGrades sAdd = new Grades.SemesterGrades();
        sAdd.id = "2025-2026-1";
        sAdd.name = "2025-2026-1";
        Grades.CourseGrade makeup = new Grades.CourseGrade();
        makeup.code = "MATH101";
        makeup.name = "高等数学 A";
        makeup.score = "78";
        makeup.scoreValue = 78.0;
        makeup.credit = 4.0;
        makeup.examType = "补考";
        sAdd.courses.add(makeup);
        addG.semesters.add(sAdd);

        Grades merged = GradesStore.merge(oldG, addG);
        assertEquals(1, merged.semesters.size());
        assertEquals(2, merged.semesters.get(0).courses.size());
    }

    @Test
    public void timetableMergeHandlesNullLocalWithEmptyRemoteSemesterId() {
        Timetable remote = new Timetable();
        remote.semester.id = "";
        remote.semester.name = "临时课表";
        Timetable.Course c = new Timetable.Course();
        c.key = "c1";
        c.name = "高等数学 A";
        c.source = "jwglxt";
        remote.courses.add(c);

        Timetable merged = TimetableStore.merge(null, remote);
        assertNotNull(merged);
        assertEquals(1, merged.courses.size());
        assertSame(c, merged.courses.get(0));
    }

    @Test
    public void parsePlanPageTriggersResubmitWhenRequestedChoiceDiffersFromSelectedOption() {
        String html = "<html><body>"
                + "<form action=\"/jsxsd/pyfa/pyfa_query\" method=\"post\">"
                + "<select name=\"xnxq01id\">"
                + "<option value=\"2025-2026-1\" selected>2025-2026-1</option>"
                + "<option value=\"2025-2026-2\">2025-2026-2</option>"
                + "</select>"
                + "</form>"
                + "<table id=\"mxh\"><tr><th>课程编号</th><th>课程名称</th><th>学分</th><th>开课学期</th></tr>"
                + "<tr><td>M001</td><td>高等数学 A</td><td>4.0</td><td>2025-2026-1</td></tr></table>"
                + "</body></html>";

        SdjtuDirectStudyParser.PlanPage same = SdjtuDirectStudyParser.parsePlanPage(
                html, "https://wwebvpn.sdjtu.edu.cn/jsxsd/pyfa/pyfa_query", "开课学期 · 2025-2026-1");
        assertNotNull("matching choice reuses table directly", same.data);

        SdjtuDirectStudyParser.PlanPage switched = SdjtuDirectStudyParser.parsePlanPage(
                html, "https://wwebvpn.sdjtu.edu.cn/jsxsd/pyfa/pyfa_query", "开课学期 · 2025-2026-2");
        assertNull("different requested choice must resubmit POST instead of reusing stale table", switched.data);
        assertEquals("2025-2026-2", switched.postParams.get("xnxq01id"));
    }

    @Test
    public void weekRangeDoesNotLeakTrailingParityToEarlierWeekSegments() {
        WeekRange.Parsed parsed = WeekRange.parse("1-4周,7-10周(单)");
        assertEquals(Arrays.asList(1, 2, 3, 4, 7, 9), parsed.weeks);
    }

    @Test
    public void dayPlanUsesWeeklyRotatingTeacher() {
        Timetable tt = new Timetable();
        Timetable.Course c = new Timetable.Course();
        c.key = "k1";
        c.name = "大学物理实验";
        c.teacher = "张老师";
        Timetable.Session s = new Timetable.Session();
        s.dayOfWeek = 1;
        s.startSection = 1;
        s.endSection = 2;
        s.weeks = Arrays.asList(1, 2);
        s.location = "实验楼 201";
        s.weekTeachers = new LinkedHashMap<>();
        s.weekTeachers.put(2, "李老师");
        c.sessions.add(s);
        tt.courses.add(c);

        ScheduleSettings sched = ScheduleSettings.createDefault();
        int n = sched.sectionCount();
        int[] secStart = new int[n + 1];
        int[] secEnd = new int[n + 1];
        for (int i = 1; i <= n; i++) {
            secStart[i] = sched.startMinutes(i);
            secEnd[i] = sched.endMinutes(i);
        }
        List<DayPlan.Item> w1 = DayPlan.of(tt, "2026-08-24", "2026-08-24", secStart, secEnd);
        List<DayPlan.Item> w2 = DayPlan.of(tt, "2026-08-24", "2026-08-31", secStart, secEnd);
        assertEquals(1, w1.size());
        assertEquals(1, w2.size());
        assertEquals("张老师", w1.get(0).teacher);
        assertEquals("李老师", w2.get(0).teacher);
    }

    @Test
    public void gradesDeferredNotCountedAsFailedAndCsvFormulaNeutralized() {
        Grades g = new Grades();
        Grades.SemesterGrades sem = new Grades.SemesterGrades();
        sem.id = "2025-2026-1";
        sem.name = "2025-2026-1";
        Grades.CourseGrade deferred = new Grades.CourseGrade();
        deferred.code = "C1";
        deferred.name = "=HYPERLINK(\"http://bad\")";
        deferred.score = "缓考";
        deferred.scoreValue = null;
        deferred.credit = 2.0;
        sem.courses.add(deferred);
        g.semesters.add(sem);
        g.recomputeAll();

        assertEquals(0, g.summary.failedCount);

        String csv = GradesExporter.toCsv(g, "ALL", GradeSort.DEFAULT, "2026-12-25 12:00");
        assertTrue("CSV must neutralize leading '=' formula", csv.contains("'=HYPERLINK"));
        assertTrue("CSV must label deferred status accurately", csv.contains("缓考待考"));
        assertFalse("CSV course row must not mislabel deferred as failed", csv.contains(",未通过\r\n"));
    }

    @Test
    public void xlsxWriterPreservesSurrogatePairsAndDeduplicatesSheetNames() throws Exception {
        XlsxWriter w = new XlsxWriter();
        XlsxWriter.Sheet s1 = w.addSheet("成绩汇总");
        s1.addRow(XlsxWriter.Cell.text("高等数学 📘 𠮷", XlsxWriter.STYLE_CELL));
        XlsxWriter.Sheet s2 = w.addSheet("成绩汇总");
        s2.addRow(XlsxWriter.Cell.text("大学英语", XlsxWriter.STYLE_CELL));
        byte[] bytes = w.toBytes();
        assertTrue(bytes.length > 0);

        String workbookXml = "";
        String sheet1Xml = "";
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                byte[] buf = zis.readAllBytes();
                String text = new String(buf, StandardCharsets.UTF_8);
                if ("xl/workbook.xml".equals(e.getName())) workbookXml = text;
                if ("xl/worksheets/sheet1.xml".equals(e.getName())) sheet1Xml = text;
            }
        }
        assertTrue("Duplicate sheet names must be deduplicated", workbookXml.contains("成绩汇总_2"));
        assertTrue("Valid UTF-16 surrogate pairs must survive XML escaping",
                sheet1Xml.contains("📘") && sheet1Xml.contains("𠮷"));
    }

    @Test
    public void timetableShareRejectsInvalidDayOrSection() throws Exception {
        Timetable bad = new Timetable();
        Timetable.Course c = new Timetable.Course();
        c.name = "高等数学 A";
        Timetable.Session s = new Timetable.Session();
        s.dayOfWeek = 9;
        s.startSection = 1;
        s.endSection = 2;
        s.weeks = Collections.singletonList(1);
        c.sessions.add(s);
        bad.courses.add(c);

        String code = TimetableShare.encode(bad, "张三", null);
        assertNull("Invalid dayOfWeek=9 must be rejected as null", TimetableShare.decode(code));
    }

    @Test
    public void freeTimeAlignWeekHandlesNonMondayAndDatesMdHandlesMalformedInput() {
        // 2026-09-02 is Wednesday; week 1 Monday of theirStart is 2026-08-31.
        // myStart = 2026-08-24, myWeek = 2 => Monday = 2026-08-31 => theirWeek = 1.
        assertEquals(1, FreeTime.alignWeek("2026-08-24", 2, "2026-09-02"));
        assertEquals(0, FreeTime.alignWeek("2026-08-24", 1, "2026-09-02"));
        assertEquals("bad-date-xx", Dates.md("bad-date-xx"));
    }

    @Test
    public void reminderPreviewIncludesDateWhenMoreThanSevenDaysAway() {
        ReminderPreview.NextEvent ev = new ReminderPreview.NextEvent("2026-09-14", 470, 480, "高等数学 A");
        String desc = ReminderPreview.describe(true, true, true, 10, ev, "2026-09-01");
        assertTrue("Expected date prefix for >=7 days away, got: " + desc, desc.contains("9月14日"));
    }
}
