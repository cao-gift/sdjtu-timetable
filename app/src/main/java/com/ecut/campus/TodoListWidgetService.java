package com.ecut.campus;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import com.ecut.campus.data.WidgetTodo;

import java.util.ArrayList;
import java.util.List;

/** #02 桌面小组件「作业待办清单」的列表项构造器（Android 12+ 直装，Android 10–11 走 Service）。 */
public final class TodoListWidgetService extends RemoteViewsService {

    @Override
    public RemoteViewsFactory onGetViewFactory(Intent intent) {
        return new Factory(getApplicationContext(), intent.getData());
    }

    static RemoteViews item(Context c, WidgetTodo.Row r, int ink, int sub, int accent, boolean night) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_todo_item);
        v.setTextViewText(R.id.wti_check, r.done ? "●" : "○");
        v.setTextViewText(R.id.wti_title, r.title);
        v.setTextViewText(R.id.wti_due, r.dueLabel);

        int warnColor = night ? 0xFFF09A43 : 0xFFB4540A;
        int tomorrowColor = night ? 0xFFD9B26F : 0xFF8A6421;
        int dueColor;
        boolean showFlag = false;
        if (r.urgency == WidgetTodo.URGENCY_OVERDUE) {
            dueColor = accent;
            showFlag = true;
        } else if (r.urgency == WidgetTodo.URGENCY_TODAY) {
            dueColor = warnColor;
            showFlag = true;
        } else if (r.urgency == WidgetTodo.URGENCY_TOMORROW) {
            dueColor = tomorrowColor;
        } else {
            dueColor = sub;
        }

        v.setTextColor(R.id.wti_check, showFlag ? dueColor : ink);
        v.setTextColor(R.id.wti_title, ink);
        v.setTextColor(R.id.wti_due, dueColor);
        v.setTextColor(R.id.wti_flag, dueColor);
        v.setViewVisibility(R.id.wti_flag, showFlag ? View.VISIBLE : View.GONE);

        Intent toggleFill = new Intent()
                .putExtra(TodoListWidget.EXTRA_SUB, "toggle")
                .putExtra(TodoListWidget.EXTRA_TODO_ID, r.id);
        v.setOnClickFillInIntent(R.id.wti_check, toggleFill);

        Intent openFill = new Intent()
                .putExtra(TodoListWidget.EXTRA_SUB, "open")
                .putExtra(TodoListWidget.EXTRA_COURSE, r.courseName);
        v.setOnClickFillInIntent(R.id.wti_body, openFill);
        v.setOnClickFillInIntent(R.id.wti_flag, openFill);
        return v;
    }

    /**
     * 构造单条待办 RemoteViews（放入非 ListView 容器 LinearLayout，兼容 API 29–35）：
     * - 勾选圆圈直接绑定 Broadcast PendingIntent，桌面原地勾选无界面闪烁；
     * - 标题与截止区直接绑定 Activity PendingIntent 打开作业页，彻底避开 Android 14/15 BAL 拦截与
     *   RemoteCollectionItems 子项禁止 setOnClickPendingIntent 的限制。
     */
    static RemoteViews itemForRow(Context c, int appWidgetId, int rowIndex,
                                  WidgetTodo.Row r, int ink, int sub, int accent, boolean night) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_todo_item);
        v.setTextViewText(R.id.wti_check, r.done ? "●" : "○");
        v.setTextViewText(R.id.wti_title, r.title);
        v.setTextViewText(R.id.wti_due, r.dueLabel);

        int warnColor = night ? 0xFFF09A43 : 0xFFB4540A;
        int tomorrowColor = night ? 0xFFD9B26F : 0xFF8A6421;
        int dueColor;
        boolean showFlag = false;
        if (r.urgency == WidgetTodo.URGENCY_OVERDUE) {
            dueColor = accent;
            showFlag = true;
        } else if (r.urgency == WidgetTodo.URGENCY_TODAY) {
            dueColor = warnColor;
            showFlag = true;
        } else if (r.urgency == WidgetTodo.URGENCY_TOMORROW) {
            dueColor = tomorrowColor;
        } else {
            dueColor = sub;
        }

        v.setTextColor(R.id.wti_check, showFlag ? dueColor : ink);
        v.setTextColor(R.id.wti_title, ink);
        v.setTextColor(R.id.wti_due, dueColor);
        v.setTextColor(R.id.wti_flag, dueColor);
        v.setViewVisibility(R.id.wti_flag, showFlag ? View.VISIBLE : View.GONE);

        Intent toggleIntent = new Intent(c, TodoListWidget.class)
                .setAction(TodoListWidget.ACTION_ITEM_CLICK)
                .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                .putExtra(TodoListWidget.EXTRA_SUB, "toggle")
                .putExtra(TodoListWidget.EXTRA_TODO_ID, r.id);
        int baseReq = 8600 + ((appWidgetId & 0x1F) * 20) + (rowIndex & 0x0F);
        android.app.PendingIntent togglePi = android.app.PendingIntent.getBroadcast(
                c, baseReq, toggleIntent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
        v.setOnClickPendingIntent(R.id.wti_check, togglePi);

        Intent openIntent = CourseTodoActivity.intent(c, r.courseName == null ? "" : r.courseName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        android.app.PendingIntent openPi = android.app.PendingIntent.getActivity(
                c, baseReq + 512, openIntent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
        v.setOnClickPendingIntent(R.id.wti_body, openPi);
        v.setOnClickPendingIntent(R.id.wti_flag, openPi);
        return v;
    }

    private static final class Factory implements RemoteViewsFactory {
        private final Context c;
        private final int appWidgetId, cap, ink, sub, accent;
        private final boolean night;
        private List<WidgetTodo.Row> rows = new ArrayList<>();

        Factory(Context c, Uri data) {
            this.c = c;
            this.appWidgetId = parseId(data);
            this.cap = intParam(data, "cap", 4);
            this.ink = intParam(data, "ink", 0xFF111111);
            this.sub = intParam(data, "sub", 0xFF55554F);
            this.accent = intParam(data, "acc", 0xFFFF4A1C);
            this.night = intParam(data, "night", 0) == 1;
        }

        private static int parseId(Uri u) {
            try {
                String last = u == null ? null : u.getLastPathSegment();
                return last == null ? 0 : Integer.parseInt(last);
            } catch (Exception e) {
                return 0;
            }
        }

        private static int intParam(Uri u, String k, int def) {
            try {
                String v = u == null ? null : u.getQueryParameter(k);
                return v == null ? def : Integer.parseInt(v);
            } catch (Exception e) {
                return def;
            }
        }

        @Override public void onCreate() {}

        @Override
        public void onDataSetChanged() {
            try {
                rows = new ArrayList<>(TodoListWidget.buildCard(c, appWidgetId, cap, System.currentTimeMillis()).rows);
            } catch (Exception e) {
                rows = new ArrayList<>();
            }
        }

        @Override public void onDestroy() { rows.clear(); }
        @Override public int getCount() { return rows.size(); }
        @Override
        public RemoteViews getViewAt(int position) {
            if (position < 0 || position >= rows.size()) {
                return new RemoteViews(c.getPackageName(), R.layout.widget_todo_item);
            }
            return item(c, rows.get(position), ink, sub, accent, night);
        }
        @Override public RemoteViews getLoadingView() { return null; }
        @Override public int getViewTypeCount() { return 1; }
        @Override public long getItemId(int position) { return position; }
        @Override public boolean hasStableIds() { return false; }
    }
}
