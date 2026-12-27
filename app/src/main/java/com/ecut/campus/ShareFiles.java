package com.ecut.campus;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import java.io.File;

/** 把 App 私有目录 export/ 下的文件交给系统分享（FileProvider）。ICS、诊断日志、分享卡片共用。 */
public final class ShareFiles {
    private ShareFiles() {}

    /** getExternalFilesDir/export/&lt;name&gt;（外部存储暂不可用时回退至私有 filesDir/export/），目录不存在就建。 */
    public static File exportFile(Context c, String name) {
        File base = c.getExternalFilesDir(null);
        if (base == null) base = c.getFilesDir();
        File dir = new File(base, "export");
        if (!dir.exists()) dir.mkdirs();
        return checkedFile(dir, name);
    }

    static File checkedFile(File dir, String name) {
        if (name == null || name.trim().isEmpty() || name.contains("/") || name.contains("\\")
                || name.equals(".") || name.equals("..")) throw new IllegalArgumentException("无效的导出文件名");
        try {
            File child = new File(dir, name).getCanonicalFile();
            if (!dir.getCanonicalFile().equals(child.getParentFile())) throw new IllegalArgumentException("导出目录无效");
            return child;
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException("无法访问导出目录", e);
        }
    }

    static void launch(Activity a, Intent intent, int requestCode) {
        try {
            if (requestCode >= 0) a.startActivityForResult(intent, requestCode);
            else a.startActivity(intent);
        } catch (android.content.ActivityNotFoundException | IllegalArgumentException | SecurityException e) {
            GaugeNotice.showLong(a, "系统无法打开此操作，请检查可用应用和权限");
        }
    }

    /** 清理全部历史导出缓存（备份包、ICS、XLSX、诊断包等），供「清空本地数据」调用。 */
    public static void clearExportDir(Context c) {
        if (c == null) return;
        File ext = c.getExternalFilesDir(null);
        if (ext != null) deleteChildren(new File(ext, "export"));
        deleteChildren(new File(c.getFilesDir(), "export"));
    }

    private static void deleteChildren(File dir) {
        if (dir == null || !dir.isDirectory()) return;
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f != null && f.isFile()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    /** 弹系统分享面板分享文件（含 ClipData 权限授予，兼容微信文件传输助手与 Android 10–15）。subject 可为 null。 */
    public static void send(Activity a, File file, String mime, String subject, String chooserTitle) {
        Uri uri;
        try {
            uri = androidx.core.content.FileProvider.getUriForFile(a, a.getPackageName() + ".fileprovider", file);
        } catch (IllegalArgumentException | SecurityException e) {
            GaugeNotice.showLong(a, "无法分享该文件，请重试");
            return;
        }
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType(mime);
        share.putExtra(Intent.EXTRA_STREAM, uri);
        if (subject != null) share.putExtra(Intent.EXTRA_SUBJECT, subject);
        share.setClipData(android.content.ClipData.newRawUri(file.getName(), uri));
        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        launch(a, Intent.createChooser(share, chooserTitle), -1);
    }

    /** 弹系统分享面板分享纯文本（可直接发送给微信文件传输助手等应用）。subject 可为 null。 */
    public static void sendText(Activity a, String text, String subject, String chooserTitle) {
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(Intent.EXTRA_TEXT, text);
        if (subject != null) share.putExtra(Intent.EXTRA_SUBJECT, subject);
        launch(a, Intent.createChooser(share, chooserTitle), -1);
    }
}
