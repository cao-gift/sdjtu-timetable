package com.ecut.campus.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Calendar;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

public class ExamAndTodoTest {

    @Test
    public void parsesExamsComputesCountdownAndSchedulesDayAndHourReminders() throws Exception {
        JSONObject data = new JSONObject()
                .put("term", "2026-2027-1")
                .put("exams", new JSONArray()
                        .put(new JSONObject()
                                .put("name", "高等数学A")
                                .put("code", "0000001")
                                .put("time", "2026-12-20 09:00-11:00")
                                .put("room", "长清A-101")
                                .put("seat", "12")
                                .put("invigilator", "ALEXANDER IVANOV, ELENA PETROVA"))
                        .put(new JSONObject()
                                .put("name", "大学物理")
                                .put("time", "时间待定")));

        List<ExamCountdown.Entry> list = ExamCountdown.parseAll(data);
        assertEquals(2, list.size());
        ExamCountdown.Entry math = list.get(0);
        assertTrue(math.hasClock());
        assertEquals("2026-12-20", math.date);
        assertEquals("12", math.seat);
        assertEquals("ALEXANDER IVANOV, ELENA PETROVA", math.invigilator);
        assertEquals("", list.get(1).seat);
        assertEquals("", list.get(1).invigilator);
        assertEquals(9 * 60, math.startMin);
        assertEquals(11 * 60, math.endMin);

        // 2026-12-18 09:00 -> 剩 2 天，下一次提醒为考前一天（12-19 09:00）
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"));
        c.clear();
        c.set(2026, Calendar.DECEMBER, 18, 9, 0, 0);
        long now1 = c.getTimeInMillis();
        assertEquals("剩 2 天", ExamCountdown.countdownLabel(math, now1));
        ExamCountdown.ReminderTrigger t1 = ExamCountdown.nextReminder(list, now1);
        assertNotNull(t1);
        assertEquals("明天考试", t1.leadLabel);
        assertEquals(math.startMillis - ExamCountdown.ONE_DAY_MS, t1.fireAtMillis);

        // 2026-12-20 07:00 -> 下一次提醒为考前一小时（12-20 08:00）
        c.set(2026, Calendar.DECEMBER, 20, 7, 0, 0);
        long now2 = c.getTimeInMillis();
        ExamCountdown.ReminderTrigger t2 = ExamCountdown.nextReminder(list, now2);
        assertNotNull(t2);
        assertEquals("1 小时后考试", t2.leadLabel);
        assertEquals(math.startMillis - ExamCountdown.ONE_HOUR_MS, t2.fireAtMillis);

        // 课表第 17 周匹配（2026-08-24 为第 1 周周一 -> 12-20 为第 17 周周日）
        assertEquals(1, ExamCountdown.examsInWeek(list, "2026-08-24", 17).size());
        assertEquals(0, ExamCountdown.examsInWeek(list, "2026-08-24", 16).size());

        // ICS 导出包含 VALARM (-P1D & -PT1H)、座位号与监考老师，且满足 RFC 5545 75 字节折行规范
        String ics = IcsExporter.exportExams(list, "期末考试");
        assertNotNull(ics);
        for (String line : ics.split("\r\n")) {
            assertTrue("ICS 单行不应超过 75 UTF-8 字节: " + line,
                    line.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 75);
        }
        String unfolded = ics.replace("\r\n ", "");
        assertTrue(unfolded.contains("SUMMARY:[考试] 高等数学A"));
        assertTrue(unfolded.contains("座位号：12"));
        assertTrue(unfolded.contains("监考老师：ALEXANDER IVANOV\\, ELENA PETROVA"));
        assertTrue(unfolded.contains("TRIGGER:-P1D"));
        assertTrue(unfolded.contains("TRIGGER:-PT1H"));
    }

    @Test
    public void courseTodoRoundTripsCountsAndBuildsPreClassSummary() throws Exception {
        CourseTodo book = new CourseTodo();
        CourseTodo.Item a = book.add("高等数学 A", "交第三章习题", "2026-12-01");
        CourseTodo.Item b = book.add("高等数学A", "预习第四章", "");
        assertNotNull(a);
        assertNotNull(b);
        assertNull(book.add("高等数学A", "   ", ""));

        Map<String, Integer> counts = book.pendingCounts();
        assertEquals(Integer.valueOf(2), counts.get(CourseTodo.normalizeCourseKey("高等数学A")));
        String sum = book.reminderSummary("高等数学A");
        assertTrue(sum.contains("交第三章习题"));
        assertTrue(sum.contains("等 2 项"));

        book.toggle(a.id);
        assertEquals(1, book.pendingForCourse("高等数学A").size());
        assertEquals("待办：预习第四章", book.reminderSummary("高等数学A"));

        String json = book.toJson().toString();
        CourseTodo restored = CourseTodo.fromJson(json);
        assertEquals(2, restored.items.size());
        assertEquals(1, restored.pendingForCourse("高等数学A").size());
        assertFalse(restored.pendingForCourse("大学物理").size() > 0);

        // 紧急作业判定：今日截止或已逾期进入 urgentCourseKeys，未来截止不进入
        CourseTodo urgentBook = new CourseTodo();
        urgentBook.add("高等数学 A", "今天交", "2026-12-01");
        urgentBook.add("大学英语", "下周交", "2026-12-08");
        Calendar cal = Calendar.getInstance();
        cal.clear();
        cal.set(2026, Calendar.DECEMBER, 1, 10, 0, 0);
        java.util.Set<String> urgent = urgentBook.urgentCourseKeys(cal.getTimeInMillis());
        assertTrue(urgent.contains(CourseTodo.normalizeCourseKey("高等数学A")));
        assertFalse(urgent.contains(CourseTodo.normalizeCourseKey("大学英语")));
    }
}
