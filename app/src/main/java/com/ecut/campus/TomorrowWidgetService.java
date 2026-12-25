package com.ecut.campus;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import androidx.core.content.ContextCompat;

import com.ecut.campus.data.WidgetTomorrow;

import java.util.ArrayList;
import java.util.List;

/** #04 桌面小组件「明日课表」的列表项构造器。 */
public final class TomorrowWidgetService extends RemoteViewsService {

    @Override
    public RemoteViewsFactory onGetViewFactory(Intent intent) {
        return new Factory(getApplicationContext(), intent.getData());
    }

    static RemoteViews item(Context c, WidgetTomorrow.Row r, int itemTheme, int chipAlpha) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_tomorrow_item);
        boolean night = ClassWidget.isNight(c, itemTheme);
        Context tc = ClassWidget.themed(c, itemTheme == ClassWidget.THEME_SYSTEM
                ? (night ? ClassWidget.THEME_NIGHT : ClassWidget.THEME_DAY) : itemTheme);

        v.setTextViewText(R.id.wmi_time, r.timeText);
        v.setTextViewText(R.id.wmi_name, r.name);
        v.setTextViewText(R.id.wmi_sub, r.subText);
        v.setViewVisibility(R.id.wmi_sub, r.subText.isEmpty() ? View.GONE : View.VISIBLE);
        v.setTextViewText(R.id.wmi_tag, r.tag);
        v.setViewVisibility(R.id.wmi_tag, r.tag.isEmpty() ? View.GONE : View.VISIBLE);

        int bgColor;
        if (r.isExam) {
            bgColor = night ? 0xFF3A221C : 0xFFFAEAE4;
        } else {
            int idx = Math.abs(r.colorIndex) % ClassWidget.PIG.length;
            bgColor = ContextCompat.getColor(tc, ClassWidget.PIG[idx]);
        }
        v.setImageViewResource(R.id.wmi_bg, R.drawable.w_chip_shape);
        v.setInt(R.id.wmi_bg, "setColorFilter", bgColor);
        v.setInt(R.id.wmi_bg, "setImageAlpha", chipAlpha);

        int ink = ContextCompat.getColor(tc, R.color.w_ink);
        int sub = ContextCompat.getColor(tc, R.color.w_chip_sub);
        int acc = ContextCompat.getColor(tc, R.color.w_accent);
        v.setTextColor(R.id.wmi_time, r.isExam ? acc : ink);
        v.setTextColor(R.id.wmi_name, ink);
        v.setTextColor(R.id.wmi_sub, sub);
        v.setTextColor(R.id.wmi_tag, acc);

        v.setOnClickFillInIntent(R.id.wmi_root, new Intent());
        return v;
    }

    private static final class Factory implements RemoteViewsFactory {
        private final Context c;
        private final int appWidgetId, cap, theme, chipAlpha;
        private List<WidgetTomorrow.Row> rows = new ArrayList<>();

        Factory(Context c, Uri data) {
            this.c = c;
            this.appWidgetId = parseId(data);
            this.cap = intParam(data, "cap", 4);
            this.theme = intParam(data, "theme", ClassWidget.THEME_SYSTEM);
            this.chipAlpha = Math.max(0, Math.min(255, intParam(data, "ca", 255)));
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
                rows = new ArrayList<>(TomorrowWidget.buildCard(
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
                return new RemoteViews(c.getPackageName(), R.layout.widget_tomorrow_item);
            }
            return item(c, rows.get(position), theme, chipAlpha);
        }
        @Override public RemoteViews getLoadingView() { return null; }
        @Override public int getViewTypeCount() { return 1; }
        @Override public long getItemId(int position) { return position; }
        @Override public boolean hasStableIds() { return false; }
    }
}
