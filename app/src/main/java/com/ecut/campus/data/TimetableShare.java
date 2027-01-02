package com.ecut.campus.data;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * 课表分享码：只带课程名、课程号（如有）、地点、时间和周次（不带教师、学号等），1.2.6 起可附带作息时间，
 * 压缩后 base64url，前缀「TLKB1:」。可做成二维码或直接发文字。
 */
public final class TimetableShare {

    private TimetableShare() {}

    public static final String PREFIX = "TLKB1:";

    public static final class Shared {
        public String owner = "";
        public String semesterId = "";
        public String startDate = "";
        public long generatedAt = 0L;
        public Timetable timetable;
        /** 分享者的作息（紧凑格式 {f, n, d[], b[]}），旧版分享码没有则为 null。 */
        public JSONObject schedule;
    }

    public static String encode(Timetable t, String owner) throws JSONException {
        return encode(t, owner, null);
    }

    /** @param schedule 作息（紧凑格式），可空；同时兼容旧版解析（附带停调课与生成时间）。 */
    public static String encode(Timetable t, String owner, JSONObject schedule) throws JSONException {
        JSONObject o = new JSONObject();
        if (schedule != null) o.put("w", schedule);
        o.put("o", owner == null ? "" : owner);
        o.put("s", t.semester.id);
        o.put("d", t.semester.startDate);
        o.put("weeks", t.semester.totalWeeks);
        o.put("g", System.currentTimeMillis());
        JSONArray cs = new JSONArray();
        for (Timetable.Course c : t.courses) {
            JSONObject co = new JSONObject();
            co.put("n", c.name);
            if (!c.code.isEmpty()) co.put("k", c.code);
            if (c.key != null && !c.key.isEmpty()) co.put("i", c.key);
            JSONArray ss = new JSONArray();
            for (Timetable.Session s : c.sessions) {
                for (int w : s.weeks) {
                    if (w < 1 || w > WeekRange.MAX_WEEK) {
                        throw new JSONException("课程「" + c.name + "」包含超出支持范围的周次（第 " + w
                                + " 周，上限为第 " + WeekRange.MAX_WEEK + " 周）");
                    }
                }
                JSONArray a = new JSONArray();
                a.put(s.dayOfWeek).put(s.startSection).put(s.endSection)
                        .put(WeekRange.compress(s.weeks)).put(s.location == null ? "" : s.location);
                if (s.hasCustomTime()) a.put(s.timeStart).put(s.timeEnd); // 1.1.0 起：自定义时间（旧版忽略）
                ss.put(a);
            }
            co.put("t", ss);
            cs.put(co);
        }
        o.put("c", cs);
        if (t.adjusts != null && !t.adjusts.isEmpty()) {
            JSONArray aa = new JSONArray();
            for (Timetable.Adjust adj : t.adjusts) {
                if (adj != null) aa.put(adj.toJson());
            }
            if (aa.length() > 0) o.put("a", aa);
        }
        byte[] raw = o.toString().getBytes(StandardCharsets.UTF_8);
        if (raw.length > MAX_DECODED_BYTES) throw new JSONException("课表内容超过分享码上限，请改用课表文件");
        Deflater def = new Deflater(Deflater.BEST_COMPRESSION, true);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            def.setInput(raw);
            def.finish();
            byte[] buf = new byte[1024];
            while (!def.finished()) bos.write(buf, 0, def.deflate(buf));
        } finally {
            def.end();
        }
        return PREFIX + B64.encode(bos.toByteArray());
    }

    private static final int MAX_DECODED_BYTES = 512 * 1024;

    /** 从任意文本里找出分享码并解析（允许前后夹着微信里的其他文字）。越界周次或格式非法返回 null，绝不静默降级为每周有课。 */
    public static Shared decode(String text) {
        if (text == null) return null;
        int i = text.indexOf(PREFIX);
        if (i < 0) return null;
        int j = i + PREFIX.length();
        int k = j;
        while (k < text.length() && B64.isChar(text.charAt(k))) k++;
        Inflater inf = new Inflater(true);
        try {
            byte[] packed = B64.decode(text.substring(j, k));
            inf.setInput(packed);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[2048];
            int total = 0;
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n == 0 && !inf.finished()) return null;
                total += n;
                if (total > MAX_DECODED_BYTES) return null;
                bos.write(buf, 0, n);
            }
            JSONObject o = new JSONObject(bos.toString("UTF-8"));
            Shared sh = new Shared();
            sh.owner = o.optString("o", "");
            sh.semesterId = o.optString("s", "");
            sh.startDate = o.optString("d", "");
            sh.generatedAt = o.optLong("g", 0L);
            sh.schedule = o.optJSONObject("w");
            Timetable t = new Timetable();
            t.semester.id = sh.semesterId;
            t.semester.startDate = sh.startDate;
            t.semester.totalWeeks = SemesterMetaPolicy.clampWeeks(o.optInt("weeks", t.semester.totalWeeks));
            JSONArray cs = o.getJSONArray("c");
            for (int a = 0; a < cs.length(); a++) {
                JSONObject co = cs.getJSONObject(a);
                Timetable.Course c = new Timetable.Course();
                c.name = co.optString("n", "");
                c.code = co.isNull("k") ? "" : co.optString("k", "");
                String origKey = co.isNull("i") ? "" : co.optString("i", "").trim();
                c.key = origKey.isEmpty() ? ("shared_" + a) : origKey;
                JSONArray ss = co.getJSONArray("t");
                for (int b = 0; b < ss.length(); b++) {
                    JSONArray x = ss.getJSONArray(b);
                    Timetable.Session s = new Timetable.Session();
                    s.dayOfWeek = x.getInt(0);
                    s.startSection = x.getInt(1);
                    s.endSection = x.getInt(2);
                    s.weeksRaw = x.getString(3);
                    if (!s.weeksRaw.trim().isEmpty()) {
                        if (!WeekRange.validImport(s.weeksRaw)) return null;
                        WeekRange.Parsed p = WeekRange.parse(s.weeksRaw);
                        if (!p.ok()) return null;
                        s.weeks = new ArrayList<>(p.weeks);
                    } else {
                        s.weeks = new ArrayList<>();
                    }
                    s.location = x.optString(4, "");
                    s.timeStart = x.optString(5, "");
                    s.timeEnd = x.optString(6, "");
                    if (s.dayOfWeek < 1 || s.dayOfWeek > 7) return null;
                    boolean validCustom = s.hasCustomTime()
                            && Timetable.Session.minutesOf(s.timeStart) >= 0
                            && Timetable.Session.minutesOf(s.timeEnd) > Timetable.Session.minutesOf(s.timeStart);
                    if (!validCustom && (s.startSection < 1 || s.endSection < s.startSection || s.endSection > com.ecut.campus.ScheduleSettings.MAX_SECTIONS)) {
                        return null;
                    }
                    c.sessions.add(s);
                }
                t.courses.add(c);
            }
            JSONArray aa = o.optJSONArray("a");
            if (aa != null) {
                for (int idx = 0; idx < aa.length(); idx++) {
                    JSONObject ao = aa.optJSONObject(idx);
                    if (ao != null) t.adjusts.add(Timetable.Adjust.fromJson(ao));
                }
            }
            sh.timetable = t;
            return sh;
        } catch (JSONException | DataFormatException | java.io.UnsupportedEncodingException
                 | IllegalArgumentException e) {
            return null;
        } finally {
            inf.end();
        }
    }

    /** 基于 java.util.Base64 的无填充 base64url。 */
    static final class B64 {
        private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
        private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

        static boolean isChar(char ch) {
            return (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')
                    || ch == '-' || ch == '_';
        }

        static String encode(byte[] in) {
            return ENCODER.encodeToString(in);
        }

        static byte[] decode(String s) {
            return DECODER.decode(s);
        }
    }

    static List<Integer> list(int... xs) {
        List<Integer> l = new ArrayList<>();
        for (int x : xs) l.add(x);
        return l;
    }
}
