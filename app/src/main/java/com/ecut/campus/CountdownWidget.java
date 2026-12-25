package com.ecut.campus;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;

import com.ecut.campus.data.Dates;
import com.ecut.campus.data.DayPlan;
import com.ecut.campus.data.WidgetProgress;

import java.util.List;

/**
 * 2×2 桌面小组件「下一节课倒计时」（升级版）：
 * - 上课时显示下课倒计时 + 课堂进度条 + 下节换楼提示；
 * - 课前显示上课倒计时 + 建议出发时间 + 跨教学楼提示；
 * - 接入统一 6 种外观风格与独立实例覆盖。
 */
public final class CountdownWidget extends AppWidgetProvider {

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

    static WidgetProgress.Snapshot buildSnapshot(Context c, long now) {
        String ymd = ClassPlans.ymd(now);
        int nowMin = ClassPlans.nowMinutes(now);
        ClassPlans.Ctx x = ClassPlans.load(c);
        int week = Dates.valid(x.start) ? Dates.weekOf(x.start, ymd) : 0;
        int semState = ClassWidget.state(x, week);
        List<DayPlan.Item> today = semState == com.ecut.campus.data.WidgetDay.OK ? ClassPlans.day(x, ymd) : null;
        List<DayPlan.Item> tomorrow = semState == com.ecut.campus.data.WidgetDay.OK
                ? ClassPlans.day(x, Dates.addDays(ymd, 1)) : null;
        String examHint = ExamReminder.upcomingBanner(c, now);
        String todoHint = TodoReminder.upcomingWidgetHint(c, now);
        com.ecut.campus.data.Holidays.BreakInfo holidayBreak =
                semState == com.ecut.campus.data.WidgetDay.OK
                        ? com.ecut.campus.data.Holidays.activeBreak(x.t, ymd) : null;
        return WidgetProgress.buildEnhanced(today, tomorrow, nowMin, examHint, todoHint,
                semState, ymd, x.start, holidayBreak, Prefs.classRemindLead(c));
    }

    static void render(Context c, AppWidgetManager m, int[] ids) {
        if (m == null || ids == null || ids.length == 0) return;
        long now = System.currentTimeMillis();
        WidgetProgress.Snapshot snap = buildSnapshot(c, now);
        PendingIntent open = ClassWidget.openTimetable(c, 75, false);

        for (int id : ids) {
            try {
                int[] dp = WidgetBg.sizeDp(m, id, 150, 150);
                WidgetTheme.Resolved tr = WidgetTheme.resolve(c, id, dp, 480, null);
                RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_countdown);
                WidgetTheme.applyBackground(v, R.id.wc_bg, tr);
                v.setTextColor(R.id.wc_title, tr.ink);
                v.setTextColor(R.id.wc_detail, tr.sub);
                boolean urgent = snap.mode == WidgetProgress.MODE_LIVE
                        || !snap.departHint.isEmpty() && snap.departHint.contains("该出发");
                v.setTextColor(R.id.wc_badge, urgent ? tr.accent : tr.sub);
                v.setTextColor(R.id.wc_readout, urgent ? tr.accent : tr.ink);
                v.setTextColor(R.id.wc_chrono, urgent ? tr.accent : tr.ink);
                String badge = snap.badge;
                if (!snap.roomChangeHint.isEmpty() && snap.mode == WidgetProgress.MODE_NEXT) {
                    badge = "NEXT · " + snap.roomChangeHint;
                }
                v.setTextViewText(R.id.wc_badge, badge);
                v.setTextViewText(R.id.wc_title, snap.title);
                v.setTextViewText(R.id.wc_detail, snap.detail);

                boolean useChrono = false;
                if (snap.countdownMin >= 0) {
                    long targetMs = ClassPlans.at(ClassPlans.midnight(now), snap.countdownMin);
                    long remMs = targetMs - now;
                    if (remMs > 0 && remMs <= 3 * 3600_000L) {
                        long base = SystemClock.elapsedRealtime() + remMs;
                        v.setChronometer(R.id.wc_chrono, base, "%s", true);
                        v.setChronometerCountDown(R.id.wc_chrono, true);
                        v.setViewVisibility(R.id.wc_chrono, View.VISIBLE);
                        v.setViewVisibility(R.id.wc_readout, View.GONE);
                        useChrono = true;
                    }
                }
                if (!useChrono) {
                    v.setViewVisibility(R.id.wc_chrono, View.GONE);
                    v.setViewVisibility(R.id.wc_readout, View.VISIBLE);
                    v.setTextViewText(R.id.wc_readout, snap.primaryReadout);
                }

                if (snap.livePercent >= 0) {
                    v.setViewVisibility(R.id.wc_progress, View.VISIBLE);
                    v.setProgressBar(R.id.wc_progress, 100, snap.livePercent, false);
                    WidgetTheme.tintProgressBar(v, R.id.wc_progress, tr);
                } else {
                    v.setViewVisibility(R.id.wc_progress, View.GONE);
                }

                v.setOnClickPendingIntent(android.R.id.background, open);
                v.setOnClickPendingIntent(R.id.wc_content, open);
                v.setOnClickPendingIntent(R.id.wc_bg, open);
                m.updateAppWidget(id, v);
            } catch (Throwable ignored) {
            }
        }
    }
}
