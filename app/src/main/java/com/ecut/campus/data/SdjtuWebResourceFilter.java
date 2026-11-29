package com.ecut.campus.data;

import java.net.URI;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 隐藏同步 WebView 的静态资源过滤器（纯 Java，无 Android 依赖）。
 *
 * 在不可见的自动登录 / 后台教务同步 WebView 中，跳过无用的装饰图片、字体与音视频下载，
 * 同时严格保留 HTML / JS / CSS（计算样式供表单可见性校验）以及一切验证码 / 指纹 / 认证相关资源。
 */
public final class SdjtuWebResourceFilter {

    private static final Set<String> FONT_OR_MEDIA_EXTS = new HashSet<>(Arrays.asList(
            "woff", "woff2", "ttf", "otf", "eot",
            "mp4", "webm", "ogg", "mp3", "wav", "avi", "mov"
    ));

    private static final Set<String> IMAGE_EXTS = new HashSet<>(Arrays.asList(
            "png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "svg"
    ));

    /** URL 任一部分命中以下关键词时，一律放行图片（避免误拦验证码、滑块或二维码，破坏人工校验探测）。 */
    private static final String[] SENSITIVE_IMAGE_KEYWORDS = {
            "captcha", "kaptcha", "verify", "vcode", "checkcode", "seccode",
            "authcode", "imgcode", "slider", "puzzle", "jigsaw", "challenge",
            "qrcode", "qr", "code", "valid", "rand", "fingerprint", "face", "auth"
    };

    private SdjtuWebResourceFilter() {}

    /**
     * 判断隐藏同步 WebView 中的子资源是否可以安全短路为空响应。
     *
     * @param url            请求地址
     * @param isForMainFrame 是否主文档导航（主文档永不拦截）
     */
    public static boolean shouldBlockInHiddenSync(String url, boolean isForMainFrame) {
        if (isForMainFrame || url == null || url.isEmpty()) return false;
        String lower = url.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false;

        String path;
        try {
            URI uri = URI.create(url);
            path = uri.getRawPath();
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (path == null || path.isEmpty()) return false;

        String ext = extensionOf(path);
        if (ext.isEmpty()) return false;
        if (FONT_OR_MEDIA_EXTS.contains(ext)) return true;
        if (!IMAGE_EXTS.contains(ext)) return false;

        for (String kw : SENSITIVE_IMAGE_KEYWORDS) {
            if (lower.contains(kw)) return false;
        }
        return true;
    }

    private static String extensionOf(String path) {
        int slash = path.lastIndexOf('/');
        int dot = path.lastIndexOf('.');
        if (dot <= slash || dot >= path.length() - 1) return "";
        String ext = path.substring(dot + 1).toLowerCase(Locale.ROOT);
        // 去掉类似 .png;jsessionid=... 的路径参数
        int semi = ext.indexOf(';');
        if (semi >= 0) ext = ext.substring(0, semi);
        return ext;
    }
}
