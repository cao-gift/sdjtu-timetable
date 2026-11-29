package com.ecut.campus.data;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;

public class ReleaseNotesFormatTest {

    @Test
    public void parsesBoldAndCodeSegments() {
        List<ReleaseNotesFormat.Segment> segs = ReleaseNotesFormat.parse(
                "1. **默认浅色模式**：支持 `ON/OFF` 胶囊切换。");
        assertEquals(5, segs.size());
        assertEquals(ReleaseNotesFormat.PLAIN, segs.get(0).kind);
        assertEquals("1. ", segs.get(0).text);
        assertEquals(ReleaseNotesFormat.BOLD, segs.get(1).kind);
        assertEquals("默认浅色模式", segs.get(1).text);
        assertEquals(ReleaseNotesFormat.PLAIN, segs.get(2).kind);
        assertEquals("：支持 ", segs.get(2).text);
        assertEquals(ReleaseNotesFormat.CODE, segs.get(3).kind);
        assertEquals("ON/OFF", segs.get(3).text);
        assertEquals(ReleaseNotesFormat.PLAIN, segs.get(4).kind);
        assertEquals(" 胶囊切换。", segs.get(4).text);
    }

    @Test
    public void keepsUnclosedMarkersAsPlainAndNormalizesHeadings() {
        List<ReleaseNotesFormat.Segment> segs = ReleaseNotesFormat.parse(
                "### 新增\n- **合规弹窗**：无 `定位` 权限\n单星号 **不闭合");
        StringBuilder full = new StringBuilder();
        for (ReleaseNotesFormat.Segment s : segs) full.append(s.text);
        assertEquals("新增\n• 合规弹窗：无 定位 权限\n单星号 **不闭合", full.toString());
    }
}
