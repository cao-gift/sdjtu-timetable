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
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.View;
import android.widget.RemoteViews;

import com.ecut.campus.data.ClassroomLabel;
import com.ecut.campus.data.Dates;
import com.ecut.campus.data.ExamCountdown;
import com.ecut.campus.data.Timetable;
import com.ecut.campus.data.TimetableStore;
import com.ecut.campus.data.WidgetLook;
import com.ecut.campus.data.WidgetStyle;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 4×3 / 4×4 桌面小组件「本周课表网格」（升级版）：
 * - 支持上一周 ‹ / 下一周 › 切换与一键「回到本周」；
 * - 支持考试图层叠加（朱砂细框 + 考角标）与同节次冲突课程标记（重角标）；
 * - 接入统一 6 种外观风格（纸墨白/黑、液态玻璃、奶油彩色、极简透明、自定义壁纸）。
 */
public final class WeekGridWidget extends AppWidgetProvider {

    static final String ACTION_PREV_WEEK = "com.ecut.campus.WEEK_WIDGET_PREV";
    static final String ACTION_NEXT_WEEK = "com.ecut.campus.WEEK_WIDGET_NEXT";
    static final String ACTION_RESET_WEEK = "com.ecut.campus.WEEK_WIDGET_RESET";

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
        String act = intent == null ? null : intent.getAction();
        if (ACTION_PREV_WEEK.equals(act) || ACTION_NEXT_WEEK.equals(act) || ACTION_RESET_WEEK.equals(act)) {
            int wid = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
            if (wid == AppWidgetManager.INVALID_APPWIDGET_ID) return;
            String start = WeekMath.normalizeToMonday(Prefs.semesterStartDate(c));
            int totalWeeks = Prefs.totalWeeks(c);
            int maxWeek = Math.max(25, totalWeeks);
            boolean preTerm = !start.isEmpty() && WeekMath.daysUntilStart(start) > 0;
            int baseWeek = start.isEmpty() ? 1 : WeekMath.currentWeek(start, totalWeeks);
            com.ecut.campus.data.TimetableLayout.WeekNavState curState =
                    com.ecut.campus.data.TimetableLayout.resolveWeekNavigation(
                            baseWeek, preTerm, WidgetPrefs.weekOffset(c, wid), maxWeek);
            int nextRaw;
            if (ACTION_PREV_WEEK.equals(act)) nextRaw = curState.clampedOffset - 1;
            else if (ACTION_NEXT_WEEK.equals(act)) nextRaw = curState.clampedOffset + 1;
            else nextRaw = 0;
            com.ecut.campus.data.TimetableLayout.WeekNavState nextState =
                    com.ecut.campus.data.TimetableLayout.resolveWeekNavigation(
                            baseWeek, preTerm, nextRaw, maxWeek);
            WidgetPrefs.setWeekOffset(c, wid, nextState.clampedOffset);
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            if (m != null) render(c, m, new int[]{wid});
        }
    }

    private static PendingIntent navIntent(Context c, String action, int widgetId, int salt) {
        Intent i = new Intent(c, WeekGridWidget.class)
                .setAction(action)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        return PendingIntent.getBroadcast(c, salt + (widgetId & 0x3FF), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void render(Context c, AppWidgetManager m, int[] ids) {
        if (m == null || ids == null || ids.length == 0) return;
        PendingIntent open = ClassWidget.openTimetable(c, 77, false);

        Timetable tt = TimetableStore.load(c);
        ScheduleSettings sched = ScheduleSettingsStore.load(c);
        String start = WeekMath.normalizeToMonday(Prefs.semesterStartDate(c));
        int totalWeeks = Prefs.totalWeeks(c);
        int maxWeek = Math.max(25, totalWeeks);
        boolean preTerm = !start.isEmpty() && WeekMath.daysUntilStart(start) > 0;
        int baseWeek = start.isEmpty() ? 1 : WeekMath.currentWeek(start, totalWeeks);
        int displayDays = Prefs.displayDays(c) == 5 ? 5 : 7;
        List<String> hidden = ClassroomLabel.parsePhrases(Prefs.hiddenLocationPhrases(c));
        List<ExamCountdown.Entry> allExams = ExamReminder.loadEntries(c);

        int[] maxLongSides = {960, 720, 520};
        for (int id : ids) {
            try {
                int[] dp = WidgetBg.sizeDp(m, id, 310, 310);
                int rawOffset = WidgetPrefs.weekOffset(c, id);
                com.ecut.campus.data.TimetableLayout.WeekNavState nav =
                        com.ecut.campus.data.TimetableLayout.resolveWeekNavigation(
                                baseWeek, preTerm, rawOffset, maxWeek);
                if (nav.clampedOffset != rawOffset) {
                    WidgetPrefs.setWeekOffset(c, id, nav.clampedOffset);
                }
                boolean updated = false;
                for (int longSide : maxLongSides) {
                    Bitmap gridBmp = null;
                    try {
                        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget_week_grid);
                        WidgetTheme.Resolved tr = WidgetTheme.resolve(c, id, dp, longSide, null);
                        gridBmp = drawBitmap(c, tr, dp, longSide, tt, sched, start, baseWeek, nav,
                                displayDays, hidden, allExams);
                        if (gridBmp != null) {
                            rv.setImageViewBitmap(R.id.ww_image, gridBmp);
                            rv.setViewVisibility(R.id.ww_image, View.VISIBLE);
                            rv.setViewVisibility(R.id.ww_empty, View.GONE);
                        } else {
                            rv.setViewVisibility(R.id.ww_image, View.GONE);
                            rv.setViewVisibility(R.id.ww_empty, View.VISIBLE);
                        }
                        rv.setOnClickPendingIntent(android.R.id.background, open);
                        rv.setOnClickPendingIntent(R.id.ww_image, open);
                        rv.setViewVisibility(R.id.ww_prev, nav.canPrev ? View.VISIBLE : View.INVISIBLE);
                        rv.setViewVisibility(R.id.ww_next, nav.canNext ? View.VISIBLE : View.INVISIBLE);
                        if (nav.canPrev) rv.setOnClickPendingIntent(R.id.ww_prev, navIntent(c, ACTION_PREV_WEEK, id, 7100));
                        if (nav.canNext) rv.setOnClickPendingIntent(R.id.ww_next, navIntent(c, ACTION_NEXT_WEEK, id, 7200));
                        rv.setOnClickPendingIntent(R.id.ww_reset,
                                nav.clampedOffset != 0 ? navIntent(c, ACTION_RESET_WEEK, id, 7300) : open);
                        m.updateAppWidget(id, rv);
                        updated = true;
                        break;
                    } catch (Throwable ignored) {
                        if (gridBmp != null && !gridBmp.isRecycled()) {
                            gridBmp.recycle();
                        }
                    }
                }
                if (!updated) {
                    RemoteViews fallback = new RemoteViews(c.getPackageName(), R.layout.widget_week_grid);
                    fallback.setViewVisibility(R.id.ww_image, View.GONE);
                    fallback.setViewVisibility(R.id.ww_empty, View.VISIBLE);
                    fallback.setOnClickPendingIntent(android.R.id.background, open);
                    m.updateAppWidget(id, fallback);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    static Bitmap drawPreview(Context c, WidgetStyle.Config cfg, int[] dpSize) {
        return drawPreview(c, cfg, dpSize, -1);
    }

    static Bitmap drawPreview(Context c, WidgetStyle.Config cfg, int[] dpSize, int maskOverride) {
        Timetable tt = TimetableStore.load(c);
        ScheduleSettings sched = ScheduleSettingsStore.load(c);
        String start = WeekMath.normalizeToMonday(Prefs.semesterStartDate(c));
        int totalWeeks = Prefs.totalWeeks(c);
        int maxWeek = Math.max(25, totalWeeks);
        boolean preTerm = !start.isEmpty() && WeekMath.daysUntilStart(start) > 0;
        int baseWeek = start.isEmpty() ? 1 : WeekMath.currentWeek(start, totalWeeks);
        com.ecut.campus.data.TimetableLayout.WeekNavState nav =
                com.ecut.campus.data.TimetableLayout.resolveWeekNavigation(baseWeek, preTerm, 0, maxWeek);
        int displayDays = Prefs.displayDays(c) == 5 ? 5 : 7;
        List<String> hidden = ClassroomLabel.parsePhrases(Prefs.hiddenLocationPhrases(c));
        List<ExamCountdown.Entry> allExams = ExamReminder.loadEntries(c);
        WidgetTheme.Resolved tr = WidgetTheme.resolveWithConfig(c, cfg, dpSize, 720, null, maskOverride);
        return drawBitmap(c, tr, dpSize, 720, tt, sched, start, baseWeek, nav, displayDays, hidden, allExams);
    }

    private static Bitmap drawBitmap(Context c, WidgetTheme.Resolved tr, int[] dpSize, int maxLongSide,
                                     Timetable tt, ScheduleSettings sched, String semesterStart,
                                     int baseWeek, com.ecut.campus.data.TimetableLayout.WeekNavState nav,
                                     int displayDays, List<String> hidden, List<ExamCountdown.Entry> allExams) {
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        float d = dm.density;
        int wpx = Math.max(180, Math.round(dpSize[0] * d));
        int hpx = Math.max(180, Math.round(dpSize[1] * d));
        int[] cap = WidgetLook.fitBitmapCap(wpx, hpx, dm.widthPixels, dm.heightPixels);
        int[] fit = WidgetLook.fitLongSide(cap[0], cap[1], maxLongSide);
        int W = fit[0], H = fit[1];
        float s = W / (float) Math.max(1, wpx);
        float px = d * s;

        Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);

        RectF full = new RectF(0, 0, W, H);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        if (!tr.transparent && tr.bgBitmap != null) {
            canvas.drawBitmap(tr.bgBitmap, null, full, null);
            tr.bgBitmap.recycle();
        }

        int ink = tr.ink;
        int sub = tr.sub;
        int accent = tr.accent;
        int lineColor = tr.line;
        boolean night = tr.night;
        boolean glass = tr.config.style == WidgetStyle.STYLE_GLASS;

        float padX = 10f * px;
        float padTop = 10f * px;
        float padBot = 8f * px;

        // 尚未开学且停留在当前视角时进入「距开学」状态；若用户手动点 › 翻看，第一次即进入第 01 周（#137）
        int week = nav.displayWeek;
        int offset = nav.clampedOffset;
        int daysUntilStart = (semesterStart != null && !semesterStart.isEmpty())
                ? WeekMath.daysUntilStart(semesterStart) : 0;
        if (nav.showOpening && daysUntilStart > 0) {
            TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            tp.setTypeface(Typeface.MONOSPACE);
            tp.setTextSize(10f * px);
            tp.setColor(sub);
            canvas.drawText("OPENING · 尚未开学", padX, padTop + 12f * px, tp);
            if (nav.canNext) {
                tp.setTextAlign(Paint.Align.RIGHT);
                tp.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
                tp.setTextSize(13f * px);
                canvas.drawText("›", W - padX - 4f * px, padTop + 12.5f * px, tp);
                tp.setTextAlign(Paint.Align.LEFT);
            }

            tp.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            tp.setTextSize(26f * px);
            tp.setColor(accent);
            canvas.drawText("距开学 " + daysUntilStart + " 天", padX, H * 0.44f, tp);

            tp.setTypeface(Typeface.MONOSPACE);
            tp.setTextSize(11.5f * px);
            tp.setColor(ink);
            canvas.drawText(semesterStart.replace('-', '.') + " · 周一开学", padX, H * 0.56f, tp);

            tp.setTypeface(Typeface.DEFAULT);
            tp.setTextSize(10.5f * px);
            tp.setColor(sub);
            String note = (tt == null || tt.courses.isEmpty())
                    ? "点击打开课表同步或添加课程"
                    : "点右上 › 预览第 01 周 · 点击打开课表";
            canvas.drawText(note, padX, H * 0.70f, tp);
            return out;
        }

        // 顶部周次导航栏：‹   第 XX 周 · 本周/回本周   ›（边界处自动置淡并禁用）
        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        tp.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        tp.setTextSize(13f * px);
        tp.setColor(nav.canPrev ? sub : G.alpha(sub, 65));
        canvas.drawText("‹", padX + 4f * px, padTop + 12.5f * px, tp);
        tp.setTextAlign(Paint.Align.RIGHT);
        tp.setColor(nav.canNext ? sub : G.alpha(sub, 65));
        canvas.drawText("›", W - padX - 4f * px, padTop + 12.5f * px, tp);

        int sections = Math.max(8, Math.min(12, sched.sectionCount()));
        int[] overflow = new int[1];
        List<TimetablePoster.Block> blocks = TimetablePoster.collectBlocks(
                tt, semesterStart, week, displayDays, sections, sched, hidden, overflow);

        boolean isCurrentWeek = (daysUntilStart <= 0 && week == baseWeek && offset == 0);
        String centerLabel = String.format(Locale.US, "第 %02d 周", Math.max(1, week))
                + (isCurrentWeek ? " · 本周" : (daysUntilStart > 0 ? " · 距开学" : " · 回本周"))
                + (overflow[0] > 0 ? " (+" + overflow[0] + ")" : "");
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTextSize(11.5f * px);
        tp.setColor(isCurrentWeek ? ink : accent);
        canvas.drawText(centerLabel, W / 2f, padTop + 12f * px, tp);

        float headTop = padTop + 19f * px;
        float dayHeadH = 15f * px;
        float bodyTop = headTop + dayHeadH;
        float bodyBot = H - padBot;

        float railW = 16f * px;
        float gridLeft = padX + railW;
        float gridRight = W - padX;
        float colW = (gridRight - gridLeft) / displayDays;
        float rowH = Math.max(8f, (bodyBot - bodyTop) / sections);

        // 星期头（仅本周高亮今天）
        int todayDow = WeekMath.todayDayOfWeek();
        tp.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < displayDays; i++) {
            boolean isToday = isCurrentWeek && (i + 1) == todayDow;
            tp.setTypeface(isToday ? Typeface.DEFAULT_BOLD : Typeface.MONOSPACE);
            tp.setTextSize(9.5f * px);
            tp.setColor(isToday ? accent : sub);
            canvas.drawText(DAYS[i], gridLeft + i * colW + colW / 2f, headTop + 11f * px, tp);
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

        // 检测冲突课程块（同天节次区间相交）
        boolean[] conflicted = new boolean[blocks.size()];
        for (int i = 0; i < blocks.size(); i++) {
            TimetablePoster.Block a = blocks.get(i);
            for (int j = i + 1; j < blocks.size(); j++) {
                TimetablePoster.Block b = blocks.get(j);
                if (a.day == b.day && a.start <= b.end && b.start <= a.end) {
                    conflicted[i] = true;
                    conflicted[j] = true;
                }
            }
        }

        // 绘制课程块（使用只读调色盘方法，避免后台线程修改全局静态数组污染主课表）
        TextPaint blockTp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        blockTp.setTypeface(Typeface.DEFAULT_BOLD);
        float nameSp = tr.compact
                ? (displayDays == 5 ? 7.8f : 6.8f)
                : (displayDays == 5 ? 8.6f : 7.4f);
        blockTp.setTextSize(Math.max(6.8f, nameSp) * px);
        TextPaint locTp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        locTp.setTextSize(Math.max(6.0f, (displayDays == 5 ? 7.0f : 6.0f)) * px);

        int alpha = tr.hasPhoto || tr.transparent ? 210 : 245;
        float rad = (glass ? 5.5f : 2.5f) * px;
        for (int idx = 0; idx < blocks.size(); idx++) {
            TimetablePoster.Block b = blocks.get(idx);
            int cIdx = Math.abs(b.course.colorIndex);
            int bgCol = G.alpha(TimetableView.paletteBg(cIdx, night), alpha);
            int fgCol = TimetableView.paletteFg(cIdx, night);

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

            // 课程冲突角标
            if (conflicted[idx]) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1f, 1.1f * px));
                paint.setColor(accent);
                canvas.drawRoundRect(r, rad, rad, paint);

                float bw = 10f * px, bh = 10f * px;
                RectF badgeR = new RectF(r.right - bw - 1f * px, r.top + 1f * px, r.right - 1f * px, r.top + bh + 1f * px);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(accent);
                canvas.drawRoundRect(badgeR, 2f * px, 2f * px, paint);

                TextPaint bt = new TextPaint(Paint.ANTI_ALIAS_FLAG);
                bt.setColor(0xFFFFFFFF);
                bt.setTextSize(6.5f * px);
                bt.setTypeface(Typeface.DEFAULT_BOLD);
                bt.setTextAlign(Paint.Align.CENTER);
                canvas.drawText("重", badgeR.centerX(), badgeR.bottom - 2f * px, bt);
            }

            int twPx = Math.max(8, Math.round(r.width() - 5f * px));
            String rawName = b.course.name == null ? "" : b.course.name;
            String name = b.tag.isEmpty() ? rawName : ("[" + b.tag + "]" + rawName);
            blockTp.setColor(fgCol);
            locTp.setColor(fgCol);
            locTp.setAlpha(205);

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
            String locText = tr.config.showRoom ? b.location : "";
            String subLoc = b.clippedSections > 0
                    ? (locText.isEmpty() ? ("↓ 后续" + b.clippedSections + "节")
                            : (locText + " ↓+" + b.clippedSections))
                    : locText;
            if (!subLoc.isEmpty() && remH >= locTp.getTextSize()) {
                canvas.translate(0f, nl.getHeight() + 1.5f * px);
                StaticLayout ll = StaticLayout.Builder.obtain(subLoc, 0, subLoc.length(), locTp, twPx)
                        .setMaxLines(2)
                        .setEllipsize(TextUtils.TruncateAt.END)
                        .setIncludePad(false)
                        .build();
                ll.draw(canvas);
            }
            canvas.restore();
        }

        // 考试图层叠加（开启考试显示且本周有考试）
        if (tr.config.showExams && allExams != null && !allExams.isEmpty() && Dates.valid(semesterStart)) {
            List<ExamCountdown.Entry> weekExams = new ArrayList<>();
            for (ExamCountdown.Entry ex : allExams) {
                if (ex == null || !ex.hasDate()) continue;
                int ew = Dates.weekOf(semesterStart, ex.date);
                int ed = Dates.dayOfWeek(ex.date);
                if (ew == week && ed >= 1 && ed <= displayDays) {
                    weekExams.add(ex);
                }
            }
            for (ExamCountdown.Entry ex : weekExams) {
                int day = Dates.dayOfWeek(ex.date);
                int sSec = 1, eSec = 2;
                if (ex.startMin >= 0) {
                    int enMin = ex.endMin > ex.startMin ? ex.endMin : Math.min(23 * 60 + 55, ex.startMin + 120);
                    float[] ep = com.ecut.campus.data.TimetableLayout.examGridPosition(ex.startMin, enMin, sched);
                    if (ep != null) {
                        sSec = Math.max(1, Math.min(sections, Math.round(ep[0]) + 1));
                        eSec = Math.max(sSec, Math.min(sections, Math.round(ep[1])));
                    } else {
                        sSec = nearestSection(sched, ex.startMin, sections);
                        eSec = ex.endMin > ex.startMin
                                ? Math.max(sSec, nearestSection(sched, ex.endMin - 1, sections))
                                : Math.min(sections, sSec + 1);
                    }
                }
                float left = gridLeft + (day - 1) * colW + 1.2f * px;
                float right = gridLeft + day * colW - 1.2f * px;
                float top = bodyTop + (sSec - 1) * rowH + 1.2f * px;
                float bottom = bodyTop + eSec * rowH - 1.2f * px;
                RectF r = new RectF(left, top, right, bottom);

                paint.setStyle(Paint.Style.FILL);
                paint.setColor(night ? 0xE63D221B : 0xF0FCECE7);
                canvas.drawRoundRect(r, rad, rad, paint);

                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1f, 1.2f * px));
                paint.setColor(accent);
                canvas.drawRoundRect(r, rad, rad, paint);

                int twPx = Math.max(8, Math.round(r.width() - 5f * px));
                String exTitle = "考·" + ex.name;
                blockTp.setColor(night ? 0xFFFF6A40 : 0xFFFF4A1C);
                // 考试卡副字始终与考试块自身底色（night）配对，避免亮/暗壁纸模式反色导致看不清
                locTp.setColor(night ? 0xFFECEAE4 : 0xFF111111);
                canvas.save();
                canvas.clipRect(r.left + 2f * px, r.top + 1.5f * px, r.right - 1.5f * px, r.bottom - 1.5f * px);
                canvas.translate(r.left + 3f * px, r.top + 2f * px);
                StaticLayout el = StaticLayout.Builder.obtain(exTitle, 0, exTitle.length(), blockTp, twPx)
                        .setMaxLines(2)
                        .setEllipsize(TextUtils.TruncateAt.END)
                        .setIncludePad(false)
                        .build();
                el.draw(canvas);
                float remH = r.height() - el.getHeight() - 4f * px;
                String exSub = ex.room;
                if (!tr.config.hideSeat && !ex.seat.isEmpty()) {
                    exSub = exSub.isEmpty() ? ("座" + ex.seat) : (exSub + "·座" + ex.seat);
                }
                if (!exSub.isEmpty() && remH >= locTp.getTextSize()) {
                    canvas.translate(0f, el.getHeight() + 1f * px);
                    StaticLayout ll = StaticLayout.Builder.obtain(exSub, 0, exSub.length(), locTp, twPx)
                            .setMaxLines(2)
                            .setEllipsize(TextUtils.TruncateAt.END)
                            .setIncludePad(false)
                            .build();
                    ll.draw(canvas);
                }
                canvas.restore();
            }
        }
        return out;
    }

    private static int nearestSection(ScheduleSettings sched, int minutes, int maxSec) {
        int best = 1;
        int bestDist = Integer.MAX_VALUE;
        for (int sec = 1; sec <= maxSec; sec++) {
            int st = sched.startMinutes(sec);
            int en = sched.endMinutes(sec);
            if (minutes >= st && minutes <= en) return sec;
            int dist = Math.min(Math.abs(minutes - st), Math.abs(minutes - en));
            if (dist < bestDist) {
                bestDist = dist;
                best = sec;
            }
        }
        return best;
    }
}
