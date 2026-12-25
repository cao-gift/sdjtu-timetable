package com.ecut.campus;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.RemoteViews;

import com.ecut.campus.data.WidgetExamList;
import com.ecut.campus.data.WidgetStyle;

/**
 * #05 桌面小组件「近期考试安排」（4×2 / 4×3）：
 * 列表展示未来 3–5 场考试的日期、时间、地点、座位号（支持隐私隐藏）与倒计时，考试当天朱砂高亮。
 */
public final class ExamListWidget extends AppWidgetProvider {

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

    static WidgetExamList.Card buildCard(Context c, WidgetStyle.Config cfg, int cap, long now) {
        org.json.JSONObject snap = SdjtuStudyStore.load(c, SdjtuAcademicPages.Feature.EXAMS);
        long syncedAt = snap == null ? 0L : snap.optLong("syncedAt", 0L);
        return WidgetExamList.build(ExamReminder.loadEntries(c), now, syncedAt, cap, cfg.hideSeat);
    }

    private static int capacity(Context c, int[] dp, boolean compact) {
        float fs = Math.max(0.85f, c.getResources().getConfiguration().fontScale);
        float rowH = (compact ? 36f : 42f) * fs;
        return Math.max(3, Math.min(6, (int) (Math.max(100f, dp[1] - 42f) / rowH)));
    }

    static void render(Context c, AppWidgetManager m, int[] ids) {
        if (m == null || ids == null || ids.length == 0) return;
        long now = System.currentTimeMillis();

        Intent openIntent = new Intent(c, SdjtuExamActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(c, 89, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        int tplFlags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
        PendingIntent tplPi = PendingIntent.getActivity(c, 90, openIntent, tplFlags);

        for (int id : ids) {
            try {
                int[] dp = WidgetBg.sizeDp(m, id, 280, 175);
                WidgetTheme.Resolved tr = WidgetTheme.resolve(c, id, dp, 720, null);
                int cap = capacity(c, dp, tr.compact);
                WidgetExamList.Card card = buildCard(c, tr.config, cap, now);

                RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_exam_list);
                WidgetTheme.applyBackground(v, R.id.wel_bg, tr);
                v.setTextViewText(R.id.wel_title, card.headerLeft);
                v.setTextViewText(R.id.wel_count, card.headerRight);
                v.setTextColor(R.id.wel_title, tr.ink);
                v.setTextColor(R.id.wel_count, card.remainingCount > 0 ? tr.accent : tr.sub);
                v.setTextColor(R.id.wel_empty, tr.sub);

                boolean empty = card.rows.isEmpty();
                v.setViewVisibility(R.id.wel_list, empty ? View.GONE : View.VISIBLE);
                v.setViewVisibility(R.id.wel_empty, empty ? View.VISIBLE : View.GONE);
                v.setTextViewText(R.id.wel_empty, card.emptyNote);

                if (Build.VERSION.SDK_INT >= 31) {
                    RemoteViews.RemoteCollectionItems.Builder b = new RemoteViews.RemoteCollectionItems.Builder()
                            .setHasStableIds(false).setViewTypeCount(1);
                    for (int i = 0; i < card.rows.size(); i++) {
                        b.addItem(i, ExamListWidgetService.item(c, card.rows.get(i), tr.ink, tr.sub, tr.accent));
                    }
                    v.setRemoteAdapter(R.id.wel_list, b.build());
                } else {
                    Intent svc = new Intent(c, ExamListWidgetService.class)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                            .setData(Uri.parse("tangli-widget://exams/" + id
                                    + "?cap=" + cap + "&ink=" + tr.ink + "&sub=" + tr.sub
                                    + "&acc=" + tr.accent + "&v=" + WidgetPrefs.version(c)));
                    v.setRemoteAdapter(R.id.wel_list, svc);
                }
                v.setPendingIntentTemplate(R.id.wel_list, tplPi);

                v.setOnClickPendingIntent(android.R.id.background, openPi);
                v.setOnClickPendingIntent(R.id.wel_content, openPi);
                v.setOnClickPendingIntent(R.id.wel_bg, openPi);
                m.updateAppWidget(id, v);
            } catch (Throwable ignored) {
            }
        }
        try {
            m.notifyAppWidgetViewDataChanged(ids, R.id.wel_list);
        } catch (Throwable ignored) {
        }
    }
}
