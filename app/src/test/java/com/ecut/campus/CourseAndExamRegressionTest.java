package com.ecut.campus;

import com.ecut.campus.data.ExamCountdown;
import com.ecut.campus.data.Grades;
import com.ecut.campus.data.QiangzhiGrades;
import com.ecut.campus.data.SdjtuDirectStudyParser;
import com.ecut.campus.data.SdjtuPortal;
import com.ecut.campus.data.Timetable;
import com.ecut.campus.data.WeekOverlay;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.*;

public class CourseAndExamRegressionTest {
    private static final String URL = SdjtuPortal.academicBase(SdjtuPortal.STUDENT_HOME) + "xsks/results";
    private static final String DATE = "2026-12-23";

    @Test public void customSlotSurvivesArchiveAndDoesNotCancelNeighbour() throws Exception {
        Timetable t = new Timetable();
        Timetable.Course course = new Timetable.Course();
        course.key = "M1";
        course.name = "数学";
        t.courses.add(course);
        Timetable.Session a = new Timetable.Session();
        a.dayOfWeek = 3;
        a.weeks.add(1);
        a.startSection = a.endSection = 3;
        a.timeStart = "10:15";
        a.timeEnd = "10:30";
        Timetable.Session b = a.copy();
        b.timeStart = "10:35";
        b.timeEnd = "10:55";
        course.sessions.add(a);
        course.sessions.add(b);
        Timetable.Adjust adj = new Timetable.Adjust();
        adj.courseKey = course.key;
        adj.week = 1;
        adj.day = adj.start = adj.end = 3;
        adj.sourceSlot = Timetable.Adjust.slotOf(b);
        t.adjusts.add(adj);
        Timetable restored = Timetable.fromJson(t.toJson());
        WeekOverlay overlay = WeekOverlay.build(restored, "2026-12-21", 1);
        assertEquals(1, overlay.cancelled.size());
        assertTrue(overlay.cancelled.containsKey(restored.courses.get(0).sessions.get(1)));
        adj.type = Timetable.Adjust.MOVE;
        adj.toDay = 4;
        overlay = WeekOverlay.build(t, "2026-12-21", 1);
        assertFalse(overlay.cancelled.containsKey(a));
        assertEquals("10:35", overlay.extras.get(0).session.timeStart);
        assertSame(b, overlay.extras.get(0).sourceSession);
        adj.sourceSlot = "";
        assertTrue(WeekOverlay.matches(adj, a, 1)); // 旧的按节次范围调整
    }

    private static String exam(String name, String date, String start) {
        return "<table><tr><th>课程名称</th><th>考试日期</th><th>开始时间</th><th>结束时间</th><th>考试地点</th></tr>"
                + "<tr><td>" + name + "</td><td>" + date + "</td><td>" + start
                + "</td><td>11:45</td><td>A101</td></tr></table>";
    }

    private static JSONObject page(String date) throws Exception {
        return new JSONObject().put("term", "2026-2027-1").put("exams",
                SdjtuDirectStudyParser.parseExamResult(exam("数学", date, "10:15"), URL).exams);
    }

    @Test public void endOnlyHasDateButNoExactStartOrReminder() throws Exception {
        var rows = SdjtuDirectStudyParser.parseExamResult(exam("数学", DATE, "--"), URL).exams;
        var e = ExamCountdown.parseOne(rows.getJSONObject(0));
        assertTrue(e.timeRaw.contains("11:45"));
        assertTrue(e.hasDate());
        assertFalse(e.hasExactStart());
        assertTrue(ExamCountdown.pendingRemindersInWindow(Collections.singletonList(e),
                0, e.startMillis, null).isEmpty());
    }

    @Test public void allExamTablesAreReadInEitherOrder() throws Exception {
        String a = exam("数学", DATE, "10:15"), b = exam("化学", DATE, "09:00");
        String partial = a + "<table><tr><th>课程名称</th><th>考试日期</th></tr></table>";
        assertTrue(SdjtuDirectStudyParser.parseExamResult(partial, URL).requiresBrowser);
        for (String html : new String[] {a + b, b + a}) {
            var result = SdjtuDirectStudyParser.parseExamResult(html, URL);
            assertTrue(result.valid);
            assertFalse(result.requiresBrowser);
            assertEquals(2, result.exams.length());
            assertNotEquals(result.exams.getJSONObject(0).getString("name"),
                    result.exams.getJSONObject(1).getString("name"));
        }
    }

    @Test public void scriptPaginationIsNotMistakenForFinalPage() {
        String h = exam("数学", DATE, "10:15");
        for (String next : new String[] {"<a href='javascript:go(2)'>下一页</a>",
                "<a href='#' onclick='next()'>下页</a>", "<button onclick='go()'>下一页</button>",
                "<input type='button' value='下一页'>", "<a title='下一页' onclick='go()'>›</a>",
                "<div class='pagination'>第1页 共2页 <button disabled>下一页</button></div>"}) {
            assertTrue(SdjtuDirectStudyParser.parseExamResult(h + next, URL).requiresBrowser);
        }
        assertFalse(SdjtuDirectStudyParser.parseExamResult(h + "<a class='disabled'>下一页</a>", URL).requiresBrowser);
        var normal = SdjtuDirectStudyParser.parseExamResult(h + "<a href='next'>下一页</a>", URL);
        assertFalse(normal.requiresBrowser);
        assertTrue(normal.nextPageUrl.endsWith("/xsks/next"));
    }

    @Test public void weekdayDoesNotDuplicateAnExam() throws Exception {
        for (String label : new String[] {"（星期三）", " 周三", " (星期三)"}) {
            assertEquals(1, SdjtuExamSchedule.merge(page(DATE), page(DATE + label)).getJSONArray("exams").length());
        }
        assertEquals(2, SdjtuExamSchedule.merge(page(DATE), page("2026-12-24")).getJSONArray("exams").length());
    }

    private static final String HEADER = "<table id='dataList'><tr><th>开课学期</th><th>课程编号</th>"
            + "<th>课程名称</th><th>成绩</th><th>学分</th></tr>";

    @Test public void pendingResultsAreNotMediumGrades() throws Exception {
        for (String score : new String[]{"审核中","录入中","补考中","处理中","待审核","未发布","暂未发布","尚未出分","中","中等"}) {
            var g = QiangzhiGrades.parseHtml(HEADER + "<tr><td>2026-2027-1</td><td>M1</td><td>数学</td><td>"
                    + score + "</td><td>2</td></tr></table>");
            boolean medium = score.startsWith("中");
            assertEquals(medium ? 1 : 0, g.summary.passedCount);
            assertEquals(medium ? 2 : 0, g.summary.totalCredit, 0);
            assertEquals(medium ? 2.5 : 0, g.summary.gpa, 0);
            assertEquals(0, g.summary.failedCount);
        }
        var cached = Grades.CourseGrade.fromJson(new JSONObject().put("score", "审核中")
                .put("gradePoint", 2.5).put("isPassed", true));
        assertFalse(cached.isPassed);
        assertNull(cached.gradePoint);
    }

    @Test public void mergedSemesterDoesNotShiftScores() {
        String rows = "<tr><td rowspan='2'>2026-2027-1</td><td>M1</td><td>数学</td><td>87</td><td>2</td></tr>"
                + "<tr><td>M2</td><td>化学</td><td>92</td><td>3</td></tr>";
        var g = QiangzhiGrades.parseHtml(HEADER + rows + "</table>");
        assertEquals(1, g.semesters.size());
        assertEquals(2, g.summary.passedCount);
        assertEquals(5, g.summary.totalCredit, 0);
        assertEquals(90, g.summary.weightedScore, 0);
        assertEquals(4, g.summary.gpa, 0);
        assertTrue(QiangzhiGrades.parseHtmlDetailed(HEADER + rows.replace(" rowspan='2'", "") + "</table>").malformed);
    }

    @Test public void negativeOccupancyLabelIsFreeAndContradictionsAreUnknown() throws Exception {
        var plan = new SdjtuDirectStudyParser.RoomFormPlan();
        plan.day = 3;
        plan.week = 1;
        String h = "<table><tr><th>教室</th><th colspan='4'>星期三</th></tr>"
                + "<tr><th></th><th>01-02节</th><th>03-04节</th><th>05-06节</th><th>07-08节</th></tr>"
                + "<tr><td>A101</td><td><span title='未占用'></span></td><td aria-label='未占用'></td>"
                + "<td title='已占用'></td><td title='未占用' aria-label='已占用'></td></tr></table>";
        JSONArray periods = SdjtuDirectStudyParser.parseRoomResult(h, plan)
                .getJSONArray("rooms").getJSONObject(0).getJSONArray("periods");
        String[] expected = {"free","free","busy","unknown"};
        for (int i = 0; i < expected.length; i++) assertEquals(expected[i], periods.getJSONObject(i).getString("state"));
    }
}
