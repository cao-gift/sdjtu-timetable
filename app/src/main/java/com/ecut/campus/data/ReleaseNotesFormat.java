package com.ecut.campus.data;

import java.util.ArrayList;
import java.util.List;

/**
 * 轻量更新日志行内 Markdown 解析器（无 Android 依赖，便于 JVM 单测）。
 * 支持 **加粗** 与 `等宽代码` 片段，并清理常见标题前缀（如 ### ）。
 */
public final class ReleaseNotesFormat {

    public static final int PLAIN = 0;
    public static final int BOLD = 1;
    public static final int CODE = 2;

    public static final class Segment {
        public final int kind;
        public final String text;

        public Segment(int kind, String text) {
            this.kind = kind;
            this.text = text;
        }
    }

    private ReleaseNotesFormat() {}

    /** 解析文本中的 **加粗** 和 `代码` 标记为有序片段列表。 */
    public static List<Segment> parse(String raw) {
        List<Segment> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        String normalized = normalizeLines(raw);
        StringBuilder plain = new StringBuilder();
        int n = normalized.length();
        int i = 0;
        while (i < n) {
            if (i + 1 < n && normalized.charAt(i) == '*' && normalized.charAt(i + 1) == '*') {
                int end = normalized.indexOf("**", i + 2);
                int nl = normalized.indexOf('\n', i + 2);
                if (end > i + 2 && (nl < 0 || end < nl)) {
                    flushPlain(out, plain);
                    out.add(new Segment(BOLD, normalized.substring(i + 2, end)));
                    i = end + 2;
                    continue;
                }
            }
            if (normalized.charAt(i) == '`') {
                int end = normalized.indexOf('`', i + 1);
                int nl = normalized.indexOf('\n', i + 1);
                if (end > i + 1 && (nl < 0 || end < nl)) {
                    flushPlain(out, plain);
                    out.add(new Segment(CODE, normalized.substring(i + 1, end)));
                    i = end + 1;
                    continue;
                }
            }
            plain.append(normalized.charAt(i));
            i++;
        }
        flushPlain(out, plain);
        return out;
    }

    /** 去掉多余的 Markdown 标题井号并统一换行符。 */
    private static String normalizeLines(String raw) {
        String s = raw.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = s.split("\n", -1);
        StringBuilder sb = new StringBuilder(s.length());
        for (int idx = 0; idx < lines.length; idx++) {
            if (idx > 0) sb.append('\n');
            String line = lines[idx];
            if (line.startsWith("### ")) sb.append(line.substring(4));
            else if (line.startsWith("## ")) sb.append(line.substring(3));
            else if (line.startsWith("- ")) sb.append("• ").append(line.substring(2));
            else sb.append(line);
        }
        return sb.toString();
    }

    private static void flushPlain(List<Segment> out, StringBuilder plain) {
        if (plain.length() > 0) {
            out.add(new Segment(PLAIN, plain.toString()));
            plain.setLength(0);
        }
    }
}
