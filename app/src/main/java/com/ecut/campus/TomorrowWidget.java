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
import com.ecut.campus.data.ExamCountdown;
import com.ecut.campus.data.WidgetDay;
import com.ecut.campus.data.WidgetStyle;
import com.ecut.campus.data.WidgetTomorrow;

import java.util.List;

/**
 * #04 桌面小组件「明日课表」（4×2，可拉高）：
 * - 睡前确认明天是否早八、有哪些课与考试、是否需要跨教学楼以及起止时间；
 * - 接入统一 6 种外观风格与独立实例配置。
 */
public final class TomorrowWidget extends AppWidgetProvider {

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

    static WidgetTomorrow.Card buildCard(Context c, WidgetStyle.Config cfg, int cap, long now) {
        String todayYmd = ClassPlans.ymd(now);
        String tomorrowYmd = Dates.addDays(todayYmd, 1);
        ClassPlans.Ctx x = ClassPlans.load(c);
        int tomorrowWeek = Dates.valid(x.start) ? Dates.weekOf(x.start, tomorrowYmd) : 0;
        int semState = ClassWidget.state(x, tomorrowWeek);
        List<DayPlan.Item> tomorrowCourses = semState == WidgetDay.OK ? ClassPlans.day(x, tomorrowYmd) : null;
        List<ExamCountdown.Entry> exams = ExamReminder.loadEntries(c);
        String todoHint = TodoReminder.upcomingWidgetHint(c, now);
        return WidgetTomorrow.build(semState, tomorrowYmd, tomorrowWeek, tomorrowCourses, exams, todoHint, cap, cfg);
    }

    private static int capacity(Context c, int[] dp, boolean compact) {
        float fs = Math.max(0.85f, c.getResources().getConfiguration().fontScale);
        float rowH = (compact ? 38f : 44f) * fs;
        float avail = Math.max(44f, dp[1] - 62f);
        return Math.max(1, Math.min(8, (int) (avail / rowH)));
    }

    static void render(Context c, AppWidgetManager m, int[] ids) {
        if (m == null || ids == null || ids.length == 0) return;
        long now = System.currentTimeMillis();
        PendingIntent open = ClassWidget.openTimetable(c, 85, false);
        PendingIntent openTpl = ClassWidget.openTimetable(c, 86, true);

        for (int id : ids) {
            try {
                int[] dp = WidgetBg.sizeDp(m, id, 280, 165);
                WidgetTheme.Resolved tr = WidgetTheme.resolve(c, id, dp, 720, WidgetBg.CHIPS_WIDE);
                int cap = capacity(c, dp, tr.compact);
                WidgetTomorrow.Card card = buildCard(c, tr.config, cap, now);

                RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_tomorrow);
                WidgetTheme.applyBackground(v, R.id.wm_bg, tr);

                v.setTextViewText(R.id.wm_header_left, card.headerLeft);
                v.setTextViewText(R.id.wm_header_right, card.headerRight);
                v.setTextViewText(R.id.wm_alert, card.alertTag);
                v.setViewVisibility(R.id.wm_alert, card.alertTag.isEmpty() ? View.GONE : View.VISIBLE);
                v.setTextViewText(R.id.wm_footer, card.footer);
                v.setViewVisibility(R.id.wm_footer, card.footer.isEmpty() ? View.GONE : View.VISIBLE);

                v.setTextColor(R.id.wm_header_left, tr.ink);
                v.setTextColor(R.id.wm_header_right, tr.sub);
                v.setTextColor(R.id.wm_alert, card.alertUrgent ? tr.accent : tr.sub);
                v.setTextColor(R.id.wm_empty, tr.sub);
                v.setTextColor(R.id.wm_footer, tr.sub);

                boolean empty = card.rows.isEmpty();
                v.setViewVisibility(R.id.wm_list, empty ? View.GONE : View.VISIBLE);
                v.setViewVisibility(R.id.wm_empty, empty ? View.VISIBLE : View.GONE);
                v.setTextViewText(R.id.wm_empty, card.emptyNote);

                if (Build.VERSION.SDK_INT >= 31) {
                    RemoteViews.RemoteCollectionItems.Builder b = new RemoteViews.RemoteCollectionItems.Builder()
                            .setHasStableIds(false).setViewTypeCount(1);
                    for (int i = 0; i < card.rows.size(); i++) {
                        b.addItem(i, TomorrowWidgetService.item(c, card.rows.get(i), tr.itemTheme, tr.chipAlpha));
                    }
                    v.setRemoteAdapter(R.id.wm_list, b.build());
                } else {
                    Intent svc = new Intent(c, TomorrowWidgetService.class)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                            .setData(Uri.parse("tangli-widget://tomorrow/" + id
                                    + "?cap=" + cap + "&theme=" + tr.itemTheme + "&ca=" + tr.chipAlpha
                                    + "&v=" + WidgetPrefs.version(c)));
                    v.setRemoteAdapter(R.id.wm_list, svc);
                }
                v.setPendingIntentTemplate(R.id.wm_list, openTpl);

                v.setOnClickPendingIntent(android.R.id.background, open);
                v.setOnClickPendingIntent(R.id.wm_content, open);
                v.setOnClickPendingIntent(R.id.wm_bg, open);
                m.updateAppWidget(id, v);
            } catch (Throwable ignored) {
            }
        }
        try {
            m.notifyAppWidgetViewDataChanged(ids, R.id.wm_list);
        } catch (Throwable ignored) {
        }
    }
}
