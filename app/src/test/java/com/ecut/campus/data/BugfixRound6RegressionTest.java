package com.ecut.campus.data;

import com.ecut.campus.ScheduleSettings;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;

import static org.junit.Assert.*;

/**
 * 专项回归测试：#108-R 与 #129 ~ #138。
 */
public class BugfixRound6RegressionTest {

    private static long cnMillis(int y, int m, int d, int hh, int mm) {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"));
        cal.clear();
        cal.set(y, m - 1, d, hh, mm, 0);
        return cal.getTimeInMillis();
    }

    private static DayPlan.Item cls(String name, String loc, int startMin, int endMin) {
        DayPlan.Item it = new DayPlan.Item();
        it.name = name;
        it.location = loc;
        it.startMin = startMin;
        it.endMin = endMin;
        return it;
    }

    /** #130：升级后旧版未读成绩标记（M1 / sem|M1）自动迁移为新版完整键，不会在首次同步被误清解除遮挡。 */
    @Test
    public void bug130MigratesLegacyUnreadGradeKeysBeforePruning() {
        Grades latest = new Grades();
        Grades.SemesterGrades sem = new Grades.SemesterGrades();
        sem.id = "2026-2027-1";

        Grades.CourseGrade m1 = new Grades.CourseGrade();
        m1.code = "M1";
        m1.name = "高等数学 A";
        m1.examType = "正常考试";
        m1.score = "88";
        sem.courses.add(m1);

        Grades.CourseGrade m2Reg = new Grades.CourseGrade();
        m2Reg.code = "M2";
        m2Reg.name = "大学物理";
        m2Reg.examType = "正常考试";
        m2Reg.score = "52";
        sem.courses.add(m2Reg);

        Grades.CourseGrade m2Retake = new Grades.CourseGrade();
        m2Retake.code = "M2";
        m2Retake.name = "大学物理";
        m2Retake.examType = "补考";
        m2Retake.score = "78";
        sem.courses.add(m2Retake);

        latest.semesters.add(sem);

        Set<String> oldUnread = new HashSet<>(Arrays.asList(
                "M1",
                "2026-2027-1|M2",
                "2026-2027-1|WITHDRAWN|正常考试"
        ));

        Set<String> migrated = GradeDiff.migrateAndPruneUnreadKeys(oldUnread, latest);
        assertTrue(migrated.contains("2026-2027-1|M1|正常考试"));
        // M2 有正考与补考两条记录：保守全部遮挡，防止剧透
        assertTrue(migrated.contains("2026-2027-1|M2|正常考试"));
        assertTrue(migrated.contains("2026-2027-1|M2|补考"));
        // 真正已撤回课程仍应被清除
        assertFalse(migrated.contains("2026-2027-1|WITHDRAWN|正常考试"));
    }

    /** #132：嵌套 roomConditions 请求结构能被直连解析器正确识别并生成查询计划（对照旧版平铺结构失败）。 */
    @Test
    public void bug132NestedRoomConditionsAcceptedByDirectParser() throws Exception {
        String base = SdjtuPortal.academicBase(SdjtuPortal.STUDENT_HOME);
        String html = "<html><body><form action='" + base + "kbcx/kbxx_classroom_ifr'>"
                + "<select name='xqid'><option value=''>请选择</option><option value='1'>无影山校区</option></select>"
                + "<select name='jxlid'><option value=''>请选择</option><option value='101'>1号教学楼</option></select>"
                + "<select name='zc1'><option value=''>请选择</option><option value='1'>第1周</option></select>"
                + "<select name='xq1'><option value=''>请选择</option><option value='2'>星期二</option></select>"
                + "</form></body></html>";

        // 旧版平铺结构：缺少 roomConditions，无法 readyToPost
        JSONObject flatReq = new JSONObject()
                .put("roomAction", "query")
                .put("campus", "1").put("building", "101").put("week", "1").put("day", "2");
        SdjtuDirectStudyParser.RoomFormPlan flatPlan = SdjtuDirectStudyParser.parseRoomForm(
                html, base + "kbcx/kbxx_classroom", flatReq);
        assertFalse(flatPlan.readyToPost);

        // 正确嵌套 roomConditions 结构：可直连 POST 查询
        JSONObject cond = new JSONObject()
                .put("campus", "1").put("campusHint", "无影山校区")
                .put("building", "101").put("buildingHint", "1号教学楼")
                .put("week", "1").put("day", "2").put("requireBuilding", true);
        JSONObject nestedReq = new JSONObject()
                .put("roomAction", "query")
                .put("roomConditions", cond);
        SdjtuDirectStudyParser.RoomFormPlan okPlan = SdjtuDirectStudyParser.parseRoomForm(
                html, base + "kbcx/kbxx_classroom", nestedReq);
        assertTrue(okPlan.recognized);
        assertTrue(okPlan.readyToPost);
        assertEquals(2, okPlan.day);
    }

    /** #133：其他日期（如明天星期五或昨日跨日）的空教室缓存不得当作今天推荐。 */
    @Test
    public void bug133RejectsNonTodayFreeRoomSnapshot() throws Exception {
        JSONArray periods = new JSONArray();
        periods.put(new JSONObject().put("period", "第1-2节").put("state", "free"));
        JSONObject data = new JSONObject()
                .put("day", 5) // 星期五
                .put("rooms", new JSONArray().put(new JSONObject().put("name", "A101").put("periods", periods)));

        long nowThu = cnMillis(2026, 12, 24, 9, 0); // 2026-12-24 星期四
        ScheduleSettings sched = ScheduleSettings.createDefault();

        // 传入星期五的缓存，在星期四必须判定过期
        WidgetFreeRoom.Card mismatchDay = WidgetFreeRoom.build(
                data, nowThu - 60_000L, nowThu, false,
                "无影山校区", "1号教学楼", 9 * 60, sched, Collections.emptySet(),
                WidgetFreeRoom.TARGET_NOW, 4, "2026-12-25", "2026-12-24");
        assertEquals(WidgetFreeRoom.STATE_STALE, mismatchDay.state);

        // 即使 snapshotYmd 写错成今天，但 data.day=5(周五) != 周四，也必须拦截
        WidgetFreeRoom.Card mismatchDataDow = WidgetFreeRoom.build(
                data, nowThu - 60_000L, nowThu, false,
                "无影山校区", "1号教学楼", 9 * 60, sched, Collections.emptySet(),
                WidgetFreeRoom.TARGET_NOW, 4, "2026-12-24", "2026-12-24");
        assertEquals(WidgetFreeRoom.STATE_STALE, mismatchDataDow.state);
    }

    /** #135：时间轴遇到嵌套/重叠课程时应先合并区间最大结束时刻再计算午休，不再误报 4 小时午休。 */
    @Test
    public void bug135TimelineMergesNestedIntervalsBeforeBreakCalculation() {
        List<DayPlan.Item> today = Arrays.asList(
                cls("数学1", "1号楼 101", 8 * 60 + 30, 11 * 60 + 45),
                cls("数学2", "1号楼 102", 9 * 60, 9 * 60 + 30),
                cls("数学3", "1号楼 103", 13 * 60 + 30, 15 * 60)
        );
        WidgetTimeline.Card card = WidgetTimeline.build(
                WidgetDay.OK, "2026-12-25", 18, today, Collections.emptyList(),
                10 * 60, new WidgetStyle.Config());

        // 顺序应为：数学1 -> 数学2 -> 11:45 午休 1h45m -> 数学3
        assertEquals(4, card.nodes.size());
        WidgetTimeline.Node brk = card.nodes.get(2);
        assertEquals(WidgetTimeline.STATUS_BREAK, brk.status);
        assertEquals("11:45", brk.timeText);
        assertEquals("午休 1h45m", brk.title);
    }

    /** #136：学期进度课时占比必须计入当天已结束课程并严格遵循调课/停课后的实际课表。 */
    @Test
    public void bug136TermProgressHoursFollowsTodayFinishedAndAdjustments() {
        ScheduleSettings sched = ScheduleSettings.createDefault();
        Timetable t = new Timetable();
        Timetable.Course c = new Timetable.Course();
        c.key = "c1";
        c.name = "高等数学 A";
        Timetable.Session ses = new Timetable.Session();
        ses.dayOfWeek = 3; // 周三 3-4 节（10:15-11:45）
        ses.startSection = 3;
        ses.endSection = 4;
        ses.weeks.add(1);
        c.sessions.add(ses);
        t.courses.add(c);

        // 场景一：第 1 周周三 13:00（11:45 已下课），课时占比应为 2/2 = 100%
        // 2026-09-07 为周一，周三为 2026-09-09
        WidgetTermProgress.Snapshot wedAfternoon = WidgetTermProgress.build(
                WidgetTermProgress.MODE_HOURS, t, "2026-09-07", 1, "2026-09-09",
                Collections.emptyList(), 13 * 60, "", sched);
        assertEquals(100, wedAfternoon.percent);
        assertTrue(wedAfternoon.line1.contains("2 课时"));

        // 场景二：把第 1 周周三的课调到周五，周四查看应为 0/2 = 0%（而非 100%）
        Timetable.Adjust move = new Timetable.Adjust();
        move.id = "adj1";
        move.type = Timetable.Adjust.MOVE;
        move.name = c.name;
        move.courseKey = c.key;
        move.week = 1;
        move.day = 3;
        move.start = 3;
        move.end = 4;
        move.toWeek = 1;
        move.toDay = 5;
        move.toStart = 3;
        move.toEnd = 4;
        t.adjusts.add(move);

        WidgetTermProgress.Snapshot thuBeforeMove = WidgetTermProgress.build(
                WidgetTermProgress.MODE_HOURS, t, "2026-09-07", 1, "2026-09-10",
                Collections.emptyList(), 10 * 60, "", sched);
        assertEquals(0, thuBeforeMove.percent);
        assertTrue(thuBeforeMove.line1.contains("0 课时"));
    }

    /** #137：周课表组件开学前首次点 › 应进入第 1 周（非第 2 周），第 1 周连点 ‹ 不累积负偏移。 */
    @Test
    public void bug137WeekWidgetNavigationPreTermAndBoundaryClamping() {
        // 开学前：初始 offset=0 显示距开学；点一次 ›（offset=1）直接显示第 1 周
        TimetableLayout.WeekNavState initPre = TimetableLayout.resolveWeekNavigation(1, true, 0, 25);
        assertTrue(initPre.showOpening);
        assertFalse(initPre.canPrev);
        assertTrue(initPre.canNext);

        TimetableLayout.WeekNavState firstNext = TimetableLayout.resolveWeekNavigation(1, true, 1, 25);
        assertFalse(firstNext.showOpening);
        assertEquals(1, firstNext.displayWeek);
        assertTrue(firstNext.canPrev);

        // 开学后第 1 周：连点两次 ‹ 均钳制为 offset=0，再点一次 › 立刻进入第 2 周
        TimetableLayout.WeekNavState prevAtW1 = TimetableLayout.resolveWeekNavigation(1, false, -2, 25);
        assertEquals(0, prevAtW1.clampedOffset);
        assertEquals(1, prevAtW1.displayWeek);
        assertFalse(prevAtW1.canPrev);

        TimetableLayout.WeekNavState nextFromW1 = TimetableLayout.resolveWeekNavigation(
                1, false, prevAtW1.clampedOffset + 1, 25);
        assertEquals(2, nextFromW1.displayWeek);

        // 末周上限钳制
        TimetableLayout.WeekNavState atEnd = TimetableLayout.resolveWeekNavigation(25, false, 5, 25);
        assertEquals(25, atEnd.displayWeek);
        assertFalse(atEnd.canNext);
    }

    /** #138：待办小组件撤销按实例隔离，且超过有效期后再次触发撤销必须被拒绝。 */
    @Test
    public void bug138TodoUndoRejectsExpiredAndIsolatesPerInstance() {
        long now = cnMillis(2026, 12, 25, 15, 0);
        CourseTodo book = new CourseTodo();
        CourseTodo.Item math = book.add("高等数学", "数学习题", "2026-12-26");
        book.toggle(math.id); // 在组件 A 完成

        // 组件 A 拥有有效撤销记录；组件 B 没有撤销记录
        WidgetTodo.Card widgetA = WidgetTodo.build(book, now + 10_000L, 4, "高等数学", math.id, now);
        WidgetTodo.Card widgetB = WidgetTodo.build(book, now + 10_000L, 4, "大学英语", "", 0L);
        assertTrue(widgetA.canUndo);
        assertFalse(widgetB.canUndo);

        // 有效期内允许撤销；超过 60 秒（如 120 秒）后必须拒绝撤销
        assertTrue(WidgetTodo.canPerformUndo(book, math.id, now, now + WidgetTodo.UNDO_WINDOW_MS, now + 30_000L));
        assertFalse(WidgetTodo.canPerformUndo(book, math.id, now, now + WidgetTodo.UNDO_WINDOW_MS, now + 120_000L));
    }
}
