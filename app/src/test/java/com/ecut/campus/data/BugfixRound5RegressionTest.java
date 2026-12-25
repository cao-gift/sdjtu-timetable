package com.ecut.campus.data;

import static org.junit.Assert.*;

import com.ecut.campus.ScheduleSettings;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

/**
 * 覆盖 BUG-80..114 与遗留项 (#03,#04,#09,#11,#16,#32,#33,#36,#37,#38,#41,#54) 的纯 Java 回归测试（全部脱敏数据）。
 */
public class BugfixRound5RegressionTest {

    @Test
    public void bug82RejectsEmptyCourseObjectsInImportJson() {
        assertThrows(JSONException.class, () -> TimetableStore.importJson("{}"));
        assertThrows(JSONException.class, () -> TimetableStore.importJson("{\"courses\":[{}]}"));
        assertThrows(JSONException.class, () -> TimetableStore.importJson(
                "{\"courses\":[{\"name\":\"高等数学\",\"sessions\":[]}]}"));
        assertThrows(JSONException.class, () -> TimetableStore.importJson(
                "{\"courses\":[{\"name\":\"高等数学\",\"sessions\":[{\"dayOfWeek\":9,\"startSection\":1,\"endSection\":2,\"weeks\":[1]}]}]}"));
    }

    @Test
    public void bug83AndLegacy03And04ValidateTodosDuplicateSemestersAndMissingZipPhotos() throws Exception {
        // BUG-83: {}, {"items":null}, {"items":[{}]} 均被预检拒绝
        JSONObject bEmptyObj = AppBackup.build("1.7.7", "2026-12-25", null, null, null, null, new JSONObject(), null);
        assertThrows(JSONException.class, () -> AppBackup.validateBeforeRestore(bEmptyObj));

        JSONObject nullItems = new JSONObject().put("items", JSONObject.NULL);
        JSONObject bNullItems = AppBackup.build("1.7.7", "2026-12-25", null, null, null, null, nullItems, null);
        assertThrows(JSONException.class, () -> AppBackup.validateBeforeRestore(bNullItems));

        JSONObject emptyItem = new JSONObject().put("items", new JSONArray().put(new JSONObject()));
        JSONObject bEmptyItem = AppBackup.build("1.7.7", "2026-12-25", null, null, null, null, emptyItem, null);
        assertThrows(JSONException.class, () -> AppBackup.validateBeforeRestore(bEmptyItem));

        // 明确合法空数组 [] 允许通过，并在对比表中给出清空提示
        JSONObject validEmptyTodos = new JSONObject().put("items", new JSONArray());
        JSONObject bValidEmpty = AppBackup.build("1.7.7", "2026-12-25", null, null, null, null, validEmptyTodos, null);
        AppBackup.validateBeforeRestore(bValidEmpty);
        List<AppBackup.CompareRow> cmp = AppBackup.buildComparison(
                new AppBackup.LocalSnapshot(1, 3, 2, 0, 0, 10),
                new AppBackup.Bundle(bValidEmpty, Collections.emptyMap(), true));
        assertTrue(cmp.get(0).note.contains("清空"));

        // #03: 重复学期 ID 必须被预检拒绝
        Timetable t1 = new Timetable();
        t1.semester.id = "2026-2027-1";
        Timetable t2 = new Timetable();
        t2.semester.id = "2026-2027-1";
        JSONObject dupArch = new JSONObject()
                .put("active", "2026-2027-1")
                .put("timetables", new JSONArray().put(t1.toJson()).put(t2.toJson()));
        assertThrows(JSONException.class, () -> AppBackup.validateArchiveObject(dupArch));

        // #04: ZIP 备份缺少待办引用的图片时必须被 validateBundleBeforeRestore 拦截
        CourseTodo todos = new CourseTodo();
        todos.add("高等数学", "交习题", "2026-12-30", "", Collections.singletonList("tp_missing.jpg"));
        JSONObject built = AppBackup.build("1.7.7", "2026-12-25", null, null, null, null, todos.toJson(), null);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        AppBackup.writeZipBundle(bos, built, Collections.emptyMap());
        AppBackup.Bundle readBack = AppBackup.readBundle(bos.toByteArray());
        assertThrows(JSONException.class, () -> AppBackup.validateBundleBeforeRestore(readBack));
    }

    @Test
    public void bug105UniqueBackupFileNameNeverCollides() throws Exception {
        File dir = Files.createTempDirectory("lvlv_bak_name").toFile();
        try {
            long ts = 1766630137582L;
            String f1 = AppBackup.uniqueBackupFileName(dir, ts);
            assertTrue(new File(dir, f1).createNewFile());
            String f2 = AppBackup.uniqueBackupFileName(dir, ts);
            assertNotEquals(f1, f2);
            assertTrue(f1.endsWith(".zip") && f2.endsWith(".zip"));
        } finally {
            File[] fs = dir.listFiles();
            if (fs != null) for (File f : fs) f.delete();
            dir.delete();
        }
    }

    @Test
    public void bug85DetectsHeaderOnlyGradePageAndReportsTruncationAtMaxRows() {
        String headerOnly = "<table id=\"dataList\"><tr><th>开课学期</th><th>课程编号</th><th>课程名称</th><th>成绩</th></tr></table>";
        assertEquals(0, QiangzhiGrades.countDataRows(headerOnly));

        String oneRow = "<table id=\"dataList\"><tr><th>开课学期</th><th>课程编号</th><th>课程名称</th><th>成绩</th></tr>"
                + "<tr><td>2026-2027-1</td><td>M1</td><td>高等数学</td><td>88</td></tr></table>";
        assertEquals(1, QiangzhiGrades.countDataRows(oneRow));
        assertTrue(QiangzhiGrades.extractionJs().contains("header_only_page_"));

        // 2001 条不同成绩触发 truncated=true
        StringBuilder big = new StringBuilder("<table id=\"dataList\"><tr><th>开课学期</th><th>课程编号</th><th>课程名称</th><th>成绩</th></tr>");
        for (int i = 0; i <= QiangzhiGrades.MAX_ROWS; i++) {
            big.append("<tr><td>2026-2027-1</td><td>C").append(i)
                    .append("</td><td>课程").append(i).append("</td><td>85</td></tr>");
        }
        big.append("</table>");
        QiangzhiGrades.ParseResult pr = QiangzhiGrades.parseHtmlDetailed(big.toString());
        assertTrue(pr.truncated);
        assertEquals(QiangzhiGrades.MAX_ROWS, pr.parsedRows);
    }

    @Test
    public void bug95And113GradeDiffDetectsPlaceholderToFormalAndPrunesWithdrawnKeys() {
        Grades before = new Grades();
        Grades.SemesterGrades sb = new Grades.SemesterGrades();
        sb.id = "2026-2027-1";
        sb.courses.add(grade("C1", "高数", "", false));
        sb.courses.add(grade("C2", "英语", "缓考", false));
        sb.courses.add(grade("C3", "物理", "F", false));
        sb.courses.add(grade("C4", "线代", "45", false));
        sb.courses.add(grade("C5", "被撤回课", "82", true));
        before.semesters.add(sb);

        Grades after = new Grades();
        Grades.SemesterGrades sa = new Grades.SemesterGrades();
        sa.id = "2026-2027-1";
        sa.courses.add(grade("C1", "高数", "82", true));
        sa.courses.add(grade("C2", "英语", "82", true));
        sa.courses.add(grade("C3", "物理", "82", true));
        sa.courses.add(grade("C4", "线代", "82", true));
        after.semesters.add(sa);

        List<Grades.CourseGrade> fresh = GradeDiff.newGrades(before, after);
        assertEquals(4, fresh.size());

        // BUG-113: C5 撤回后不在 allKeys 中
        Set<String> valid = GradeDiff.allKeys(after);
        assertFalse(valid.contains("2026-2027-1|C5"));
        assertTrue(valid.contains("2026-2027-1|C1"));
    }

    @Test
    public void bug107SyncDiffReportsTeacherChangeInsteadOfFakeAddAndCancel() {
        Timetable before = new Timetable();
        Timetable.Course c1 = course("数学1", "M1", "张三", 1, 1, 2, "A101", 1, 2);
        before.courses.add(c1);

        Timetable after = new Timetable();
        Timetable.Course c2 = course("数学1", "M1", "代课教师", 1, 1, 2, "A101", 1, 2);
        after.courses.add(c2);

        String diff = SyncDiff.summarize(before, after);
        assertFalse("不应误报新增: " + diff, diff.contains("新增"));
        assertFalse("不应误报教务已取消: " + diff, diff.contains("教务已取消"));
        assertTrue(diff.contains("张三"));
        assertTrue(diff.contains("代课教师"));
    }

    @Test
    public void bug96Bug110Bug111ExamAndTodoReminders() throws Exception {
        // BUG-96: 作业延期 9 天后，旧提醒到达时不处于提醒窗口
        CourseTodo.Item postponed = new CourseTodo.Item();
        postponed.id = "t1";
        postponed.title = "作业1";
        postponed.dueDate = "2027-01-02";
        long dec24Noon = CourseTodo.parseDueDayStart("2026-12-24") + 12L * 3600_000L;
        assertFalse(CourseTodo.isDueForReminderAt(postponed, dec24Noon));
        long jan1Night = CourseTodo.parseDueDayStart("2027-01-01") + 20L * 3600_000L;
        assertTrue(CourseTodo.isDueForReminderAt(postponed, jan1Night));

        // BUG-110: 相隔 23 小时的两场考试同时触发提醒，不得共用第一场开考时间和倒计时
        ExamCountdown.Entry eng = ExamCountdown.parseOne(new JSONObject()
                .put("name", "英语").put("time", "2026-12-30 00:30-02:30").put("room", "B302").put("seat", "12"));
        ExamCountdown.Entry math = ExamCountdown.parseOne(new JSONObject()
                .put("name", "数学").put("time", "2026-12-30 23:30-23:55").put("room", "A101").put("seat", "12"));
        long nowAt = eng.startMillis - 59L * 60_000L;
        ExamCountdown.NotificationText nt = ExamCountdown.formatReminderNotification(Arrays.asList(eng, math), nowAt);
        assertFalse("标题不应误导两场都在 00:30 开考: " + nt.title, nt.title.contains("00:30"));
        assertTrue(nt.title.contains("2 项考试提醒"));
        assertTrue(nt.body.contains("00:30") && nt.body.contains("23:30"));

        // BUG-111: 5 分钟延迟补发窗口内，第一场已送达时第二场绝不被跳过
        ExamCountdown.Entry e1 = ExamCountdown.parseOne(new JSONObject()
                .put("name", "英语").put("time", "2026-12-30 10:00-11:30").put("room", "B302"));
        ExamCountdown.Entry e2 = ExamCountdown.parseOne(new JSONObject()
                .put("name", "数学").put("time", "2026-12-30 10:02-11:32").put("room", "A101"));
        long nowAfterBoth = e2.startMillis - ExamCountdown.ONE_HOUR_MS + 60_000L; // e1 在 3 分钟前，e2 在 1 分钟前
        List<ExamCountdown.ReminderTrigger> both = ExamCountdown.pendingRemindersInWindow(
                Arrays.asList(e1, e2), nowAfterBoth - 5 * 60_000L, nowAfterBoth, Collections.emptySet());
        assertEquals(2, both.size());

        Set<String> deliveredFirst = new HashSet<>();
        deliveredFirst.add(ExamCountdown.triggerKey(both.get(0)));
        List<ExamCountdown.ReminderTrigger> remaining = ExamCountdown.pendingRemindersInWindow(
                Arrays.asList(e1, e2), nowAfterBoth - 5 * 60_000L, nowAfterBoth, deliveredFirst);
        assertEquals(1, remaining.size());
        assertEquals("数学", remaining.get(0).entry.name);
    }

    @Test
    public void legacy16Legacy32Legacy36Legacy41Legacy54CalendarAndIcsFixes() throws Exception {
        // #16: UTC 时区下考试时间戳依然按 Asia/Shanghai 解析，与 UTC 差 8 小时
        TimeZone saved = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            ExamCountdown.Entry ex = ExamCountdown.parseOne(new JSONObject()
                    .put("name", "高等数学").put("time", "2026-12-30 10:15-11:45"));
            assertEquals(IcsExporter.toCnMillis("2026-12-30", 10 * 60 + 15), ex.startMillis);

            // #41: 仅有 23:58 开始时间时，结束时间顺延至次日 01:58（绝不倒扣为 23:55 产生负时长）
            ExamCountdown.Entry late = ExamCountdown.parseOne(new JSONObject()
                    .put("name", "夜考").put("time", "2026-12-30 23:58"));
            assertTrue(late.endMillis > late.startMillis);
            assertEquals(2 * ExamCountdown.ONE_HOUR_MS, late.endMillis - late.startMillis);
            String examIcs = IcsExporter.exportExams(Collections.singletonList(late), "考试");
            assertNotNull(examIcs);
            assertTrue(examIcs.contains("DTSTART:20261230T155800Z"));
            assertTrue(examIcs.contains("DTEND:20261230T175800Z"));
        } finally {
            TimeZone.setDefault(saved);
        }

        // #32 & #54 & #36: 空周次不导出；第 22 周照常导出；16 节跨午夜时长大于 0
        Timetable t = new Timetable();
        t.semester.id = "2026-2027-1";
        t.semester.startDate = "2026-08-24";
        t.semester.totalWeeks = 20;
        Timetable.Course pending = course("待定课", "P1", "张三", 1, 1, 2, "A101");
        pending.sessions.get(0).weeks.clear();
        t.courses.add(pending);
        Timetable.Course w22 = course("实习课", "W22", "张三", 2, 16, 16, "A102", 22);
        t.courses.add(w22);

        ScheduleSettings sched = ScheduleSettings.createDefault();
        sched.setSectionCount(16);
        List<IcsExporter.CalendarEvent> evs = IcsExporter.collectEvents(t, sched);
        assertEquals(1, evs.size());
        assertEquals("实习课", evs.get(0).summary);
        assertTrue("第 16 节时长必须为正", evs.get(0).endMillis > evs.get(0).startMillis);
    }

    @Test
    public void bug99Bug100Bug102Bug103AndLegacy37Legacy38WidgetsShareAndFreeTime() throws Exception {
        // BUG-99: 无课表状态不再误报「今日与明日均无课」
        WidgetProgress.Snapshot noTt = WidgetProgress.build(null, null, 600, "", "",
                WidgetDay.NO_TIMETABLE, "2026-12-25", "", null);
        assertEquals("点击导入课表", noTt.title);

        // BUG-100: 已同步 0 场考试区分于未同步
        WidgetExam.Snapshot zeroSynced = WidgetExam.build(Collections.emptyList(), 1_766_630_000_000L, 1_766_629_000_000L);
        assertEquals("本学期暂无考试", zeroSynced.title);
        assertEquals("0 场", zeroSynced.readout);

        // BUG-102: 分享码保留调课记录并反映到共同空闲
        Timetable my = new Timetable();
        my.semester.id = "2026-2027-1";
        my.semester.startDate = "2026-08-24";
        Timetable.Course mc = course("高数", "M1", "张三", 1, 1, 2, "A101", 1);
        my.courses.add(mc);
        Timetable.Adjust mv = new Timetable.Adjust();
        mv.id = "adj1"; mv.type = Timetable.Adjust.MOVE; mv.name = "高数"; mv.courseKey = mc.key;
        mv.week = 1; mv.day = 1; mv.start = 1; mv.end = 2;
        mv.toWeek = 1; mv.toDay = 2; mv.toStart = 3; mv.toEnd = 4;
        my.adjusts.add(mv);
        String code = TimetableShare.encode(my, "张三");
        TimetableShare.Shared decoded = TimetableShare.decode(code);
        assertNotNull(decoded);
        assertEquals(1, decoded.timetable.adjusts.size());
        boolean[][] busy = FreeTime.busy(decoded.timetable, 1, 10);
        assertFalse(busy[0][0]);
        assertTrue(busy[1][2]);

        // BUG-103: 超过第 60 周的课程禁止静默变成空数组（每周都上课）
        Timetable badWeek = new Timetable();
        badWeek.courses.add(course("超周课", "W61", "张三", 1, 1, 2, "A101", 61));
        assertThrows(JSONException.class, () -> TimetableShare.encode(badWeek, "张三"));

        // #37: 同学尚未开学时返回 0 周并标注尚未开学
        assertEquals(0, FreeTime.alignWeek("2026-08-24", 1, "2026-09-07"));
        FreeTime.SlotDetail sd = FreeTime.inspectSlot(
                Arrays.asList("我", "同学"),
                Arrays.asList(my, decoded.timetable),
                new int[]{1, 0}, 1, 1);
        assertTrue(sd.freeNames.contains("同学（尚未开学）"));

        // #38: 午间自定义时间课程（12:00-13:00）不误标为上午第 1-2 节忙碌
        Timetable lunchTt = new Timetable();
        Timetable.Course lc = course("午间研讨", "L1", "张三", 1, 1, 2, "A101", 1);
        lc.sessions.get(0).timeStart = "12:00";
        lc.sessions.get(0).timeEnd = "13:00";
        lunchTt.courses.add(lc);
        ScheduleSettings defSched = ScheduleSettings.createDefault();
        boolean[][] lunchBusy = FreeTime.busyOnBaseSchedule(lunchTt, "", 1, defSched, defSched);
        assertFalse(lunchBusy[0][0]);
        assertFalse(lunchBusy[0][1]);
    }

    @Test
    public void bug92Legacy09Legacy11AccessibilityStudyRoomAndRowHeaderFixes() throws Exception {
        // BUG-92: 无障碍描述体现自定义时间与分周教师
        Timetable.Course c = course("数学1", "M1", "默认教师", 3, 3, 4, "A101", 1);
        c.sessions.get(0).timeStart = "13:40";
        c.sessions.get(0).timeEnd = "15:05";
        c.sessions.get(0).weekTeachers.put(1, "张三");
        String desc = TimetableLayout.describeBlockForAccessibility(c, c.sessions.get(0), 1, null, true, 1);
        assertTrue(desc.contains("13:40至15:05"));
        assertTrue(desc.contains("张三"));
        assertFalse(desc.contains("默认教师"));

        // #11: 表头只有「第3节」优先解析为 [3, 3] 而非 [1, 2]
        assertArrayEquals(new int[]{3, 3}, QiangzhiHtml.rowLabelSections("第3节", 1));

        // #09: 距离下课 4 分钟时按真实下节开始时间提示；当前未知且后续占用时不报今日满课
        ScheduleSettings sched = ScheduleSettings.createDefault();
        JSONObject room1 = new JSONObject().put("name", "1号楼 101").put("periods", new JSONArray()
                .put(new JSONObject().put("period", "第1、2节").put("state", "busy"))
                .put(new JSONObject().put("period", "第3、4节").put("state", "free")));
        // 第 2 节 10:00 下课，09:56 距下课 4 分钟，第 3 节 10:15 才开始
        SdjtuStudyFormat.StudyRecommendation rec1 = SdjtuStudyFormat.evaluateStudy(room1, "", true, 9 * 60 + 56, sched);
        assertFalse("不应把未开始的 10:15 说成当前空闲: " + rec1.hintText, rec1.hintText.contains("从现在起"));
        assertTrue(rec1.hintText.contains("10:15"));

        JSONObject roomUnknown = new JSONObject().put("name", "1号楼 102").put("periods", new JSONArray()
                .put(new JSONObject().put("period", "第1、2节").put("state", "unknown"))
                .put(new JSONObject().put("period", "第3、4节").put("state", "busy")));
        SdjtuStudyFormat.StudyRecommendation recU = SdjtuStudyFormat.evaluateStudy(roomUnknown, "", true, 8 * 60 + 40, sched);
        assertEquals("待核实", SdjtuStudyFormat.availableUntilPhrase(recU, SdjtuStudyFormat.effectiveState(roomUnknown, "")));
    }

    @Test
    public void bug115Bug116Bug117TimetableCustomOutsideShortOverlapAndOccupied() {
        ScheduleSettings sched = ScheduleSettings.createDefault(); // 末节结束 20:35

        // BUG-115: 22:50-23:30 超出作息范围被明确识别为网格外自定义课
        Timetable.Session late = new Timetable.Session();
        late.dayOfWeek = 1; late.startSection = 3; late.endSection = 4;
        late.timeStart = "22:50"; late.timeEnd = "23:30";
        assertTrue(TimetableLayout.isCustomOutsideSchedule(late, sched));

        // BUG-116: 10:15-10:25 与 10:25-10:40 / 10:26-10:44 实际不重叠，绝不判为时间冲突
        Timetable.Session sA = new Timetable.Session();
        sA.dayOfWeek = 1; sA.startSection = 3; sA.endSection = 3; sA.timeStart = "10:15"; sA.timeEnd = "10:25";
        Timetable.Session sB = new Timetable.Session();
        sB.dayOfWeek = 1; sB.startSection = 3; sB.endSection = 3; sB.timeStart = "10:25"; sB.timeEnd = "10:40";
        Timetable.Session sC = new Timetable.Session();
        sC.dayOfWeek = 1; sC.startSection = 3; sC.endSection = 3; sC.timeStart = "10:26"; sC.timeEnd = "10:44";
        assertFalse(TimetableLayout.timesOverlap(sA, sB, sched));
        assertFalse(TimetableLayout.timesOverlap(sA, sC, sched));

        Map<Timetable.Session, TimetableLayout.OverlapCard> deck = new java.util.IdentityHashMap<>();
        TimetableLayout.planOverlapDeck(Arrays.asList(sA, sC), sched, deck);
        assertEquals(1, deck.get(sA).clusterSize);
        assertEquals(1, deck.get(sC).clusterSize);
        assertEquals(0, deck.get(sA).depth);
        assertEquals(0, deck.get(sC).depth);

        // 真正重叠 10:15-10:35 与 10:34-10:54 仍正常判冲突
        Timetable.Session sD = new Timetable.Session();
        sD.dayOfWeek = 1; sD.startSection = 3; sD.endSection = 3; sD.timeStart = "10:15"; sD.timeEnd = "10:35";
        Timetable.Session sE = new Timetable.Session();
        sE.dayOfWeek = 1; sE.startSection = 3; sE.endSection = 3; sE.timeStart = "10:34"; sE.timeEnd = "10:54";
        assertTrue(TimetableLayout.timesOverlap(sD, sE, sched));
        Map<Timetable.Session, TimetableLayout.OverlapCard> deck2 = new java.util.IdentityHashMap<>();
        TimetableLayout.planOverlapDeck(Arrays.asList(sD, sE), sched, deck2);
        assertEquals(2, deck2.get(sD).clusterSize);

        // BUG-117: 短课 10:15-10:25 占第 3 节顶部，仍应判定第 3 节已被占用（拖拽不得穿透）
        assertTrue(TimetableLayout.isSectionOccupied(1, 3, Collections.singletonList(sA), sched));
        assertFalse(TimetableLayout.isSectionOccupied(1, 2, Collections.singletonList(sA), sched));
    }

    @Test
    public void bug121Bug122Bug124GradesRetakeKeyDeferredStatusAndLetterSort() {
        // BUG-121: 同课正考与补考拥有独立键，新增补考必须检出为新成绩
        Grades before = new Grades();
        Grades.SemesterGrades sb = new Grades.SemesterGrades();
        sb.id = "2026-2027-1";
        Grades.CourseGrade normal = grade("M1", "高等数学", "51", false);
        normal.examType = "正常考试";
        sb.courses.add(normal);
        before.semesters.add(sb);

        Grades after = new Grades();
        Grades.SemesterGrades sa = new Grades.SemesterGrades();
        sa.id = "2026-2027-1";
        Grades.CourseGrade normal2 = grade("M1", "高等数学", "51", false);
        normal2.examType = "正常考试";
        Grades.CourseGrade retake = grade("M1", "高等数学", "76", true);
        retake.examType = "补考";
        sa.courses.add(normal2);
        sa.courses.add(retake);
        after.semesters.add(sa);

        assertNotEquals(GradeDiff.key(sa, normal2), GradeDiff.key(sa, retake));
        List<Grades.CourseGrade> fresh = GradeDiff.newGrades(before, after);
        assertEquals(1, fresh.size());
        assertEquals("补考", fresh.get(0).examType);

        // BUG-122: 缓考应归类为 DEFERRED（缓考待考），不得归为 FAILED（未通过）
        Grades.CourseGrade deferred = grade("M2", "数学1", "缓考", false);
        assertEquals(Grades.DisplayStatus.DEFERRED, Grades.classifyStatus(deferred));
        assertEquals("缓考待考", Grades.statusLabel(deferred));

        // BUG-124: A- > B+ > C > D
        Grades.CourseGrade gAminus = grade("G1", "课A-", "A-", true);
        Grades.CourseGrade gBplus = grade("G2", "课B+", "B+", true);
        Grades.CourseGrade gC = grade("G3", "课C", "C", true);
        Grades.CourseGrade gD = grade("G4", "课D", "D", true);
        List<Grades.CourseGrade> sorted = GradeSort.sorted(
                Arrays.asList(gD, gC, gAminus, gBplus), GradeSort.SCORE_DESC);
        assertEquals("A-", sorted.get(0).score);
        assertEquals("B+", sorted.get(1).score);
        assertEquals("C", sorted.get(2).score);
        assertEquals("D", sorted.get(3).score);
    }

    @Test
    public void bug125Bug126Bug127Bug128StudyRoomsMultiTableNestedBusyAndFilterConsistency() throws Exception {
        // BUG-125: 两张星期表（周一空闲、周二占用），交换顺序查询周二必须一致返回占用
        String tblMon = "<table><tr><th>教室</th><th colspan=\"1\">星期一</th></tr>"
                + "<tr><th></th><th>01-02节</th></tr>"
                + "<tr><td>A101</td><td></td></tr></table>";
        String tblTue = "<table><tr><th>教室</th><th colspan=\"1\">星期二</th></tr>"
                + "<tr><th></th><th>01-02节</th></tr>"
                + "<tr><td>A101</td><td>已占用</td></tr></table>";
        SdjtuDirectStudyParser.RoomFormPlan planTue = new SdjtuDirectStudyParser.RoomFormPlan();
        planTue.week = 10;
        planTue.day = 2;

        JSONObject rMonFirst = SdjtuDirectStudyParser.parseRoomResult(tblMon + tblTue, planTue);
        JSONObject rTueFirst = SdjtuDirectStudyParser.parseRoomResult(tblTue + tblMon, planTue);
        assertNotNull(rMonFirst);
        assertNotNull(rTueFirst);
        assertEquals("busy", rMonFirst.getJSONArray("rooms").getJSONObject(0).getString("state"));
        assertEquals("busy", rTueFirst.getJSONArray("rooms").getJSONObject(0).getString("state"));

        // BUG-126: 嵌套 <span title="已占用"></span> 与 <span class="busy" style="background:red"></span> 不得判为空闲
        String nestedHtml = "<table><tr><th>教室</th><th colspan=\"3\">星期一</th></tr>"
                + "<tr><th></th><th>01-02节</th><th>03-04节</th><th>05-06节</th></tr>"
                + "<tr><td>B101</td><td><span title=\"已占用\"></span></td>"
                + "<td><span class=\"busy\" style=\"background:red\"></span></td><td></td></tr></table>";
        SdjtuDirectStudyParser.RoomFormPlan planMon = new SdjtuDirectStudyParser.RoomFormPlan();
        planMon.week = 10;
        planMon.day = 1;
        JSONObject nestedRes = SdjtuDirectStudyParser.parseRoomResult(nestedHtml, planMon);
        assertNotNull(nestedRes);
        JSONArray periods = nestedRes.getJSONArray("rooms").getJSONObject(0).getJSONArray("periods");
        assertEquals("busy", periods.getJSONObject(0).getString("state"));
        assertEquals("busy", periods.getJSONObject(1).getString("state"));
        assertEquals("free", periods.getJSONObject(2).getString("state"));

        // BUG-127: 缺失第 3-4 节的 B202 在普通节次筛选中也必须返回 unknown 而非回退为 free
        JSONObject b202 = new JSONObject()
                .put("name", "1号楼 B202")
                .put("state", "free")
                .put("periods", new JSONArray()
                        .put(new JSONObject().put("period", "第1、2节").put("state", "free"))
                        .put(new JSONObject().put("period", "第5、6节").put("state", "free")));
        assertEquals("unknown", SdjtuStudyFormat.effectiveState(b202, "第3、4节"));
        assertFalse(SdjtuStudyFormat.isFreeForSectionRange(b202, 3, 4));

        // BUG-128: 新查询仅含第 1-2 节时，periodsCoverRange(1, 4) 返回 false 以便自动清除过期目标连空
        JSONObject only12 = new JSONObject().put("choices", new JSONObject()
                .put("periods", new JSONArray().put("第1、2节")));
        assertFalse(SdjtuStudyFormat.periodsCoverRange(only12, 1, 4));
        assertTrue(SdjtuStudyFormat.periodsCoverRange(only12, 1, 2));
    }

    private static Grades.CourseGrade grade(String code, String name, String score, boolean passed) {
        Grades.CourseGrade g = new Grades.CourseGrade();
        g.code = code;
        g.name = name;
        g.score = score;
        g.scoreValue = Grades.tryParseDouble(score);
        g.isPassed = passed;
        return g;
    }

    private static Timetable.Course course(String name, String code, String teacher,
                                           int day, int start, int end, String loc, int... weeks) {
        Timetable.Course c = new Timetable.Course();
        c.key = "qiangzhi_" + code + "_" + teacher;
        c.name = name;
        c.code = code;
        c.teacher = teacher;
        c.source = Timetable.SOURCE_JWGLXT;
        Timetable.Session s = new Timetable.Session();
        s.dayOfWeek = day;
        s.startSection = start;
        s.endSection = end;
        s.location = loc;
        for (int w : weeks) s.weeks.add(w);
        c.sessions.add(s);
        return c;
    }
}
