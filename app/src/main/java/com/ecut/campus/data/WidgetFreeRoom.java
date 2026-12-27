package com.ecut.campus.data;

import com.ecut.campus.ScheduleSettings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

/**
 * #03 桌面小组件「当前空闲教室」纯 Java 计算模型（无 Android 依赖，便于 JVM 单测）。
 *
 * 严格遵循短时有效策略：
 * - 明确记录查询时间，超过 {@link #TTL_MS}（30 分钟）即标记过期；
 * - 教务登录失效时返回 EXPIRED_LOGIN 状态；
 * - 未知（unknown）与占用（busy）教室严禁进入空闲推荐列表；
 * - 收藏教室置顶，其余按连续空闲时长从长到短排序。
 */
public final class WidgetFreeRoom {

    public static final long TTL_MS = 30L * 60_000L;

    public static final int STATE_OK = 0;
    public static final int STATE_EMPTY = 1;
    public static final int STATE_STALE = 2;
    public static final int STATE_LOGIN_EXPIRED = 3;
    public static final int STATE_NO_FREE = 4;

    public static final int TARGET_NOW = 0;
    public static final int TARGET_MORNING = 1;
    public static final int TARGET_AFTERNOON = 2;
    public static final int TARGET_EVENING = 3;

    public static final String[] TARGET_LABELS = {
            "从现在起连空", "上午连空 (1–4节)", "下午连空 (5–8节)", "晚间连空 (9–10节)"
    };

    private WidgetFreeRoom() {}

    public static final class Row {
        public String roomName = "";
        public String shortName = "";
        public String untilLabel = "";
        public String durationLabel = "";
        public int streakSections = 0;
        public int freeMinutes = 0;
        public boolean favorite = false;
    }

    public static final class Card {
        public int state = STATE_EMPTY;
        public String placeLabel = "";
        public String targetLabel = "";
        public String footer = "";
        public String emptyNote = "";
        public int totalFreeCount = 0;
        public final List<Row> rows = new ArrayList<>();
    }

    public static int[] targetRange(int targetPreset) {
        switch (targetPreset) {
            case TARGET_MORNING: return new int[]{1, 4};
            case TARGET_AFTERNOON: return new int[]{5, 8};
            case TARGET_EVENING: return new int[]{9, 10};
            default: return new int[]{0, 0};
        }
    }

    public static Card build(JSONObject roomData,
                             long queriedAtMs,
                             long nowMs,
                             boolean loginExpired,
                             String campusLabel,
                             String buildingLabel,
                             int nowMinutes,
                             ScheduleSettings schedule,
                             Set<String> favorites,
                             int targetPreset,
                             int cap) {
        return build(roomData, queriedAtMs, nowMs, loginExpired, campusLabel, buildingLabel,
                nowMinutes, schedule, favorites, targetPreset, cap, "", "");
    }

    /**
     * 带实际日期校验版（#133）：
     * 校验 snapshotYmd、queriedAtMs 所属日期以及 roomData.day 必须与 todayYmd 一致，
     * 严禁把昨天或其他日期的空教室结果当作今天推荐。
     */
    public static Card build(JSONObject roomData,
                             long queriedAtMs,
                             long nowMs,
                             boolean loginExpired,
                             String campusLabel,
                             String buildingLabel,
                             int nowMinutes,
                             ScheduleSettings schedule,
                             Set<String> favorites,
                             int targetPreset,
                             int cap,
                             String snapshotYmd,
                             String todayYmd) {
        Card card = new Card();
        String cLbl = campusLabel == null ? "" : campusLabel.trim();
        String bLbl = buildingLabel == null ? "" : buildingLabel.trim();
        if (!cLbl.isEmpty() && !bLbl.isEmpty()) card.placeLabel = cLbl + " · " + bLbl;
        else if (!cLbl.isEmpty()) card.placeLabel = cLbl;
        else if (!bLbl.isEmpty()) card.placeLabel = bLbl;
        else card.placeLabel = "常用教学楼";

        int preset = Math.max(TARGET_NOW, Math.min(TARGET_EVENING, targetPreset));
        card.targetLabel = preset == TARGET_NOW ? "" : TARGET_LABELS[preset];

        if (loginExpired) {
            card.state = STATE_LOGIN_EXPIRED;
            card.emptyNote = "教务登录已失效，点击重新登录后刷新";
            card.footer = "登录失效 · 点击重新登录";
            return card;
        }
        if (roomData == null || queriedAtMs <= 0L) {
            card.state = STATE_EMPTY;
            card.emptyNote = "尚无本次空教室查询结果，点击右上角 ↻ 实时查询";
            card.footer = "未查询 · 点击 ↻ 或查看全部";
            return card;
        }
        String queryClock = formatClock(queriedAtMs);
        String effToday = Dates.valid(todayYmd) ? todayYmd : formatYmd(nowMs);
        String effSnapYmd = Dates.valid(snapshotYmd) ? snapshotYmd : formatYmd(queriedAtMs);
        if (!effToday.equals(effSnapYmd)) {
            card.state = STATE_STALE;
            card.emptyNote = "缓存对应非今日日期，点击右上角 ↻ 重新查询今日空教室";
            card.footer = "结果已过期 · 点击刷新";
            return card;
        }
        int dataDay = roomData.optInt("day", 0);
        int todayDow = Dates.valid(effToday) ? Dates.dayOfWeek(effToday) : 0;
        if (dataDay >= 1 && dataDay <= 7 && todayDow >= 1 && todayDow <= 7 && dataDay != todayDow) {
            card.state = STATE_STALE;
            card.emptyNote = "缓存为其他星期结果，点击右上角 ↻ 重新查询今日空教室";
            card.footer = "非今日结果 · 点击刷新";
            return card;
        }
        if (nowMs > queriedAtMs && (nowMs - queriedAtMs) > TTL_MS) {
            card.state = STATE_STALE;
            card.emptyNote = "上次查询（" + queryClock + "）结果已过期，点击右上角 ↻ 重新查询";
            card.footer = queryClock + " 查询已过期 · 点击刷新";
            return card;
        }

        // 从查询结果条件回填展示地名
        JSONObject cond = roomData.optJSONObject("roomConditions");
        if (cond != null) {
            String rc = cond.optString("campusLabel", "").trim();
            String rb = cond.optString("buildingLabel", "").trim();
            if (!rc.isEmpty() && !rb.isEmpty()) card.placeLabel = rc + " · " + rb;
            else if (!rc.isEmpty()) card.placeLabel = rc;
        }

        JSONArray rooms = roomData.optJSONArray("rooms");
        if (rooms == null || rooms.length() == 0) {
            card.state = STATE_NO_FREE;
            card.emptyNote = "当前条件下暂无教室记录";
            card.footer = queryClock + " 查询 · 点击查看更多";
            return card;
        }

        ScheduleSettings sched = schedule != null ? schedule : ScheduleSettings.createDefault();
        int[] range = targetRange(preset);
        boolean hasTarget = range[0] > 0 && range[1] >= range[0];

        List<Row> candidates = new ArrayList<>();
        for (int i = 0; i < rooms.length(); i++) {
            JSONObject room = rooms.optJSONObject(i);
            if (room == null) continue;
            String rawName = room.optString("name", "").trim();
            if (rawName.isEmpty()) continue;

            SdjtuStudyFormat.StudyRecommendation rec = SdjtuStudyFormat.evaluateStudy(
                    room, "", !hasTarget, nowMinutes, sched);
            if (hasTarget) {
                // 严格核验目标节次全部明确空闲（unknown 绝不进入推荐）
                if (!isRangeStrictlyFree(room, range[0], range[1])) continue;
            } else {
                // 默认当前起连续空闲：必须当前或下一时段明确空闲（unknown/busy 的 streakSections == 0，严禁进入推荐）
                if (rec.streakSections <= 0) continue;
            }

            Row row = new Row();
            row.roomName = rawName;
            row.shortName = compactRoomName(rawName, bLbl);
            row.favorite = favorites != null && (favorites.contains(rawName) || favorites.contains(row.shortName));
            if (hasTarget) {
                int endMin = sched.endMinutes(Math.min(sched.sectionCount(), range[1]));
                int startMin = sched.startMinutes(Math.min(sched.sectionCount(), range[0]));
                row.streakSections = range[1] - range[0] + 1;
                row.freeMinutes = Math.max(45, endMin - startMin);
                row.untilLabel = "第" + range[0] + "–" + range[1] + "节连空";
                row.durationLabel = formatDurationShort(row.freeMinutes, row.streakSections);
            } else {
                row.streakSections = Math.max(1, rec.streakSections);
                boolean later = rec.anchorStartMin > nowMinutes && nowMinutes >= 0;
                row.freeMinutes = estimateFreeMinutes(rec, Math.max(nowMinutes, rec.anchorStartMin));
                row.untilLabel = later ? Timetable.Session.formatHm(rec.anchorStartMin) + " 起空闲"
                        : rec.untilTime.isEmpty()
                        ? ("连空 " + row.streakSections + " 节")
                        : ("可用至 " + rec.untilTime);
                row.durationLabel = formatDurationShort(row.freeMinutes, row.streakSections);
            }
            candidates.add(row);
        }

        if (candidates.isEmpty()) {
            card.state = STATE_NO_FREE;
            card.emptyNote = hasTarget
                    ? (TARGET_LABELS[preset] + "暂无空闲教室，可切换楼栋或时段")
                    : "当前时段暂无确认空闲的教室";
            card.footer = queryClock + " 查询 · 点击查看全部";
            return card;
        }

        candidates.sort((a, b) -> {
            if (a.favorite != b.favorite) return a.favorite ? -1 : 1;
            if (a.streakSections != b.streakSections) return Integer.compare(b.streakSections, a.streakSections);
            if (a.freeMinutes != b.freeMinutes) return Integer.compare(b.freeMinutes, a.freeMinutes);
            return a.shortName.compareTo(b.shortName);
        });

        card.state = STATE_OK;
        card.totalFreeCount = candidates.size();
        int limit = Math.max(1, Math.min(cap, candidates.size()));
        for (int i = 0; i < limit; i++) card.rows.add(candidates.get(i));
        card.footer = queryClock + " 查询 · 共 " + card.totalFreeCount + " 间空闲 · 点击查看更多";
        return card;
    }

    private static boolean isRangeStrictlyFree(JSONObject room, int startSec, int endSec) {
        List<SdjtuStudyFormat.PeriodSlot> slots = SdjtuStudyFormat.roomPeriods(room);
        if (slots.isEmpty()) return false;
        int len = endSec - startSec + 1;
        String[] perSec = new String[len];
        for (SdjtuStudyFormat.PeriodSlot s : slots) {
            int[] r = SdjtuStudyFormat.parsePeriodRange(s.period);
            if (r == null || r[1] < startSec || r[0] > endSec) continue;
            int a = Math.max(startSec, r[0]);
            int b = Math.min(endSec, r[1]);
            for (int sec = a; sec <= b; sec++) {
                String cur = perSec[sec - startSec];
                if (cur == null) perSec[sec - startSec] = s.state;
                else if (!cur.equals(s.state)) perSec[sec - startSec] = "unknown";
            }
        }
        for (String st : perSec) {
            if (!"free".equals(st)) return false;
        }
        return true;
    }

    private static int estimateFreeMinutes(SdjtuStudyFormat.StudyRecommendation rec, int nowMinutes) {
        if (rec != null && rec.untilTime != null && !rec.untilTime.isEmpty() && nowMinutes >= 0) {
            int endMin = Timetable.Session.minutesOf(rec.untilTime);
            if (endMin > nowMinutes) return endMin - nowMinutes;
        }
        return Math.max(45, (rec == null ? 1 : rec.streakSections) * 50);
    }

    private static String formatDurationShort(int minutes, int sections) {
        if (minutes <= 0) return sections + "节";
        if (minutes < 60) return minutes + "分";
        return (minutes / 60) + "h" + (minutes % 60 == 0 ? "" : String.format(java.util.Locale.US, "%02dm", minutes % 60));
    }

    private static String compactRoomName(String raw, String buildingHint) {
        String s = raw == null ? "" : raw.trim();
        if (buildingHint != null && !buildingHint.isEmpty() && s.startsWith(buildingHint)) {
            String tail = s.substring(buildingHint.length()).trim();
            if (!tail.isEmpty()) return tail;
        }
        return SdjtuStudyFormat.splitRoomLabel(s, buildingHint).room;
    }

    private static String formatClock(long ms) {
        SimpleDateFormat fmt = new SimpleDateFormat("HH:mm", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        return fmt.format(new Date(ms));
    }

    private static String formatYmd(long ms) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        return fmt.format(new Date(ms));
    }
}
