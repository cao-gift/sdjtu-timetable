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

import com.ecut.campus.data.CourseTodo;
import com.ecut.campus.data.WidgetStyle;
import com.ecut.campus.data.WidgetTodo;

/**
 * #02 桌面小组件「作业待办清单」（4×2，可拉高）：
 * - 按截止日升序且逾期自动置顶；
 * - 桌面直接点 ○ 勾选完成，顶栏 60 秒内提供「撤销」一键恢复；
 * - 点击 ＋ 快速添加作业，点击条目标题进对应课程作业页；
 * - 接入统一 6 种外观风格与独立实例课程筛选。
 */
public final class TodoListWidget extends AppWidgetProvider {

    static final String ACTION_ITEM_CLICK = "com.ecut.campus.TODO_WIDGET_ITEM";
    static final String ACTION_UNDO = "com.ecut.campus.TODO_WIDGET_UNDO";
    static final String EXTRA_SUB = "sub";
    static final String EXTRA_TODO_ID = "todo_id";
    static final String EXTRA_COURSE = "course";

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
        if (ACTION_ITEM_CLICK.equals(act)) {
            String sub = intent.getStringExtra(EXTRA_SUB);
            int wid = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
            if ("toggle".equals(sub)) {
                String id = intent.getStringExtra(EXTRA_TODO_ID);
                if (id != null && !id.isEmpty()) {
                    CourseTodoStore.MutateResult res = CourseTodoStore.mutate(c, latest -> {
                        CourseTodo.Item it = latest.findById(id);
                        return it != null && !it.done && latest.toggle(id);
                    });
                    if (res.saved && res.changed) {
                        if (wid != AppWidgetManager.INVALID_APPWIDGET_ID) {
                            WidgetPrefs.recordTodoUndo(c, wid, id, System.currentTimeMillis());
                        }
                        TodoReminder.reschedule(c);
                        ClassWidget.updateAll(c);
                    }
                }
            } else {
                String course = intent.getStringExtra(EXTRA_COURSE);
                Intent open = CourseTodoActivity.intent(c, course == null ? "" : course)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                c.startActivity(open);
            }
        } else if (ACTION_UNDO.equals(act)) {
            int wid = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
            if (wid == AppWidgetManager.INVALID_APPWIDGET_ID) return;
            String undoId = WidgetPrefs.todoUndoId(c, wid);
            long completedAt = WidgetPrefs.todoUndoAt(c, wid);
            long expireAt = WidgetPrefs.todoUndoExpireAt(c, wid);
            long now = System.currentTimeMillis();
            CourseTodoStore.MutateResult res = CourseTodoStore.mutate(c, latest ->
                    WidgetTodo.canPerformUndo(latest, undoId, completedAt, expireAt, now)
                            && latest.toggle(undoId));
            if (res.saved && res.changed) {
                TodoReminder.reschedule(c);
            }
            WidgetPrefs.clearTodoUndo(c, wid);
            ClassWidget.updateAll(c);
        }
    }

    static WidgetTodo.Card buildCard(Context c, int appWidgetId, int cap, long now) {
        WidgetStyle.Config cfg = WidgetPrefs.loadFor(c, appWidgetId);
        CourseTodo book = CourseTodoStore.load(c);
        return WidgetTodo.build(book, now, cap, cfg.todoCourseFilter,
                WidgetPrefs.todoUndoId(c, appWidgetId), WidgetPrefs.todoUndoAt(c, appWidgetId));
    }

    private static int capacity(Context c, int[] dp, boolean compact) {
        float fs = Math.max(0.85f, c.getResources().getConfiguration().fontScale);
        float rowH = (compact ? 34f : 40f) * fs;
        float avail = Math.max(40f, dp[1] - 46f);
        return Math.max(2, Math.min(10, (int) (avail / rowH)));
    }

    static void render(Context c, AppWidgetManager m, int[] ids) {
        if (m == null || ids == null || ids.length == 0) return;
        long now = System.currentTimeMillis();

        Intent addIntent = CourseTodoActivity.intent(c, "")
                .putExtra(CourseTodoActivity.EXTRA_QUICK_ADD, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent addPi = PendingIntent.getActivity(c, 81, addIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent openIntent = CourseTodoActivity.intent(c, "")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(c, 82, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        int tplFlags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);

        for (int id : ids) {
            try {
                int[] dp = WidgetBg.sizeDp(m, id, 280, 165);
                WidgetTheme.Resolved tr = WidgetTheme.resolve(c, id, dp, 720, null);
                int cap = capacity(c, dp, tr.compact);
                WidgetTodo.Card card = buildCard(c, id, cap, now);

                Intent undoIntent = new Intent(c, TodoListWidget.class)
                        .setAction(ACTION_UNDO)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
                PendingIntent undoPi = PendingIntent.getBroadcast(c, 8500 + (id & 0xFF), undoIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

                Intent itemTpl = new Intent(c, TodoListWidget.class)
                        .setAction(ACTION_ITEM_CLICK)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
                PendingIntent itemPi = PendingIntent.getBroadcast(c, 8400 + (id & 0xFF), itemTpl, tplFlags);

                RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_todo_list);
                WidgetTheme.applyBackground(v, R.id.wt_bg, tr);
                v.setTextViewText(R.id.wt_title, card.headerTitle);
                v.setTextViewText(R.id.wt_count, card.countLabel);
                v.setTextColor(R.id.wt_title, tr.ink);
                v.setTextColor(R.id.wt_count, card.overdueCount > 0 ? tr.accent : tr.sub);
                v.setTextColor(R.id.wt_undo, tr.accent);
                v.setTextColor(R.id.wt_add, tr.ink);
                v.setTextColor(R.id.wt_empty, tr.sub);

                v.setViewVisibility(R.id.wt_undo, card.canUndo ? View.VISIBLE : View.GONE);
                v.setOnClickPendingIntent(R.id.wt_undo, undoPi);
                v.setOnClickPendingIntent(R.id.wt_add, addPi);

                boolean empty = card.rows.isEmpty();
                v.setViewVisibility(R.id.wt_list, empty ? View.GONE : View.VISIBLE);
                v.setViewVisibility(R.id.wt_empty, empty ? View.VISIBLE : View.GONE);
                v.setTextViewText(R.id.wt_empty, card.emptyNote);

                if (Build.VERSION.SDK_INT >= 31) {
                    RemoteViews.RemoteCollectionItems.Builder b = new RemoteViews.RemoteCollectionItems.Builder()
                            .setHasStableIds(false).setViewTypeCount(1);
                    for (int i = 0; i < card.rows.size(); i++) {
                        b.addItem(i, TodoListWidgetService.item(c, card.rows.get(i), tr.ink, tr.sub, tr.accent, tr.night));
                    }
                    v.setRemoteAdapter(R.id.wt_list, b.build());
                } else {
                    Intent svc = new Intent(c, TodoListWidgetService.class)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                            .setData(Uri.parse("tangli-widget://todos/" + id
                                    + "?cap=" + cap
                                    + "&ink=" + tr.ink + "&sub=" + tr.sub + "&acc=" + tr.accent
                                    + "&night=" + (tr.night ? 1 : 0)
                                    + "&v=" + WidgetPrefs.version(c)));
                    v.setRemoteAdapter(R.id.wt_list, svc);
                }
                v.setPendingIntentTemplate(R.id.wt_list, itemPi);

                v.setOnClickPendingIntent(android.R.id.background, openPi);
                v.setOnClickPendingIntent(R.id.wt_content, openPi);
                v.setOnClickPendingIntent(R.id.wt_bg, openPi);
                m.updateAppWidget(id, v);
            } catch (Throwable ignored) {
            }
        }
        try {
            m.notifyAppWidgetViewDataChanged(ids, R.id.wt_list);
        } catch (Throwable ignored) {
        }
    }
}
