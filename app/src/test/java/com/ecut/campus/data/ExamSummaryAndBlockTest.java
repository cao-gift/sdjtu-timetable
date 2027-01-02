package com.ecut.campus.data;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

/** 课表考试块剩余天数文案与考试安排页顶部统计摘要测试。 */
public class ExamSummaryAndBlockTest {

    private static long cnMillis(int year, int month, int day, int hour, int minute) {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"), Locale.US);
        c.clear();
        c.set(year, month - 1, day, hour, minute, 0);
        return c.getTimeInMillis();
    }

    private static ExamCountdown.Entry entry(String name, String code, String time, String room, String seat)
            throws Exception {
        JSONObject o = new JSONObject()
                .put("name", name)
                .put("code", code)
                .put("time", time)
                .put("room", room)
                .put("seat", seat);
        return ExamCountdown.parseOne(o);
    }

    @Test
    public void shortBlockCountdownFormatsCompactStates() throws Exception {
        ExamCountdown.Entry e = entry("道路交通安全", "331108", "2027-01-07 10:30~12:00", "1214", "");

        assertEquals("剩 5 天", ExamCountdown.shortBlockCountdown(e, cnMillis(2027, 1, 2, 13, 30)));
        assertEquals("明天", ExamCountdown.shortBlockCountdown(e, cnMillis(2027, 1, 6, 18, 0)));
        assertEquals("今天", ExamCountdown.shortBlockCountdown(e, cnMillis(2027, 1, 7, 1, 0)));
        assertEquals("剩 2 小时", ExamCountdown.shortBlockCountdown(e, cnMillis(2027, 1, 7, 8, 20)));
        assertEquals("剩 25 分", ExamCountdown.shortBlockCountdown(e, cnMillis(2027, 1, 7, 10, 5)));
        assertEquals("进行中", ExamCountdown.shortBlockCountdown(e, cnMillis(2027, 1, 7, 11, 0)));
        assertEquals("已结束", ExamCountdown.shortBlockCountdown(e, cnMillis(2027, 1, 7, 12, 30)));

        ExamCountdown.Entry tbd = entry("体育", "0001", "待公布", "", "");
        assertEquals("", ExamCountdown.shortBlockCountdown(tbd, cnMillis(2027, 1, 2, 13, 30)));
    }

    @Test
    public void summarizeCountsBucketsAndPicksEarliestUpcoming() throws Exception {
        long now = cnMillis(2027, 1, 2, 13, 30);
        ExamCountdown.Entry past = entry("线性代数", "1001", "2026-12-30 08:30~10:00", "1101", "");
        ExamCountdown.Entry soon2 = entry("道路交通安全", "1003", "2027-01-07 10:30~12:00", "1214", "");
        ExamCountdown.Entry soon1 = entry("专业俄语", "1002", "2027-01-04 08:30~10:00", "1215", "");
        ExamCountdown.Entry tbd = entry("课程设计", "1004", "", "", "");

        List<ExamCountdown.Entry> all = Arrays.asList(past, soon2, tbd, soon1);
        ExamCountdown.Summary s = ExamCountdown.summarize(all, now);

        assertEquals(4, s.total);
        assertEquals(2, s.upcomingCount);
        assertEquals(1, s.tbdCount);
        assertEquals(1, s.finishedCount);
        assertNotNull(s.nextExam);
        assertEquals("专业俄语", s.nextExam.name);
        assertEquals("1月4日 周一 · 08:30-10:00", ExamCountdown.formatExamTime(s.nextExam));
        assertEquals("专业俄语 · 1月4日 周一 · 08:30-10:00 · 1215",
                ExamCountdown.formatNextExamSummary(s.nextExam));

        ExamCountdown.Summary empty = ExamCountdown.summarize(Collections.emptyList(), now);
        assertEquals(0, empty.total);
        assertNull(empty.nextExam);
    }

    @Test
    public void examExporterGeneratesValidXlsxWorkbook() throws Exception {
        long now = cnMillis(2027, 1, 2, 13, 30);
        List<ExamCountdown.Entry> list = Arrays.asList(
                entry("道路交通安全", "331108", "2027-01-07 10:30~12:00", "1214", "12"),
                entry("线性代数", "1001", "2026-12-30 08:30~10:00", "1101", ""));
        byte[] bytes = ExamExporter.toXlsx(list, "2026-2027-1", now, "2027-01-02 14:00");
        org.junit.Assert.assertTrue(bytes.length > 500);
        assertEquals('P', (char) bytes[0]);
        assertEquals('K', (char) bytes[1]);
        assertEquals("考试安排_2026-2027-1_20270102.xlsx",
                ExamExporter.suggestedFileName("2026-2027-1", "20270102"));
        assertEquals(0, ExamExporter.toXlsx(Collections.emptyList(), "2026-2027-1", now, "").length);
    }

    @Test
    public void isPastBlockEvaluatesPastCurrentAndFutureClasses() {
        // 第19周：2026-12-28(周一) .. 2027-01-03(周日)；当前为 2027-01-02(周六) 13:37 (817分)
        String start = "2026-08-24"; // 第19周周一 = 2026-12-28
        String today = "2027-01-02";
        int nowMin = 13 * 60 + 37;

        org.junit.Assert.assertTrue(TimetableLayout.isPastBlock(start, 19, 19, 1, 600, today, 6, nowMin));
        org.junit.Assert.assertTrue(TimetableLayout.isPastBlock(start, 19, 19, 6, 705, today, 6, nowMin));
        org.junit.Assert.assertFalse(TimetableLayout.isPastBlock(start, 19, 19, 6, 900, today, 6, nowMin));
        org.junit.Assert.assertFalse(TimetableLayout.isPastBlock(start, 19, 19, 7, 600, today, 6, nowMin));
        org.junit.Assert.assertTrue(TimetableLayout.isPastBlock(start, 18, 19, 7, 1200, today, 6, nowMin));
        org.junit.Assert.assertFalse(TimetableLayout.isPastBlock(start, 20, 19, 1, 600, today, 6, nowMin));

        // 未设置开学日期时按周次与星期回退判断
        org.junit.Assert.assertTrue(TimetableLayout.isPastBlock("", 18, 19, 5, 600, today, 6, nowMin));
        org.junit.Assert.assertTrue(TimetableLayout.isPastBlock("", 19, 19, 5, 600, today, 6, nowMin));
        org.junit.Assert.assertFalse(TimetableLayout.isPastBlock("", 19, 19, 6, 900, today, 6, nowMin));
    }
}
