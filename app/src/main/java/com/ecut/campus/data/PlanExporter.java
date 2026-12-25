package com.ecut.campus.data;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 培养方案 Excel (.xlsx) 导出器（纯 Java，无 Android 依赖，便于 JVM 单测）。
 *
 * 导出内容包含方案学分汇总（总学分、已获学分、修读中、毕业进度）与课程明细，
 * 联动 {@link PlanProgress} 自动标注每门课程的修读状态与成绩，微信可直接打开预览。
 */
public final class PlanExporter {

    public static final int STATUS_ALL = 0;
    public static final int STATUS_UNTAKEN = 1;
    public static final int STATUS_IN_PROGRESS = 2;
    public static final int STATUS_PASSED = 3;

    public static final String MIME_XLSX = XlsxWriter.MIME_XLSX;

    private PlanExporter() {}

    private static final class ExportRow {
        final String section, code, name, termLabel, creditRaw, hours, nature, kind, statusText, note;
        final double creditValue;
        final PlanProgress.Status progressStatus;

        ExportRow(String section, String code, String name, String termLabel,
                  String creditRaw, double creditValue, String hours,
                  String nature, String kind, PlanProgress.Status progressStatus,
                  String statusText, String note) {
            this.section = section;
            this.code = code;
            this.name = name;
            this.termLabel = termLabel;
            this.creditRaw = creditRaw;
            this.creditValue = creditValue;
            this.hours = hours;
            this.nature = nature;
            this.kind = kind;
            this.progressStatus = progressStatus;
            this.statusText = statusText;
            this.note = note;
        }
    }

    /** 生成可读的中文默认文件名。 */
    public static String suggestedFileName(boolean filtered, String dateStamp) {
        String scope = filtered ? "筛选结果" : "全部课程";
        String stamp = dateStamp == null ? "" : dateStamp.replaceAll("[^0-9_-]", "");
        return stamp.isEmpty()
                ? "培养方案_" + scope + ".xlsx"
                : "培养方案_" + scope + "_" + stamp + ".xlsx";
    }

    /** 构造当前筛选范围的可读描述。 */
    public static String scopeLabel(String termFilter, int statusFilter, String searchNeedle) {
        List<String> parts = new ArrayList<>();
        String t = termFilter == null ? "" : termFilter.trim();
        if (!t.isEmpty()) parts.add(termLabel(t));
        if (statusFilter == STATUS_PASSED) parts.add("已通过");
        else if (statusFilter == STATUS_IN_PROGRESS) parts.add("修读中");
        else if (statusFilter == STATUS_UNTAKEN) parts.add("未修");
        String q = searchNeedle == null ? "" : searchNeedle.trim();
        if (!q.isEmpty()) parts.add("关键词「" + q + "」");
        if (parts.isEmpty()) return "全部课程";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append(" · ");
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    /**
     * 导出培养方案为标准 Excel (.xlsx) 字节数组；无符合条件的课程时返回空数组。
     */
    public static byte[] toXlsx(JSONObject planData, PlanProgress progress,
                                String termFilter, int statusFilter, String searchNeedle,
                                String exportedAt) {
        if (planData == null) return new byte[0];
        JSONArray records = planData.optJSONArray("courses");
        if (records == null || records.length() == 0) return new byte[0];

        PlanProgress idx = progress != null ? progress : PlanProgress.index(null, null);
        String term = termFilter == null ? "" : termFilter.trim();
        String needle = searchNeedle == null ? "" : searchNeedle.trim().toLowerCase(Locale.ROOT);

        Map<String, List<ExportRow>> grouped = new LinkedHashMap<>();
        int totalMatched = 0;
        double matchedCredits = 0.0;
        for (int i = 0; i < records.length(); i++) {
            JSONObject c = records.optJSONObject(i);
            if (c == null) continue;
            String name = c.optString("name").trim();
            String code = c.optString("code").trim();
            if (!needle.isEmpty() && !(name + " " + code).toLowerCase(Locale.ROOT).contains(needle)) continue;
            String sem = c.optString("term").trim();
            if (!term.isEmpty() && !term.equals(sem)) continue;

            String rawStatus = c.optString("status").trim();
            PlanProgress.CourseMatch match = idx.match(code, name, rawStatus);
            if (statusFilter == STATUS_PASSED && match.status != PlanProgress.Status.PASSED) continue;
            if (statusFilter == STATUS_IN_PROGRESS && match.status != PlanProgress.Status.IN_PROGRESS) continue;
            if (statusFilter == STATUS_UNTAKEN && (match.status == PlanProgress.Status.PASSED
                    || match.status == PlanProgress.Status.IN_PROGRESS)) continue;

            String section = c.optString("system").trim();
            if (section.isEmpty()) section = c.optString("nature").trim();
            if (section.isEmpty()) section = "培养方案课程";

            String creditRaw = c.optString("credit").trim();
            double cr = SdjtuStudyFormat.parseCredit(creditRaw);
            matchedCredits += cr;
            totalMatched++;

            String statusText;
            String note = "";
            if (match.status == PlanProgress.Status.PASSED) {
                statusText = "已通过";
                if (!match.scoreLabel.isEmpty() && !"已通过".equals(match.scoreLabel)) note = match.scoreLabel;
            } else if (match.status == PlanProgress.Status.IN_PROGRESS) {
                statusText = "修读中";
                if (!match.scoreLabel.isEmpty() && !"修读中".equals(match.scoreLabel)) note = match.scoreLabel;
            } else if (match.status == PlanProgress.Status.FAILED) {
                statusText = "未通过";
                if (!match.scoreLabel.isEmpty() && !"未通过".equals(match.scoreLabel)) note = match.scoreLabel;
            } else {
                statusText = "未修";
                if (!rawStatus.isEmpty()) note = rawStatus;
            }

            grouped.computeIfAbsent(section, k -> new ArrayList<>()).add(new ExportRow(
                    section, code, name, sem.isEmpty() ? "" : termLabel(sem),
                    creditRaw, cr, c.optString("hours").trim(),
                    c.optString("nature").trim(), c.optString("kind").trim(),
                    match.status, statusText, note));
        }
        if (totalMatched == 0) return new byte[0];

        PlanProgress.Summary summary = idx.summarize(records);
        String planName = planData.optString("planChoice").trim();
        if (planName.isEmpty()) planName = "个人培养方案";
        String scope = scopeLabel(term, statusFilter, searchNeedle);
        int pct = (int) Math.round(summary.completionRatio() * 100.0);

        XlsxWriter wb = new XlsxWriter();
        XlsxWriter.Sheet sheet = wb.addSheet("培养方案")
                .minColumnWidths(16, 14, 24, 12, 9, 9, 12, 12, 10, 12);

        sheet.addTitleRow("驴驴课表 · 培养方案（仅供参考）", 10);
        sheet.addRow(22.0, false,
                XlsxWriter.Cell.text("方案名称", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.text(planName, XlsxWriter.STYLE_SUMMARY_TEXT),
                XlsxWriter.Cell.text("导出范围", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.text(scope, XlsxWriter.STYLE_SUMMARY_TEXT),
                XlsxWriter.Cell.text("导出时间", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.text(exportedAt == null ? "" : exportedAt.trim(), XlsxWriter.STYLE_SUMMARY_TEXT));
        sheet.addRow(22.0, false,
                XlsxWriter.Cell.text("方案总学分", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.number(summary.totalCredits, XlsxWriter.STYLE_SUMMARY_NUM_1),
                XlsxWriter.Cell.text("已获学分", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.number(summary.earnedCredits, XlsxWriter.STYLE_SUMMARY_NUM_1),
                XlsxWriter.Cell.text("修读中学分", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.number(summary.inProgressCredits, XlsxWriter.STYLE_SUMMARY_NUM_1),
                XlsxWriter.Cell.text("毕业进度", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.text(pct + "%", XlsxWriter.STYLE_SUMMARY_TEXT),
                XlsxWriter.Cell.text("导出学分", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.number(round1(matchedCredits), XlsxWriter.STYLE_SUMMARY_NUM_1));
        sheet.addRow(22.0, false,
                XlsxWriter.Cell.text("总课程（门）", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.integer(summary.totalCourses, XlsxWriter.STYLE_NUM_INT),
                XlsxWriter.Cell.text("必修课（门）", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.integer(summary.requiredCount, XlsxWriter.STYLE_NUM_INT),
                XlsxWriter.Cell.text("已通过", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.integer(summary.passedCount, XlsxWriter.STYLE_NUM_INT),
                XlsxWriter.Cell.text("修读中", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.integer(summary.inProgressCount, XlsxWriter.STYLE_NUM_INT),
                XlsxWriter.Cell.text("未修", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.integer(summary.untakenCount, XlsxWriter.STYLE_NUM_INT));

        sheet.addBlankRow();
        sheet.addSectionRow("课程明细（共 " + totalMatched + " 门）", 10);
        sheet.addHeaderRow("课程体系", "课程编号", "课程名称", "开设学期", "学分", "学时", "课程性质", "课程属性", "修读状态", "成绩/备注");

        for (List<ExportRow> rows : grouped.values()) {
            for (ExportRow r : rows) {
                XlsxWriter.Cell creditCell = !r.creditRaw.isEmpty() && r.creditRaw.matches("^[0-9]+(?:\\.[0-9]+)?$")
                        ? XlsxWriter.Cell.number(r.creditValue, XlsxWriter.STYLE_NUM_1)
                        : XlsxWriter.Cell.text(r.creditRaw, XlsxWriter.STYLE_CELL);
                XlsxWriter.Cell hoursCell = XlsxWriter.Cell.text(r.hours, XlsxWriter.STYLE_CELL);
                if (!r.hours.isEmpty() && r.hours.matches("^[0-9]{1,18}$")) {
                    try {
                        hoursCell = XlsxWriter.Cell.integer(Long.parseLong(r.hours), XlsxWriter.STYLE_NUM_INT);
                    } catch (NumberFormatException ignored) {}
                }
                int statusStyle = r.progressStatus == PlanProgress.Status.PASSED
                        ? XlsxWriter.STYLE_STATUS_OK
                        : (r.progressStatus == PlanProgress.Status.FAILED
                        ? XlsxWriter.STYLE_STATUS_FAIL
                        : XlsxWriter.STYLE_CELL);
                sheet.addRow(20.0, false,
                        XlsxWriter.Cell.text(r.section, XlsxWriter.STYLE_CELL),
                        XlsxWriter.Cell.text(r.code, XlsxWriter.STYLE_CELL),
                        XlsxWriter.Cell.text(r.name, XlsxWriter.STYLE_CELL),
                        XlsxWriter.Cell.text(r.termLabel, XlsxWriter.STYLE_CELL),
                        creditCell,
                        hoursCell,
                        XlsxWriter.Cell.text(r.nature, XlsxWriter.STYLE_CELL),
                        XlsxWriter.Cell.text(r.kind, XlsxWriter.STYLE_CELL),
                        XlsxWriter.Cell.text(r.statusText, statusStyle),
                        XlsxWriter.Cell.text(r.note, XlsxWriter.STYLE_CELL));
            }
        }
        return wb.toBytes();
    }

    private static String termLabel(String value) {
        return value.matches("[0-9]{1,2}") ? "第" + value + "学期" : value;
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }
}
