package com.ecut.campus.data;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 纯 Java 更新清单解析与多源路由（无 Android 依赖，便于单测）。
 * 优先请求自有国内官网（如 EdgeOne Pages）的 /latest.json 与安装包，
 * 不可用时回退到 GitHub Release 的签名清单。
 */
public final class UpdateManifest {
    private UpdateManifest() {}

    public static final int KIND_OFFICIAL_JSON = 1;
    public static final int KIND_GITHUB_API = 2;

    public static final class ReleaseInfo {
        public String tag = "";
        public String name = "";
        public String notes = "";
        public String pageUrl = "";
        public String apkUrl = "";
        public String fallbackApkUrl = "";
        public String sha256 = "";
        public long size = 0L;
        public int versionCode = 0;
    }

    public static final class Endpoint {
        public final String label;
        public final String url;
        public final String baseUrl;
        public final int kind;

        public Endpoint(String label, String url, String baseUrl, int kind) {
            this.label = label;
            this.url = url;
            this.baseUrl = baseUrl;
            this.kind = kind;
        }
    }

    public static final class DownloadSource {
        public final String label;
        public final String url;

        public DownloadSource(String label, String url) {
            this.label = label;
            this.url = url;
        }
    }

    /** 归一化官网根地址，仅允许 HTTPS；无效或非 HTTPS 返回空字符串。 */
    public static String normalizeBaseUrl(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty() || s.matches(".*\\s.*")) return "";
        String lower = s.toLowerCase(Locale.US);
        if (lower.startsWith("http://")) return "";
        if (!lower.startsWith("https://")) {
            if (s.contains(":")) return "";
            s = "https://" + s;
        }
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        if (s.length() <= "https://".length()) return "";
        return s;
    }

    /** 解析相对路径或绝对 HTTPS URL；拒绝非 HTTPS 地址。 */
    public static String resolveHttpsUrl(String baseUrl, String candidate) {
        if (candidate == null) return "";
        String s = candidate.trim();
        if (s.isEmpty()) return "";
        String lower = s.toLowerCase(Locale.US);
        if (lower.startsWith("https://")) return s;
        if (s.startsWith("/")) {
            String base = normalizeBaseUrl(baseUrl);
            if (!base.isEmpty()) {
                return "/".equals(s) ? base + "/" : base + s;
            }
        }
        return "";
    }

    /** 以安装包证书为信任根。只解析签名覆盖的原始字节，不读取外层同名字段。 */
    public static ReleaseInfo verified(String envelope, String site, String repo, java.security.PublicKey key) {
        if (key == null || envelope == null) return null;
        try {
            JSONObject wrapper = new JSONObject(envelope);
            byte[] payload = java.util.Base64.getDecoder().decode(wrapper.getString("signedPayload"));
            byte[] signature = java.util.Base64.getDecoder().decode(wrapper.getString("signature"));
            String algorithm = "EC".equalsIgnoreCase(key.getAlgorithm()) ? "SHA256withECDSA" : "SHA256withRSA";
            java.security.Signature verifier = java.security.Signature.getInstance(algorithm);
            verifier.initVerify(key);
            verifier.update(payload);
            if (!verifier.verify(signature)) return null;
            String base = normalizeBaseUrl(site);
            String releases = "https://github.com/" + repo + "/releases";
            ReleaseInfo info = parseOfficialJson(new String(payload, java.nio.charset.StandardCharsets.UTF_8),
                    base, base.isEmpty() ? releases : base + "/");
            if (info == null || info.sha256.isEmpty() || info.size <= 0 || info.versionCode <= 0
                    || !info.tag.matches("v[0-9][0-9A-Za-z._-]*")) return null;
            String apk = "lvlv-" + info.tag + ".apk";
            String direct = releases + "/download/" + info.tag + "/" + apk;
            if (!info.pageUrl.equals(base + "/") && !info.pageUrl.equals(releases)
                    && !info.pageUrl.equals(releases + "/tag/" + info.tag)) return null;
            if (!info.apkUrl.equals(base + "/downloads/" + apk) && !info.apkUrl.equals(direct)) return null;
            if (!info.fallbackApkUrl.isEmpty() && !info.fallbackApkUrl.equals(direct)) return null;
            return info;
        } catch (Exception invalid) {
            return null;
        }
    }

    public static boolean allowedDownloadHop(String url, String site) {
        try {
            java.net.URI uri = java.net.URI.create(url);
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || uri.getRawUserInfo() != null
                    || (uri.getPort() != -1 && uri.getPort() != 443)) return false;
            return host.equalsIgnoreCase(java.net.URI.create(site).getHost())
                    || host.equalsIgnoreCase("github.com") || host.equalsIgnoreCase("release-assets.githubusercontent.com")
                    || host.equalsIgnoreCase("objects.githubusercontent.com");
        } catch (Exception invalid) {
            return false;
        }
    }

    /** 生成按优先级排列的检查更新接口列表。 */
    public static List<Endpoint> checkEndpoints(String updateBaseUrl, String releaseRepository) {
        List<Endpoint> out = new ArrayList<>();
        String site = normalizeBaseUrl(updateBaseUrl);
        String repo = releaseRepository == null ? "" : releaseRepository.trim();

        if (!site.isEmpty()) {
            out.add(new Endpoint("官网", site + "/latest.json", site, KIND_OFFICIAL_JSON));
        }
        if (!repo.isEmpty()) {
            String releaseManifest = "https://github.com/" + repo + "/releases/latest/download/latest.json";
            out.add(new Endpoint("GitHub Release", releaseManifest, site, KIND_OFFICIAL_JSON));
        }
        return out;
    }

    /** 解析官网或静态托管的 latest.json。 */
    public static ReleaseInfo parseOfficialJson(String json, String baseUrl, String defaultPageUrl) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            JSONObject o = new JSONObject(json);
            String tag = o.optString("tag", "").trim();
            if (tag.isEmpty()) tag = o.optString("tag_name", "").trim();
            if (tag.isEmpty()) {
                String vn = o.optString("versionName", "").trim();
                if (!vn.isEmpty()) tag = vn.startsWith("v") || vn.startsWith("V") ? vn : "v" + vn;
            }
            if (tag.isEmpty()) return null;

            ReleaseInfo r = new ReleaseInfo();
            r.tag = tag;
            r.name = o.optString("name", tag).trim();
            if (r.name.isEmpty()) r.name = tag;
            r.notes = o.optString("notes", o.optString("body", ""));
            r.versionCode = Math.max(0, o.optInt("versionCode", 0));
            r.size = Math.max(0L, o.optLong("size", 0L));
            r.sha256 = normalizeSha256(o.optString("sha256", ""));

            String primary = resolveHttpsUrl(baseUrl, o.optString("apkUrl", ""));
            String fallback = resolveHttpsUrl(baseUrl, o.optString("githubApkUrl", ""));
            if (primary.isEmpty() && !fallback.isEmpty()) {
                primary = fallback;
                fallback = "";
            }
            r.apkUrl = primary;
            r.fallbackApkUrl = fallback.equals(primary) ? "" : fallback;

            String page = resolveHttpsUrl(baseUrl, o.optString("pageUrl", ""));
            if (page.isEmpty()) page = defaultPageUrl == null ? "" : defaultPageUrl;
            r.pageUrl = page;
            return r;
        } catch (Exception e) {
            return null;
        }
    }

    /** 解析 GitHub Releases API JSON。 */
    public static ReleaseInfo parseGitHubReleaseJson(String json, String defaultPageUrl) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            JSONObject o = new JSONObject(json);
            String tag = o.optString("tag_name", "").trim();
            if (tag.isEmpty()) return null;

            ReleaseInfo r = new ReleaseInfo();
            r.tag = tag;
            r.name = o.optString("name", tag).trim();
            if (r.name.isEmpty()) r.name = tag;
            r.notes = o.optString("body", "");
            String htmlUrl = resolveHttpsUrl("", o.optString("html_url", ""));
            r.pageUrl = htmlUrl.isEmpty() ? (defaultPageUrl == null ? "" : defaultPageUrl) : htmlUrl;

            JSONArray assets = o.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) continue;
                    if (a.optString("name", "").endsWith(".apk")) {
                        r.apkUrl = resolveHttpsUrl("", a.optString("browser_download_url", ""));
                        r.size = Math.max(0L, a.optLong("size", 0L));
                        r.sha256 = normalizeSha256(a.optString("digest", ""));
                        break;
                    }
                }
            }
            return r;
        } catch (Exception e) {
            return null;
        }
    }

    /** 生成 APK 下载源列表：官网直连优先，其次 GitHub 直连。 */
    public static List<DownloadSource> downloadSources(String apkUrl, String fallbackApkUrl) {
        List<DownloadSource> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        String primary = resolveHttpsUrl("", apkUrl);
        String fallback = resolveHttpsUrl("", fallbackApkUrl);

        if (!primary.isEmpty() && !isGitHubUrl(primary)) {
            addUnique(out, seen, "官方下载", primary);
        }
        if (isGitHubUrl(primary)) {
            addGitHubSources(out, seen, primary);
        }
        if (!fallback.isEmpty()) {
            if (isGitHubUrl(fallback)) {
                addGitHubSources(out, seen, fallback);
            } else {
                addUnique(out, seen, "备用下载", fallback);
            }
        }
        return out;
    }

    public static boolean isNewer(ReleaseInfo remote, String localVersionName, int localVersionCode) {
        if (remote == null || remote.tag == null || remote.tag.trim().isEmpty()) return false;
        int cmp = VersionCompare.compare(remote.tag, localVersionName);
        if (cmp > 0) return true;
        if (cmp < 0) return false;
        return remote.versionCode > 0 && localVersionCode > 0 && remote.versionCode > localVersionCode;
    }

    static String normalizeSha256(String raw) {
        if (raw == null) return "";
        String s = raw.trim().toLowerCase(Locale.US);
        if (s.startsWith("sha256:")) s = s.substring(7).trim();
        if (s.length() != 64) return "";
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!hex) return "";
        }
        return s;
    }

    private static boolean isGitHubUrl(String url) {
        return url != null && url.startsWith("https://github.com/");
    }

    private static void addGitHubSources(List<DownloadSource> out, Set<String> seen, String ghUrl) {
        addUnique(out, seen, "GitHub", ghUrl);
    }

    private static void addUnique(List<DownloadSource> out, Set<String> seen, String label, String url) {
        if (url == null || url.isEmpty()) return;
        if (seen.add(url)) out.add(new DownloadSource(label, url));
    }
}
