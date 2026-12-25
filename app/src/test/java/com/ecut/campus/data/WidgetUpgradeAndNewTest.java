package com.ecut.campus.data;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

import static org.junit.Assert.*;

/**
 * 桌面小组件统一外观 + 现有 5 款升级 + 3 款新增小组件（#01 智能校园卡 / #02 作业待办清单 / #04 明日课表）回归单测。
 */
public class WidgetUpgradeAndNewTest {

    private static DayPlan.Item cls(String name, String loc, int startMin, int endMin, int color) {
        DayPlan.Item it = new DayPlan.Item();
        it.name = name;
        it.location = loc;
        it.startMin = startMin;
        it.endMin = endMin;
        it.colorIndex = color;
        return it;
    }

    private static ExamCountdown.Entry exam(String name, String time, String room, String seat) throws Exception {
        JSONObject o = new JSONObject();
        o.put("name", name);
        o.put("time", time);
        o.put("room", room);
        o.put("seat", seat);
        return ExamCountdown.parseOne(o);
    }

    private static long cnMillis(int y, int m, int d, int hh, int mm) {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"));
        cal.clear();
        cal.set(y, m - 1, d, hh, mm, 0);
        return cal.getTimeInMillis();
    }

    @Test
    public void widgetStyleSixPresetsAndBuildingDetection() {
        WidgetStyle.Config cfg = new WidgetStyle.Config();

        cfg.style = WidgetStyle.STYLE_PAPER_LIGHT;
        WidgetStyle.ResolvedColors light = WidgetStyle.resolveColors(cfg, false, false);
        assertTrue(light.darkText);
        assertFalse(light.transparent);

        cfg.style = WidgetStyle.STYLE_PAPER_DARK;
        WidgetStyle.ResolvedColors dark = WidgetStyle.resolveColors(cfg, false, false);
        assertFalse(dark.darkText);
        assertTrue(dark.nightPalette);

        cfg.style = WidgetStyle.STYLE_GLASS;
        WidgetStyle.ResolvedColors glass = WidgetStyle.resolveColors(cfg, false, false);
        assertTrue(glass.effectiveOpacity < 100);

        cfg.style = WidgetStyle.STYLE_CREAM;
        WidgetStyle.ResolvedColors cream = WidgetStyle.resolveColors(cfg, false, false);
        assertTrue(cream.darkText);

        cfg.style = WidgetStyle.STYLE_TRANSPARENT;
        cfg.transparentTextTone = WidgetStyle.TEXT_TONE_LIGHT;
        WidgetStyle.ResolvedColors trans = WidgetStyle.resolveColors(cfg, false, false);
        assertTrue(trans.transparent);
        assertEquals(0, trans.effectiveOpacity);
        assertFalse(trans.darkText);

        cfg.style = WidgetStyle.STYLE_PHOTO;
        WidgetStyle.ResolvedColors photo = WidgetStyle.resolveColors(cfg, false, true);
        assertTrue(photo.usePhoto);
        WidgetStyle.ResolvedColors photoFallback = WidgetStyle.resolveColors(cfg, false, false);
        assertFalse(photoFallback.usePhoto);

        // 跨楼与换教室识别
        assertEquals("需换楼", WidgetStyle.roomChangeHint("无影山1号教学楼 1203", "无影山2号教学楼 2301"));
        assertEquals("换教室", WidgetStyle.roomChangeHint("无影山1号教学楼 1203", "无影山1号教学楼 1405"));
        assertEquals("", WidgetStyle.roomChangeHint("无影山1号教学楼 1203", "无影山1号教学楼 1203"));
    }

    @Test
    public void classWidgetUpgradeDayToggleExamFusionTodoBadgeAndRoomChange() throws Exception {
        List<DayPlan.Item> today = Arrays.asList(
                cls("高等数学 A", "1号教学楼 1201", 8 * 60 + 30, 10 * 60 + 5, 0),
                cls("大学英语", "2号教学楼 2305", 10 * 60 + 25, 12 * 60, 1)
        );
        List<DayPlan.Item> tomorrow = Collections.singletonList(
                cls("线性代数", "1号教学楼 1102", 8 * 60 + 30, 10 * 60 + 5, 2)
        );
        List<ExamCountdown.Entry> exams = Collections.singletonList(
                exam("大学物理", "2026-12-25 14:00-16:00", "3号教学楼 3101", "18")
        );
        Map<String, Integer> todoMap = new HashMap<>();
        todoMap.put(CourseTodo.normalizeCourseKey("高等数学 A"), 2);
        Set<String> urgentSet = new HashSet<>();
        urgentSet.add(CourseTodo.normalizeCourseKey("高等数学 A"));

        WidgetStyle.Config cfg = new WidgetStyle.Config();
        cfg.hideSeat = true;

        // 今天模式：融合考试 + 待办角标 + 跨楼提示 + 隐藏座位号
        WidgetDay.Card cardToday = WidgetDay.buildEnhanced(
                WidgetDay.OK, "2026-12-25", 16, "2026-09-07",
                today, tomorrow, 8 * 60 + 40, 4, WidgetDay.WIDE,
                null, "", 0, exams, todoMap, urgentSet, cfg);
        assertFalse(cardToday.viewingTomorrow);
        assertEquals(3, cardToday.chips.size());
        assertTrue(cardToday.chips.get(0).tag.contains("!2待办"));
        assertTrue(cardToday.chips.get(1).line.contains("需换楼"));
        assertTrue(cardToday.chips.get(2).isExam);
        assertFalse(cardToday.chips.get(2).line.contains("座18"));

        // 手动切到明天模式
        WidgetDay.Card cardTmr = WidgetDay.buildEnhanced(
                WidgetDay.OK, "2026-12-25", 16, "2026-09-07",
                today, tomorrow, 8 * 60 + 40, 4, WidgetDay.WIDE,
                null, "", 1, exams, todoMap, urgentSet, cfg);
        assertTrue(cardTmr.viewingTomorrow);
        assertEquals(1, cardTmr.chips.size());
        assertEquals("线性代数", cardTmr.chips.get(0).name);
    }

    @Test
    public void countdownAndProgressUpgradesDepartHintRoomChangeAndEndTime() {
        List<DayPlan.Item> today = Arrays.asList(
                cls("高等数学 A", "1号教学楼 1201", 8 * 60 + 30, 10 * 60 + 5, 0),
                cls("大学英语", "2号教学楼 2305", 10 * 60 + 25, 12 * 60, 1),
                cls("线性代数", "2号教学楼 2305", 14 * 60, 15 * 60 + 35, 2)
        );
        // 10:10 课间：距下节 15 分钟，lead=10 → 建议 10:15 出发 + 需换楼
        WidgetProgress.Snapshot snap = WidgetProgress.buildEnhanced(
                today, Collections.emptyList(), 10 * 60 + 10, "", "",
                WidgetDay.OK, "2026-12-25", "2026-09-07", null, 10);
        assertEquals(WidgetProgress.MODE_NEXT, snap.mode);
        assertEquals(1, snap.completedCount);
        assertEquals(2, snap.remainingCount);
        assertEquals("15:35", snap.dayEndTime);
        assertEquals("需换楼", snap.roomChangeHint);
        assertEquals("建议 10:15 出发", snap.departHint);

        // 09:00 正在上课 → 下课倒计时
        WidgetProgress.Snapshot live = WidgetProgress.buildEnhanced(
                today, Collections.emptyList(), 9 * 60, "", "",
                WidgetDay.OK, "2026-12-25", "2026-09-07", null, 10);
        assertEquals(WidgetProgress.MODE_LIVE, live.mode);
        assertTrue(live.badge.contains("下课倒计时"));
        assertTrue(live.detail.contains("需换楼"));
    }

    @Test
    public void examCountdownMultiSwitchHideSeatAndFinishedState() throws Exception {
        long now = cnMillis(2026, 12, 25, 9, 0);
        List<ExamCountdown.Entry> exams = Arrays.asList(
                exam("高等数学 A", "2026-12-26 09:00-11:00", "1号楼 1201", "09"),
                exam("大学英语", "2026-12-28 14:00-16:00", "2号楼 2103", "22")
        );

        WidgetExam.Snapshot s0 = WidgetExam.build(exams, now, now, 0, true);
        assertEquals(2, s0.totalUpcoming);
        assertEquals(0, s0.currentIndex);
        assertEquals("高等数学 A", s0.title);
        assertFalse(s0.detail.contains("座09"));
        assertEquals("EXAM · 还有 2 场", s0.badge);

        WidgetExam.Snapshot s1 = WidgetExam.build(exams, now, now, 1, false);
        assertEquals(1, s1.currentIndex);
        assertEquals("大学英语", s1.title);
        assertTrue(s1.detail.contains("座22"));
        assertTrue(s1.badge.contains("2/2"));

        // 全部考完
        long afterAll = cnMillis(2026, 12, 30, 18, 0);
        WidgetExam.Snapshot done = WidgetExam.build(exams, afterAll, now, 0, false);
        assertTrue(done.finishedAll);
        assertEquals("已考完", done.readout);
    }

    @Test
    public void smartCampusWidgetAutoContextSwitching() throws Exception {
        WidgetStyle.Config cfg = new WidgetStyle.Config();
        List<DayPlan.Item> today = Arrays.asList(
                cls("高等数学 A", "1号教学楼 1201", 8 * 60 + 30, 10 * 60 + 5, 0),
                cls("大学英语", "2号教学楼 2305", 13 * 60 + 30, 15 * 60 + 5, 1)
        );
        List<DayPlan.Item> tomorrow = Collections.singletonList(
                cls("线性代数", "1号教学楼 1102", 8 * 60 + 30, 10 * 60 + 5, 2)
        );
        CourseTodo todos = new CourseTodo();
        todos.add("高等数学 A", "第六章习题", "2026-12-25");

        // 1. 正在考试优先于正在上课
        List<ExamCountdown.Entry> liveExams = Collections.singletonList(
                exam("大学物理", "2026-12-25 08:30-10:30", "1号楼 1302", "12")
        );
        WidgetSmartCard.Snapshot exLive = WidgetSmartCard.build(
                WidgetDay.OK, "2026-12-25", 16, "2026-09-07", today, tomorrow,
                liveExams, todos, null, cnMillis(2026, 12, 25, 9, 0), 9 * 60, 10, cfg);
        assertEquals(WidgetSmartCard.STATE_EXAM_LIVE, exLive.state);
        assertTrue(exLive.urgent);
        assertEquals(WidgetSmartCard.TARGET_EXAMS, exLive.primaryTarget);

        // 2. 正在上课
        WidgetSmartCard.Snapshot clsLive = WidgetSmartCard.build(
                WidgetDay.OK, "2026-12-25", 16, "2026-09-07", today, tomorrow,
                Collections.emptyList(), todos, null, cnMillis(2026, 12, 25, 9, 0), 9 * 60, 10, cfg);
        assertEquals(WidgetSmartCard.STATE_CLASS_LIVE, clsLive.state);
        assertTrue(clsLive.progress > 0);
        assertTrue(clsLive.footer.contains("大学英语"));

        // 3. 长时间空闲（10:30 到 13:30 间隔 3h）
        WidgetSmartCard.Snapshot longFree = WidgetSmartCard.build(
                WidgetDay.OK, "2026-12-25", 16, "2026-09-07", today, tomorrow,
                Collections.emptyList(), new CourseTodo(), null, cnMillis(2026, 12, 25, 10, 30), 10 * 60 + 30, 10, cfg);
        assertEquals(WidgetSmartCard.STATE_LONG_FREE, longFree.state);
        assertEquals(WidgetSmartCard.TARGET_ROOMS, longFree.footerTarget);

        // 4. 晚上课毕：明日首节 + 作业提示
        WidgetSmartCard.Snapshot done = WidgetSmartCard.build(
                WidgetDay.OK, "2026-12-25", 16, "2026-09-07", today, tomorrow,
                Collections.emptyList(), todos, null, cnMillis(2026, 12, 25, 20, 0), 20 * 60, 10, cfg);
        assertEquals(WidgetSmartCard.STATE_DAY_DONE, done.state);
        assertTrue(done.mainTitle.contains("线性代数"));
        assertTrue(done.footer.contains("第六章习题"));
        assertEquals(WidgetSmartCard.TARGET_TODOS, done.footerTarget);
    }

    @Test
    public void todoWidgetSortsOverdueFirstAndSupportsUndoWindow() {
        Calendar localCal = Calendar.getInstance();
        localCal.clear();
        localCal.set(2026, Calendar.DECEMBER, 25, 14, 0, 0);
        long now = localCal.getTimeInMillis();
        CourseTodo book = new CourseTodo();
        CourseTodo.Item future = book.add("大学英语", "翻译练习", "2026-12-28");
        CourseTodo.Item overdue = book.add("高等数学 A", "第五章作业", "2026-12-24");
        CourseTodo.Item today = book.add("线性代数", "实验报告", "2026-12-25");
        CourseTodo.Item finished = book.add("大学英语", "已完成项", "2026-12-25");
        book.toggle(finished.id);

        WidgetTodo.Card card = WidgetTodo.build(book, now, 5, "", finished.id, now - 15_000L);
        assertEquals(3, card.pendingCount);
        assertEquals(1, card.overdueCount);
        assertEquals(1, card.todayCount);
        assertTrue(card.canUndo);
        assertEquals(overdue.id, card.rows.get(0).id);
        assertEquals(WidgetTodo.URGENCY_OVERDUE, card.rows.get(0).urgency);
        assertEquals(today.id, card.rows.get(1).id);
        assertEquals(WidgetTodo.URGENCY_TODAY, card.rows.get(1).urgency);
        assertEquals(future.id, card.rows.get(2).id);

        // 超过 60 秒撤销窗口失效
        WidgetTodo.Card expired = WidgetTodo.build(book, now, 5, "", finished.id, now - 70_000L);
        assertFalse(expired.canUndo);

        // 课程筛选
        WidgetTodo.Card filtered = WidgetTodo.build(book, now, 5, "高等数学 A", "", 0L);
        assertEquals(1, filtered.pendingCount);
        assertEquals("第五章作业", filtered.rows.get(0).title);
    }

    @Test
    public void tomorrowWidgetEarlyEightExamPriorityAndCrossBuilding() throws Exception {
        WidgetStyle.Config cfg = new WidgetStyle.Config();
        List<DayPlan.Item> tmrCourses = Arrays.asList(
                cls("大学英语", "1号教学楼 1211", 8 * 60 + 30, 10 * 60 + 5, 0),
                cls("高等数学 A", "2号教学楼 2302", 10 * 60 + 25, 12 * 60, 1)
        );
        List<ExamCountdown.Entry> exams = Collections.singletonList(
                exam("线性代数", "2026-12-26 14:00-16:00", "3号教学楼 3102", "15")
        );

        WidgetTomorrow.Card card = WidgetTomorrow.build(
                WidgetDay.OK, "2026-12-26", 16, tmrCourses, exams, "", 4, cfg);
        assertTrue(card.hasEarlyEight);
        assertTrue(card.hasExam);
        assertTrue(card.crossBuilding);
        assertEquals("明日考试", card.alertTag);
        assertTrue(card.rows.get(0).isExam);
        assertEquals("线性代数", card.rows.get(0).name);
        assertTrue(card.footer.contains("1场考试"));
        assertTrue(card.footer.contains("2门课"));
        assertTrue(card.footer.contains("08:30–16:00"));

        // 无考试但有早八
        WidgetTomorrow.Card earlyOnly = WidgetTomorrow.build(
                WidgetDay.OK, "2026-12-26", 16, tmrCourses, Collections.emptyList(), "", 4, cfg);
        assertTrue(earlyOnly.hasEarlyEight);
        assertEquals("早八提醒", earlyOnly.alertTag);
    }
}
