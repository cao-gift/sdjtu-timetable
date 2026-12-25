package com.ecut.campus.data;

import com.ecut.campus.ScheduleSettings;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 全量本地备份格式（纯 Java，无 Android 依赖）：
 * - 新版打包为 ZIP（lvlv_backup_yyyyMMdd_HHmm.zip），内含 backup.json 与 todo_photos/<文件名>；
 * - 完整兼容旧版纯 JSON（lvlv_backup_yyyyMMdd_HHmm.json）；
 * - 提供恢复前全量校验、带回滚的课表归档替换与「项目｜本机｜备份」三列差异对比。
 * - 严禁包含门户账号密码、Cookie 或会话令牌。
 */
public final class AppBackup {

    public static final int SCHEMA_VERSION = 1;
    public static final String KIND = "lvlv_full_backup";
    public static final String ZIP_ENTRY_JSON = "backup.json";
    public static final String ZIP_PHOTOS_PREFIX = "todo_photos/";
    private static final int MAX_PHOTO_BYTES = 12 * 1024 * 1024;
    private static final int MAX_TOTAL_PHOTO_BYTES = 80 * 1024 * 1024;

    private AppBackup() {}

    /** 已解析的备份包：兼容新版 ZIP（含附图字节）与旧版纯 JSON。 */
    public static final class Bundle {
        public final JSONObject json;
        public final Map<String, byte[]> todoPhotos;
        public final boolean zipArchive;

        public Bundle(JSONObject json, Map<String, byte[]> todoPhotos, boolean zipArchive) {
            this.json = json;
            this.todoPhotos = todoPhotos == null
                    ? Collections.emptyMap()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(todoPhotos));
            this.zipArchive = zipArchive;
        }
    }

    /** 本机当前数据摘要（用于恢复确认弹窗的「本机」列）。 */
    public static final class LocalSnapshot {
        public final int semesters;
        public final int courses;
        public final int todos;
        public final int todoPhotos;
        public final int friends;
        public final int scheduleSections;

        public LocalSnapshot(int semesters, int courses, int todos, int todoPhotos,
                             int friends, int scheduleSections) {
            this.semesters = semesters;
            this.courses = courses;
            this.todos = todos;
            this.todoPhotos = todoPhotos;
            this.friends = friends;
            this.scheduleSections = scheduleSections;
        }
    }

    /** 恢复确认弹窗的三列对比行（项目｜本机｜备份 + 可选风险/缺图说明）。 */
    public static final class CompareRow {
        public final String item;
        public final String localText;
        public final String backupText;
        public final String note;

        public CompareRow(String item, String localText, String backupText, String note) {
            this.item = item;
            this.localText = localText;
            this.backupText = backupText;
            this.note = note == null ? "" : note;
        }
    }

    public static JSONObject build(String appVersion,
                                   String exportedAt,
                                   JSONObject timetableArchive,
                                   JSONObject schedule,
                                   JSONObject prefs,
                                   JSONArray friends,
                                   JSONObject todos,
                                   JSONObject fun) throws JSONException {
        JSONObject root = new JSONObject();
        root.put("kind", KIND);
        root.put("schemaVersion", SCHEMA_VERSION);
        root.put("appVersion", appVersion == null ? "" : appVersion);
        root.put("exportedAt", exportedAt == null ? "" : exportedAt);
        if (timetableArchive != null) root.put("timetableArchive", timetableArchive);
        if (schedule != null) root.put("schedule", schedule);
        if (prefs != null) root.put("prefs", prefs);
        if (friends != null) root.put("friends", friends);
        if (todos != null) root.put("todos", todos);
        if (fun != null) root.put("fun", fun);
        return root;
    }

    /** 校验备份 JSON 合法性；不合法或版本过高时抛出 JSONException。 */
    public static JSONObject parseAndValidate(String json) throws JSONException {
        if (json == null || json.trim().isEmpty()) {
            throw new JSONException("备份文件为空");
        }
        JSONObject root = new JSONObject(json);
        if (!KIND.equals(root.optString("kind"))) {
            throw new JSONException("这不是驴驴课表的全量备份文件");
        }
        int ver = root.optInt("schemaVersion", 0);
        if (ver <= 0) throw new JSONException("备份文件缺少版本号");
        if (ver > SCHEMA_VERSION) {
            throw new JSONException("备份版本 " + ver + " 高于当前支持版本 " + SCHEMA_VERSION + "，请先升级 App");
        }
        // 安全防线：忽略任何意外出现的敏感字段
        root.remove("credentials");
        root.remove("password");
        root.remove("cookies");
        return root;
    }

    /**
     * 恢复前完整校验备份内各个区块是否可正常反序列化；
     * 任一关键结构损坏时抛出 JSONException，确保不会写出一半数据。
     */
    public static void validateBeforeRestore(JSONObject root) throws JSONException {
        if (root == null) throw new JSONException("备份内容为空");
        if (root.has("timetableArchive")) {
            if (root.isNull("timetableArchive")) throw new JSONException("课表归档字段为空或损坏");
            JSONObject arch = root.optJSONObject("timetableArchive");
            if (arch == null) throw new JSONException("课表归档格式损坏");
            validateArchiveObject(arch);
        }
        if (root.has("schedule")) {
            if (root.isNull("schedule")) throw new JSONException("上课时间配置字段为空或损坏");
            JSONObject sched = root.optJSONObject("schedule");
            if (sched == null) throw new JSONException("上课时间配置格式损坏");
            ScheduleSettings parsed = ScheduleSettings.fromJsonStrict(sched);
            if (parsed == null || parsed.sectionCount() <= 0) {
                throw new JSONException("上课时间节次配置无效");
            }
        }
        if (root.has("todos")) {
            if (root.isNull("todos")) throw new JSONException("作业待办字段为空或损坏");
            JSONObject todos = root.optJSONObject("todos");
            if (todos == null) throw new JSONException("作业待办格式损坏");
            if (!todos.has("items") || todos.isNull("items")) {
                throw new JSONException("作业待办缺少有效的 items 列表");
            }
            JSONArray items = todos.optJSONArray("items");
            if (items == null) throw new JSONException("作业待办列表不是数组");
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) {
                    throw new JSONException("第 " + (i + 1) + " 条作业待办格式无效");
                }
                if (item.optString("title", "").trim().isEmpty()) {
                    throw new JSONException("第 " + (i + 1) + " 条作业待办缺少标题，拒绝静默覆盖");
                }
            }
            CourseTodo.fromJson(todos);
        }
        if (root.has("friends") && !root.isNull("friends")) {
            if (root.optJSONArray("friends") == null) throw new JSONException("同学课表列表格式损坏");
        }
    }

    /** 校验完整备份包（除 JSON 结构外，ZIP 备份还会核对全部被引用的作业附图是否真实存在）。 */
    public static void validateBundleBeforeRestore(Bundle bundle) throws JSONException {
        if (bundle == null || bundle.json == null) throw new JSONException("备份内容为空");
        validateBeforeRestore(bundle.json);
        if (bundle.zipArchive && bundle.json.has("todos") && !bundle.json.isNull("todos")) {
            Set<String> refs = referencedPhotoNames(bundle.json.optJSONObject("todos"));
            List<String> missing = new ArrayList<>();
            for (String ref : refs) {
                byte[] data = bundle.todoPhotos.get(ref);
                if (data == null || data.length == 0) missing.add(ref);
            }
            if (!missing.isEmpty()) {
                throw new JSONException("备份压缩包缺少 " + missing.size() + " 张被引用的作业附图（如 " + missing.get(0) + "）");
            }
        }
    }

    /** 校验多学期课表归档对象：每一份学期必须严格可读、学期 ID 唯一且 activeId 有效。 */
    public static void validateArchiveObject(JSONObject arch) throws JSONException {
        if (arch == null) throw new JSONException("课表归档为空");
        if (!arch.has("timetables") || arch.isNull("timetables")) {
            throw new JSONException("课表归档缺少 timetables 列表");
        }
        JSONArray tts = arch.optJSONArray("timetables");
        if (tts == null) throw new JSONException("课表学期列表不是数组");
        Set<String> ids = new LinkedHashSet<>();
        for (int i = 0; i < tts.length(); i++) {
            JSONObject item = tts.optJSONObject(i);
            if (item == null) throw new JSONException("第 " + (i + 1) + " 份学期课表格式无效");
            Timetable parsed = Timetable.fromJsonStrict(item);
            String semId = (parsed.semester != null && parsed.semester.id != null)
                    ? parsed.semester.id.trim() : "";
            if (semId.isEmpty() && tts.length() > 1) {
                throw new JSONException("课表归档第 " + (i + 1) + " 份学期缺少学期 ID");
            }
            if (!semId.isEmpty() && !ids.add(semId)) {
                throw new JSONException("课表归档存在重复的学期 ID：" + semId);
            }
        }
        String active = arch.optString("active", "").trim();
        if (active.isEmpty()) active = arch.optString("activeSemesterId", "").trim();
        if (!active.isEmpty() && tts.length() > 0 && !ids.contains(active)) {
            throw new JSONException("课表归档中找不到活动学期 " + active);
        }
    }

    /** 生成精确到毫秒且不覆盖已有文件的唯一备份文件名。 */
    public static String uniqueBackupFileName(File dir, long nowMs) {
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss_SSS", java.util.Locale.US)
                .format(new java.util.Date(nowMs));
        String base = "lvlv_backup_" + stamp;
        if (dir == null) return base + ".zip";
        File candidate = new File(dir, base + ".zip");
        int seq = 1;
        while (candidate.exists()) {
            candidate = new File(dir, base + "_" + seq + ".zip");
            seq++;
        }
        return candidate.getName();
    }

    /** 提取 todos JSON 中所有合法被引用的作业附图文件名（自动去重并过滤路径穿越字符）。 */
    public static Set<String> referencedPhotoNames(JSONObject todosJson) {
        Set<String> out = new LinkedHashSet<>();
        if (todosJson == null) return out;
        JSONArray items = todosJson.optJSONArray("items");
        if (items == null) return out;
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            JSONArray photos = item.optJSONArray("photos");
            if (photos == null) continue;
            for (int j = 0; j < photos.length(); j++) {
                String name = photos.optString(j, "").trim();
                if (isSafePhotoFilename(name)) {
                    out.add(name);
                }
            }
        }
        return out;
    }

    public static boolean isSafePhotoFilename(String name) {
        return name != null && !name.isEmpty()
                && !name.contains("/") && !name.contains("\\") && !name.contains("..");
    }

    /** 将备份 JSON 与作业附图打包为标准 ZIP 字节流（超限立即报错，不静默丢图）。 */
    public static void writeZipBundle(OutputStream out, JSONObject backupJson,
                                      Map<String, byte[]> photos) throws IOException, JSONException {
        long totalPhotoBytes = 0L;
        if (photos != null) {
            for (Map.Entry<String, byte[]> e : photos.entrySet()) {
                byte[] data = e.getValue();
                if (!isSafePhotoFilename(e.getKey()) || data == null || data.length == 0) continue;
                if (data.length > MAX_PHOTO_BYTES) {
                    throw new IOException("单张作业附图超过 12 MB 上限：" + e.getKey());
                }
                totalPhotoBytes += data.length;
                if (totalPhotoBytes > MAX_TOTAL_PHOTO_BYTES) {
                    throw new IOException("作业附图总体积超过 80 MB 上限，无法打包为完整备份");
                }
            }
        }
        try (ZipOutputStream zos = new ZipOutputStream(out)) {
            zos.putNextEntry(new ZipEntry(ZIP_ENTRY_JSON));
            zos.write(backupJson.toString(2).getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            if (photos != null) {
                for (Map.Entry<String, byte[]> e : photos.entrySet()) {
                    String name = e.getKey();
                    byte[] data = e.getValue();
                    if (!isSafePhotoFilename(name) || data == null || data.length == 0) continue;
                    zos.putNextEntry(new ZipEntry(ZIP_PHOTOS_PREFIX + name));
                    zos.write(data);
                    zos.closeEntry();
                }
            }
            zos.finish();
        }
    }

    /** 检测原始字节流是否 ZIP 归档（PK\x03\x04）。 */
    public static boolean isZipBytes(byte[] raw) {
        return raw != null && raw.length >= 4
                && raw[0] == 'P' && raw[1] == 'K' && raw[2] == 3 && raw[3] == 4;
    }

    /**
     * 读取并校验备份包：自动识别新版 ZIP（含 backup.json + todo_photos/*）与旧版纯 JSON。
     */
    public static Bundle readBundle(byte[] rawBytes) throws IOException, JSONException {
        if (rawBytes == null || rawBytes.length == 0) {
            throw new JSONException("备份文件为空");
        }
        if (!isZipBytes(rawBytes)) {
            String text = new String(rawBytes, StandardCharsets.UTF_8);
            JSONObject json = parseAndValidate(text);
            return new Bundle(json, Collections.emptyMap(), false);
        }

        String jsonText = null;
        Map<String, byte[]> photos = new LinkedHashMap<>();
        int totalPhotoBytes = 0;
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(rawBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if (entry.isDirectory() || name == null) {
                    zis.closeEntry();
                    continue;
                }
                if (ZIP_ENTRY_JSON.equals(name)) {
                    jsonText = new String(readLimited(zis, 16 * 1024 * 1024), StandardCharsets.UTF_8);
                } else if (name.startsWith(ZIP_PHOTOS_PREFIX)) {
                    String fileName = name.substring(ZIP_PHOTOS_PREFIX.length());
                    if (isSafePhotoFilename(fileName)) {
                        byte[] img = readLimited(zis, MAX_PHOTO_BYTES);
                        if (img.length > 0) {
                            if (totalPhotoBytes + img.length > MAX_TOTAL_PHOTO_BYTES) {
                                throw new IOException("备份附图总体积超出 80 MB 限制，已停止读取以免丢图");
                            }
                            photos.put(fileName, img);
                            totalPhotoBytes += img.length;
                        }
                    }
                }
                zis.closeEntry();
            }
        }
        if (jsonText == null) {
            throw new JSONException("备份压缩包中缺少 backup.json");
        }
        JSONObject json = parseAndValidate(jsonText);
        return new Bundle(json, photos, true);
    }

    /**
     * 安全替换课表归档文件：先写入临时文件并备份原文件为 .bak，替换完成后重新读取校验每一份学期；
     * 任一步骤失败自动回滚保留原归档文件，返回 false。
     */
    public static boolean replaceArchiveSafely(File target, byte[] newBytes,
                                               ArchiveQuarantine.FileOps ops) {
        return ArchiveQuarantine.replaceFileSafely(target, newBytes, file -> {
            try {
                byte[] readBack = ArchiveQuarantine.readAllBytes(file);
                JSONObject obj = new JSONObject(new String(readBack, StandardCharsets.UTF_8));
                validateArchiveObject(obj);
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }, ops);
    }

    /** 生成恢复确认弹窗的「项目｜本机｜备份」三列差异列表，只列出备份文件中实际包含的项目。 */
    public static List<CompareRow> buildComparison(LocalSnapshot local, Bundle backup) {
        List<CompareRow> rows = new ArrayList<>();
        if (backup == null || backup.json == null) return rows;
        LocalSnapshot loc = local == null ? new LocalSnapshot(0, 0, 0, 0, 0, 0) : local;
        JSONObject root = backup.json;

        JSONObject arch = root.optJSONObject("timetableArchive");
        if (arch != null) {
            int[] sc = countSemestersAndCourses(arch);
            String locStr = loc.semesters + " 学期 · " + loc.courses + " 门";
            String bakStr = sc[0] + " 学期 · " + sc[1] + " 门";
            String archNote = sc[1] < loc.courses
                    ? ("恢复后将减少 " + (loc.courses - sc[1]) + " 门课程") : "";
            rows.add(new CompareRow("课表", locStr, bakStr, archNote));
        }

        JSONObject todos = root.optJSONObject("todos");
        if (todos != null) {
            JSONArray arr = todos.optJSONArray("items");
            int bakTodos = arr == null ? 0 : arr.length();
            String todoNote = (bakTodos == 0 && loc.todos > 0)
                    ? ("备份待办为空，恢复将清空本机现有的 " + loc.todos + " 条待办")
                    : (bakTodos < loc.todos ? ("恢复后将减少 " + (loc.todos - bakTodos) + " 条待办") : "");
            rows.add(new CompareRow("作业待办", loc.todos + " 条", bakTodos + " 条", todoNote));

            Set<String> refPhotos = referencedPhotoNames(todos);
            int bakPhotos = backup.todoPhotos.size();
            if (!refPhotos.isEmpty() || bakPhotos > 0 || loc.todoPhotos > 0) {
                String bakPhotoStr;
                String note = "";
                if (!backup.zipArchive && !refPhotos.isEmpty()) {
                    bakPhotoStr = "未打包";
                    note = "旧版 JSON 备份不含附图（待办引用了 " + refPhotos.size() + " 张照片），恢复后仅保留作业文字";
                } else if (backup.zipArchive) {
                    int matched = 0;
                    for (String name : refPhotos) {
                        if (backup.todoPhotos.containsKey(name)) matched++;
                    }
                    bakPhotoStr = matched + " 张";
                    if (matched < refPhotos.size()) {
                        note = "其中 " + (refPhotos.size() - matched) + " 张附图在原导出设备中已缺失";
                    }
                } else {
                    bakPhotoStr = "0 张";
                }
                rows.add(new CompareRow("作业附图", loc.todoPhotos + " 张", bakPhotoStr, note));
            }
        }

        JSONArray friends = root.optJSONArray("friends");
        if (friends != null) {
            rows.add(new CompareRow("同学课表", loc.friends + " 位", friends.length() + " 位", ""));
        }

        JSONObject sched = root.optJSONObject("schedule");
        if (sched != null) {
            int bakSecs = 0;
            try {
                bakSecs = ScheduleSettings.fromJson(sched.toString()).sectionCount();
            } catch (Throwable ignored) {}
            rows.add(new CompareRow("上课时间",
                    loc.scheduleSections > 0 ? loc.scheduleSections + " 节" : "默认",
                    bakSecs > 0 ? bakSecs + " 节" : "将覆盖", ""));
        }

        if (root.optJSONObject("prefs") != null) {
            rows.add(new CompareRow("显示与偏好", "当前配置", "将覆盖", ""));
        }

        if (root.optJSONObject("widgetPrefs") != null) {
            rows.add(new CompareRow("小组件外观", "当前样式", "将覆盖", ""));
        }

        if (root.optJSONObject("fun") != null) {
            rows.add(new CompareRow("小工具记录", "当前记录", "将覆盖", ""));
        }
        return rows;
    }

    public static int[] countSemestersAndCourses(JSONObject arch) {
        int semesters = 0, courses = 0;
        if (arch != null) {
            JSONArray tts = arch.optJSONArray("timetables");
            if (tts != null) {
                semesters = tts.length();
                for (int i = 0; i < tts.length(); i++) {
                    JSONObject t = tts.optJSONObject(i);
                    JSONArray cs = t == null ? null : t.optJSONArray("courses");
                    if (cs != null) courses += cs.length();
                }
            }
        }
        return new int[]{semesters, courses};
    }

    /** 生成纯文本恢复前确认摘要（保留兼容）。 */
    public static String summarize(JSONObject root) {
        if (root == null) return "";
        int[] sc = countSemestersAndCourses(root.optJSONObject("timetableArchive"));
        JSONArray friends = root.optJSONArray("friends");
        int friendCount = friends == null ? 0 : friends.length();
        JSONObject todos = root.optJSONObject("todos");
        JSONArray todoArr = todos == null ? null : todos.optJSONArray("items");
        int todoCount = todoArr == null ? 0 : todoArr.length();

        StringBuilder sb = new StringBuilder();
        sb.append("导出版本：v").append(root.optString("appVersion", "?"));
        String at = root.optString("exportedAt", "");
        if (!at.isEmpty()) sb.append("\n导出时间：").append(at);
        sb.append("\n包含内容：");
        sb.append(sc[0]).append(" 个学期（共 ").append(sc[1]).append(" 门课）");
        sb.append("、").append(friendCount).append(" 位同学");
        sb.append("、").append(todoCount).append(" 条作业待办");
        sb.append("，以及上课时间、显示偏好与地点隐藏词组。");
        sb.append("\n\n不会包含门户账号密码；恢复后将覆盖当前本机课表与设置。");
        return sb.toString();
    }

    private static byte[] readLimited(ZipInputStream zis, int maxBytes) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        int total = 0;
        while ((n = zis.read(buf)) > 0) {
            total += n;
            if (total > maxBytes) {
                throw new IOException("备份条目体积超出限制");
            }
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }
}
