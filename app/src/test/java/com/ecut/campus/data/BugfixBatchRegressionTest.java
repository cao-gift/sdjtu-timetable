package com.ecut.campus.data;

import static org.junit.Assert.*;

import com.ecut.campus.ScheduleSettings;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 针对 v1.7.6 隐藏 BUG 修复（批次 1/2/3）的集中纯 Java 回归测试（全部脱敏数据）。 */
public class BugfixBatchRegressionTest {

    @Test
    public void planProgressRejectsNotPassedAndDifferentCodeBorrowing() {
        Grades g = new Grades();
        Grades.SemesterGrades sem = new Grades.SemesterGrades();
        sem.id = "2025-2026-1";
        Grades.CourseGrade m1 = new Grades.CourseGrade();
        m1.code = "M1";
        m1.name = "高等数学";
        m1.score = "82";
        m1.scoreValue = 82.0;
        m1.isPassed = true;
        sem.courses.add(m1);

        Grades.CourseGrade m2 = new Grades.CourseGrade();
        m2.code = "M2";
        m2.name = "高等数学";
        m2.score = "45";
        m2.scoreValue = 45.0;
        m2.isPassed = false;
        sem.courses.add(m2);
        g.semesters.add(sem);

        PlanProgress idx = PlanProgress.index(g, new Timetable());
        // #19: M2 命中自身 45 分 FAILED，不得借用 M1 的 82 分
        PlanProgress.CourseMatch mm2 = idx.match("M2", "高等数学", "");
        assertEquals(PlanProgress.Status.FAILED, mm2.status);
        assertEquals("45", mm2.scoreLabel);

        // #19: M3 与 M1 同名异号，无自身成绩也不得借用 M1
        PlanProgress.CourseMatch mm3 = idx.match("M3", "高等数学", "");
        assertEquals(PlanProgress.Status.UNTAKEN, mm3.status);

        // #18: 原始状态文本「未通过」不得误判 PASSED
        PlanProgress.CourseMatch rawFailed = idx.match("X999", "编译原理", "未通过");
        assertEquals(PlanProgress.Status.FAILED, rawFailed.status);
    }

    @Test
    public void gradesEvaluatePassedRejectsBlankDeferredAndF() {
        assertFalse(Grades.evaluatePassed("", null));
        assertFalse(Grades.evaluatePassed("缓考", null));
        assertFalse(Grades.evaluatePassed("待公布", null));
        assertFalse(Grades.evaluatePassed("F", null));
        assertFalse(Grades.evaluatePassed("不及格", null));
        assertFalse(Grades.evaluatePassed("45", 45.0));
        assertTrue(Grades.evaluatePassed("82", 82.0));
        assertTrue(Grades.evaluatePassed("优秀", null));
        assertTrue(Grades.evaluatePassed("合格", null));
        assertTrue(Grades.isScorePending("", null));
        assertTrue(Grades.isScorePending("缓考", null));
        assertFalse(Grades.isScorePending("82", 82.0));
    }

    @Test
    public void weekRangeHandlesMixedParityAndChineseConnector() {
        WeekRange.Parsed mixed = WeekRange.parse("1-4周(单),5-8周(双)");
        assertTrue(mixed.ok());
        assertEquals(Arrays.asList(1, 3, 6, 8), mixed.weeks);

        WeekRange.Parsed cn = WeekRange.parse("1至4周");
        assertTrue(cn.ok());
        assertEquals(Arrays.asList(1, 2, 3, 4), cn.weeks);
    }

    @Test
    public void qiangzhiMergerSplitsPartialOverlapDifferentLocations() {
        Timetable.Course c = new Timetable.Course();
        c.name = "数据结构";
        c.code = "CS201";
        c.teacher = "张三";

        Timetable.Session s1 = new Timetable.Session();
        s1.dayOfWeek = 1; s1.startSection = 1; s1.endSection = 2;
        s1.weeks.addAll(Arrays.asList(1, 2, 3, 4));
        s1.weeksRaw = "1-4周";
        s1.location = "A101";

        Timetable.Session s2 = new Timetable.Session();
        s2.dayOfWeek = 1; s2.startSection = 1; s2.endSection = 2;
        s2.weeks.addAll(Arrays.asList(3, 4, 5, 6));
        s2.weeksRaw = "3-6周";
        s2.location = "B202";

        c.sessions.add(s1);
        c.sessions.add(s2);

        List<Timetable.Course> list = new java.util.ArrayList<>(Collections.singletonList(c));
        QiangzhiMerger.mergeOverlaps(list);

        // 第 1-2 周只看 A101，第 3-4 周两地，第 5-6 周只看 B202
        String w2Loc = "", w3Loc = "", w5Loc = "";
        for (Timetable.Session s : c.sessions) {
            if (s.weeks.contains(2)) w2Loc = s.location;
            if (s.weeks.contains(3)) w3Loc = s.location;
            if (s.weeks.contains(5)) w5Loc = s.location;
        }
        assertEquals("A101", w2Loc);
        assertEquals("A101 / B202", w3Loc);
        assertEquals("B202", w5Loc);
    }

    @Test
    public void syncDiffDetectsRoomSwapAndSameNameDifferentCodesWithoutOrderFalsePositive() {
        Timetable before = new Timetable();
        Timetable.Course a1 = makeCourse("高数", "M1", "张三",
                session(1, 1, 2, "A101", 1, 2),
                session(2, 1, 2, "B202", 1, 2),
                session(3, 1, 2, "A101", 1, 2));
        Timetable.Course a2 = makeCourse("高数", "M2", "李四",
                session(4, 3, 4, "A101", 1, 2));
        before.courses.add(a1);
        before.courses.add(a2);

        // 只反转时段顺序不报变化
        Timetable reordered = new Timetable();
        reordered.courses.add(makeCourse("高数", "M1", "张三",
                session(3, 1, 2, "A101", 1, 2),
                session(2, 1, 2, "B202", 1, 2),
                session(1, 1, 2, "A101", 1, 2)));
        reordered.courses.add(makeCourse("高数", "M2", "李四",
                session(4, 3, 4, "A101", 1, 2)));
        assertEquals("", SyncDiff.summarize(before, reordered));

        // 周三从 A101 改成 B202 且同名异号 M2 改成 A201 都应检出
        Timetable after = new Timetable();
        after.courses.add(makeCourse("高数", "M1", "张三",
                session(1, 1, 2, "A101", 1, 2),
                session(2, 1, 2, "B202", 1, 2),
                session(3, 1, 2, "B202", 1, 2)));
        after.courses.add(makeCourse("高数", "M2", "李四",
                session(4, 3, 4, "A201", 1, 2)));
        String diff = SyncDiff.summarize(before, after);
        assertTrue(diff.contains("M1"));
        assertTrue(diff.contains("M2"));
    }

    @Test
    public void examCountdownValidatesTbdSingleClockInvalidDateAndSimultaneousReminders() throws Exception {
        // #06: 待定时间不捏造 09:00-11:00，不发小时级提醒，不导出定时 ICS
        ExamCountdown.Entry tbd = ExamCountdown.parseOne(new JSONObject()
                .put("name", "高等数学").put("time", "2026-12-30 时间待定").put("room", "B302"));
        assertTrue(tbd.hasDate());
        assertFalse(tbd.hasExactStart());
        assertFalse(tbd.hasClock());
        assertTrue(ExamCountdown.nextReminders(Collections.singletonList(tbd), 0L).isEmpty());
        assertNull(IcsExporter.exportExams(Collections.singletonList(tbd), "测试"));

        // #41: 仅开始时刻、倒序时间与非法 25:15
        ExamCountdown.Entry onlyStart = ExamCountdown.parseOne(new JSONObject()
                .put("name", "线代").put("time", "2026-12-30 10:15"));
        assertTrue(onlyStart.hasExactStart());
        assertFalse(onlyStart.hasClock());
        assertTrue(onlyStart.endEstimated);

        ExamCountdown.Entry reversed = ExamCountdown.parseOne(new JSONObject()
                .put("name", "英语").put("time", "2026-12-30 10:15-10:00"));
        assertFalse(reversed.hasExactStart());

        ExamCountdown.Entry badHour = ExamCountdown.parseOne(new JSONObject()
                .put("name", "物理").put("time", "2026-12-30 25:15-16:00"));
        assertFalse(badHour.hasExactStart());

        // #15: 2 月 30 日非法日期被拒绝
        ExamCountdown.Entry badDate = ExamCountdown.parseOne(new JSONObject()
                .put("name", "化学").put("time", "2026-02-30 10:15-11:45"));
        assertFalse(badDate.hasDate());

        // #14 & #43: 同刻双考试均返回；距开考 119 分钟精细显示 1 小时 59 分
        ExamCountdown.Entry e1 = ExamCountdown.parseOne(new JSONObject()
                .put("name", "数学").put("time", "2026-12-30 10:15-11:45").put("room", "A101"));
        ExamCountdown.Entry e2 = ExamCountdown.parseOne(new JSONObject()
                .put("name", "英语").put("time", "2026-12-30 10:15-11:45").put("room", "B202"));
        List<ExamCountdown.ReminderTrigger> batch =
                ExamCountdown.nextReminders(Arrays.asList(e1, e2), e1.startMillis - 2 * ExamCountdown.ONE_DAY_MS);
        assertEquals(2, batch.size());

        String label119 = ExamCountdown.countdownLabel(e1, e1.startMillis - 119L * 60_000L);
        assertEquals("剩 1 小时 59 分", label119);
    }

    @Test
    public void studyRoomRejectsMissingSectionsAndLateNightExpiredTime() throws Exception {
        JSONObject partial = new JSONObject()
                .put("name", "1号楼 305")
                .put("periods", new JSONArray()
                        .put(new JSONObject().put("period", "第1、2节").put("state", "free"))
                        .put(new JSONObject().put("period", "第5、6节").put("state", "free")));
        // #08: 缺少 3-4 节记录时，查询 1-6 节必须为 false
        assertFalse(SdjtuStudyFormat.isFreeForSectionRange(partial, 1, 6));
        assertTrue(SdjtuStudyFormat.isFreeForSectionRange(partial, 1, 2));

        // #39: 21:00 超过当日末节后不再报「可用至 20:35」
        ScheduleSettings sched = ScheduleSettings.createDefault();
        SdjtuStudyFormat.StudyRecommendation late = SdjtuStudyFormat.evaluateStudy(
                partial, "", true, 21 * 60, sched);
        assertEquals("", late.untilTime);
        assertEquals("今日已结束", SdjtuStudyFormat.availableUntilPhrase(late, "free"));
    }

    @Test
    public void freeTimeAndWeekOverlayRespectCourseKeyAndMoves() {
        Timetable t = new Timetable();
        Timetable.Course m1 = makeCourse("高数", "M1", "张三", session(1, 1, 2, "A101", 1));
        m1.key = "k_m1";
        Timetable.Course m2 = makeCourse("高数", "M2", "李四", session(1, 1, 2, "B202", 1));
        m2.key = "k_m2";
        t.courses.add(m1);
        t.courses.add(m2);

        // #29: 只调走 M2，M1 原时段不受影响
        Timetable.Adjust mv = new Timetable.Adjust();
        mv.id = "adj1";
        mv.type = Timetable.Adjust.MOVE;
        mv.name = "高数";
        mv.courseKey = "k_m2";
        mv.week = 1; mv.day = 1; mv.start = 1; mv.end = 2;
        mv.toWeek = 1; mv.toDay = 2; mv.toStart = 3; mv.toEnd = 4;
        t.adjusts.add(mv);

        WeekOverlay ov = WeekOverlay.build(t, "", 1);
        assertFalse(ov.cancelled.containsKey(m1.sessions.get(0)));
        assertTrue(ov.cancelled.containsKey(m2.sessions.get(0)));
        assertEquals(1, ov.extras.size());
        assertEquals("k_m2", ov.extras.get(0).course.key);

        // #10: 共同空闲反映调课（周二 3-4 节应忙碌）
        boolean[][] busy = FreeTime.busy(t, 1, 10);
        assertTrue(busy[1][2]);
        assertTrue(busy[1][3]);
    }

    @Test
    public void gpaSimulatorKeepsSameNameDifferentCodeAndPendingCourses() {
        Timetable tt = new Timetable();
        tt.semester.id = "2026-2027-1";
        Timetable.Course c1 = new Timetable.Course();
        c1.code = "M1"; c1.name = "高等数学"; c1.credit = 3.0;
        Timetable.Course c2 = new Timetable.Course();
        c2.code = "M2"; c2.name = "高等数学"; c2.credit = 4.0;
        tt.courses.add(c1);
        tt.courses.add(c2);

        Grades g = new Grades();
        Grades.SemesterGrades sg = new Grades.SemesterGrades();
        sg.id = "2026-2027-1";
        Grades.CourseGrade pending = new Grades.CourseGrade();
        pending.code = "M1"; pending.name = "高等数学"; pending.score = ""; pending.isPassed = false;
        sg.courses.add(pending);
        g.semesters.add(sg);

        List<GpaSimulator.PlannedCourse> list = GpaSimulator.extractCurrentCourses(tt, null, g, 85.0);
        assertEquals(2, list.size());

        // M1 出分后只剩 M2
        pending.score = "88"; pending.scoreValue = 88.0; pending.isPassed = true;
        List<GpaSimulator.PlannedCourse> after = GpaSimulator.extractCurrentCourses(tt, null, g, 85.0);
        assertEquals(1, after.size());
        assertEquals(4.0, after.get(0).credit, 0.01);
    }

    @Test
    public void backupValidationRejectsMissingActiveBadTodoTypeAndOversizedPhotos() throws Exception {
        // #03: active 指向不存在的学期时预检报错
        JSONObject badArch = new JSONObject()
                .put("active", "2026-2027-2")
                .put("timetables", new JSONArray().put(new Timetable().toJson()));
        JSONObject backup1 = AppBackup.build("1.7.6", "2026-12-24", badArch, null, null, null, null, null);
        try {
            AppBackup.validateBeforeRestore(backup1);
            fail("expected JSONException for missing active semester");
        } catch (JSONException expected) {
            assertTrue(expected.getMessage().contains("活动学期"));
        }

        // #75: todos.items 为字符串而非数组时预检报错
        JSONObject badTodos = new JSONObject().put("items", "not_an_array");
        JSONObject backup2 = AppBackup.build("1.7.6", "2026-12-24", null, null, null, null, badTodos, null);
        try {
            AppBackup.validateBeforeRestore(backup2);
            fail("expected JSONException for non-array todos.items");
        } catch (JSONException expected) {
            assertTrue(expected.getMessage().contains("数组"));
        }

        // #04: 单张超限图片写入 ZIP 直接报错而非静默丢图
        Map<String, byte[]> big = new LinkedHashMap<>();
        big.put("huge.jpg", new byte[12 * 1024 * 1024 + 1]);
        try {
            AppBackup.writeZipBundle(new ByteArrayOutputStream(),
                    AppBackup.build("1.7.6", "2026-12-24", null, null, null, null, null, null), big);
            fail("expected IOException for oversized photo");
        } catch (java.io.IOException expected) {
            assertTrue(expected.getMessage().contains("12 MB"));
        }
    }

    @Test
    public void archiveRecoveryAndImportSafety() throws Exception {
        // #76: 模拟替换中断（target 不存在，.bak 有效）自动恢复
        File dir = Files.createTempDirectory("lvlv_recover_test").toFile();
        try {
            File target = new File(dir, "timetable_semesters.json");
            File bak = new File(dir, "timetable_semesters.json.bak");
            try (FileOutputStream fos = new FileOutputStream(bak)) {
                fos.write("{\"active\":\"2026-2027-1\",\"timetables\":[]}".getBytes(StandardCharsets.UTF_8));
            }
            boolean recovered = ArchiveQuarantine.recoverInterruptedReplace(target, f -> f.length() > 10, null);
            assertTrue(recovered);
            assertTrue(target.isFile());
            assertFalse(bak.exists());

            // #73: 清空隔离目录
            File q = ArchiveQuarantine.quarantineRaw(dir, "test", "{broken", System.currentTimeMillis());
            assertNotNull(q);
            assertTrue(q.isFile());
            ArchiveQuarantine.clearQuarantineDir(dir);
            assertFalse(q.isFile());
        } finally {
            File[] left = dir.listFiles();
            if (left != null) for (File f : left) f.delete();
            dir.delete();
        }

        // #24: 空对象 {} 导入必须拒绝
        try {
            TimetableStore.importJson("{}");
            fail("expected JSONException for {}");
        } catch (JSONException expected) {
            assertTrue(expected.getMessage().contains("courses"));
        }

        // #26: 单课表导入合并保留文件内停调课且连续合并去重
        Timetable remote = new Timetable();
        remote.semester.id = "2026-2027-1";
        Timetable.Adjust adj = new Timetable.Adjust();
        adj.id = "a1"; adj.type = Timetable.Adjust.MOVE; adj.name = "高数";
        adj.week = 1; adj.day = 1; adj.start = 1; adj.end = 2; adj.toDay = 2; adj.toStart = 3; adj.toEnd = 4;
        remote.adjusts.add(adj);
        Timetable m1 = TimetableStore.merge(new Timetable(), remote);
        assertEquals(1, m1.adjusts.size());
        Timetable m2 = TimetableStore.merge(m1, remote);
        assertEquals(1, m2.adjusts.size());
    }

    @Test
    public void todoRemindersBatchSameDayAndQiangzhiGradesDetectsExceedPages() {
        // #05: 同日两条作业同时返回
        CourseTodo book = new CourseTodo();
        book.add("高数", "作业A", "2026-12-25", "", null);
        book.add("英语", "作业B", "2026-12-25", "", null);
        long dec24Noon = CourseTodo.parseDueDayStart("2026-12-24") + 12L * 3600_000L;
        List<CourseTodo.DeadlineTrigger> batch = book.nextDeadlineReminders(dec24Noon);
        assertEquals(2, batch.size());

        // #58: rawTotalPages 不截断 35 页且提取脚本带 __PARTIAL__ 防覆盖
        assertEquals(35, QiangzhiGrades.rawTotalPages("共 35 页"));
        assertTrue(QiangzhiGrades.extractionJs().contains("__PARTIAL__:"));
    }

    private static Timetable.Course makeCourse(String name, String code, String teacher, Timetable.Session... ss) {
        Timetable.Course c = new Timetable.Course();
        c.key = "qiangzhi_" + code + "_" + teacher;
        c.name = name;
        c.code = code;
        c.teacher = teacher;
        c.source = Timetable.SOURCE_JWGLXT;
        c.sessions.addAll(Arrays.asList(ss));
        return c;
    }

    private static Timetable.Session session(int day, int start, int end, String loc, int... weeks) {
        Timetable.Session s = new Timetable.Session();
        s.dayOfWeek = day;
        s.startSection = start;
        s.endSection = end;
        s.location = loc;
        for (int w : weeks) s.weeks.add(w);
        return s;
    }
}
