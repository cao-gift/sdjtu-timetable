package com.ecut.campus;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.RemoteViews;

import com.ecut.campus.data.ExamCountdown;
import com.ecut.campus.data.WidgetExam;

import java.util.List;

/**
 * 2×2 / 4×2 桌面小组件「考试倒计时」（升级版）：
 * - 支持多场考试 ‹ / › 桌面切换、剩余场次指示、座位号隐私隐藏与考试结束状态；
 * - 接入统一 6 种外观风格与独立实例覆盖。
 */
public final class ExamCountdownWidget extends AppWidgetProvider {

    static final String ACTION_PREV_EXAM = "com.ecut.campus.EXAM_WIDGET_PREV";
    static final String ACTION_NEXT_EXAM = "com.ecut.campus.EXAM_WIDGET_NEXT";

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
        String act = intent == null ? null : intent.getAction();
        if (ACTION_PREV_EXAM.equals(act) || ACTION_NEXT_EXAM.equals(act)) {
            int wid = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
            if (wid == AppWidgetManager.INVALID_APPWIDGET_ID) return;
            int cur = WidgetPrefs.examIndex(c, wid);
            WidgetPrefs.setExamIndex(c, wid, ACTION_PREV_EXAM.equals(act) ? cur - 1 : cur + 1);
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            if (m != null) render(c, m, new int[]{wid});
        }
    }

    private static PendingIntent stepIntent(Context c, String action, int widgetId, int salt) {
        Intent i = new Intent(c, ExamCountdownWidget.class)
                .setAction(action)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        return PendingIntent.getBroadcast(c, salt + (widgetId & 0x3FF), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void render(Context c, AppWidgetManager m, int[] ids) {
        if (m == null || ids == null || ids.length == 0) return;
        long now = System.currentTimeMillis();
        org.json.JSONObject examSnap = SdjtuStudyStore.load(c, SdjtuAcademicPages.Feature.EXAMS);
        long examSyncedAt = examSnap == null ? 0L : examSnap.optLong("syncedAt", 0L);
        List<ExamCountdown.Entry> entries = ExamReminder.loadEntries(c);

        Intent openIntent = new Intent(c, MainActivity.class)
                .putExtra(MainActivity.EXTRA_ACTION, "open")
                .putExtra(MainActivity.EXTRA_VALUE, "exams")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent open = PendingIntent.getActivity(c, 78, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        for (int id : ids) {
            try {
                int[] dp = WidgetBg.sizeDp(m, id, 150, 150);
                WidgetTheme.Resolved tr = WidgetTheme.resolve(c, id, dp, 480, null);
                int idx = WidgetPrefs.examIndex(c, id);
                WidgetExam.Snapshot snap = WidgetExam.build(entries, now, examSyncedAt, idx, tr.config.hideSeat);

                RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_exam_countdown);
                WidgetTheme.applyBackground(v, R.id.we_bg, tr);
                v.setTextColor(R.id.we_badge, snap.urgent ? tr.accent : tr.sub);
                v.setTextColor(R.id.we_readout, snap.urgent ? tr.accent : tr.ink);
                v.setTextColor(R.id.we_title, tr.ink);
                v.setTextColor(R.id.we_detail, tr.sub);
                v.setTextColor(R.id.we_secondary, tr.sub);
                v.setTextColor(R.id.we_prev, tr.sub);
                v.setTextColor(R.id.we_next, tr.sub);

                v.setTextViewText(R.id.we_badge, snap.badge);
                v.setTextViewText(R.id.we_readout, snap.readout);
                v.setTextViewText(R.id.we_title, snap.title);
                v.setTextViewText(R.id.we_detail, snap.detail);

                boolean multi = snap.totalUpcoming >= 2;
                v.setViewVisibility(R.id.we_prev, multi ? View.VISIBLE : View.GONE);
                v.setViewVisibility(R.id.we_next, multi ? View.VISIBLE : View.GONE);
                if (multi) {
                    v.setOnClickPendingIntent(R.id.we_prev, stepIntent(c, ACTION_PREV_EXAM, id, 7400));
                    v.setOnClickPendingIntent(R.id.we_next, stepIntent(c, ACTION_NEXT_EXAM, id, 7500));
                }

                boolean showSecondary = !snap.secondary.isEmpty() && dp[0] >= 180;
                if (showSecondary) {
                    v.setViewVisibility(R.id.we_secondary, View.VISIBLE);
                    v.setTextViewText(R.id.we_secondary, snap.secondary);
                } else {
                    v.setViewVisibility(R.id.we_secondary, View.GONE);
                }

                v.setOnClickPendingIntent(android.R.id.background, open);
                v.setOnClickPendingIntent(R.id.we_content, open);
                v.setOnClickPendingIntent(R.id.we_bg, open);
                m.updateAppWidget(id, v);
            } catch (Throwable ignored) {
            }
        }
    }
}
