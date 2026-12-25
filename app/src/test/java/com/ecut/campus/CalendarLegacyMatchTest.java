package com.ecut.campus;

import org.junit.Test;

import java.util.Calendar;
import java.util.Collections;
import java.util.Set;
import java.util.TimeZone;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * #108-R / #129：验证旧版系统日历迁移不会仅凭 [考试] 前缀误删用户自建事件，且能安全去重确认归属的旧事件。
 */
public class CalendarLegacyMatchTest {

    private static long cnMillis(int y, int m, int d, int hh, int mm) {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"));
        cal.clear();
        cal.set(y, m - 1, d, hh, mm, 0);
        return cal.getTimeInMillis();
    }

    @Test
    public void preservesManualExamNoteAndMatchesConfirmedLegacyEvents() {
        long tStart = cnMillis(2026, 12, 26, 9, 0);
        long tEnd = cnMillis(2026, 12, 26, 11, 0);
        Set<String> examSigs = Collections.singleton(
                CalendarSyncManager.eventSignature("[考试] 高等数学 A", tStart, tEnd, "1号楼 1302"));

        // 用户手动创建的 [考试] 自己预约模拟考：不匹配本地考试签名，必须保留
        assertFalse(CalendarSyncManager.isConfirmedLegacyAppEvent(
                "exam", "[考试] 自己预约模拟考", "", tStart, tEnd, "图书馆", examSigs, Collections.emptySet()));

        // 即使时间地点空白也绝不凭 [考试] 前缀误删
        assertFalse(CalendarSyncManager.isConfirmedLegacyAppEvent(
                "exam", "[考试] 自己预约模拟考", "", 0L, 0L, "", examSigs, Collections.emptySet()));

        // 应用旧版写入的真实考试：标题 + 时间 + 考场精确匹配，允许迁移替换
        assertTrue(CalendarSyncManager.isConfirmedLegacyAppEvent(
                "exam", "[考试] 高等数学 A", "", tStart, tEnd, "1号楼 1302", examSigs, Collections.emptySet()));

        // #129 重复课程精确签名安全去重
        Set<String> classSigs = Collections.singleton(
                CalendarSyncManager.eventSignature("数学1", tStart, tEnd, "A101"));
        assertTrue(CalendarSyncManager.isConfirmedLegacyAppEvent(
                "class", "数学1", "", tStart, tEnd, "A101", classSigs, Collections.singleton("数学1")));

        // 用户手动备注必须保留
        assertFalse(CalendarSyncManager.isConfirmedLegacyAppEvent(
                "class", "手动备注", "交实验报告", tStart, tEnd, "", classSigs, Collections.singleton("数学1")));
    }
}
