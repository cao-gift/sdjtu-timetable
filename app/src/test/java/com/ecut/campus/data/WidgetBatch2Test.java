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
 * 第二批 6 款新增桌面小组件纯 Java 回归测试：
 * #03 当前空闲教室 / #05 近期考试安排 / #07 学期进度 / #08 快捷工具箱 / #09 课程时间轴 / #16 校园天气与出行。
 */
public class WidgetBatch2Test {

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

    private static JSONObject makeRoom(String name, String p12, String p34, String p56, String p78) throws Exception {
        JSONArray periods = new JSONArray();
        if (p12 != null) periods.put(new JSONObject().put("period", "第1-2节").put("state", p12));
        if (p34 != null) periods.put(new JSONObject().put("period", "第3-4节").put("state", p34));
        if (p56 != null) periods.put(new JSONObject().put("period", "第5-6节").put("state", p56));
        if (p78 != null) periods.put(new JSONObject().put("period", "第7-8节").put("state", p78));
        return new JSONObject().put("name", name).put("periods", periods);
    }

    @Test
    public void freeRoomExcludesUnknownSortsByStreakFavoritesAndExpires() throws Exception {
        JSONObject data = new JSONObject();
        data.put("roomConditions", new JSONObject()
                .put("campusLabel", "无影山校区")
                .put("buildingLabel", "1号教学楼"));
        JSONArray rooms = new JSONArray();
        rooms.put(makeRoom("1203", "busy", "free", "free", "free"));   // 10:15 起连空 6 节
        rooms.put(makeRoom("1305", "busy", "free", "busy", "free"));   // 10:15 起连空 2 节（收藏置顶）
        rooms.put(makeRoom("1402", "busy", "unknown", "free", "free")); // 未知绝不进空闲推荐
        data.put("rooms", rooms);

        ScheduleSettings sched = ScheduleSettings.createDefault();
        long queriedAt = cnMillis(2026, 12, 25, 10, 30);
        Set<String> favs = new HashSet<>(Collections.singletonList("1305"));

        WidgetFreeRoom.Card card = WidgetFreeRoom.build(
                data, queriedAt, queriedAt + 5 * 60_000L, false,
                "无影山校区", "1号教学楼", 10 * 60 + 30, sched, favs, WidgetFreeRoom.TARGET_NOW, 4);

        assertEquals(WidgetFreeRoom.STATE_OK, card.state);
        assertEquals(2, card.rows.size()); // 1402 (unknown) 被排除
        assertEquals("1305", card.rows.get(0).shortName); // 收藏置顶
        assertTrue(card.rows.get(0).favorite);
        assertEquals("1203", card.rows.get(1).shortName);
        assertTrue(card.rows.get(1).streakSections > card.rows.get(0).streakSections);

        // 超过 30 分钟自动标记过期
        WidgetFreeRoom.Card stale = WidgetFreeRoom.build(
                data, queriedAt, queriedAt + WidgetFreeRoom.TTL_MS + 60_000L, false,
                "无影山校区", "1号教学楼", 11 * 60 + 5, sched, favs, WidgetFreeRoom.TARGET_NOW, 4);
        assertEquals(WidgetFreeRoom.STATE_STALE, stale.state);
        assertTrue(stale.emptyNote.contains("已过期"));

        // 登录失效状态
        WidgetFreeRoom.Card expired = WidgetFreeRoom.build(
                data, queriedAt, queriedAt + 60_000L, true,
                "无影山校区", "1号教学楼", 10 * 60 + 30, sched, favs, WidgetFreeRoom.TARGET_NOW, 4);
        assertEquals(WidgetFreeRoom.STATE_LOGIN_EXPIRED, expired.state);
    }

    @Test
    public void examListDropsFinishedSeparatesSameDayMarksPendingAndHidesSeat() throws Exception {
        long now = cnMillis(2026, 12, 25, 9, 0);
        ExamCountdown.Entry past = ExamCountdown.parseOne(new JSONObject()
                .put("name", "已考科目").put("time", "2026-12-20 09:00-11:00").put("room", "1101").put("seat", "01"));
        ExamCountdown.Entry todayAm = ExamCountdown.parseOne(new JSONObject()
                .put("name", "高等数学 A").put("time", "2026-12-25 10:15-12:00").put("room", "1302").put("seat", "12"));
        ExamCountdown.Entry todayPm = ExamCountdown.parseOne(new JSONObject()
                .put("name", "大学英语").put("time", "2026-12-25 14:30-16:30").put("room", "1205").put("seat", "08"));
        ExamCountdown.Entry pending = ExamCountdown.parseOne(new JSONObject()
                .put("name", "体育理论").put("time", "待公布").put("room", ""));

        WidgetExamList.Card card = WidgetExamList.build(
                Arrays.asList(past, todayPm, pending, todayAm), now, now, 5, true);
        assertEquals(3, card.remainingCount);
        assertEquals("剩 3 场", card.headerRight);
        assertEquals("高等数学 A", card.rows.get(0).name);
        assertTrue(card.rows.get(0).isToday);
        assertFalse(card.rows.get(0).detail.contains("座12")); // hideSeat = true
        assertEquals("大学英语", card.rows.get(1).name);
        assertTrue(card.rows.get(1).isToday);
        assertEquals("体育理论", card.rows.get(2).name);
        assertTrue(card.rows.get(2).isPendingTime);
        assertEquals("待定", card.rows.get(2).dateShort);
    }

    @Test
    public void termProgressAllSixModesComputeAccurately() {
        Timetable t = new Timetable();
        Timetable.Course c = new Timetable.Course();
        c.name = "高等数学 A";
        Timetable.Session ses = new Timetable.Session();
        ses.dayOfWeek = 1;
        ses.startSection = 1;
        ses.endSection = 2;
        for (int w = 1; w <= 16; w++) ses.weeks.add(w);
        c.sessions.add(ses);
        t.courses.add(c);

        List<DayPlan.Item> today = Arrays.asList(
                cls("高等数学 A", "1201", 8 * 60 + 30, 10 * 60 + 5),
                cls("大学英语", "1202", 14 * 60, 15 * 60 + 35)
        );
        // 2026-09-07 开学，第 18 周周一附近 = 2027-01-04（共 20 周 = 140 天）
        WidgetTermProgress.Snapshot term = WidgetTermProgress.build(
                WidgetTermProgress.MODE_TERM, t, "2026-09-07", 20, "2027-01-04", today, 11 * 60, "2028-06-30");
        assertTrue(term.percent >= 80 && term.percent <= 95);
        assertTrue(term.line1.contains("18 / 20"));

        WidgetTermProgress.Snapshot day = WidgetTermProgress.build(
                WidgetTermProgress.MODE_TODAY, t, "2026-09-07", 20, "2027-01-04", today, 11 * 60, "2028-06-30");
        assertEquals(50, day.percent);
        assertEquals("50%", day.bigReadout);

        WidgetTermProgress.Snapshot vac = WidgetTermProgress.build(
                WidgetTermProgress.MODE_VACATION, t, "2026-09-07", 20, "2027-01-04", today, 11 * 60, "2028-06-30");
        assertTrue(vac.bigReadout.endsWith("天"));

        WidgetTermProgress.Snapshot grad = WidgetTermProgress.build(
                WidgetTermProgress.MODE_GRADUATION, t, "2026-09-07", 20, "2027-01-04", today, 11 * 60, "2028-06-30");
        assertTrue(grad.line1.contains("距毕业"));
    }

    @Test
    public void toolboxResolvesCustomActionsAndFillsDefaults() {
        List<WidgetToolbox.Action> custom4 = WidgetToolbox.resolve("todos,rooms,invalid_key,grades", 4);
        assertEquals(4, custom4.size());
        assertEquals("todos", custom4.get(0).key);
        assertEquals("rooms", custom4.get(1).key);
        assertEquals("grades", custom4.get(2).key);
        assertEquals("today", custom4.get(3).key); // 自动补齐默认项

        List<WidgetToolbox.Action> full6 = WidgetToolbox.resolve("", 6);
        assertEquals(6, full6.size());
        assertEquals(11, WidgetToolbox.allActions().size());
    }

    @Test
    public void timelineInsertsNoonBreakMarksPastLiveAndExams() throws Exception {
        List<DayPlan.Item> today = Arrays.asList(
                cls("大学英语", "1号楼 1211", 8 * 60 + 30, 10 * 60 + 5),
                cls("高等数学 A", "1号楼 1302", 10 * 60 + 15, 11 * 60 + 45),
                cls("线性代数", "2号楼 2205", 13 * 60 + 30, 15 * 60)
        );
        ExamCountdown.Entry ex = ExamCountdown.parseOne(new JSONObject()
                .put("name", "大学物理").put("time", "2026-12-25 16:00-18:00").put("room", "3号楼 3101").put("seat", "05"));

        WidgetTimeline.Card card = WidgetTimeline.build(
                WidgetDay.OK, "2026-12-25", 18, today, Collections.singletonList(ex),
                11 * 60, new WidgetStyle.Config());

        // 08:30(PAST) -> 10:15(LIVE) -> 11:45(午休 BREAK) -> 13:30(UPCOMING) -> 15:00(空闲 BREAK) -> 16:00(EXAM)
        assertEquals(6, card.nodes.size());
        assertEquals(WidgetTimeline.STATUS_PAST, card.nodes.get(0).status);
        assertEquals(WidgetTimeline.STATUS_LIVE, card.nodes.get(1).status);
        assertTrue(card.nodes.get(1).progress > 0);
        assertEquals(WidgetTimeline.STATUS_BREAK, card.nodes.get(2).status);
        assertTrue(card.nodes.get(2).title.startsWith("午休"));
        assertTrue(card.nodes.get(5).isExam);
    }

    @Test
    public void weatherTravelDetectsTemperaturePreClassRainAndCrossCampus() throws Exception {
        long now = cnMillis(2026, 12, 25, 12, 50);
        String json = "{\"hourly\":{"
                + "\"time\":[\"2026-12-25T12:00\",\"2026-12-25T13:00\",\"2026-12-25T14:00\"],"
                + "\"precipitation_probability\":[10,75,20],"
                + "\"precipitation\":[0.0,1.8,0.0],"
                + "\"temperature_2m\":[8.4,7.9,9.1]"
                + "}}";
        RainForecast rf = RainForecast.parse(json, now);
        assertNotNull(rf);
        assertEquals(8.4, rf.temperatureAt("2026-12-25", 12, now), 0.01);

        // 课前下雨提醒
        List<DayPlan.Item> todayRain = Collections.singletonList(
                cls("高等数学 A", "无影山1号教学楼 1203", 13 * 60 + 30, 15 * 60)
        );
        WidgetWeatherTravel.Snapshot rainSnap = WidgetWeatherTravel.build(
                RainForecast.Campus.WUYINGSHAN, rf, WidgetDay.OK, "2026-12-25",
                todayRain, Collections.emptyList(), 12 * 60 + 50, now, 10);
        assertTrue(rainSnap.weatherReadout.contains("8°C"));
        assertTrue(rainSnap.needsUmbrella);
        assertTrue(rainSnap.advisory.contains("带伞"));

        // 跨校区课程提前提示
        List<DayPlan.Item> crossCampus = Collections.singletonList(
                cls("工程实训", "长清校区实训楼 201", 14 * 60, 16 * 60)
        );
        WidgetWeatherTravel.Snapshot crossSnap = WidgetWeatherTravel.build(
                RainForecast.Campus.WUYINGSHAN, rf, WidgetDay.OK, "2026-12-25",
                crossCampus, Collections.emptyList(), 12 * 60 + 50, now, 10);
        assertTrue(crossSnap.crossCampus);
        assertTrue(crossSnap.advisory.contains("跨校区"));
    }

    @Test
    public void examGridPositionSnapsAllStandardExamSlotsToUniformTwoRows() {
        ScheduleSettings sched = ScheduleSettings.createDefault();
        // 08:30-10:00 → 1-2 节 [0, 2]
        float[] p1 = TimetableLayout.examGridPosition(8 * 60 + 30, 10 * 60, sched);
        // 10:30-12:00 → 3-4 节 [2, 4]（不再因 10:15 起和 11:45 止被压成 1.67 格）
        float[] p2 = TimetableLayout.examGridPosition(10 * 60 + 30, 12 * 60, sched);
        // 13:30-15:00 → 5-6 节 [4, 6]
        float[] p3 = TimetableLayout.examGridPosition(13 * 60 + 30, 15 * 60, sched);
        // 15:30-17:00 → 7-8 节 [6, 8]
        float[] p4 = TimetableLayout.examGridPosition(15 * 60 + 30, 17 * 60, sched);
        // 19:00-20:30 → 9-10 节 [8, 10]
        float[] p5 = TimetableLayout.examGridPosition(19 * 60, 20 * 60 + 30, sched);

        assertArrayEquals(new float[]{0f, 2f}, p1, 0.001f);
        assertArrayEquals(new float[]{2f, 4f}, p2, 0.001f);
        assertArrayEquals(new float[]{4f, 6f}, p3, 0.001f);
        assertArrayEquals(new float[]{6f, 8f}, p4, 0.001f);
        assertArrayEquals(new float[]{8f, 10f}, p5, 0.001f);

        // 纯午休 12:00-13:15 应归入网格外考试
        assertNull(TimetableLayout.examGridPosition(12 * 60, 13 * 60 + 15, sched));
    }
}
