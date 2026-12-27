package com.ecut.campus.data;

import java.util.ArrayList;
import java.util.List;

/**
 * 教务课表中的周次表达式解析。
 *
 * 真实样本（本机）：{@code 5-12周}、{@code 10-13周}、{@code 9-16周}
 * 必须兼容但本机未出现：
 *   {@code 1-5周,7-12周}   多区间
 *   {@code 1-16周(单)} / {@code 1-16周(双)}   单双周
 *   {@code 1,3,5,7周}      离散周（[ODD]）
 *   {@code 3周}            单周
 *   {@code 1-16周(单周)} / {@code 1-16周(双周)}
 *   {@code 1-16}           无「周」字
 *
 * 解析失败不抛异常：返回 [ODD] 表示「全周都上」是错的，宁可返回空表示「无法判断」，
 * 由上层决定降级策略（保底按全周显示，避免课程凭空消失）。
 */
public final class WeekRange {

    /** 全应用统一支持的最大周次上限（解析、导入、分享码、日历导出一致）。 */
    public static final int MAX_WEEK = 60;

    private WeekRange() {}

    /** 解析结果 */
    public static final class Parsed {
        /** 周次列表，升序去重。解析失败时为空 */
        public final List<Integer> weeks;
        /** 原文是否含「单」/「双」标记 */
        public final boolean hasParity;
        /** 单周 true / 双周 false / 无标记 null */
        public final Boolean oddOnly;
        /** 原始表达式 */
        public final String raw;

        Parsed(List<Integer> weeks, boolean hasParity, Boolean oddOnly, String raw) {
            this.weeks = weeks;
            this.hasParity = hasParity;
            this.oddOnly = oddOnly;
            this.raw = raw;
        }

        public boolean ok() {
            return !weeks.isEmpty();
        }

        public boolean contains(int week) {
            return weeks.contains(week);
        }

        public int min() {
            return weeks.isEmpty() ? 0 : weeks.get(0);
        }

        public int max() {
            return weeks.isEmpty() ? 0 : weeks.get(weeks.size() - 1);
        }
    }

    /**
     * 解析周次表达式。
     *
     * @param expr 如 {@code 5-12周}、{@code 1-5周,7-12周}、{@code 1-16周(单)}
     * @return 永不为 null；解析失败时 {@link Parsed#ok()} 为 false
     */
    public static Parsed parse(String expr) {
        String raw = expr == null ? "" : expr.trim();
        if (raw.isEmpty()) return new Parsed(new ArrayList<>(), false, null, raw);

        // 1. 统一区间连接符与多段分隔符，确保「1至4周」「1~4周」「1-4周(单),5-8周(双)」都能分段识别
        String normalized = raw
                .replace('，', ',')
                .replace('、', ',')
                .replace(';', ',')
                .replace('；', ',')
                .replace('至', '-')
                .replace('到', '-')
                .replace('~', '-')
                .replace('～', '-')
                .replace('—', '-')
                .replace('–', '-')
                .replace('－', '-');
        // 兼容「1-4周(单)5-8周(双)」无逗号直接拼接的写法
        normalized = normalized.replaceAll("([单双][周)）]*)\\s*(?=\\d)", "$1,");

        String[] rawSegments = normalized.split(",");
        boolean anyOdd = false;
        boolean anyEven = false;
        int paritySegCount = 0;
        int nonEmptySegs = 0;
        String lastNonEmpty = "";
        for (String seg : rawSegments) {
            String trimmed = seg.trim();
            if (trimmed.isEmpty()) continue;
            nonEmptySegs++;
            lastNonEmpty = trimmed;
            boolean hasO = trimmed.contains("单");
            boolean hasE = trimmed.contains("双");
            if (hasO) anyOdd = true;
            if (hasE) anyEven = true;
            if (hasO || hasE) paritySegCount++;
        }

        boolean hasParity = anyOdd || anyEven;
        Boolean globalOddOnly = null;
        if (anyOdd && !anyEven) globalOddOnly = Boolean.TRUE;
        else if (anyEven && !anyOdd) globalOddOnly = Boolean.FALSE;

        // 若多段表达式仅末段带统一单双标记（如 "1-4,7-10周(单)"），仅让未独立写“周”字的前置段继承该单双标记；
        // 类似 "1-4周,7-10周(单)" 中前段已独立完结（含“周”字），不强行继承后段单双周。
        boolean inheritTrailingParity = nonEmptySegs > 1 && paritySegCount == 1 && globalOddOnly != null
                && (lastNonEmpty.contains("单") || lastNonEmpty.contains("双"));

        List<Integer> result = new ArrayList<>();
        for (String seg : rawSegments) {
            if (seg.trim().isEmpty()) continue;
            Boolean segOdd = null;
            if (seg.contains("单") && !seg.contains("双")) segOdd = Boolean.TRUE;
            else if (seg.contains("双") && !seg.contains("单")) segOdd = Boolean.FALSE;
            else if (inheritTrailingParity && !seg.contains("周")) segOdd = globalOddOnly;

            StringBuilder sb = new StringBuilder(seg.length());
            for (int i = 0; i < seg.length(); i++) {
                char c = seg.charAt(i);
                if ((c >= '0' && c <= '9') || c == '-') sb.append(c);
            }
            String part = sb.toString();
            if (part.isEmpty()) continue;

            List<Integer> segWeeks = new ArrayList<>();
            int dash = part.indexOf('-');
            if (dash > 0 && dash < part.length() - 1) {
                Integer a = toInt(part.substring(0, dash));
                Integer b = toInt(part.substring(dash + 1));
                if (a == null || b == null) continue;
                if (a > b) { int t = a; a = b; b = t; }
                if (b - a > MAX_WEEK || a < 1 || b > MAX_WEEK) continue;
                for (int w = a; w <= b; w++) addDistinct(segWeeks, w);
            } else {
                Integer a = toInt(part.replace("-", ""));
                if (a != null && a > 0 && a <= MAX_WEEK) addDistinct(segWeeks, a);
            }

            if (segOdd != null) {
                for (int w : segWeeks) {
                    boolean isOdd = (w % 2 == 1);
                    if (segOdd ? isOdd : !isOdd) addDistinct(result, w);
                }
            } else {
                for (int w : segWeeks) addDistinct(result, w);
            }
        }

        result = sortedDistinct(result);
        return new Parsed(result, hasParity, globalOddOnly, raw);
    }

    /** 检查周次表达式中是否包含超过 MAX_WEEK 或 ≤0 的越界数字（用于分享码与导入严格拦截）。 */
    public static boolean hasOutOfRangeWeek(String expr) {
        if (expr == null || expr.trim().isEmpty()) return false;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d+").matcher(expr);
        while (m.find()) {
            try {
                int v = Integer.parseInt(m.group());
                if (v <= 0 || v > MAX_WEEK) return true;
            } catch (NumberFormatException e) {
                return true;
            }
        }
        return false;
    }

    /** 导入时不接受只解析出部分区段的表达式。 */
    public static boolean validImport(String raw) {
        if (raw == null || hasOutOfRangeWeek(raw) || !parse(raw).ok()) return false;
        for (String part : raw.split("[,，、;；]", -1)) {
            String segment = part.trim();
            if (segment.matches(".*[^0-9\\s第周单双()（）\\[\\]至到~～—–－\\-].*")
                    || segment.matches(".*\\d\\s+\\d.*")
                    || segment.matches("^[^0-9]*[-至到~～—–－].*|.*[-至到~～—–－][^0-9]*$")
                    || !parse(segment).ok()) return false;
        }
        return true;
    }

    /** 便捷方法：判断某周是否上课。解析失败时返回 true（保底显示，避免课程消失） */
    public static boolean isActive(String expr, int week) {
        Parsed p = parse(expr);
        if (!p.ok()) return true;
        return p.contains(week);
    }

    private static Integer toInt(String s) {
        if (s == null || s.isEmpty()) return null;
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static void addDistinct(List<Integer> list, int v) {
        if (v <= 0 || v > MAX_WEEK) return;
        if (!list.contains(v)) list.add(v);
    }

    private static List<Integer> sortedDistinct(List<Integer> in) {
        List<Integer> out = new ArrayList<>();
        for (int v : in) if (!out.contains(v)) out.add(v);
        out.sort(Integer::compareTo);
        return out;
    }

    /** 把周次列表压回区间表达式，用于导入导出时的紧凑表示 */
    public static String compress(List<Integer> weeks) {
        if (weeks == null || weeks.isEmpty()) return "";
        List<Integer> s = sortedDistinct(weeks);
        StringBuilder sb = new StringBuilder();
        int runStart = s.get(0);
        int prev = runStart;
        for (int i = 1; i <= s.size(); i++) {
            int cur = (i < s.size()) ? s.get(i) : Integer.MIN_VALUE;
            if (cur == prev + 1) {
                prev = cur;
                continue;
            }
            // 收尾一个区间
            if (sb.length() > 0) sb.append(',');
            if (runStart == prev) sb.append(runStart);
            else sb.append(runStart).append('-').append(prev);
            if (cur != Integer.MIN_VALUE) {
                runStart = cur;
                prev = cur;
            }
        }
        return sb.toString();
    }

    /** 把周次列表格式化成可读区间（连续单双周折叠为 1-15(单) / 2-16(双)）。 */
    public static String weekExpr(List<Integer> weeks) {
        if (weeks == null || weeks.isEmpty()) return "";
        List<Integer> w = sortedDistinct(weeks);
        if (w.size() >= 3) {
            boolean step2 = true;
            for (int i = 1; i < w.size(); i++) {
                if (w.get(i) - w.get(i - 1) != 2) {
                    step2 = false;
                    break;
                }
            }
            if (step2) {
                return w.get(0) + "-" + w.get(w.size() - 1) + (w.get(0) % 2 == 1 ? "(单)" : "(双)");
            }
        }
        return compress(w);
    }
}
