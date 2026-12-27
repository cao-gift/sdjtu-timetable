package com.ecut.campus;

import static org.junit.Assert.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.Test;
import org.w3c.dom.NamedNodeMap;

/** Android 12 以下桌面仍需完整的初始布局和可调整尺寸。 */
public class WidgetCompatibilityTest {
    private static final Path RES = Path.of("src/main/res");

    private static Map<String, String> attrs(Path xml) throws Exception {
        var doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.toFile());
        NamedNodeMap attrs = doc.getDocumentElement().getAttributes();
        Map<String, String> values = new TreeMap<>();
        for (int i = 0; i < attrs.getLength(); i++) {
            values.put(attrs.item(i).getNodeName(), attrs.item(i).getNodeValue());
        }
        return values;
    }

    @Test public void providersShareAllCommonAttributes() throws Exception {
        int count = 0;
        try (var paths = Files.newDirectoryStream(RES.resolve("xml"), "widget_*_info.xml")) {
            for (Path base : paths) {
                var modern = attrs(RES.resolve("xml-v31").resolve(base.getFileName()));
                assertNotNull(modern.remove("android:previewLayout"));
                assertTrue(Integer.parseInt(modern.remove("android:targetCellWidth")) > 0);
                assertTrue(Integer.parseInt(modern.remove("android:targetCellHeight")) > 0);
                assertEquals(base.toString(), attrs(base), modern);
                count++;
            }
        }
        assertTrue(count >= 14);
    }

    @Test public void providerLayoutsResolveLocally() throws Exception {
        try (var paths = Files.newDirectoryStream(RES.resolve("xml-v31"), "widget_*_info.xml")) {
            for (Path path : paths) {
                var attributes = attrs(path);
                for (String key : new String[]{"android:initialLayout", "android:previewLayout"}) {
                    String layout = attributes.get(key);
                    assertTrue(layout.startsWith("@layout/"));
                    assertTrue(layout, Files.isRegularFile(RES.resolve(layout.substring(1) + ".xml")));
                }
            }
        }
    }
}
