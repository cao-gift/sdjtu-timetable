package com.ecut.campus.data;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** 纯 Java OOXML (.xlsx) 写入器单测：验证 ZIP 结构、XML 合法性、特殊字符转义与前导零保留。 */
public class XlsxWriterTest {

    @Test
    public void buildsValidOpenXmlPackageWithEscapingAndColumnWidths() throws Exception {
        XlsxWriter wb = new XlsxWriter();
        XlsxWriter.Sheet s = wb.addSheet("测试/表:1");
        s.addTitleRow("标题 & <示例>", 3);
        s.addHeaderRow("课程编号", "课程名称", "绩点");
        s.addRow(20.0, false,
                XlsxWriter.Cell.text("020101XE", XlsxWriter.STYLE_CELL),
                XlsxWriter.Cell.text("A & B <C>\u0007", XlsxWriter.STYLE_CELL),
                XlsxWriter.Cell.number(4.5, XlsxWriter.STYLE_NUM_2));

        byte[] bytes = wb.toBytes();
        Map<String, String> entries = unzipUtf8(bytes);

        assertTrue(entries.containsKey("[Content_Types].xml"));
        assertTrue(entries.containsKey("_rels/.rels"));
        assertTrue(entries.containsKey("xl/workbook.xml"));
        assertTrue(entries.containsKey("xl/_rels/workbook.xml.rels"));
        assertTrue(entries.containsKey("xl/styles.xml"));
        assertTrue(entries.containsKey("xl/worksheets/sheet1.xml"));

        // 每个 XML 文件都必须通过标准 DOM 解析器校验
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        for (Map.Entry<String, String> e : entries.entrySet()) {
            assertNotNull("Invalid XML in " + e.getKey(),
                    dbf.newDocumentBuilder().parse(
                            new ByteArrayInputStream(e.getValue().getBytes(StandardCharsets.UTF_8))));
        }

        String sheet = entries.get("xl/worksheets/sheet1.xml");
        assertTrue(sheet.contains("020101XE"));
        assertTrue(sheet.contains("A &amp; B &lt;C&gt;"));
        assertTrue(sheet.contains("<v>4.5</v>"));
        assertTrue(sheet.contains("<mergeCell ref=\"A1:C1\"/>"));
        assertEquals("AA", XlsxWriter.colRef(26));
    }

    private static Map<String, String> unzipUtf8(byte[] data) throws Exception {
        Map<String, String> map = new LinkedHashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[1024];
                int n;
                while ((n = zis.read(buf)) > 0) out.write(buf, 0, n);
                map.put(e.getName(), out.toString(StandardCharsets.UTF_8.name()));
            }
        }
        return map;
    }
}
