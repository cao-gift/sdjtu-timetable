package com.ecut.campus.data;

import android.content.Context;
import android.util.Log;

import com.ecut.campus.DiagLog;
import com.ecut.campus.Prefs;
import com.ecut.campus.WeekMath;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 多学期课表归档：filesDir/timetable_semesters.json。
 *
 * 结构：
 *   { schemaVersion, activeSemesterId, timetables: [Timetable...] }
 *
 * 这个文件是开学日期/总周数/多学期课表的唯一可写主源。
 * timetable.json 是由这里刷新的当前学期只读镜像，Prefs 是兼容缓存。
 */
public final class SemesterArchive {

    public static final int SCHEMA_VERSION = 1;
    private static final String TAG = "SemesterArchive";
    private static final String FILE_NAME = "timetable_semesters.json";
    private static final String TMP_NAME = "timetable_semesters.json.tmp";
    private static final String BAK_NAME = "timetable_semesters.json.bak";
    private static final String QUARANTINE_REL_DIR = "diag/archive_quarantine";
    private static final String KEY_ACTIVE = "activeSemesterId";
    private static final String SDJTU_START_CHECKED = "sdjtuFall2026StartChecked";
    /** 课表归档主源与只读镜像共用读写互斥锁，杜绝并发读写/自愈竞态。 */
    static final Object IO_LOCK = new Object();

    /** 供全量备份/恢复在同一个归档互斥锁下安全读写主源与镜像，避免与后台同步或小组件并发竞态。 */
    public static <T> T withArchiveLock(java.util.concurrent.Callable<T> action) throws Exception {
        synchronized (IO_LOCK) {
            return action.call();
        }
    }

    private SemesterArchive() {}

    /** 损坏学期原始内容隔离目录（位于私有 diag 目录下，供诊断日志统计与手动排查恢复）。 */
    public static File quarantineDir(Context ctx) {
        return new File(ctx.getApplicationContext().getFilesDir(), QUARANTINE_REL_DIR);
    }

    /** 尝试解析一条归档学期；失败时将原始 JSON 另存到隔离目录并记入诊断日志，同时可选保留原始条目避免下次写回时永久丢失。 */
    private static Timetable parseEntryOrQuarantine(Context ctx, String op, int index,
                                                    JSONObject rawObj, List<JSONObject> preserveBroken) {
        if (rawObj == null) return null;
        try {
            return Timetable.fromJsonStrict(rawObj);
        } catch (JSONException e) {
            if (preserveBroken != null) preserveBroken.add(rawObj);
            File saved = ArchiveQuarantine.quarantineRaw(
                    quarantineDir(ctx), "entry_" + op, rawObj.toString(), System.currentTimeMillis());
            String msg = op + " 解析第 " + index + " 份学期课表失败: " + e.getMessage()
                    + (saved != null ? "（已另存至 " + saved.getName() + "）" : "（另存失败）");
            Log.w(TAG, msg, e);
            DiagLog.log(ctx, "archive", msg);
            return null;
        }
    }

    private static void recordMutationError(Context ctx, String op, Throwable e) {
        String msg = op + " 写入/序列化异常: " + (e == null ? "unknown" : e.getMessage());
        Log.e(TAG, msg, e);
        DiagLog.error(ctx, "archive", msg, e);
    }

    // ---------- 归档条目 ----------

    public static final class Entry {
        public String id = "";
        public String name = "";
        public String startDate = "";
        public int totalWeeks = 20;
        public boolean custom;
        public int courseCount;
        public int sortOrder = 0;

        public String displayName() {
            return (name == null || name.isEmpty()) ? id : name;
        }
    }

    // ---------- 读取 ----------

    public static List<Entry> listSemesters(Context ctx) {
        synchronized (IO_LOCK) {
        List<Entry> out = new ArrayList<>();
        JSONObject root = readRoot(ctx);
        JSONArray arr = root.optJSONArray("timetables");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Timetable t = parseEntryOrQuarantine(ctx, "listSemesters", i, o, null);
            if (t == null) continue;
            Entry e = new Entry();
            e.id = t.semester.id;
            e.name = t.semester.name;
            e.startDate = t.semester.startDate;
            e.totalWeeks = t.semester.totalWeeks;
            e.custom = t.semester.id.startsWith("custom_");
            e.courseCount = t.courses.size();
            e.sortOrder = t.semester.sortOrder;
            out.add(e);
        }
        sortEntries(out);
        return out;
        }
    }

    /**
     * 显示顺序：用户拖过序（sortOrder>0）按序在前；未排过序的学期（0）
     * 视为最大排最后，同序时按 id 倒序；全为 0（老数据）退回默认倒序。
     */
    static void sortEntries(List<Entry> list) {
        boolean anyOrder = false;
        for (Entry e : list) if (e.sortOrder != 0) { anyOrder = true; break; }
        if (anyOrder) {
            list.sort((a, b) -> {
                int sa = a.sortOrder == 0 ? Integer.MAX_VALUE : a.sortOrder;
                int sb = b.sortOrder == 0 ? Integer.MAX_VALUE : b.sortOrder;
                if (sa != sb) return Integer.compare(sa, sb);
                return b.id.compareTo(a.id);
            });
        } else {
            sortSemesters(list);
        }
    }

    /** 持久化用户拖动后的学期顺序（按传入顺序写 sortOrder，其余字段不动）。 */
    public static void reorderSave(Context ctx, List<String> orderedIds) {
        if (orderedIds == null || orderedIds.isEmpty()) return;
        synchronized (IO_LOCK) {
        JSONObject root = readRoot(ctx);
        JSONArray arr = root.optJSONArray("timetables");
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null || o.optJSONObject("semester") == null) continue;
            Timetable t = parseEntryOrQuarantine(ctx, "reorderSave", i, o, null);
            if (t == null) continue;
            int idx = orderedIds.indexOf(t.semester.id);
            if (idx >= 0) {
                t.semester.sortOrder = idx + 1;
                try {
                    arr.put(i, t.toJson());
                } catch (JSONException e) {
                    recordMutationError(ctx, "reorderSave", e);
                }
            }
        }
        writeRoot(ctx, root);
        }
    }

    /** 单次加锁读取当前激活学期（仅在归档尚未建立时才迁移旧镜像），替代原先 4 次重复读盘。 */
    static Timetable loadActive(Context ctx) {
        synchronized (IO_LOCK) {
            File archiveFile = new File(ctx.getFilesDir(), FILE_NAME);
            File archiveBak = new File(ctx.getFilesDir(), BAK_NAME);
            if (!archiveFile.exists() && !archiveBak.exists()) {
                Timetable mirror = TimetableStore.readActiveMirror(ctx);
                if (mirror != null) {
                    importLegacyMirror(ctx, mirror);
                }
            }
            JSONObject root = readRoot(ctx);
            String activeId = root.optString(KEY_ACTIVE, "");
            if (!activeId.isEmpty()) {
                JSONArray arr = root.optJSONArray("timetables");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o == null) continue;
                        JSONObject sem = o.optJSONObject("semester");
                        if (sem == null || !activeId.equals(sem.optString("id", ""))) continue;
                        Timetable t = parseEntryOrQuarantine(ctx, "loadActive", i, o, null);
                        if (t != null) return t;
                    }
                }
            }
            return null;
        }
    }

    public static Timetable loadSemester(Context ctx, String semesterId) {
        synchronized (IO_LOCK) {
        JSONObject root = readRoot(ctx);
        JSONArray arr = root.optJSONArray("timetables");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                JSONObject sem = o.optJSONObject("semester");
                if (sem != null && semesterId != null && !semesterId.equals(sem.optString("id", ""))) continue;
                Timetable t = parseEntryOrQuarantine(ctx, "loadSemester", i, o, null);
                if (t != null && t.semester.id.equals(semesterId)) return t;
            }
        }
        return null;
        }
    }

    /** 日历会替换旧日程，不能把缺字段或损坏的归档当成空课表。 */
    public static Timetable loadForCalendar(Context ctx, String semesterId) {
        synchronized (IO_LOCK) {
            JSONObject root = readRoot(ctx);
            String id = semesterId.isEmpty() ? root.optString(KEY_ACTIVE, "") : semesterId;
            JSONArray tables = root.optJSONArray("timetables");
            if (id.isEmpty() || tables == null) return null;
            for (int i = 0; i < tables.length(); i++) {
                JSONObject raw = tables.optJSONObject(i);
                JSONObject term = raw == null ? null : raw.optJSONObject("semester");
                if (term == null || !id.equals(term.optString("id"))) continue;
                try {
                    return Timetable.fromJsonStrict(raw);
                } catch (JSONException broken) {
                    return null;
                }
            }
            return null;
        }
    }

    public static String activeSemesterId(Context ctx) {
        synchronized (IO_LOCK) {
            return readRoot(ctx).optString(KEY_ACTIVE, "");
        }
    }

    public static boolean contains(Context ctx, String semesterId) {
        return loadSemester(ctx, semesterId) != null;
    }

    /** 只读检查归档与旧镜像里的教务课程来源，不触发任何写盘或迁移。 */
    public static int inspectJwglxtOrigin(Context ctx) {
        synchronized (IO_LOCK) {
        int flags = SemesterMetaPolicy.ORIGIN_NONE;
        JSONObject root = readRoot(ctx);
        JSONArray arr = root.optJSONArray("timetables");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Timetable t = parseEntryOrQuarantine(ctx, "inspectOrigin", i, o, null);
                if (t != null) flags |= SemesterMetaPolicy.inspectJwglxtOrigin(t);
            }
        }
        Timetable mirror = TimetableStore.readActiveMirror(ctx);
        if (mirror != null) flags |= SemesterMetaPolicy.inspectJwglxtOrigin(mirror);
        return flags;
        }
    }

    // ---------- 写入 ----------

    /**
     * 写入/更新一个学期。makeActive=true 时同时切换 active 指针。
     * makeActive=false 只更新归档已有学期；空归档由 saveCurrentSemester 初始化。
     */
    public static boolean saveSemester(Context ctx, Timetable t, boolean makeActive) {
        if (t == null) return false;
        if (t.semester.id == null || t.semester.id.isEmpty()) {
            Log.w(TAG, "semester.id 为空，跳过归档");
            return false;
        }
        synchronized (IO_LOCK) {
        JSONObject root = readRoot(ctx);
        JSONArray arr = root.optJSONArray("timetables");
        if (arr == null) arr = new JSONArray();
        if (!makeActive && arr.length() == 0) {
            Log.w(TAG, "空归档没有当前学期，拒绝静默写入历史数据");
            return false;
        }

        // 除目标学期外保留原条目和顺序，避免重写未知字段或把损坏记录归一化为空表。
        int targetIndex = -1;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject entry = arr.optJSONObject(i);
            JSONObject semester = entry == null ? null : entry.optJSONObject("semester");
            if (semester == null || !t.semester.id.equals(semester.optString("id"))) continue;
            if (targetIndex >= 0 || parseEntryOrQuarantine(ctx, "saveSemester", i, entry, null) == null)
                return false;
            targetIndex = i;
        }
        boolean replaced = targetIndex >= 0;
        if (!Prefs.preserveLegacySemesterDates(ctx) && SemesterMetaPolicy.isSdjtuFall2026(t)) {
            SemesterMetaPolicy.repairSdjtuStartDate(t.semester, false);
            // 新建学期不会包含旧版写入的日期，之后的明确设置无需再迁移。
            if (!replaced) {
                try { root.put(SDJTU_START_CHECKED, true); } catch (JSONException e) {
                    recordMutationError(ctx, "saveSemester.flag", e);
                    return false;
                }
            }
        }
        try {
            JSONObject item = t.toJson();
            Timetable.fromJsonStrict(item);
            if (replaced) arr.put(targetIndex, item);
            else arr.put(item);
            root.put("timetables", arr);
            if (makeActive) {
                root.put(KEY_ACTIVE, t.semester.id);
            }
        } catch (JSONException e) {
            Log.e(TAG, "归档序列化失败", e);
            return false;
        }
        boolean saved = writeRoot(ctx, root);
        if (!saved) return false;
        if (root.optString(KEY_ACTIVE, "").equals(t.semester.id)) {
            syncActiveMirrors(ctx, t);
        }
        return true;
        }
    }

    /**
     * 保存当前学期。首次安装且归档为空时，用这份课表初始化主源；
     * 历史学期同步仍必须调用 saveSemester(..., false)，不能抢占 active。
     */
    public static boolean saveCurrentSemester(Context ctx, Timetable t) {
        if (t == null) return false;
        if (t.semester.id == null || t.semester.id.isEmpty()) {
            Log.w(TAG, "semester.id 为空，跳过归档");
            return false;
        }
        synchronized (IO_LOCK) {
            JSONObject root = readRoot(ctx);
            JSONArray arr = root.optJSONArray("timetables");
            String activeId = root.optString(KEY_ACTIVE, "");
            boolean hasValidActive = arr != null && contains(arr, activeId);
            if (!hasValidActive) return saveSemester(ctx, t, true);
            if (activeId.equals(t.semester.id)) return saveSemester(ctx, t, true);
            Log.w(TAG, "保存对象不是当前学期，拒绝覆盖当前镜像");
            return false;
        }
    }

    public static void setActiveSemester(Context ctx, String semesterId) {
        synchronized (IO_LOCK) {
            JSONObject root = readRoot(ctx);
            try {
                root.put(KEY_ACTIVE, semesterId == null ? "" : semesterId);
            } catch (JSONException e) {
                recordMutationError(ctx, "setActiveSemester", e);
                return;
            }
            writeRoot(ctx, root);
        }
    }

    /** 新建一个空的自定义学期并设为当前。 */
    public static Timetable createCustomSemester(Context ctx, String name) {
        synchronized (IO_LOCK) {
            Timetable t = new Timetable();
            t.semester.id = "custom_" + System.currentTimeMillis();
            t.semester.name = (name == null || name.trim().isEmpty())
                    ? "自定义学期" : name.trim();
            t.semester.startDate = todayDate();
            t.semester.totalWeeks = SemesterMetaPolicy.DEFAULT_WEEKS;
            t.semester.startDateTouched = true;
            saveSemester(ctx, t, true);
            return t;
        }
    }

    public static boolean deleteSemester(Context ctx, String semesterId) {
        synchronized (IO_LOCK) {
        JSONObject root = readRoot(ctx);
        JSONArray arr = root.optJSONArray("timetables");
        if (arr == null) return false;
        JSONArray out = new JSONArray();
        boolean removed = false;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Timetable t = parseEntryOrQuarantine(ctx, "deleteSemester", i, o, null);
            if (t == null) {
                out.put(o);
                continue;
            }
            if (t.semester.id.equals(semesterId)) { removed = true; continue; }
            out.put(o);
        }
        if (!removed) return false;
        boolean activeChanged = semesterId != null && semesterId.equals(root.optString(KEY_ACTIVE, ""));
        String fallback = "";
        try {
            root.put("timetables", out);
            if (activeChanged) {
                for (int i = 0; i < out.length() && fallback.isEmpty(); i++) {
                    Timetable next = parseEntryOrQuarantine(ctx, "deleteFallback", i, out.optJSONObject(i), null);
                    if (next != null) fallback = next.semester.id;
                }
                if (out.length() > 0 && fallback.isEmpty()) return false;
                root.put(KEY_ACTIVE, fallback);
            }
        } catch (JSONException e) {
            Log.e(TAG, "删除学期序列化失败", e);
            return false;
        }
        if (!writeRoot(ctx, root)) return false;
        // 同步清理或刷新只读镜像，防止删除最后一学期后陈旧 timetable.json 在下次加载时把已删课表“复活”。
        if (out.length() == 0) {
            clearActiveMirrors(ctx);
        } else if (activeChanged && !fallback.isEmpty()) {
            syncActiveMirror(ctx, fallback);
        }
        return true;
        }
    }

    /** 清空只读镜像与学期元数据缓存（用于归档为空或恢复空归档时）。 */
    public static void clearActiveMirrors(Context ctx) {
        synchronized (IO_LOCK) {
            TimetableStore.clearMirrorOnly(ctx);
            Prefs.setSemesterStartDate(ctx, "");
            Prefs.setCurrentWeek(ctx, 1);
        }
    }

    /**
     * 用户显式保存「开学日期 + 总周数」。
     * 只能由设置页调用；读取界面不得调用，否则镜像值会反写主源。
     */
    public static boolean updateActiveSemesterMeta(
            Context ctx, String startDate, int totalWeeks) {
        synchronized (IO_LOCK) {
            String activeId = activeSemesterId(ctx);
            if (activeId == null || activeId.isEmpty()) return false;
            Timetable t = loadSemester(ctx, activeId);
            if (t == null) return false;
            String normalized = WeekMath.normalizeToMonday(startDate);
            if (normalized.isEmpty()) return false;
            t.semester.startDate = normalized;
            t.semester.totalWeeks = SemesterMetaPolicy.clampWeeks(totalWeeks);
            t.semester.startDateTouched = true;
            return saveSemester(ctx, t, true);
        }
    }

    /**
     * 主源写入后镜像刷新失败时，从主源再刷新一次；
     * 返回最终镜像是否与主源一致。
     */
    public static boolean ensureActiveMirror(Context ctx) {
        synchronized (IO_LOCK) {
            String activeId = activeSemesterId(ctx);
            if (activeId == null || activeId.isEmpty()) return false;
            Timetable t = loadSemester(ctx, activeId);
            if (t == null) return false;
            if (!syncActiveMirrors(ctx, t)) return false;
            Timetable mirror = TimetableStore.readActiveMirror(ctx);
            if (mirror == null || !activeId.equals(mirror.semester.id)) return false;
            String expectedStart = SemesterMetaPolicy.resolveStartDate(t.semester.startDate);
            int expectedWeeks = SemesterMetaPolicy.resolveTotalWeeks(t.semester.totalWeeks);
            return expectedStart.equals(SemesterMetaPolicy.resolveStartDate(
                            mirror.semester.startDate))
                    && expectedWeeks == SemesterMetaPolicy.resolveTotalWeeks(
                            mirror.semester.totalWeeks)
                    && expectedStart.equals(Prefs.semesterStartDate(ctx))
                    && expectedWeeks == Prefs.storedTotalWeeks(ctx);
        }
    }

    /**
     * 清理历史污染：未手动设置日期的教务学期 startDate 全部清空，
     * 让各学期回到「未设置 → 显示第 1 周」的状态，等用户按需设置。
     */
    public static void clearUnsetStartDates(Context ctx) {
        synchronized (IO_LOCK) {
        JSONObject root = readRoot(ctx);
        JSONArray arr = root.optJSONArray("timetables");
        if (arr == null) return;
        String activeId = root.optString(KEY_ACTIVE, "");
        boolean changed = false;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject sem = arr.optJSONObject(i) == null
                    ? null : arr.optJSONObject(i).optJSONObject("semester");
            if (sem == null) continue;
            String id = sem.optString("id", "");
            String start = sem.optString("startDate", "");
            boolean touched = sem.has("startDateTouched");
            // 活动学期的日期是用户在设置页设置的，即使没有标记也保留
            boolean isActive = id.equals(activeId);
            if (!touched && !isActive && !id.startsWith("custom_") && !start.isEmpty()) {
                sem.remove("startDate");
                try {
                    sem.put("startDateTouched", false);
                } catch (JSONException e) {
                    recordMutationError(ctx, "clearUnsetStartDates", e);
                }
                changed = true;
            }
        }
        if (changed) writeRoot(ctx, root);
        }
    }

    /** 修复旧交院课表中跨校写入的第一周；标记与日期同一次写入，允许用户以后再改。 */
    public static boolean migrateSdjtuStartDate(Context ctx) {
        if (Prefs.preserveLegacySemesterDates(ctx)) return true;
        synchronized (IO_LOCK) {
        JSONObject root = readRoot(ctx);
        if (root.optBoolean(SDJTU_START_CHECKED, false)) return true;
        JSONArray entries = root.optJSONArray("timetables");
        if (entries == null || entries.length() == 0) {
            Timetable mirror = TimetableStore.readActiveMirror(ctx);
            if (!SemesterMetaPolicy.isSdjtuFall2026(mirror)) return true;
            if (!saveSemesterAsSource(ctx, mirror)) return false;
            root = readRoot(ctx);
            entries = root.optJSONArray("timetables");
        }
        boolean oldMigrationRan = ctx.getSharedPreferences("semester_archive_meta", Context.MODE_PRIVATE)
                .getBoolean("pollution_fixed_v2", false);
        for (int i = 0; entries != null && i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry == null) continue;
            try {
                Timetable t = Timetable.fromJsonStrict(entry);
                if (!SemesterMetaPolicy.isSdjtuFall2026(t)) continue;
                boolean changed = SemesterMetaPolicy.repairSdjtuStartDate(t.semester, oldMigrationRan);
                if (changed) {
                    JSONObject semester = entry.getJSONObject("semester");
                    semester.put("startDate", t.semester.startDate);
                    semester.put("startDateTouched", t.semester.startDateTouched);
                }
                root.put(SDJTU_START_CHECKED, true);
                if (!writeRoot(ctx, root)) return false;
                if (changed && t.semester.id.equals(root.optString(KEY_ACTIVE, ""))) {
                    syncActiveMirrors(ctx, t);
                }
                return true;
            } catch (JSONException e) {
                Log.w(TAG, "迁移交院教学周失败", e);
                return false;
            }
        }
        return true;
        }
    }

    /**
     * 以归档为唯一事实来源刷新镜像和 Prefs 兼容缓存。
     * 此方法只读主源、只写镜像，绝不反向写归档。
     */
    public static void reconcileActiveMeta(Context ctx) {
        synchronized (IO_LOCK) {
            String activeId = activeSemesterId(ctx);
            if (activeId == null || activeId.isEmpty()) return;
            Timetable t = loadSemester(ctx, activeId);
            if (t == null) return;
            Prefs.setCurrentWeek(ctx, t.semester.startDate == null || t.semester.startDate.isEmpty()
                    ? 1 : WeekMath.currentWeek(t.semester.startDate,
                            WeekMath.openWeekSpan(t.semester.startDate)));
            syncActiveMirrors(ctx, t);
        }
    }

    public static void clear(Context ctx) {
        synchronized (IO_LOCK) {
            new File(ctx.getFilesDir(), FILE_NAME).delete();
            new File(ctx.getFilesDir(), TMP_NAME).delete();
            new File(ctx.getFilesDir(), BAK_NAME).delete();
            ArchiveQuarantine.clearQuarantineDir(quarantineDir(ctx));
        }
    }

    // ---------- timetable.json 镜像同步 ----------

    /** 活动学期发生变化时，把归档中该学期写回 timetable.json 与 Prefs 镜像。 */
    public static void syncActiveMirror(Context ctx, String semesterId) {
        synchronized (IO_LOCK) {
            Timetable t = loadSemester(ctx, semesterId);
            if (t != null) syncActiveMirrors(ctx, t);
        }
    }

    /** 主源 → 只读镜像。除这里和 TimetableStore 内部外，不应有其他写入路径。 */
    private static boolean syncActiveMirrors(Context ctx, Timetable t) {
        boolean saved = TimetableStore.writeMirrorFromArchive(ctx, t);
        String start = SemesterMetaPolicy.resolveStartDate(t.semester.startDate);
        if (!start.equals(Prefs.semesterStartDate(ctx)) && !WeekMath.normalizeToMonday(start).isEmpty()) {
            Prefs.setCurrentWeek(ctx, WeekMath.currentWeek(start, WeekMath.openWeekSpan(start)));
        }
        Prefs.setSemesterStartDate(ctx, start);
        Prefs.setTotalWeeks(ctx, SemesterMetaPolicy.resolveTotalWeeks(t.semester.totalWeeks));
        return saved;
    }

    /**
     * 首次升级到多学期主源时，把旧 timetable.json 的课程与元数据并入归档。
     * 只补缺失字段，不覆盖归档已有的日期/周数。
     */
    public static void importLegacyMirror(Context ctx, Timetable mirror) {
        if (mirror == null || mirror.semester == null
                || mirror.semester.id == null || mirror.semester.id.isEmpty()) return;
        synchronized (IO_LOCK) {
        JSONObject root = readRoot(ctx);
        JSONArray arr = root.optJSONArray("timetables");
        if (arr == null) arr = new JSONArray();
        Timetable existing = null;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Timetable t = parseEntryOrQuarantine(ctx, "importLegacyMirror", i, o, null);
            if (t != null && mirror.semester.id.equals(t.semester.id)) {
                existing = t;
                break;
            }
        }
        if (existing == null) {
            // 老用户首次启动：镜像就是当前学期，直接建主源条目。
            if (arr.length() == 0) {
                saveSemesterAsSource(ctx, mirror);
            } else {
                // 归档已有其他学期时只追加，不覆盖、不改 active。
                saveSemester(ctx, mirror, false);
            }
            return;
        }
        JSONObject existingJson = null;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            JSONObject sem = o.optJSONObject("semester");
            if (sem != null && mirror.semester.id.equals(sem.optString("id", ""))) {
                existingJson = sem;
                break;
            }
        }
        boolean changed = false;
        if (SemesterMetaPolicy.shouldSeedStartDate(existing.semester.id,
                mirror.semester.id, existing.semester.startDate,
                mirror.semester.startDate)) {
            existing.semester.startDate = mirror.semester.startDate == null
                    ? "" : mirror.semester.startDate;
            existing.semester.startDateTouched = mirror.semester.startDateTouched;
            changed = true;
        }
        boolean archiveHasTotalWeeks = existingJson != null && existingJson.has("totalWeeks");
        if (SemesterMetaPolicy.shouldSeedTotalWeeks(existing.semester.id,
                mirror.semester.id, archiveHasTotalWeeks, mirror.semester.totalWeeks)) {
            existing.semester.totalWeeks = SemesterMetaPolicy.clampWeeks(
                    mirror.semester.totalWeeks);
            changed = true;
        }
        if (existing.courses.isEmpty() && !mirror.courses.isEmpty()) {
            existing.courses.addAll(mirror.courses);
            changed = true;
        }
        if (changed) saveSemester(ctx, existing, false);
        }
    }

    /**
     * 把已知的课程配色映射应用到归档内所有教务学期，保证「同名同色」跨学期。
     */
    public static void propagateColors(Context ctx, Map<String, Integer> knownColors) {
        if (knownColors == null || knownColors.isEmpty()) return;
        synchronized (IO_LOCK) {
        JSONObject root = readRoot(ctx);
        JSONArray arr = root.optJSONArray("timetables");
        if (arr == null) return;
        boolean changed = false;
        JSONArray out = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Timetable t = parseEntryOrQuarantine(ctx, "propagateColors", i, o, null);
            if (t == null) {
                out.put(o);
                continue;
            }
            try {
                CourseColorAssigner.applyKnown(t, knownColors);
                out.put(t.toJson());
                changed = true;
            } catch (JSONException e) {
                recordMutationError(ctx, "propagateColors.serialize", e);
                out.put(o);
            }
        }
        if (changed) {
            try {
                root.put("timetables", out);
            } catch (JSONException e) {
                recordMutationError(ctx, "propagateColors.root", e);
                return;
            }
            writeRoot(ctx, root);
            String activeId = root.optString(KEY_ACTIVE, "");
            if (!activeId.isEmpty()) syncActiveMirror(ctx, activeId);
        }
        }
    }

    /**
     * 跨所有学期统一配色：同名课程同色，不同课程名尽量不同色。
     * 手动课程（custom/import）不参与自动分配。
     */
    public static void unifyColors(Context ctx) {
        synchronized (IO_LOCK) {
        JSONObject root = readRoot(ctx);
        JSONArray arr = root.optJSONArray("timetables");
        if (arr == null) return;

        // 第一遍：每个课程名沿用它现在的颜色（当前学期优先），不按出现顺序重排，
        // 这样每次同步后颜色是稳定的；各学期内部撞色由 applyKnown 里的 dedupe 再拆开。
        Map<String, Integer> knownColors = new LinkedHashMap<>();
        String activeId = root.optString(KEY_ACTIVE, "");
        List<Timetable> all = new ArrayList<>();
        List<JSONObject> preservedBroken = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Timetable t = parseEntryOrQuarantine(ctx, "unifyColors", i, o, preservedBroken);
            if (t != null) all.add(t);
        }
        List<Timetable> order = new ArrayList<>(all);
        for (int i = 0; i < order.size(); i++) {
            if (order.get(i).semester.id.equals(activeId)) { order.add(0, order.remove(i)); break; }
        }
        for (Timetable t : order) {
            for (Timetable.Course c : t.courses) {
                if (!Timetable.SOURCE_JWGLXT.equals(c.source) || c.colorTouched) continue;
                String key = CourseColorAssigner.normalizeName(c.name);
                if (!key.isEmpty()) knownColors.putIfAbsent(key, Math.abs(c.colorIndex) % CourseColorAssigner.PALETTE_SIZE);
            }
        }

        // 第二遍：应用并写回
        boolean changed = false;
        JSONArray out = new JSONArray();
        for (Timetable t : all) {
            CourseColorAssigner.applyKnown(t, knownColors);
            try { out.put(t.toJson()); } catch (JSONException e) {
                recordMutationError(ctx, "unifyColors.serialize", e);
                continue;
            }
            changed = true;
        }
        for (JSONObject broken : preservedBroken) {
            out.put(broken);
        }
        if (changed) {
            try {
                root.put("timetables", out);
            } catch (JSONException e) {
                recordMutationError(ctx, "unifyColors.root", e);
                return;
            }
            writeRoot(ctx, root);
            // 当前学期镜像也要刷新
            activeId = root.optString(KEY_ACTIVE, "");
            if (!activeId.isEmpty()) syncActiveMirror(ctx, activeId);
        }
        }
    }

    // ---------- 读写 ----------

    private static JSONObject readRoot(Context ctx) {
        File f = new File(ctx.getFilesDir(), FILE_NAME);
        boolean recovered = ArchiveQuarantine.recoverInterruptedReplace(f, file -> {
            try {
                byte[] bytes = ArchiveQuarantine.readAllBytes(file);
                JSONObject obj = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
                AppBackup.validateArchiveObject(obj);
                return true;
            } catch (Exception ignored) {
                return false;
            }
        }, ArchiveQuarantine.DEFAULT_OPS);
        if (recovered) {
            DiagLog.log(ctx, "archive", "检测到上次归档替换中断，已从 .bak 自动恢复主归档");
        }
        if (!f.exists()) return new JSONObject();
        String raw = null;
        try (InputStream is = new FileInputStream(f)) {
            raw = readAll(is);
            JSONObject root = new JSONObject(raw);
            if (root.has("active")) {
                if (root.optString(KEY_ACTIVE, "").isEmpty()) root.put(KEY_ACTIVE, root.optString("active", ""));
                root.remove("active");
            }
            return root;
        } catch (Exception e) {
            File saved = ArchiveQuarantine.quarantineRaw(
                    quarantineDir(ctx), "root", raw != null ? raw : "", System.currentTimeMillis());
            String msg = "timetable_semesters.json 读取失败: " + e.getMessage()
                    + (saved != null ? "（原始内容已另存至 " + saved.getName() + "）" : "");
            Log.e(TAG, msg, e);
            DiagLog.error(ctx, "archive", msg, e);
            return new JSONObject();
        }
    }

    /** 只有课表列表为空时，才允许以当前课表初始化主源。 */
    private static boolean saveSemesterAsSource(Context ctx, Timetable t) {
        JSONObject root = readRoot(ctx);
        try {
            root.put(KEY_ACTIVE, t.semester.id);
            root.put("timetables", new JSONArray().put(t.toJson()));
        } catch (JSONException e) {
            Log.e(TAG, "初始化归档主源失败", e);
            return false;
        }
        if (!writeRoot(ctx, root)) return false;
        syncActiveMirrors(ctx, t);
        return true;
    }

    private static boolean contains(JSONArray arr, String semesterId) {
        for (int i = 0; i < arr.length(); i++) {
            JSONObject sem = arr.optJSONObject(i) == null
                    ? null : arr.optJSONObject(i).optJSONObject("semester");
            if (sem != null && semesterId.equals(sem.optString("id", ""))) return true;
        }
        return false;
    }

    private static boolean writeRoot(Context ctx, JSONObject root) {
        File dst = new File(ctx.getFilesDir(), FILE_NAME);
        // 不能把损坏的主源当作新安装的空归档写回。
        if (dst.isFile()) {
            try {
                JSONObject original = new JSONObject(new String(ArchiveQuarantine.readAllBytes(dst), StandardCharsets.UTF_8));
                JSONArray tables = original.getJSONArray("timetables");
                for (int i = 0; i < tables.length(); i++) tables.getJSONObject(i);
            } catch (Exception invalid) {
                recordMutationError(ctx, "writeRoot", invalid);
                return false;
            }
        }
        byte[] payload = root.toString().getBytes(StandardCharsets.UTF_8);
        boolean ok = ArchiveQuarantine.replaceFileSafely(dst, payload, file -> {
            try {
                byte[] readBack = ArchiveQuarantine.readAllBytes(file);
                new JSONObject(new String(readBack, StandardCharsets.UTF_8));
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }, ArchiveQuarantine.DEFAULT_OPS);
        if (!ok) {
            DiagLog.log(ctx, "archive", "writeRoot 安全替换失败，已尝试回滚旧归档");
        }
        return ok;
    }

    private static String readAll(InputStream is) throws Exception {
        try (InputStream in = is; ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toString("UTF-8");
        }
    }

    /** 学期按 id 倒序（新学期在前），id 无法排序时按名称。 */
    private static void sortSemesters(List<Entry> list) {
        list.sort((a, b) -> {
            if (a.custom != b.custom) return a.custom ? 1 : -1;
            return b.id.compareTo(a.id);
        });
    }

    private static String todayDate() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }
}
