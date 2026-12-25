package com.ecut.campus;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import com.ecut.campus.data.WidgetTimeline;

import java.util.ArrayList;
import java.util.List;

/** #09 桌面小组件「课程时间轴」列表项构造器。 */
public final class TimelineWidgetService extends RemoteViewsService {

    @Override
    public RemoteViewsFactory onGetViewFactory(Intent intent) {
        return new Factory(getApplicationContext(), intent.getData());
    }

    static RemoteViews item(Context c, WidgetTimeline.Node n, int ink, int sub, int accent) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_timeline_item);
        int dimInk = (0x78 << 24) | (ink & 0x00FFFFFF);
        int dimSub = (0x78 << 24) | (sub & 0x00FFFFFF);

        v.setTextViewText(R.id.wtli_time, n.timeText);
        v.setTextViewText(R.id.wtli_title, n.isExam ? ("【考】" + n.title) : n.title);
        v.setTextViewText(R.id.wtli_sub, n.subText);
        v.setViewVisibility(R.id.wtli_sub, n.subText.isEmpty() ? View.GONE : View.VISIBLE);
        v.setTextViewText(R.id.wtli_badge, n.rightBadge);
        v.setViewVisibility(R.id.wtli_badge, n.rightBadge.isEmpty() ? View.GONE : View.VISIBLE);

        if (n.status == WidgetTimeline.STATUS_BREAK) {
            v.setTextViewText(R.id.wtli_dot, "┆");
            v.setTextColor(R.id.wtli_time, dimSub);
            v.setTextColor(R.id.wtli_dot, dimSub);
            v.setTextColor(R.id.wtli_title, sub);
            v.setTextColor(R.id.wtli_sub, dimSub);
            v.setTextColor(R.id.wtli_badge, dimSub);
            v.setViewVisibility(R.id.wtli_progress, View.GONE);
        } else if (n.status == WidgetTimeline.STATUS_LIVE) {
            v.setTextViewText(R.id.wtli_dot, "●");
            v.setTextColor(R.id.wtli_time, accent);
            v.setTextColor(R.id.wtli_dot, accent);
            v.setTextColor(R.id.wtli_title, ink);
            v.setTextColor(R.id.wtli_sub, accent);
            v.setTextColor(R.id.wtli_badge, accent);
            v.setViewVisibility(R.id.wtli_progress, View.VISIBLE);
            v.setProgressBar(R.id.wtli_progress, 100, Math.max(0, n.progress), false);
        } else if (n.status == WidgetTimeline.STATUS_PAST) {
            v.setTextViewText(R.id.wtli_dot, "○");
            v.setTextColor(R.id.wtli_time, dimSub);
            v.setTextColor(R.id.wtli_dot, dimSub);
            v.setTextColor(R.id.wtli_title, dimInk);
            v.setTextColor(R.id.wtli_sub, dimSub);
            v.setTextColor(R.id.wtli_badge, dimSub);
            v.setViewVisibility(R.id.wtli_progress, View.GONE);
        } else {
            boolean hl = n.status == WidgetTimeline.STATUS_SOON || n.isExam;
            v.setTextViewText(R.id.wtli_dot, n.isExam ? "◆" : "○");
            v.setTextColor(R.id.wtli_time, hl ? accent : sub);
            v.setTextColor(R.id.wtli_dot, hl ? accent : ink);
            v.setTextColor(R.id.wtli_title, ink);
            v.setTextColor(R.id.wtli_sub, sub);
            v.setTextColor(R.id.wtli_badge, hl ? accent : sub);
            v.setViewVisibility(R.id.wtli_progress, View.GONE);
        }

        v.setOnClickFillInIntent(R.id.wtli_root, new Intent());
        return v;
    }

    private static final class Factory implements RemoteViewsFactory {
        private final Context c;
        private final int appWidgetId, ink, sub, accent;
        private List<WidgetTimeline.Node> nodes = new ArrayList<>();

        Factory(Context c, Uri data) {
            this.c = c;
            this.appWidgetId = parseId(data);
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
                nodes = new ArrayList<>(TimelineWidget.buildCard(
                        c, WidgetPrefs.loadFor(c, appWidgetId), System.currentTimeMillis()).nodes);
            } catch (Exception e) {
                nodes = new ArrayList<>();
            }
        }

        @Override public void onDestroy() { nodes.clear(); }
        @Override public int getCount() { return nodes.size(); }
        @Override
        public RemoteViews getViewAt(int position) {
            if (position < 0 || position >= nodes.size()) {
                return new RemoteViews(c.getPackageName(), R.layout.widget_timeline_item);
            }
            return item(c, nodes.get(position), ink, sub, accent);
        }
        @Override public RemoteViews getLoadingView() { return null; }
        @Override public int getViewTypeCount() { return 1; }
        @Override public long getItemId(int position) { return position; }
        @Override public boolean hasStableIds() { return false; }
    }
}
