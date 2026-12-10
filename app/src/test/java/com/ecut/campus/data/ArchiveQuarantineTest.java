package com.ecut.campus.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;

public class ArchiveQuarantineTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void deduplicatesIdenticalCorruptPayloadsAndPrunesOldFiles() throws Exception {
        File dir = new File(tmp.getRoot(), "quarantine");
        String bad = "{broken-semester-json";
        File f1 = ArchiveQuarantine.quarantineRaw(dir, "root", bad, 1_700_000_000_000L);
        File f2 = ArchiveQuarantine.quarantineRaw(dir, "root", bad, 1_700_000_010_000L);
        assertNotNull(f1);
        assertNotNull(f2);
        assertEquals("同内容坏文件不重复落盘", f1.getName(), f2.getName());
        assertEquals(bad, new String(ArchiveQuarantine.readAllBytes(f1), StandardCharsets.UTF_8));

        for (int i = 0; i < 10; i++) {
            ArchiveQuarantine.quarantineRaw(dir, "entry", "{\"bad\":" + i + "}", 1_700_000_020_000L + i * 1000L);
        }
        File[] remaining = dir.listFiles(File::isFile);
        assertNotNull(remaining);
        assertTrue("隔离目录应按上限裁剪", remaining.length <= ArchiveQuarantine.MAX_QUARANTINE_FILES);
    }
}
