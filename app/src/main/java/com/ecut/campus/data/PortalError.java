package com.ecut.campus.data;

import java.util.Locale;

/** 识别学校 WebVPN / 教务页面返回的网络 IP 限制错误并提供可读提示。 */
public final class PortalError {
    public static final String IP_BLOCKED_TITLE = "当前网络 IP 被学校门户限制";
    public static final String IP_BLOCKED_MESSAGE =
            "学校统一门户（WebVPN）限制了当前网络出口 IP 访问（常见于代理、VPN 或部分云端/机构网络）。\n\n"
                    + "请关闭代理或 VPN，切换至手机 4G/5G 移动数据或校园网后重试；"
                    + "无需登录时也可在课表页右上角「+」手动添加课程。";

    private PortalError() {}

    /** 判断简短网页文本是否属于学校 WebVPN 防火墙返回的 IP 禁止访问提示。 */
    public static boolean isIpBlocked(String rawText) {
        if (rawText == null) return false;
        String compact = rawText.replaceAll("\\s+", "");
        if (compact.isEmpty() || compact.length() > 500) return false;
        String lower = compact.toLowerCase(Locale.ROOT);
        return lower.contains("当前ip被禁止")
                || lower.contains("ip被禁止")
                || lower.contains("禁止该ip")
                || lower.contains("ip地址被禁止")
                || lower.contains("ip受限")
                || lower.contains("当前ip不允许")
                || (lower.contains("对不起") && lower.contains("禁止访问"));
    }
}
