package com.ecut.campus.data;

import java.util.List;
import java.util.Locale;

/**
 * #16 桌面小组件「校园天气与出行」纯 Java 计算模型（无 Android 依赖，便于 JVM 单测）。
 *
 * 复用现有 RainForecast 校区预报模块，聚焦与课程直接相关的出行决策：
 * - 上课前（开始前 45 分钟内）是否下雨；
 * - 下课时（结束前后 45 分钟内）是否下雨；
 * - 是否需要换教学楼或跨校区；
 * - 距离上课还有多少时间。
 */
public final class WidgetWeatherTravel {

    private WidgetWeatherTravel() {}

    public static final class Snapshot {
        public String campusName = "无影山校区";
        /** 右上角温度或天气短读数（如 "8°C" / "无雨" / "小雨"）。 */
        public String weatherReadout = "--";
        /** 主标题（如 "下一节课 13:30" / "正在上课 · 15:05 下课" / "今日课程已结束"）。 */
        public String headline = "";
        /** 课名 + 教室。 */
        public String courseLine = "";
        /** 出行建议（降雨 / 跨校区 / 换楼 / 出发提醒 / 晴好出行）。 */
        public String advisory = "";
        /** 是否有降雨或跨校区等需要特别注意的出行提醒。 */
        public boolean needsUmbrella = false;
        public boolean crossCampus = false;
        public boolean urgent = false;
        public int countdownMin = -1;
    }

    public static Snapshot build(RainForecast.Campus currentCampus,
                                 RainForecast forecast,
                                 int semState,
                                 String todayYmd,
                                 List<DayPlan.Item> today,
                                 List<DayPlan.Item> tomorrow,
                                 int nowMin,
                                 long nowMs,
                                 int remindLeadMin) {
        return build(currentCampus, forecast, semState, todayYmd, today, tomorrow,
                nowMin, nowMs, remindLeadMin, null);
    }

    public static Snapshot build(RainForecast.Campus currentCampus,
                                 RainForecast forecast,
                                 int semState,
                                 String todayYmd,
                                 List<DayPlan.Item> today,
                                 List<DayPlan.Item> tomorrow,
                                 int nowMin,
                                 long nowMs,
                                 int remindLeadMin,
                                 WidgetStyle.Config cfg) {
        WidgetStyle.Config style = cfg != null ? cfg : new WidgetStyle.Config();
        RainForecast.Campus campus = currentCampus != null ? currentCampus : RainForecast.Campus.WUYINGSHAN;
        Snapshot s = new Snapshot();
        s.campusName = campus.name;

        int curHour = Math.max(0, Math.min(23, nowMin / 60));
        boolean hasForecast = forecast != null && !forecast.isExpired(nowMs);
        if (hasForecast) {
            Double temp = forecast.temperatureAt(todayYmd, curHour, nowMs);
            RainForecast.Hit nowHit = forecast.query(todayYmd, nowMin, Math.min(24 * 60, nowMin + 60), nowMs);
            if (temp != null) {
                s.weatherReadout = String.format(Locale.US, "%d°C", Math.round(temp))
                        + (nowHit.isRaining() ? (" · " + RainForecast.levelName(nowHit.level)) : "");
            } else {
                s.weatherReadout = nowHit.isRaining()
                        ? (RainForecast.levelName(nowHit.level) + " " + nowHit.maxProb + "%")
                        : "晴 / 无雨";
            }
        } else {
            s.weatherReadout = "点击刷新";
        }

        DayPlan.Item live = null;
        DayPlan.Item next = null;
        DayPlan.Item prevDone = null;
        if (semState == WidgetDay.OK && today != null) {
            for (DayPlan.Item it : today) {
                if (it.endMin <= nowMin) prevDone = it;
                else if (it.startMin <= nowMin) { if (live == null) live = it; }
                else { if (next == null) next = it; }
            }
        }

        if (live != null) {
            s.headline = "正在上课 · " + Timetable.Session.formatHm(live.endMin) + " 下课";
            s.courseLine = formatCourseLine(live, style);
            s.countdownMin = live.endMin;
            // 下课时降雨检查
            RainForecast.Hit endHit = hasForecast
                    ? forecast.query(todayYmd, Math.max(0, live.endMin - 15), Math.min(24 * 60, live.endMin + 45), nowMs)
                    : RainForecast.Hit.NONE_HIT;
            String chg = next != null ? WidgetStyle.roomChangeHint(live.location, next.location) : "";
            RainForecast.Campus nextCampus = next != null ? RainForecast.Campus.matchLabel(next.location) : null;
            if (nextCampus != null && nextCampus != campus) {
                s.crossCampus = true;
                s.urgent = true;
                s.advisory = "下节跨校区至" + nextCampus.name + " · 请预留通勤时间";
            } else if (endHit.isRaining()) {
                s.needsUmbrella = true;
                s.urgent = true;
                s.advisory = "下课时预计有" + RainForecast.levelName(endHit.level)
                        + (endHit.maxProb > 0 ? "（" + endHit.maxProb + "%）" : "") + " · 记得带伞";
            } else if (!chg.isEmpty()) {
                String locSuffix = style.showRoom && !next.location.isEmpty() ? ("（" + next.location + "）") : "";
                s.advisory = "下节 " + next.name + " " + chg + locSuffix;
            } else {
                s.advisory = hasForecast ? "下课时段预计无降雨" : "开启课块下雨提示获取实时出行预报";
            }
            return s;
        }

        if (next != null) {
            int diff = Math.max(1, next.startMin - nowMin);
            String startHm = Timetable.Session.formatHm(next.startMin);
            s.headline = "下一节课 " + startHm + "（" + WidgetSmartCard.formatDuration(diff) + "后）";
            s.courseLine = formatCourseLine(next, style);
            if (diff <= 180) s.countdownMin = next.startMin;

            RainForecast.Campus destCampus = RainForecast.Campus.matchLabel(next.location);
            RainForecast.Hit preHit = hasForecast
                    ? forecast.query(todayYmd, Math.max(0, next.startMin - 45), next.startMin + 15, nowMs)
                    : RainForecast.Hit.NONE_HIT;
            RainForecast.Hit endHit = hasForecast
                    ? forecast.query(todayYmd, Math.max(0, next.endMin - 15), Math.min(24 * 60, next.endMin + 45), nowMs)
                    : RainForecast.Hit.NONE_HIT;
            String chg = prevDone != null ? WidgetStyle.roomChangeHint(prevDone.location, next.location) : "";
            String depart = WidgetSmartCard.buildDepartHint(next.startMin, nowMin, remindLeadMin);

            if (destCampus != null && destCampus != campus) {
                s.crossCampus = true;
                s.urgent = true;
                s.advisory = "跨校区前往" + destCampus.name
                        + (preHit.isRaining() ? " · 预计有雨带伞" : " · 请提前出发");
            } else if (preHit.isRaining()) {
                s.needsUmbrella = true;
                s.urgent = true;
                s.advisory = "课前预计有" + RainForecast.levelName(preHit.level)
                        + (preHit.maxProb > 0 ? "（" + preHit.maxProb + "%）" : "") + " · 记得带伞";
            } else if (endHit.isRaining()) {
                s.needsUmbrella = true;
                s.urgent = true;
                s.advisory = "下课时预计有" + RainForecast.levelName(endHit.level) + " · 出门请带伞";
            } else if (!chg.isEmpty()) {
                s.advisory = chg + (depart.isEmpty() ? "" : (" · " + depart));
            } else if (!depart.isEmpty()) {
                s.advisory = depart + (hasForecast ? " · 出行时段无雨" : "");
            } else {
                s.advisory = hasForecast ? "上下课时段无降雨 · 安心出行" : "点击刷新获取最新校区天气";
            }
            return s;
        }

        // 今日无剩余课：检查明天第一节与明天天气
        String tmrYmd = Dates.valid(todayYmd) ? Dates.addDays(todayYmd, 1) : "";
        if (tomorrow != null && !tomorrow.isEmpty()) {
            DayPlan.Item first = tomorrow.get(0);
            s.headline = "明日首节 " + Timetable.Session.formatHm(first.startMin);
            s.courseLine = formatCourseLine(first, style);
            RainForecast.Hit tmrHit = hasForecast && !tmrYmd.isEmpty()
                    ? forecast.query(tmrYmd, Math.max(0, first.startMin - 45), Math.min(24 * 60, first.endMin + 30), nowMs)
                    : RainForecast.Hit.NONE_HIT;
            if (tmrHit.isRaining()) {
                s.needsUmbrella = true;
                s.urgent = true;
                s.advisory = "明天上课预计有" + RainForecast.levelName(tmrHit.level) + " · 提前备伞";
            } else {
                s.advisory = hasForecast ? "明天上课出行时段暂无降雨" : "今日课程已结束 · 好好休息";
            }
        } else {
            s.headline = semState == WidgetDay.OK ? "今日与明日均无课" : "校园出行天气";
            s.courseLine = campus.displayLabel();
            RainForecast.Hit restDay = hasForecast
                    ? forecast.query(todayYmd, nowMin, Math.min(24 * 60, nowMin + 240), nowMs)
                    : RainForecast.Hit.NONE_HIT;
            if (restDay.isRaining()) {
                s.needsUmbrella = true;
                s.urgent = true;
                s.advisory = "未来几小时预计有" + RainForecast.levelName(restDay.level) + " · 出门带伞";
            } else {
                s.advisory = hasForecast ? "未来几小时无降雨 · 适宜校园出行" : "点击刷新获取实时预报";
            }
        }
        return s;
    }

    private static String formatCourseLine(DayPlan.Item it, WidgetStyle.Config style) {
        if (it == null) return "";
        StringBuilder sb = new StringBuilder();
        sb.append(it.name);
        if (style.showCourseCode && it.courseCode != null && !it.courseCode.isEmpty()) {
            sb.append(" [").append(it.courseCode).append("]");
        }
        if (style.showRoom && it.location != null && !it.location.isEmpty()) {
            sb.append(" · ").append(it.location);
        }
        if (style.showTeacher && it.teacher != null && !it.teacher.isEmpty()) {
            sb.append(" · ").append(it.teacher);
        }
        return sb.toString();
    }
}
