package com.ecut.campus.data;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 同步与自动登录分阶段耗时追踪器（纯 Java，无 Android 依赖，便于 JVM 单测）。
 * 只记录阶段名与相对毫秒数，不含任何账号、Cookie 或 URL 查询参数。
 */
public final class SyncTiming {

    private final long startMs;
    private long lastMs;
    private final Map<String, Long> stages = new LinkedHashMap<>();

    public SyncTiming(long nowMs) {
        this.startMs = nowMs;
        this.lastMs = nowMs;
    }

    /** 记录一个阶段的增量耗时；同名阶段只记首次，避免轮询刷屏。 */
    public void mark(String stage, long nowMs) {
        if (stage == null || stage.isEmpty() || stages.containsKey(stage)) return;
        long clamped = Math.max(lastMs, nowMs);
        stages.put(stage, clamped - lastMs);
        lastMs = clamped;
    }

    public long totalMs(long nowMs) {
        return Math.max(0L, nowMs - startMs);
    }

    public Map<String, Long> stages() {
        return new LinkedHashMap<>(stages);
    }

    /** 输出单行紧凑摘要，如 {@code total=2480ms (wv=110, cas=520, submit=280, dash=310, acad=760, data=500)}。 */
    public String formatSummary(long nowMs) {
        StringBuilder sb = new StringBuilder();
        sb.append("total=").append(totalMs(nowMs)).append("ms");
        if (!stages.isEmpty()) {
            sb.append(" (");
            boolean first = true;
            for (Map.Entry<String, Long> e : stages.entrySet()) {
                if (!first) sb.append(", ");
                first = false;
                sb.append(e.getKey()).append('=').append(e.getValue());
            }
            sb.append(')');
        }
        return sb.toString();
    }
}
