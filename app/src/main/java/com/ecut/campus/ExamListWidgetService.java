package com.ecut.campus;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import com.ecut.campus.data.WidgetExamList;

import java.util.ArrayList;
import java.util.List;

/** #05 桌面小组件「近期考试安排」列表项构造器。 */
public final class ExamListWidgetService extends RemoteViewsService {

    @Override
    public RemoteViewsFactory onGetViewFactory(Intent intent) {
        return new Factory(getApplicationContext(), intent.getData());
    }

    static RemoteViews item(Context c, WidgetExamList.Row r, int ink, int sub, int accent) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_exam_item);
        v.setTextViewText(R.id.weli_date, r.dateShort);
        v.setTextViewText(R.id.weli_name, r.name);
        v.setTextViewText(R.id.weli_detail, r.detail);
        v.setTextViewText(R.id.weli_cd, r.countdown);

        v.setTextColor(R.id.weli_date, r.isToday ? accent : ink);
        v.setTextColor(R.id.weli_name, ink);
        v.setTextColor(R.id.weli_detail, sub);
        v.setTextColor(R.id.weli_cd, r.isToday || "明天".equals(r.countdown) ? accent : sub);
        v.setOnClickFillInIntent(R.id.weli_root, new Intent());
        return v;
    }

    private static final class Factory implements RemoteViewsFactory {
        private final Context c;
        private final int appWidgetId, cap, ink, sub, accent;
        private List<WidgetExamList.Row> rows = new ArrayList<>();

        Factory(Context c, Uri data) {
            this.c = c;
            this.appWidgetId = parseId(data);
            this.cap = intParam(data, "cap", 4);
            this.ink = intParam(data, "ink", 0xFF111111);
            this.sub = intParam(data, "sub", 0xFF55554F);
            this.accent = intParam(data, "acc", 0xFFFF4A1C);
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
                rows = new ArrayList<>(ExamListWidget.buildCard(
                        c, WidgetPrefs.loadFor(c, appWidgetId), cap, System.currentTimeMillis()).rows);
            } catch (Exception e) {
                rows = new ArrayList<>();
            }
        }

        @Override public void onDestroy() { rows.clear(); }
        @Override public int getCount() { return rows.size(); }
        @Override
        public RemoteViews getViewAt(int position) {
            if (position < 0 || position >= rows.size()) {
                return new RemoteViews(c.getPackageName(), R.layout.widget_exam_item);
            }
            return item(c, rows.get(position), ink, sub, accent);
        }
        @Override public RemoteViews getLoadingView() { return null; }
        @Override public int getViewTypeCount() { return 1; }
        @Override public long getItemId(int position) { return position; }
        @Override public boolean hasStableIds() { return false; }
    }
}
