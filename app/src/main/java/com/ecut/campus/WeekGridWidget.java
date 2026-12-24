package com.ecut.campus;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.View;
import android.widget.RemoteViews;

import androidx.core.content.ContextCompat;

import com.ecut.campus.data.ClassroomLabel;
import com.ecut.campus.data.Timetable;
import com.ecut.campus.data.TimetableStore;
import com.ecut.campus.data.WidgetLook;

import java.util.List;
import java.util.Locale;

/**
 * 4×3 / 4×4 桌面小组件「本周课表网格」：
 * 直接在离屏 Canvas 上绘制完整一周的发丝网格 + 连堂合并课块（适配浅色/深色/磨砂玻璃与自选背景图），
 * 当天列标题标朱砂，轻点小组件直达驴驴课表主界面。
 */
public final class WeekGridWidget extends AppWidgetProvider {

    private static final String[] DAYS = {"一", "二", "三", "四", "五", "六", "日"};

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        render(c, m, ids);
        ClassWidget.scheduleTick(c);
        WidgetRefreshWorker.schedule(c);
    }

    @Override
    public void onEnabled(Context c) {
        WidgetRefreshWorker.schedule(c);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, android.os.Bundle newOptions) {
        render(c, m, new int[]{id});
    }

    @Override
    public void onDisabled(Context c) {
        ClassWidget.cancelTickIfIdle(c);
    }

    static void render(Context c, AppWidgetManager m, int[] ids) {
        if (m == null || ids == null || ids.length == 0) return;
        int theme = ClassWidget.theme(c);
        boolean night = ClassWidget.isNight(c, theme);
        Context tc = ClassWidget.themed(c, theme);
        PendingIntent open = ClassWidget.openTimetable(c, 77, false);

        Timetable tt = TimetableStore.load(c);
        ScheduleSettings sched = ScheduleSettingsStore.load(c);
        String start = WeekMath.normalizeToMonday(Prefs.semesterStartDate(c));
        int totalWeeks = Prefs.totalWeeks(c);
        int week = start.isEmpty() ? 1 : WeekMath.currentWeek(start, totalWeeks);
        int displayDays = Prefs.displayDays(c) == 5 ? 5 : 7;
        List<String> hidden = ClassroomLabel.parsePhrases(Prefs.hiddenLocationPhrases(c));

        for (int id : ids) {
            try {
                RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget_week_grid);
                int[] dp = WidgetBg.sizeDp(m, id, 310, 310);
                Bitmap gridBmp = drawBitmap(c, tc, dp, theme, night, tt, sched, start, week, displayDays, hidden);
                if (gridBmp != null) {
                    rv.setImageViewBitmap(R.id.ww_image, gridBmp);
                    rv.setViewVisibility(R.id.ww_image, View.VISIBLE);
                    rv.setViewVisibility(R.id.ww_empty, View.GONE);
                } else {
                    rv.setViewVisibility(R.id.ww_image, View.GONE);
                    rv.setViewVisibility(R.id.ww_empty, View.VISIBLE);
                }
                rv.setOnClickPendingIntent(R.id.ww_root, open);
                rv.setOnClickPendingIntent(R.id.ww_image, open);
                m.updateAppWidget(id, rv);
            } catch (Throwable ignored) {
            }
        }
    }

    private static Bitmap drawBitmap(Context c, Context tc, int[] dpSize, int theme, boolean night,
                                     Timetable tt, ScheduleSettings sched, String semesterStart,
                                     int week, int displayDays, List<String> hidden) {
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        float d = dm.density;
        int wpx = Math.max(180, Math.round(dpSize[0] * d));
        int hpx = Math.max(180, Math.round(dpSize[1] * d));
        int[] cap = WidgetLook.fitBitmapCap(wpx, hpx, dm.widthPixels, dm.heightPixels);
        int[] fit = WidgetLook.fitLongSide(cap[0], cap[1], 1100);
        int W = fit[0], H = fit[1];
        float s = W / (float) Math.max(1, wpx);
        float px = d * s;

        Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);

        boolean glass = Prefs.theme(c) == G.THEME_GLASS;
        boolean hasPhoto = WidgetBg.active(c);
        WidgetBg.Look look = hasPhoto ? WidgetBg.compose(c, dpSize, night, Prefs.widgetMask(c), 1100, null) : null;

        float corner = WidgetBg.cornerPx(c) * s;
        RectF full = new RectF(0, 0, W, H);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        if (look != null && look.bitmap != null) {
            canvas.drawBitmap(look.bitmap, null, full, null);
            look.bitmap.recycle();
        } else {
            int bgColor;
            if (glass) {
                bgColor = night ? 0xC4171716 : 0xCCF8F7F3;
            } else {
                bgColor = night ? 0xFF171716 : 0xFFF8F7F3;
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(bgColor);
            canvas.drawRoundRect(full, corner, corner, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, px));
            paint.setColor(night ? 0x24FFFFFF : 0x16000000);
            canvas.drawRoundRect(new RectF(px / 2, px / 2, W - px / 2, H - px / 2),
                    Math.max(0, corner - px / 2), Math.max(0, corner - px / 2), paint);
        }

        boolean darkText = look != null ? look.darkText : !night;
        int ink = darkText ? ClassWidget.INK_ON_LIGHT : ClassWidget.INK_ON_DARK;
        int sub = darkText ? ClassWidget.SUB_ON_LIGHT : ClassWidget.SUB_ON_DARK;
        int accent = darkText ? ClassWidget.ACCENT_ON_LIGHT : ClassWidget.ACCENT_ON_DARK;
        int lineColor = darkText ? 0x1E000000 : 0x26FFFFFF;

        float padX = 10f * px;
        float padTop = 10f * px;
        float padBot = 8f * px;

        // 顶部摘要栏：第 XX 周 · 星期与日期
        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        tp.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        tp.setTextSize(12.5f * px);
        tp.setColor(ink);
        String weekLbl = String.format(Locale.US, "第 %02d 周", Math.max(1, week));
        canvas.drawText(weekLbl, padX, padTop + 12f * px, tp);

        int sections = Math.max(8, Math.min(12, sched.sectionCount()));
        int[] overflow = new int[1];
        List<TimetablePoster.Block> blocks = TimetablePoster.collectBlocks(
                tt, semesterStart, week, displayDays, sections, hidden, overflow);

        String todayStr = "周" + DAYS[Math.max(0, Math.min(6, WeekMath.todayDayOfWeek() - 1))]
                + " · " + WeekMath.todayDateLabel().substring(5)
                + (overflow[0] > 0 ? " · 另有" + overflow[0] + "节晚课" : "");
        tp.setTypeface(Typeface.MONOSPACE);
        tp.setTextSize(10f * px);
        tp.setColor(sub);
        float tw = tp.measureText(todayStr);
        canvas.drawText(todayStr, W - padX - tw, padTop + 11.5f * px, tp);

        float headTop = padTop + 18f * px;
        float dayHeadH = 16f * px;
        float bodyTop = headTop + dayHeadH;
        float bodyBot = H - padBot;

        float railW = 16f * px;
        float gridLeft = padX + railW;
        float gridRight = W - padX;
        float colW = (gridRight - gridLeft) / displayDays;
        float rowH = Math.max(8f, (bodyBot - bodyTop) / sections);

        // 星期头
        int todayDow = WeekMath.todayDayOfWeek();
        tp.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < displayDays; i++) {
            boolean isToday = (i + 1) == todayDow;
            tp.setTypeface(isToday ? Typeface.DEFAULT_BOLD : Typeface.MONOSPACE);
            tp.setTextSize(9.5f * px);
            tp.setColor(isToday ? accent : sub);
            canvas.drawText(DAYS[i], gridLeft + i * colW + colW / 2f, headTop + 11.5f * px, tp);
        }

        // 发丝网格与节次编号
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, 0.6f * px));
        paint.setColor(lineColor);
        canvas.drawLine(padX, bodyTop, gridRight, bodyTop, paint);
        tp.setTypeface(Typeface.MONOSPACE);
        tp.setTextSize(8f * px);
        tp.setColor(sub);
        for (int sec = 0; sec < sections; sec++) {
            float y = bodyTop + sec * rowH;
            if (sec > 0 && sec % 2 == 0) {
                canvas.drawLine(gridLeft, y, gridRight, y, paint);
            }
            if (sec % 2 == 0) {
                canvas.drawText(String.valueOf(sec + 1), padX + railW / 2f, y + rowH * 0.72f, tp);
            }
        }

        // 绘制课程块（已叠加本周调课与补课）
        TimetableView.applyPalette(night);
        TextPaint blockTp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        blockTp.setTypeface(Typeface.DEFAULT_BOLD);
        blockTp.setTextSize(Math.max(7.2f, (displayDays == 5 ? 8.6f : 7.4f)) * px);
        TextPaint locTp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        locTp.setTextSize(Math.max(6.2f, (displayDays == 5 ? 7.2f : 6.2f)) * px);

        int alpha = look != null ? 215 : 245;
        float rad = (glass ? 5.5f : 2.5f) * px;
        for (TimetablePoster.Block b : blocks) {
            int cIdx = Math.abs(b.course.colorIndex) % TimetableView.PALETTE_BG.length;
            int bgCol = G.alpha(TimetableView.PALETTE_BG[cIdx], alpha);
            int fgCol = TimetableView.PALETTE_FG[cIdx];

            float left = gridLeft + (b.day - 1) * colW + 1.2f * px;
            float right = gridLeft + b.day * colW - 1.2f * px;
            float top = bodyTop + (b.start - 1) * rowH + 1.2f * px;
            float bottom = bodyTop + b.end * rowH - 1.2f * px;
            RectF r = new RectF(left, top, right, bottom);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(bgCol);
            canvas.drawRoundRect(r, rad, rad, paint);

            if (!glass) {
                paint.setColor(fgCol);
                canvas.drawRect(r.left, r.top + 1.5f * px, r.left + 1.6f * px, r.bottom - 1.5f * px, paint);
            }

            int twPx = Math.max(8, Math.round(r.width() - 5f * px));
            String rawName = b.course.name == null ? "" : b.course.name;
            String name = b.tag.isEmpty() ? rawName : ("[" + b.tag + "]" + rawName);
            blockTp.setColor(fgCol);
            locTp.setColor(fgCol);
            locTp.setAlpha(200);

            canvas.save();
            canvas.clipRect(r.left + 2f * px, r.top + 1.5f * px, r.right - 1.5f * px, r.bottom - 1.5f * px);
            canvas.translate(r.left + 3f * px, r.top + 2f * px);
            StaticLayout nl = StaticLayout.Builder.obtain(name, 0, name.length(), blockTp, twPx)
                    .setMaxLines(3)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .setIncludePad(false)
                    .build();
            nl.draw(canvas);
            float remH = r.height() - nl.getHeight() - 5f * px;
            if (!b.location.isEmpty() && remH >= locTp.getTextSize()) {
                canvas.translate(0f, nl.getHeight() + 1.5f * px);
                StaticLayout ll = StaticLayout.Builder.obtain(b.location, 0, b.location.length(), locTp, twPx)
                        .setMaxLines(2)
                        .setEllipsize(TextUtils.TruncateAt.END)
                        .setIncludePad(false)
                        .build();
                ll.draw(canvas);
            }
            canvas.restore();
        }
        return out;
    }
}
