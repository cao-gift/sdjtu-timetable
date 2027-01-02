package com.ecut.campus.data;

import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

public class BackupStressTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private JSONObject manifest() throws Exception {
        return AppBackup.build("1.8.2", "", null, null, null, null,
                new JSONObject("{items:[{id:'x',title:'测试',photos:['a.jpg']}]}"), null);
    }

    private byte[] pack(int value) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        AppBackup.writeZipBundle(out, manifest(), Map.of("a.jpg", new byte[]{(byte) value}));
        return out.toByteArray();
    }

    private AppBackup.Bundle stage(byte[] source) throws Exception {
        return AppBackup.readStaged(new ByteArrayInputStream(source), tmp.getRoot());
    }

    @Test public void previewCloseCleansOnlyItsOwnFiles() throws Exception {
        try (AppBackup.Bundle first = stage(pack(3))) {
            try (AppBackup.Bundle next = stage(pack(4))) {
                assertTrue(next.todoPhotos.isEmpty());
                assertEquals(2, tmp.getRoot().list().length);
            }
            AppBackup.validateBundleBeforeRestore(first);
            assertEquals(1, tmp.getRoot().list().length);
        }
        assertEquals(0, tmp.getRoot().list().length);
    }

    @Test public void startupCleanupDoesNotDeleteNewPreview() throws Exception {
        try (AppBackup.Bundle old = stage(pack(3))) {
            Runnable cleanup = AppBackup.interruptedStageCleanup(tmp.getRoot());
            try (AppBackup.Bundle fresh = stage(pack(5))) {
                cleanup.run();
                assertEquals(0, old.photoSize("a.jpg"));
                AppBackup.validateBundleBeforeRestore(fresh);
            }
        }
    }

    @Test public void concurrentReadersDoNotMixSameNamedAttachments() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 60; i++) {
                byte[] data = pack(i);
                results.add(pool.submit(() -> {
                    try (AppBackup.Bundle b = stage(data); java.io.InputStream in = b.openPhoto("a.jpg")) {
                        AppBackup.validateBundleBeforeRestore(b);
                        return in.read();
                    }
                }));
            }
            for (int i = 0; i < results.size(); i++) assertEquals(i, results.get(i).get().intValue());
            assertEquals(0, tmp.getRoot().list().length);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test public void oversizedPhotoFailsAndRemovesPartialFile() throws Exception {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(raw)) {
            zip.putNextEntry(new ZipEntry("todo_photos/a.jpg"));
            byte[] block = new byte[8192];
            for (int i = 0; i < AppBackup.MAX_PHOTO_BYTES / block.length; i++) zip.write(block);
            zip.write(1);
        }
        assertThrows(IOException.class, () -> stage(raw.toByteArray()));
        assertEquals(0, tmp.getRoot().list().length);
    }

    @Test public void interruptedInputCleansStage() throws Exception {
        assertThrows(IOException.class, () -> AppBackup.readStaged(new java.io.InputStream() {
            @Override public int read() throws IOException { throw new IOException("provider disconnected"); }
        }, tmp.getRoot()));
        assertEquals(0, tmp.getRoot().list().length);
    }

    @Test public void legacyJsonCreatesNoLeftovers() throws Exception {
        try (AppBackup.Bundle b = stage(manifest().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8))) {
            AppBackup.validateBundleBeforeRestore(b);
            assertFalse(b.zipArchive);
            assertEquals(0, tmp.getRoot().list().length);
        }
    }

    @Test public void stagedInstallAndStreamedExportRoundTrip() throws Exception {
        File file = tmp.newFile();
        Files.write(file.toPath(), new byte[]{0});
        try (AppBackup.Bundle b = stage(pack(42))) {
            b.installPhoto("a.jpg", file, tmp.getRoot());
            assertThrows(IOException.class, () -> b.installPhoto("a.jpg", file, tmp.getRoot()));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        AppBackup.writeZipFiles(out, manifest(), Map.of("a.jpg", file));
        assertArrayEquals(new byte[]{42}, AppBackup.readBundle(out.toByteArray()).todoPhotos.get("a.jpg"));
    }

    @Test public void failedMovePreservesDestinationAndCleansStage() throws Exception {
        File dir = tmp.newFolder();
        File old = new File(dir, "keep");
        Files.write(old.toPath(), new byte[]{7});
        try (AppBackup.Bundle b = stage(pack(42))) {
            assertThrows(IOException.class, () -> b.installPhoto("a.jpg", dir, tmp.getRoot()));
            assertArrayEquals(new byte[]{7}, Files.readAllBytes(old.toPath()));
        }
        assertEquals(1, tmp.getRoot().list().length);
    }

    @Test public void failedRecoveryRenameNeverDeletesOriginal() throws Exception {
        File target = tmp.newFile("todos");
        File bak = tmp.newFile("todos.bak");
        Files.write(target.toPath(), new byte[]{1});
        Files.write(bak.toPath(), new byte[]{2, 3});
        ArchiveQuarantine.FileOps failRename = new ArchiveQuarantine.FileOps() {
            @Override public boolean rename(File from, File to) { return false; }
            @Override public boolean delete(File file) { return file.delete(); }
        };
        assertFalse(ArchiveQuarantine.recoverInterruptedReplace(target, f -> f.length() == 2, failRename));
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(target.toPath()));
        assertArrayEquals(new byte[]{2, 3}, Files.readAllBytes(bak.toPath()));
        assertTrue(ArchiveQuarantine.recoverInterruptedReplace(target, f -> f.length() == 2, null));
        assertArrayEquals(new byte[]{2, 3}, Files.readAllBytes(target.toPath()));
    }

    @Test public void unavailableVerifierCannotPromoteOldCopy() throws Exception {
        File target = tmp.newFile("current");
        File bak = tmp.newFile("current.bak");
        Files.write(target.toPath(), new byte[]{1});
        Files.write(bak.toPath(), new byte[]{2});
        assertFalse(ArchiveQuarantine.recoverInterruptedReplace(target, f -> {
            if (f.equals(target)) throw new OutOfMemoryError("simulated");
            return true;
        }, null));
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(target.toPath()));
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(bak.toPath()));
    }

    @Test public void failedReadOfBothCopiesBlocksDestructiveOverwrite() throws Exception {
        File target = tmp.newFile("current");
        File bak = tmp.newFile("current.bak");
        Files.write(target.toPath(), new byte[]{1});
        Files.write(bak.toPath(), new byte[]{2});
        assertFalse(ArchiveQuarantine.replaceFileSafely(target, new byte[]{3}, f -> false, null));
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(target.toPath()));
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(bak.toPath()));
    }
}
