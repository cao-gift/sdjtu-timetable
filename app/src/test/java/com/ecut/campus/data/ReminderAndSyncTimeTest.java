package com.ecut.campus.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Calendar;

public class ReminderAndSyncTimeTest {

    @Test
    public void reminderPreviewDistinguishesOffNoPermissionNoClassAndNextEvent() {
        assertTrue(ReminderPreview.describe(false, true, true, 15, null, "2026-12-10")
                .contains("提醒已关闭"));
        assertTrue(ReminderPreview.describe(true, false, true, 15, null, "2026-12-10")
                .contains("通知已关闭"));
        assertTrue(ReminderPreview.describe(true, true, true, 15, null, "2026-12-10")
                .contains("本周暂无待提醒课程"));

        ReminderPreview.NextEvent ev = new ReminderPreview.NextEvent(
                "2026-12-11", 7 * 60 + 45, 8 * 60, "高等数学");
        assertEquals("明天 07:45 提醒 · 08:00 高等数学",
                ReminderPreview.describe(true, true, true, 15, ev, "2026-12-10"));

        String degraded = ReminderPreview.describe(true, true, false, 15, ev, "2026-12-10");
        assertTrue(degraded.startsWith("明天 07:45 提醒 · 08:00 高等数学"));
        assertTrue(degraded.contains("精确闹钟"));
    }

    @Test
    public void syncTimeFormatHandlesTodayYesterdaySameYearAndIsoParse() {
        Calendar now = Calendar.getInstance();
        now.set(2026, Calendar.DECEMBER, 10, 15, 30, 0);
        now.set(Calendar.MILLISECOND, 0);

        Calendar sameDay = (Calendar) now.clone();
        sameDay.set(Calendar.HOUR_OF_DAY, 8);
        sameDay.set(Calendar.MINUTE, 5);
        assertEquals("上次同步 今天 08:05",
                SyncTimeFormat.formatLabel(sameDay.getTimeInMillis(), now.getTimeInMillis()));

        Calendar yesterday = (Calendar) now.clone();
        yesterday.add(Calendar.DAY_OF_YEAR, -1);
        yesterday.set(Calendar.HOUR_OF_DAY, 21);
        yesterday.set(Calendar.MINUTE, 40);
        assertEquals("上次同步 昨天 21:40",
                SyncTimeFormat.formatLabel(yesterday.getTimeInMillis(), now.getTimeInMillis()));

        Calendar earlier = (Calendar) now.clone();
        earlier.set(Calendar.MONTH, Calendar.NOVEMBER);
        earlier.set(Calendar.DAY_OF_MONTH, 3);
        earlier.set(Calendar.HOUR_OF_DAY, 9);
        earlier.set(Calendar.MINUTE, 15);
        assertEquals("上次同步 11-03 09:15",
                SyncTimeFormat.formatLabel(earlier.getTimeInMillis(), now.getTimeInMillis()));

        assertEquals("尚未同步", SyncTimeFormat.formatLabel(0L, now.getTimeInMillis()));
        assertTrue(SyncTimeFormat.parseIsoMillis("2026-12-10T14:30:00+08:00") > 0L);
    }
}
