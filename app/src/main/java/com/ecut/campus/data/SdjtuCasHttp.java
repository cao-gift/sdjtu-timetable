package com.ecut.campus.data;

import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 交院统一认证 CAS 纯 HTTP 登录的表单解析与 Cookie 容器（纯 Java，无 Android 依赖，便于 JVM 单测）。
 *
 * 只提取表单结构与隐藏字段，不记录账号密码或令牌明文；遇到 SPA 空壳（无 SSR 表单）、验证码、
 * 前端密码加密痕迹或锁定提示时明确标识，供上层零风险回退至隐藏 WebView。
 */
public final class SdjtuCasHttp {

    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.DOTALL;
    private static final Pattern FORM_TAG = Pattern.compile("<form\\b([^>]*)>(.*?)</form>", FLAGS);
    private static final Pattern INPUT_TAG = Pattern.compile("<input\\b([^>]*)>", FLAGS);
    private static final Pattern ATTR = Pattern.compile(
            "([a-zA-Z0-9_:-]+)\\s*(?:=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'=<>`]+)))?", FLAGS);
    private static final Pattern VISIBLE_CAPTCHA_IMG = Pattern.compile(
            "<img\\b[^>]*\\b(?:src|id|class)\\s*=\\s*[\"'][^\"']*(?:captcha|kaptcha|vcode|checkcode|verify)[^\"']*[\"']",
            FLAGS);
    private static final Pattern CHALLENGE_KEYWORD = Pattern.compile(
            "autocomplete\\s*=\\s*[\"']?one-time-code[\"']?|(?:请完成|拖动|点击).*?(?:滑块|拼图|人脸|验证)",
            FLAGS);
    private static final Pattern ENCRYPT_HINT = Pattern.compile(
            "encryptPassword|pwdDefaultEncryptSalt|JSEncrypt|CryptoJS|sm2Encrypt|rsaEncrypt|__RSA__",
            FLAGS);
    private static final Pattern LOCKED_HINT = Pattern.compile(
            "账号已锁定|账户已锁定|锁定\\s*\\d+\\s*分钟|密码错误次数过多|已被禁用|冻结",
            FLAGS);
    private static final Pattern WRONG_CRED_HINT = Pattern.compile(
            "用户名或密码错误|账号或密码错误|密码错误|认证失败|Invalid\\s+credentials",
            FLAGS);
    private static final Pattern CAPTCHA_ERR_HINT = Pattern.compile(
            "验证码错误|请输入验证码|图形验证码|短信验证码|动态口令",
            FLAGS);
    private static final Pattern APP_ROOT_HINT = Pattern.compile(
            "<app-root\\b|ng-version\\s*=|id\\s*=\\s*[\"']app[\"']",
            FLAGS);
    private static final Pattern META_REFRESH = Pattern.compile(
            "<meta\\b[^>]*http-equiv\\s*=\\s*[\"']?refresh[\"']?[^>]*content\\s*=\\s*[\"'][^\"']*url\\s*=\\s*([^\"'\\s>]+)",
            FLAGS);
    private static final Pattern JS_REDIRECT = Pattern.compile(
            "(?:window\\.|top\\.|self\\.)?location(?:\\.href)?\\s*(?:=|\\.replace\\s*\\(|\\.assign\\s*\\()\\s*[\"']([^\"'\\s<>]+)[\"']",
            FLAGS);

    private SdjtuCasHttp() {}

    public static final class FormInfo {
        public boolean hasNormalForm;
        public boolean hasAppRoot;
        public boolean hasChallenge;
        public boolean hasEncryptHint;
        public String action = "";
        public String method = "";
        public final Map<String, String> hiddenFields = new LinkedHashMap<>();
        public final List<String> fieldNames = new ArrayList<>();

        /** 是否具备可直接 HTTP POST 的完整标准强智/CAS 用户名密码表单条件。 */
        public boolean isDirectlySubmittable() {
            if (!hasNormalForm || hasChallenge || hasEncryptHint) return false;
            if (!"post".equalsIgnoreCase(method)) return false;
            if (!("login".equals(action) || action.endsWith("/cas/login"))) return false;
            String type = hiddenFields.get("type");
            String eventId = hiddenFields.get("_eventId");
            String execution = hiddenFields.get("execution");
            return "UsernamePassword".equals(type)
                    && "submit".equals(eventId)
                    && execution != null && !execution.trim().isEmpty();
        }

        /** 返回完全脱敏的结构诊断摘要（仅含字段名与布尔标志，不含任何字段值）。 */
        public String diagSummary(int htmlLen) {
            return "len=" + htmlLen
                    + " form=" + hasNormalForm
                    + " spa=" + hasAppRoot
                    + " exec=" + (hiddenFields.containsKey("execution")
                    && !hiddenFields.get("execution").trim().isEmpty())
                    + " challenge=" + hasChallenge
                    + " enc=" + hasEncryptHint
                    + " fields=" + fieldNames;
        }
    }

    public enum PostFailure {
        LOCKED,
        CAPTCHA,
        WRONG_CREDENTIALS,
        UNKNOWN
    }

    /** 解析 CAS 登录页 HTML 中的 #normalLoginForm 表单结构。 */
    public static FormInfo parseLoginForm(String html) {
        FormInfo info = new FormInfo();
        if (html == null || html.isEmpty()) return info;
        info.hasAppRoot = APP_ROOT_HINT.matcher(html).find();
        info.hasEncryptHint = ENCRYPT_HINT.matcher(html).find();
        if (VISIBLE_CAPTCHA_IMG.matcher(html).find() || CHALLENGE_KEYWORD.matcher(html).find()) {
            info.hasChallenge = true;
        }

        Matcher fm = FORM_TAG.matcher(html);
        while (fm.find()) {
            Map<String, String> attrs = parseAttrs(fm.group(1));
            if (!"normalLoginForm".equals(attrs.get("id"))) continue;
            info.hasNormalForm = true;
            info.action = attrs.getOrDefault("action", "").trim();
            info.method = attrs.getOrDefault("method", "get").trim();

            Matcher im = INPUT_TAG.matcher(fm.group(2));
            while (im.find()) {
                Map<String, String> ia = parseAttrs(im.group(1));
                String name = ia.getOrDefault("name", "").trim();
                String type = ia.getOrDefault("type", "text").trim().toLowerCase(Locale.ROOT);
                String value = decodeBasicEntities(ia.getOrDefault("value", ""));
                if (!name.isEmpty()) {
                    info.fieldNames.add(name + ":" + type);
                }
                if ("hidden".equals(type)) {
                    if (!name.isEmpty()) info.hiddenFields.put(name, value);
                } else {
                    String lowerName = name.toLowerCase(Locale.ROOT);
                    if (lowerName.contains("captcha") || lowerName.contains("vcode")
                            || lowerName.contains("otp") || "one-time-code".equalsIgnoreCase(ia.get("autocomplete"))) {
                        info.hasChallenge = true;
                    }
                }
            }
            break;
        }
        return info;
    }

    /** 根据解析出的隐藏字段构造标准 application/x-www-form-urlencoded POST 表单体。 */
    public static String buildPostBody(FormInfo form, String username, String password) {
        StringBuilder sb = new StringBuilder();
        appendParam(sb, "username", username == null ? "" : username);
        appendParam(sb, "password", password == null ? "" : password);
        if (form != null) {
            for (Map.Entry<String, String> e : form.hiddenFields.entrySet()) {
                String k = e.getKey();
                if ("username".equals(k) || "password".equals(k)) continue;
                appendParam(sb, k, e.getValue() == null ? "" : e.getValue());
            }
        }
        return sb.toString();
    }

    /** 对 POST 返回 200（未 302 签发 ticket）的正文做脱敏原因分类。 */
    public static PostFailure classifyPostFailure(String html) {
        if (html == null || html.isEmpty()) return PostFailure.UNKNOWN;
        if (LOCKED_HINT.matcher(html).find()) return PostFailure.LOCKED;
        if (VISIBLE_CAPTCHA_IMG.matcher(html).find() || CAPTCHA_ERR_HINT.matcher(html).find()) {
            return PostFailure.CAPTCHA;
        }
        if (WRONG_CRED_HINT.matcher(html).find()) return PostFailure.WRONG_CREDENTIALS;
        return PostFailure.UNKNOWN;
    }

    /**
     * 提取小型跳转页（如 sso.jsp 返回的 HTTP 200 跳转脚本或 meta refresh）中的目标 URL。
     * 仅对短文档（< 8KB）生效，避免误匹配大型业务页面中的普通 JS 代码。
     */
    public static String extractHtmlRedirect(String html) {
        if (html == null || html.isEmpty() || html.length() > 8192) return "";
        Matcher meta = META_REFRESH.matcher(html);
        if (meta.find()) {
            String target = decodeBasicEntities(meta.group(1)).trim();
            if (!target.isEmpty()) return target;
        }
        Matcher js = JS_REDIRECT.matcher(html);
        if (js.find()) {
            String target = decodeBasicEntities(js.group(1)).trim();
            if (!target.isEmpty() && !target.startsWith("javascript:")) return target;
        }
        return "";
    }

    private static void appendParam(StringBuilder sb, String k, String v) {
        if (sb.length() > 0) sb.append('&');
        sb.append(urlEncode(k)).append('=').append(urlEncode(v));
    }

    private static String urlEncode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return s;
        }
    }

    private static Map<String, String> parseAttrs(String raw) {
        Map<String, String> map = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) return map;
        Matcher m = ATTR.matcher(raw);
        while (m.find()) {
            String key = m.group(1);
            if (key == null) continue;
            String val = m.group(2) != null ? m.group(2)
                    : (m.group(3) != null ? m.group(3)
                    : (m.group(4) != null ? m.group(4) : ""));
            map.put(key.toLowerCase(Locale.ROOT), val);
        }
        return map;
    }

    private static String decodeBasicEntities(String s) {
        if (s == null || s.isEmpty() || s.indexOf('&') < 0) return s == null ? "" : s;
        return s.replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">");
    }

    /**
     * 轻量级内存 Cookie 罐：在单次纯 HTTP 登录重定向链中维护 Cookie，
     * 并记录每一条响应下发的 Set-Cookie 原文，便于成功后一次性写回 WebView CookieManager。
     */
    public static final class CookieJar {

        public static final class Entry {
            public final String domain;
            public final boolean hostOnly;
            public final String path;
            public final String name;
            public final String value;
            public final boolean secure;
            public final String originUrl;
            public final String rawSetCookie;

            Entry(String domain, boolean hostOnly, String path, String name, String value,
                  boolean secure, String originUrl, String rawSetCookie) {
                this.domain = domain;
                this.hostOnly = hostOnly;
                this.path = path;
                this.name = name;
                this.value = value;
                this.secure = secure;
                this.originUrl = originUrl;
                this.rawSetCookie = rawSetCookie;
            }
        }

        private final Map<String, Entry> entries = new LinkedHashMap<>();
        private final List<Entry> received = new ArrayList<>();

        /**
         * 预置来自外部（如 WebView CookieManager）对当前具体 URL 生效的既有 Cookie：
         * 绑定到该 URL 对应路径目录，避免不同子系统（如 /cas/ 与 /jsxsd/）的同名 JSESSIONID 互相覆盖；
         * 若本次请求链中服务端已通过 Set-Cookie 下发更新值，则以最新值为准。
         */
        public void seed(String url, String cookieHeader) {
            if (url == null || cookieHeader == null || cookieHeader.trim().isEmpty()) return;
            URI uri = safeUri(url);
            if (uri == null || uri.getHost() == null) return;
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            String path = defaultPath(uri.getRawPath());
            for (String part : cookieHeader.split(";")) {
                String trimmed = part.trim();
                int eq = trimmed.indexOf('=');
                if (eq <= 0) continue;
                String name = trimmed.substring(0, eq).trim();
                String value = trimmed.substring(eq + 1).trim();
                if (name.isEmpty()) continue;
                String key = host + "|" + path + "|" + name;
                if (!entries.containsKey(key) && !hasNewerSetCookie(host, path, name)) {
                    entries.put(key, new Entry(host, true, path, name, value, false, url, null));
                }
            }
        }

        private boolean hasNewerSetCookie(String host, String reqPath, String name) {
            for (Entry e : received) {
                if (!name.equals(e.name)) continue;
                boolean hostMatch = e.hostOnly ? host.equals(e.domain)
                        : (host.equals(e.domain) || host.endsWith("." + e.domain));
                if (hostMatch && pathMatches(reqPath, e.path)) return true;
            }
            return false;
        }

        /** 解析一条响应头中的 Set-Cookie 并合入罐中。 */
        public void addSetCookie(String requestUrl, String setCookieHeader) {
            if (requestUrl == null || setCookieHeader == null || setCookieHeader.trim().isEmpty()) return;
            URI uri = safeUri(requestUrl);
            if (uri == null || uri.getHost() == null) return;
            String reqHost = uri.getHost().toLowerCase(Locale.ROOT);
            String[] parts = setCookieHeader.split(";");
            if (parts.length == 0) return;
            String nv = parts[0].trim();
            int eq = nv.indexOf('=');
            if (eq <= 0) return;
            String name = nv.substring(0, eq).trim();
            String value = nv.substring(eq + 1).trim();
            if (name.isEmpty()) return;

            String domain = reqHost;
            boolean hostOnly = true;
            String path = defaultPath(uri.getRawPath());
            boolean secure = false;
            boolean expired = false;

            for (int i = 1; i < parts.length; i++) {
                String attr = parts[i].trim();
                if (attr.isEmpty()) continue;
                int aeq = attr.indexOf('=');
                String ak = (aeq >= 0 ? attr.substring(0, aeq) : attr).trim().toLowerCase(Locale.ROOT);
                String av = aeq >= 0 ? attr.substring(aeq + 1).trim() : "";
                if ("domain".equals(ak) && !av.isEmpty()) {
                    String d = av.startsWith(".") ? av.substring(1).toLowerCase(Locale.ROOT) : av.toLowerCase(Locale.ROOT);
                    if (reqHost.equals(d) || reqHost.endsWith("." + d)) {
                        domain = d;
                        hostOnly = false;
                    }
                } else if ("path".equals(ak) && av.startsWith("/")) {
                    path = av;
                } else if ("secure".equals(ak)) {
                    secure = true;
                } else if ("max-age".equals(ak)) {
                    try {
                        if (Long.parseLong(av) <= 0) expired = true;
                    } catch (NumberFormatException ignored) {
                    }
                }
            }

            String key = domain + "|" + path + "|" + name;
            String reqDir = defaultPath(uri.getRawPath());
            String origin = uri.getScheme() + "://" + reqHost + (uri.getPort() > 0 ? ":" + uri.getPort() : "")
                    + (reqDir.endsWith("/") ? reqDir : reqDir + "/");
            Entry entry = new Entry(domain, hostOnly, path, name, value, secure, origin, setCookieHeader.trim());
            if (expired) {
                entries.remove(key);
            } else {
                entries.put(key, entry);
            }
            received.add(entry);
        }

        /** 生成适用于目标 URL 的 Cookie 请求头；同名 Cookie 按路径更具体及后写入优先去重。 */
        public String headerFor(String url) {
            URI uri = safeUri(url);
            if (uri == null || uri.getHost() == null) return "";
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            String path = uri.getRawPath();
            if (path == null || path.isEmpty()) path = "/";
            boolean isHttps = "https".equalsIgnoreCase(uri.getScheme());

            Map<String, Entry> chosen = new LinkedHashMap<>();
            for (Entry e : entries.values()) {
                if (e.secure && !isHttps) continue;
                if (e.hostOnly ? !host.equals(e.domain)
                        : !(host.equals(e.domain) || host.endsWith("." + e.domain))) continue;
                if (!pathMatches(path, e.path)) continue;
                Entry prev = chosen.get(e.name);
                if (prev == null || e.path.length() >= prev.path.length()) {
                    chosen.put(e.name, e);
                }
            }
            StringBuilder sb = new StringBuilder();
            for (Entry e : chosen.values()) {
                if (sb.length() > 0) sb.append("; ");
                sb.append(e.name).append('=').append(e.value);
            }
            return sb.toString();
        }

        /** 返回本次请求链收到的全部 Set-Cookie 记录（按接收顺序），供写回 WebView CookieManager。 */
        public List<Entry> receivedCookies() {
            return Collections.unmodifiableList(received);
        }

        private static String defaultPath(String rawPath) {
            if (rawPath == null || rawPath.isEmpty() || !rawPath.startsWith("/")) return "/";
            int lastSlash = rawPath.lastIndexOf('/');
            return lastSlash <= 0 ? "/" : rawPath.substring(0, lastSlash);
        }

        private static boolean pathMatches(String reqPath, String cookiePath) {
            if ("/".equals(cookiePath)) return true;
            if (reqPath.equals(cookiePath)) return true;
            if (reqPath.startsWith(cookiePath)) {
                return cookiePath.endsWith("/") || reqPath.charAt(cookiePath.length()) == '/';
            }
            return false;
        }

        private static URI safeUri(String url) {
            try {
                return URI.create(url);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }
}
