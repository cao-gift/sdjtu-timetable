package com.ecut.campus;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextPaint;
import android.util.DisplayMetrics;
import android.widget.RemoteViews;

import com.ecut.campus.data.DayPlan;
import com.ecut.campus.data.WidgetLook;
import com.ecut.campus.data.WidgetStyle;
import com.ecut.campus.data.WidgetTermProgress;

import java.util.List;

/**
 * #07 桌面小组件「学期进度」（Gauge 刻度仪表风格）：
 * - 方形（2×2）自动绘制精密环形刻度盘 + 中央大号等宽读数；
 * - 宽条（4×1）自动绘制横向 20 格精密刻度条；
 * - 点右上角 ↻ 切换 6 种统计模式（学期进度 / 本周进度 / 今日进度 / 课时占比 / 距离放假 / 距离毕业）。
 */
public final class TermProgressWidget extends AppWidgetProvider {

    static final String ACTION_CYCLE_MODE = "com.ecut.campus.TERM_PROGRESS_CYCLE";

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        render(c, m, ids);
        ClassWidget.scheduleTick(c);
        WidgetRefreshWorker.schedule(c);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, Bundle newOptions) {
        render(c, m, new int[]{id});
    }

    @Override
    public void onEnabled(Context c) {
        WidgetRefreshWorker.schedule(c);
    }

    @Override
    public void onDeleted(Context c, int[] appWidgetIds) {
        WidgetPrefs.clearInstances(c, appWidgetIds);
    }

    @Override
    public void onDisabled(Context c) {
        ClassWidget.cancelTickIfIdle(c);
    }

    @Override
    public void onReceive(Context c, Intent intent) {
        super.onReceive(c, intent);
        if (intent != null && ACTION_CYCLE_MODE.equals(intent.getAction())) {
            int wid = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
            if (wid == AppWidgetManager.INVALID_APPWIDGET_ID) return;
            WidgetPrefs.cycleTermMode(c, wid);
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            if (m != null) render(c, m, new int[]{wid});
        }
    }

    static WidgetTermProgress.Snapshot buildSnapshot(Context c, WidgetStyle.Config cfg, int mode, long now) {
        ClassPlans.Ctx x = ClassPlans.load(c);
        String ymd = ClassPlans.ymd(now);
        List<DayPlan.Item> today = ClassPlans.day(x, ymd);
        return WidgetTermProgress.build(mode, x.t, x.start, Prefs.storedTotalWeeks(c), ymd,
                today, ClassPlans.nowMinutes(now), cfg.graduationDate, ScheduleSettingsStore.load(c));
    }

    static Bitmap drawPreview(Context c, WidgetStyle.Config cfg, int[] dpSize, int mode) {
        return drawPreview(c, cfg, dpSize, mode, -1);
    }

    static Bitmap drawPreview(Context c, WidgetStyle.Config cfg, int[] dpSize, int mode, int maskOverride) {
        WidgetTheme.Resolved tr = WidgetTheme.resolveWithConfig(c, cfg, dpSize, 640, null, maskOverride);
        WidgetTermProgress.Snapshot snap = buildSnapshot(c, cfg, mode, System.currentTimeMillis());
        return drawBitmap(c, tr, dpSize, snap);
    }

    static void render(Context c, AppWidgetManager m, int[] ids) {
        if (m == null || ids == null || ids.length == 0) return;
        long now = System.currentTimeMillis();
        PendingIntent open = ClassWidget.openTimetable(c, 91, false);

        for (int id : ids) {
            try {
                int[] dp = WidgetBg.sizeDp(m, id, 155, 155);
                WidgetTheme.Resolved tr = WidgetTheme.resolve(c, id, dp, 640, null);
                int mode = WidgetPrefs.termMode(c, id);
                WidgetTermProgress.Snapshot snap = buildSnapshot(c, tr.config, mode, now);

                RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_term_progress);
                Bitmap bmp = drawBitmap(c, tr, dp, snap);
                v.setImageViewBitmap(R.id.wtp_image, bmp);
                v.setOnClickPendingIntent(android.R.id.background, open);
                v.setOnClickPendingIntent(R.id.wtp_image, open);

                Intent cyc = new Intent(c, TermProgressWidget.class)
                        .setAction(ACTION_CYCLE_MODE)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
                PendingIntent cycPi = PendingIntent.getBroadcast(c, 8200 + (id & 0xFF), cyc,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                v.setOnClickPendingIntent(R.id.wtp_mode_btn, cycPi);
                m.updateAppWidget(id, v);
            } catch (Throwable ignored) {
            }
        }
    }

    private static Bitmap drawBitmap(Context c, WidgetTheme.Resolved tr, int[] dpSize,
                                     WidgetTermProgress.Snapshot snap) {
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        float d = dm.density;
        int wpx = Math.max(120, Math.round(dpSize[0] * d));
        int hpx = Math.max(56, Math.round(dpSize[1] * d));
        int[] cap = WidgetLook.fitBitmapCap(wpx, hpx, dm.widthPixels, dm.heightPixels);
        int[] fit = WidgetLook.fitLongSide(cap[0], cap[1], 720);
        int W = fit[0], H = fit[1];
        float s = W / (float) Math.max(1, wpx);
        float px = d * s;

        Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        if (!tr.transparent && tr.bgBitmap != null) {
            cv.drawBitmap(tr.bgBitmap, null, new RectF(0, 0, W, H), null);
            tr.bgBitmap.recycle();
        }

        boolean wideBar = (W / (float) Math.max(1, H)) >= 1.75f;
        if (wideBar) {
            drawWideGauge(cv, W, H, px, tr, snap);
        } else {
            drawRingGauge(cv, W, H, px, tr, snap);
        }
        return out;
    }

    /** 2×2 环形 Gauge 刻度盘 */
    private static void drawRingGauge(Canvas cv, int W, int H, float px,
                                      WidgetTheme.Resolved tr, WidgetTermProgress.Snapshot snap) {
        float pad = 12f * px;
        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        tp.setTypeface(Typeface.MONOSPACE);
        tp.setTextSize(10f * px);
        tp.setColor(tr.sub);
        cv.drawText(snap.title, pad, pad + 9f * px, tp);

        tp.setTextAlign(Paint.Align.RIGHT);
        tp.setTextSize(11f * px);
        cv.drawText("↻", W - pad, pad + 10f * px, tp);

        float cx = W / 2f;
        float topArea = pad + 16f * px;
        float botArea = H - pad - 24f * px;
        float radius = Math.max(16f * px, Math.min((W - pad * 2f) * 0.36f, (botArea - topArea) * 0.48f));
        float cy = topArea + (botArea - topArea) / 2f;

        // 24 根精密外圈刻度
        Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
        tick.setStrokeCap(Paint.Cap.ROUND);
        int totalTicks = 24;
        int litTicks = Math.round(snap.percent * totalTicks / 100f);
        for (int i = 0; i < totalTicks; i++) {
            double ang = Math.toRadians(-90.0 + i * (360.0 / totalTicks));
            boolean lit = i < litTicks;
            boolean major = (i % 6 == 0);
            float rIn = radius - (major ? 6.5f : 4.2f) * px;
            float rOut = radius;
            tick.setStrokeWidth((major ? 1.8f : 1.1f) * px);
            tick.setColor(lit ? (snap.urgent ? tr.accent : tr.ink) : tr.line);
            cv.drawLine(
                    (float) (cx + Math.cos(ang) * rIn), (float) (cy + Math.sin(ang) * rIn),
                    (float) (cx + Math.cos(ang) * rOut), (float) (cy + Math.sin(ang) * rOut),
                    tick);
        }

        // 中央大号等宽读数
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        float bigSize = snap.bigReadout.length() > 4 ? 14f * px : 18.5f * px;
        tp.setTextSize(bigSize);
        tp.setColor(snap.urgent ? tr.accent : tr.ink);
        cv.drawText(snap.bigReadout, cx, cy + bigSize * 0.36f, tp);

        // 底部两行精密信息
        tp.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        tp.setTextSize(10.5f * px);
        tp.setColor(tr.ink);
        cv.drawText(snap.line1, cx, H - pad - 11f * px, tp);

        tp.setTypeface(Typeface.MONOSPACE);
        tp.setTextSize(9.5f * px);
        tp.setColor(tr.sub);
        cv.drawText(snap.line2, cx, H - pad + 1f * px, tp);
    }

    /** 4×1 横向分段刻度条 */
    private static void drawWideGauge(Canvas cv, int W, int H, float px,
                                      WidgetTheme.Resolved tr, WidgetTermProgress.Snapshot snap) {
        float padX = 14f * px;
        float cy = H / 2f;
        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        tp.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        tp.setTextSize(12f * px);
        tp.setColor(tr.ink);
        cv.drawText(snap.barLeft, padX, cy + 4f * px, tp);
        float leftW = tp.measureText(snap.barLeft) + 12f * px;

        tp.setTextAlign(Paint.Align.RIGHT);
        tp.setColor(snap.urgent ? tr.accent : tr.ink);
        String rightTxt = snap.barRight + " ↻";
        cv.drawText(rightTxt, W - padX, cy + 4f * px, tp);
        float rightW = tp.measureText(rightTxt) + 12f * px;

        float barLeft = padX + leftW;
        float barRight = W - padX - rightW;
        if (barRight - barLeft > 24f * px) {
            int segs = 14;
            float gap = 3f * px;
            float segW = ((barRight - barLeft) - gap * (segs - 1)) / segs;
            float barH = 10f * px;
            int lit = Math.round(snap.percent * segs / 100f);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            for (int i = 0; i < segs; i++) {
                float x0 = barLeft + i * (segW + gap);
                RectF r = new RectF(x0, cy - barH / 2f, x0 + segW, cy + barH / 2f);
                p.setColor(i < lit ? (snap.urgent ? tr.accent : tr.ink) : tr.line);
                cv.drawRoundRect(r, 1.5f * px, 1.5f * px, p);
            }
        }
    }
}
