package com.ecut.campus;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.RemoteViews;

import androidx.core.content.ContextCompat;

import com.ecut.campus.data.WidgetExam;

/** 2×2 / 4×2 桌面小组件「考试倒计时」：大号等宽倒计时 + 科目/考场/座位 + 下一场预告。 */
public final class ExamCountdownWidget extends AppWidgetProvider {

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
    public void onDisabled(Context c) {
        ClassWidget.cancelTickIfIdle(c);
    }

    static void render(Context c, AppWidgetManager m, int[] ids) {
        if (m == null || ids == null || ids.length == 0) return;
        long now = System.currentTimeMillis();
        int theme = ClassWidget.theme(c);
        boolean night = ClassWidget.isNight(c, theme);
        Context tc = ClassWidget.themed(c, theme);
        int ink = ContextCompat.getColor(tc, R.color.w_ink);
        int sub = ContextCompat.getColor(tc, R.color.w_sub);
        int accent = ContextCompat.getColor(tc, R.color.w_accent);
        WidgetExam.Snapshot snap = WidgetExam.build(ExamReminder.loadEntries(c), now);

        Intent openIntent = new Intent(c, MainActivity.class)
                .putExtra(MainActivity.EXTRA_ACTION, "open")
                .putExtra(MainActivity.EXTRA_VALUE, "exams")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent open = PendingIntent.getActivity(c, 78, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        for (int id : ids) {
            try {
                RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_exam_countdown);
                v.setImageViewResource(R.id.we_bg, ClassWidget.cardDrawable(c, theme, night));
                v.setTextColor(R.id.we_badge, snap.urgent ? accent : sub);
                v.setTextColor(R.id.we_readout, snap.urgent ? accent : ink);
                v.setTextColor(R.id.we_title, ink);
                v.setTextColor(R.id.we_detail, sub);
                v.setTextColor(R.id.we_secondary, sub);

                v.setTextViewText(R.id.we_badge, snap.badge);
                v.setTextViewText(R.id.we_readout, snap.readout);
                v.setTextViewText(R.id.we_title, snap.title);
                v.setTextViewText(R.id.we_detail, snap.detail);

                boolean showSecondary = !snap.secondary.isEmpty() && ClassWidget.widthDp(m, id) >= 180;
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
