package com.ecut.campus;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;

import com.ecut.campus.data.WidgetProgress;

/**
 * 4×1 桌面小组件「今日进度条」（升级版）：
 * 显示已完成课程数量、剩余门数、今日最后下课时间与当前/下一节课状态，接入统一 6 种外观风格。
 */
public final class DayProgressWidget extends AppWidgetProvider {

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

    static void render(Context c, AppWidgetManager m, int[] ids) {
        if (m == null || ids == null || ids.length == 0) return;
        long now = System.currentTimeMillis();
        WidgetProgress.Snapshot snap = CountdownWidget.buildSnapshot(c, now);
        PendingIntent open = ClassWidget.openTimetable(c, 76, false);

        for (int id : ids) {
            try {
                int[] dp = WidgetBg.sizeDp(m, id, 310, 72);
                WidgetTheme.Resolved tr = WidgetTheme.resolve(c, id, dp, 480, null);
                RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_day_progress);
                WidgetTheme.applyBackground(v, R.id.wp_bg, tr);
                v.setTextColor(R.id.wp_title, tr.ink);
                v.setTextColor(R.id.wp_detail, tr.sub);
                v.setTextColor(R.id.wp_ratio, snap.mode == WidgetProgress.MODE_LIVE ? tr.accent : tr.sub);
                v.setTextColor(R.id.wp_chrono, tr.accent);

                String prefix = snap.mode == WidgetProgress.MODE_LIVE ? "正在上 · "
                        : (snap.mode == WidgetProgress.MODE_NEXT ? "下一节 · " : "");
                v.setTextViewText(R.id.wp_title, prefix + snap.title);

                String ratio;
                if (snap.mode == WidgetProgress.MODE_SEMESTER) {
                    ratio = snap.primaryReadout;
                } else if (snap.totalCount > 0) {
                    ratio = snap.remainingCount > 0
                            ? ("已完 " + snap.completedCount + "/" + snap.totalCount + " · 剩" + snap.remainingCount)
                            : ("已完 " + snap.totalCount + "/" + snap.totalCount);
                } else {
                    ratio = "今日无课";
                }
                v.setTextViewText(R.id.wp_ratio, ratio);
                v.setProgressBar(R.id.wp_bar, 100, snap.dayPercent, false);
                WidgetTheme.tintProgressBar(v, R.id.wp_bar, tr);

                String detail = snap.detail;
                if (!snap.dayEndTime.isEmpty() && snap.totalCount > 0) {
                    detail = detail.isEmpty()
                            ? (snap.dayEndTime + " 结束")
                            : (detail + " · " + snap.dayEndTime + " 结束");
                }
                v.setTextViewText(R.id.wp_detail, detail);

                boolean showChrono = false;
                if (snap.countdownMin >= 0) {
                    long targetMs = ClassPlans.at(ClassPlans.midnight(now), snap.countdownMin);
                    long remMs = targetMs - now;
                    if (remMs > 0 && remMs <= 3 * 3600_000L) {
                        long base = SystemClock.elapsedRealtime() + remMs;
                        String fmt = snap.mode == WidgetProgress.MODE_LIVE ? "剩 %s" : "%s 后";
                        v.setChronometer(R.id.wp_chrono, base, fmt, true);
                        v.setChronometerCountDown(R.id.wp_chrono, true);
                        v.setViewVisibility(R.id.wp_chrono, View.VISIBLE);
                        showChrono = true;
                    }
                }
                if (!showChrono) {
                    v.setViewVisibility(R.id.wp_chrono, View.GONE);
                }

                v.setOnClickPendingIntent(android.R.id.background, open);
                v.setOnClickPendingIntent(R.id.wp_content, open);
                v.setOnClickPendingIntent(R.id.wp_bg, open);
                m.updateAppWidget(id, v);
            } catch (Throwable ignored) {
            }
        }
    }
}
