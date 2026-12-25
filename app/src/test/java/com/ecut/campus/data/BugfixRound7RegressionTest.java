package com.ecut.campus.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.ecut.campus.ScheduleSettings;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;

/** 第九轮深度排查报告回归单测（#139 ~ #156 数据层与小组件模型覆盖）。 */
public class BugfixRound7RegressionTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static long cnTime(int y, int m, int d, int h, int min) {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"));
        cal.set(Calendar.MILLISECOND, 0);
        cal.set(y, m - 1, d, h, min, 0);
        return cal.getTimeInMillis();
    }

    private static JSONObject validTimetableJson(String semId) throws Exception {
        Timetable t = new Timetable();
        t.semester.id = semId;
        t.semester.name = semId;
        t.semester.startDate = "2026-09-07";
        Timetable.Course c = new Timetable.Course();
        c.key = "k1";
        c.name = "高等数学";
        Timetable.Session s = new Timetable.Session();
        s.dayOfWeek = 1;
        s.startSection = 1;
        s.endSection = 2;
        s.weeks.addAll(Arrays.asList(1, 2, 3));
        s.location = "A101";
        c.sessions.add(s);
        t.courses.add(c);
        return t.toJson();
    }

    private static JSONObject wrapArchive(JSONObject tt) throws Exception {
        return new JSONObject()
                .put("schemaVersion", 1)
                .put("activeSemesterId", "2026-2027-1")
                .put("timetables", new JSONArray().put(tt));
    }

    // ---------- #139: 损坏的全量备份拒绝覆盖正常课表及作息 ----------

    @Test
    public void bug139_rejectsCorruptedCoursesSessionsAndScheduleInBackup() throws Exception {
        // 1. courses 为字符串
        JSONObject badCoursesStr = validTimetableJson("2026-2027-1");
        badCoursesStr.put("courses", "corrupted");
        JSONObject bk1 = AppBackup.build("1.7.6", "2026-12-25",
                wrapArchive(badCoursesStr), null, null, null, null, null);
        assertThrows(JSONException.class, () -> AppBackup.validateBeforeRestore(bk1));

        // 2. 缺少 courses 字段
        JSONObject missingCourses = validTimetableJson("2026-2027-1");
        missingCourses.remove("courses");
        JSONObject bk2 = AppBackup.build("1.7.6", "2026-12-25",
                wrapArchive(missingCourses), null, null, null, null, null);
        assertThrows(JSONException.class, () -> AppBackup.validateBeforeRestore(bk2));

        // 3. sessions 为字符串
        JSONObject badSessions = validTimetableJson("2026-2027-1");
        badSessions.getJSONArray("courses").getJSONObject(0).put("sessions", "broken");
        JSONObject bk3 = AppBackup.build("1.7.6", "2026-12-25",
                wrapArchive(badSessions), null, null, null, null, null);
        assertThrows(JSONException.class, () -> AppBackup.validateBeforeRestore(bk3));

        // 4. 损坏的作息配置（非法首节时间 / 非数组 sections）不能回退为 08:30 默认作息
        JSONObject badSched = new JSONObject()
                .put("schemaVersion", 1)
                .put("firstClassStart", "not-a-time")
                .put("sectionCount", 12)
                .put("sections", "invalid");
        JSONObject bk4 = AppBackup.build("1.7.6", "2026-12-25",
                wrapArchive(validTimetableJson("2026-2027-1")), badSched, null, null, null, null);
        assertThrows(JSONException.class, () -> AppBackup.validateBeforeRestore(bk4));

        // 5. 合法主动备份的空课表（courses: []）+ 合法作息必须正常通过
        Timetable emptyTt = new Timetable();
        emptyTt.semester.id = "2026-2027-1";
        JSONObject validSched = ScheduleSettings.createDefault().toJson();
        JSONObject bkOk = AppBackup.build("1.7.6", "2026-12-25",
                wrapArchive(emptyTt.toJson()), validSched, null, null, null, null);
        AppBackup.validateBeforeRestore(bkOk);
    }

    // ---------- #140: 清空本地数据时连同删除 timetable_last_good.json 及副本 ----------

    @Test
    public void bug140_clearLastGoodSnapshotDeletesMainTmpAndBak() throws Exception {
        File dir = tmp.newFolder("files");
        File f1 = new File(dir, TimetableStore.LAST_GOOD_FILE);
        File f2 = new File(dir, "timetable_last_good.json.tmp");
        File f3 = new File(dir, "timetable_last_good.json.bak");
        for (File f : Arrays.asList(f1, f2, f3)) {
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write("{}".getBytes(StandardCharsets.UTF_8));
            }
            assertTrue(f.exists());
        }
        TimetableStore.clearLastGoodSnapshotInDir(dir);
        assertFalse(f1.exists());
        assertFalse(f2.exists());
        assertFalse(f3.exists());
    }

    // ---------- #146 & #147 & #148: 缓考不推送、82 vs 82.0 不误报、撤回部分成绩保留其余未读 ----------

    private static Grades makeGrades(String semId, Grades.CourseGrade... courses) {
        Grades g = new Grades();
        Grades.SemesterGrades s = new Grades.SemesterGrades();
        s.id = semId;
        s.courses.addAll(Arrays.asList(courses));
        g.semesters.add(s);
        return g;
    }

    private static Grades.CourseGrade cg(String code, String name, String score, Double val) {
        Grades.CourseGrade c = new Grades.CourseGrade();
        c.code = code;
        c.name = name;
        c.score = score;
        c.scoreValue = val;
        c.examType = "正常考试";
        c.credit = 3.0;
        return c;
    }

    @Test
    public void bug146_deferredOrPendingNewGradeDoesNotNotify() {
        Grades before = makeGrades("2026-2027-1", cg("M1", "高等数学", "85", 85.0));
        Grades after = makeGrades("2026-2027-1",
                cg("M1", "高等数学", "85", 85.0),
                cg("E1", "大学英语", "缓考", null),
                cg("P1", "大学物理", "待考", null),
                cg("C1", "计算机基础", "成绩待公布", null),
                cg("X1", "体育", "", null));

        assertTrue("新增缓考/待考/待公布/空白成绩不应推送出成绩提醒",
                GradeDiff.newGrades(before, after).isEmpty());
        assertTrue(GradeDiff.newKeys(before, after).isEmpty());

        // 缓考转为正式 82 分时正常推送
        Grades published = makeGrades("2026-2027-1",
                cg("M1", "高等数学", "85", 85.0),
                cg("E1", "大学英语", "82", 82.0));
        List<Grades.CourseGrade> fresh = GradeDiff.newGrades(after, published);
        assertEquals(1, fresh.size());
        assertEquals("大学英语", fresh.get(0).name);
    }

    @Test
    public void bug147_numericFormatChangeDoesNotTriggerFalseNewGrade() {
        Grades g82 = makeGrades("2026-2027-1", cg("E1", "大学英语", "82", 82.0));
        Grades g820 = makeGrades("2026-2027-1", cg("E1", "大学英语", "82.0", 82.0));
        Grades g83 = makeGrades("2026-2027-1", cg("E1", "大学英语", "83", 83.0));

        assertTrue("82 -> 82.0 仅格式变化，不应推送新成绩",
                GradeDiff.newGrades(g82, g820).isEmpty());
        assertTrue("82.0 -> 82.0 不应推送",
                GradeDiff.newGrades(g820, g820).isEmpty());
        assertEquals("82.0 -> 83 真实改分必须推送",
                1, GradeDiff.newGrades(g820, g83).size());
    }

    @Test
    public void bug148_withdrawingOneGradePreservesRemainingUnreadCourses() {
        Grades.CourseGrade m2 = cg("M2", "数学2", "88", 88.0);
        Grades.CourseGrade m3 = cg("M3", "数学3", "91", 91.0);
        Grades afterWithdraw = makeGrades("2026-2027-1", m2);

        Set<String> oldUnread = new HashSet<>(Arrays.asList(
                GradeDiff.key("2026-2027-1", m2),
                GradeDiff.key("2026-2027-1", m3)));
        Set<String> migrated = GradeDiff.migrateAndPruneUnreadKeys(oldUnread, afterWithdraw);
        assertEquals(1, migrated.size());
        assertTrue(migrated.contains(GradeDiff.key("2026-2027-1", m2)));

        List<Grades.CourseGrade> remaining = GradeDiff.coursesForKeys(afterWithdraw, migrated);
        assertEquals(1, remaining.size());
        assertEquals("数学2", remaining.get(0).name);
    }

    // ---------- #149 & #150 & #153: 今日课程自动预告明日考试、显示配置开关、剩余门数准确 ----------

    private static DayPlan.Item classItem(String name, String code, int sMin, int eMin, String room) {
        DayPlan.Item it = new DayPlan.Item();
        it.name = name;
        it.courseCode = code;
        it.teacher = "张老师";
        it.location = room;
        it.startMin = sMin;
        it.endMin = eMin;
        it.sections = "1-2节";
        it.tag = "";
        it.colorIndex = 0;
        return it;
    }

    @Test
    public void bug149_autoTomorrowPreviewIncludesTomorrowExams() throws Exception {
        ExamCountdown.Entry tmrExam = ExamCountdown.parseOne(new JSONObject()
                .put("name", "英语")
                .put("time", "2026-12-24 08:30-10:00")
                .put("room", "B302")
                .put("seat", "12"));
        WidgetStyle.Config cfg = new WidgetStyle.Config();
        cfg.showExams = true;
        cfg.autoTomorrowEvening = true;

        // 2026-12-23 21:00 今天课已上完，明天无普通课程但有 1 场英语考试
        DayPlan.Item finishedToday = classItem("数学1", "M1", 8 * 60 + 30, 10 * 60, "A101");
        WidgetDay.Card card = WidgetDay.buildEnhanced(
                WidgetDay.OK, "2026-12-23", 16, "2026-09-07",
                Collections.singletonList(finishedToday),
                Collections.emptyList(),
                21 * 60, 4, WidgetDay.WIDE,
                null, "", 0,
                Collections.singletonList(tmrExam),
                Collections.emptyMap(), Collections.emptySet(), cfg);

        assertFalse("明天有考试时不应提示明天也没课好好休息", card.note.contains("明天也没课"));
        assertEquals(1, card.chips.size());
        assertTrue(card.chips.get(0).isExam);
        assertEquals("英语", card.chips.get(0).name);
        assertTrue(card.chips.get(0).line.contains("08:30 - 10:00"));
        assertTrue(card.chips.get(0).line.contains("B302"));
        assertTrue(card.chips.get(0).tag.contains("明天"));
    }

    @Test
    public void bug150_hideRoomAndShowCourseCodeHonoredInAutoTomorrowAndWeatherWidget() {
        WidgetStyle.Config cfg = new WidgetStyle.Config();
        cfg.showRoom = false;
        cfg.showCourseCode = true;
        cfg.autoTomorrowEvening = true;

        DayPlan.Item finishedToday = classItem("旧课", "OLD", 8 * 60 + 30, 10 * 60, "C101");
        DayPlan.Item tomorrowClass = classItem("数学1", "M1", 10 * 60 + 15, 11 * 60 + 45, "A101");

        WidgetDay.Card autoTmr = WidgetDay.buildEnhanced(
                WidgetDay.OK, "2026-12-23", 16, "2026-09-07",
                Collections.singletonList(finishedToday),
                Collections.singletonList(tomorrowClass),
                21 * 60, 4, WidgetDay.WIDE,
                null, "", 0,
                Collections.emptyList(), Collections.emptyMap(), Collections.emptySet(), cfg);
        assertEquals(1, autoTmr.chips.size());
        assertTrue("自动预告应带课程号 [M1]", autoTmr.chips.get(0).name.contains("[M1]"));
        assertFalse("关闭显示教室后自动预告不应暴露 A101", autoTmr.chips.get(0).line.contains("A101"));

        WidgetWeatherTravel.Snapshot wSnap = WidgetWeatherTravel.build(
                RainForecast.Campus.WUYINGSHAN, null,
                WidgetDay.OK, "2026-12-23",
                Collections.singletonList(tomorrowClass),
                Collections.emptyList(),
                9 * 60, cnTime(2026, 12, 23, 9, 0), 10, cfg);
        assertTrue("天气出行组件应尊重 showCourseCode", wSnap.courseLine.contains("[M1]"));
        assertFalse("天气出行组件关闭 showRoom 后不应显示 A101", wSnap.courseLine.contains("A101"));
    }

    @Test
    public void bug153_keepFinishedCoursesCountsOnlyRemainingClasses() {
        WidgetStyle.Config cfg = new WidgetStyle.Config();
        cfg.hideFinished = false;
        DayPlan.Item done = classItem("数学1", "M1", 8 * 60 + 30, 10 * 60, "A101");
        DayPlan.Item later = classItem("数学2", "M2", 14 * 60, 15 * 60 + 30, "A102");

        // 11:00：1 门已结束、1 门未上 -> 标题应为「还有 1 门课要上」，列表展示 2 门
        WidgetDay.Card midDay = WidgetDay.buildEnhanced(
                WidgetDay.OK, "2026-12-23", 16, "2026-09-07",
                Arrays.asList(done, later), Collections.emptyList(),
                11 * 60, 4, WidgetDay.WIDE,
                null, "", 0, Collections.emptyList(),
                Collections.emptyMap(), Collections.emptySet(), cfg);
        assertTrue(midDay.title.contains("还有 1 门"));
        assertEquals(2, midDay.chips.size());
        assertEquals("已结束", midDay.chips.get(0).tag);

        // 18:00：全部结束 -> 标题绝不能说「还有 2 门课要上」
        WidgetDay.Card allDone = WidgetDay.buildEnhanced(
                WidgetDay.OK, "2026-12-23", 16, "2026-09-07",
                Arrays.asList(done, later), Collections.emptyList(),
                18 * 60, 4, WidgetDay.WIDE,
                null, "", 0, Collections.emptyList(),
                Collections.emptyMap(), Collections.emptySet(), cfg);
        assertFalse(allDone.title.contains("还有"));
        assertTrue(allDone.title.contains("已全部结束"));
    }

    // ---------- #151 & #152: 未确定考试时间与无课表时保留已同步考试 ----------

    @Test
    public void bug151_uncertainExamTimeHandledSafelyInSmartCardTomorrowAndTimeline() throws Exception {
        // 场景一：只有开始时间 09:00，无结束时间（endEstimated = true）
        ExamCountdown.Entry startOnly = ExamCountdown.parseOne(new JSONObject()
                .put("name", "英语考试")
                .put("time", "2026-12-24 09:00")
                .put("room", "B201"));
        assertTrue(startOnly.hasExactStart());
        assertTrue(startOnly.endEstimated);
        assertFalse(startOnly.hasClock());

        long now0930 = cnTime(2026, 12, 24, 9, 30);
        WidgetSmartCard.Snapshot smart = WidgetSmartCard.build(
                WidgetDay.OK, "2026-12-24", 16, "2026-09-07",
                Collections.emptyList(), Collections.emptyList(),
                Collections.singletonList(startOnly), null, null,
                now0930, 9 * 60 + 30, 10, new WidgetStyle.Config());
        assertEquals(WidgetSmartCard.STATE_EXAM_LIVE, smart.state);
        assertEquals(-1L, smart.countdownTargetMs);
        assertEquals(-1, smart.progress);
        assertTrue(smart.readout.contains("已开考"));
        assertTrue(smart.footer.contains("结束时间待定"));

        WidgetTomorrow.Card tmr = WidgetTomorrow.build(
                WidgetDay.OK, "2026-12-24", 16, Collections.emptyList(),
                Collections.singletonList(startOnly), "", 5, new WidgetStyle.Config());
        assertEquals(1, tmr.rows.size());
        assertFalse("明日课表汇总不应出现 09:00–09:00", tmr.footer.contains("09:00–09:00"));
        assertTrue(tmr.footer.contains("结束待定"));

        // 场景二：时间待定考试 + 下午 13:30 课程 -> 时间轴不捏造 08:00–10:00 及 3h30m 假午休
        ExamCountdown.Entry tbdExam = ExamCountdown.parseOne(new JSONObject()
                .put("name", "待安排考试")
                .put("time", "2026-12-24")
                .put("room", "1201"));
        assertFalse(tbdExam.hasExactStart());
        DayPlan.Item afternoonClass = classItem("数学1", "M1", 13 * 60 + 30, 15 * 60, "A101");

        WidgetTimeline.Card tl = WidgetTimeline.build(
                WidgetDay.OK, "2026-12-24", 16,
                Collections.singletonList(afternoonClass),
                Collections.singletonList(tbdExam),
                10 * 60, new WidgetStyle.Config());
        assertEquals("仅包含待定考试与下午课程，不应凭空生成午休条", 2, tl.nodes.size());
        for (WidgetTimeline.Node n : tl.nodes) {
            assertFalse("待定考试不能参与计算午休", n.status == WidgetTimeline.STATUS_BREAK);
        }
        assertEquals("待定", tl.nodes.get(0).timeText);
        assertEquals("时间待定", tl.nodes.get(0).rightBadge);
    }

    @Test
    public void bug152_withoutTimetableTomorrowAndTimelineStillShowSyncedExams() throws Exception {
        ExamCountdown.Entry todayExam = ExamCountdown.parseOne(new JSONObject()
                .put("name", "智能交通系统")
                .put("time", "2026-12-24 08:30-10:00")
                .put("room", "1404"));
        ExamCountdown.Entry tmrExam = ExamCountdown.parseOne(new JSONObject()
                .put("name", "交通大数据")
                .put("time", "2026-12-25 10:30-12:00")
                .put("room", "1302"));

        WidgetTomorrow.Card tmr = WidgetTomorrow.build(
                WidgetDay.NO_TIMETABLE, "2026-12-25", 0, null,
                Arrays.asList(todayExam, tmrExam), "", 5, new WidgetStyle.Config());
        assertEquals(1, tmr.rows.size());
        assertEquals("交通大数据", tmr.rows.get(0).name);
        assertTrue(tmr.emptyNote.isEmpty());

        WidgetTimeline.Card tl = WidgetTimeline.build(
                WidgetDay.NO_TIMETABLE, "2026-12-24", 0, null,
                Arrays.asList(todayExam, tmrExam), 8 * 60, new WidgetStyle.Config());
        assertEquals(1, tl.nodes.size());
        assertEquals("智能交通系统", tl.nodes.get(0).title);
        assertTrue(tl.emptyNote.isEmpty());
    }

    // ---------- #154: 快捷工具箱明日课表跳转参数与跨周定位 ----------

    @Test
    public void bug154_toolboxTomorrowOpensTomorrowAndAdvancesWeekOnSunday() {
        assertEquals("tomorrow", WidgetToolbox.openValueForKey(WidgetToolbox.ACT_TOMORROW));
        assertEquals("today", WidgetToolbox.openValueForKey(WidgetToolbox.ACT_TODAY));
        // 2026-09-07 为第 1 周周一，2026-09-13 为第 1 周周日，明日 2026-09-14 应跨入第 2 周
        assertEquals(2, WidgetToolbox.tomorrowTargetWeek("2026-09-07", "2026-09-13", 1, 20));
        // 周三的明日仍为第 1 周
        assertEquals(1, WidgetToolbox.tomorrowTargetWeek("2026-09-07", "2026-09-09", 1, 20));
    }

    // ---------- #156: 跨午夜考试不被近期考试组件误标为「今天」 ----------

    @Test
    public void bug156_postMidnightNextDayExamIsNotMarkedAsToday() throws Exception {
        ExamCountdown.Entry midnightNextDay = ExamCountdown.parseOne(new JSONObject()
                .put("name", "跨午夜考试")
                .put("time", "2026-12-24 01:00-02:30")
                .put("room", "1101"));
        long now2300PrevDay = cnTime(2026, 12, 23, 23, 0);
        WidgetExamList.Card cardPrev = WidgetExamList.build(
                Collections.singletonList(midnightNextDay), now2300PrevDay, now2300PrevDay, 4, false);
        assertEquals(1, cardPrev.rows.size());
        assertFalse("12-23 23:00 查看 12-24 01:00 考试时 isToday 必须为 false",
                cardPrev.rows.get(0).isToday);

        long now0030SameDay = cnTime(2026, 12, 24, 0, 30);
        WidgetExamList.Card cardSame = WidgetExamList.build(
                Collections.singletonList(midnightNextDay), now0030SameDay, now0030SameDay, 4, false);
        assertEquals(1, cardSame.rows.size());
        assertTrue("12-24 00:30 查看 12-24 01:00 考试时 isToday 必须为 true",
                cardSame.rows.get(0).isToday);
    }
}
