package com.ecut.campus;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;

import androidx.annotation.Nullable;

import com.ecut.campus.data.RainForecast;
import com.ecut.campus.data.Timetable;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 课块下雨提示的预报拉取（优先官网 EdgeOne 边缘缓存，失败回退 Open-Meteo 直连）、3 小时缓存和小组件静态雨效位图。
 *
 * 使用山东交通学院固定校区坐标（无影山 / 长清 / 威海），无需任何定位权限。
 * 离线或缓存过期时静默不显示，不弹错误；拉取异常写入 DiagLog 并短冷却避让。
 */
public final class RainWeather {

    private static final String CACHE_FILE_PREFIX = "rain_forecast_";
    private static final String LEGACY_CACHE_FILE = "rain_forecast.json";
    private static final int MAX_BODY_BYTES = 256 * 1024;

    private static volatile RainForecast memoryCache;
    private static volatile String memoryCampusId = "";
    private static volatile long memoryLoadedAt = -1L;
    private static volatile long lastFailedAt = 0L;
    private static final java.util.concurrent.atomic.AtomicLong campusEpoch =
            new java.util.concurrent.atomic.AtomicLong(0);
    private static final AtomicBoolean refreshing = new AtomicBoolean(false);
    // 强制刷新可能与 Worker 重叠，记录最后一次请求及其自身的回调。
    private static Runnable pendingRetry;

    private static void finishRefresh() {
        Runnable retry;
        synchronized (RainWeather.class) {
            refreshing.set(false);
            retry = pendingRetry;
            pendingRetry = null;
        }
        if (retry != null) retry.run();
    }

    private RainWeather() {}

    /** 开关打开即可生效，不再依赖系统定位权限。 */
    public static boolean active(Context ctx) {
        return ctx != null && Prefs.rainHint(ctx);
    }

    /** 当前选择的交院校区。 */
    public static RainForecast.Campus currentCampus(Context ctx) {
        return RainForecast.Campus.byId(ctx == null ? null : Prefs.rainCampus(ctx));
    }

    /** 切换校区后清掉旧缓存并递增代次，拦截在途旧校区请求写回。 */
    public static synchronized void clearCache(Context ctx) {
        campusEpoch.incrementAndGet();
        pendingRetry = null;
        memoryCache = null;
        memoryCampusId = "";
        memoryLoadedAt = -1L;
        lastFailedAt = 0L;
        if (ctx != null) {
            Prefs.setRainFetchedAt(ctx, 0L);
            Prefs.setRainSource(ctx, "");
            Prefs.setRainLastError(ctx, "");
            try { new File(ctx.getApplicationContext().getFilesDir(), LEGACY_CACHE_FILE).delete(); } catch (Throwable ignored) {}
            for (RainForecast.Campus c : RainForecast.Campus.values()) {
                try { cacheFile(ctx, c.id).delete(); } catch (Throwable ignored) {}
            }
        }
    }

    private static File cacheFile(Context ctx, String campusId) {
        String id = RainForecast.Campus.byId(campusId).id;
        return new File(ctx.getApplicationContext().getFilesDir(), CACHE_FILE_PREFIX + id + ".json");
    }

    /** 读取当前校区的可用天气预报；未开开关或缓存已过期时返回 null。 */
    @Nullable
    public static RainForecast current(Context ctx) {
        if (!active(ctx)) return null;
        long fetchedAt = Prefs.rainFetchedAt(ctx);
        if (fetchedAt <= 0L) return null;
        String campusId = currentCampus(ctx).id;
        long epoch = campusEpoch.get();
        RainForecast rf;
        synchronized (RainWeather.class) {
            rf = memoryLoadedAt == fetchedAt && campusId.equals(memoryCampusId) ? memoryCache : null;
        }
        if (rf == null) {
            try {
                File f = cacheFile(ctx, campusId);
                if (!f.isFile()) return null;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                try (FileInputStream in = new FileInputStream(f)) {
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                String raw = new String(out.toByteArray(), StandardCharsets.UTF_8);
                rf = RainForecast.parse(raw, fetchedAt);
                synchronized (RainWeather.class) {
                    if (epoch != campusEpoch.get() || Prefs.rainFetchedAt(ctx) != fetchedAt
                            || !campusId.equals(currentCampus(ctx).id)) return null;
                    memoryCache = rf;
                    memoryCampusId = campusId;
                    memoryLoadedAt = fetchedAt;
                }
            } catch (Throwable ignored) {
                return null;
            }
        }
        if (rf == null || rf.isExpired(System.currentTimeMillis())) return null;
        return rf;
    }

    /** 查询某天某时段的降雨情况。 */
    public static RainForecast.Hit hitFor(Context ctx, String ymd, int startMin, int endMin) {
        RainForecast rf = current(ctx);
        if (rf == null) return RainForecast.Hit.NONE_HIT;
        return rf.query(ymd, startMin, endMin, System.currentTimeMillis());
    }

    /** 查询某天某时段的雨级（0=不下雨, 1=小雨, 2=中雨, 3=大雨）。 */
    public static int levelFor(Context ctx, String ymd, int startMin, int endMin) {
        return hitFor(ctx, ymd, startMin, endMin).level;
    }

    /** 查询某个课程 Session 在指定日期的降雨情况。 */
    public static RainForecast.Hit querySession(Context ctx, String ymd, Timetable.Session s, ScheduleSettings sched) {
        if (ctx == null || s == null || ymd == null || ymd.isEmpty()) return RainForecast.Hit.NONE_HIT;
        ScheduleSettings sc = sched != null ? sched : ScheduleSettingsStore.load(ctx);
        int startMin;
        int endMin;
        if (s.hasCustomTime()) {
            startMin = Timetable.Session.minutesOf(s.timeStart);
            endMin = Timetable.Session.minutesOf(s.timeEnd);
        } else {
            int maxSec = sc.sectionCount();
            int st = Math.max(1, Math.min(maxSec, s.startSection));
            int en = Math.max(st, Math.min(maxSec, s.endSection));
            startMin = sc.startMinutes(st);
            endMin = sc.endMinutes(en);
        }
        return hitFor(ctx, ymd, startMin, endMin);
    }

    /** 给小组件列表 URI 用的版本戳：开关或天气更新时间变了就刷新列表。 */
    public static long widgetStamp(Context ctx) {
        if (!active(ctx)) return 0L;
        return Prefs.rainFetchedAt(ctx);
    }

    /** 需要时在后台刷新天气（默认约 3 小时一次），成功后刷新桌面小组件并回调 UI。 */
    public static void refreshIfNeeded(Context ctx, boolean force, @Nullable Runnable onUiUpdated) {
        refreshIfNeeded(ctx, force, onUiUpdated, null);
    }

    /** 需要时在后台刷新天气，支持在失败后回调刷新状态展示。 */
    public static void refreshIfNeeded(Context ctx, boolean force,
                                       @Nullable Runnable onUiUpdated,
                                       @Nullable Runnable onFailed) {
        if (ctx == null || !active(ctx) || !Prefs.isPrivacyAccepted(ctx)) return;
        Context app = ctx.getApplicationContext();
        RainForecast cur = current(app);
        long now = System.currentTimeMillis();
        if (!force && cur != null && !cur.needsRefresh(now)) return;
        if (!force && RainForecast.inFailCooldown(lastFailedAt, now)) return;
        if (!Updater.hasNetwork(app)) return;
        synchronized (RainWeather.class) {
            if (!refreshing.compareAndSet(false, true)) {
                if (force) pendingRetry = () -> refreshIfNeeded(app, true, onUiUpdated, onFailed);
                return;
            }
        }

        RainForecast.Campus campus = currentCampus(app);
        long reqEpoch = campusEpoch.get();
        Bg.network(() -> {
            try {
                boolean ok = fetchAndSave(app, campus, reqEpoch);
                if (ok) {
                    ClassWidget.updateAll(app);
                    if (onUiUpdated != null) Bg.main(onUiUpdated);
                } else if (reqEpoch == campusEpoch.get() && onFailed != null) {
                    Bg.main(onFailed);
                }
            } catch (Throwable ignored) {
                if (reqEpoch == campusEpoch.get() && onFailed != null) Bg.main(onFailed);
            } finally {
                finishRefresh();
            }
        });
    }

    /** 后台 Worker 调用：已满 3 小时时静默更新一次缓存。 */
    public static void refreshInWorkerIfNeeded(Context ctx) {
        if (ctx == null || !active(ctx) || !Prefs.isPrivacyAccepted(ctx)) return;
        Context app = ctx.getApplicationContext();
        RainForecast cur = current(app);
        long now = System.currentTimeMillis();
        if (cur != null && !cur.needsRefresh(now)) return;
        if (RainForecast.inFailCooldown(lastFailedAt, now)) return;
        if (!Updater.hasNetwork(app)) return;
        if (!refreshing.compareAndSet(false, true)) return;
        try {
            RainForecast.Campus campus = currentCampus(app);
            fetchAndSave(app, campus, campusEpoch.get());
        } catch (Throwable ignored) {
        } finally {
            finishRefresh();
        }
    }

    private static boolean fetchAndSave(Context app, RainForecast.Campus campus, long reqEpoch) {
        List<RainForecast.Endpoint> endpoints = RainForecast.endpoints(Updater.SITE_URL, campus);
        StringBuilder failures = new StringBuilder();
        for (RainForecast.Endpoint ep : endpoints) {
            if (reqEpoch != campusEpoch.get() || !campus.id.equals(currentCampus(app).id)) {
                return false;
            }
            try {
                Http.Options opts = new Http.Options();
                opts.connectTimeoutMs = RainForecast.CONNECT_TIMEOUT_MS;
                opts.readTimeoutMs = RainForecast.READ_TIMEOUT_MS;
                opts.maxRedirects = 3;
                opts.maxBytes = MAX_BODY_BYTES;
                opts.headers.put("Accept", "application/json");
                opts.redirectValidator = next -> next.startsWith("https://");
                Http.Response resp = Http.get(ep.url, opts);
                if (reqEpoch != campusEpoch.get() || !campus.id.equals(currentCampus(app).id)) {
                    return false;
                }
                if (resp.redirectBlocked) {
                    appendFailure(failures, ep.label, "redirect_blocked");
                    continue;
                }
                if (resp.code != 200 || resp.body.isEmpty()) {
                    appendFailure(failures, ep.label, "http_" + resp.code);
                    continue;
                }

                long now = System.currentTimeMillis();
                RainForecast parsed = RainForecast.parse(resp.body, now);
                if (parsed == null) {
                    appendFailure(failures, ep.label, "parse_failed");
                    continue;
                }

                if (reqEpoch != campusEpoch.get() || !campus.id.equals(currentCampus(app).id)) {
                    return false;
                }
                File dst = cacheFile(app, campus.id);
                File tmp = File.createTempFile("forecast-", ".part", dst.getParentFile());
                try {
                    try (FileOutputStream fo = new FileOutputStream(tmp)) {
                        fo.write(resp.body.getBytes(StandardCharsets.UTF_8));
                        fo.getFD().sync();
                    }
                    synchronized (RainWeather.class) {
                        if (reqEpoch != campusEpoch.get() || !campus.id.equals(currentCampus(app).id)) return false;
                        java.nio.file.Files.move(tmp.toPath(), dst.toPath(),
                                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                        lastFailedAt = 0L;
                        Prefs.setRainFetchedAt(app, now);
                        Prefs.setRainSource(app, ep.label);
                        Prefs.setRainLastError(app, "");
                        memoryCache = parsed;
                        memoryCampusId = campus.id;
                        memoryLoadedAt = now;
                    }
                } finally {
                    tmp.delete();
                }
                DiagLog.log(app, "weather", "ok campus=" + campus.id
                        + " src=" + ep.label
                        + " range=" + parsed.dateRange()
                        + (failures.length() > 0 ? " fallback_after=" + failures : ""));
                return true;
            } catch (Throwable e) {
                appendFailure(failures, ep.label, shortError(e));
            }
        }
        String summary = failures.length() > 0 ? failures.toString() : "unknown";
        synchronized (RainWeather.class) {
            if (reqEpoch != campusEpoch.get() || !campus.id.equals(currentCampus(app).id)) return false;
            lastFailedAt = System.currentTimeMillis();
            Prefs.setRainLastError(app, summary);
        }
        DiagLog.log(app, "weather", "fail campus=" + campus.id + " " + summary);
        return false;
    }

    private static void appendFailure(StringBuilder sb, String label, String reason) {
        if (sb.length() > 0) sb.append("; ");
        sb.append(label).append(':').append(reason);
    }

    private static String shortError(Throwable e) {
        if (e == null) return "error";
        String name = e.getClass().getSimpleName();
        String msg = e.getMessage();
        if (msg == null || msg.trim().isEmpty()) return name;
        String clean = msg.replace('\n', ' ').replace('\r', ' ').trim();
        if (clean.length() > 48) clean = clean.substring(0, 48);
        return name + "(" + clean + ")";
    }

    /**
     * 生成桌面小组件单条课程的静态雨效背景位图（外圈静态雨蓝光晕 + 左侧课程色竖条 + 顶部淡冷色水汽 + 右侧短雨丝）。
     * 避开左侧课名、中间时间教室和右侧倒计时文字。
     */
    public static Bitmap widgetChipBitmap(Context c, int bgColor, int fgColor, boolean night,
                                          int rainLevel, int chipAlpha, boolean hasRightText, int seed) {
        float screenDensity = c != null ? c.getResources().getDisplayMetrics().density : 1f;
        float d = RainForecast.WIDGET_CHIP_DENSITY;
        int[] wh = RainForecast.widgetChipSizePx(screenDensity);
        int W = wh[0];
        int H = wh[1];
        Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        float glow = RainForecast.glowStrength(rainLevel);
        int rainBlue = night ? RainForecast.RAIN_BLUE_NIGHT : RainForecast.RAIN_BLUE_DAY;
        float pad = 2.6f * d;
        RectF card = new RectF(pad, pad, W - pad, H - pad);
        float radius = 10f * d;

        float[] haloSteps = {2.6f, 2.0f, 1.4f, 0.8f};
        int baseGlowAlpha = Math.round(42 * glow * (night ? 0.95f : 0.72f));
        p.setStyle(Paint.Style.FILL);
        for (float st : haloSteps) {
            float ex = st * d;
            p.setColor(G.alpha(rainBlue, baseGlowAlpha));
            cv.drawRoundRect(new RectF(card.left - ex, card.top - ex, card.right + ex, card.bottom + ex),
                    radius + ex, radius + ex, p);
        }

        p.setColor(G.alpha(bgColor, Math.max(0, Math.min(255, chipAlpha))));
        cv.drawRoundRect(card, radius, radius, p);

        cv.save();
        Path clip = new Path();
        clip.addRoundRect(card, radius, radius, Path.Direction.CW);
        cv.clipPath(clip);

        int mistAlpha = Math.round((night ? 56 : 46) * glow);
        Paint mistP = new Paint(Paint.ANTI_ALIAS_FLAG);
        mistP.setShader(new LinearGradient(0, card.top, 0, card.top + card.height() * 0.55f,
                new int[]{G.alpha(rainBlue, mistAlpha), 0x00000000}, null, Shader.TileMode.CLAMP));
        cv.drawRect(card.left, card.top, card.right, card.top + card.height() * 0.55f, mistP);

        p.setColor(G.alpha(fgColor, Math.max(180, chipAlpha)));
        cv.drawRect(card.left, card.top, card.left + 3.2f * d, card.bottom, p);

        int n = Math.max(3, RainForecast.streakCount(rainLevel) / 2);
        float ln = RainForecast.streakLenDp(rainLevel);
        int al = RainForecast.streakAlpha(rainLevel);
        if (hasRightText) {
            n = Math.max(2, n - 2);
            al = Math.round(al * 0.78f);
        }
        float xStartRatio = hasRightText ? 0.54f : 0.66f;
        float xSpanRatio = hasRightText ? 0.20f : 0.30f;
        Random rnd = new Random(seed);
        Paint sp = new Paint(Paint.ANTI_ALIAS_FLAG);
        sp.setStyle(Paint.Style.STROKE);
        sp.setStrokeCap(Paint.Cap.ROUND);
        sp.setStrokeWidth(Math.max(1f, 1.0f * d));
        sp.setColor(G.alpha(fgColor, al));
        float cw = card.width(), ch = card.height();
        for (int j = 0; j < n; j++) {
            float sx = card.left + cw * (xStartRatio + xSpanRatio * (j + 0.5f * rnd.nextFloat()) / n);
            float sy = card.top + ch * (0.18f + 0.36f * rnd.nextFloat());
            float Lh = 6.5f * d * (0.7f + ln / 14f);
            cv.drawLine(sx, sy, sx - Lh * 0.34f, sy + Lh, sp);
        }
        cv.restore();

        Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG);
        bp.setStyle(Paint.Style.STROKE);
        bp.setStrokeWidth(Math.max(1f, 0.9f * d));
        bp.setColor(G.alpha(rainBlue, Math.round((night ? 140 : 105) * glow)));
        cv.drawRoundRect(card, radius, radius, bp);
        return bmp;
    }
}
