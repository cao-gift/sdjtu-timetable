package com.ecut.campus;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;

import com.ecut.campus.data.CourseTodo;
import com.ecut.campus.data.Dates;
import com.ecut.campus.data.DayPlan;
import com.ecut.campus.data.ExamCountdown;
import com.ecut.campus.data.Holidays;
import com.ecut.campus.data.WidgetDay;
import com.ecut.campus.data.WidgetSmartCard;
import com.ecut.campus.data.WidgetStyle;

import java.util.List;

/**
 * #01 旗舰桌面小组件「智能校园信息卡」（4×2）：
 * 按考试、上课、课间、长时间空闲、今日课毕（明日首节 + 作业）、放假自动切换内容，
 * 接入统一 6 种外观风格、独立实例配置与系统 Chronometer 低功耗倒计时。
 */
public final class SmartCampusWidget extends AppWidgetProvider {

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

    static WidgetSmartCard.Snapshot buildSnapshot(Context c, WidgetStyle.Config cfg, long now) {
        String ymd = ClassPlans.ymd(now);
        int nowMin = ClassPlans.nowMinutes(now);
        ClassPlans.Ctx x = ClassPlans.load(c);
        int week = Dates.valid(x.start) ? Dates.weekOf(x.start, ymd) : 0;
        int semState = ClassWidget.state(x, week);
        List<DayPlan.Item> today = semState == WidgetDay.OK ? ClassPlans.day(x, ymd) : null;
        List<DayPlan.Item> tomorrow = semState == WidgetDay.OK
                ? ClassPlans.day(x, Dates.addDays(ymd, 1)) : null;
        List<ExamCountdown.Entry> exams = ExamReminder.loadEntries(c);
        CourseTodo todos = CourseTodoStore.load(c);
        Holidays.BreakInfo holidayBreak = semState == WidgetDay.OK
                ? Holidays.activeBreak(x.t, ymd) : null;
        return WidgetSmartCard.build(semState, ymd, week, x.start, today, tomorrow, exams, todos,
                holidayBreak, now, nowMin, Prefs.classRemindLead(c), cfg);
    }

    private static PendingIntent targetIntent(Context c, String target, int req) {
        if (WidgetSmartCard.TARGET_TODOS.equals(target)) {
            Intent i = CourseTodoActivity.intent(c, "")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            return PendingIntent.getActivity(c, req, i,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        }
        String actionVal = WidgetSmartCard.TARGET_EXAMS.equals(target) ? "exams"
                : (WidgetSmartCard.TARGET_ROOMS.equals(target) ? "rooms" : "timetable");
        Intent i = new Intent(c, MainActivity.class)
                .putExtra(MainActivity.EXTRA_ACTION, "open")
                .putExtra(MainActivity.EXTRA_VALUE, actionVal)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(c, req, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void render(Context c, AppWidgetManager m, int[] ids) {
        if (m == null || ids == null || ids.length == 0) return;
        long now = System.currentTimeMillis();
        long midnight = ClassPlans.midnight(now);

        for (int id : ids) {
            try {
                int[] dp = WidgetBg.sizeDp(m, id, 280, 155);
                WidgetTheme.Resolved tr = WidgetTheme.resolve(c, id, dp, 720, null);
                WidgetSmartCard.Snapshot snap = buildSnapshot(c, tr.config, now);

                RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_smart_campus);
                WidgetTheme.applyBackground(v, R.id.ws_bg, tr);

                v.setTextViewText(R.id.ws_header_left, snap.headerLeft);
                v.setTextViewText(R.id.ws_header_right, snap.headerRight);
                v.setTextViewText(R.id.ws_status, snap.statusBadge);
                v.setTextViewText(R.id.ws_title, snap.mainTitle);
                v.setTextViewText(R.id.ws_sub, snap.mainSub);
                v.setTextViewText(R.id.ws_footer, snap.footer);

                v.setTextColor(R.id.ws_header_left, tr.sub);
                v.setTextColor(R.id.ws_header_right, snap.urgent ? tr.accent : tr.sub);
                v.setTextColor(R.id.ws_status, snap.urgent ? tr.accent : tr.sub);
                v.setTextColor(R.id.ws_title, tr.ink);
                v.setTextColor(R.id.ws_sub, tr.sub);
                v.setTextColor(R.id.ws_readout, snap.urgent ? tr.accent : tr.ink);
                v.setTextColor(R.id.ws_chrono, snap.urgent ? tr.accent : tr.ink);
                v.setTextColor(R.id.ws_footer, tr.sub);

                // Chronometer 走秒（考试或上课 3 小时内）
                long targetMs = snap.countdownTargetMs;
                if (targetMs <= 0L && snap.countdownMin >= 0) {
                    targetMs = ClassPlans.at(midnight, snap.countdownMin);
                }
                boolean useChrono = false;
                if (targetMs > now && (targetMs - now) <= 3L * 3600_000L) {
                    long base = SystemClock.elapsedRealtime() + (targetMs - now);
                    v.setChronometer(R.id.ws_chrono, base, snap.countdownFormat, true);
                    v.setChronometerCountDown(R.id.ws_chrono, true);
                    v.setViewVisibility(R.id.ws_chrono, View.VISIBLE);
                    v.setViewVisibility(R.id.ws_readout, View.GONE);
                    useChrono = true;
                }
                if (!useChrono) {
                    v.setViewVisibility(R.id.ws_chrono, View.GONE);
                    v.setViewVisibility(R.id.ws_readout, View.VISIBLE);
                    v.setTextViewText(R.id.ws_readout, snap.readout);
                }

                if (snap.progress >= 0) {
                    v.setViewVisibility(R.id.ws_progress, View.VISIBLE);
                    v.setProgressBar(R.id.ws_progress, 100, snap.progress, false);
                    WidgetTheme.tintProgressBar(v, R.id.ws_progress, tr);
                } else {
                    v.setViewVisibility(R.id.ws_progress, View.GONE);
                }

                v.setViewVisibility(R.id.ws_footer, snap.footer.isEmpty() ? View.GONE : View.VISIBLE);

                PendingIntent mainPi = targetIntent(c, snap.primaryTarget, 7600 + (id & 0xFF));
                PendingIntent footPi = targetIntent(c, snap.footerTarget, 7700 + (id & 0xFF));
                v.setOnClickPendingIntent(android.R.id.background, mainPi);
                v.setOnClickPendingIntent(R.id.ws_content, mainPi);
                v.setOnClickPendingIntent(R.id.ws_bg, mainPi);
                v.setOnClickPendingIntent(R.id.ws_footer, footPi);
                m.updateAppWidget(id, v);
            } catch (Throwable ignored) {
            }
        }
    }
}
