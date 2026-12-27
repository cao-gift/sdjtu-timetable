package com.ecut.campus;

import com.ecut.campus.data.ArchiveQuarantine;
import com.ecut.campus.data.ExamCountdown;
import com.ecut.campus.data.GradeDiff;
import com.ecut.campus.data.Grades;
import com.ecut.campus.data.IcsExporter;
import com.ecut.campus.data.SyncDiff;
import com.ecut.campus.data.Timetable;
import com.ecut.campus.data.TimetableStore;
import com.ecut.campus.data.WeekOverlay;
import com.ecut.campus.data.WidgetDay;
import com.ecut.campus.data.WidgetFreeRoom;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class ScheduleConsistencyTest {
    private static final String MON = "2026-12-21";
    private static final String WED = "2026-12-23";

    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static Timetable table(String teacher) {
        Timetable t = new Timetable();
        t.semester.id = "2026-2027-1";
        t.semester.startDate = MON;
        Timetable.Course course = new Timetable.Course();
        course.key = "qiangzhi_M1_" + teacher;
        course.teacher = teacher;
        course.name = "数学";
        course.code = "M1";
        Timetable.Session session = new Timetable.Session();
        session.dayOfWeek = 3;
        session.weeks.add(1);
        session.startSection = 3;
        session.endSection = 4;
        session.location = "A101";
        course.sessions.add(session);
        t.courses.add(course);
        return t;
    }

    private static ExamCountdown.Entry exam(String code, String time) throws Exception {
        return ExamCountdown.parseOne(new JSONObject().put("name", "数学").put("code", code)
                .put("room", "B302").put("time", WED + " " + time));
    }

    @Test public void exactSlotDistinguishesRoomsButLegacyMatchesBoth() throws Exception {
        var t = table("教师甲");
        var course = t.courses.get(0);
        var first = course.sessions.get(0);
        var second = first.copy();
        second.location = "B202";
        course.sessions.add(second);
        var adj = new Timetable.Adjust();
        adj.week = 1;
        adj.day = 3;
        adj.courseKey = course.key;
        adj.sourceSlot = Timetable.Adjust.slotOf(course, second, 1);
        t.adjusts.add(adj);
        var restored = Timetable.fromJsonStrict(t.toJson());
        var overlay = WeekOverlay.build(restored, MON, 1);
        assertEquals(1, overlay.cancelled.size());
        assertTrue(overlay.cancelled.containsKey(restored.courses.get(0).sessions.get(1)));
        adj.type = Timetable.Adjust.MOVE;
        adj.toDay = 5;
        assertSame(second, WeekOverlay.build(t, MON, 1).extras.get(0).sourceSession);
        adj.sourceSlot = "s:3-4";
        assertTrue(WeekOverlay.matches(adj, first, 1));
        assertTrue(WeekOverlay.matches(adj, second, 1));
    }

    @Test public void teacherChangeKeepsUserFieldsAndAdjustments() {
        var t = table("教师甲");
        var c = t.courses.get(0);
        c.note = "带教材";
        var adj = new Timetable.Adjust();
        adj.week = 1;
        adj.day = 3;
        adj.courseKey = c.key;
        t.adjusts.add(adj);
        var merged = TimetableStore.merge(t, table("教师乙"));
        assertEquals("教师乙", merged.courses.get(0).teacher);
        assertEquals("带教材", merged.courses.get(0).note);
        assertEquals(1, WeekOverlay.build(merged, MON, 1).cancelled.size());
        assertTrue(SyncDiff.summarize(t, merged).contains("教师乙"));
    }

    @Test public void rotationDetectedWithoutChangingDefaultTeacher() {
        var a = table("教师甲");
        var b = table("教师甲");
        b.courses.get(0).sessions.get(0).weekTeachers.put(1, "教师甲");
        assertEquals("", SyncDiff.summarize(a, b));
        b.courses.get(0).sessions.get(0).weekTeachers.put(1, "教师乙");
        assertTrue(SyncDiff.summarize(a, b).contains("教师"));
    }

    @Test public void onlySameCourseAndActualOverlapReplaceClass() throws Exception {
        var t = table("教师甲");
        var e = exam("M1", "10:15-11:45");
        assertTrue(ExamCountdown.replacesClass(List.of(e), WED, "M1", "数学", 615, 705));
        assertFalse(ExamCountdown.replacesClass(List.of(e), MON, "M1", "数学", 615, 705));
        assertFalse(e.replaces("M2", "数学", 615, 705));
        assertFalse(e.replaces("M1", "数学", 705, 750));
        assertTrue(e.replaces("", "数学", 630, 720));
        assertFalse(exam("M1", "10:15").replaces("M1", "数学", 615, 705));
        assertTrue(IcsExporter.collectEvents(t, null, List.of(e)).isEmpty());
        assertEquals(1, IcsExporter.collectEvents(t, null).size());
        assertFalse(CalendarSyncManager.shouldIncludeExamsForTimetable(t, "2025-2026-1"));
    }

    @Test public void calendarDedupRespectsCodeAndTeacher() {
        var t = table("教师甲");
        var a = t.courses.get(0);
        a.sessions.add(a.sessions.get(0).copy());
        assertEquals(1, IcsExporter.collectEvents(t, null).size());
        var b = table("教师乙").courses.get(0);
        t.courses.add(b);
        assertEquals(2, IcsExporter.collectEvents(t, null).size());
        b.teacher = a.teacher;
        b.code = "M2";
        assertEquals(2, IcsExporter.collectEvents(t, null).size());
    }

    @Test public void estimatedEndExpiresOnSameMinuteAsCountdown() throws Exception {
        var e = exam("M1", "10:15");
        assertEquals(735, e.displayEndMin());
        assertEquals("已结束", ExamCountdown.countdownLabel(e, e.endMillis));
        for (int minute : new int[]{734, 735, 900}) {
            var card = WidgetDay.buildEnhanced(WidgetDay.OK, WED, 1, MON, List.of(), List.of(), minute,
                    4, WidgetDay.WIDE, null, "", 0, List.of(e), Collections.emptyMap(), Collections.emptySet(), null);
            assertEquals(minute < 735 ? 1 : 0, card.chips.size());
        }
    }

    @Test public void waitingForNextSlotIsNotFreeTime() throws Exception {
        JSONArray periods = new JSONArray();
        for (int i = 1; i < 10; i += 2) {
            periods.put(new JSONObject().put("period", "第" + i + "-" + (i + 1) + "节")
                    .put("state", i == 5 ? "free" : "busy"));
        }
        var data = new JSONObject().put("rooms", new JSONArray().put(
                new JSONObject().put("name", "A101").put("periods", periods)));
        var card = WidgetFreeRoom.build(data, 123456L, 123456L, false, "", "", 706,
                ScheduleSettings.createDefault(), null, WidgetFreeRoom.TARGET_NOW, 4);
        assertEquals(90, card.rows.get(0).freeMinutes);
        assertTrue(card.rows.get(0).untilLabel.contains("13:30"));
        assertEquals("1h30m", card.rows.get(0).durationLabel);
    }

    @Test public void withdrawnGradeDoesNotStayUnread() {
        var grades = new Grades();
        var term = new Grades.SemesterGrades();
        grades.semesters.add(term);
        term.id = "2026-2027-1";
        var row = new Grades.CourseGrade();
        term.courses.add(row);
        row.code = "M1";
        row.score = "87";
        var keys = GradeDiff.allKeys(grades);
        assertEquals(1, keys.size());
        row.score = "待审核";
        assertTrue(GradeDiff.migrateAndPruneUnreadKeys(keys, grades).isEmpty());
        row.score = "不通过";
        assertEquals(keys, GradeDiff.migrateAndPruneUnreadKeys(keys, grades));
    }

    @Test public void neverOverwriteLastReadableBackupWithAnUnrecoveredSave() throws Exception {
        File target = tmp.newFile("grades.json");
        File backup = tmp.newFile("grades.json.bak");
        Files.write(target.toPath(), new byte[2]);
        Files.write(backup.toPath(), new byte[]{1, 2, 3, 4, 5});
        java.util.function.Predicate<File> good = f -> f.length() == 5;
        assertFalse(ArchiveQuarantine.replaceFileSafely(target, new byte[5], good, null));
        assertArrayEquals(new byte[]{1, 2, 3, 4, 5}, Files.readAllBytes(backup.toPath()));
        assertTrue(ArchiveQuarantine.recoverInterruptedReplace(target, good, null));
        assertArrayEquals(new byte[]{1, 2, 3, 4, 5}, Files.readAllBytes(target.toPath()));
    }
}
