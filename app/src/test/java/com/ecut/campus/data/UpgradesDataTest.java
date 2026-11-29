package com.ecut.campus.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class UpgradesDataTest {

    @Test
    public void courseTodoGlobalAndRestoreUndo() {
        CourseTodo book = new CourseTodo();
        CourseTodo.Item a = book.add("高等数学", "第一章作业", "2026-12-05");
        CourseTodo.Item b = book.add("大学英语", "听力打卡", "2026-12-01");
        CourseTodo.Item c = book.add("", "买草稿纸", "");
        book.toggle(a.id);

        assertEquals(2, book.pendingTotalCount());
        List<CourseTodo.Item> all = book.allItems();
        assertEquals(3, all.size());
        assertEquals(b.id, all.get(0).id); // 未完成且截止最早
        assertEquals(c.id, all.get(1).id); // 未完成无截止日
        assertEquals(a.id, all.get(2).id); // 已完成排最后

        int idx = book.items.indexOf(b);
        assertTrue(book.remove(b.id));
        assertEquals(1, book.pendingTotalCount());
        book.restoreItem(b, idx);
        assertEquals(2, book.pendingTotalCount());
        assertEquals(b.id, book.items.get(idx).id);
    }

    @Test
    public void gpaSimulatorExtractsCurrentUngradedCoursesWithPlanCredits() throws Exception {
        Timetable tt = new Timetable();
        tt.semester.id = "2026-2027-1";

        Timetable.Course c1 = new Timetable.Course();
        c1.code = "C001";
        c1.name = "高等数学";
        c1.credit = 4.0;
        tt.courses.add(c1);

        Timetable.Course c2 = new Timetable.Course();
        c2.code = "C002";
        c2.name = "数据结构";
        c2.credit = 0.0; // 从培养方案补全
        tt.courses.add(c2);

        Timetable.Course c3 = new Timetable.Course();
        c3.code = "C003";
        c3.name = "体育"; // 本学期已出分，应跳过
        c3.credit = 1.0;
        tt.courses.add(c3);

        JSONObject plan = new JSONObject();
        plan.put("courses", new JSONArray()
                .put(new JSONObject().put("code", "C002").put("name", "数据结构").put("credit", "3.5")));

        Grades grades = new Grades();
        Grades.SemesterGrades sg = new Grades.SemesterGrades();
        sg.id = "2026-2027-1";
        Grades.CourseGrade cg = new Grades.CourseGrade();
        cg.code = "C003";
        cg.name = "体育";
        cg.isPassed = true;
        sg.courses.add(cg);
        grades.semesters.add(sg);

        List<GpaSimulator.PlannedCourse> extracted = GpaSimulator.extractCurrentCourses(tt, plan, grades, 85.0);
        assertEquals(2, extracted.size());
        assertEquals("高等数学", extracted.get(0).name);
        assertEquals(4.0, extracted.get(0).credit, 0.01);
        assertEquals("数据结构", extracted.get(1).name);
        assertEquals(3.5, extracted.get(1).credit, 0.01);
        assertEquals(85.0, extracted.get(1).score, 0.01);
    }

    @Test
    public void freeTimeInspectsSlotParticipants() {
        Timetable mine = new Timetable();
        Timetable.Course mc = new Timetable.Course();
        mc.name = "高等数学";
        Timetable.Session ms = new Timetable.Session();
        ms.dayOfWeek = 1;
        ms.startSection = 1;
        ms.endSection = 2;
        ms.location = "1号楼201";
        ms.weeks.add(5);
        mc.sessions.add(ms);
        mine.courses.add(mc);

        Timetable friend = new Timetable(); // 此时段无课

        FreeTime.SlotDetail detail = FreeTime.inspectSlot(
                Arrays.asList("我", "张三"),
                Arrays.asList(mine, friend),
                new int[]{5, 5},
                1, 1);
        assertEquals(1, detail.freeNames.size());
        assertEquals("张三", detail.freeNames.get(0));
        assertEquals(1, detail.busyDetails.size());
        assertEquals("我：高等数学 · 1号楼201", detail.busyDetails.get(0));
    }

    @Test
    public void historySyncSkipsMismatchedOrMissingTermId() {
        QiangzhiSource.SyncTarget missing = QiangzhiSource.resolveSyncTarget(
                "2025", "3", "", "2026-2027-1", "2026-2027-1");
        assertEquals(QiangzhiSource.SyncTarget.Action.SKIP, missing.action);

        QiangzhiSource.SyncTarget wrong = QiangzhiSource.resolveSyncTarget(
                "2025", "3", "2026-2027-1", "2026-2027-1", "2026-2027-1");
        assertEquals(QiangzhiSource.SyncTarget.Action.SKIP, wrong.action);

        QiangzhiSource.SyncTarget exact = QiangzhiSource.resolveSyncTarget(
                "2025", "3", "2025-2026-1", "2026-2027-1", "2026-2027-1");
        assertEquals(QiangzhiSource.SyncTarget.Action.SAVE_ARCHIVE, exact.action);
        assertEquals("2025-2026-1", exact.semesterId);
    }
}
