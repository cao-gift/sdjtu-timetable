package com.ecut.campus;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.RemoteViews;

import com.ecut.campus.data.Dates;
import com.ecut.campus.data.DayPlan;
import com.ecut.campus.data.WidgetDay;
import com.ecut.campus.data.WidgetStyle;
import com.ecut.campus.data.WidgetWeatherTravel;

import java.util.List;

/**
 * #16 桌面小组件「校园天气与出行」（4×2）：
 * 复用现有 RainWeather 校区天气预报模块，结合下节课起止时间提示课前/下课带伞、换教学楼与跨校区出行。
 */
public final class WeatherTravelWidget extends AppWidgetProvider {

    static final String ACTION_REFRESH = "com.ecut.campus.WEATHER_TRAVEL_REFRESH";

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
        if (intent != null && ACTION_REFRESH.equals(intent.getAction())) {
            Context app = c.getApplicationContext();
            if (!Prefs.rainHint(app)) Prefs.setRainHint(app, true);
            GaugeNotice.show(app, "正在更新校区天气…");
            RainWeather.refreshIfNeeded(app, true,
                    () -> {
                        ClassWidget.updateAll(app);
                        GaugeNotice.show(app, "校区天气已更新");
                    },
                    () -> GaugeNotice.show(app, "暂时无法更新天气，请稍后再试"));
        }
    }

    static WidgetWeatherTravel.Snapshot buildSnapshot(Context c, long now) {
        return buildSnapshot(c, WidgetPrefs.loadGlobal(c), now);
    }

    static WidgetWeatherTravel.Snapshot buildSnapshot(Context c, WidgetStyle.Config cfg, long now) {
        String ymd = ClassPlans.ymd(now);
        int nowMin = ClassPlans.nowMinutes(now);
        ClassPlans.Ctx x = ClassPlans.load(c);
        int week = Dates.valid(x.start) ? Dates.weekOf(x.start, ymd) : 0;
        int semState = ClassWidget.state(x, week);
        List<DayPlan.Item> today = semState == WidgetDay.OK ? ClassPlans.day(x, ymd) : null;
        List<DayPlan.Item> tomorrow = semState == WidgetDay.OK
                ? ClassPlans.day(x, Dates.addDays(ymd, 1)) : null;
        return WidgetWeatherTravel.build(
                RainWeather.currentCampus(c),
                RainWeather.current(c),
                semState, ymd, today, tomorrow, nowMin, now, Prefs.classRemindLead(c), cfg);
    }

    static void render(Context c, AppWidgetManager m, int[] ids) {
        if (m == null || ids == null || ids.length == 0) return;
        long now = System.currentTimeMillis();
        PendingIntent openPi = ClassWidget.openTimetable(c, 94, false);
        PendingIntent refreshPi = PendingIntent.getBroadcast(c, 95,
                new Intent(c, WeatherTravelWidget.class).setAction(ACTION_REFRESH),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        for (int id : ids) {
            try {
                int[] dp = WidgetBg.sizeDp(m, id, 280, 150);
                WidgetTheme.Resolved tr = WidgetTheme.resolve(c, id, dp, 720, null);
                WidgetWeatherTravel.Snapshot snap = buildSnapshot(c, tr.config, now);

                RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_weather_travel);
                WidgetTheme.applyBackground(v, R.id.wwt_bg, tr);

                v.setTextViewText(R.id.wwt_campus, snap.campusName);
                v.setTextViewText(R.id.wwt_temp, snap.weatherReadout);
                v.setTextViewText(R.id.wwt_headline, snap.headline);
                v.setTextViewText(R.id.wwt_course, snap.courseLine);
                v.setTextViewText(R.id.wwt_advisory, snap.advisory);

                v.setTextColor(R.id.wwt_campus, tr.sub);
                v.setTextColor(R.id.wwt_temp, snap.needsUmbrella ? tr.accent : tr.ink);
                v.setTextColor(R.id.wwt_refresh, tr.sub);
                v.setTextColor(R.id.wwt_headline, tr.ink);
                v.setTextColor(R.id.wwt_chrono, snap.urgent ? tr.accent : tr.ink);
                v.setTextColor(R.id.wwt_course, tr.sub);
                v.setTextColor(R.id.wwt_advisory, snap.urgent ? tr.accent : tr.sub);

                boolean showChrono = false;
                String displayHeadline = snap.headline;
                if (snap.countdownMin >= 0) {
                    long targetMs = ClassPlans.at(ClassPlans.midnight(now), snap.countdownMin);
                    long remMs = targetMs - now;
                    if (remMs > 0 && remMs <= 3L * 3600_000L) {
                        long base = android.os.SystemClock.elapsedRealtime() + remMs;
                        String fmt = snap.headline.startsWith("正在上课") ? "剩 %s" : "%s 后";
                        v.setChronometer(R.id.wwt_chrono, base, fmt, true);
                        v.setChronometerCountDown(R.id.wwt_chrono, true);
                        v.setViewVisibility(R.id.wwt_chrono, android.view.View.VISIBLE);
                        // 有动态走秒倒计时时去掉标题末尾的静态「（xx后）」，避免双倒计时随分钟流逝互相矛盾并挤占标题宽度
                        int paren = displayHeadline.indexOf('（');
                        if (paren > 0 && displayHeadline.endsWith("后）")) {
                            displayHeadline = displayHeadline.substring(0, paren).trim();
                        }
                        showChrono = true;
                    }
                }
                v.setTextViewText(R.id.wwt_headline, displayHeadline);
                if (!showChrono) {
                    v.setChronometer(R.id.wwt_chrono, android.os.SystemClock.elapsedRealtime(), null, false);
                    v.setViewVisibility(R.id.wwt_chrono, android.view.View.GONE);
                }

                v.setOnClickPendingIntent(R.id.wwt_refresh, refreshPi);
                v.setOnClickPendingIntent(android.R.id.background, openPi);
                v.setOnClickPendingIntent(R.id.wwt_content, openPi);
                v.setOnClickPendingIntent(R.id.wwt_bg, openPi);
                m.updateAppWidget(id, v);
            } catch (Throwable ignored) {
            }
        }
    }
}
