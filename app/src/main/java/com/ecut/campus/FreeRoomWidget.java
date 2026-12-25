package com.ecut.campus;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.RemoteViews;

import com.ecut.campus.data.WidgetFreeRoom;
import com.ecut.campus.data.WidgetStyle;

import org.json.JSONObject;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * #03 桌面小组件「当前空闲教室」（4×2）：
 * - 默认按用户常用校区/教学楼展示连续空闲最久的教室（收藏教室置顶）；
 * - 严格采用独立短时结果机制（30 分钟过期），绝不后台高频自动请求教务；
 * - 点击右上角 ↻ 手动触发直连刷新（带 15 秒冷却），登录失效时给出重新登录入口。
 */
public final class FreeRoomWidget extends AppWidgetProvider {

    static final String ACTION_REFRESH = "com.ecut.campus.FREE_ROOM_WIDGET_REFRESH";

    private static final int[] ROW_IDS = {R.id.wfr_row_0, R.id.wfr_row_1, R.id.wfr_row_2, R.id.wfr_row_3};
    private static final int[] ROOM_IDS = {R.id.wfr_room_0, R.id.wfr_room_1, R.id.wfr_room_2, R.id.wfr_room_3};
    private static final int[] UNTIL_IDS = {R.id.wfr_until_0, R.id.wfr_until_1, R.id.wfr_until_2, R.id.wfr_until_3};
    private static final int[] DUR_IDS = {R.id.wfr_dur_0, R.id.wfr_dur_1, R.id.wfr_dur_2, R.id.wfr_dur_3};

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
            triggerManualRefresh(c.getApplicationContext());
        }
    }

    private static void triggerManualRefresh(Context app) {
        long now = System.currentTimeMillis();
        if (!FreeRoomWidgetStore.canManualRefresh(now)) {
            GaugeNotice.show(app, "刚刚刷新过，请稍后再试");
            return;
        }
        FreeRoomWidgetStore.markManualRequest(now);
        if (!Prefs.hasPortalSession(app) || Prefs.sessionExpired(app)) {
            FreeRoomWidgetStore.markLoginExpired(app);
            refreshWidgets(app);
            GaugeNotice.show(app, "教务登录已失效，请点卡片重新登录");
            return;
        }
        GaugeNotice.show(app, "正在刷新空闲教室…");
        long epoch = FreeRoomWidgetStore.currentEpoch();
        String start = WeekMath.normalizeToMonday(Prefs.semesterStartDate(app));
        int week = start.isEmpty() ? Math.max(1, Prefs.currentWeek(app))
                : WeekMath.currentWeek(start, Prefs.totalWeeks(app));
        int dow = WeekMath.todayDayOfWeek();
        String todayYmd = ClassPlans.ymd(now);
        com.ecut.campus.data.Timetable tt = com.ecut.campus.data.TimetableStore.load(app);
        String semId = tt != null && tt.semester != null && tt.semester.id != null ? tt.semester.id : "";

        // 与正常空教室页共用标准嵌套 roomConditions 结构（#132）
        JSONObject req = SdjtuStudyRoomsRenderer.buildDefaultQueryRequest(app, week, dow);
        SdjtuDirectStudy.fetchStudyAsync(app, SdjtuAcademicPages.Feature.ROOMS, req, new AtomicBoolean(false), out -> {
            if (FreeRoomWidgetStore.currentEpoch() != epoch) return; // 清空数据/切号后丢弃在途响应（#134）
            if (out.status == SdjtuDirectStudy.Status.SUCCESS && out.data != null) {
                int resDay = out.data.optInt("day", dow);
                int resWeek = out.data.optInt("week", week);
                if (resDay == dow && resWeek == week) {
                    FreeRoomWidgetStore.save(app, out.data, System.currentTimeMillis(),
                            todayYmd, resWeek, resDay, semId, epoch);
                    refreshWidgets(app);
                    GaugeNotice.show(app, "空闲教室已更新");
                } else {
                    refreshWidgets(app);
                    GaugeNotice.show(app, "返回的非今日空教室数据，请进页面核对");
                }
            } else if (out.status == SdjtuDirectStudy.Status.EXPIRED) {
                FreeRoomWidgetStore.markLoginExpired(app);
                refreshWidgets(app);
                GaugeNotice.show(app, "教务登录已失效，请点卡片重新登录");
            } else {
                refreshWidgets(app);
                GaugeNotice.show(app, "需要进入空教室页确认查询条件");
            }
        });
    }

    private static void refreshWidgets(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        if (m == null) return;
        int[] ids = ClassWidget.ids(c, m, FreeRoomWidget.class);
        if (ids.length > 0) render(c, m, ids);
    }

    static WidgetFreeRoom.Card buildCard(Context c, WidgetStyle.Config cfg, int cap, long now) {
        FreeRoomWidgetStore.Snapshot snap = FreeRoomWidgetStore.load(c);
        boolean expired = snap.loginExpired || Prefs.sessionExpired(c);
        String todayYmd = ClassPlans.ymd(now);
        return WidgetFreeRoom.build(
                snap.data,
                snap.queriedAt,
                now,
                expired,
                Prefs.effectiveStudyRoomCampusHint(c),
                Prefs.effectiveStudyRoomBuildingHint(c),
                ClassPlans.nowMinutes(now),
                ScheduleSettingsStore.load(c),
                WidgetPrefs.favoriteRooms(c),
                cfg.freeRoomTarget,
                cap,
                snap.queryYmd,
                todayYmd);
    }

    static void render(Context c, AppWidgetManager m, int[] ids) {
        if (m == null || ids == null || ids.length == 0) return;
        long now = System.currentTimeMillis();

        Intent openRooms = new Intent(c, SdjtuStudyActivity.class)
                .putExtra(WebShellActivity.EXTRA_TARGET_KEY, SdjtuAcademicPages.Feature.ROOMS.target)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(c, 87, openRooms,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent refreshPi = PendingIntent.getBroadcast(c, 88,
                new Intent(c, FreeRoomWidget.class).setAction(ACTION_REFRESH),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        for (int id : ids) {
            try {
                int[] dp = WidgetBg.sizeDp(m, id, 280, 165);
                WidgetTheme.Resolved tr = WidgetTheme.resolve(c, id, dp, 720, null);
                int cap = dp[1] >= 190 ? 4 : 3;
                WidgetFreeRoom.Card card = buildCard(c, tr.config, cap, now);

                RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_free_room);
                WidgetTheme.applyBackground(v, R.id.wfr_bg, tr);
                v.setTextColor(R.id.wfr_title, tr.ink);
                v.setTextColor(R.id.wfr_refresh, tr.ink);
                v.setTextColor(R.id.wfr_more, tr.sub);
                v.setTextColor(R.id.wfr_place, tr.sub);
                v.setTextColor(R.id.wfr_empty, card.state == WidgetFreeRoom.STATE_LOGIN_EXPIRED ? tr.accent : tr.sub);
                v.setTextColor(R.id.wfr_footer, card.state == WidgetFreeRoom.STATE_STALE ? tr.accent : tr.sub);

                String place = card.targetLabel.isEmpty()
                        ? card.placeLabel : (card.placeLabel + " · " + card.targetLabel);
                v.setTextViewText(R.id.wfr_place, place);
                v.setTextViewText(R.id.wfr_footer, card.footer);

                if (card.rows.isEmpty()) {
                    for (int rowId : ROW_IDS) v.setViewVisibility(rowId, View.GONE);
                    v.setViewVisibility(R.id.wfr_empty, View.VISIBLE);
                    v.setTextViewText(R.id.wfr_empty, card.emptyNote);
                } else {
                    v.setViewVisibility(R.id.wfr_empty, View.GONE);
                    for (int i = 0; i < ROW_IDS.length; i++) {
                        if (i < card.rows.size()) {
                            WidgetFreeRoom.Row r = card.rows.get(i);
                            v.setViewVisibility(ROW_IDS[i], View.VISIBLE);
                            v.setTextViewText(ROOM_IDS[i], (r.favorite ? "★ " : "") + r.shortName);
                            v.setTextViewText(UNTIL_IDS[i], r.untilLabel);
                            v.setTextViewText(DUR_IDS[i], r.durationLabel);
                            v.setTextColor(ROOM_IDS[i], tr.ink);
                            v.setTextColor(UNTIL_IDS[i], tr.sub);
                            v.setTextColor(DUR_IDS[i], i == 0 ? tr.accent : tr.ink);
                            v.setOnClickPendingIntent(ROW_IDS[i], openPi);
                        } else {
                            v.setViewVisibility(ROW_IDS[i], View.GONE);
                        }
                    }
                }

                Intent cfgIntent = WidgetCenterActivity.intentForInstance(c, id, "空闲教室", 2)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                PendingIntent cfgPi = PendingIntent.getActivity(c, 8100 + (id & 0xFF), cfgIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

                v.setOnClickPendingIntent(R.id.wfr_refresh, refreshPi);
                v.setOnClickPendingIntent(R.id.wfr_more, cfgPi);
                v.setOnClickPendingIntent(android.R.id.background, openPi);
                v.setOnClickPendingIntent(R.id.wfr_content, openPi);
                v.setOnClickPendingIntent(R.id.wfr_bg, openPi);
                m.updateAppWidget(id, v);
            } catch (Throwable ignored) {
            }
        }
    }
}
