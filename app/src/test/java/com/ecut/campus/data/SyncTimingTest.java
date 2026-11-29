package com.ecut.campus.data;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class SyncTimingTest {

    @Test
    public void recordsFirstOccurrencePerStageAndFormatsSummary() {
        SyncTiming t = new SyncTiming(1_000L);
        t.mark("wv", 1_120L);
        t.mark("cas", 1_650L);
        t.mark("cas", 1_900L); // 重复标记应忽略
        t.mark("submit", 1_950L);
        t.mark("dash", 2_200L);
        t.mark("acad", 2_700L);
        t.mark("data", 3_100L);

        assertEquals(2_100L, t.totalMs(3_100L));
        assertEquals("total=2100ms (wv=120, cas=530, submit=300, dash=250, acad=500, data=400)",
                t.formatSummary(3_100L));
    }

    @Test
    public void clampsMonotonicClockEdgeCasesAndEmptyStages() {
        SyncTiming t = new SyncTiming(5_000L);
        assertEquals("total=0ms", t.formatSummary(4_900L));
        t.mark("", 5_100L);
        t.mark(null, 5_100L);
        t.mark("direct", 4_950L);
        assertEquals("total=150ms (direct=0)", t.formatSummary(5_150L));
    }
}
