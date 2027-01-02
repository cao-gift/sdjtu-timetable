package com.ecut.campus.data;

import android.content.Context;
import android.util.Log;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 课表本地存储。
 *
 * {@code filesDir/timetable_semesters.json} 是多学期主源；
 * {@code filesDir/timetable.json} 只是当前学期镜像，供旧调用方读取。
 * save() 先写主源，成功后才刷新镜像，镜像不会反向覆盖主源。
 *
 * 同步合并规则（见 docs/DATA-SCHEMA.md）：
 *   - 教务有、本地无 → 新增
     *   - 教务有、本地有 → 覆盖课程内容，保留用户的 colorIndex 与 note；
     *     开学日期保留本地值（教务接口不下发开学日期，remote 恒为空）
 *   - 教务无、本地是 jwglxt 来源 → 删除（教务已取消）
 *   - 教务无、本地是 custom 来源 → 保留（手动添加的实验课永不删除）
 */
public final class TimetableStore {

    private static final String TAG = "TimetableStore";
    private static final String FILE_NAME = "timetable.json";
    private static final String TMP_NAME = "timetable.json.tmp";
    private static final String BAK_NAME = "timetable.json.bak";
    public static final String LAST_GOOD_FILE = "timetable_last_good.json";
    private static final String LAST_GOOD_TMP = "timetable_last_good.json.tmp";
    private static final String LAST_GOOD_BAK = "timetable_last_good.json.bak";

    private TimetableStore() {}

    // ---------- 读写 ----------

    /** 读取课表。文件不存在或损坏时返回空课表，不抛异常 */
    public static Timetable load(Context ctx) {
        synchronized (SemesterArchive.IO_LOCK) {
            Timetable archived = SemesterArchive.loadActive(ctx);
            if (archived != null) {
                CourseColorAssigner.assign(archived);
                return archived;
            }
            Timetable mirror = readMirror(ctx);
            if (mirror != null) {
                CourseColorAssigner.assign(mirror);
                return mirror;
            }
            return new Timetable();
        }
    }

    /** 先写归档主源，成功后再刷新 timetable.json 镜像。 */
    public static boolean save(Context ctx, Timetable t) {
        return SemesterArchive.saveCurrentSemester(ctx, t);
    }

    /** 归档主源刷新镜像；包内可见，避免 UI 绕开主源。 */
    static boolean writeMirrorFromArchive(Context ctx, Timetable t) {
        synchronized (SemesterArchive.IO_LOCK) {
            return writeMirror(ctx, t);
        }
    }

    /** 读取当前学期镜像，仅供主源一致性校验。 */
    static Timetable readActiveMirror(Context ctx) {
        synchronized (SemesterArchive.IO_LOCK) {
            return readMirror(ctx);
        }
    }

    /** 仅删除只读镜像（归档为空或删除最后一学期时调用，防止旧镜像复活）。 */
    static void clearMirrorOnly(Context ctx) {
        synchronized (SemesterArchive.IO_LOCK) {
            File dir = ctx.getApplicationContext().getFilesDir();
            new File(dir, FILE_NAME).delete();
            new File(dir, TMP_NAME).delete();
            new File(dir, BAK_NAME).delete();
        }
    }

    private static boolean writeMirror(Context ctx, Timetable t) {
        File dst = new File(ctx.getFilesDir(), FILE_NAME);
        try {
            byte[] bytes = t.toJson().toString().getBytes(StandardCharsets.UTF_8);
            return ArchiveQuarantine.replaceFileSafely(dst, bytes, TimetableStore::validMirror,
                    ArchiveQuarantine.DEFAULT_OPS);
        } catch (Exception e) {
            Log.e(TAG, "保存课表镜像失败", e);
            return false;
        }
    }

    public static boolean exists(Context ctx) {
        synchronized (SemesterArchive.IO_LOCK) {
            return new File(ctx.getFilesDir(), FILE_NAME).exists();
        }
    }

    /** 保存同步前完整课表快照，由课表存储模块统一管理生命周期（清空数据时一并删除）。 */
    public static boolean saveLastGoodSnapshot(Context ctx, Timetable t) {
        if (ctx == null || t == null) return false;
        synchronized (SemesterArchive.IO_LOCK) {
            File snap = new File(ctx.getApplicationContext().getFilesDir(), LAST_GOOD_FILE);
            try {
                byte[] bytes = t.toJson().toString().getBytes(StandardCharsets.UTF_8);
                return ArchiveQuarantine.replaceFileSafely(snap, bytes, null, ArchiveQuarantine.DEFAULT_OPS);
            } catch (Throwable e) {
                Log.w(TAG, "保存历史课表快照失败", e);
                return false;
            }
        }
    }

    /** 清理同步历史课表快照及其临时/备份副本（纯 File 版本，便于 JVM 单测）。 */
    public static void clearLastGoodSnapshotInDir(File dir) {
        if (dir == null) return;
        new File(dir, LAST_GOOD_FILE).delete();
        new File(dir, LAST_GOOD_TMP).delete();
        new File(dir, LAST_GOOD_BAK).delete();
    }

    public static void clear(Context ctx) {
        synchronized (SemesterArchive.IO_LOCK) {
            File dir = ctx.getApplicationContext().getFilesDir();
            new File(dir, FILE_NAME).delete();
            new File(dir, TMP_NAME).delete();
            new File(dir, BAK_NAME).delete();
            clearLastGoodSnapshotInDir(dir);
            SemesterArchive.clear(ctx);
        }
    }

    // ---------- 同步合并 ----------

    /**
     * 把新抓到的教务课表合并进本地课表。
     *
     * @param local  本地现有课表
     * @param remote 刚从教务抓到的课表
     * @return 合并后的课表（新对象，不修改入参）
     */
    public static Timetable merge(Timetable local, Timetable remote) {
        Timetable out = new Timetable();
        Timetable.Semester srcSem = (remote != null && remote.semester != null
                && remote.semester.id != null && !remote.semester.id.isEmpty())
                ? remote.semester
                : (local != null && local.semester != null ? local.semester : new Timetable.Semester());
        out.semester = copySemester(srcSem);
        // 同一学期的元数据由归档主源持有；教务结果只补空字段，
        // 不能把用户设置的日期或总周数洗回默认值。
        if (local != null && sameSemester(local, out)) {
            boolean localHasStart = local.semester.startDate != null
                    && !local.semester.startDate.isEmpty();
            if (localHasStart || local.semester.startDateTouched) {
                out.semester.startDate = local.semester.startDate == null
                        ? "" : local.semester.startDate;
                out.semester.startDateTouched = local.semester.startDateTouched;
            }
            out.semester.totalWeeks = local.semester.totalWeeks;
            out.semester.sortOrder = local.semester.sortOrder;
        }
        // 停课/调课/放假补课：保留本地记录，同时合并单课表导入文件里携带的调整（去重）
        if (local != null && (sameSemester(local, out)
                || remote == null || remote.semester == null
                || remote.semester.id == null || remote.semester.id.isEmpty())) {
            out.adjusts.addAll(local.adjusts);
        }
        if (remote != null && remote.adjusts != null && !remote.adjusts.isEmpty()) {
            for (Timetable.Adjust ra : remote.adjusts) {
                if (ra == null) continue;
                int duplicate = -1;
                for (int i = 0; i < out.adjusts.size(); i++) {
                    Timetable.Adjust existing = out.adjusts.get(i);
                    if (existing != null && existing.sameAs(ra)) { duplicate = i; break; }
                }
                if (duplicate < 0) out.adjusts.add(ra);
                else if (!ra.toLocation.isEmpty()) {
                    Timetable.Adjust old = out.adjusts.get(duplicate);
                    if (ra.note.isEmpty()) ra.note = old.note;
                    if (ra.id.isEmpty()) ra.id = old.id;
                    out.adjusts.set(duplicate, ra);
                }
            }
        }

        Map<String, Timetable.Course> localByKey = new LinkedHashMap<>();
        if (local != null) {
            for (Timetable.Course c : local.courses) localByKey.put(c.key, c);
        }

        // 1. 教务返回的课程：覆盖内容，保留用户的 note 和颜色。
        // 颜色按课程沿用（对不上 key 就按课程名），CourseColorAssigner 只给新课和撞色的课换色，
        // 所以同步一次颜色不会整体挪位。
        Map<String, Integer> colorByName = new java.util.HashMap<>();
        if (local != null) {
            for (Timetable.Course c : local.courses) {
                colorByName.putIfAbsent(CourseColorAssigner.normalizeName(c.name), c.colorIndex);
            }
        }
        if (remote != null) {
            for (Timetable.Course rc : remote.courses) {
                Timetable.Course existing = localByKey.remove(rc.key);
                // 强智的 key 含教师名。仅在同学期、同课号两侧各有一门且课名一致时沿用本地标识。
                if (existing == null && sameSemester(local, remote) && !out.semester.id.isEmpty()
                        && rc.key.startsWith("qiangzhi_") && !rc.code.trim().isEmpty()
                        && uniqueOnlineCourse(remote, rc.code) == rc) {
                    Timetable.Course prior = uniqueOnlineCourse(local, rc.code);
                    if (prior != null && prior.key.startsWith("qiangzhi_") && prior.name.equals(rc.name)
                            && localByKey.containsKey(prior.key)
                            && remote.courses.stream().noneMatch(other -> prior.key.equals(other.key))) {
                        existing = localByKey.remove(prior.key);
                        rc.key = prior.key;
                    }
                }
                if (existing != null) {
                    // 重新导入旧备份时，沿用同一学期同一门课已经取得的课程号和真实课名。
                    if (rc.code.isEmpty() && !existing.code.isEmpty() && sameSemester(local, out)) {
                        if (existing.hadCodeAsName() && existing.code.equals(rc.name)) rc.name = existing.name;
                        rc.code = existing.code;
                    }
                    rc.note = existing.note;
                    rc.colorIndex = existing.colorIndex;
                    if (existing.colorTouched) rc.colorTouched = true;
                } else {
                    Integer known = colorByName.get(CourseColorAssigner.normalizeName(rc.name));
                    if (known != null) rc.colorIndex = known;
                }
                out.courses.add(rc);
            }
        }

        // 2. 本地剩下的：custom / import 保留，jwglxt 删除
        for (Timetable.Course leftover : localByKey.values()) {
            if (Timetable.SOURCE_JWGLXT.equals(leftover.source)) {
                Log.i(TAG, "教务已取消，删除课程: " + leftover.name);
            } else {
                out.courses.add(leftover);
            }
        }

        return out;
    }

    private static Timetable.Course uniqueOnlineCourse(Timetable table, String code) {
        Timetable.Course match = null;
        for (Timetable.Course c : table.courses) {
            if (!Timetable.SOURCE_JWGLXT.equals(c.source) || !code.equals(c.code)) continue;
            if (match != null) return null;
            match = c;
        }
        return match;
    }

    private static Timetable.Semester copySemester(Timetable.Semester s) {
        Timetable.Semester copy = new Timetable.Semester();
        if (s == null) return copy;
        copy.id = s.id == null ? "" : s.id;
        copy.name = s.name == null ? "" : s.name;
        copy.startDate = s.startDate == null ? "" : s.startDate;
        copy.totalWeeks = s.totalWeeks;
        copy.startDateTouched = s.startDateTouched;
        copy.sortOrder = s.sortOrder;
        return copy;
    }

    private static boolean sameSemester(Timetable a, Timetable b) {
        return a != null && b != null && a.semester != null && b.semester != null
                && a.semester.id != null && a.semester.id.equals(b.semester.id);
    }

    // ---------- 导入导出 ----------

    /** 导出为 JSON 字符串（用于写文件/分享） */
    public static String exportJson(Timetable t) throws JSONException {
        return t.toJson().toString(2);
    }

    /** 从 JSON 字符串导入。严格校验课程名称、时段、星期、节次、周次与身份键，拒绝空课程对象覆盖原课表。 */
    public static Timetable importJson(String json) throws JSONException {
        if (json == null || json.trim().isEmpty()) {
            throw new JSONException("课表文件内容为空");
        }
        org.json.JSONObject root = new org.json.JSONObject(json);
        if (!root.has("courses") || root.optJSONArray("courses") == null) {
            throw new JSONException("不是有效的课表备份文件（缺少 courses 课程列表）");
        }
        org.json.JSONArray ca = root.optJSONArray("courses");
        java.util.Set<String> seenKeys = new java.util.HashSet<>();
        for (int i = 0; i < ca.length(); i++) {
            org.json.JSONObject co = ca.optJSONObject(i);
            if (co == null) {
                throw new JSONException("第 " + (i + 1) + " 门课程数据格式无效");
            }
            String name = co.optString("name", "").trim();
            if (name.isEmpty()) {
                throw new JSONException("第 " + (i + 1) + " 门课程缺少有效课程名称");
            }
            org.json.JSONArray sa = co.optJSONArray("sessions");
            if (sa == null || sa.length() == 0) {
                throw new JSONException("课程「" + name + "」缺少有效上课时段");
            }
            for (int j = 0; j < sa.length(); j++) {
                org.json.JSONObject so = sa.optJSONObject(j);
                if (so == null) {
                    throw new JSONException("课程「" + name + "」第 " + (j + 1) + " 个时段格式无效");
                }
                int day = so.optInt("dayOfWeek", 0);
                if (so.optDouble("dayOfWeek", 0) != day || day < 1 || day > 7) {
                    throw new JSONException("课程「" + name + "」星期超出范围（" + day + "）");
                }
                int startSec = so.optInt("startSection", 0);
                // 旧单节课可省略结束节次。
                if (!so.has("endSection") && startSec > 0) so.put("endSection", startSec);
                int endSec = so.optInt("endSection", startSec);
                String ts = so.optString("timeStart", "").trim();
                String te = so.optString("timeEnd", "").trim();
                int sm = Timetable.Session.minutesOf(ts);
                int em = Timetable.Session.minutesOf(te);
                boolean hasValidCustomTime = sm >= 0 && em > sm;
                if (!hasValidCustomTime && (so.optDouble("startSection", 0) != startSec
                        || so.optDouble("endSection", startSec) != endSec || startSec < 1 || endSec < startSec || endSec > com.ecut.campus.ScheduleSettings.MAX_SECTIONS)) {
                    throw new JSONException("课程「" + name + "」节次范围非法（第" + startSec + "-" + endSec + "节）");
                }
                org.json.JSONArray wa = so.optJSONArray("weeks");
                String weeksRaw = so.optString("weeksRaw", "").trim();
                boolean hasValidWeeks = false;
                if (wa != null && wa.length() > 0) {
                    for (int k = 0; k < wa.length(); k++) {
                        int w = wa.optInt(k, -1);
                        if (wa.optDouble(k, -1) != w || w < 1 || w > WeekRange.MAX_WEEK) {
                            throw new JSONException("课程「" + name + "」周次超出合法范围（第" + w + "周）");
                        }
                    }
                    hasValidWeeks = true;
                } else if (!weeksRaw.isEmpty()) {
                    if (!WeekRange.validImport(weeksRaw)) {
                        throw new JSONException("课程「" + name + "」周次无法解析：" + weeksRaw);
                    }
                    hasValidWeeks = true;
                }
                if (!hasValidWeeks) {
                    throw new JSONException("课程「" + name + "」缺少有效上课周次");
                }
            }
        }

        // 在反序列化前校验原始结构，防止错误的 semester 或 adjusts 被宽松解析静默丢弃。
        Timetable t = Timetable.fromJsonStrict(root);
        for (int i = 0; i < t.courses.size(); i++) {
            Timetable.Course c = t.courses.get(i);
            c.name = c.name == null ? "" : c.name.trim();
            if (c.key == null || c.key.trim().isEmpty()) {
                c.key = "import_" + CourseColorAssigner.normalizeName(c.name) + "_" + i;
            }
            if (!seenKeys.add(c.key)) {
                String base = c.key;
                int suffix = 2;
                while (!seenKeys.add(base + "_" + suffix)) suffix++;
                c.key = base + "_" + suffix;
            }
        }
        Timetable.fromJsonStrict(t.toJson());
        return t;
    }

    // ---------- 内部 ----------

    private static boolean validMirror(File f) {
        try {
            Timetable.fromJsonStrict(new org.json.JSONObject(readAll(new FileInputStream(f))));
            return true;
        } catch (Exception invalid) {
            return false;
        }
    }

    private static Timetable readMirror(Context ctx) {
        File f = new File(ctx.getFilesDir(), FILE_NAME);
        ArchiveQuarantine.recoverInterruptedReplace(f, TimetableStore::validMirror, ArchiveQuarantine.DEFAULT_OPS);
        if (!f.exists()) return null;
        try {
            return Timetable.fromJsonStrict(new org.json.JSONObject(readAll(new FileInputStream(f))));
        } catch (Exception e) {
            Log.e(TAG, "timetable.json 镜像损坏，忽略", e);
            return null;
        }
    }

    private static String readAll(InputStream is) throws Exception {
        try (InputStream in = is; ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toString("UTF-8");
        }
    }

    /** 便捷：按周+星期筛选，供 UI 层调用 */
    public static List<Timetable.Course> coursesAt(Timetable t, int dayOfWeek, int week) {
        if (t == null) return new ArrayList<>();
        return t.coursesOn(dayOfWeek, week);
    }
}
