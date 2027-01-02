package com.ecut.campus.data;

import com.ecut.campus.ScheduleSettings;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.io.IOException;
import java.io.InputStream;
import java.io.BufferedInputStream;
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
    public static final int MAX_TABLE_BYTES = 8 * 1024 * 1024;
    public static final int MAX_BUNDLE_BYTES = 100 * 1024 * 1024;
    private static final int MAX_JSON_BYTES = 16 * 1024 * 1024;
    public static final int MAX_PHOTO_BYTES = 12 * 1024 * 1024;
    public static final int MAX_TOTAL_PHOTO_BYTES = 80 * 1024 * 1024;

    private AppBackup() {}

    /** 已解析的备份包：兼容新版 ZIP（含附图字节）与旧版纯 JSON。 */
    public static final class Bundle implements AutoCloseable {
        public final JSONObject json;
        public final Map<String, byte[]> todoPhotos;
        public final boolean zipArchive;
        private final Map<String, File> staged;
        private final File directory;

        public Bundle(JSONObject json, Map<String, byte[]> todoPhotos, boolean zipArchive) {
            this(json, todoPhotos, zipArchive, Collections.emptyMap(), null);
        }

        private Bundle(JSONObject json, Map<String, byte[]> bytes, boolean zipArchive,
                       Map<String, File> staged, File directory) {
            this.directory = directory;
            this.staged = Collections.unmodifiableMap(staged);
            this.json = json;
            this.todoPhotos = bytes == null
                    ? Collections.emptyMap()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(bytes));
            this.zipArchive = zipArchive;
        }

        public Set<String> photoNames() {
            return staged.isEmpty() ? todoPhotos.keySet() : staged.keySet();
        }

        public long photoSize(String name) {
            File file = staged.get(name);
            if (file != null) return file.length();
            byte[] bytes = todoPhotos.get(name);
            return bytes == null ? 0 : bytes.length;
        }

        public InputStream openPhoto(String name) throws IOException {
            File file = staged.get(name);
            if (file != null) return new FileInputStream(file);
            byte[] bytes = todoPhotos.get(name);
            if (bytes == null) throw new IOException("作业附图缺失");
            return new ByteArrayInputStream(bytes);
        }

        /** 确认后消费暂存文件。暂存目录及目标都位于应用内部卷。 */
        public void installPhoto(String name, File dst, File scratch) throws IOException {
            long size = photoSize(name);
            if (size <= 0 || size > MAX_PHOTO_BYTES) throw new IOException("作业附图缺失或超限");
            File file = staged.get(name);
            if (file == null) {
                file = new File(scratch, "incoming.part");
                try (InputStream in = openPhoto(name); FileOutputStream out = new FileOutputStream(file)) {
                    if (copyLimited(in, out, (int) size) != size) throw new IOException("作业附图长度异常");
                    out.getFD().sync();
                }
            }
            Files.move(file.toPath(), dst.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            if (!dst.isFile() || dst.length() != size) throw new IOException("作业附图写入不完整");
        }

        @Override public void close() {
            if (directory != null) removeStage(directory);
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
            validateTodos(todos);
        }
        for (String key : new String[]{"fun", "prefs", "widgetPrefs"}) {
            if (root.has(key) && root.optJSONObject(key) == null) throw new JSONException(key + " 配置格式损坏");
        }
        JSONObject prefs = root.optJSONObject("prefs");
        if (prefs != null) {
            requireTypes(prefs, Boolean.class, "showInactiveCourses", "showCourseCode", "fitAllSections",
                    "rainHint", "classRemind", "nextClassNotice", "gradeNotify", "scheduleChangeNotify",
                    "examRemind", "examInTimetable", "updateAutoCheck", "updateWifiBackground");
            requireTypes(prefs, String.class, "hiddenLocationPhrases", "rainCampus", "studyRoomCampusValue",
                    "studyRoomCampusLabel", "studyRoomBuildingValue", "studyRoomBuildingLabel", "shareName");
            requireRange(prefs, "theme", 0, 1);
            requireRange(prefs, "nightMode", 0, 2);
            requireRange(prefs, "gradeNotifyPrivacy", 0, 3);
            requireRange(prefs, "classRemindLead", 5, 60);
            requireRange(prefs, "widgetMask", WidgetLook.MASK_MIN, WidgetLook.MASK_MAX);
            requireRange(prefs, "displayDays", 5, 7);
            if (prefs.optInt("displayDays", 7) == 6) throw new JSONException("课表显示天数无效");
        }
        JSONObject widget = root.optJSONObject("widgetPrefs");
        if (widget != null) {
            requireTypes(widget, Boolean.class, "hasExplicitStyle", "followSystem", "showRoom",
                    "showTeacher", "showCourseCode", "showExams", "showTodos", "hideFinished",
                    "hideSeat", "autoTomorrowEvening");
            requireTypes(widget, String.class, "todoCourseFilter", "toolboxActions", "graduationDate");
            requireRange(widget, "style", 0, WidgetStyle.STYLE_COUNT - 1);
            requireRange(widget, "bgOpacity", WidgetStyle.OPACITY_MIN, WidgetStyle.OPACITY_MAX);
            requireRange(widget, "cornerDp", WidgetStyle.CORNER_MIN, WidgetStyle.CORNER_MAX);
            requireRange(widget, "transparentTextTone", WidgetStyle.TEXT_TONE_AUTO, WidgetStyle.TEXT_TONE_DARK);
            requireRange(widget, "density", WidgetStyle.DENSITY_NORMAL, WidgetStyle.DENSITY_COMPACT);
            requireRange(widget, "smartPriority", WidgetStyle.SMART_PRIO_AUTO, WidgetStyle.SMART_PRIO_TODO);
            requireRange(widget, "freeRoomTarget", WidgetFreeRoom.TARGET_NOW, WidgetFreeRoom.TARGET_EVENING);
        }
        if (widget != null && widget.has("favoriteRooms")) {
            JSONArray rooms = widget.getJSONArray("favoriteRooms");
            for (int i = 0; i < rooms.length(); i++) {
                if (!(rooms.opt(i) instanceof String) || rooms.getString(i).trim().isEmpty())
                    throw new JSONException("收藏教室格式损坏");
            }
        }
        JSONObject fun = root.optJSONObject("fun");
        if (fun != null) {
            requireTypes(fun, Boolean.class, "grade_verdict");
            requireTypes(fun, String.class, "tuition");
        }
        if (fun != null && fun.has("absences")) {
            JSONObject records = fun.optJSONObject("absences");
            if (records == null) throw new JSONException("缺勤记录格式损坏");
            java.util.Iterator<String> keys = records.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if (!key.startsWith("absence_") || !(records.opt(key) instanceof String))
                    throw new JSONException("缺勤记录格式无效");
                // 缺勤表嵌套在字符串中。宽松读取会把损坏的内层记录解释为零次。
                JSONObject book = new JSONObject(records.getString(key));
                for (java.util.Iterator<String> it = book.keys(); it.hasNext();) {
                    String course = it.next();
                    JSONObject counts = book.getJSONObject(course);
                    if (course.trim().isEmpty() || !(counts.has("l") || counts.has("a") || counts.has("c")))
                        throw new JSONException("缺勤记录缺少课程或次数");
                    for (String field : new String[]{"l", "a", "c"})
                        requireRange(counts, field, 0, Integer.MAX_VALUE);
                }
            }
        }
        if (root.has("friends")) {
            JSONArray friends = root.getJSONArray("friends");
            Set<String> ids = new LinkedHashSet<>();
            for (int i = 0; i < friends.length(); i++) {
                JSONObject f = friends.getJSONObject(i);
                String id = f.optString("id", "").trim();
                if (!(f.opt("id") instanceof String) || id.isEmpty() || !ids.add(id)
                        || !(f.opt("name") instanceof String) || f.optString("name").trim().isEmpty()
                        || TimetableShare.decode(f.optString("code", "")) == null)
                    throw new JSONException("第 " + (i + 1) + " 份同学课表损坏或重复");
            }
        }
    }

    private static void requireTypes(JSONObject obj, Class<?> type, String... keys) throws JSONException {
        for (String key : keys) {
            if (obj.has(key) && !type.isInstance(obj.opt(key))) throw new JSONException(key + " 字段类型错误");
        }
    }

    private static void requireRange(JSONObject obj, String key, int min, int max) throws JSONException {
        if (!obj.has(key)) return;
        Object raw = obj.opt(key);
        if (!(raw instanceof Number number) || number.doubleValue() != number.intValue()
                || number.intValue() < min || number.intValue() > max)
            throw new JSONException(key + " 数值无效");
    }

    public static CourseTodo validateTodos(JSONObject todos) throws JSONException {
        JSONArray items = todos.optJSONArray("items");
        if (items == null) throw new JSONException("作业待办列表缺失或不是数组");
        Set<String> ids = new LinkedHashSet<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.getJSONObject(i);
            if (!(item.opt("title") instanceof String) || item.optString("title").trim().isEmpty())
                throw new JSONException("第 " + (i + 1) + " 条作业待办缺少标题");
            String id = item.optString("id", "").trim();
            if (!(item.opt("id") instanceof String) || id.isEmpty() || !ids.add(id))
                throw new JSONException("第 " + (i + 1) + " 条作业待办标识缺失或重复");
            requireTypes(item, Boolean.class, "done", "remindBeforeClass");
            requireTypes(item, String.class, "courseKey", "courseName", "note", "dueDate");
            String due = item.optString("dueDate", "");
            if (!due.isEmpty() && !Dates.valid(due)) throw new JSONException("待办截止日期无效");
            if (item.has("photos")) {
                Set<String> names = new LinkedHashSet<>();
                JSONArray photos = item.getJSONArray("photos");
                for (int k = 0; k < photos.length(); k++) {
                    if (!(photos.opt(k) instanceof String) || !isSafePhotoFilename(photos.getString(k).trim())
                            || !names.add(photos.getString(k).trim()))
                        throw new JSONException("待办附图名称无效");
                }
            }
        }
        return CourseTodo.fromJson(todos);
    }

    /** 校验完整备份包（除 JSON 结构外，ZIP 备份还会核对全部被引用的作业附图是否真实存在）。 */
    public static void validateBundleBeforeRestore(Bundle bundle) throws JSONException {
        if (bundle == null || bundle.json == null) throw new JSONException("备份内容为空");
        validateBeforeRestore(bundle.json);
        if (!bundle.photoNames().isEmpty() && (!bundle.zipArchive || !bundle.json.has("todos")))
            throw new JSONException("备份附图没有对应的待办列表");
        if (bundle.zipArchive && bundle.json.has("todos") && !bundle.json.isNull("todos")) {
            Set<String> refs = referencedPhotoNames(bundle.json.optJSONObject("todos"));
            if (!refs.containsAll(bundle.photoNames())) throw new JSONException("存在未被引用的作业附图");
            List<String> missing = new ArrayList<>();
            long total = 0;
            for (String ref : refs) {
                long size = bundle.photoSize(ref);
                if (size == 0) missing.add(ref);
                total += size;
                if (size > MAX_PHOTO_BYTES || total > MAX_TOTAL_PHOTO_BYTES)
                    throw new JSONException("作业附图体积超限");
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
            if (semId.isEmpty() && tts.length() == 1) {
                // 无编号的单表仅在没有指定活动学期时可迁移。不能用悬空标记臆造学期。
                if (!arch.optString("activeSemesterId", "").trim().isEmpty()
                        || !arch.optString("active", "").trim().isEmpty())
                    throw new JSONException("课表归档中找不到活动学期");
                semId = "custom_legacy";
            }
            if (semId.isEmpty() && tts.length() > 1) {
                throw new JSONException("课表归档第 " + (i + 1) + " 份学期缺少学期 ID");
            }
            JSONObject semester = item.optJSONObject("semester");
            if (semester == null) item.put("semester", semester = new JSONObject());
            semester.put("id", semId);
            if (!semId.isEmpty() && !ids.add(semId)) {
                throw new JSONException("课表归档存在重复的学期 ID：" + semId);
            }
        }
        String active = arch.optString("activeSemesterId", "").trim();
        String legacy = arch.optString("active", "").trim();
        if (!active.isEmpty() && !legacy.isEmpty() && !active.equals(legacy))
            throw new JSONException("课表归档的活动学期标记冲突");
        if (active.isEmpty()) active = legacy;
        if (active.isEmpty() && ids.size() == 1) active = ids.iterator().next();
        if (tts.length() > 0 ? !ids.contains(active) : !active.isEmpty())
            throw new JSONException("课表归档中找不到活动学期 " + active);
        arch.put("activeSemesterId", active);
        arch.remove("active");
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
        return name != null && !name.trim().isEmpty() && !name.equals(".") && name.indexOf(0) < 0
                && !name.contains("/") && !name.contains("\\") && !name.contains("..");
    }

    /** 将备份 JSON 与作业附图打包为标准 ZIP 字节流（超限立即报错，不静默丢图）。 */
    public static void writeZipBundle(OutputStream out, JSONObject backupJson,
                                      Map<String, byte[]> photos) throws IOException, JSONException {
        writeZip(out, new Bundle(backupJson, photos, true));
    }

    /** 应用导出路径只持有文件引用，不把整个相册复制进堆。 */
    public static void writeZipFiles(OutputStream out, JSONObject json, Map<String, File> photos)
            throws IOException, JSONException {
        writeZip(out, new Bundle(json, null, true, photos, null));
    }

    private static void writeZip(OutputStream out, Bundle bundle) throws IOException, JSONException {
        try (ZipOutputStream zos = new ZipOutputStream(out)) {
            zos.putNextEntry(new ZipEntry(ZIP_ENTRY_JSON));
            byte[] json = bundle.json.toString().getBytes(StandardCharsets.UTF_8);
            if (json.length > MAX_JSON_BYTES) throw new IOException("备份清单超过 16 MB");
            zos.write(json);
            zos.closeEntry();
            int remaining = MAX_TOTAL_PHOTO_BYTES;
            for (String name : bundle.photoNames()) {
                if (!isSafePhotoFilename(name)) throw new IOException("作业附图文件名无效");
                long expected = bundle.photoSize(name);
                if (expected <= 0) throw new IOException("作业附图为空");
                if (expected > MAX_PHOTO_BYTES) throw new IOException("单张作业附图超过 12 MB");
                if (expected > remaining) throw new IOException("作业附图合计超过 80 MB");
                zos.putNextEntry(new ZipEntry(ZIP_PHOTOS_PREFIX + name));
                try (InputStream in = bundle.openPhoto(name)) {
                    int count = copyLimited(in, zos, (int) expected);
                    if (count != expected) throw new IOException("作业附图在导出时发生变化");
                    remaining -= count;
                }
                zos.closeEntry();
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
        return readStream(new ByteArrayInputStream(rawBytes));
    }

    // 直接从内容提供程序流式读取，外层限额也覆盖长度未知的来源。
    public static Bundle readStream(InputStream source) throws IOException, JSONException {
        return readStream(source, null);
    }

    /** 大附件流式落到本次独占目录。调用者在预览取消或恢复结束后关闭 Bundle。 */
    public static Bundle readStaged(InputStream source, File parent) throws IOException, JSONException {
        File dir = Files.createTempDirectory(parent.toPath(), "backup-stage-").toFile();
        boolean success = false;
        try {
            Bundle bundle = readStream(source, dir);
            success = bundle.directory != null;
            return bundle;
        } finally {
            if (!success) removeStage(dir);
        }
    }

    private static void removeStage(File dir) {
        File[] files = dir.listFiles();
        if (files != null) for (File file : files) file.delete();
        dir.delete();
    }

    public static Runnable interruptedStageCleanup(File parent) {
        File[] dirs = parent.listFiles(f -> f.isDirectory() && f.getName().startsWith("backup-stage-"));
        return () -> {
            if (dirs != null) for (File dir : dirs) removeStage(dir);
        };
    }

    private static Bundle readStream(InputStream source, File stage) throws IOException, JSONException {
        if (source == null) throw new IOException("无法读取备份");
        BufferedInputStream input = new BufferedInputStream(new java.io.FilterInputStream(source) {
            private int remaining = MAX_BUNDLE_BYTES;
            @Override public int read(byte[] bytes, int off, int len) throws IOException {
                int n = super.read(bytes, off, Math.min(len, remaining + 1));
                if (n > remaining) throw new IOException("备份超过 100 MB");
                if (n > 0) remaining -= n;
                return n;
            }
            @Override public int read() throws IOException {
                int b = super.read();
                if (b >= 0 && --remaining < 0) throw new IOException("备份超过 100 MB");
                return b;
            }
        });
        input.mark(4);
        boolean zip = input.read() == 'P' && input.read() == 'K' && input.read() == 3 && input.read() == 4;
        input.reset();
        if (!zip) {
            String text = new String(readLimited(input, MAX_JSON_BYTES), StandardCharsets.UTF_8);
            return new Bundle(parseAndValidate(text), Collections.emptyMap(), false);
        }
        String jsonText = null;
        Map<String, byte[]> photos = new LinkedHashMap<>();
        Map<String, File> files = new LinkedHashMap<>();
        int totalPhotoBytes = 0;
        try (ZipInputStream zis = new ZipInputStream(input)) {
            ZipEntry entry;
            int entryCount = 0;
            while ((entry = zis.getNextEntry()) != null) {
                if (++entryCount > 8192) throw new IOException("备份条目过多");
                String name = entry.getName();
                if (ZIP_ENTRY_JSON.equals(name) && jsonText == null) {
                    jsonText = new String(readLimited(zis, MAX_JSON_BYTES), StandardCharsets.UTF_8);
                } else if (name.startsWith(ZIP_PHOTOS_PREFIX) && !entry.isDirectory()) {
                    String fileName = name.substring(ZIP_PHOTOS_PREFIX.length());
                    if (!isSafePhotoFilename(fileName) || photos.containsKey(fileName) || files.containsKey(fileName))
                        throw new IOException("备份附图条目无效或重复");
                    int limit = Math.min(MAX_PHOTO_BYTES, MAX_TOTAL_PHOTO_BYTES - totalPhotoBytes);
                    int size;
                    if (stage == null) {
                        byte[] img = readLimited(zis, limit);
                        photos.put(fileName, img);
                        size = img.length;
                    } else {
                        File file = new File(stage, Integer.toString(entryCount));
                        try (FileOutputStream out = new FileOutputStream(file)) {
                            size = copyLimited(zis, out, limit);
                            out.getFD().sync();
                        }
                        files.put(fileName, file);
                    }
                    if (size == 0) throw new IOException("备份附图为空");
                    totalPhotoBytes += size;
                } else if (!entry.isDirectory() || !ZIP_PHOTOS_PREFIX.equals(name)) {
                    throw new IOException("备份包含未知或重复条目");
                } else {
                    readLimited(zis, 0);
                }
                zis.closeEntry();
            }
            byte[] tail = new byte[8192];
            while (input.read(tail) != -1) { /* 目录和尾部也计入输入上限 */ }
        }
        if (jsonText == null) {
            throw new JSONException("备份压缩包中缺少 backup.json");
        }
        JSONObject json = parseAndValidate(jsonText);
        return new Bundle(json, photos, true, files, stage);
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
            int bakPhotos = backup.photoNames().size();
            if (!refPhotos.isEmpty() || bakPhotos > 0 || loc.todoPhotos > 0) {
                String bakPhotoStr;
                String note = "";
                if (!backup.zipArchive && !refPhotos.isEmpty()) {
                    bakPhotoStr = "未打包";
                    note = "旧版 JSON 备份不含附图（待办引用了 " + refPhotos.size() + " 张照片），仅保留本机已有的同名附图和作业文字";
                } else if (backup.zipArchive) {
                    int matched = 0;
                    for (String name : refPhotos) {
                        if (backup.photoNames().contains(name)) matched++;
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

    public static byte[] readLimited(InputStream zis, int maxBytes) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        copyLimited(zis, bos, maxBytes);
        return bos.toByteArray();
    }

    private static int copyLimited(InputStream zis, OutputStream bos, int maxBytes) throws IOException {
        byte[] buf = new byte[8192];
        int n;
        int total = 0;
        while ((n = zis.read(buf, 0, Math.min(buf.length, maxBytes - total + 1))) > 0) {
            total += n;
            if (total > maxBytes) {
                throw new IOException("文件或备份条目体积超出限制");
            }
            bos.write(buf, 0, n);
        }
        return total;
    }
}
