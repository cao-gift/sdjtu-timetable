package com.ecut.campus;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import com.ecut.campus.data.UpdateManifest;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.List;

/** 检查新版本：优先请求自有官网静态清单，失败后回退到 GitHub Release 的签名清单。 */
public final class Updater {
    private Updater() {}

    private static final String REPO = BuildConfig.RELEASE_REPOSITORY == null ? "" : BuildConfig.RELEASE_REPOSITORY.trim();
    public static final String SITE_URL = UpdateManifest.normalizeBaseUrl(BuildConfig.UPDATE_BASE_URL);
    public static final String REPO_URL = "https://github.com/" + REPO;
    public static final String RELEASES_URL = REPO_URL + "/releases";
    public static final String FEEDBACK_EMAIL = "3514088137@qq.com";
    private static final long AUTO_INTERVAL = 10L * 60 * 1000;
    private static final int MAX_BODY_BYTES = 512 * 1024;
    private static volatile boolean autoChecking = false;

    public static final class Release {
        public String tag, name, notes, pageUrl, apkUrl;
        /** 备用下载地址（例如 GitHub Release APK），主地址失败时由 UpdateInstaller 接管。 */
        public String fallbackApkUrl = "";
        /** 安装包 SHA-256（小写十六进制），没有时为空 */
        public String sha256 = "";
        public long size;
        public int versionCode;
    }

    public interface Callback {
        /** release 为 null 表示所有更新源均不可达或解析失败。 */
        void done(Release release);
    }

    public static boolean hasOfficialSite() {
        return !SITE_URL.isEmpty();
    }

    public static boolean hasReleaseRepository() {
        return !REPO.isEmpty();
    }

    public static boolean hasUpdateSource() {
        return hasOfficialSite() || hasReleaseRepository();
    }

    public static String defaultDownloadPageUrl() {
        return hasOfficialSite() ? SITE_URL + "/" : RELEASES_URL;
    }

    public static void fetchLatest(Context context, Callback cb) {
        Context app = context.getApplicationContext();
        Bg.network(() -> {
            Release latest = null;
            try {
                android.content.pm.PackageInfo pkg = app.getPackageManager().getPackageInfo(
                        app.getPackageName(), android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES);
                android.content.pm.Signature[] signers = pkg.signingInfo.getApkContentsSigners();
                if (signers.length != 1) throw new IllegalStateException("需要唯一的应用签名证书");
                java.security.PublicKey key = java.security.cert.CertificateFactory.getInstance("X.509")
                        .generateCertificate(new java.io.ByteArrayInputStream(signers[0].toByteArray())).getPublicKey();
                for (UpdateManifest.Endpoint ep : UpdateManifest.checkEndpoints(SITE_URL, REPO)) {
                    UpdateManifest.ReleaseInfo info = UpdateManifest.verified(fetchJson(ep), SITE_URL, REPO, key);
                    if (info != null) {
                        latest = toRelease(info);
                        break;
                    }
                }
            } catch (Exception error) {
                DiagLog.error(app, "update", "更新签名校验失败", error);
            }
            Release result = latest;
            Bg.main(() -> cb.done(result));
        });
    }

    private static String fetchJson(UpdateManifest.Endpoint ep) {
        try {
            Http.Options opts = new Http.Options();
            opts.connectTimeoutMs = 6_000;
            opts.readTimeoutMs = 8_000;
            opts.maxRedirects = 5;
            opts.maxBytes = MAX_BODY_BYTES;
            opts.headers.put("Accept", ep.kind == UpdateManifest.KIND_GITHUB_API
                    ? "application/vnd.github+json" : "application/json");
            opts.headers.put("Cache-Control", "no-cache");
            opts.redirectValidator = next -> UpdateManifest.allowedDownloadHop(next, SITE_URL);
            Http.Response resp = Http.get(ep.url, opts);
            return resp.code == 200 && !resp.body.isEmpty() ? resp.body : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Release toRelease(UpdateManifest.ReleaseInfo info) {
        Release r = new Release();
        r.tag = info.tag;
        r.name = info.name;
        r.notes = info.notes;
        r.pageUrl = info.pageUrl;
        r.apkUrl = info.apkUrl;
        r.fallbackApkUrl = info.fallbackApkUrl;
        r.sha256 = info.sha256;
        r.size = info.size;
        r.versionCode = info.versionCode;
        return r;
    }

    public static boolean isNewer(Release r) {
        if (r == null) return false;
        UpdateManifest.ReleaseInfo info = new UpdateManifest.ReleaseInfo();
        info.tag = r.tag;
        info.versionCode = r.versionCode;
        return UpdateManifest.isNewer(info, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE);
    }

    /** 当前是否存在可用网络连接（Wi-Fi、移动流量、以太网等均可）。 */
    public static boolean hasNetwork(Context c) {
        if (c == null) return false;
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    c.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return nc != null
                    && nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && (nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                    || nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)
                    || nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
                    || nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN));
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 当前是否处于 Wi-Fi 网络环境。 */
    public static boolean isOnWifi(Context c) {
        if (c == null) return false;
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    c.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return nc != null && nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 记录或清除最新发现的可更新版本（用于设置底栏与关于卡片红点角标）。 */
    public static void recordCheckResult(Context c, Release r) {
        if (c == null || r == null) return;
        Context app = c.getApplicationContext();
        Prefs.setUpdateCheckedAt(app, System.currentTimeMillis());
        if (isNewer(r)) {
            Prefs.setAvailableUpdate(app, r.tag == null ? "" : r.tag, r.versionCode);
        } else {
            Prefs.setAvailableUpdate(app, "", 0);
        }
    }

    /** 返回当前仍高于本机版本的新版本标签；若已安装到最新则返回空串并清理缓存。 */
    public static String availableUpdateTag(Context c) {
        if (c == null) return "";
        String tag = Prefs.availableUpdateTag(c);
        if (tag == null || tag.trim().isEmpty()) return "";
        UpdateManifest.ReleaseInfo info = new UpdateManifest.ReleaseInfo();
        info.tag = tag;
        info.versionCode = Prefs.availableUpdateCode(c);
        if (!UpdateManifest.isNewer(info, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)) {
            Prefs.setAvailableUpdate(c, "", 0);
            return "";
        }
        return tag;
    }

    public static boolean hasAvailableUpdate(Context c) {
        return !availableUpdateTag(c).isEmpty();
    }

    /** 只要有网（Wi-Fi 或移动流量）就静默检查更新，不弹框，仅更新角标状态。 */
    public static void autoCheck(Activity a) {
        autoCheck(a, null);
    }

    public static void autoCheck(Activity a, Runnable onStateChanged) {
        if (a == null) return;
        Context app = a.getApplicationContext();
        Bg.run(() -> {
            try { UpdateInstaller.cleanup(app); } catch (Exception ignored) {}
        });
        if (!hasUpdateSource() || !Prefs.updateAutoCheck(a) || !hasNetwork(a)) return;
        long now = System.currentTimeMillis();
        if (now - Prefs.updateCheckedAt(a) < AUTO_INTERVAL) return;
        if (autoChecking) return;
        autoChecking = true;
        fetchLatest(app, r -> {
            autoChecking = false;
            if (r == null) return;
            recordCheckResult(app, r);
            if (isNewer(r)) {
                boolean hasApk = (r.apkUrl != null && !r.apkUrl.isEmpty())
                        || (r.fallbackApkUrl != null && !r.fallbackApkUrl.isEmpty());
                if (hasApk && Prefs.updateWifiBackground(app) && isOnWifi(app)) {
                    Bg.run(() -> {
                        if (!UpdateInstaller.isReady(app, r)) {
                            Bg.main(() -> {
                                if (!a.isFinishing() && !a.isDestroyed()) {
                                    UpdateInstaller.startBackground(a, r, true);
                                }
                            });
                        }
                    });
                }
            }
            if (onStateChanged != null && !a.isFinishing() && !a.isDestroyed()) {
                onStateChanged.run();
            }
        });
    }

    public static void showDialog(Activity a, Release r, boolean allowSkip) {
        if (a == null || r == null || a.isFinishing() || a.isDestroyed()) return;
        // 避免在主线程同步计算 APK SHA-256 与解析签名：先异步核验已下载包再弹纸墨更新卡
        Context app = a.getApplicationContext();
        Bg.io(() -> UpdateInstaller.isReady(app, r), ready -> {
            if (!a.isFinishing() && !a.isDestroyed()) {
                showDialogResolved(a, r, allowSkip, Boolean.TRUE.equals(ready));
            }
        });
    }

    private static void showDialogResolved(Activity a, Release r, boolean allowSkip, boolean ready) {
        String notes = r.notes == null ? "" : r.notes.trim();
        float dp = a.getResources().getDisplayMetrics().density;
        android.widget.LinearLayout box = new android.widget.LinearLayout(a);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setPadding(Math.round(24 * dp), Math.round(8 * dp), Math.round(24 * dp), 0);

        String metaLine = "当前 v" + BuildConfig.VERSION_NAME + " → " + r.tag
                + (r.size > 0 ? String.format(java.util.Locale.US, " · %.1f MB", r.size / 1048576.0) : "")
                + (ready ? " · 已下载就绪" : "");
        android.widget.TextView meta = new android.widget.TextView(a);
        meta.setText(metaLine);
        meta.setTypeface(android.graphics.Typeface.MONOSPACE);
        meta.setTextSize(11.5f);
        meta.setTextColor(ready ? G.alarm() : G.MUTE);
        meta.setPadding(0, 0, 0, Math.round(10 * dp));
        box.addView(meta);

        android.widget.TextView msg = new android.widget.TextView(a);
        msg.setText(notes.isEmpty() ? "包含常规稳定性改进与体验优化。" : formatNotes(notes));
        msg.setTextSize(14f);
        msg.setTextColor(G.INK);
        msg.setLineSpacing(0f, 1.25f);
        box.addView(msg);

        android.widget.CheckBox never = new android.widget.CheckBox(a);
        never.setText("这个版本不再提示");
        never.setTextSize(13f);
        never.setTextColor(G.SUB);
        if (allowSkip) {
            android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Math.round(12 * dp);
            lp.leftMargin = Math.round(-6 * dp);
            box.addView(never, lp);
        }
        android.widget.ScrollView sv = new android.widget.ScrollView(a);
        sv.addView(box);
        android.widget.FrameLayout wrapper = new android.widget.FrameLayout(a);
        int maxH = Math.round(a.getResources().getDisplayMetrics().heightPixels * 0.48f);
        wrapper.addView(sv, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT));
        sv.addOnLayoutChangeListener((v, l, t, r2, b, ol, ot, or2, ob) -> {
            if (b - t > maxH) {
                android.view.ViewGroup.LayoutParams lp = sv.getLayoutParams();
                if (lp.height != maxH) {
                    lp.height = maxH;
                    sv.setLayoutParams(lp);
                }
            }
        });

        boolean hasApk = (r.apkUrl != null && !r.apkUrl.isEmpty())
                || (r.fallbackApkUrl != null && !r.fallbackApkUrl.isEmpty());
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(a)
                .setTitle("发现新版本 " + r.tag)
                .setView(wrapper)
                .setPositiveButton(ready ? "立即安装" : "更新", (d, w) -> {
                    if (hasApk) UpdateInstaller.start(a, r);
                    else open(a, r.pageUrl == null || r.pageUrl.isEmpty() ? defaultDownloadPageUrl() : r.pageUrl);
                })
                .setNegativeButton("关闭", (d, w) -> {
                    if (allowSkip && never.isChecked()) Prefs.setUpdateSkippedTag(a, r.tag);
                })
                .setOnCancelListener(d -> {
                    if (allowSkip && never.isChecked()) Prefs.setUpdateSkippedTag(a, r.tag);
                });
        if (hasApk && !ready && isOnWifi(a)) {
            builder.setNeutralButton("Wi-Fi 后台下载", (d, w) -> {
                Prefs.setUpdateWifiBackground(a, true);
                UpdateInstaller.startBackground(a, r, false);
            });
        }
        builder.show();
    }

    private static CharSequence formatNotes(String notes) {
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        for (com.ecut.campus.data.ReleaseNotesFormat.Segment seg :
                com.ecut.campus.data.ReleaseNotesFormat.parse(notes)) {
            int start = sb.length();
            sb.append(seg.text);
            int end = sb.length();
            if (seg.kind == com.ecut.campus.data.ReleaseNotesFormat.BOLD) {
                sb.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                        start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (seg.kind == com.ecut.campus.data.ReleaseNotesFormat.CODE) {
                sb.setSpan(new android.text.style.TypefaceSpan("monospace"),
                        start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return sb;
    }

    public static void open(Context c, String url) {
        try {
            c.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            GaugeNotice.show(c, "没有可以打开链接的应用");
        }
    }
}
