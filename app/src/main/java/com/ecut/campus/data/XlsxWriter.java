package com.ecut.campus.data;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 极简纯 Java OOXML (.xlsx) 写入器（无第三方依赖、无 Android 依赖，便于 JVM 单测）。
 *
 * 输出标准 OpenXML 工作簿，可被微信文件预览、WPS、Microsoft Excel、Apple Numbers 与 LibreOffice 直接打开：
 * - 文本单元格使用 {@code inlineStr}，无需共享字符串表且保留课程号前导零；
 * - 数值单元格支持整数 / 1 位小数 / 2 位小数格式；
 * - 自动按中文双宽估算列宽，避免日期与课程名被截断或出现 {@code #########}。
 */
public final class XlsxWriter {

    public static final String MIME_XLSX =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    public static final int STYLE_DEFAULT = 0;
    public static final int STYLE_TITLE = 1;
    public static final int STYLE_SECTION = 2;
    public static final int STYLE_HEADER = 3;
    public static final int STYLE_CELL = 4;
    public static final int STYLE_NUM_INT = 5;
    public static final int STYLE_NUM_1 = 6;
    public static final int STYLE_NUM_2 = 7;
    public static final int STYLE_SUMMARY_KEY = 8;
    public static final int STYLE_SUMMARY_TEXT = 9;
    public static final int STYLE_SUMMARY_NUM_2 = 10;
    public static final int STYLE_SUMMARY_NUM_1 = 11;
    public static final int STYLE_STATUS_OK = 12;
    public static final int STYLE_STATUS_FAIL = 13;

    public static final class Cell {
        final boolean numeric;
        final String text;
        final double numValue;
        final int style;

        private Cell(boolean numeric, String text, double numValue, int style) {
            this.numeric = numeric;
            this.text = text == null ? "" : text;
            this.numValue = numValue;
            this.style = style;
        }

        public static Cell text(String value, int style) {
            return new Cell(false, value, 0.0, style);
        }

        public static Cell number(double value, int style) {
            if (!Double.isFinite(value)) return text("", style);
            return new Cell(true, "", value, style);
        }

        public static Cell integer(long value, int style) {
            return new Cell(true, "", (double) value, style);
        }
    }

    public static final class Sheet {
        final String name;
        final List<Row> rows = new ArrayList<>();
        final List<String> merges = new ArrayList<>();
        final List<Double> minWidths = new ArrayList<>();

        Sheet(String name) {
            this.name = sanitizeSheetName(name);
        }

        public Sheet minColumnWidths(double... widths) {
            minWidths.clear();
            if (widths != null) {
                for (double w : widths) minWidths.add(w);
            }
            return this;
        }

        public Sheet addBlankRow() {
            rows.add(new Row(new Cell[0], 0.0, false));
            return this;
        }

        public Sheet addRow(Cell... cells) {
            rows.add(new Row(cells == null ? new Cell[0] : cells, 0.0, false));
            return this;
        }

        public Sheet addRow(double heightPt, boolean skipWidthCalc, Cell... cells) {
            rows.add(new Row(cells == null ? new Cell[0] : cells, heightPt, skipWidthCalc));
            return this;
        }

        /** 添加首行/标题行并跨 {@code colCount} 列合并。 */
        public Sheet addTitleRow(String title, int colCount) {
            int rowIdx = rows.size() + 1;
            rows.add(new Row(new Cell[]{Cell.text(title, STYLE_TITLE)}, 26.0, true));
            if (colCount > 1) {
                merges.add("A" + rowIdx + ":" + colRef(colCount - 1) + rowIdx);
            }
            return this;
        }

        public Sheet addSectionRow(String title, int colCount) {
            int rowIdx = rows.size() + 1;
            rows.add(new Row(new Cell[]{Cell.text(title, STYLE_SECTION)}, 22.0, true));
            if (colCount > 1) {
                merges.add("A" + rowIdx + ":" + colRef(colCount - 1) + rowIdx);
            }
            return this;
        }

        public Sheet addHeaderRow(String... headers) {
            Cell[] cells = new Cell[headers.length];
            for (int i = 0; i < headers.length; i++) {
                cells[i] = Cell.text(headers[i], STYLE_HEADER);
            }
            rows.add(new Row(cells, 22.0, false));
            return this;
        }

        public Sheet merge(int rowOneBased, int startColZeroBased, int endColZeroBased) {
            if (endColZeroBased > startColZeroBased && rowOneBased >= 1) {
                merges.add(colRef(startColZeroBased) + rowOneBased + ":" + colRef(endColZeroBased) + rowOneBased);
            }
            return this;
        }
    }

    private static final class Row {
        final Cell[] cells;
        final double heightPt;
        final boolean skipWidthCalc;

        Row(Cell[] cells, double heightPt, boolean skipWidthCalc) {
            this.cells = cells;
            this.heightPt = heightPt;
            this.skipWidthCalc = skipWidthCalc;
        }
    }

    private final List<Sheet> sheets = new ArrayList<>();

    public Sheet addSheet(String name) {
        String base = sanitizeSheetName(name);
        String unique = base;
        int suffix = 2;
        while (hasSheetName(unique)) {
            String tag = "_" + suffix++;
            String head = base.length() + tag.length() > 31 ? base.substring(0, 31 - tag.length()) : base;
            unique = head + tag;
        }
        Sheet s = new Sheet(unique);
        sheets.add(s);
        return s;
    }

    private boolean hasSheetName(String candidate) {
        for (Sheet s : sheets) {
            if (s.name.equalsIgnoreCase(candidate)) return true;
        }
        return false;
    }

    public byte[] toBytes() {
        if (sheets.isEmpty()) addSheet("Sheet1");
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            writeEntry(zos, "[Content_Types].xml", buildContentTypes());
            writeEntry(zos, "_rels/.rels", buildRootRels());
            writeEntry(zos, "xl/workbook.xml", buildWorkbook());
            writeEntry(zos, "xl/_rels/workbook.xml.rels", buildWorkbookRels());
            writeEntry(zos, "xl/styles.xml", buildStyles());
            for (int i = 0; i < sheets.size(); i++) {
                writeEntry(zos, "xl/worksheets/sheet" + (i + 1) + ".xml", buildSheetXml(sheets.get(i)));
            }
            zos.finish();
            return baos.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to build xlsx", e);
        }
    }

    private static void writeEntry(ZipOutputStream zos, String path, String content) throws IOException {
        ZipEntry entry = new ZipEntry(path);
        zos.putNextEntry(entry);
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    private String buildContentTypes() {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
        sb.append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">");
        sb.append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>");
        sb.append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>");
        sb.append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>");
        sb.append("<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
        for (int i = 0; i < sheets.size(); i++) {
            sb.append("<Override PartName=\"/xl/worksheets/sheet").append(i + 1)
                    .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
        }
        sb.append("</Types>");
        return sb.toString();
    }

    private static String buildRootRels() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
                + "</Relationships>";
    }

    private String buildWorkbook() {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
        sb.append("<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" ");
        sb.append("xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">");
        sb.append("<sheets>");
        for (int i = 0; i < sheets.size(); i++) {
            sb.append("<sheet name=\"").append(escapeXmlAttr(sheets.get(i).name))
                    .append("\" sheetId=\"").append(i + 1)
                    .append("\" r:id=\"rId").append(i + 1).append("\"/>");
        }
        sb.append("</sheets></workbook>");
        return sb.toString();
    }

    private String buildWorkbookRels() {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
        sb.append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
        for (int i = 0; i < sheets.size(); i++) {
            sb.append("<Relationship Id=\"rId").append(i + 1)
                    .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet")
                    .append(i + 1).append(".xml\"/>");
        }
        sb.append("<Relationship Id=\"rId").append(sheets.size() + 1)
                .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>");
        sb.append("</Relationships>");
        return sb.toString();
    }

    private static String buildStyles() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                + "<numFmts count=\"1\">"
                + "<numFmt numFmtId=\"164\" formatCode=\"0.0\"/>"
                + "</numFmts>"
                + "<fonts count=\"6\">"
                + "<font><sz val=\"11\"/><color rgb=\"FF111111\"/><name val=\"Microsoft YaHei\"/></font>"
                + "<font><b/><sz val=\"14\"/><color rgb=\"FF111111\"/><name val=\"Microsoft YaHei\"/></font>"
                + "<font><b/><sz val=\"11\"/><color rgb=\"FF111111\"/><name val=\"Microsoft YaHei\"/></font>"
                + "<font><b/><sz val=\"11\"/><color rgb=\"FF55554F\"/><name val=\"Microsoft YaHei\"/></font>"
                + "<font><b/><sz val=\"11\"/><color rgb=\"FF1F6B48\"/><name val=\"Microsoft YaHei\"/></font>"
                + "<font><b/><sz val=\"11\"/><color rgb=\"FFC93B2B\"/><name val=\"Microsoft YaHei\"/></font>"
                + "</fonts>"
                + "<fills count=\"4\">"
                + "<fill><patternFill patternType=\"none\"/></fill>"
                + "<fill><patternFill patternType=\"gray125\"/></fill>"
                + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFF2F1EC\"/><bgColor indexed=\"64\"/></patternFill></fill>"
                + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFF7F6F2\"/><bgColor indexed=\"64\"/></patternFill></fill>"
                + "</fills>"
                + "<borders count=\"3\">"
                + "<border><left/><right/><top/><bottom/><diagonal/></border>"
                + "<border>"
                + "<left style=\"thin\"><color rgb=\"FFD9D7CF\"/></left>"
                + "<right style=\"thin\"><color rgb=\"FFD9D7CF\"/></right>"
                + "<top style=\"thin\"><color rgb=\"FFD9D7CF\"/></top>"
                + "<bottom style=\"thin\"><color rgb=\"FFD9D7CF\"/></bottom>"
                + "<diagonal/>"
                + "</border>"
                + "<border>"
                + "<left style=\"thin\"><color rgb=\"FFE5E3DC\"/></left>"
                + "<right style=\"thin\"><color rgb=\"FFE5E3DC\"/></right>"
                + "<top style=\"thin\"><color rgb=\"FFE5E3DC\"/></top>"
                + "<bottom style=\"thin\"><color rgb=\"FFE5E3DC\"/></bottom>"
                + "<diagonal/>"
                + "</border>"
                + "</borders>"
                + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                + "<cellXfs count=\"14\">"
                // 0: DEFAULT
                + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"><alignment vertical=\"center\"/></xf>"
                // 1: TITLE
                + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyAlignment=\"1\"><alignment horizontal=\"left\" vertical=\"center\"/></xf>"
                // 2: SECTION
                + "<xf numFmtId=\"0\" fontId=\"2\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyAlignment=\"1\"><alignment horizontal=\"left\" vertical=\"center\"/></xf>"
                // 3: HEADER
                + "<xf numFmtId=\"0\" fontId=\"2\" fillId=\"2\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"left\" vertical=\"center\"/></xf>"
                // 4: CELL
                + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"2\" xfId=\"0\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"left\" vertical=\"center\"/></xf>"
                // 5: NUM_INT
                + "<xf numFmtId=\"1\" fontId=\"0\" fillId=\"0\" borderId=\"2\" xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"right\" vertical=\"center\"/></xf>"
                // 6: NUM_1
                + "<xf numFmtId=\"164\" fontId=\"0\" fillId=\"0\" borderId=\"2\" xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"right\" vertical=\"center\"/></xf>"
                // 7: NUM_2
                + "<xf numFmtId=\"2\" fontId=\"0\" fillId=\"0\" borderId=\"2\" xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"right\" vertical=\"center\"/></xf>"
                // 8: SUMMARY_KEY
                + "<xf numFmtId=\"0\" fontId=\"3\" fillId=\"3\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"left\" vertical=\"center\"/></xf>"
                // 9: SUMMARY_TEXT
                + "<xf numFmtId=\"0\" fontId=\"2\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"left\" vertical=\"center\"/></xf>"
                // 10: SUMMARY_NUM_2
                + "<xf numFmtId=\"2\" fontId=\"2\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"right\" vertical=\"center\"/></xf>"
                // 11: SUMMARY_NUM_1
                + "<xf numFmtId=\"164\" fontId=\"2\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"right\" vertical=\"center\"/></xf>"
                // 12: STATUS_OK
                + "<xf numFmtId=\"0\" fontId=\"4\" fillId=\"0\" borderId=\"2\" xfId=\"0\" applyFont=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>"
                // 13: STATUS_FAIL
                + "<xf numFmtId=\"0\" fontId=\"5\" fillId=\"0\" borderId=\"2\" xfId=\"0\" applyFont=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>"
                + "</cellXfs>"
                + "</styleSheet>";
    }

    private static String buildSheetXml(Sheet sheet) {
        int maxCols = sheet.minWidths.size();
        for (Row r : sheet.rows) {
            if (r.cells.length > maxCols) maxCols = r.cells.length;
        }
        double[] colWidths = new double[maxCols];
        Arrays.fill(colWidths, 9.0);
        for (int i = 0; i < sheet.minWidths.size(); i++) {
            colWidths[i] = Math.max(colWidths[i], sheet.minWidths.get(i));
        }
        for (Row r : sheet.rows) {
            if (r.skipWidthCalc) continue;
            for (int c = 0; c < r.cells.length; c++) {
                Cell cell = r.cells[c];
                if (cell == null) continue;
                String sample = cell.numeric ? formatNumberSample(cell.numValue, cell.style) : cell.text;
                double w = Math.min(44.0, estimateDisplayWidth(sample) + 4.0);
                if (w > colWidths[c]) colWidths[c] = w;
            }
        }

        StringBuilder sb = new StringBuilder(4096);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
        sb.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">");
        sb.append("<sheetViews><sheetView workbookViewId=\"0\"/></sheetViews>");
        sb.append("<sheetFormatPr defaultRowHeight=\"20\"/>");
        if (maxCols > 0) {
            sb.append("<cols>");
            for (int c = 0; c < maxCols; c++) {
                sb.append("<col min=\"").append(c + 1).append("\" max=\"").append(c + 1)
                        .append("\" width=\"").append(String.format(Locale.US, "%.2f", colWidths[c]))
                        .append("\" customWidth=\"1\"/>");
            }
            sb.append("</cols>");
        }
        sb.append("<sheetData>");
        for (int rIdx = 0; rIdx < sheet.rows.size(); rIdx++) {
            Row r = sheet.rows.get(rIdx);
            int rowNum = rIdx + 1;
            if (r.cells.length == 0) continue;
            sb.append("<row r=\"").append(rowNum).append("\"");
            if (r.heightPt > 0.0) {
                sb.append(" ht=\"").append(String.format(Locale.US, "%.1f", r.heightPt))
                        .append("\" customHeight=\"1\"");
            }
            sb.append(">");
            for (int cIdx = 0; cIdx < r.cells.length; cIdx++) {
                Cell cell = r.cells[cIdx];
                if (cell == null) continue;
                String ref = colRef(cIdx) + rowNum;
                if (cell.numeric) {
                    sb.append("<c r=\"").append(ref).append("\" s=\"").append(cell.style).append("\"><v>")
                            .append(formatXmlNumber(cell.numValue)).append("</v></c>");
                } else {
                    String safe = sanitizeXmlText(cell.text);
                    sb.append("<c r=\"").append(ref).append("\" s=\"").append(cell.style)
                            .append("\" t=\"inlineStr\"><is><t");
                    if (!safe.isEmpty() && (Character.isWhitespace(safe.charAt(0))
                            || Character.isWhitespace(safe.charAt(safe.length() - 1)))) {
                        sb.append(" xml:space=\"preserve\"");
                    }
                    sb.append(">").append(escapeXmlText(safe)).append("</t></is></c>");
                }
            }
            sb.append("</row>");
        }
        sb.append("</sheetData>");
        if (!sheet.merges.isEmpty()) {
            sb.append("<mergeCells count=\"").append(sheet.merges.size()).append("\">");
            for (String m : sheet.merges) {
                sb.append("<mergeCell ref=\"").append(m).append("\"/>");
            }
            sb.append("</mergeCells>");
        }
        sb.append("</worksheet>");
        return sb.toString();
    }

    static String colRef(int zeroBasedCol) {
        StringBuilder sb = new StringBuilder();
        int n = zeroBasedCol;
        while (n >= 0) {
            sb.append((char) ('A' + (n % 26)));
            n = (n / 26) - 1;
        }
        return sb.reverse().toString();
    }

    private static double estimateDisplayWidth(String s) {
        if (s == null || s.isEmpty()) return 0.0;
        double w = 0.0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            w += (ch > 0x7F) ? 2.1 : 1.1;
        }
        return w;
    }

    private static String formatNumberSample(double v, int style) {
        if (style == STYLE_NUM_INT) return String.valueOf(Math.round(v));
        if (style == STYLE_NUM_2 || style == STYLE_SUMMARY_NUM_2) return String.format(Locale.US, "%.2f", v);
        if (style == STYLE_NUM_1 || style == STYLE_SUMMARY_NUM_1) return String.format(Locale.US, "%.1f", v);
        return formatXmlNumber(v);
    }

    private static String formatXmlNumber(double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-9 && Math.abs(v) < 1e15) {
            return String.valueOf((long) Math.rint(v));
        }
        return String.format(Locale.US, "%.6f", v).replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private static String sanitizeSheetName(String raw) {
        String s = raw == null ? "" : raw.replaceAll("[:\\\\/?*\\[\\]]", " ").trim();
        if (s.isEmpty()) s = "Sheet1";
        return s.length() > 31 ? s.substring(0, 31) : s;
    }

    private static String sanitizeXmlText(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); ) {
            int cp = raw.codePointAt(i);
            int len = Character.charCount(cp);
            i += len;
            // XML 1.0 合法字符（含 U+10000..U+10FFFF 生僻汉字与 Emoji 代理对，过滤孤立代理与非法控制字符）
            if (cp == '\t' || cp == '\n' || cp == '\r'
                    || (cp >= 0x20 && cp <= 0xD7FF)
                    || (cp >= 0xE000 && cp <= 0xFFFD)
                    || (cp >= 0x10000 && cp <= 0x10FFFF)) {
                sb.appendCodePoint(cp);
            }
        }
        return sb.toString();
    }

    private static String escapeXmlText(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '&') sb.append("&amp;");
            else if (ch == '<') sb.append("&lt;");
            else if (ch == '>') sb.append("&gt;");
            else sb.append(ch);
        }
        return sb.toString();
    }

    private static String escapeXmlAttr(String s) {
        return escapeXmlText(sanitizeXmlText(s)).replace("\"", "&quot;").replace("'", "&apos;");
    }
}
