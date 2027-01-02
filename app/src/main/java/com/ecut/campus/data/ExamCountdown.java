package com.ecut.campus.data;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 考试倒计时、课表叠加、考前提醒调度（考前一天 + 考前一小时）纯 Java 模型。
 */
public final class ExamCountdown {

    private static final TimeZone CN_TZ = TimeZone.getTimeZone("Asia/Shanghai");
    private static final Pattern DATE = Pattern.compile(
            "(?<!\\d)(\\d{4})\\s*[-./年]\\s*(\\d{1,2})\\s*[-./月]\\s*(\\d{1,2})(?!\\d)日?");
    private static final Pattern ANY_CLOCK = Pattern.compile("(?<!\\d)(\\d{1,2})\\s*[:：]\\s*(\\d{2})(?!\\d)");
    public static final long ONE_DAY_MS = 24L * 60 * 60 * 1000;
    public static final long ONE_HOUR_MS = 60L * 60 * 1000;

    private ExamCountdown() {}

    public static final class Entry {
        public String name = "";
        public String code = "";
        public String timeRaw = "";
        public String room = "";
        public String seat = "";
        public String invigilator = "";
        /** yyyy-MM-dd，无日期或日期非法时为空。 */
        public String date = "";
        /** 当天起始/结束分钟数；无具体时刻时为 -1。 */
        public int startMin = -1;
        public int endMin = -1;
        /** 是否仅有开始时刻而无结束时刻（结束时间为推算参考，不代表确定结束）。 */
        public boolean endEstimated = false;
        /** 考试开始/结束本地时间戳（毫秒）；无日期时为 -1。 */
        public long startMillis = -1L;
        public long endMillis = -1L;

        public boolean hasDate() { return !date.isEmpty() && startMillis > 0; }
        /** 是否有确切开始时刻（包含仅有开始时刻的考试）。 */
        public boolean hasExactStart() { return hasDate() && startMin >= 0; }
        /** 是否有确切的起止时刻区间（排除无时刻或仅知开始时刻的估算）。 */
        public boolean hasClock() { return hasDate() && startMin >= 0 && endMin > startMin && !endEstimated; }

        /** 只以明确的考试时间替代课程。日期由调用方按课表或调课后的实际日期核对。 */
        public boolean replaces(String courseCode, String courseName, int start, int end) {
            if (!hasClock() || end <= start || startMin >= end || endMin <= start) return false;
            String c = courseCode == null ? "" : courseCode.trim();
            if (!c.isEmpty() && !code.trim().isEmpty()) return c.equalsIgnoreCase(code.trim());
            String normalized = CourseTodo.normalizeCourseKey(courseName);
            return !normalized.isEmpty() && normalized.equals(CourseTodo.normalizeCourseKey(name));
        }

        /** 组件与倒计时使用同一结束边界，推算时间不参与课程替代。 */
        public int displayEndMin() {
            if (hasClock()) return endMin;
            if (!hasExactStart() || endMillis <= startMillis) return -1;
            return startMin + (int) ((endMillis - startMillis) / 60_000L);
        }

        /** 稳定唯一标识（用于提醒去重与重查）。 */
        public String stableId() {
            return (code.isEmpty() ? name : code) + "|" + date + "|" + startMin + "|" + room;
        }
    }

    public static boolean replacesClass(List<Entry> exams, String ymd, String code, String name,
                                        int start, int end) {
        if (exams == null) return false;
        for (Entry ex : exams) {
            if (ex != null && ex.date.equals(ymd) && ex.replaces(code, name, start, end)) return true;
        }
        return false;
    }

    public static final class ReminderTrigger {
        public final Entry entry;
        public final long fireAtMillis;
        public final String leadLabel;

        public ReminderTrigger(Entry entry, long fireAtMillis, String leadLabel) {
            this.entry = entry;
            this.fireAtMillis = fireAtMillis;
            this.leadLabel = leadLabel;
        }
    }

    public static String cnYmd(long millis) {
        Calendar c = Calendar.getInstance(CN_TZ);
        c.setTimeInMillis(millis);
        return String.format(Locale.US, "%04d-%02d-%02d",
                c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    /** 从 SdjtuStudyStore 保存的考试数据对象（{term, exams:[...]}）解析出完整列表。 */
    public static List<Entry> parseAll(JSONObject examData) {
        List<Entry> out = new ArrayList<>();
        if (examData == null) return out;
        JSONArray arr = examData.optJSONArray("exams");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject row = arr.optJSONObject(i);
            if (row == null) continue;
            Entry e = parseOne(row);
            if (!e.name.isEmpty()) out.add(e);
        }
        out.sort(Comparator.comparingLong(e -> e.startMillis > 0 ? e.startMillis : Long.MAX_VALUE));
        return out;
    }

    public static Entry parseOne(JSONObject row) {
        Entry e = new Entry();
        if (row == null) return e;
        e.name = row.optString("name", "").trim();
        e.code = row.optString("code", "").trim();
        e.timeRaw = row.optString("time", "").trim();
        e.room = row.optString("room", "").trim();
        e.seat = row.optString("seat", "").trim();
        e.invigilator = row.optString("invigilator", "").trim();
        parseTimeInto(e);
        return e;
    }

    static void parseTimeInto(Entry e) {
        if (e.timeRaw.isEmpty()) return;
        Matcher dm = DATE.matcher(e.timeRaw);
        if (!dm.find()) return;
        int y = Integer.parseInt(dm.group(1));
        int m = Integer.parseInt(dm.group(2));
        int d = Integer.parseInt(dm.group(3));
        String candidateDate = String.format(Locale.US, "%04d-%02d-%02d", y, m, d);
        if (!Dates.valid(candidateDate)) return;
        e.date = candidateDate;

        // 严格扫描日期之后的时钟令牌：任一令牌小时/分钟越界（如 25:15）或结束早于等于开始，均视作时刻待定，不捏造时间
        String tail = e.timeRaw.substring(dm.end());
        Matcher cm = ANY_CLOCK.matcher(tail);
        List<Integer> clocks = new ArrayList<>();
        boolean invalidClock = e.timeRaw.contains("开考待定");
        while (cm.find()) {
            int hh = Integer.parseInt(cm.group(1));
            int mm = Integer.parseInt(cm.group(2));
            if (hh < 0 || hh > 23 || mm < 0 || mm > 59) {
                invalidClock = true;
                break;
            }
            clocks.add(hh * 60 + mm);
        }

        int sMin = -1, eMin = -1;
        boolean estimated = false;
        if (!invalidClock && !clocks.isEmpty()) {
            if (clocks.size() == 1) {
                sMin = clocks.get(0);
                estimated = true;
            } else {
                int first = clocks.get(0);
                int second = clocks.get(1);
                if (second > first) {
                    sMin = first;
                    eMin = second;
                }
            }
        }
        e.startMin = sMin;
        e.endMin = eMin;
        e.endEstimated = estimated;

        Calendar cal = Calendar.getInstance(CN_TZ, Locale.US);
        cal.clear();
        Calendar endCal = Calendar.getInstance(CN_TZ, Locale.US);
        endCal.clear();
        if (sMin >= 0) {
            cal.set(y, m - 1, d, sMin / 60, sMin % 60, 0);
            if (eMin > sMin) {
                endCal.set(y, m - 1, d, eMin / 60, eMin % 60, 0);
            } else {
                // 仅有开始时刻时按 +2 小时推算（允许自然跨午夜，严禁倒扣成早于开始时间）
                endCal.setTimeInMillis(cal.getTimeInMillis() + 2 * ONE_HOUR_MS);
            }
        } else {
            // 有日期但时刻待定：按全天边界计算，不伪造 09:00–11:00
            cal.set(y, m - 1, d, 0, 0, 0);
            endCal.set(y, m - 1, d, 0, 0, 0);
            endCal.add(Calendar.DAY_OF_YEAR, 1);
        }
        e.startMillis = cal.getTimeInMillis();
        e.endMillis = endCal.getTimeInMillis();
    }

    /** 倒计时短标签：已结束 / 进行中 / 剩 X 分 / 剩 1 小时 XX 分 / 剩 X 小时 / 明天 / 剩 N 天 / 待公布。 */
    public static String countdownLabel(Entry e, long nowMillis) {
        if (e == null || !e.hasDate()) return "待公布";
        if (!e.hasExactStart()) {
            if (nowMillis >= e.endMillis) return "已结束";
            int days = calendarDaysBetween(nowMillis, e.startMillis);
            if (days <= 0) return "今天 · 时间待定";
            if (days == 1) return "明天";
            return "剩 " + days + " 天";
        }
        if (nowMillis >= e.endMillis) return "已结束";
        if (nowMillis >= e.startMillis) return e.endEstimated ? "已开考" : "进行中";
        long diff = e.startMillis - nowMillis;
        if (diff < ONE_HOUR_MS) {
            return "剩 " + Math.max(1, (diff + 59_999L) / 60_000L) + " 分";
        }
        if (diff < 2 * ONE_HOUR_MS) {
            long totalMin = diff / 60_000L;
            long hrs = totalMin / 60L;
            long remMin = totalMin % 60L;
            return remMin > 0 ? ("剩 " + hrs + " 小时 " + remMin + " 分") : ("剩 " + hrs + " 小时");
        }
        if (diff < ONE_DAY_MS) {
            long hrs = diff / ONE_HOUR_MS;
            return hrs <= 6 ? "剩 " + hrs + " 小时" : (sameDay(nowMillis, e.startMillis) ? "今天" : "明天");
        }
        int days = calendarDaysBetween(nowMillis, e.startMillis);
        if (days <= 0) return "今天";
        if (days == 1) return "明天";
        return "剩 " + days + " 天";
    }

    /** 课表网格考试卡片底部的紧凑倒计时文案（单列宽度内不折行）。 */
    public static String shortBlockCountdown(Entry e, long nowMillis) {
        if (e == null || !e.hasDate()) return "";
        if (nowMillis >= e.endMillis) return "已结束";
        if (e.hasExactStart() && nowMillis >= e.startMillis) {
            return e.endEstimated ? "已开考" : "进行中";
        }
        int days = calendarDaysBetween(nowMillis, e.startMillis);
        if (days <= 0) {
            if (e.hasExactStart()) {
                long diff = e.startMillis - nowMillis;
                if (diff < ONE_HOUR_MS) {
                    return "剩 " + Math.max(1, (diff + 59_999L) / 60_000L) + " 分";
                }
                if (diff < 6 * ONE_HOUR_MS) {
                    return "剩 " + Math.max(1, diff / ONE_HOUR_MS) + " 小时";
                }
            }
            return "今天";
        }
        if (days == 1) return "明天";
        return "剩 " + days + " 天";
    }

    /** 考试安排页顶部统计汇总（待考 / 时间待定 / 已结束 + 下一场考试）。 */
    public static final class Summary {
        public final int total;
        public final int upcomingCount;
        public final int tbdCount;
        public final int finishedCount;
        public final Entry nextExam;

        public Summary(int total, int upcomingCount, int tbdCount, int finishedCount, Entry nextExam) {
            this.total = total;
            this.upcomingCount = upcomingCount;
            this.tbdCount = tbdCount;
            this.finishedCount = finishedCount;
            this.nextExam = nextExam;
        }
    }

    public static Summary summarize(List<Entry> list, long nowMillis) {
        if (list == null || list.isEmpty()) return new Summary(0, 0, 0, 0, null);
        int upcoming = 0, tbd = 0, finished = 0;
        Entry next = null;
        for (Entry e : list) {
            if (e == null) continue;
            if (!e.hasDate()) {
                tbd++;
            } else if (e.endMillis > nowMillis) {
                upcoming++;
                if (next == null || e.startMillis < next.startMillis) {
                    next = e;
                }
            } else {
                finished++;
            }
        }
        return new Summary(upcoming + tbd + finished, upcoming, tbd, finished, next);
    }

    /** 考试卡片时间行统一格式：如「1月4日 周一 · 08:30-10:00」。 */
    public static String formatExamTime(Entry e) {
        if (e == null) return "";
        if (!e.hasDate()) return e.timeRaw.isEmpty() ? "考试时间待公布" : e.timeRaw;
        String md = Dates.md(e.date);
        String wd = Dates.cnDay(Dates.dayOfWeek(e.date));
        StringBuilder sb = new StringBuilder(md);
        if (!wd.isEmpty()) sb.append(' ').append(wd);
        if (e.hasClock()) {
            sb.append(" · ")
                    .append(Timetable.Session.formatHm(e.startMin))
                    .append('-')
                    .append(Timetable.Session.formatHm(e.endMin));
        } else if (e.hasExactStart()) {
            sb.append(" · ").append(Timetable.Session.formatHm(e.startMin)).append(" 起");
        } else {
            sb.append(" · 时间待定");
        }
        return sb.toString();
    }

    /** 考试统计卡片底部的「下一场」摘要行。 */
    public static String formatNextExamSummary(Entry e) {
        if (e == null) return "";
        StringBuilder sb = new StringBuilder(e.name);
        String time = formatExamTime(e);
        if (!time.isEmpty()) sb.append(" · ").append(time);
        if (!e.room.isEmpty()) sb.append(" · ").append(e.room);
        if (!e.seat.isEmpty()) sb.append(" 座").append(e.seat);
        return sb.toString();
    }

    /** 小组件顶部/空档展示的近期考试短提示（withinDays 天内）。 */
    public static String upcomingBanner(List<Entry> list, long nowMillis, int withinDays) {
        if (list == null || list.isEmpty()) return "";
        long horizon = nowMillis + Math.max(1, withinDays) * ONE_DAY_MS;
        for (Entry e : list) {
            if (!e.hasDate() || e.endMillis <= nowMillis) continue;
            if (e.startMillis <= horizon) {
                return "考试 · " + e.name + "（" + countdownLabel(e, nowMillis) + "）";
            }
            break;
        }
        return "";
    }

    /** 触发条目的唯一去重键（精确到单场考试与具体触发时刻）。 */
    public static String triggerKey(ReminderTrigger t) {
        if (t == null || t.entry == null) return "";
        return t.fireAtMillis + "|" + t.entry.stableId();
    }

    /**
     * 扫描整个延迟补发窗口 (windowStartMs, nowMs] 内所有尚未送达的考试提醒；
     * 若窗口内存在未送达项，则全部返回以统一补发（不跳过后一场）；
     * 否则返回 nowMs 之后最早触发时刻的全部提醒。
     */
    public static List<ReminderTrigger> pendingRemindersInWindow(
            List<Entry> list, long windowStartMs, long nowMs, java.util.Set<String> deliveredKeys) {
        if (list == null || list.isEmpty()) return Collections.emptyList();
        List<ReminderTrigger> dueNow = new ArrayList<>();
        List<ReminderTrigger> next = new ArrayList<>();
        long earliest = Long.MAX_VALUE;
        for (Entry e : list) {
            if (e == null || !e.hasExactStart() || e.endMillis <= nowMs) continue;
            long[] fires = {e.startMillis - ONE_DAY_MS, e.startMillis - ONE_HOUR_MS};
            String[] labels = {"明天考试", "1 小时后考试"};
            for (int k = 0; k < fires.length; k++) {
                long fireAt = fires[k];
                if (fireAt <= windowStartMs && fireAt <= nowMs) continue;
                ReminderTrigger t = new ReminderTrigger(e, fireAt, labels[k]);
                if (deliveredKeys != null && deliveredKeys.contains(triggerKey(t))) continue;
                if (fireAt <= nowMs) {
                    dueNow.add(t);
                } else if (fireAt <= earliest) {
                    if (fireAt < earliest) next.clear();
                    earliest = fireAt;
                    next.add(t);
                }
            }
        }
        if (!dueNow.isEmpty()) {
            dueNow.sort(Comparator.comparingLong((ReminderTrigger t) -> t.entry.startMillis)
                    .thenComparingLong(t -> t.fireAtMillis));
            return dueNow;
        }
        return next;
    }

    public static final class NotificationText {
        public final String title;
        public final String body;

        public NotificationText(String title, String body) {
            this.title = title;
            this.body = body;
        }
    }

    /**
     * 格式化考试提醒通知文案：
     * - 仅当所有考试具有完全相同的开考时刻（同日同时分）时才共用开考时间与倒计时标题；
     * - 不同开考时刻（例如相隔 23 小时的两场考试分别命中考前1小时与考前24小时）逐条标注各自日期、时间与倒计时。
     */
    public static NotificationText formatReminderNotification(List<Entry> matched, long nowMillis) {
        if (matched == null || matched.isEmpty()) return new NotificationText("", "");
        List<Entry> sorted = new ArrayList<>(matched);
        sorted.sort(Comparator.comparingLong(e -> e.startMillis));
        if (sorted.size() == 1) {
            Entry e = sorted.get(0);
            String startHm = Timetable.Session.formatHm(e.startMin);
            String cd = countdownLabel(e, nowMillis);
            String title = startHm + " 开考（" + cd + "）：" + e.name;
            StringBuilder body = new StringBuilder();
            if (!e.timeRaw.isEmpty()) body.append(e.timeRaw);
            if (!e.room.isEmpty()) {
                if (body.length() > 0) body.append(" · ");
                body.append("考场 ").append(e.room);
            }
            if (!e.seat.isEmpty()) {
                if (body.length() > 0) body.append(" · ");
                body.append("座位号 ").append(e.seat);
            }
            if (!e.invigilator.isEmpty()) {
                if (body.length() > 0) body.append(" · ");
                body.append("监考 ").append(e.invigilator);
            }
            return new NotificationText(title, body.toString());
        }

        long firstStart = sorted.get(0).startMillis;
        boolean allSameStart = true;
        for (int i = 1; i < sorted.size(); i++) {
            if (sorted.get(i).startMillis != firstStart) {
                allSameStart = false;
                break;
            }
        }

        StringBuilder body = new StringBuilder();
        if (allSameStart) {
            Entry first = sorted.get(0);
            String startHm = Timetable.Session.formatHm(first.startMin);
            String cd = countdownLabel(first, nowMillis);
            String title = startHm + " 共 " + sorted.size() + " 场考试（" + cd + "）";
            for (Entry e : sorted) {
                if (body.length() > 0) body.append('\n');
                body.append("· ").append(e.name);
                if (!e.room.isEmpty()) body.append(" · 考场 ").append(e.room);
                if (!e.seat.isEmpty()) body.append(" · 座").append(e.seat);
            }
            return new NotificationText(title, body.toString());
        }

        String title = "你有 " + sorted.size() + " 项考试提醒";
        for (Entry e : sorted) {
            if (body.length() > 0) body.append('\n');
            int days = calendarDaysBetween(nowMillis, e.startMillis);
            String dayTag = days == 0 ? "今天" : (days == 1 ? "明天" : Dates.md(e.date));
            String startHm = Timetable.Session.formatHm(e.startMin);
            String cd = countdownLabel(e, nowMillis);
            body.append("· ").append(dayTag).append(' ').append(startHm)
                    .append(' ').append(e.name).append("（").append(cd).append("）");
            if (!e.room.isEmpty()) body.append(" · ").append(e.room);
            if (!e.seat.isEmpty()) body.append(" · 座").append(e.seat);
        }
        return new NotificationText(title, body.toString());
    }

    /** 找出下一次应触发的考试提醒（首条；无确切开考时刻的待定考试不发小时级提醒）。 */
    public static ReminderTrigger nextReminder(List<Entry> list, long nowMillis) {
        List<ReminderTrigger> batch = nextReminders(list, nowMillis);
        return batch.isEmpty() ? null : batch.get(0);
    }

    /** 找出下一次最早触发时刻的全部考试提醒（支持同刻多场考试一并提醒，不漏报）。 */
    public static List<ReminderTrigger> nextReminders(List<Entry> list, long nowMillis) {
        return pendingRemindersInWindow(list, nowMillis, nowMillis, null);
    }

    /** 找出落在指定学期第 week 周的考试列表（供课表网格叠加显示）。 */
    public static List<Entry> examsInWeek(List<Entry> list, String semesterStartDate, int week) {
        if (list == null || list.isEmpty() || !Dates.valid(semesterStartDate) || week < 1) {
            return Collections.emptyList();
        }
        List<Entry> out = new ArrayList<>();
        for (Entry e : list) {
            if (!e.hasDate()) continue;
            if (Dates.weekOf(semesterStartDate, e.date) == week) {
                out.add(e);
            }
        }
        return out;
    }

    /**
     * 按考试时间轴排序：进行中 / 未考（最近在前） → 时间待公布 → 已结束（最近考完在前）。
     */
    public static List<Entry> sortTimeline(List<Entry> list, long nowMillis) {
        List<Entry> upcoming = new ArrayList<>();
        List<Entry> tbd = new ArrayList<>();
        List<Entry> finished = new ArrayList<>();
        if (list != null) {
            for (Entry e : list) {
                if (e == null) continue;
                if (!e.hasDate()) tbd.add(e);
                else if (e.endMillis > nowMillis) upcoming.add(e);
                else finished.add(e);
            }
        }
        upcoming.sort(Comparator.comparingLong(e -> e.startMillis));
        finished.sort((a, b) -> Long.compare(b.startMillis, a.startMillis));
        List<Entry> out = new ArrayList<>(upcoming.size() + tbd.size() + finished.size());
        out.addAll(upcoming);
        out.addAll(tbd);
        out.addAll(finished);
        return out;
    }

    /**
     * 找出时间轴中最近一场尚未结束的考试下标；无未考项返回 -1。
     * 考试页仅对此项使用朱砂色（确保整屏朱砂 ≤ 2 处）。
     */
    public static int nearestUpcomingIndex(List<Entry> sorted, long nowMillis) {
        if (sorted == null) return -1;
        for (int i = 0; i < sorted.size(); i++) {
            Entry e = sorted.get(i);
            if (e != null && e.hasDate() && e.endMillis > nowMillis) return i;
        }
        return -1;
    }

    private static boolean sameDay(long a, long b) {
        Calendar ca = Calendar.getInstance(CN_TZ, Locale.US);
        ca.setTimeInMillis(a);
        Calendar cb = Calendar.getInstance(CN_TZ, Locale.US);
        cb.setTimeInMillis(b);
        return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR)
                && ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR);
    }

    private static int calendarDaysBetween(long fromMs, long toMs) {
        Calendar a = Calendar.getInstance(CN_TZ, Locale.US);
        a.setTimeInMillis(fromMs);
        a.set(Calendar.HOUR_OF_DAY, 0);
        a.set(Calendar.MINUTE, 0);
        a.set(Calendar.SECOND, 0);
        a.set(Calendar.MILLISECOND, 0);
        Calendar b = Calendar.getInstance(CN_TZ, Locale.US);
        b.setTimeInMillis(toMs);
        b.set(Calendar.HOUR_OF_DAY, 0);
        b.set(Calendar.MINUTE, 0);
        b.set(Calendar.SECOND, 0);
        b.set(Calendar.MILLISECOND, 0);
        return (int) Math.round((b.getTimeInMillis() - a.getTimeInMillis()) / (double) ONE_DAY_MS);
    }
}
