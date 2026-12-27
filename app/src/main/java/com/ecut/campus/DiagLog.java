package com.ecut.campus;

import android.app.Activity;
import android.content.Context;
import android.os.Build;

import com.ecut.campus.data.DiagBundle;
import com.ecut.campus.data.Timetable;
import com.ecut.campus.data.TimetableStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.RandomAccessFile;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.io.FileInputStream;
import java.io.ByteArrayOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 诊断日志：同步过程、解析结果、崩溃堆栈写到 App 私有目录，
 * 用户在「设置 → 通用 → 导出诊断包」或同步失败弹窗中一键导出成 zip 发给开发者。
 *
 * 隐私：不记录 Cookie、学号、姓名、URL 参数；课表原始数据只保留课程相关字段。
 */
public final class DiagLog {

    private static final String DIR = "diag";
    private static final String LOG = "log.txt";
    private static final String KB = "kblist.json";
    private static final String PAGE_SAMPLE = "page_sample.json";
    private static final String PARSE_SNAPSHOT = "parse_failure_snapshot.json";
    private static final String SNAP_DIR = "snapshots";
    private static final long MAX_BYTES = 256 * 1024;

    private DiagLog() {}

    private static File dir(Context ctx) {
        File d = new File(ctx.getApplicationContext().getFilesDir(), DIR);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** 追加一行日志。任何异常都吞掉，日志不能影响正常功能。 */
    public static synchronized void log(Context ctx, String tag, String msg) {
        if (ctx == null) return;
        try {
            File f = new File(dir(ctx), LOG);
            if (f.length() > MAX_BYTES) trim(f);
            String line = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date())
                    + " [" + tag + "] " + scrub(msg) + "\n";
            try (FileOutputStream out = new FileOutputStream(f, true)) {
                out.write(line.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {
        }
    }

    public static void error(Context ctx, String tag, String msg, Throwable e) {
        StringWriter sw = new StringWriter();
        if (e != null) e.printStackTrace(new PrintWriter(sw));
        log(ctx, tag, msg + (e == null ? "" : "\n" + sw));
    }

    /** 只保留后一半，避免文件无限增长。 */
    private static void trim(File f) throws Exception {
        byte[] all = readBytes(f);
        int from = all.length / 2;
        while (from < all.length && all[from] != '\n') from++;
        try (RandomAccessFile raf = new RandomAccessFile(f, "rw")) {
            raf.setLength(0);
            raf.write(all, Math.min(from + 1, all.length), Math.max(0, all.length - from - 1));
        }
    }

    /** 去掉 URL 查询参数（可能带 ticket/token）和像学号的长数字。 */
    static String scrub(String s) {
        if (s == null) return "";
        return s.replaceAll("(?i)\\b(authorization|cookie|set-cookie)\\s*[:=][^\\r\\n]*", "$1: …")
                .replaceAll("(?i);jsessionid=[^\\s\"'?#/]*", ";…")
                .replaceAll("\\?[^\\s\"']*", "?…")
                .replaceAll("(?<![0-9])[0-9]{8,}(?![0-9])", "#########");
    }

    /** 保存最近一次教务课表接口返回的 kbList，只留排课相关字段（不含学生信息）。 */
    public static void saveKbList(Context ctx, String json) {
        if (ctx == null || json == null) return;
        try {
            JSONArray src = new JSONObject(json).optJSONArray("kbList");
            if (src == null) return;
            String[] keep = {"kcmc", "xqj", "jcor", "jc", "zcd",
                    "cdmc", "xqmc", "kcxz", "khfsmc"};
            JSONArray out = new JSONArray();
            for (int i = 0; i < src.length(); i++) {
                JSONObject r = src.optJSONObject(i);
                if (r == null) continue;
                JSONObject o = new JSONObject();
                for (String k : keep) if (r.has(k)) o.put(k, r.optString(k, ""));
                out.put(o);
            }
            try (FileOutputStream fos = new FileOutputStream(new File(dir(ctx), KB))) {
                fos.write(out.toString(1).getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable e) {
            log(ctx, "diag", "saveKbList failed: " + e);
        }
    }

    /** 保存「导入此页课表」失败时的页面结构样本（调用方已用 PageSample 脱敏）。 */
    public static void savePageSample(Context ctx, String json) {
        if (ctx == null || json == null) return;
        try (FileOutputStream fos = new FileOutputStream(new File(dir(ctx), PAGE_SAMPLE))) {
            fos.write(json.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable e) {
            log(ctx, "diag", "savePageSample failed: " + e);
        }
    }

    /** 构造脱敏后的解析失败快照（纯文本/结构，不含姓名、学号、Cookie、URL 参数），可直接转成测试用例。 */
    static String buildParseFailureSnapshot(String kind, String reason,
                                            String rawPageStructureJson, String rawHint) {
        try {
            JSONObject root = new JSONObject();
            root.put("kind", kind == null ? "" : kind);
            root.put("reason", scrub(reason));
            root.put("capturedAt", new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(new Date()));
            root.put("appVersion", BuildConfig.VERSION_NAME);
            if (rawHint != null && !rawHint.isEmpty()) {
                String cleanHint = com.ecut.campus.data.PageSample.scrub(scrub(rawHint));
                root.put("hint", cleanHint.length() > 300 ? cleanHint.substring(0, 300) : cleanHint);
            }
            String sanitized = com.ecut.campus.data.PageSample.sanitize(rawPageStructureJson);
            if (!sanitized.isEmpty()) {
                try {
                    root.put("structure", new JSONObject(sanitized));
                } catch (Exception ignored) {
                    root.put("structureRaw", sanitized);
                }
            }
            return root.toString(2);
        } catch (Throwable e) {
            return "";
        }
    }

    /** 保存解析失败快照到私有诊断目录，便于学校改版后直接转成脱敏测试用例。 */
    public static void saveParseFailureSnapshot(Context ctx, String kind, String reason,
                                                String rawPageStructureJson, String rawHint) {
        if (ctx == null) return;
        String snapshot = buildParseFailureSnapshot(kind, reason, rawPageStructureJson, rawHint);
        if (snapshot.isEmpty()) return;
        byte[] bytes = snapshot.getBytes(StandardCharsets.UTF_8);
        synchronized (DiagLog.class) {
            try (FileOutputStream fos = new FileOutputStream(new File(dir(ctx), PARSE_SNAPSHOT))) {
                fos.write(bytes);
            } catch (Throwable e) {
                log(ctx, "diag", "saveParseFailureSnapshot failed: " + e);
                return;
            }
            // 另存一份带时间戳的历史快照，诊断包按份收录；超出上限删最旧的。
            try {
                File snaps = snapshotDir(ctx);
                String name = DiagBundle.snapshotName(kind, System.currentTimeMillis());
                try (FileOutputStream fos = new FileOutputStream(new File(snaps, name))) {
                    fos.write(bytes);
                }
                for (String old : DiagBundle.namesToPrune(snapshotNames(ctx), DiagBundle.MAX_SNAPSHOTS)) {
                    //noinspection ResultOfMethodCallIgnored
                    new File(snaps, old).delete();
                }
            } catch (Throwable e) {
                log(ctx, "diag", "snapshot history failed: " + e);
            }
        }
        log(ctx, "diag", "已保存解析失败快照 (" + kind + ")");
    }

    private static File snapshotDir(Context ctx) {
        File d = new File(dir(ctx), SNAP_DIR);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** 历史解析失败快照文件名，从新到旧。 */
    static List<String> snapshotNames(Context ctx) {
        String[] names = snapshotDir(ctx).list();
        return DiagBundle.newestFirst(names == null ? new ArrayList<>() : Arrays.asList(names));
    }

    /** 已保存的解析失败快照份数（设置页诊断行显示）。 */
    public static int snapshotCount(Context ctx) {
        try {
            return snapshotNames(ctx).size();
        } catch (Throwable e) {
            return 0;
        }
    }

    /** 崩溃时先写日志，再交给系统默认处理。 */
    public static void installCrashHandler(Context ctx) {
        Context app = ctx.getApplicationContext();
        Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            error(app, "CRASH", "thread " + t.getName(), e);
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    private static String ts(long ms) {
        if (ms <= 0) return "(无)";
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date(ms));
    }

    /** 每一节单独 try：某一块读失败不影响整份报告。 */
    private interface Section { void write(StringBuilder sb) throws Throwable; }

    private static void section(StringBuilder sb, String title, Section s) {
        sb.append("== ").append(title).append(" ==\n");
        try {
            s.write(sb);
        } catch (Throwable e) {
            sb.append("(读取失败: ").append(e).append(")\n");
        }
        sb.append('\n');
    }

    private static String yn(boolean b) { return b ? "是" : "否"; }

    /** 拼一份全局诊断报告：版本设备、权限、登录同步、设置、课表、成绩、指令、运行日志。 */
    public static String buildReport(Context ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append("驴驴课表诊断日志（全局）\n");
        sb.append("生成时间: ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                .format(new Date())).append('\n');
        sb.append("版本: ").append(BuildConfig.VERSION_NAME).append(" (")
                .append(BuildConfig.VERSION_CODE).append(")\n");
        sb.append("设备: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" · Android ").append(Build.VERSION.RELEASE)
                .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n\n");

        section(sb, "运行环境", x -> {
            android.content.pm.PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            x.append("首次安装: ").append(ts(pi.firstInstallTime))
                    .append(" · 本次更新: ").append(ts(pi.lastUpdateTime)).append('\n');
            android.content.res.Configuration cfg = ctx.getResources().getConfiguration();
            android.util.DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            x.append("语言: ").append(Locale.getDefault()).append(" · 时区: ")
                    .append(java.util.TimeZone.getDefault().getID()).append('\n');
            x.append("屏幕: ").append(Math.round(dm.widthPixels / dm.density)).append('x')
                    .append(Math.round(dm.heightPixels / dm.density)).append("dp · 密度 ")
                    .append(dm.density).append(" · 字体缩放 ").append(cfg.fontScale)
                    .append(" · 系统深色 ").append(yn((cfg.uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                            == android.content.res.Configuration.UI_MODE_NIGHT_YES)).append('\n');
            String wv = "(未知)";
            android.content.pm.PackageInfo w = android.webkit.WebView.getCurrentWebViewPackage();
            if (w != null) wv = w.packageName + " " + w.versionName;
            x.append("WebView: ").append(wv).append('\n');
            String net = "无网络";
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
                if (nc != null) {
                    StringBuilder n = new StringBuilder();
                    if (nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)) n.append("WiFi ");
                    if (nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)) n.append("移动数据 ");
                    if (nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) n.append("VPN ");
                    net = n.length() == 0 ? "其他" : n.toString().trim();
                }
            }
            x.append("网络: ").append(net).append('\n');
        });

        section(sb, "权限与后台", x -> {
            boolean notif = androidx.core.app.NotificationManagerCompat.from(ctx).areNotificationsEnabled();
            x.append("通知: ").append(yn(notif));
            if (Build.VERSION.SDK_INT >= 33) {
                x.append(" · 通知权限 ").append(yn(ctx.checkSelfPermission(
                        android.Manifest.permission.POST_NOTIFICATIONS)
                        == android.content.pm.PackageManager.PERMISSION_GRANTED));
            }
            x.append('\n');
            android.os.PowerManager pm = (android.os.PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                x.append("忽略电池优化: ").append(yn(pm.isIgnoringBatteryOptimizations(ctx.getPackageName()))).append('\n');
            }
            x.append("桌面小组件: ").append(ClassWidget.placedCount(ctx)).append(" 个 · 上次后台自己刷新: ")
                    .append(Prefs.widgetBgRefreshAt(ctx) > 0 ? ts(Prefs.widgetBgRefreshAt(ctx)) : "从没有").append('\n');
            if (Build.VERSION.SDK_INT >= 31) {
                android.app.AlarmManager am = (android.app.AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
                x.append("精确闹钟: ").append(yn(am != null && am.canScheduleExactAlarms())).append('\n');
            }
            android.app.usage.UsageStatsManager us = (android.app.usage.UsageStatsManager)
                    ctx.getSystemService(Context.USAGE_STATS_SERVICE);
            if (us != null) x.append("待机分组: ").append(us.getAppStandbyBucket()).append('\n');
        });

        section(sb, "登录与同步", x -> {
            x.append("门户会话: ").append(yn(Prefs.hasPortalSession(ctx)))
                    .append(" · 登录过期: ").append(yn(Prefs.sessionExpired(ctx))).append('\n');
            boolean cookie = android.webkit.CookieManager.getInstance()
                    .getCookie(com.ecut.campus.data.SdjtuPortal.LOGIN) != null;
            x.append("交院 WebVPN 有 Cookie: ").append(yn(cookie)).append('\n');
            x.append("上次同步: ").append(Prefs.lastSyncTime(ctx))
                    .append(" · 课表同步于: ").append(ts(Prefs.timetableSyncedAt(ctx))).append('\n');
        });

        Timetable t = null;
        try { t = TimetableStore.load(ctx); } catch (Throwable ignored) {}
        final Timetable tt = t;
        final String semId = t != null && t.semester != null ? t.semester.id : "";

        section(sb, "周次", x -> {
            String rawStart = Prefs.semesterStartDate(ctx);
            String eff = WeekMath.normalizeToMonday(rawStart);
            x.append("今天: ").append(WeekMath.todayDateLabel()).append('\n');
            x.append("设置的开学日期: ").append(rawStart.isEmpty() ? "(未设置)" : rawStart).append('\n');
            x.append("实际使用的第1周周一: ").append(eff.isEmpty() ? "(无)" : eff).append('\n');
            x.append("算出的本周: ").append(eff.isEmpty() ? "-" : String.valueOf(
                    WeekMath.currentWeek(eff, WeekMath.OPEN_WEEKS_MAX))).append('\n');
        });

        section(sb, "设置", x -> {
            x.append("主题 = ").append(Prefs.theme(ctx) == G.THEME_GLASS ? "磨砂玻璃" : "纸墨").append('\n');
            x.append("深色模式 = ").append(Prefs.nightMode(ctx)).append('\n');
            x.append("显示天数 = ").append(Prefs.displayDays(ctx)).append('\n');
            x.append("显示非本周 = ").append(yn(Prefs.showInactiveCourses(ctx))).append('\n');
            x.append("一屏显示10节 = ").append(yn(Prefs.fitAllSections(ctx))).append('\n');
            x.append("新成绩提醒 = ").append(yn(Prefs.gradeNotify(ctx))).append('\n');
            x.append("调课提醒 = ").append(yn(Prefs.scheduleChangeNotify(ctx))).append('\n');
            x.append("下雨预报 = ").append(yn(Prefs.rainHint(ctx)))
                    .append(" · ").append(RainWeather.currentCampus(ctx).name)
                    .append(" · 上次更新 ").append(ts(Prefs.rainFetchedAt(ctx)));
            String rainSrc = Prefs.rainSource(ctx);
            if (!rainSrc.isEmpty()) x.append(" · 来源 ").append(rainSrc);
            com.ecut.campus.data.RainForecast rf = RainWeather.current(ctx);
            if (rf != null && !rf.dateRange().isEmpty()) x.append(" · 覆盖 ").append(rf.dateRange());
            String rainErr = Prefs.rainLastError(ctx);
            if (!rainErr.isEmpty()) x.append(" · 最近失败 ").append(rainErr);
            x.append('\n');
            x.append("自动检查更新 = ").append(yn(Prefs.updateAutoCheck(ctx))).append('\n');
            x.append("更新: 上次检查 ").append(ts(Prefs.updateCheckedAt(ctx)))
                    .append(" · 跳过版本 ").append(Prefs.updateSkippedTag(ctx).isEmpty() ? "(无)" : Prefs.updateSkippedTag(ctx)).append('\n');
            ScheduleSettings ss = ScheduleSettingsStore.load(ctx);
            StringBuilder r = new StringBuilder();
            for (int i = 1; i <= ss.sectionCount(); i++) {
                if (r.length() > 0) r.append("  ");
                r.append(i).append(':').append(ss.startTime(i));
            }
            x.append("作息: ").append(r).append('\n');
        });

        section(sb, "学期", x -> {
            String active = com.ecut.campus.data.SemesterArchive.activeSemesterId(ctx);
            for (com.ecut.campus.data.SemesterArchive.Entry e : com.ecut.campus.data.SemesterArchive.listSemesters(ctx)) {
                x.append(e.id.equals(active) ? "* " : "- ").append(e.displayName())
                        .append(" · 开学 ").append(e.startDate.isEmpty() ? "(未设)" : e.startDate)
                        .append(" · ").append(e.totalWeeks).append("周 · ").append(e.courseCount).append("门")
                        .append(e.custom ? " · 自建" : "").append('\n');
            }
            File qDir = com.ecut.campus.data.SemesterArchive.quarantineDir(ctx);
            File[] qFiles = qDir.isDirectory() ? qDir.listFiles(File::isFile) : null;
            if (qFiles != null && qFiles.length > 0) {
                x.append("损坏归档隔离备份: ").append(qFiles.length).append(" 份\n");
                for (File qf : qFiles) {
                    x.append("  ! ").append(qf.getName()).append(" (").append(qf.length()).append(" B)\n");
                }
            }
        });

        section(sb, "本地课表", x -> {
            if (tt == null || tt.courses == null) {
                x.append("(无)\n");
                return;
            }
            x.append("学期: ").append(semId).append(' ').append(tt.semester.name)
                    .append(" · startDate=").append(tt.semester.startDate)
                    .append(" touched=").append(tt.semester.startDateTouched).append('\n');
            int notes = 0;
            for (Timetable.Course c : tt.courses) if (c.note != null && !c.note.isEmpty()) notes++;
            x.append("课程数: ").append(tt.courses.size()).append(" · 有备注: ").append(notes)
                    .append(" · 停课/调课/放假: ").append(tt.adjusts == null ? 0 : tt.adjusts.size()).append('\n');
            for (Timetable.Course c : tt.courses) {
                x.append("- ").append(c.name).append(" | ").append(c.teacher)
                        .append(" | ").append(c.source).append('\n');
                if (c.sessions == null) continue;
                for (Timetable.Session s : c.sessions) {
                    x.append("    周").append(s.dayOfWeek).append(' ')
                            .append(s.startSection).append('-').append(s.endSection).append("节 ")
                            .append(s.weeksRaw).append(" → ").append(s.weeks)
                            .append(" @").append(s.location).append('\n');
                }
            }
            if (tt.adjusts != null) {
                for (Timetable.Adjust a : tt.adjusts) {
                    x.append("  调整 ").append(a.type).append(' ').append(a.name)
                            .append(a.date.isEmpty() ? " 第" + a.week + "周 周" + a.day + " " + a.start + "-" + a.end + "节" : " " + a.date)
                            .append(Timetable.Adjust.MOVE.equals(a.type)
                                    ? " → 第" + a.toWeek + "周 周" + a.toDay + " " + a.toStart + "-" + a.toEnd + "节" : "")
                            .append('\n');
                }
            }
        });

        section(sb, "成绩（只记门数，不含分数）", x -> {
            com.ecut.campus.data.Grades g = com.ecut.campus.data.GradesStore.load(ctx);
            for (com.ecut.campus.data.Grades.SemesterGrades s : g.semesters) {
                x.append("- ").append(s.id).append(": ").append(s.courses.size()).append("门\n");
            }
            x.append("合计: ").append(g.totalCourseCount()).append("门 · 更新于 ")
                    .append(g.updatedAt == null || g.updatedAt.isEmpty() ? "(从未同步)" : g.updatedAt).append('\n');
            x.append("未读新成绩: ").append(Prefs.newGradeKeys(ctx).size()).append('\n');
        });

        section(sb, "同学", x -> {
            x.append("已添加同学: ").append(FriendStore.load(ctx).size()).append('\n');
        });

        byte[] sample = readBytesOrNull(new File(dir(ctx), PAGE_SAMPLE));
        if (sample != null) {
            sb.append("== 页面结构样本（只含标签和字段名）==\n");
            sb.append(new String(sample, StandardCharsets.UTF_8)).append("\n\n");
        }
        byte[] parseSnap = readBytesOrNull(new File(dir(ctx), PARSE_SNAPSHOT));
        if (parseSnap != null) {
            sb.append("== 解析失败快照（已脱敏）==\n");
            sb.append(new String(parseSnap, StandardCharsets.UTF_8)).append("\n\n");
        }
        List<String> history = snapshotNames(ctx);
        if (!history.isEmpty()) {
            sb.append("== 历史解析失败快照（诊断包 snapshots/ 目录）==\n");
            for (String n : history) sb.append("- ").append(n).append('\n');
            sb.append('\n');
        }
        sb.append("== 运行日志（同步过程、指令、崩溃）==\n");
        sb.append(readText(new File(dir(ctx), LOG), "(空)")).append('\n');
        return sb.toString();
    }

    private static byte[] readBytes(File f) throws java.io.IOException {
        try (FileInputStream in = new FileInputStream(f); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    private static String readText(File f, String empty) {
        try {
            if (!f.exists() || f.length() == 0) return empty;
            return new String(readBytes(f), StandardCharsets.UTF_8);
        } catch (Throwable e) {
            return "(读取失败: " + e + ")";
        }
    }

    /**
     * 出错时的统一弹窗：写明原因，可导出脱敏诊断包便于排查。
     */
    public static void failDialog(Activity a, String title, String message) {
        if (a == null || a.isFinishing()) return;
        log(a, "fail", title + ": " + message);
        new androidx.appcompat.app.AlertDialog.Builder(a)
                .setTitle(title)
                .setMessage(message + "\n\n如需协助排查，可导出脱敏诊断包发送至 " + Updater.FEEDBACK_EMAIL + "（不含账号密码，姓名学号已去掉）。")
                .setNegativeButton("知道了", null)
                .setPositiveButton("导出诊断包", (d, w) -> export(a))
                .show();
    }

    /** 兼容旧调用：改为直接导出脱敏诊断包。 */
    public static void upload(Activity a) {
        if (a == null) return;
        export(a);
    }

    /**
     * 诊断包：report.txt + 历史解析失败快照 + 页面结构样本 + 原始课表结构，打成 zip 弹出系统分享。
     * 只收录 diag/ 目录下已脱敏的文件。
     */
    public static void export(Activity a) {
        GaugeDialog.confirm(a, "DIAG · 诊断", "导出诊断包",
                "诊断包可能包含课程名称、地点、时间和设备信息，请只分享给可信任的人。",
                "继续导出", false, () -> exportConfirmed(a));
    }

    private static void exportConfirmed(Activity a) {
        try {
            Date now = new Date();
            String name = "lvlv-diag-" + new SimpleDateFormat("MMdd-HHmm", Locale.US).format(now) + ".zip";
            Map<String, byte[]> entries = new LinkedHashMap<>();
            List<String> snaps = snapshotNames(a);
            entries.put("README.txt", DiagBundle.readme(BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")",
                    snaps.size(), new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(now))
                    .getBytes(StandardCharsets.UTF_8));
            entries.put("report.txt", scrub(buildReport(a)).getBytes(StandardCharsets.UTF_8));
            File snapDir = snapshotDir(a);
            for (String s : snaps) entries.put("snapshots/" + s, readBytesOrNull(new File(snapDir, s)));
            entries.put("page_sample.json", readBytesOrNull(new File(dir(a), PAGE_SAMPLE)));
            File out = ShareFiles.exportFile(a, name);
            try (FileOutputStream fos = new FileOutputStream(out)) {
                DiagBundle.writeZip(fos, entries);
            }
            log(a, "diag", "已导出诊断包 " + name + " · 快照 " + snaps.size() + " 份");
            ShareFiles.send(a, out, "application/zip", "驴驴课表诊断包 v" + BuildConfig.VERSION_NAME, "发送诊断包");
        } catch (Throwable e) {
            GaugeNotice.showLong(a, "导出失败：" + e.getMessage());
        }
    }

    // 在 JSON 值层面脱敏，避免直接替换串破坏引号、数字和大括号。
    static void scrubFields(Object value, int depth) throws org.json.JSONException {
        if (depth > 16) throw new org.json.JSONException("诊断快照层级过多");
        if (value instanceof JSONObject) {
            JSONObject obj = (JSONObject) value;
            java.util.Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object child = obj.get(key);
                if (key.matches("(?i)cookie|set-cookie|authorization|password|token|xm|xh|jxbmc")) {
                    obj.put(key, "…");
                } else if (child instanceof JSONArray || child instanceof JSONObject) {
                    scrubFields(child, depth + 1);
                } else if (child instanceof String || child instanceof Number && child.toString().matches("[0-9]{8,}")) {
                    obj.put(key, scrub(child.toString()));
                }
            }
        } else if (value instanceof JSONArray) {
            JSONArray rows = (JSONArray) value;
            for (int i = 0; i < rows.length(); i++) {
                Object child = rows.get(i);
                if (child instanceof JSONArray || child instanceof JSONObject) scrubFields(child, depth + 1);
                else if (child instanceof String || child instanceof Number && child.toString().matches("[0-9]{8,}"))
                    rows.put(i, scrub(child.toString()));
            }
        }
    }

    private static byte[] readBytesOrNull(File f) {
        try {
            if (!f.exists() || f.length() == 0) return null;
            String raw = new String(readBytes(f), StandardCharsets.UTF_8);
            JSONObject object = new JSONObject(raw);
            scrubFields(object, 0);
            return object.toString().getBytes(StandardCharsets.UTF_8);
        } catch (Throwable e) {
            return null;
        }
    }
}
