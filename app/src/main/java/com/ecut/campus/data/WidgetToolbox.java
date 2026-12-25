package com.ecut.campus.data;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * #08 桌面小组件「校园快捷工具箱」纯 Java 配置模型（无 Android 依赖，便于 JVM 单测）。
 *
 * 支持 11 个校园高频直达入口，4×1 自动显示前 4 项横排，4×2 自动显示前 6 项 2×3 网格。
 */
public final class WidgetToolbox {

    public static final String ACT_TODAY = "today";
    public static final String ACT_TOMORROW = "tomorrow";
    public static final String ACT_ROOMS = "rooms";
    public static final String ACT_GRADES = "grades";
    public static final String ACT_EXAMS = "exams";
    public static final String ACT_PLAN = "plan";
    public static final String ACT_TODOS = "todos";
    public static final String ACT_ADD_COURSE = "add_course";
    public static final String ACT_SYNC = "sync";
    public static final String ACT_FREE_TIME = "free_time";
    public static final String ACT_PORTAL = "portal";

    public static final String DEFAULT_CSV = "today,rooms,grades,exams,todos,plan";

    public static final class Action {
        public final String key;
        public final String shortLabel;
        public final String fullLabel;
        public final String glyph;

        public Action(String key, String shortLabel, String fullLabel, String glyph) {
            this.key = key;
            this.shortLabel = shortLabel;
            this.fullLabel = fullLabel;
            this.glyph = glyph;
        }
    }

    private static final Map<String, Action> CATALOG = new LinkedHashMap<>();

    static {
        reg(ACT_TODAY, "课表", "今日课表", "▦");
        reg(ACT_TOMORROW, "明日", "明日课表", "▸");
        reg(ACT_ROOMS, "空教室", "查询空教室", "⌂");
        reg(ACT_GRADES, "成绩", "查询成绩", "◫");
        reg(ACT_EXAMS, "考试", "考试安排", "◷");
        reg(ACT_PLAN, "培养方案", "培养方案", "▤");
        reg(ACT_TODOS, "作业", "作业待办", "☑");
        reg(ACT_ADD_COURSE, "加课", "添加课程", "＋");
        reg(ACT_SYNC, "同步", "同步课表", "↻");
        reg(ACT_FREE_TIME, "共同空闲", "好友共同空闲", "◧");
        reg(ACT_PORTAL, "门户", "学校统一门户", "⌘");
    }

    private static void reg(String key, String s, String f, String g) {
        CATALOG.put(key, new Action(key, s, f, g));
    }

    private WidgetToolbox() {}

    public static List<Action> allActions() {
        return new ArrayList<>(CATALOG.values());
    }

    public static Action find(String key) {
        return key == null ? null : CATALOG.get(key.trim());
    }

    /** 解析逗号分隔的自定义快捷入口列表，去重、过滤非法项，不足 count 时用默认项补齐。 */
    public static List<Action> resolve(String csv, int count) {
        int want = Math.max(1, Math.min(6, count));
        List<Action> out = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        if (csv != null && !csv.trim().isEmpty()) {
            for (String raw : csv.split(",")) {
                String k = raw.trim();
                Action a = CATALOG.get(k);
                if (a != null && !seen.contains(k)) {
                    out.add(a);
                    seen.add(k);
                }
            }
        }
        for (String def : Arrays.asList(DEFAULT_CSV.split(","))) {
            if (out.size() >= want) break;
            if (!seen.contains(def)) {
                Action a = CATALOG.get(def);
                if (a != null) {
                    out.add(a);
                    seen.add(def);
                }
            }
        }
        if (out.size() > want) return new ArrayList<>(out.subList(0, want));
        return out;
    }

    public static String toCsv(List<String> keys) {
        if (keys == null || keys.isEmpty()) return DEFAULT_CSV;
        StringBuilder sb = new StringBuilder();
        List<String> seen = new ArrayList<>();
        for (String k : keys) {
            if (k == null) continue;
            String clean = k.trim();
            if (CATALOG.containsKey(clean) && !seen.contains(clean)) {
                if (sb.length() > 0) sb.append(',');
                sb.append(clean);
                seen.add(clean);
            }
        }
        return sb.length() == 0 ? DEFAULT_CSV : sb.toString();
    }

    /** 将工具箱今日/明日课表入口映射为 MainActivity 的明确打开目标（#154）。 */
    public static String openValueForKey(String key) {
        return ACT_TOMORROW.equals(key) ? "tomorrow" : "today";
    }

    /** 计算明日课表应定位到的教学周（周日自动跨入下一周，并限制在 [1, totalWeeks] 范围内）。 */
    public static int tomorrowTargetWeek(String semesterStartYmd, String todayYmd, int fallbackWeek, int totalWeeks) {
        int maxW = Math.max(1, totalWeeks);
        if (Dates.valid(semesterStartYmd) && Dates.valid(todayYmd)) {
            String tomorrowYmd = Dates.addDays(todayYmd, 1);
            int w = Dates.weekOf(semesterStartYmd, tomorrowYmd);
            return Math.max(1, Math.min(maxW, w));
        }
        return Math.max(1, Math.min(maxW, fallbackWeek));
    }
}
