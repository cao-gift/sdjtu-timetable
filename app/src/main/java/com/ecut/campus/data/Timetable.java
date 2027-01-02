package com.ecut.campus.data;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 课表数据模型。
 *
 * 结构对应 docs/DATA-SCHEMA.md 的 timetable.json：
 *   Course（课程）1 ── N Session（时段）
 *
 * 关键设计：
 *   - 一门课可有多个时段（地球化学周一/周三/周五），时段各自有教室
 *   - Course.key 是聚合主键：教务课程用 jxb_id，手动添加用 custom_xxx
 *   - source 区分来源，同步时 custom 课程永不删除
 */
public final class Timetable {

    public static final int SCHEMA_VERSION = 1;

    public static final String SOURCE_JWGLXT = "jwglxt";
    public static final String SOURCE_CUSTOM = "custom";
    public static final String SOURCE_IMPORT = "import";

    /** 学期信息 */
    public static final class Semester {
        public String id = "";          // 2026-2027-1
        public String name = "";        // 2026-2027 学年第一学期
        public String startDate = "";   // 2026-09-01（第 1 周周一），可为空
        public int totalWeeks = 20;
        public boolean startDateTouched = false; // 用户手动改过开学日期
        public int sortOrder = 0;       // 归档内显示顺序（用户拖动后写入）

        public Semester() {}

        public Semester(String id, String name, String startDate, int totalWeeks) {
            this.id = id;
            this.name = name;
            this.startDate = startDate;
            this.totalWeeks = totalWeeks;
        }

        public JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("name", name);
            o.put("startDate", startDate);
            o.put("totalWeeks", totalWeeks);
            o.put("startDateTouched", startDateTouched);
            o.put("sortOrder", sortOrder);
            return o;
        }

        public static Semester fromJson(JSONObject o) {
            Semester s = new Semester();
            s.id = o.optString("id", "");
            s.name = o.optString("name", "");
            s.startDate = o.optString("startDate", "");
            s.totalWeeks = o.optInt("totalWeeks", 20);
            s.startDateTouched = o.optBoolean("startDateTouched", false);
            s.sortOrder = o.optInt("sortOrder", 0);
            return s;
        }
    }

    /** 一个上课时段 */
    public static final class Session {
        public int dayOfWeek = 1;        // 1=周一 … 7=周日
        public int startSection = 1;     // 起始节次
        public int endSection = 1;       // 结束节次（含）
        public List<Integer> weeks = new ArrayList<>();
        public String weeksRaw = "";     // 原始表达式，保留以便排查
        public String location = "";     // 教室（每个时段可能不同）
        public String campus = "";       // 校区
        public String roomType = "";     // 场地类别
        /** 本时段教师；空串表示沿用课程教师。 */
        public String teacher = "";
        /** 按周换老师（如形势与政策每周一个主讲）：周次 → 教师，优先于 teacher。 */
        public java.util.Map<Integer, String> weekTeachers = new java.util.TreeMap<>();
        /** 自定义起止时间 HH:mm（如考试 14:30–16:30）；都为空时按节次画。 */
        public String timeStart = "";
        public String timeEnd = "";

        public Session() {}

        /** 有合法的自定义时间（开始早于结束）。 */
        public boolean hasCustomTime() {
            int a = minutesOf(timeStart), b = minutesOf(timeEnd);
            return a >= 0 && b > a;
        }

        /** 这一周显示哪位老师：按周 > 本时段 > 课程。 */
        public String teacherFor(int week, String courseTeacher) {
            String w = weekTeachers.get(week);
            if (w != null && !w.isEmpty()) return w;
            if (teacher != null && !teacher.isEmpty()) return teacher;
            return courseTeacher == null ? "" : courseTeacher;
        }

        /** "HH:mm" → 当天分钟数；格式不对返回 -1。 */
        public static int minutesOf(String hm) {
            if (hm == null) return -1;
            String s = hm.trim();
            int c = s.indexOf(':');
            if (c <= 0) return -1;
            try {
                int h = Integer.parseInt(s.substring(0, c));
                int m = Integer.parseInt(s.substring(c + 1));
                if (h < 0 || h > 23 || m < 0 || m > 59) return -1;
                return h * 60 + m;
            } catch (NumberFormatException e) {
                return -1;
            }
        }

        public static String formatHm(int minutes) {
            return String.format(java.util.Locale.US, "%02d:%02d", minutes / 60, minutes % 60);
        }

        public Session copy() {
            Session s = new Session();
            s.dayOfWeek = dayOfWeek;
            s.startSection = startSection;
            s.endSection = endSection;
            s.weeks.addAll(weeks);
            s.weeksRaw = weeksRaw;
            s.location = location;
            s.campus = campus;
            s.roomType = roomType;
            s.teacher = teacher;
            s.weekTeachers.putAll(weekTeachers);
            s.timeStart = timeStart;
            s.timeEnd = timeEnd;
            return s;
        }

        public JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("dayOfWeek", dayOfWeek);
            o.put("startSection", startSection);
            o.put("endSection", endSection);
            JSONArray wa = new JSONArray();
            for (int w : weeks) wa.put(w);
            o.put("weeks", wa);
            o.put("weeksRaw", weeksRaw);
            o.put("location", location);
            o.put("campus", campus);
            o.put("roomType", roomType);
            if (teacher != null && !teacher.isEmpty()) o.put("teacher", teacher);
            if (!weekTeachers.isEmpty()) {
                JSONObject wt = new JSONObject();
                for (java.util.Map.Entry<Integer, String> e : weekTeachers.entrySet()) {
                    wt.put(String.valueOf(e.getKey()), e.getValue());
                }
                o.put("weekTeachers", wt);
            }
            if (hasCustomTime()) {
                o.put("timeStart", timeStart);
                o.put("timeEnd", timeEnd);
            }
            return o;
        }

        public static Session fromJson(JSONObject o) {
            Session s = new Session();
            s.dayOfWeek = o.optInt("dayOfWeek", 1);
            s.startSection = o.optInt("startSection", 1);
            s.endSection = o.optInt("endSection", s.startSection);
            s.weeksRaw = o.optString("weeksRaw", "");
            JSONArray wa = o.optJSONArray("weeks");
            if (wa != null) {
                for (int i = 0; i < wa.length(); i++) s.weeks.add(wa.optInt(i));
            }
            if (s.weeks.isEmpty() && !s.weeksRaw.isEmpty()) {
                s.weeks.addAll(WeekRange.parse(s.weeksRaw).weeks);
            }
            s.location = o.optString("location", "");
            s.campus = o.optString("campus", "");
            s.roomType = o.optString("roomType", "");
            s.teacher = o.optString("teacher", "");
            JSONObject wt = o.optJSONObject("weekTeachers");
            if (wt != null) {
                java.util.Iterator<String> it = wt.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    try { s.weekTeachers.put(Integer.parseInt(k), wt.optString(k, "")); }
                    catch (NumberFormatException ignored) {}
                }
            }
            s.timeStart = o.optString("timeStart", "");
            s.timeEnd = o.optString("timeEnd", "");
            return s;
        }

        /** 该时段是否在某周上课 */
        public boolean isActive(int week) {
            if (weeks.isEmpty()) return true; // 周次未解析出来时保底显示
            return weeks.contains(week);
        }
    }

    /** 一门课程 */
    public static final class Course {
        public String key = "";          // 聚合主键（jxb_id 或 custom_xxx）
        public String name = "";
        public String code = "";
        public String teacher = "";
        public double credit = 0;
        public String category = "";     // 主修 / 辅修 …
        public String examType = "";     // 正常考试 / 考查 …
        public int colorIndex = 0;       // 0-7，色板索引
        public boolean colorTouched = false; // 用户在编辑器里手动选过颜色
        public String source = SOURCE_JWGLXT;
        public String note = "";         // 用户备注
        public List<Session> sessions = new ArrayList<>();

        public Course() {}

        // 旧版强智把课表首行的课程号当作课名，用户的停调课及缺勤记录沿用了该值。
        boolean hadCodeAsName() {
            return !code.isEmpty() && !code.equals(name) && key.startsWith("qiangzhi_" + code + "_");
        }

        boolean matchesSavedName(String savedName) {
            return name.equals(savedName) || (hadCodeAsName() && code.equals(savedName));
        }

        public JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("key", key);
            o.put("name", name);
            if (code != null && !code.isEmpty()) o.put("code", code);
            o.put("teacher", teacher);
            o.put("credit", credit);
            o.put("category", category);
            o.put("examType", examType);
            o.put("colorIndex", colorIndex);
            o.put("colorTouched", colorTouched);
            o.put("source", source);
            o.put("note", note);
            JSONArray sa = new JSONArray();
            for (Session s : sessions) sa.put(s.toJson());
            o.put("sessions", sa);
            return o;
        }

        public static Course fromJson(JSONObject o) {
            Course c = new Course();
            c.key = o.optString("key", "");
            c.name = o.optString("name", "");
            c.code = o.isNull("code") ? "" : o.optString("code", "");
            c.teacher = o.optString("teacher", "");
            c.credit = o.optDouble("credit", 0);
            c.category = o.optString("category", "");
            c.examType = o.optString("examType", "");
            c.colorIndex = o.optInt("colorIndex", 0);
            c.colorTouched = o.optBoolean("colorTouched", false);
            c.source = o.optString("source", SOURCE_JWGLXT);
            c.note = o.optString("note", "");
            JSONArray sa = o.optJSONArray("sessions");
            if (sa != null) {
                for (int i = 0; i < sa.length(); i++) {
                    JSONObject so = sa.optJSONObject(i);
                    if (so != null) c.sessions.add(Session.fromJson(so));
                }
            }
            return c;
        }

        /** 该课程在某周是否上课 */
        public boolean isActive(int week) {
            for (Session s : sessions) {
                if (s.isActive(week)) return true;
            }
            return false;
        }
    }

    /**
     * 单次调整（不改课程本身）：
     *   cancel  某周某天某节停一次课（start=0 表示那天这门课全停）
     *   move    把某次课调到另一周/天/节（或自定义时间），原位置显示「已调走」
     *   off     某天放假（date），当天课程置灰
     *   makeup  某天补课（date），上 fromDate 那天的课
     */
    public static final class Adjust {
        public static final String CANCEL = "cancel";
        public static final String MOVE = "move";
        public static final String OFF = "off";
        public static final String MAKEUP = "makeup";

        public String id = "";
        public String type = CANCEL;
        public String name = "";        // 课程名（cancel/move）
        public String courseKey = "";   // 稳定课程标识（可选，防同名异号误伤与改名丢关联）
        public int week, day, start, end;
        // 用户点选的源时段，旧版和按范围导入的调整为空。
        public String sourceSlot = "";

        public static String slotOf(Session s) {
            return s.hasCustomTime() ? "t:" + Session.minutesOf(s.timeStart) + "-" + Session.minutesOf(s.timeEnd)
                    : "s:" + s.startSection + "-" + s.endSection;
        }

        // 同周同一时段有多个地点时才附加地点，普通停课不会因教室变更而失效。
        public static String slotOf(Course course, Session selected, int week) {
            String time = slotOf(selected);
            for (Session s : course.sessions) {
                if (s.dayOfWeek == selected.dayOfWeek && s.isActive(week) && time.equals(slotOf(s))
                        && !s.location.equals(selected.location)) return time + "@" + selected.location;
            }
            return time;
        }

        public int toWeek, toDay, toStart, toEnd;
        public String toTimeStart = "", toTimeEnd = "", toLocation = "";
        public String date = "";        // off/makeup：yyyy-MM-dd
        public String fromDate = "";    // makeup：上哪天的课
        public String note = "";

        public boolean hasToTime() {
            int a = Session.minutesOf(toTimeStart), b = Session.minutesOf(toTimeEnd);
            return a >= 0 && b > a;
        }

        /** 是否同一件事（去重用，忽略 id/note）。 */
        public boolean sameAs(Adjust o) {
            return type.equals(o.type) && name.equals(o.name) && courseKey.equals(o.courseKey)
                    && week == o.week && day == o.day && sourceSlot.equals(o.sourceSlot)
                    && start == o.start && end == o.end && toWeek == o.toWeek && toDay == o.toDay
                    && toStart == o.toStart && toEnd == o.toEnd && toTimeStart.equals(o.toTimeStart)
                    && toTimeEnd.equals(o.toTimeEnd) && date.equals(o.date) && fromDate.equals(o.fromDate);
        }

        public JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("type", type);
            if (!name.isEmpty()) o.put("name", name);
            if (!courseKey.isEmpty()) o.put("courseKey", courseKey);
            if (!sourceSlot.isEmpty()) o.put("sourceSlot", sourceSlot);
            if (week != 0) o.put("week", week);
            if (day != 0) o.put("day", day);
            if (start != 0) o.put("start", start);
            if (end != 0) o.put("end", end);
            if (toWeek != 0) o.put("toWeek", toWeek);
            if (toDay != 0) o.put("toDay", toDay);
            if (toStart != 0) o.put("toStart", toStart);
            if (toEnd != 0) o.put("toEnd", toEnd);
            if (!toTimeStart.isEmpty()) o.put("toTimeStart", toTimeStart);
            if (!toTimeEnd.isEmpty()) o.put("toTimeEnd", toTimeEnd);
            if (!toLocation.isEmpty()) o.put("toLocation", toLocation);
            if (!date.isEmpty()) o.put("date", date);
            if (!fromDate.isEmpty()) o.put("fromDate", fromDate);
            if (!note.isEmpty()) o.put("note", note);
            return o;
        }

        public static Adjust fromJson(JSONObject o) {
            Adjust a = new Adjust();
            a.id = o.optString("id", "");
            a.type = o.optString("type", CANCEL);
            a.name = o.optString("name", "");
            a.courseKey = o.optString("courseKey", "");
            a.sourceSlot = o.optString("sourceSlot", "");
            a.week = o.optInt("week"); a.day = o.optInt("day");
            a.start = o.optInt("start"); a.end = o.optInt("end");
            a.toWeek = o.optInt("toWeek"); a.toDay = o.optInt("toDay");
            a.toStart = o.optInt("toStart"); a.toEnd = o.optInt("toEnd");
            a.toTimeStart = o.optString("toTimeStart", "");
            a.toTimeEnd = o.optString("toTimeEnd", "");
            a.toLocation = o.optString("toLocation", "");
            a.date = o.optString("date", "");
            a.fromDate = o.optString("fromDate", "");
            a.note = o.optString("note", "");
            return a;
        }
    }

    public Semester semester = new Semester();
    public List<Course> courses = new ArrayList<>();
    /** 停课/调课/放假/补课，跟着学期走，同步教务时保留。 */
    public List<Adjust> adjusts = new ArrayList<>();

    public Timetable() {}

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("schemaVersion", SCHEMA_VERSION);
        o.put("semester", semester.toJson());
        JSONArray ca = new JSONArray();
        for (Course c : courses) ca.put(c.toJson());
        o.put("courses", ca);
        if (!adjusts.isEmpty()) {
            JSONArray aa = new JSONArray();
            for (Adjust a : adjusts) aa.put(a.toJson());
            o.put("adjusts", aa);
        }
        return o;
    }

    public static Timetable fromJson(JSONObject o) throws JSONException {
        int ver = o.optInt("schemaVersion", 0);
        if (ver > SCHEMA_VERSION) {
            throw new JSONException("课表数据版本 " + ver + " 高于当前支持版本 " + SCHEMA_VERSION + "，请升级 App");
        }
        Timetable t = new Timetable();
        JSONObject so = o.optJSONObject("semester");
        if (so != null) t.semester = Semester.fromJson(so);
        JSONArray ca = o.optJSONArray("courses");
        if (ca != null) {
            for (int i = 0; i < ca.length(); i++) {
                JSONObject co = ca.optJSONObject(i);
                if (co != null) t.courses.add(Course.fromJson(co));
            }
        }
        JSONArray aa = o.optJSONArray("adjusts");
        if (aa != null) {
            for (int i = 0; i < aa.length(); i++) {
                JSONObject ao = aa.optJSONObject(i);
                if (ao != null) t.adjusts.add(Adjust.fromJson(ao));
            }
        }
        return t;
    }

    public static Timetable fromJson(String json) throws JSONException {
        return fromJson(new JSONObject(json));
    }

    /**
     * 严格校验并反序列化课表（用于全量备份恢复）：
     * 区分合法空课表（courses 为 []）与字段缺失/类型损坏，拒绝将坏字段静默吞成空列表。
     */
    public static Timetable fromJsonStrict(JSONObject o) throws JSONException {
        if (o == null) throw new JSONException("课表对象为空");
        int ver = o.optInt("schemaVersion", 0);
        if (ver > SCHEMA_VERSION) {
            throw new JSONException("课表数据版本 " + ver + " 高于当前支持版本 " + SCHEMA_VERSION + "，请升级 App");
        }
        if (o.has("semester") && !o.isNull("semester") && o.optJSONObject("semester") == null) {
            throw new JSONException("课表学期信息格式损坏");
        }
        if (!o.has("courses") || o.isNull("courses")) {
            throw new JSONException("课表缺少 courses 字段");
        }
        JSONArray ca = o.optJSONArray("courses");
        if (ca == null) {
            throw new JSONException("课表 courses 字段不是数组");
        }
        for (int i = 0; i < ca.length(); i++) {
            JSONObject co = ca.optJSONObject(i);
            if (co == null) {
                throw new JSONException("第 " + (i + 1) + " 门课程格式损坏");
            }
            if (!(co.opt("name") instanceof String) || co.optString("name", "").trim().isEmpty()) {
                throw new JSONException("第 " + (i + 1) + " 门课程缺少有效名称");
            }
            if (!co.has("sessions") || co.isNull("sessions")) {
                throw new JSONException("课程「" + co.optString("name", "") + "」缺少 sessions 字段");
            }
            JSONArray sa = co.optJSONArray("sessions");
            if (sa == null) {
                throw new JSONException("课程「" + co.optString("name", "") + "」的 sessions 字段不是数组");
            }
            for (int j = 0; j < sa.length(); j++) {
                JSONObject so = sa.optJSONObject(j);
                if (so == null) {
                    throw new JSONException("课程「" + co.optString("name", "") + "」第 " + (j + 1) + " 个时段格式损坏");
                }
                Object dowObj = so.opt("dayOfWeek");
                if (!(dowObj instanceof Number)) {
                    throw new JSONException("课程「" + co.optString("name", "") + "」缺少有效星期");
                }
                int dow = ((Number) dowObj).intValue();
                if (((Number) dowObj).doubleValue() != dow || dow < 1 || dow > 7) {
                    throw new JSONException("课程「" + co.optString("name", "") + "」星期值超出 1–7：" + dow);
                }
                String ts = so.optString("timeStart", "").trim();
                String te = so.optString("timeEnd", "").trim();
                boolean hasAnyCustom = !ts.isEmpty() || !te.isEmpty();
                boolean validCustom = false;
                if (hasAnyCustom) {
                    int a = Session.minutesOf(ts);
                    int b = Session.minutesOf(te);
                    if (a < 0 || b <= a) {
                        throw new JSONException("课程「" + co.optString("name", "") + "」自定义起止时间无效");
                    }
                    validCustom = true;
                }
                if (!validCustom) {
                    Object ssObj = so.opt("startSection");
                    Object esObj = so.opt("endSection");
                    if (!(ssObj instanceof Number) || !(esObj instanceof Number)) {
                        throw new JSONException("课程「" + co.optString("name", "") + "」缺少有效节次");
                    }
                    int ss = ((Number) ssObj).intValue();
                    int es = ((Number) esObj).intValue();
                    if (((Number) ssObj).doubleValue() != ss || ((Number) esObj).doubleValue() != es
                            || ss < 1 || es < ss || es > com.ecut.campus.ScheduleSettings.MAX_SECTIONS) {
                        throw new JSONException("课程「" + co.optString("name", "") + "」节次范围无效：" + ss + "-" + es);
                    }
                }
                JSONArray listed = so.optJSONArray("weeks");
                String raw = so.optString("weeksRaw", "").trim();
                if ((listed == null || listed.length() == 0) && !raw.isEmpty() && !WeekRange.validImport(raw))
                    throw new JSONException("课程周次表达式无效：" + raw);
                if (so.has("weeks") && !so.isNull("weeks")) {
                    JSONArray wa = so.optJSONArray("weeks");
                    if (wa == null) {
                        throw new JSONException("课程「" + co.optString("name", "") + "」周次列表不是数组");
                    }
                    for (int k = 0; k < wa.length(); k++) {
                        Object wObj = wa.opt(k);
                        if (!(wObj instanceof Number)) {
                            throw new JSONException("课程「" + co.optString("name", "") + "」周次包含非数字项");
                        }
                        int w = ((Number) wObj).intValue();
                        if (((Number) wObj).doubleValue() != w || w < 1 || w > 60) {
                            throw new JSONException("课程「" + co.optString("name", "") + "」周次超出范围：" + w);
                        }
                    }
                } else if (so.optString("weeksRaw", "").trim().isEmpty()) {
                    throw new JSONException("课程「" + co.optString("name", "") + "」缺少周次信息");
                }
            }
        }
        if (o.has("adjusts") && !o.isNull("adjusts")) {
            JSONArray aa = o.optJSONArray("adjusts");
            if (aa == null) throw new JSONException("课表调整记录 adjusts 不是数组");
            for (int i = 0; i < aa.length(); i++) {
                if (aa.optJSONObject(i) == null) {
                    throw new JSONException("第 " + (i + 1) + " 条课表调整记录格式损坏");
                }
                validateAdjustment(aa.getJSONObject(i));
            }
        }
        return fromJson(o);
    }

    private static void validateAdjustment(JSONObject raw) throws JSONException {
        Adjust a = Adjust.fromJson(raw);
        if (Adjust.OFF.equals(a.type) || Adjust.MAKEUP.equals(a.type)) {
            if (!Dates.valid(a.date) || (Adjust.MAKEUP.equals(a.type) && !Dates.valid(a.fromDate)))
                throw new JSONException("放假或补课日期无效");
            return;
        }
        if (!Adjust.MOVE.equals(a.type) && !Adjust.CANCEL.equals(a.type))
            throw new JSONException("未知的课表调整类型");
        // 旧记录用 0 表示沿用原时段或整天停课，不允许越界值使原课消失。
        for (String key : new String[]{"week", "day", "start", "end", "toWeek", "toDay", "toStart", "toEnd"}) {
            if (!raw.has(key)) continue;
            Object value = raw.opt(key);
            int limit = switch (key) {
                case "week", "toWeek" -> WeekRange.MAX_WEEK;
                case "day", "toDay" -> 7;
                default -> com.ecut.campus.ScheduleSettings.MAX_SECTIONS;
            };
            if (!(value instanceof Number number) || number.intValue() != number.doubleValue()
                    || number.intValue() < 0 || number.intValue() > limit)
                throw new JSONException("课表调整字段无效：" + key);
        }
        if (a.week == 0 || (a.name.trim().isEmpty() && a.courseKey.trim().isEmpty())
                || (a.end > 0 && a.end < a.start)
                || (a.toEnd > 0 && (a.toStart == 0 || a.toEnd < a.toStart))
                || ((!a.toTimeStart.isEmpty() || !a.toTimeEnd.isEmpty()) && !a.hasToTime()))
            throw new JSONException("停调课的课程、周次或起止时间无效");
    }

    /** 按课程名查（调试用） */
    public Course findByName(String name) {
        for (Course c : courses) {
            if (name.equals(c.name)) return c;
        }
        return null;
    }

    /** 指定周、指定星期的所有时段 */
    public List<Course> coursesOn(int dayOfWeek, int week) {
        List<Course> out = new ArrayList<>();
        for (Course c : courses) {
            for (Session s : c.sessions) {
                if (s.dayOfWeek == dayOfWeek && s.isActive(week)) {
                    out.add(c);
                    break;
                }
            }
        }
        return out;
    }
}
