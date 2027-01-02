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
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 成绩本地存储（filesDir/grades.json）。
 * 原子写入，支持增量合并不同学期查询出的成绩。
 */
public final class GradesStore {

    private static final String TAG = "GradesStore";
    private static final String FILE_NAME = "grades.json";
    private static final String TMP_NAME = "grades.json.tmp";
    private static final String BAK_NAME = "grades.json.bak";
    private static final Object IO_LOCK = new Object();

    private GradesStore() {}

    private static Grades parseStored(String json) throws JSONException {
        org.json.JSONObject root = new org.json.JSONObject(json);
        org.json.JSONArray terms = root.getJSONArray("semesters");
        for (int i = 0; i < terms.length(); i++) {
            org.json.JSONArray courses = terms.getJSONObject(i).getJSONArray("courses");
            for (int k = 0; k < courses.length(); k++) courses.getJSONObject(k);
        }
        return Grades.fromJson(root);
    }

    private static boolean verifyFile(File f) {
        try {
            parseStored(new String(ArchiveQuarantine.readAllBytes(f), StandardCharsets.UTF_8));
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    /** 后台更新需分清没有历史记录与既有记录不可读。 */
    public static Grades loadForBackground(Context ctx) throws Exception {
        synchronized (IO_LOCK) {
            File file = new File(ctx.getFilesDir(), FILE_NAME);
            ArchiveQuarantine.recoverInterruptedReplace(file, GradesStore::verifyFile, ArchiveQuarantine.DEFAULT_OPS);
            if (!file.exists() && !new File(ctx.getFilesDir(), BAK_NAME).exists()) return new Grades();
            return parseStored(readAll(new FileInputStream(file)));
        }
    }

    public static Grades load(Context ctx) {
        synchronized (IO_LOCK) {
            File f = new File(ctx.getFilesDir(), FILE_NAME);
            ArchiveQuarantine.recoverInterruptedReplace(f, GradesStore::verifyFile, ArchiveQuarantine.DEFAULT_OPS);
            if (!f.exists()) return new Grades();
            try {
                String json = readAll(new FileInputStream(f));
                return parseStored(json);
            } catch (JSONException e) {
                Log.e(TAG, "grades.json 损坏，返回空成绩", e);
                return new Grades();
            } catch (Exception e) {
                Log.e(TAG, "读取成绩失败", e);
                return new Grades();
            }
        }
    }

    public static boolean save(Context ctx, Grades g) {
        if (ctx == null || g == null) return false;
        synchronized (IO_LOCK) {
            File dst = new File(ctx.getFilesDir(), FILE_NAME);
            try {
                byte[] bytes = g.toJson().toString().getBytes(StandardCharsets.UTF_8);
                return ArchiveQuarantine.replaceFileSafely(dst, bytes,
                        GradesStore::verifyFile, ArchiveQuarantine.DEFAULT_OPS);
            } catch (Exception e) {
                Log.e(TAG, "保存成绩失败", e);
                return false;
            }
        }
    }

    public static boolean exists(Context ctx) {
        synchronized (IO_LOCK) {
            return new File(ctx.getFilesDir(), FILE_NAME).exists();
        }
    }

    public static void clear(Context ctx) {
        synchronized (IO_LOCK) {
            File dir = ctx.getFilesDir();
            new File(dir, FILE_NAME).delete();
            new File(dir, TMP_NAME).delete();
            new File(dir, BAK_NAME).delete();
        }
    }

    /**
     * 合并本地成绩与新抓取的成绩（按学期 ID + 课程代码/名称去重覆盖）。
     */
    public static Grades merge(Grades local, Grades remote) {
        Grades out = new Grades();
        Map<String, Grades.SemesterGrades> semMap = new LinkedHashMap<>();

        if (local != null) {
            for (Grades.SemesterGrades s : local.semesters) {
                Grades.SemesterGrades copy = new Grades.SemesterGrades();
                copy.id = s.id;
                copy.name = s.name;
                copy.courses.addAll(s.courses);
                semMap.put(copy.id, copy);
            }
        }

        if (remote != null) {
            for (Grades.SemesterGrades rs : remote.semesters) {
                Grades.SemesterGrades target = semMap.get(rs.id);
                if (target == null) {
                    target = new Grades.SemesterGrades();
                    target.id = rs.id;
                    target.name = rs.name;
                    semMap.put(rs.id, target);
                }
                Map<String, Grades.CourseGrade> courseMap = new LinkedHashMap<>();
                for (Grades.CourseGrade c : target.courses) {
                    courseMap.put(GradeDiff.key(target.id, c), c);
                }
                for (Grades.CourseGrade rc : rs.courses) {
                    courseMap.put(GradeDiff.key(target.id, rc), rc);
                }
                target.courses.clear();
                target.courses.addAll(courseMap.values());
            }
        }

        out.semesters.addAll(semMap.values());
        out.sortSemestersDescending();
        out.recomputeAll();
        return out;
    }

    public static String exportJson(Grades g) throws JSONException {
        return g.toJson().toString(2);
    }

    public static Grades importJson(String json) throws JSONException {
        return Grades.fromJson(json);
    }

    private static String readAll(InputStream is) throws Exception {
        try (InputStream in = is; ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toString("UTF-8");
        }
    }
}
