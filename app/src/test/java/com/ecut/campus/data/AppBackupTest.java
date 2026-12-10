package com.ecut.campus.data;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class AppBackupTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static JSONObject sampleArchive(String semId, String courseName) throws JSONException {
        Timetable t = new Timetable();
        t.semester.id = semId;
        t.semester.name = semId;
        t.semester.startDate = "2026-08-24";
        Timetable.Course c = new Timetable.Course();
        c.key = "k_" + courseName;
        c.name = courseName;
        t.courses.add(c);
        return new JSONObject()
                .put("schemaVersion", 1)
                .put("activeSemesterId", semId)
                .put("timetables", new JSONArray().put(t.toJson()));
    }

    @Test
    public void buildsValidatesAndSummarizesFullBackup() throws Exception {
        JSONObject arch = sampleArchive("2026-2027-1", "高等数学");
        JSONObject prefs = new JSONObject()
                .put("displayDays", 5)
                .put("hiddenLocationPhrases", "长清校区");
        JSONArray friends = new JSONArray()
                .put(new JSONObject().put("id", "f1").put("name", "张三").put("code", "TL1:abc"));
        CourseTodo todos = new CourseTodo();
        todos.add("高等数学", "完成习题", "");

        JSONObject built = AppBackup.build("1.7.5", "2026-12-10 18:00",
                arch, new JSONObject(), prefs, friends, todos.toJson(), new JSONObject());
        built.put("password", "should_be_stripped");

        JSONObject parsed = AppBackup.parseAndValidate(built.toString());
        assertFalse(parsed.has("password"));
        assertEquals(5, parsed.getJSONObject("prefs").getInt("displayDays"));
        String summary = AppBackup.summarize(parsed);
        assertTrue(summary.contains("1 个学期（共 1 门课）"));
        assertTrue(summary.contains("1 位同学"));
        assertTrue(summary.contains("1 条作业待办"));
    }

    @Test
    public void zipBundleCarriesTwoTodoPhotosAndRestoresBoth() throws Exception {
        CourseTodo todos = new CourseTodo();
        todos.add("高等数学", "拍照提交习题", "2026-12-20", "两道大题",
                Arrays.asList("tp_1001_aa11bb.jpg", "tp_1002_cc22dd.jpg"));
        JSONObject arch = sampleArchive("2026-2027-1", "高等数学");
        JSONObject built = AppBackup.build("1.7.5", "2026-12-10 18:00",
                arch, null, null, null, todos.toJson(), null);

        Map<String, byte[]> photos = new LinkedHashMap<>();
        byte[] img1 = new byte[]{(byte) 0xFF, (byte) 0xD8, 1, 2, 3, 4};
        byte[] img2 = new byte[]{(byte) 0xFF, (byte) 0xD8, 9, 8, 7, 6, 5};
        photos.put("tp_1001_aa11bb.jpg", img1);
        photos.put("tp_1002_cc22dd.jpg", img2);

        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        AppBackup.writeZipBundle(bos, built, photos);
        byte[] zipBytes = bos.toByteArray();
        assertTrue(AppBackup.isZipBytes(zipBytes));

        AppBackup.Bundle restored = AppBackup.readBundle(zipBytes);
        AppBackup.validateBeforeRestore(restored.json);
        assertTrue(restored.zipArchive);
        assertEquals(2, restored.todoPhotos.size());
        assertArrayEquals(img1, restored.todoPhotos.get("tp_1001_aa11bb.jpg"));
        assertArrayEquals(img2, restored.todoPhotos.get("tp_1002_cc22dd.jpg"));

        // 对比表只包含实际存在的项目（课表、待办、附图），不含未打包的同学/偏好
        AppBackup.LocalSnapshot local = new AppBackup.LocalSnapshot(1, 5, 12, 0, 3, 10);
        List<AppBackup.CompareRow> rows = AppBackup.buildComparison(local, restored);
        assertEquals(3, rows.size());
        assertEquals("课表", rows.get(0).item);
        assertEquals("作业待办", rows.get(1).item);
        assertEquals("12 条", rows.get(1).localText);
        assertEquals("1 条", rows.get(1).backupText);
        assertEquals("作业附图", rows.get(2).item);
        assertEquals("2 张", rows.get(2).backupText);
        assertTrue(rows.get(2).note.isEmpty());
    }

    @Test
    public void legacyJsonStillLoadsAndFlagsMissingPhotosInCompareTable() throws Exception {
        CourseTodo todos = new CourseTodo();
        todos.add("大学英语", "翻译题拍照", "", "",
                Arrays.asList("tp_2001_aaa111.jpg", "tp_2002_bbb222.jpg"));
        JSONObject built = AppBackup.build("1.6.0", "2026-11-25 10:00",
                sampleArchive("2026-2027-1", "大学英语"), null, null, null, todos.toJson(), null);

        AppBackup.Bundle legacy = AppBackup.readBundle(built.toString().getBytes(StandardCharsets.UTF_8));
        assertFalse(legacy.zipArchive);
        assertTrue(legacy.todoPhotos.isEmpty());

        List<AppBackup.CompareRow> rows = AppBackup.buildComparison(
                new AppBackup.LocalSnapshot(1, 3, 2, 1, 0, 10), legacy);
        AppBackup.CompareRow photoRow = rows.stream()
                .filter(r -> "作业附图".equals(r.item)).findFirst().orElse(null);
        assertTrue(photoRow != null);
        assertEquals("未打包", photoRow.backupText);
        assertTrue(photoRow.note.contains("2 张"));
    }

    @Test
    public void rollbackPreservesOriginalArchiveWhenRenameFails() throws Exception {
        File archive = new File(tmp.getRoot(), "timetable_semesters.json");
        byte[] original = sampleArchive("2026-2027-1", "原始高等数学").toString().getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream fos = new FileOutputStream(archive)) {
            fos.write(original);
        }

        byte[] incoming = sampleArchive("2026-2027-1", "新覆盖课程").toString().getBytes(StandardCharsets.UTF_8);
        ArchiveQuarantine.FileOps failSecondRename = new ArchiveQuarantine.FileOps() {
            @Override
            public boolean rename(File src, File dst) {
                // 模拟把 .tmp 替换成目标文件时失败，其它操作正常（含备份和回滚）
                if (src.getName().endsWith(".tmp") && dst.getName().equals("timetable_semesters.json")) {
                    return false;
                }
                return src.renameTo(dst);
            }

            @Override
            public boolean delete(File file) {
                return !file.exists() || file.delete();
            }
        };

        boolean ok = AppBackup.replaceArchiveSafely(archive, incoming, failSecondRename);
        assertFalse(ok);
        assertTrue(archive.exists());
        String after = new String(ArchiveQuarantine.readAllBytes(archive), StandardCharsets.UTF_8);
        assertTrue("失败后必须完整保住原课表", after.contains("原始高等数学"));
        assertFalse(after.contains("新覆盖课程"));
    }

    @Test
    public void rejectsUnknownKindOrNewerSchemaVersion() {
        assertThrows(JSONException.class, () -> AppBackup.parseAndValidate("{}"));
        assertThrows(JSONException.class, () -> AppBackup.parseAndValidate(
                "{\"kind\":\"lvlv_full_backup\",\"schemaVersion\":99}"));
    }
}
