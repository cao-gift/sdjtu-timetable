package com.ecut.campus;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.RemoteViews;

import com.ecut.campus.data.WidgetToolbox;

import java.util.List;

/**
 * #08 桌面小组件「校园快捷工具箱」：
 * - 4×1 自动展示 4 个横排快捷入口，拉高至 4×2 自动展示 6 个 2×3 网格入口；
 * - 支持在桌面小组件中心自由定制 11 种校园直达动作。
 */
public final class ToolboxWidget extends AppWidgetProvider {

    private static final int[] ROW_BOX = {R.id.wtb_r0, R.id.wtb_r1, R.id.wtb_r2, R.id.wtb_r3};
    private static final int[] ROW_GLYPH = {R.id.wtb_r0_g, R.id.wtb_r1_g, R.id.wtb_r2_g, R.id.wtb_r3_g};
    private static final int[] ROW_TEXT = {R.id.wtb_r0_t, R.id.wtb_r1_t, R.id.wtb_r2_t, R.id.wtb_r3_t};

    private static final int[] GRID_BOX = {R.id.wtb_g0, R.id.wtb_g1, R.id.wtb_g2, R.id.wtb_g3, R.id.wtb_g4, R.id.wtb_g5};
    private static final int[] GRID_GLYPH = {R.id.wtb_g0_g, R.id.wtb_g1_g, R.id.wtb_g2_g, R.id.wtb_g3_g, R.id.wtb_g4_g, R.id.wtb_g5_g};
    private static final int[] GRID_TEXT = {R.id.wtb_g0_t, R.id.wtb_g1_t, R.id.wtb_g2_t, R.id.wtb_g3_t, R.id.wtb_g4_t, R.id.wtb_g5_t};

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

    static PendingIntent actionIntent(Context c, String key, int reqCode) {
        Intent i;
        if (WidgetToolbox.ACT_ROOMS.equals(key)) {
            i = new Intent(c, SdjtuStudyActivity.class)
                    .putExtra(WebShellActivity.EXTRA_TARGET_KEY, SdjtuAcademicPages.Feature.ROOMS.target);
        } else if (WidgetToolbox.ACT_PLAN.equals(key)) {
            i = new Intent(c, SdjtuStudyActivity.class)
                    .putExtra(WebShellActivity.EXTRA_TARGET_KEY, SdjtuAcademicPages.Feature.PLAN.target);
        } else if (WidgetToolbox.ACT_GRADES.equals(key)) {
            i = new Intent(c, GradesActivity.class);
        } else if (WidgetToolbox.ACT_EXAMS.equals(key)) {
            i = new Intent(c, SdjtuExamActivity.class);
        } else if (WidgetToolbox.ACT_TODOS.equals(key)) {
            i = CourseTodoActivity.intent(c, "");
        } else if (WidgetToolbox.ACT_ADD_COURSE.equals(key)) {
            i = new Intent(c, CourseEditActivity.class);
        } else if (WidgetToolbox.ACT_FREE_TIME.equals(key)) {
            i = new Intent(c, FreeTimeActivity.class);
        } else if (WidgetToolbox.ACT_PORTAL.equals(key)) {
            i = new Intent(c, WebShellActivity.class)
                    .putExtra(WebShellActivity.EXTRA_TARGET_KEY, "portal");
        } else if (WidgetToolbox.ACT_SYNC.equals(key)) {
            i = new Intent(c, MainActivity.class)
                    .putExtra(MainActivity.EXTRA_ACTION, "sync")
                    .putExtra(MainActivity.EXTRA_VALUE, "timetable");
        } else {
            // today / tomorrow 分别传明确目标，避免「明日课表」误打开今日课表（#154）
            i = new Intent(c, MainActivity.class)
                    .putExtra(MainActivity.EXTRA_ACTION, "open")
                    .putExtra(MainActivity.EXTRA_VALUE, WidgetToolbox.openValueForKey(key));
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(c, reqCode, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void render(Context c, AppWidgetManager m, int[] ids) {
        if (m == null || ids == null || ids.length == 0) return;
        for (int id : ids) {
            try {
                int[] dp = WidgetBg.sizeDp(m, id, 310, 74);
                WidgetTheme.Resolved tr = WidgetTheme.resolve(c, id, dp, 640, null);
                boolean gridMode = dp[1] >= 105;
                RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_toolbox);
                WidgetTheme.applyBackground(v, R.id.wtb_bg, tr);

                v.setViewVisibility(R.id.wtb_row_mode, gridMode ? View.GONE : View.VISIBLE);
                v.setViewVisibility(R.id.wtb_grid_mode, gridMode ? View.VISIBLE : View.GONE);

                boolean urgentTodo = !CourseTodoStore.load(c).urgentCourseKeys(System.currentTimeMillis()).isEmpty();
                boolean examSoon = false;
                long nowMs = System.currentTimeMillis();
                for (com.ecut.campus.data.ExamCountdown.Entry ex : ExamReminder.loadEntries(c)) {
                    if (ex != null && ex.hasExactStart() && ex.startMillis > nowMs
                            && ex.startMillis - nowMs <= 24L * 3600_000L) {
                        examSoon = true;
                        break;
                    }
                }
                if (gridMode) {
                    List<WidgetToolbox.Action> actions = WidgetToolbox.resolve(tr.config.toolboxActions, 6);
                    for (int i = 0; i < GRID_BOX.length && i < actions.size(); i++) {
                        WidgetToolbox.Action a = actions.get(i);
                        boolean highlight = (urgentTodo && WidgetToolbox.ACT_TODOS.equals(a.key))
                                || (examSoon && WidgetToolbox.ACT_EXAMS.equals(a.key));
                        v.setTextViewText(GRID_GLYPH[i], a.glyph);
                        v.setTextViewText(GRID_TEXT[i], a.fullLabel);
                        v.setTextColor(GRID_GLYPH[i], highlight ? tr.accent : tr.ink);
                        v.setTextColor(GRID_TEXT[i], tr.ink);
                        v.setOnClickPendingIntent(GRID_BOX[i], actionIntent(c, a.key, 8300 + (id & 0x3F) * 10 + i));
                    }
                } else {
                    List<WidgetToolbox.Action> actions = WidgetToolbox.resolve(tr.config.toolboxActions, 4);
                    for (int i = 0; i < ROW_BOX.length && i < actions.size(); i++) {
                        WidgetToolbox.Action a = actions.get(i);
                        boolean highlight = (urgentTodo && WidgetToolbox.ACT_TODOS.equals(a.key))
                                || (examSoon && WidgetToolbox.ACT_EXAMS.equals(a.key));
                        v.setTextViewText(ROW_GLYPH[i], a.glyph);
                        v.setTextViewText(ROW_TEXT[i], a.shortLabel);
                        v.setTextColor(ROW_GLYPH[i], highlight ? tr.accent : tr.ink);
                        v.setTextColor(ROW_TEXT[i], tr.sub);
                        v.setOnClickPendingIntent(ROW_BOX[i], actionIntent(c, a.key, 8300 + (id & 0x3F) * 10 + i));
                    }
                }
                m.updateAppWidget(id, v);
            } catch (Throwable ignored) {
            }
        }
    }
}
