package com.ecut.campus.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class PlanProgressTest {

    @Test
    public void matchesPassedInProgressFailedAndUntaken() throws Exception {
        Grades g = new Grades();
        Grades.SemesterGrades s1 = new Grades.SemesterGrades();
        s1.id = "2025-2026-1";
        Grades.CourseGrade passed = new Grades.CourseGrade();
        passed.code = "MATH101";
        passed.name = "高等数学A";
        passed.score = "91";
        passed.credit = 4.0;
        passed.isPassed = true;
        s1.courses.add(passed);

        Grades.CourseGrade failed = new Grades.CourseGrade();
        failed.code = "PHYS101";
        failed.name = "大学物理";
        failed.score = "52";
        failed.credit = 3.0;
        failed.isPassed = false;
        s1.courses.add(failed);
        g.semesters.add(s1);

        Timetable tt = new Timetable();
        Timetable.Course cur = new Timetable.Course();
        cur.code = "ENG201";
        cur.name = "大学英语（二）";
        tt.courses.add(cur);

        PlanProgress idx = PlanProgress.index(g, tt);

        JSONArray arr = new JSONArray();
        arr.put(new JSONObject().put("code", "math101").put("name", "高等数学").put("credit", "4.0").put("nature", "必修"));
        arr.put(new JSONObject().put("code", "").put("name", "大学英语(二)").put("credit", "2.0").put("nature", "必修"));
        arr.put(new JSONObject().put("code", "PHYS101").put("name", "大学物理").put("credit", "3.0").put("nature", "必修"));
        arr.put(new JSONObject().put("code", "CS301").put("name", "操作系统").put("credit", "3.5").put("nature", "选修"));

        PlanProgress.CourseMatch m0 = idx.match("math101", "高等数学", "");
        assertEquals(PlanProgress.Status.PASSED, m0.status);
        assertEquals("91", m0.scoreLabel);

        PlanProgress.CourseMatch m1 = idx.match("", "大学英语(二)", "");
        assertEquals(PlanProgress.Status.IN_PROGRESS, m1.status);

        PlanProgress.CourseMatch m2 = idx.match("PHYS101", "大学物理", "");
        assertEquals(PlanProgress.Status.FAILED, m2.status);

        PlanProgress.CourseMatch m3 = idx.match("CS301", "操作系统", "");
        assertEquals(PlanProgress.Status.UNTAKEN, m3.status);

        PlanProgress.Summary sum = idx.summarize(arr);
        assertEquals(4, sum.totalCourses);
        assertEquals(12.5, sum.totalCredits, 0.01);
        assertEquals(4.0, sum.earnedCredits, 0.01);
        assertEquals(2.0, sum.inProgressCredits, 0.01);
        assertEquals(1, sum.passedCount);
        assertEquals(1, sum.inProgressCount);
        assertEquals(2, sum.untakenCount);
        assertEquals(3, sum.requiredCount);
        assertTrue(sum.completionRatio() > 0.31 && sum.completionRatio() < 0.33);
    }
}
