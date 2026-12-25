package com.ecut.campus;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.ecut.campus.data.DayPlan;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 第九轮深度排查报告应用层辅助逻辑回归单测（#142 / #145 / #155）。 */
public class BugfixRound7AppRegressionTest {

    // ---------- #142: 旧同步请求失败被更新成功请求取代后不再污染登录状态 ----------

    @Test
    public void bug142_olderSyncSupersededByNewerValidSessionIsIgnored() {
        // 请求 A(seq=1) 发起后，请求 B(seq=2) 成功并刷新 lastValidSeq=2
        assertTrue(CampusSyncClient.isSupersededByNewerSession(1L, 2L, 1L, 1L, 0L, 0L));
        // 请求 B(seq=2) 本身未被取代
        assertFalse(CampusSyncClient.isSupersededByNewerSession(2L, 2L, 1L, 1L, 0L, 0L));
        // 凭据代次或数据代次变更同样视为已取代
        assertTrue(CampusSyncClient.isSupersededByNewerSession(3L, 2L, 1L, 2L, 0L, 0L));
        assertTrue(CampusSyncClient.isSupersededByNewerSession(3L, 2L, 1L, 1L, 0L, 1L));
    }

    // ---------- #145: 相隔 1 分钟的两门课在补发窗口内不会循环交替发送课前提醒 ----------

    @Test
    public void bug145_twoCloseClassesDoNotLoopInClassReminderGraceWindow() {
        long baseMid = 1_766_505_600_000L; // 任意整日零点基准
        int m1StartMin = 15 * 60 + 36;
        int m2StartMin = 15 * 60 + 37;
        long m1Start = baseMid + m1StartMin * 60_000L;
        long m2Start = baseMid + m2StartMin * 60_000L;
        DayPlan.Item math1 = new DayPlan.Item();
        math1.name = "数学1";
        math1.courseCode = "M1";
        math1.location = "A101";
        math1.startMin = m1StartMin;
        math1.endMin = m1StartMin + 45;
        DayPlan.Item math2 = new DayPlan.Item();
        math2.name = "数学2";
        math2.courseCode = "M2";
        math2.location = "A102";
        math2.startMin = m2StartMin;
        math2.endMin = m2StartMin + 45;
        List<ClassReminder.ScheduledItem> list = Arrays.asList(
                new ClassReminder.ScheduledItem(m1Start, m1Start + 45 * 60_000L, m1StartMin, "2026-12-25", math1),
                new ClassReminder.ScheduledItem(m2Start, m2Start + 45 * 60_000L, m2StartMin, "2026-12-25", math2)
        );
        int leadMin = 10;
        Set<String> delivered = new HashSet<>();

        // 15:26:10：数学1进入补发窗口，数学2尚未到点（15:27:00）
        long t1 = m1Start - leadMin * 60_000L + 10_000L;
        ClassReminder.Candidate c1 = ClassReminder.selectNextCandidate(list, leadMin, t1, delivered);
        assertNotNull(c1);
        assertEquals(1, c1.matched.size());
        assertEquals("数学1", c1.matched.get(0).name);
        delivered.addAll(c1.keys);

        // 15:27:10：数学1仍在 3 分钟补发窗口内，但已在 delivered 集合中；此时仅选出数学2
        long t2 = m2Start - leadMin * 60_000L + 10_000L;
        ClassReminder.Candidate c2 = ClassReminder.selectNextCandidate(list, leadMin, t2, delivered);
        assertNotNull(c2);
        assertEquals(1, c2.matched.size());
        assertEquals("数学2", c2.matched.get(0).name);
        delivered.addAll(c2.keys);

        // 15:27:20：两门课均已送达，即使两者都还在 3 分钟补发窗口内，也绝不再被选出（彻底消除循环）
        long t3 = m2Start - leadMin * 60_000L + 20_000L;
        ClassReminder.Candidate c3 = ClassReminder.selectNextCandidate(list, leadMin, t3, delivered);
        assertNull("两门相近课程送达后不应再反复触发", c3);

        // 若两者同时进入补发窗口且均未送达，应合并为同一批次一次发完
        ClassReminder.Candidate batched = ClassReminder.selectNextCandidate(list, leadMin, t3, new HashSet<>());
        assertNotNull(batched);
        assertEquals(2, batched.matched.size());
        assertEquals(2, batched.keys.size());
    }

    // ---------- #155: 考试倒计时显示「后开考 / 距结束」，不显示「后上课」 ----------

    @Test
    public void bug155_examCountdownUsesExamWording() {
        assertEquals("%s 后开考", ClassWidgetService.countdownFormat(true, false));
        assertEquals("距结束 %s", ClassWidgetService.countdownFormat(true, true));
        assertEquals("%s 后上课", ClassWidgetService.countdownFormat(false, false));
        assertEquals("还剩 %s", ClassWidgetService.countdownFormat(false, true));
    }
}
