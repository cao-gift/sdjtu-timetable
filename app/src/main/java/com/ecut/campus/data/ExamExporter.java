package com.ecut.campus.data;

import java.util.List;

/**
 * 考试安排 Excel (.xlsx) 导出器（纯 Java，无 Android 依赖，便于 JVM 单测）。
 * 输出学期考试统计汇总与完整考试日程明细，微信/WPS/Excel 可直接打开。
 */
public final class ExamExporter {

    public static final String MIME_XLSX = XlsxWriter.MIME_XLSX;

    private ExamExporter() {}

    public static String suggestedFileName(String term, String dateStamp) {
        String cleanTerm = term == null ? "" : term.trim().replaceAll("[^0-9A-Za-z_-]", "");
        String stamp = dateStamp == null ? "" : dateStamp.replaceAll("[^0-9_-]", "");
        StringBuilder sb = new StringBuilder("考试安排");
        if (!cleanTerm.isEmpty()) sb.append('_').append(cleanTerm);
        if (!stamp.isEmpty()) sb.append('_').append(stamp);
        return sb.append(".xlsx").toString();
    }

    /** 导出考试安排为标准 Excel (.xlsx) 字节数组；无考试时返回空数组。 */
    public static byte[] toXlsx(List<ExamCountdown.Entry> entries, String term,
                                long nowMillis, String exportedAt) {
        if (entries == null || entries.isEmpty()) return new byte[0];

        List<ExamCountdown.Entry> sorted = ExamCountdown.sortTimeline(entries, nowMillis);
        ExamCountdown.Summary stats = ExamCountdown.summarize(sorted, nowMillis);
        String termTitle = (term == null || term.trim().isEmpty()) ? "本学期" : term.trim();

        XlsxWriter wb = new XlsxWriter();
        XlsxWriter.Sheet sheet = wb.addSheet("考试安排")
                .minColumnWidths(24, 14, 24, 16, 10, 22, 12);

        sheet.addTitleRow("驴驴课表 · 考试安排（" + termTitle + "）", 7);
        sheet.addRow(22.0, false,
                XlsxWriter.Cell.text("学期", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.text(termTitle, XlsxWriter.STYLE_SUMMARY_TEXT),
                XlsxWriter.Cell.text("总场次", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.integer(stats.total, XlsxWriter.STYLE_NUM_INT),
                XlsxWriter.Cell.text("导出时间", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.text(exportedAt == null ? "" : exportedAt.trim(), XlsxWriter.STYLE_SUMMARY_TEXT));
        sheet.addRow(22.0, false,
                XlsxWriter.Cell.text("待考场次", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.integer(stats.upcomingCount, XlsxWriter.STYLE_NUM_INT),
                XlsxWriter.Cell.text("时间待定", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.integer(stats.tbdCount, XlsxWriter.STYLE_NUM_INT),
                XlsxWriter.Cell.text("已结束", XlsxWriter.STYLE_SUMMARY_KEY),
                XlsxWriter.Cell.integer(stats.finishedCount, XlsxWriter.STYLE_NUM_INT));

        sheet.addBlankRow();
        sheet.addSectionRow("考试日程明细（共 " + sorted.size() + " 场）", 7);
        sheet.addHeaderRow("课程名称", "课程代码", "考试时间", "考场", "座位号", "监考老师", "状态");

        for (ExamCountdown.Entry e : sorted) {
            String cd = ExamCountdown.countdownLabel(e, nowMillis);
            String timeText = ExamCountdown.formatExamTime(e);
            int statusStyle = "已结束".equals(cd)
                    ? XlsxWriter.STYLE_STATUS_OK
                    : ("待公布".equals(cd) ? XlsxWriter.STYLE_CELL : XlsxWriter.STYLE_SUMMARY_TEXT);
            sheet.addRow(20.0, false,
                    XlsxWriter.Cell.text(e.name, XlsxWriter.STYLE_CELL),
                    XlsxWriter.Cell.text(e.code, XlsxWriter.STYLE_CELL),
                    XlsxWriter.Cell.text(timeText, XlsxWriter.STYLE_CELL),
                    XlsxWriter.Cell.text(e.room, XlsxWriter.STYLE_CELL),
                    XlsxWriter.Cell.text(e.seat, XlsxWriter.STYLE_CELL),
                    XlsxWriter.Cell.text(e.invigilator, XlsxWriter.STYLE_CELL),
                    XlsxWriter.Cell.text(cd, statusStyle));
        }
        return wb.toBytes();
    }
}
