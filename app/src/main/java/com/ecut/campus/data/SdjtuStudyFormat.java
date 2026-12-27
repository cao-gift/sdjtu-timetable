package com.ecut.campus.data;

import com.ecut.campus.ScheduleSettings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 交院查空教室与培养方案的展示格式化、智能连空推荐与筛选计算（纯 Java，无 Android 依赖，便于 JVM 单测）。
 */
public final class SdjtuStudyFormat {

    private SdjtuStudyFormat() {}

    public static final String DEFAULT_CAMPUS_HINT = "无影山校区";
    public static final String DEFAULT_BUILDING_HINT = "无影山1号教学楼";

    /** 按校区名称给出默认教学楼匹配提示词（未保存该校区常用楼栋时使用）。 */
    public static String defaultBuildingHintForCampus(String campusLabel) {
        String s = campusLabel == null ? "" : campusLabel.trim();
        if (s.isEmpty() || s.contains("无影山")) return DEFAULT_BUILDING_HINT;
        if (s.contains("长清") || s.contains("威海")) return "1号教学楼";
        return "";
    }

    /** 自习好教室连续空闲推荐评估结果。 */
    public static final class StudyRecommendation {
        public static final StudyRecommendation EMPTY = new StudyRecommendation(
                0, 0, 0, false, "", -1, false, false, "", "");

        /** 从基准时段（当前或所选时段）起连续空闲的小节数（如 5-10 节 = 6）。 */
        public final int streakSections;
        /** 从基准时段起连续空闲的时段格数。 */
        public final int streakSlots;
        /** 当天任意时段中最长连续空闲小节数（用于非今日或晚间排优）。 */
        public final int maxAnyStreakSections;
        /** 是否一路连空至当天最后一个时段（直至末节结束不必换座）。 */
        public final boolean untilDayEnd;
        /** 连续空闲持续到的结束时刻（如 "20:35"、"15:00"）。 */
        public final String untilTime;
        /** 基准时段在 periods 列表中的下标（-1 表示非锚定模式）。 */
        public final int anchorSlotIndex;
        public final int anchorStartMin;
        /** 是否处于「今日此刻起」实时推荐模式。 */
        public final boolean fromNowMode;
        /** 是否属于优先推荐教室（从基准起连空 >= 2 个大节或直通末节）。 */
        public final boolean recommended;
        /** 卡片右上角紧凑角标（空串时沿用默认 roomBadge）。 */
        public final String badgeOverride;
        /** 卡片内展示的智能推荐说明文案（空串表示不显示）。 */
        public final String hintText;

        public StudyRecommendation(int streakSections, int streakSlots, int maxAnyStreakSections,
                                   boolean untilDayEnd, String untilTime, int anchorSlotIndex,
                                   boolean fromNowMode, boolean recommended,
                                   String badgeOverride, String hintText) {
            this(streakSections, streakSlots, maxAnyStreakSections, untilDayEnd, untilTime, anchorSlotIndex,
                    fromNowMode, recommended, badgeOverride, hintText, -1);
        }

        private StudyRecommendation(int streakSections, int streakSlots, int maxAnyStreakSections,
                                    boolean untilDayEnd, String untilTime, int anchorSlotIndex,
                                    boolean fromNowMode, boolean recommended,
                                    String badgeOverride, String hintText, int anchorStartMin) {
            this.anchorStartMin = anchorStartMin;
            this.streakSections = streakSections;
            this.streakSlots = streakSlots;
            this.maxAnyStreakSections = maxAnyStreakSections;
            this.untilDayEnd = untilDayEnd;
            this.untilTime = untilTime == null ? "" : untilTime;
            this.anchorSlotIndex = anchorSlotIndex;
            this.fromNowMode = fromNowMode;
            this.recommended = recommended;
            this.badgeOverride = badgeOverride == null ? "" : badgeOverride;
            this.hintText = hintText == null ? "" : hintText;
        }
    }

    public static final class RoomLabel {
        public final String building;
        public final String room;

        public RoomLabel(String building, String room) {
            this.building = building;
            this.room = room;
        }
    }

    public static final class PeriodSlot {
        public final String period;
        public final String shortLabel;
        public final String state; // free | busy | unknown

        public PeriodSlot(String period, String shortLabel, String state) {
            this.period = period;
            this.shortLabel = shortLabel;
            this.state = state;
        }
    }

    public static final class PlanStats {
        public final int courseCount;
        public final double totalCredit;
        public final int requiredCount;
        public final int termCount;

        public PlanStats(int courseCount, double totalCredit, int requiredCount, int termCount) {
            this.courseCount = courseCount;
            this.totalCredit = totalCredit;
            this.requiredCount = requiredCount;
            this.termCount = termCount;
        }
    }

    /** 将学校返回的多行/带缩进教室名拆分为「教学楼」和「教室号」，去除冗余空白。 */
    public static RoomLabel splitRoomLabel(String rawName, String selectedBuilding) {
        String clean = rawName == null ? "" : rawName.replace('\u00A0', ' ')
                .replaceAll("\\s+", " ").trim();
        String bldHint = selectedBuilding == null ? "" : selectedBuilding.replaceAll("\\s+", " ").trim();
        if (clean.isEmpty()) return new RoomLabel(bldHint, "");

        // 格式 1：「楼名 · 教室号」
        int dot = clean.lastIndexOf("·");
        if (dot > 0 && dot < clean.length() - 1) {
            String left = clean.substring(0, dot).trim();
            String right = clean.substring(dot + 1).trim();
            if (!right.isEmpty()) return new RoomLabel(left, right);
        }

        // 格式 2：以当前所选教学楼名开头（如「无影山1号教学楼 1414」或「无影山1号教学楼1414」）
        if (!bldHint.isEmpty() && clean.startsWith(bldHint) && clean.length() > bldHint.length()) {
            String tail = clean.substring(bldHint.length()).replaceAll("^[-·\\s]+", "").trim();
            if (!tail.isEmpty()) return new RoomLabel(bldHint, tail);
        }

        // 格式 3：包含「教学楼/实验楼/综合楼/实训楼/办公楼/楼」后接房间号
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^(.+?(?:教学楼|实验楼|综合楼|实训楼|办公楼|楼))\\s*[-·]?\\s*(.+)$")
                .matcher(clean);
        if (m.matches()) {
            String left = m.group(1).trim();
            String right = m.group(2).trim();
            if (!right.isEmpty()) return new RoomLabel(left, right);
        }

        return new RoomLabel(bldHint, clean);
    }

    /** 将「第1–2节」「第01、02节」压缩为更易扫读的「1-2节」。 */
    public static String shortPeriodLabel(String period) {
        if (period == null) return "";
        String s = period.replaceAll("\\s+", "");
        if (s.isEmpty()) return "";
        if ("教务查询所选节次".equals(s)) return "所选节次";
        s = s.replaceFirst("^第", "").replaceAll("(?:小节|节次|节)$", "");
        String[] nums = s.split("[-–—~至、,，]+");
        List<Integer> parsed = new ArrayList<>();
        for (String n : nums) {
            if (n.matches("\\d{1,2}")) parsed.add(Integer.parseInt(n));
        }
        if (parsed.size() == 1) return parsed.get(0) + "节";
        if (parsed.size() >= 2) {
            return parsed.get(0) + "-" + parsed.get(parsed.size() - 1) + "节";
        }
        return period.trim();
    }

    /** 读取一间教室当天各节次的空闲/占用列表。 */
    public static List<PeriodSlot> roomPeriods(JSONObject room) {
        List<PeriodSlot> out = new ArrayList<>();
        if (room == null) return out;
        JSONArray arr = room.optJSONArray("periods");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject p = arr.optJSONObject(i);
            if (p == null) continue;
            String label = p.optString("period").trim();
            String state = normalizeState(p.optString("state"));
            if (!label.isEmpty()) {
                out.add(new PeriodSlot(label, shortPeriodLabel(label), state));
            }
        }
        return out;
    }

    /**
     * 计算教室在指定节次下的状态。
     * selectedPeriod 为空时表示「当天任意节次」：只要有至少一节空闲即视作有空闲（free）。
     */
    public static String effectiveState(JSONObject room, String selectedPeriod) {
        if (room == null) return "unknown";
        List<PeriodSlot> slots = roomPeriods(room);
        if (slots.isEmpty()) return normalizeState(room.optString("state"));
        if (selectedPeriod != null && !selectedPeriod.isEmpty()) {
            for (PeriodSlot s : slots) {
                if (selectedPeriod.equals(s.period)) return s.state;
            }
            // 与目标连空筛选保持一致：按节次范围逐节核对，目标节次缺失时返回 unknown，严禁回退整间教室状态
            int[] targetRange = parsePeriodRange(selectedPeriod);
            if (targetRange != null) {
                int len = targetRange[1] - targetRange[0] + 1;
                String[] perSec = new String[len];
                for (PeriodSlot s : slots) {
                    int[] r = parsePeriodRange(s.period);
                    if (r == null || r[1] < targetRange[0] || r[0] > targetRange[1]) continue;
                    int a = Math.max(targetRange[0], r[0]);
                    int b = Math.min(targetRange[1], r[1]);
                    for (int sec = a; sec <= b; sec++) {
                        String cur = perSec[sec - targetRange[0]];
                        if (cur == null) perSec[sec - targetRange[0]] = s.state;
                        else if (!cur.equals(s.state)) perSec[sec - targetRange[0]] = "unknown";
                    }
                }
                boolean anyBusy = false;
                boolean allFree = true;
                for (String st : perSec) {
                    if ("busy".equals(st)) { anyBusy = true; allFree = false; }
                    else if (!"free".equals(st)) { allFree = false; }
                }
                if (anyBusy) return "busy";
                return allFree ? "free" : "unknown";
            }
            return "unknown";
        }
        boolean anyFree = false;
        boolean anyUnknown = false;
        for (PeriodSlot s : slots) {
            if ("free".equals(s.state)) anyFree = true;
            else if ("unknown".equals(s.state)) anyUnknown = true;
        }
        if (anyFree) return "free";
        return anyUnknown ? "unknown" : "busy";
    }

    /** 统计一间教室当天空闲节次数。 */
    public static int freePeriodCount(JSONObject room) {
        List<PeriodSlot> slots = roomPeriods(room);
        if (slots.isEmpty()) return "free".equals(normalizeState(room == null ? "" : room.optString("state"))) ? 1 : 0;
        int n = 0;
        for (PeriodSlot s : slots) if ("free".equals(s.state)) n++;
        return n;
    }

    /** 生成教室卡片右上角的简洁状态标签（如「全天空闲」「空 3/5 节」「当日满课」）。 */
    public static String roomBadge(JSONObject room, String selectedPeriod) {
        List<PeriodSlot> slots = roomPeriods(room);
        if (slots.isEmpty()) {
            String st = normalizeState(room == null ? "" : room.optString("state"));
            return "free".equals(st) ? "空闲" : "busy".equals(st) ? "有占用" : "待核实";
        }
        if (selectedPeriod != null && !selectedPeriod.isEmpty()) {
            String st = effectiveState(room, selectedPeriod);
            return "free".equals(st) ? shortPeriodLabel(selectedPeriod) + "空闲"
                    : "busy".equals(st) ? shortPeriodLabel(selectedPeriod) + "有课" : "待核实";
        }
        int free = freePeriodCount(room);
        int total = slots.size();
        if (free == total) return "全天空闲";
        if (free > 0) return "空 " + free + "/" + total + " 节";
        String st = effectiveState(room, "");
        return "unknown".equals(st) ? "待核实" : "当日满课";
    }

    public static String normalizeState(String state) {
        if ("free".equals(state) || "busy".equals(state) || "unknown".equals(state)) return state;
        return "unknown";
    }

    /** 统计培养方案总课程数、总学分、必修门数与开设学期数。 */
    public static PlanStats computePlanStats(JSONArray courses) {
        if (courses == null) return new PlanStats(0, 0.0, 0, 0);
        int count = 0;
        double credit = 0.0;
        int required = 0;
        Set<String> terms = new LinkedHashSet<>();
        for (int i = 0; i < courses.length(); i++) {
            JSONObject c = courses.optJSONObject(i);
            if (c == null) continue;
            count++;
            credit += parseCredit(c.optString("credit"));
            String nature = c.optString("nature") + " " + c.optString("kind");
            if (nature.contains("必修")) required++;
            String t = c.optString("term").trim();
            if (!t.isEmpty()) terms.add(t);
        }
        return new PlanStats(count, Math.round(credit * 100.0) / 100.0, required, terms.size());
    }

    public static double parseCredit(String raw) {
        if (raw == null) return 0.0;
        String s = raw.trim().replaceAll("[^0-9.]", "");
        if (s.isEmpty()) return 0.0;
        try {
            double v = Double.parseDouble(s);
            return Double.isFinite(v) && v >= 0 ? v : 0.0;
        } catch (NumberFormatException ignored) {
            return 0.0;
        }
    }

    public static String formatCredit(double credit) {
        double rounded = Math.round(credit * 10.0) / 10.0;
        if (Math.abs(rounded - Math.rint(rounded)) < 0.001) {
            return String.format(Locale.US, "%.0f", rounded);
        }
        return String.format(Locale.US, "%.1f", rounded);
    }

    /** 格式化星期数字（1..7）为「星期一」..「星期日」。 */
    public static String weekdayLabel(int day) {
        if (day < 1 || day > 7) return "";
        return "星期" + "一二三四五六日".charAt(day - 1);
    }

    /** 解析节次文本为 [startSection, endSection]（1-based）；无法解析返回 null。 */
    public static int[] parsePeriodRange(String period) {
        if (period == null) return null;
        String s = period.replaceAll("\\s+", "")
                .replaceFirst("^第", "")
                .replaceAll("(?:小节|节次|节)$", "");
        if (s.isEmpty()) return null;
        String[] parts = s.split("[-–—~至、,，]+");
        int first = -1, last = -1;
        for (String p : parts) {
            if (p.matches("\\d{1,2}")) {
                int v = Integer.parseInt(p);
                if (v >= 1 && v <= ScheduleSettings.MAX_SECTIONS) {
                    if (first < 0) first = v;
                    last = v;
                }
            }
        }
        return first > 0 && last >= first ? new int[]{first, last} : null;
    }

    /** 计算某个节次格涵盖的小节数（如「第5、6节」为 2，「第3节」为 1）。 */
    public static int periodSectionSpan(String period) {
        int[] r = parsePeriodRange(period);
        return r == null ? 1 : (r[1] - r[0] + 1);
    }

    /**
     * 查找当前时刻 nowMinutes（距 00:00 的分钟数）对应的「现在或下一时段」下标。
     * 若某时段剩余时间 <= 5 分钟则自动切至下一时段；当天所有时段结束后返回 -1。
     */
    public static int currentOrNextSlotIndex(List<PeriodSlot> slots, ScheduleSettings schedule, int nowMinutes) {
        if (slots == null || slots.isEmpty() || nowMinutes < 0) return -1;
        ScheduleSettings sched = schedule == null ? ScheduleSettings.createDefault() : schedule;
        int maxSec = sched.sectionCount();
        for (int i = 0; i < slots.size(); i++) {
            int[] range = parsePeriodRange(slots.get(i).period);
            if (range == null) continue;
            int endMin = sched.endMinutes(Math.min(maxSec, range[1]));
            if (nowMinutes < endMin - 5) return i;
        }
        return -1;
    }

    private static boolean adjacent(List<PeriodSlot> slots, int i) {
        int[] prev = parsePeriodRange(slots.get(i - 1).period);
        int[] next = parsePeriodRange(slots.get(i).period);
        return prev != null && next != null && prev[1] + 1 == next[0];
    }

    private static int slotStartMinutes(PeriodSlot slot, ScheduleSettings sched) {
        int[] r = parsePeriodRange(slot.period);
        if (r == null) return -1;
        return sched.startMinutes(Math.min(sched.sectionCount(), r[0]));
    }

    private static String slotStartTime(PeriodSlot slot, ScheduleSettings sched) {
        int[] r = parsePeriodRange(slot.period);
        if (r == null) return "";
        return sched.startTime(Math.min(sched.sectionCount(), r[0]));
    }

    private static String slotEndTime(PeriodSlot slot, ScheduleSettings sched) {
        int[] r = parsePeriodRange(slot.period);
        if (r == null) return "";
        return sched.endTime(Math.min(sched.sectionCount(), r[1]));
    }

    /**
     * 评估教室连续空闲推荐信息：
     * - 当日全部时段且未到末节结束：自动以当前/下一时段为起点，计算「从现在起连空 N 节（直至 HH:mm 不必换座）」；
     * - 选中特定时段筛选：以所选时段为起点计算连空节数；
     * - 查询其他日期或晚间已过末节：计算全天最长连续空闲段，便于次日自习规划。
     */
    public static StudyRecommendation evaluateStudy(JSONObject room, String selectedPeriod,
                                                    boolean isQueryingToday, int nowMinutes,
                                                    ScheduleSettings schedule) {
        List<PeriodSlot> slots = roomPeriods(room);
        if (slots.isEmpty()) return StudyRecommendation.EMPTY;
        ScheduleSettings sched = schedule == null ? ScheduleSettings.createDefault() : schedule;

        // 计算全天任意起点最长连续空闲段（用于次日/晚间排序与提示）
        int maxAnySecs = 0, curSecs = 0;
        int bestStartIdx = -1, bestEndIdx = -1, curStartIdx = -1;
        for (int i = 0; i < slots.size(); i++) {
            if ("free".equals(slots.get(i).state)) {
                if (i > 0 && !adjacent(slots, i)) {
                    curSecs = 0;
                    curStartIdx = -1;
                }
                if (curStartIdx < 0) curStartIdx = i;
                curSecs += periodSectionSpan(slots.get(i).period);
                if (curSecs > maxAnySecs) {
                    maxAnySecs = curSecs;
                    bestStartIdx = curStartIdx;
                    bestEndIdx = i;
                }
            } else {
                curSecs = 0;
                curStartIdx = -1;
            }
        }

        int anchorIdx = -1;
        boolean fromNow = false;
        if (selectedPeriod != null && !selectedPeriod.isEmpty()) {
            for (int i = 0; i < slots.size(); i++) {
                if (selectedPeriod.equals(slots.get(i).period)) {
                    anchorIdx = i;
                    break;
                }
            }
        } else if (isQueryingToday) {
            anchorIdx = currentOrNextSlotIndex(slots, sched, nowMinutes);
            fromNow = anchorIdx >= 0;
        }

        if (anchorIdx >= 0) {
            PeriodSlot anchor = slots.get(anchorIdx);
            if ("free".equals(anchor.state)) {
                int streakSecs = 0;
                int streakSlots = 0;
                int lastFree = anchorIdx;
                int maxSec = sched.sectionCount();
                for (int j = anchorIdx; j < slots.size(); j++) {
                    if (!"free".equals(slots.get(j).state) || (j > anchorIdx && !adjacent(slots, j))) break;
                    int span = periodSectionSpan(slots.get(j).period);
                    if (fromNow && j == anchorIdx && nowMinutes >= 0) {
                        int[] r = parsePeriodRange(slots.get(j).period);
                        if (r != null) {
                            int remaining = 0;
                            for (int sec = r[0]; sec <= r[1]; sec++) {
                                if (nowMinutes < sched.endMinutes(Math.min(maxSec, sec))) remaining++;
                            }
                            span = Math.max(1, remaining);
                        }
                    }
                    streakSecs += span;
                    streakSlots++;
                    lastFree = j;
                }
                boolean untilEnd = (lastFree == slots.size() - 1);
                String untilTime = slotEndTime(slots.get(lastFree), sched);
                String anchorStartStr = slotStartTime(anchor, sched);
                int anchorStartMin = slotStartMinutes(anchor, sched);
                // 若当前距下课不足 5 分钟已跳过本节指向下一节（anchorStartMin > nowMinutes），按真实开始时间提示而非“现在可用”
                boolean startsLater = fromNow && nowMinutes >= 0 && anchorStartMin > nowMinutes;
                boolean recommended = untilEnd || streakSlots >= 2;
                String prefix = startsLater
                        ? (anchorStartStr.isEmpty() ? ("下节（" + anchor.shortLabel + "）起") : (anchorStartStr + " 起"))
                        : (fromNow ? "从现在起" : "从 " + anchor.shortLabel + "起");
                String hint;
                if (untilEnd) {
                    hint = (recommended ? "推荐 · " : "") + prefix + "连空 " + streakSecs + " 节"
                            + (untilTime.isEmpty() ? "（直至末节不必换座）" : "（直至 " + untilTime + " 不必换座）");
                } else if (streakSlots >= 2) {
                    hint = "推荐 · " + prefix + "连空 " + streakSecs + " 节"
                            + (untilTime.isEmpty() ? "" : "（可自习至 " + untilTime + "）");
                } else {
                    PeriodSlot nextSlot = (lastFree + 1 < slots.size()) ? slots.get(lastFree + 1) : null;
                    String nextStart = nextSlot != null ? slotStartTime(nextSlot, sched) : "";
                    String baseLbl = startsLater
                            ? (anchorStartStr.isEmpty() ? anchor.shortLabel + "空闲" : anchorStartStr + " 起空闲")
                            : (fromNow ? "当前空闲" : anchor.shortLabel + "空闲");
                    String tail;
                    if (nextSlot != null && !"busy".equals(nextSlot.state)) {
                        tail = "（后续时段待核实）";
                    } else {
                        tail = nextStart.isEmpty() ? "（下节有课）" : "（" + nextStart + " 有课）";
                    }
                    hint = baseLbl + (untilTime.isEmpty() ? "" : "至 " + untilTime) + tail;
                }
                String badge = "";
                if (startsLater) {
                    badge = anchorStartStr.isEmpty() ? ("连空 " + streakSecs + " 节") : (anchorStartStr + " 起空闲");
                } else if (fromNow) {
                    badge = untilEnd && !untilTime.isEmpty()
                            ? "连空至 " + untilTime
                            : "连空 " + streakSecs + " 节";
                } else if (streakSlots >= 2) {
                    badge = untilEnd && !untilTime.isEmpty()
                            ? "连空至 " + untilTime
                            : "连空 " + streakSecs + " 节";
                }
                return new StudyRecommendation(streakSecs, streakSlots, maxAnySecs, untilEnd,
                        untilTime, anchorIdx, fromNow, recommended, badge, hint, anchorStartMin);
            } else {
                // 基准时段有课/待核实：往后找最近连续空闲段
                String hint = "";
                if (fromNow) {
                    int nextFreeIdx = -1;
                    for (int j = anchorIdx + 1; j < slots.size(); j++) {
                        if ("free".equals(slots.get(j).state)) {
                            nextFreeIdx = j;
                            break;
                        }
                    }
                    if (nextFreeIdx >= 0) {
                        int nSecs = 0;
                        int nEnd = nextFreeIdx;
                        for (int j = nextFreeIdx; j < slots.size() && "free".equals(slots.get(j).state); j++) {
                            if (j > nextFreeIdx && !adjacent(slots, j)) break;
                            nSecs += periodSectionSpan(slots.get(j).period);
                            nEnd = j;
                        }
                        String st = slotStartTime(slots.get(nextFreeIdx), sched);
                        String en = slotEndTime(slots.get(nEnd), sched);
                        boolean nUntilEnd = (nEnd == slots.size() - 1);
                        String lead = "unknown".equals(anchor.state) ? "当前状态待核实" : "当前有课";
                        hint = lead + " · " + (st.isEmpty() ? slots.get(nextFreeIdx).shortLabel : st)
                                + " 起连空 " + nSecs + " 节"
                                + (nUntilEnd && !en.isEmpty() ? "（至 " + en + "）" : "");
                    } else if ("unknown".equals(anchor.state)) {
                        hint = "当前时段状态待核实";
                    } else if ("busy".equals(anchor.state)) {
                        boolean anyUnknownAfter = false;
                        for (int j = anchorIdx + 1; j < slots.size(); j++) {
                            if ("unknown".equals(slots.get(j).state)) { anyUnknownAfter = true; break; }
                        }
                        hint = anyUnknownAfter ? "当前有课（后续时段待核实）" : "当前至晚间均有课";
                    }
                }
                String badge = "";
                if (fromNow) {
                    if ("unknown".equals(anchor.state)) badge = "待核实";
                    else if ("free".equals(effectiveState(room, ""))) badge = "当前有课";
                }
                return new StudyRecommendation(0, 0, maxAnySecs, false, "", anchorIdx,
                        fromNow, false, badge, hint);
            }
        }

        // 查询今日且已过当日末节：不再把过期时段标成「可用至 20:35」，但保留全天最长连空参考
        if (isQueryingToday && (selectedPeriod == null || selectedPeriod.isEmpty()) && nowMinutes >= 0) {
            String lateHint = maxAnySecs > 0
                    ? ("今日可查询时段已结束（全天最长连空 " + maxAnySecs + " 节）")
                    : "今日可查询时段已结束";
            return new StudyRecommendation(0, 0, maxAnySecs, false, "", -1,
                    false, false, "今日已结束", lateHint);
        }

        // 非今日：按全天最长连续空闲给出辅助提示
        boolean allFree = bestStartIdx == 0 && bestEndIdx == slots.size() - 1;
        String lastEnd = slotEndTime(slots.get(slots.size() - 1), sched);
        String hint = "";
        if (allFree && maxAnySecs > 0) {
            hint = "全天连空 " + maxAnySecs + " 节"
                    + (lastEnd.isEmpty() ? "" : "（直至 " + lastEnd + " 不必换座）");
        } else if (maxAnySecs >= 4 && bestStartIdx >= 0 && bestEndIdx >= bestStartIdx) {
            String st = slotStartTime(slots.get(bestStartIdx), sched);
            String en = slotEndTime(slots.get(bestEndIdx), sched);
            String rangeTxt = (!st.isEmpty() && !en.isEmpty()) ? "（" + st + "–" + en + "）" : "";
            hint = "最长连空 " + maxAnySecs + " 节" + rangeTxt;
        }
        return new StudyRecommendation(0, 0, maxAnySecs, allFree, allFree ? lastEnd : "", -1,
                false, allFree, "", hint);
    }

    /** 精简教学楼名用于卡片首行（如「无影山1号教学楼」→「1号楼」，「长清2号实验楼」→「2号实验楼」）。 */
    public static String shortBuildingLabel(String building) {
        if (building == null) return "";
        String s = building.replaceAll("\\s+", "").trim();
        if (s.isEmpty()) return "";
        s = s.replaceFirst("^(?:无影山|长清|威海)(?:校区)?", "");
        s = s.replace("教学楼", "楼");
        return s.isEmpty() ? building.trim() : s;
    }

    /** 构造房间首行「楼号 房间号」（避免重复拼接已有楼名）。 */
    public static String formatCompactRoomTitle(String building, String room) {
        String r = room == null ? "" : room.trim();
        String b = shortBuildingLabel(building);
        if (b.isEmpty()) return r;
        if (r.isEmpty()) return b;
        if (r.startsWith(b)) return r;
        return b + " " + r;
    }

    /** 根据开学日期、周次和星期格式化具体日期（如「12月14日 周一」）；无开学日期时退回「星期一」。 */
    public static String formatQueryDate(String semesterStartDate, int week, int day) {
        if (Dates.valid(semesterStartDate) && week > 0 && day >= 1 && day <= 7) {
            String ymd = Dates.dateOf(semesterStartDate, week, day);
            if (!ymd.isEmpty()) {
                return Dates.md(ymd) + " " + Dates.cnDay(day);
            }
        }
        return weekdayLabel(day);
    }

    /** 检查查询结果的 choices.periods 是否能完整覆盖目标起止节次 [startSection, endSection]。 */
    public static boolean periodsCoverRange(JSONObject data, int startSection, int endSection) {
        if (data == null || startSection <= 0 || endSection < startSection) return false;
        JSONObject choices = data.optJSONObject("choices");
        JSONArray periods = choices == null ? null : choices.optJSONArray("periods");
        if (periods == null || periods.length() == 0) return false;
        boolean[] covered = new boolean[endSection - startSection + 1];
        for (int i = 0; i < periods.length(); i++) {
            int[] r = parsePeriodRange(periods.optString(i, ""));
            if (r == null || r[1] < startSection || r[0] > endSection) continue;
            int a = Math.max(startSection, r[0]);
            int b = Math.min(endSection, r[1]);
            for (int sec = a; sec <= b; sec++) covered[sec - startSection] = true;
        }
        for (boolean ok : covered) if (!ok) return false;
        return true;
    }

    /**
     * 判断教室在目标起止节次 [startSection, endSection]（闭区间，1-based）内是否全段连续空闲。
     * 目标区间内每一小节都必须被明确标记为 free，缺失任意小节或存在占用/未知记录即返回 false。
     */
    public static boolean isFreeForSectionRange(JSONObject room, int startSection, int endSection) {
        if (room == null || startSection <= 0 || endSection < startSection) return false;
        List<PeriodSlot> slots = roomPeriods(room);
        if (slots.isEmpty()) return false;
        boolean[] coveredFree = new boolean[endSection - startSection + 1];
        for (PeriodSlot slot : slots) {
            int[] range = parsePeriodRange(slot.period);
            if (range == null) continue;
            if (range[1] < startSection || range[0] > endSection) continue;
            if (!"free".equals(slot.state)) return false;
            int a = Math.max(startSection, range[0]);
            int b = Math.min(endSection, range[1]);
            for (int sec = a; sec <= b; sec++) {
                coveredFree[sec - startSection] = true;
            }
        }
        for (boolean ok : coveredFree) {
            if (!ok) return false;
        }
        return true;
    }

    /**
     * 针对目标起止节次 [startSection, endSection] 计算连续可用时间（可延续至后续连续空闲节次）。
     */
    public static StudyRecommendation evaluateTargetRange(JSONObject room, int startSection, int endSection,
                                                          ScheduleSettings schedule) {
        if (!isFreeForSectionRange(room, startSection, endSection)) {
            return StudyRecommendation.EMPTY;
        }
        List<PeriodSlot> slots = roomPeriods(room);
        ScheduleSettings sched = schedule == null ? ScheduleSettings.createDefault() : schedule;
        int firstIdx = -1;
        for (int i = 0; i < slots.size(); i++) {
            int[] r = parsePeriodRange(slots.get(i).period);
            if (r != null && r[1] >= startSection && r[0] <= endSection) {
                firstIdx = i;
                break;
            }
        }
        if (firstIdx < 0) return StudyRecommendation.EMPTY;
        int streakSecs = 0;
        int streakSlots = 0;
        int lastFree = firstIdx;
        for (int j = firstIdx; j < slots.size(); j++) {
            if (!"free".equals(slots.get(j).state) || (j > firstIdx && !adjacent(slots, j))) break;
            streakSecs += periodSectionSpan(slots.get(j).period);
            streakSlots++;
            lastFree = j;
        }
        boolean untilEnd = (lastFree == slots.size() - 1);
        String untilTime = slotEndTime(slots.get(lastFree), sched);
        String rangeLabel = startSection == endSection
                ? "第" + startSection + "节"
                : "第" + startSection + "–" + endSection + "节";
        String hint = rangeLabel + "全段连空"
                + (untilTime.isEmpty() ? "" : " · 可用至 " + untilTime);
        String badge = untilTime.isEmpty() ? "全段连空" : "可用至 " + untilTime;
        return new StudyRecommendation(streakSecs, streakSlots, streakSecs, untilEnd,
                untilTime, firstIdx, false, true, badge, hint);
    }

    /** 提取卡片首行紧跟房间号展示的简洁「能坐到几点」短语（如「可用至 16:20」）。 */
    public static String availableUntilPhrase(StudyRecommendation rec, String state) {
        if (rec != null && "今日已结束".equals(rec.badgeOverride)) {
            return "今日已结束";
        }
        if (rec != null && "待核实".equals(rec.badgeOverride)) {
            return "待核实";
        }
        if (rec != null && !rec.untilTime.isEmpty() && (rec.streakSections > 0 || rec.untilDayEnd)) {
            if (rec.badgeOverride != null && rec.badgeOverride.endsWith("起空闲")) {
                return rec.badgeOverride + "至 " + rec.untilTime;
            }
            return "可用至 " + rec.untilTime;
        }
        if (rec != null && rec.fromNowMode && rec.streakSections == 0) {
            if ("unknown".equals(state)) return "待核实";
            return "free".equals(state) ? "当前有课" : "今日满课";
        }
        if ("free".equals(state)) return "有空闲";
        if ("unknown".equals(state)) return "待核实";
        return "已占用";
    }
}
