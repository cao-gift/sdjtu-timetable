package com.ecut.campus.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.ecut.campus.ScheduleSettings;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Collections;
import java.util.List;

public class WeekLoadSummaryTest {

    @Test
    public void aggregatesSevenDayClassesExamsAndDueTodosSeparately() throws Exception {
        Timetable tt = new Timetable();
        tt.semester.id = "2026-2027-1";
        tt.semester.startDate = "2026-08-24"; // 周一
        Timetable.Course c = new Timetable.Course();
        c.key = "c1";
        c.name = "高等数学";
        Timetable.Session s1 = new Timetable.Session();
        s1.dayOfWeek = 1; // 周一
        s1.startSection = 1;
        s1.endSection = 2;
        s1.weeks.add(1);
        s1.location = "1号楼 203";
        c.sessions.add(s1);
        Timetable.Session s2 = new Timetable.Session();
        s2.dayOfWeek = 1; // 周一再加两节
        s2.startSection = 5;
        s2.endSection = 6;
        s2.weeks.add(1);
        c.sessions.add(s2);
        tt.courses.add(c);

        ExamCountdown.Entry ex = ExamCountdown.parseOne(new JSONObject()
                .put("name", "线性代数")
                .put("time", "2026-08-26 09:00-11:00") // 周三
                .put("room", "2号楼 301"));

        CourseTodo todos = new CourseTodo();
        todos.add("高等数学", "第一章习题", "2026-08-24"); // 周一
        CourseTodo.Item doneItem = todos.add("高等数学", "已完成不计入", "2026-08-24");
        doneItem.done = true;

        List<WeekLoadSummary.DayLoad> days = WeekLoadSummary.build(
                tt, ScheduleSettings.createDefault(), "2026-08-24",
                Collections.singletonList(ex), todos, "2026-08-26");

        assertEquals(7, days.size());
        // 周一：4 节课，0 考试，1 截止作业
        WeekLoadSummary.DayLoad mon = days.get(0);
        assertEquals("2026-08-24", mon.dateYmd);
        assertEquals(4, mon.classSections);
        assertEquals(0, mon.examCount);
        assertEquals(1, mon.dueTodoCount);
        assertEquals(2, mon.classDetails.size());
        assertEquals(1, mon.dueTodoDetails.size());

        // 周三（今天）：0 节课，1 场考试，0 作业
        WeekLoadSummary.DayLoad wed = days.get(2);
        assertTrue(wed.isToday);
        assertEquals(0, wed.classSections);
        assertEquals(1, wed.examCount);
        assertEquals(0, wed.dueTodoCount);
        assertTrue(wed.examDetails.get(0).contains("线性代数"));
    }
}
