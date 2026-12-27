package com.ecut.campus;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;

import com.ecut.campus.data.UpdateManifest;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicBoolean;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 应用内更新：依次从官方国内节点 → GitHub 直连下载新版 APK，
 * 校验 SHA-256（清单给了的话）、包名、签名和版本号都对得上才交给系统安装。
 * 任何一项不对就换下一个来源；全部失败退回浏览器打开官网或发布页。
 */
public final class UpdateInstaller {
    private UpdateInstaller() {}

    private static final String DIR = "updates";
    private static final String CH_UPDATE = "app_update";
    private static final int NOTIF_UPDATE_ID = 2104;
    private static volatile boolean bgDownloading = false;
    private static volatile boolean bgCancelRequested = false;

    /** 检查对应版本 APK 是否已下载并校验就绪。 */
    public static boolean isReady(Context c, Updater.Release r) {
        if (c == null || r == null) return false;
        File done = target(c, r);
        return done.exists() && verify(c, done, r) == null;
    }

    /** Wi-Fi 下后台静默下载新版本 APK 并校验，完成后弹窗或通知提示安装。 */
    public static void startBackground(Activity a, Updater.Release r, boolean silent) {
        if (a == null || r == null || bgDownloading || fgDownloading) return;
        WeakReference<Activity> owner = new WeakReference<>(a);
        Context app = a.getApplicationContext();
        File done = target(app, r);
        bgDownloading = true;
        bgCancelRequested = false;
        if (!silent) {
            GaugeNotice.show(a, "已开始在 Wi-Fi 下后台下载 " + r.tag + "…");
        }
        Bg.network(() -> {
            try {
                if (done.exists() && verify(app, done, r) == null) {
                    if (!silent) {
                        Bg.main(() -> {
                            Activity host = owner.get();
                            if (host != null && !host.isFinishing() && !host.isDestroyed()) install(host, done, r);
                        });
                    }
                    return;
                }
                File[] old = dir(app).listFiles();
                if (old != null) for (File f : old) {
                    if (!f.equals(done) && !f.getName().endsWith(".fg.part")) f.delete();
                }
                AtomicBoolean cancelled = new AtomicBoolean();
                for (Source s : sources(r)) {
                    if (bgCancelRequested) break;
                    File part = new File(dir(app), done.getName() + ".bg.part");
                    part.delete();
                    String err = download(s, part, r.size, cancelled, (got, total) -> {
                        if (bgCancelRequested) cancelled.set(true);
                        if (!silent && !bgCancelRequested) postBgProgress(app, r.tag, got, total);
                    });
                    if (bgCancelRequested) {
                        part.delete();
                        break;
                    }
                    if (err == null) {
                        err = verify(app, part, r);
                        if (err == null && part.renameTo(done)) {
                            postBgReady(app, r);
                            if (!silent) {
                                Bg.main(() -> {
                                    Activity host = owner.get();
                                    if (host != null && !host.isFinishing() && !host.isDestroyed()) {
                                        Updater.showDialog(host, r, true);
                                    }
                                });
                            }
                            return;
                        }
                    }
                    part.delete();
                }
                androidx.core.app.NotificationManagerCompat.from(app).cancel(NOTIF_UPDATE_ID);
            } catch (Throwable ignored) {
            } finally {
                bgDownloading = false;
            }
        });
    }

    private static void ensureUpdateChannel(Context c) {
        android.app.NotificationManager nm =
                (android.app.NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            android.app.NotificationChannel ch = new android.app.NotificationChannel(
                    CH_UPDATE, "应用更新", android.app.NotificationManager.IMPORTANCE_LOW);
            ch.setSound(null, null);
            nm.createNotificationChannel(ch);
        }
    }

    private static void postBgProgress(Context c, String tag, long got, long total) {
        if (!ClassReminder.canNotify(c)) return;
        ensureUpdateChannel(c);
        int pct = total > 0 ? (int) Math.min(100, got * 100 / total) : 0;
        androidx.core.app.NotificationCompat.Builder b =
                new androidx.core.app.NotificationCompat.Builder(c, CH_UPDATE)
                        .setSmallIcon(R.drawable.ic_nav_timetable)
                        .setContentTitle("正在后台下载更新 " + tag)
                        .setContentText(total > 0 ? String.format(Locale.US, "%.1f / %.1f MB",
                                got / 1048576.0, total / 1048576.0) : "下载中…")
                        .setProgress(100, pct, total <= 0)
                        .setOngoing(true)
                        .setSilent(true)
                        .setOnlyAlertOnce(true);
        try {
            androidx.core.app.NotificationManagerCompat.from(c).notify(NOTIF_UPDATE_ID, b.build());
        } catch (SecurityException ignored) {
        }
    }

    private static void postBgReady(Context c, Updater.Release r) {
        if (!ClassReminder.canNotify(c)) return;
        ensureUpdateChannel(c);
        Intent open = new Intent(c, AboutActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        android.app.PendingIntent pi = android.app.PendingIntent.getActivity(c, 12, open,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
        androidx.core.app.NotificationCompat.Builder b =
                new androidx.core.app.NotificationCompat.Builder(c, CH_UPDATE)
                        .setSmallIcon(R.drawable.ic_nav_timetable)
                        .setContentTitle("驴驴课表 " + r.tag + " 已下载就绪")
                        .setContentText("安装包已通过校验，点击回到应用安装")
                        .setAutoCancel(true)
                        .setContentIntent(pi);
        try {
            androidx.core.app.NotificationManagerCompat.from(c).notify(NOTIF_UPDATE_ID, b.build());
        } catch (SecurityException ignored) {
        }
    }

    static final class Source {
        final String label, url;
        Source(String label, String url) { this.label = label; this.url = url; }
    }

    static List<Source> sources(Updater.Release r) {
        List<Source> out = new ArrayList<>();
        if (r == null) return out;
        for (UpdateManifest.DownloadSource s : UpdateManifest.downloadSources(r.apkUrl, r.fallbackApkUrl)) {
            out.add(new Source(s.label, s.url));
        }
        return out;
    }

    private static File dir(Context c) {
        File d = new File(c.getCacheDir(), DIR);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static File target(Context c, Updater.Release r) {
        String safe = (r.tag == null ? "new" : r.tag).replaceAll("[^0-9A-Za-z._-]", "_");
        return new File(dir(c), "lvlv-" + safe + ".apk");
    }

    private static volatile boolean fgDownloading;

    /** 已经装上的版本留下的安装包、下到一半的文件都删掉。打开 App 时调用。 */
    public static void cleanup(Context c) {
        File d = new File(c.getCacheDir(), DIR);
        File[] fs = d.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            String name = f.getName();
            if (name.endsWith(".bg.part") && bgDownloading) continue;
            if (name.endsWith(".fg.part") && fgDownloading) continue;
            if (!name.endsWith(".apk")) { f.delete(); continue; }
            PackageInfo pi = archiveInfo(c, f);
            if (pi == null || pi.getLongVersionCode() <= BuildConfig.VERSION_CODE) f.delete();
        }
    }

    public static void start(Activity a, Updater.Release r) {
        if (a == null || r == null || a.isFinishing() || a.isDestroyed()) return;
        if (fgDownloading) {
            GaugeNotice.show(a, "正在下载，请稍候");
            return;
        }
        // 前台主动点击更新时让出后台下载，避免前后台并发竞写同一 .part 文件
        bgCancelRequested = true;
        File done = target(a, r);
        float dp = a.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Math.round(24 * dp);
        box.setPadding(p, Math.round(8 * dp), p, 0);
        LinearProgressIndicator bar = new LinearProgressIndicator(a);
        bar.setIndeterminate(true);
        bar.setMax(1000);
        box.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        TextView status = new TextView(a);
        status.setTextSize(13f);
        status.setTextColor(G.SUB);
        status.setPadding(0, Math.round(12 * dp), 0, 0);
        status.setText("正在检查已下载安装包…");
        box.addView(status);
        final AtomicBoolean cancelled = new AtomicBoolean();
        AlertDialog dlg = new AlertDialog.Builder(a)
                .setTitle("下载 " + r.tag)
                .setView(box)
                .setCancelable(false)
                .setNegativeButton("取消", (d, w) -> cancelled.set(true))
                .show();

        dlg.setOnDismissListener(ignored -> cancelled.set(true));
        fgDownloading = true;
        runDownload(a.getApplicationContext(), r, done, cancelled, new WeakReference<>(a),
                new WeakReference<>(dlg), new WeakReference<>(bar), new WeakReference<>(status));
    }

    private static void runDownload(Context app, Updater.Release r, File done, AtomicBoolean cancelled,
                                    WeakReference<Activity> owner, WeakReference<AlertDialog> dialog,
                                    WeakReference<LinearProgressIndicator> progress, WeakReference<TextView> label) {
        Bg.network(() -> {
            String lastError = "";
            boolean ready = false;
            File part = new File(dir(app), done.getName() + ".fg.part");
            try {
                ready = done.exists() && verify(app, done, r) == null;
                for (Source source : sources(r)) {
                    if (ready || cancelled.get()) break;
                    Progress update = (got, total) -> Bg.main(() -> {
                        Activity a = owner.get();
                        AlertDialog dlg = dialog.get();
                        TextView status = label.get();
                        LinearProgressIndicator bar = progress.get();
                        if (a == null || a.isFinishing() || a.isDestroyed() || dlg == null || !dlg.isShowing()
                                || status == null || bar == null || cancelled.get()) {
                            cancelled.set(true);
                            return;
                        }
                        bar.setIndeterminate(total <= 0);
                        if (total > 0) bar.setProgressCompat((int) (got * 1000 / total), false);
                        status.setText(got < 0 ? "正在校验安装包…" : got == 0 ? "正在从" + source.label + "下载…"
                                : String.format(Locale.US, "%s · %.1f / %s MB", source.label, got / 1048576.0,
                                total > 0 ? String.format(Locale.US, "%.1f", total / 1048576.0) : "?"));
                    });
                    update.on(0, 0);
                    String error = download(source, part, r.size, cancelled, update);
                    if (cancelled.get()) break;
                    if (error == null) {
                        update.on(-1, 0);
                        error = verify(app, part, r);
                        if (error == null) {
                            ready = part.renameTo(done);
                            if (!ready) error = "保存失败";
                        }
                    }
                    if (error != null) {
                        lastError = source.label + "：" + error;
                        DiagLog.log(app, "update", "下载失败 " + lastError);
                    }
                }
            } catch (RuntimeException error) {
                lastError = "无法访问下载文件";
                DiagLog.error(app, "update", lastError, error);
            } finally {
                part.delete();
                fgDownloading = false;
            }
            boolean success = ready;
            String message = lastError;
            Bg.main(() -> {
                Activity a = owner.get();
                AlertDialog dlg = dialog.get();
                if (cancelled.get() || a == null || a.isDestroyed() || a.isFinishing()
                        || dlg == null || !dlg.isShowing()) return;
                dlg.dismiss();
                if (success) {
                    install(a, done, r);
                    return;
                }
                new AlertDialog.Builder(a).setTitle("没下载成功")
                        .setMessage(message + "\n可以前往官网或发布页下载。")
                        .setNegativeButton("关闭", null)
                        .setPositiveButton("打开下载页", (d, w) -> Updater.open(a, Updater.defaultDownloadPageUrl()))
                        .show();
            });
        });
    }

    interface Progress { void on(long got, long total); }

    /** 成功返回 null，否则返回一句原因。 */
    static String download(Source s, File out, long expectSize, AtomicBoolean cancelled, Progress cb) {
        HttpURLConnection c = null;
        try {
            c = Http.openHttpsStream(s.url, 8_000, 15_000, 6);
            int code = c.getResponseCode();
            if (code != 200) return "HTTP " + code;
            long total = c.getContentLengthLong();
            if (total <= 0) total = expectSize;
            if (expectSize > 0 && total > 0 && total != expectSize) return "文件大小不对";
            long got = 0, lastTick = 0;
            try (InputStream in = c.getInputStream(); FileOutputStream fo = new FileOutputStream(out)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (cancelled.get()) return "已取消";
                    fo.write(buf, 0, n);
                    got += n;
                    long now = System.currentTimeMillis();
                    if (now - lastTick > 150) { lastTick = now; cb.on(got, total); }
                    if (got > 200L * 1024 * 1024) return "文件太大";
                }
                fo.getFD().sync();
            }
            cb.on(got, total);
            if (total > 0 && got != total) return "下载不完整";
            return null;
        } catch (java.net.UnknownHostException e) {
            return "连不上";
        } catch (java.net.SocketTimeoutException e) {
            return "超时";
        } catch (Exception e) {
            return e.getMessage() != null && !e.getMessage().isEmpty() ? e.getMessage() : e.getClass().getSimpleName();
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** 校验通过返回 null。 */
    static String verify(Context c, File apk, Updater.Release r) {
        try {
            if (r.sha256 == null || r.sha256.isEmpty() || !r.sha256.equalsIgnoreCase(sha256(apk))) {
                return "校验值不对（文件可能被改过）";
            }
            PackageInfo pi = archiveInfo(c, apk);
            if (pi == null) return "不是有效的安装包";
            if (!c.getPackageName().equals(pi.packageName)) return "不是驴驴课表的安装包";
            if (pi.getLongVersionCode() <= BuildConfig.VERSION_CODE) return "版本没有比现在新";
            if (pi.getLongVersionCode() != r.versionCode) return "版本与更新清单不一致";
            PackageInfo me = c.getPackageManager()
                    .getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            Set<String> mine = certs(me), theirs = certs(pi);
            if (mine.isEmpty() || !mine.equals(theirs)) return "签名和已安装的不一致";
            return null;
        } catch (Exception e) {
            return "校验出错";
        }
    }

    private static PackageInfo archiveInfo(Context c, File apk) {
        return c.getPackageManager().getPackageArchiveInfo(
                apk.getAbsolutePath(), PackageManager.GET_SIGNING_CERTIFICATES);
    }

    private static Set<String> certs(PackageInfo pi) throws Exception {
        Signature[] sigs = null;
        if (pi.signingInfo != null) {
            sigs = pi.signingInfo.hasMultipleSigners() ? pi.signingInfo.getApkContentsSigners()
                    : pi.signingInfo.getSigningCertificateHistory();
        }
        Set<String> out = new HashSet<>();
        if (sigs == null) return out;
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        for (Signature s : sigs) out.add(hex(md.digest(s.toByteArray())));
        return out;
    }

    static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        return hex(md.digest());
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format(Locale.US, "%02x", x));
        return sb.toString();
    }

    private static void install(Activity a, File apk, Updater.Release r) {
        if (!a.getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(a)
                    .setTitle("需要允许驴驴课表安装更新")
                    .setMessage("安装包已下载并校验好。系统要求先在设置里打开「允许安装未知应用」，"
                            + "打开后回来再点一次「更新」就会直接安装，不用重新下载。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("去打开", (d, w) -> {
                        try {
                            a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + a.getPackageName())));
                        } catch (Exception e) {
                            ShareFiles.launch(a, new Intent(Settings.ACTION_SECURITY_SETTINGS), -1);
                        }
                    })
                    .show();
            return;
        }
        try {
            Uri uri = FileProvider.getUriForFile(a, a.getPackageName() + ".fileprovider", apk);
            Intent i = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
        } catch (Exception e) {
            Updater.open(a, r.pageUrl == null || r.pageUrl.isEmpty() ? Updater.defaultDownloadPageUrl() : r.pageUrl);
        }
    }
}
