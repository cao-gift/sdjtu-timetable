package com.ecut.campus.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.TimeZone;

public class WidgetExamTest {

    @Test
    public void buildsUpcomingUrgentAndSecondaryPreviewSnapshots() throws Exception {
        Calendar now = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"));
        now.set(2026, Calendar.DECEMBER, 10, 10, 0, 0);
        now.set(Calendar.MILLISECOND, 0);
        long nowMs = now.getTimeInMillis();

        WidgetExam.Snapshot empty = WidgetExam.build(Collections.emptyList(), nowMs);
        assertEquals("暂无", empty.readout);
        assertFalse(empty.urgent);

        ExamCountdown.Entry e1 = ExamCountdown.parseOne(new JSONObject()
                .put("name", "高等数学")
                .put("time", "2026-12-12 09:00-11:00")
                .put("room", "1号楼 203")
                .put("seat", "15"));
        ExamCountdown.Entry e2 = ExamCountdown.parseOne(new JSONObject()
                .put("name", "大学英语")
                .put("time", "2026-12-18 14:00-16:00")
                .put("room", "2号楼 101"));

        WidgetExam.Snapshot snap = WidgetExam.build(Arrays.asList(e2, e1), nowMs);
        assertEquals("EXAM · 还有 2 场", snap.badge);
        assertEquals("2 天", snap.readout);
        assertEquals("高等数学", snap.title);
        assertTrue(snap.urgent);
        assertTrue(snap.detail.contains("1号楼 203"));
        assertTrue(snap.detail.contains("座15"));
        assertTrue(snap.secondary.contains("大学英语"));
    }
}
