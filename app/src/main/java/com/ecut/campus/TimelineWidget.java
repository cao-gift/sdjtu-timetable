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

import com.ecut.campus.data.Dates;
import com.ecut.campus.data.DayPlan;
import com.ecut.campus.data.WidgetDay;
import com.ecut.campus.data.WidgetStyle;
import com.ecut.campus.data.WidgetTimeline;

import java.util.List;

/**
 * #09 桌面小组件「课程时间轴」（4×4）：
 * 过去课程淡化、当前课程朱砂高亮+进度条、自动展示午休与课间空闲、考试采用独立标识。
 */
public final class TimelineWidget extends AppWidgetProvider {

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

    static WidgetTimeline.Card buildCard(Context c, WidgetStyle.Config cfg, long now) {
        String ymd = ClassPlans.ymd(now);
        int nowMin = ClassPlans.nowMinutes(now);
        ClassPlans.Ctx x = ClassPlans.load(c);
        int week = Dates.valid(x.start) ? Dates.weekOf(x.start, ymd) : 0;
        int semState = ClassWidget.state(x, week);
        List<DayPlan.Item> today = semState == WidgetDay.OK ? ClassPlans.day(x, ymd) : null;
        return WidgetTimeline.build(semState, ymd, week, today, ExamReminder.loadEntries(c), nowMin, cfg);
    }

    static void render(Context c, AppWidgetManager m, int[] ids) {
        if (m == null || ids == null || ids.length == 0) return;
        long now = System.currentTimeMillis();
        PendingIntent openPi = ClassWidget.openTimetable(c, 92, false);
        PendingIntent tplPi = ClassWidget.openTimetable(c, 93, true);

        for (int id : ids) {
            try {
                int[] dp = WidgetBg.sizeDp(m, id, 310, 310);
                WidgetTheme.Resolved tr = WidgetTheme.resolve(c, id, dp, 960, null);
                WidgetTimeline.Card card = buildCard(c, tr.config, now);

                RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_timeline);
                WidgetTheme.applyBackground(v, R.id.wtl_bg, tr);
                v.setTextViewText(R.id.wtl_header_left, card.headerLeft);
                v.setTextViewText(R.id.wtl_header_right, card.headerRight);
                v.setTextColor(R.id.wtl_header_left, tr.ink);
                v.setTextColor(R.id.wtl_header_right, tr.sub);
                v.setTextColor(R.id.wtl_empty, tr.sub);

                boolean empty = card.nodes.isEmpty();
                v.setViewVisibility(R.id.wtl_list, empty ? View.GONE : View.VISIBLE);
                v.setViewVisibility(R.id.wtl_empty, empty ? View.VISIBLE : View.GONE);
                v.setTextViewText(R.id.wtl_empty, card.emptyNote);

                if (Build.VERSION.SDK_INT >= 31) {
                    RemoteViews.RemoteCollectionItems.Builder b = new RemoteViews.RemoteCollectionItems.Builder()
                            .setHasStableIds(false).setViewTypeCount(1);
                    for (int i = 0; i < card.nodes.size(); i++) {
                        b.addItem(i, TimelineWidgetService.item(c, card.nodes.get(i), tr.ink, tr.sub, tr.accent));
                    }
                    v.setRemoteAdapter(R.id.wtl_list, b.build());
                } else {
                    Intent svc = new Intent(c, TimelineWidgetService.class)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                            .setData(Uri.parse("tangli-widget://timeline/" + id
                                    + "?ink=" + tr.ink + "&sub=" + tr.sub + "&acc=" + tr.accent
                                    + "&v=" + WidgetPrefs.version(c)));
                    v.setRemoteAdapter(R.id.wtl_list, svc);
                }
                v.setPendingIntentTemplate(R.id.wtl_list, tplPi);

                v.setOnClickPendingIntent(android.R.id.background, openPi);
                v.setOnClickPendingIntent(R.id.wtl_content, openPi);
                v.setOnClickPendingIntent(R.id.wtl_bg, openPi);
                m.updateAppWidget(id, v);
            } catch (Throwable ignored) {
            }
        }
        try {
            m.notifyAppWidgetViewDataChanged(ids, R.id.wtl_list);
        } catch (Throwable ignored) {
        }
    }
}
