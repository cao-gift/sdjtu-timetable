package com.ecut.campus.data;

import com.ecut.campus.ScheduleSettings;
import com.ecut.campus.WeekMath;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

/**
 * 课表 / 考试安排 → ICS（RFC 5545）文本。
 * 统一使用标准 UTC 绝对时间戳（yyyyMMdd'T'HHmmss'Z'），避免国产系统日历对 TZID/VTIMEZONE 解析缺失导致日期丢失或冲突；
 * 全部事件按日期时间升序排列、去重，并生成确定性 UID 避免重复导入产生冲突。
 */
public final class IcsExporter {

    private static final TimeZone CN_TZ = TimeZone.getTimeZone("Asia/Shanghai");
    private static final TimeZone UTC_TZ = TimeZone.getTimeZone("UTC");

    private IcsExporter() {}

    /** 展开后的单节具体日程（同时供 .ics 导出与系统日历直写共用）。 */
    public static final class CalendarEvent {
        public final String ymd;
        public final int startMinutes;
        public final int endMinutes;
        public final long startMillis;
        public final long endMillis;
        public final String summary;
        public final String location;
        public final String description;

        CalendarEvent(String ymd, int startMinutes, int endMinutes, String summary, String location, String description) {
            this.ymd = ymd;
            this.startMinutes = startMinutes;
            this.endMinutes = endMinutes;
            this.startMillis = toCnMillis(ymd, startMinutes);
            this.endMillis = toCnMillis(ymd, endMinutes);
            this.summary = summary;
            this.location = location;
            this.description = description;
        }
    }

    /** 展开整学期全部课程事件（自动应用法定调休、放假、停课、调课），按时间升序排列。 */
    public static List<CalendarEvent> collectEvents(Timetable t, ScheduleSettings schedule) {
        return collectEvents(t, schedule, Collections.emptyList());
    }

    public static List<CalendarEvent> collectEvents(Timetable t, ScheduleSettings schedule,
                                                     List<ExamCountdown.Entry> exams) {
        List<CalendarEvent> events = new ArrayList<>();
        if (t == null || t.semester == null) return events;
        String start = WeekMath.normalizeToMonday(t.semester.startDate);
        if (start.isEmpty() || !Dates.valid(start)) return events;
        int totalWeeks = SemesterMetaPolicy.clampWeeks(t.semester.totalWeeks);
        // 若课程或调课周次超过学期默认总周数（如第 21-30 周），同步纳入日历导出范围
        for (Timetable.Course c : t.courses) {
            if (c == null || c.sessions == null) continue;
            for (Timetable.Session s : c.sessions) {
                if (s == null || s.weeks == null) continue;
                for (int w : s.weeks) {
                    if (w > totalWeeks && w <= WeekRange.MAX_WEEK) totalWeeks = w;
                }
            }
        }
        if (t.adjusts != null) {
            for (Timetable.Adjust a : t.adjusts) {
                if (a != null && a.toWeek > totalWeeks && a.toWeek <= WeekRange.MAX_WEEK) {
                    totalWeeks = a.toWeek;
                }
            }
        }
        ScheduleSettings sched = schedule != null ? schedule : ScheduleSettings.createDefault();

        Set<String> seen = new HashSet<>();
        for (int week = 1; week <= totalWeeks; week++) {
            WeekOverlay ov = WeekOverlay.build(t, start, week);
            for (Timetable.Course c : t.courses) {
                for (Timetable.Session s : c.sessions) {
                    if (s.dayOfWeek < 1 || s.dayOfWeek > 7) continue;
                    // 未确认周次（weeks 为空）禁止自动展开成整学期日历事件
                    if (s.weeks == null || s.weeks.isEmpty() || !s.weeks.contains(week)) continue;
                    if (ov.cancelled.containsKey(s)) continue;
                    collectEvent(events, seen, start, sched, exams, week, c, s);
                }
            }
            for (WeekOverlay.Extra ex : ov.extras) {
                if (ex.session.dayOfWeek < 1 || ex.session.dayOfWeek > 7) continue;
                collectEvent(events, seen, start, sched, exams, week, ex.course, ex.session);
            }
        }

        Collections.sort(events, Comparator
                .comparing((CalendarEvent e) -> e.ymd)
                .thenComparingInt(e -> e.startMinutes)
                .thenComparingInt(e -> e.endMinutes)
                .thenComparing(e -> e.summary)
                .thenComparing(e -> e.location));
        return events;
    }

    /** 生成整学期 ICS 文本；无开学日期时返回 null（由调用方提示）。 */
    public static String export(Timetable t, ScheduleSettings schedule, String semesterLabel) {
        if (t == null || t.semester == null) return null;
        String start = WeekMath.normalizeToMonday(t.semester.startDate);
        if (start.isEmpty() || !Dates.valid(start)) return null;
        List<CalendarEvent> events = collectEvents(t, schedule);

        StringBuilder sb = new StringBuilder();
        sb.append("BEGIN:VCALENDAR\r\n");
        sb.append("VERSION:2.0\r\n");
        sb.append("PRODID:-//LvLv//Timetable//CN\r\n");
        sb.append("CALSCALE:GREGORIAN\r\n");
        sb.append("METHOD:PUBLISH\r\n");
        appendLine(sb, "X-WR-CALNAME:" + escape(semesterLabel));
        sb.append("X-WR-TIMEZONE:Asia/Shanghai\r\n");

        String stamp = nowUtcStamp();
        String semTag = safeUidPart(t.semester.id);
        Map<String, Integer> uidCounts = new HashMap<>();

        for (CalendarEvent e : events) {
            String dtStart = toUtcStamp(e.ymd, e.startMinutes);
            String dtEnd = toUtcStamp(e.ymd, e.endMinutes);
            String baseUid = "lvlv-" + semTag + "-" + e.ymd.replace("-", "")
                    + "-" + hm(e.startMinutes) + "-" + hm(e.endMinutes)
                    + "-" + stableHash(e.summary + "|" + e.location);
            int seq = uidCounts.getOrDefault(baseUid, 0);
            uidCounts.put(baseUid, seq + 1);
            String uid = (seq == 0 ? baseUid : baseUid + "-" + seq) + "@ecut.campus";

            sb.append("BEGIN:VEVENT\r\n");
            appendLine(sb, "UID:" + uid);
            sb.append("DTSTAMP:").append(stamp).append("\r\n");
            sb.append("DTSTART:").append(dtStart).append("\r\n");
            sb.append("DTEND:").append(dtEnd).append("\r\n");
            appendLine(sb, "SUMMARY:" + escape(e.summary));
            if (!e.location.isEmpty()) appendLine(sb, "LOCATION:" + escape(e.location));
            if (!e.description.isEmpty()) appendLine(sb, "DESCRIPTION:" + escape(e.description));
            sb.append("STATUS:CONFIRMED\r\n");
            sb.append("SEQUENCE:0\r\n");
            sb.append("END:VEVENT\r\n");
        }
        sb.append("END:VCALENDAR\r\n");
        return sb.toString();
    }

    private static void collectEvent(List<CalendarEvent> out, Set<String> seen, String start,
                                     ScheduleSettings sched, List<ExamCountdown.Entry> exams, int week,
                                     Timetable.Course c, Timetable.Session s) {
        String ymd = Dates.dateOf(start, week, s.dayOfWeek);
        if (!Dates.valid(ymd)) return;

        if (!s.hasCustomTime() && (s.startSection < 1 || s.endSection < s.startSection
                || s.endSection > ScheduleSettings.MAX_SECTIONS)) return;
        int secStart = Math.max(1, Math.min(ScheduleSettings.MAX_SECTIONS, s.startSection));
        int secEnd = Math.max(secStart, Math.min(ScheduleSettings.MAX_SECTIONS, s.endSection));
        int startMinutes = s.hasCustomTime()
                ? Timetable.Session.minutesOf(s.timeStart) : sched.startMinutes(secStart);
        int endMinutes = s.hasCustomTime()
                ? Timetable.Session.minutesOf(s.timeEnd) : sched.endMinutes(secEnd);
        if (endMinutes <= startMinutes) {
            endMinutes = startMinutes + 45;
        }

        String summary = c.name == null ? "" : c.name.trim();
        String loc = s.location == null ? "" : s.location.trim();
        if (ExamCountdown.replacesClass(exams, ymd, c.code, summary, startMinutes, endMinutes)) return;
        String teacher = s.teacherFor(week, c.teacher).trim();
        String dedupeKey = ymd + "|" + startMinutes + "|" + endMinutes + "|" + summary + "|" + loc
                + "|" + c.code + "|" + teacher;
        if (!seen.add(dedupeKey)) return;

        String weekNote = "第 " + week + " 周 " + Dates.cnDay(s.dayOfWeek);
        String desc = teacher.isEmpty() ? weekNote : (weekNote + " · " + teacher);
        out.add(new CalendarEvent(ymd, startMinutes, endMinutes, summary, loc, desc));
    }

    /** 将东八区 (yyyy-MM-dd, 当日分钟数，支持 ≥1440 自然跨午夜) 转为 Epoch 毫秒。 */
    static long toCnMillis(String ymd, int minutes) {
        String[] parts = ymd.split("-");
        int year = Integer.parseInt(parts[0]);
        int month = Integer.parseInt(parts[1]) - 1;
        int day = Integer.parseInt(parts[2]);
        int safe = Math.max(0, minutes);
        int extraDays = safe / (24 * 60);
        int remMin = safe % (24 * 60);
        Calendar cal = Calendar.getInstance(CN_TZ, Locale.US);
        cal.clear();
        cal.set(year, month, day, remMin / 60, remMin % 60, 0);
        if (extraDays > 0) cal.add(Calendar.DAY_OF_YEAR, extraDays);
        return cal.getTimeInMillis();
    }

    /** 将东八区 (yyyy-MM-dd, 当日分钟数，支持 ≥1440 自然跨午夜) 转为 RFC 5545 标准 UTC 时间戳 yyyyMMdd'T'HHmmss'Z'。 */
    static String toUtcStamp(String ymd, int minutes) {
        long ms = toCnMillis(ymd, minutes);
        SimpleDateFormat fmt = new SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US);
        fmt.setTimeZone(UTC_TZ);
        return fmt.format(new Date(ms));
    }

    private static String nowUtcStamp() {
        SimpleDateFormat stampFmt = new SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US);
        stampFmt.setTimeZone(UTC_TZ);
        return stampFmt.format(new Date());
    }

    private static String hm(int minutes) {
        int m = Math.max(0, minutes);
        return String.format(Locale.US, "%02d%02d", m / 60, m % 60);
    }

    /** RFC 5545 §3.1 75-octet UTF-8 折行（不在多字节 UTF-8 字符中间截断）。 */
    static void appendLine(StringBuilder sb, String line) {
        if (line == null || line.isEmpty()) {
            sb.append("\r\n");
            return;
        }
        int bytesInLine = 0;
        for (int i = 0; i < line.length(); ) {
            int cp = line.codePointAt(i);
            int charLen = Character.charCount(cp);
            int utf8Bytes = cp <= 0x7F ? 1 : (cp <= 0x7FF ? 2 : (cp <= 0xFFFF ? 3 : 4));
            if (bytesInLine > 0 && bytesInLine + utf8Bytes > 75) {
                sb.append("\r\n ");
                bytesInLine = 1;
            }
            sb.appendCodePoint(cp);
            bytesInLine += utf8Bytes;
            i += charLen;
        }
        sb.append("\r\n");
    }

    private static String safeUidPart(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "sem";
        String cleaned = raw.trim().replaceAll("[^A-Za-z0-9_-]", "");
        return cleaned.isEmpty() ? "sem" : cleaned;
    }

    private static String stableHash(String s) {
        long h = 0xcbf29ce484222325L;
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            h ^= (b & 0xffL);
            h *= 0x100000001b3L;
        }
        return Long.toHexString(h & 0xffffffffL);
    }

    static String escape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace(";", "\\;")
                .replace(",", "\\,")
                .replace("\r\n", "\\n")
                .replace("\r", "\\n")
                .replace("\n", "\\n");
    }

    /** 将考试安排导出为标准 ICS 日历文本（仅含明确开考时刻的考试，带考前一天与考前一小时 VALARM 提醒）。 */
    public static String exportExams(List<ExamCountdown.Entry> exams, String calendarName) {
        if (exams == null || exams.isEmpty()) return null;
        List<ExamCountdown.Entry> valid = new ArrayList<>();
        for (ExamCountdown.Entry e : exams) {
            if (e != null && e.hasExactStart() && Dates.valid(e.date)) valid.add(e);
        }
        if (valid.isEmpty()) return null;
        Collections.sort(valid, Comparator
                .comparing((ExamCountdown.Entry e) -> e.date)
                .thenComparingInt(e -> e.startMin)
                .thenComparing(e -> e.name == null ? "" : e.name));

        StringBuilder sb = new StringBuilder();
        sb.append("BEGIN:VCALENDAR\r\n");
        sb.append("VERSION:2.0\r\n");
        sb.append("PRODID:-//LvLv//Exams//CN\r\n");
        sb.append("CALSCALE:GREGORIAN\r\n");
        sb.append("METHOD:PUBLISH\r\n");
        appendLine(sb, "X-WR-CALNAME:" + escape(calendarName == null || calendarName.isEmpty()
                ? "考试安排 · 驴驴课表" : calendarName));
        sb.append("X-WR-TIMEZONE:Asia/Shanghai\r\n");

        String stamp = nowUtcStamp();
        Map<String, Integer> uidCounts = new HashMap<>();
        for (ExamCountdown.Entry e : valid) {
            int st = e.startMin;
            int en = e.endMin > st ? e.endMin : (st + 120);
            String d = e.date.replace("-", "");
            String baseUid = "lvlv-exam-" + d + "-" + hm(st) + "-" + stableHash(e.name + "|" + e.room);
            int seq = uidCounts.getOrDefault(baseUid, 0);
            uidCounts.put(baseUid, seq + 1);
            String uid = (seq == 0 ? baseUid : baseUid + "-" + seq) + "@ecut.campus";

            sb.append("BEGIN:VEVENT\r\n");
            appendLine(sb, "UID:" + uid);
            sb.append("DTSTAMP:").append(stamp).append("\r\n");
            sb.append("DTSTART:").append(toUtcStamp(e.date, st)).append("\r\n");
            sb.append("DTEND:").append(toUtcStamp(e.date, en)).append("\r\n");
            appendLine(sb, "SUMMARY:" + escape("[考试] " + e.name));
            if (!e.room.isEmpty()) appendLine(sb, "LOCATION:" + escape(e.room));
            StringBuilder desc = new StringBuilder();
            if (e.endEstimated) desc.append("结束时间未公布（按 2 小时估算）");
            if (!e.seat.isEmpty()) {
                if (desc.length() > 0) desc.append(" · ");
                desc.append("座位号：").append(e.seat);
            }
            if (!e.invigilator.isEmpty()) {
                if (desc.length() > 0) desc.append(" · ");
                desc.append("监考老师：").append(e.invigilator);
            }
            if (!e.code.isEmpty()) {
                if (desc.length() > 0) desc.append(" · ");
                desc.append("课程号：").append(e.code);
            }
            if (desc.length() > 0) appendLine(sb, "DESCRIPTION:" + escape(desc.toString()));
            sb.append("STATUS:CONFIRMED\r\n");
            sb.append("SEQUENCE:0\r\n");
            // 考前一天提醒
            sb.append("BEGIN:VALARM\r\nACTION:DISPLAY\r\nTRIGGER:-P1D\r\n");
            appendLine(sb, "DESCRIPTION:" + escape("明天考试：" + e.name));
            sb.append("END:VALARM\r\n");
            // 考前一小时提醒
            sb.append("BEGIN:VALARM\r\nACTION:DISPLAY\r\nTRIGGER:-PT1H\r\n");
            appendLine(sb, "DESCRIPTION:" + escape("1小时后考试：" + e.name));
            sb.append("END:VALARM\r\n");
            sb.append("END:VEVENT\r\n");
        }
        sb.append("END:VCALENDAR\r\n");
        return sb.toString();
    }
}
