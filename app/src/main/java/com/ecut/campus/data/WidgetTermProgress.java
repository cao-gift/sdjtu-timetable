package com.ecut.campus.data;

import com.ecut.campus.ScheduleSettings;

import java.util.List;

/**
 * #07 桌面小组件「学期进度」纯 Java 统计模型（无 Android 依赖，便于 JVM 单测）。
 *
 * 支持 6 种可切换统计模式（遵循 Gauge 刻度仪表风格）：
 * 0 = 学期时间进度
 * 1 = 本周上课进度
 * 2 = 今日课程进度
 * 3 = 已完成课时占比
 * 4 = 距离放假天数
 * 5 = 距离毕业天数
 */
public final class WidgetTermProgress {

    public static final int MODE_TERM = 0;
    public static final int MODE_WEEK = 1;
    public static final int MODE_TODAY = 2;
    public static final int MODE_HOURS = 3;
    public static final int MODE_VACATION = 4;
    public static final int MODE_GRADUATION = 5;
    public static final int MODE_COUNT = 6;

    public static final String[] MODE_NAMES = {
            "学期进度", "本周进度", "今日进度", "课时占比", "距离放假", "距离毕业"
    };

    private WidgetTermProgress() {}

    public static final class Snapshot {
        public int mode = MODE_TERM;
        public String title = "学期进度";
        /** 0..100 刻度进度百分比。 */
        public int percent = 0;
        /** 2×2 环形中央大号等宽读数（如 "90%" 或 "14天"）。 */
        public String bigReadout = "0%";
        /** 2×2 下方主行（如 "第 18 / 20 周"）。 */
        public String line1 = "";
        /** 2×2 下方副行（如 "剩余 14 天"）。 */
        public String line2 = "";
        /** 4×1 刻度条左侧短标签（如 "第18周"）。 */
        public String barLeft = "";
        /** 4×1 刻度条右侧短标签（如 "90%"）。 */
        public String barRight = "";
        public boolean urgent = false;
    }

    public static int clampMode(int mode) {
        return ((mode % MODE_COUNT) + MODE_COUNT) % MODE_COUNT;
    }

    public static Snapshot build(int mode,
                                 Timetable timetable,
                                 String semesterStart,
                                 int storedTotalWeeks,
                                 String todayYmd,
                                 List<DayPlan.Item> todayItems,
                                 int nowMin,
                                 String graduationDate) {
        return build(mode, timetable, semesterStart, storedTotalWeeks, todayYmd, todayItems,
                nowMin, graduationDate, null);
    }

    /** 完整作息表版：课时占比与本周进度严格按实际生效课表（含调课/停课/补课/节假日/自定义时间与当日已结束课程）统计（#136）。 */
    public static Snapshot build(int mode,
                                 Timetable timetable,
                                 String semesterStart,
                                 int storedTotalWeeks,
                                 String todayYmd,
                                 List<DayPlan.Item> todayItems,
                                 int nowMin,
                                 String graduationDate,
                                 ScheduleSettings schedule) {
        ScheduleSettings sched = schedule != null ? schedule : ScheduleSettings.createDefault();
        int m = clampMode(mode);
        Snapshot s = new Snapshot();
        s.mode = m;
        s.title = MODE_NAMES[m];

        int totalWeeks = Math.max(1, storedTotalWeeks <= 0 ? 20 : storedTotalWeeks);
        boolean validStart = Dates.valid(semesterStart) && Dates.valid(todayYmd);
        int curWeek = validStart ? Dates.weekOf(semesterStart, todayYmd) : 0;
        long totalDays = totalWeeks * 7L;
        long elapsedDays = validStart ? (Dates.epochDay(todayYmd) - Dates.epochDay(semesterStart)) : 0L;

        if (m == MODE_TERM) {
            if (!validStart) {
                s.bigReadout = "--";
                s.line1 = "未设开学日期";
                s.line2 = "点击校准开学日";
                s.barLeft = "学期进度";
                s.barRight = "--";
                return s;
            }
            if (elapsedDays < 0) {
                int before = (int) (-elapsedDays);
                s.percent = 0;
                s.bigReadout = "0%";
                s.line1 = "距开学 " + before + " 天";
                s.line2 = "共 " + totalWeeks + " 周";
                s.barLeft = "未开学";
                s.barRight = "剩" + before + "天";
                return s;
            }
            long clampedElapsed = Math.min(totalDays, elapsedDays + 1);
            int pct = (int) Math.min(100, Math.round(clampedElapsed * 100.0 / totalDays));
            int remDays = (int) Math.max(0, totalDays - clampedElapsed);
            int dispWeek = Math.max(1, Math.min(totalWeeks, curWeek));
            s.percent = pct;
            s.bigReadout = pct + "%";
            s.line1 = "第 " + dispWeek + " / " + totalWeeks + " 周";
            s.line2 = remDays > 0 ? ("剩余 " + remDays + " 天") : "本学期已结束";
            s.barLeft = "第" + dispWeek + "周";
            s.barRight = pct + "%";
            s.urgent = remDays > 0 && remDays <= 14;
            return s;
        }

        if (m == MODE_WEEK) {
            int done = 0, total = 0;
            int todayDow = Dates.valid(todayYmd) ? Dates.dayOfWeek(todayYmd) : 1;
            if (timetable != null && curWeek >= 1) {
                WeekOverlay ov = WeekOverlay.build(timetable, semesterStart, curWeek);
                for (Timetable.Course c : timetable.courses) {
                    for (Timetable.Session ses : c.sessions) {
                        if (!ses.isActive(curWeek) || ov.cancelled.containsKey(ses)) continue;
                        total++;
                        if (ses.dayOfWeek < todayDow) done++;
                    }
                }
                for (WeekOverlay.Extra ex : ov.extras) {
                    total++;
                    if (ex.session.dayOfWeek < todayDow) done++;
                }
            }
            // 加上今天已结束的课数
            if (todayItems != null) {
                for (DayPlan.Item it : todayItems) {
                    if (it.endMin <= nowMin) done++;
                }
            }
            done = Math.min(done, total);
            int pct = total <= 0 ? 100 : Math.round(done * 100f / total);
            s.percent = pct;
            s.bigReadout = pct + "%";
            s.line1 = "本周 " + done + " / " + total + " 节次";
            s.line2 = total <= 0 ? "本周暂无排课" : ("还剩 " + (total - done) + " 次课");
            s.barLeft = "本周课程";
            s.barRight = done + "/" + total;
            return s;
        }

        if (m == MODE_TODAY) {
            int total = todayItems == null ? 0 : todayItems.size();
            int done = 0;
            if (todayItems != null) {
                for (DayPlan.Item it : todayItems) {
                    if (it.endMin <= nowMin) done++;
                }
            }
            int pct = total <= 0 ? 100 : Math.round(done * 100f / total);
            s.percent = pct;
            s.bigReadout = total <= 0 ? "休" : (pct + "%");
            s.line1 = total <= 0 ? "今日无课" : ("已上 " + done + " / " + total + " 门");
            s.line2 = total <= 0 ? "好好休息" : (done >= total ? "今日课程已结束" : ("剩余 " + (total - done) + " 门"));
            s.barLeft = "今日课程";
            s.barRight = total <= 0 ? "无课" : (done + "/" + total);
            return s;
        }

        if (m == MODE_HOURS) {
            int totalSessions = 0;
            int doneSessions = 0;
            int todayDow = Dates.valid(todayYmd) ? Dates.dayOfWeek(todayYmd) : 1;
            if (timetable != null) {
                for (int w = 1; w <= totalWeeks; w++) {
                    WeekOverlay ov = validStart
                            ? WeekOverlay.build(timetable, semesterStart, w)
                            : WeekOverlay.empty(w);
                    for (Timetable.Course c : timetable.courses) {
                        for (Timetable.Session ses : c.sessions) {
                            if (!ses.isActive(w) || ov.cancelled.containsKey(ses)) continue;
                            int span = sessionHours(ses, sched);
                            totalSessions += span;
                            if (isSessionCompleted(w, ses, curWeek, todayDow, nowMin, sched)) {
                                doneSessions += span;
                            }
                        }
                    }
                    for (WeekOverlay.Extra ex : ov.extras) {
                        Timetable.Session ses = ex.session;
                        int span = sessionHours(ses, sched);
                        totalSessions += span;
                        if (isSessionCompleted(w, ses, curWeek, todayDow, nowMin, sched)) {
                            doneSessions += span;
                        }
                    }
                }
            }
            int pct = totalSessions <= 0 ? 0 : Math.min(100, Math.round(doneSessions * 100f / totalSessions));
            s.percent = pct;
            s.bigReadout = pct + "%";
            s.line1 = "已完成 " + doneSessions + " 课时";
            s.line2 = "共 " + totalSessions + " 课时";
            s.barLeft = "课时占比";
            s.barRight = pct + "%";
            return s;
        }

        if (m == MODE_VACATION) {
            if (!validStart) {
                s.bigReadout = "--";
                s.line1 = "未设开学日期";
                s.line2 = "设置后自动算放假";
                s.barLeft = "距离放假";
                s.barRight = "--";
                return s;
            }
            long endDay = Dates.epochDay(semesterStart) + totalDays;
            long rem = endDay - Dates.epochDay(todayYmd);
            if (rem <= 0) {
                s.percent = 100;
                s.bigReadout = "放假中";
                s.line1 = "本学期已收官";
                s.line2 = "假期愉快";
                s.barLeft = "假期中";
                s.barRight = "100%";
                return s;
            }
            int pct = (int) Math.max(0, Math.min(100, Math.round((totalDays - rem) * 100.0 / totalDays)));
            s.percent = pct;
            s.bigReadout = rem + "天";
            s.line1 = "距学期结束 " + rem + " 天";
            s.line2 = "已走过 " + pct + "%";
            s.barLeft = "距放假";
            s.barRight = rem + "天";
            s.urgent = rem <= 14;
            return s;
        }

        // MODE_GRADUATION
        if (Dates.valid(graduationDate) && Dates.valid(todayYmd)) {
            long rem = Dates.epochDay(graduationDate) - Dates.epochDay(todayYmd);
            long fourYears = 1460L;
            if (rem <= 0) {
                s.percent = 100;
                s.bigReadout = "已毕业";
                s.line1 = graduationDate.replace('-', '.');
                s.line2 = "前程似锦";
                s.barLeft = "毕业纪念";
                s.barRight = "100%";
                return s;
            }
            int pct = (int) Math.max(0, Math.min(100, Math.round((fourYears - Math.min(fourYears, rem)) * 100.0 / fourYears)));
            s.percent = pct;
            s.bigReadout = rem + "天";
            s.line1 = "距毕业 " + rem + " 天";
            s.line2 = graduationDate.replace('-', '.');
            s.barLeft = "距毕业";
            s.barRight = rem + "天";
            s.urgent = rem <= 30;
            return s;
        }
        s.percent = 0;
        s.bigReadout = "未设";
        s.line1 = "未设置毕业日期";
        s.line2 = "在小组件中心设置";
        s.barLeft = "距离毕业";
        s.barRight = "点此设置";
        return s;
    }

    private static int sessionHours(Timetable.Session ses, ScheduleSettings sched) {
        if (ses == null) return 0;
        if (ses.hasCustomTime()) {
            int a = Timetable.Session.minutesOf(ses.timeStart);
            int b = Timetable.Session.minutesOf(ses.timeEnd);
            if (a >= 0 && b > a) {
                return Math.max(1, Math.round((b - a) / 45f));
            }
        }
        return Math.max(1, ses.endSection - ses.startSection + 1);
    }

    private static boolean isSessionCompleted(int week, Timetable.Session ses,
                                              int curWeek, int todayDow, int nowMin,
                                              ScheduleSettings sched) {
        if (curWeek < 1) return false;
        if (week < curWeek) return true;
        if (week > curWeek) return false;
        if (ses.dayOfWeek < todayDow) return true;
        if (ses.dayOfWeek > todayDow) return false;
        int endMin;
        if (ses.hasCustomTime()) {
            endMin = Timetable.Session.minutesOf(ses.timeEnd);
        } else {
            int en = Math.max(1, Math.min(sched.sectionCount(), ses.endSection));
            endMin = sched.endMinutes(en);
        }
        return endMin > 0 && endMin <= nowMin;
    }
}
