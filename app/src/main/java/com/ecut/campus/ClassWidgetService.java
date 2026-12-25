package com.ecut.campus;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import androidx.core.content.ContextCompat;

import com.ecut.campus.data.WidgetDay;

import java.util.ArrayList;
import java.util.List;

/** 小组件「今日课程」里那一列课程条。内容由 {@link ClassWidget#card} 算，和标题同一份。 */
public final class ClassWidgetService extends RemoteViewsService {

    @Override
    public RemoteViewsFactory onGetViewFactory(Intent intent) {
        return new Factory(getApplicationContext(), intent.getData());
    }

    /** 一条课程条。Android 12+ 直接塞进小组件（不经过本服务），Android 10–11 由下面的 Factory 调用。 */
    static RemoteViews item(Context c, WidgetDay.Chip ch, int theme, int chipAlpha, long builtAt) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_class_item);
        int idx = Math.abs(ch.colorIndex) % ClassWidget.CHIP.length;
        v.setTextViewText(R.id.wi_name, ch.name);
        v.setTextViewText(R.id.wi_line, ch.line);
        v.setViewVisibility(R.id.wi_line, ch.line.isEmpty() ? View.GONE : View.VISIBLE);
        countdown(v, ch, builtAt);
        v.setTextViewText(R.id.wi_tag, ch.tag);
        v.setViewVisibility(R.id.wi_tag, ch.tag.isEmpty() ? View.GONE : View.VISIBLE);
        boolean night = ClassWidget.isNight(c, theme);
        Context tc = ClassWidget.themed(c, theme == ClassWidget.THEME_SYSTEM
                ? (night ? ClassWidget.THEME_NIGHT : ClassWidget.THEME_DAY) : theme);
        if (ch.isExam) {
            int examBg = night ? 0xFF3A221C : 0xFFFAEAE4;
            v.setImageViewResource(R.id.wi_bg, R.drawable.w_chip_shape);
            v.setInt(R.id.wi_bg, "setColorFilter", examBg);
            v.setInt(R.id.wi_bg, "setImageAlpha", chipAlpha);
            v.setTextColor(R.id.wi_name, ContextCompat.getColor(tc, R.color.w_ink));
            v.setTextColor(R.id.wi_line, ContextCompat.getColor(tc, R.color.w_chip_sub));
            v.setTextColor(R.id.wi_tag, ContextCompat.getColor(tc, R.color.w_accent));
            v.setTextColor(R.id.wi_cd_live, ContextCompat.getColor(tc, R.color.w_accent));
            v.setTextColor(R.id.wi_cd_soon, ContextCompat.getColor(tc, R.color.w_accent));
        } else if (ch.rainLevel > com.ecut.campus.data.RainForecast.NONE) {
            int bgColor = ContextCompat.getColor(tc, ClassWidget.PIG[idx]);
            int fgColor = TimetableView.courseFgColor(idx, night);
            boolean hasRight = !ch.tag.isEmpty() || ch.cdKind != WidgetDay.Chip.CD_NONE;
            int seed = (ch.name != null ? ch.name.hashCode() : 0) * 31 + idx;
            v.setImageViewBitmap(R.id.wi_bg, RainWeather.widgetChipBitmap(
                    c, bgColor, fgColor, night, ch.rainLevel, chipAlpha, hasRight, seed));
            v.setInt(R.id.wi_bg, "setColorFilter", 0);
            v.setInt(R.id.wi_bg, "setImageAlpha", 255);
            if (theme != ClassWidget.THEME_SYSTEM) {
                v.setTextColor(R.id.wi_name, ContextCompat.getColor(tc, R.color.w_ink));
                v.setTextColor(R.id.wi_line, ContextCompat.getColor(tc, R.color.w_chip_sub));
                v.setTextColor(R.id.wi_tag, ContextCompat.getColor(tc, R.color.w_accent));
                v.setTextColor(R.id.wi_cd_live, ContextCompat.getColor(tc, R.color.w_accent));
                v.setTextColor(R.id.wi_cd_soon, ContextCompat.getColor(tc, R.color.w_chip_sub));
            }
        } else if (theme == ClassWidget.THEME_SYSTEM) {
            v.setImageViewResource(R.id.wi_bg, ClassWidget.CHIP[idx]);
            if (chipAlpha < 255) v.setInt(R.id.wi_bg, "setImageAlpha", chipAlpha);
        } else {
            v.setImageViewResource(R.id.wi_bg, R.drawable.w_chip_shape);
            v.setInt(R.id.wi_bg, "setColorFilter", ContextCompat.getColor(tc, ClassWidget.PIG[idx]));
            v.setTextColor(R.id.wi_name, ContextCompat.getColor(tc, R.color.w_ink));
            v.setTextColor(R.id.wi_line, ContextCompat.getColor(tc, R.color.w_chip_sub));
            v.setTextColor(R.id.wi_tag, ContextCompat.getColor(tc, R.color.w_accent));
            v.setTextColor(R.id.wi_cd_live, ContextCompat.getColor(tc, R.color.w_accent));
            v.setTextColor(R.id.wi_cd_soon, ContextCompat.getColor(tc, R.color.w_chip_sub));
            if (chipAlpha < 255) v.setInt(R.id.wi_bg, "setImageAlpha", chipAlpha);
        }
        v.setOnClickFillInIntent(R.id.wi_root, new Intent());
        return v;
    }

    /** 区分课程与考试的倒计时文案（#155：考试显示「后开考 / 距结束」，避免出现「后上课」）。 */
    static String countdownFormat(boolean isExam, boolean live) {
        if (isExam) return live ? "距结束 %s" : "%s 后开考";
        return live ? "还剩 %s" : "%s 后上课";
    }

    /**
     * 倒计时：Chronometer 倒着走，基准 = 开机时钟 + 离下课/上课/开考还有多久。到点后由小组件的边界闹钟翻页。
     * 进行中「还剩 mm:ss / 距结束 mm:ss」朱砂色；下一项 60 分钟内「mm:ss 后上课 / mm:ss 后开考」。没有倒计时两个都藏起来。
     */
    private static void countdown(RemoteViews v, WidgetDay.Chip ch, long builtAt) {
        v.setViewVisibility(R.id.wi_cd_live, View.GONE);
        v.setViewVisibility(R.id.wi_cd_soon, View.GONE);
        v.setChronometer(R.id.wi_cd_live, SystemClock.elapsedRealtime(), null, false);
        v.setChronometer(R.id.wi_cd_soon, SystemClock.elapsedRealtime(), null, false);
        if (ch.cdKind == WidgetDay.Chip.CD_NONE || ch.cdMin < 0) return;
        boolean live = ch.cdKind == WidgetDay.Chip.CD_LEFT;
        int id = live ? R.id.wi_cd_live : R.id.wi_cd_soon;
        long target = ClassPlans.at(ClassPlans.midnight(builtAt), ch.cdMin);
        long base = SystemClock.elapsedRealtime() + Math.max(0L, target - System.currentTimeMillis());
        v.setChronometer(id, base, countdownFormat(ch.isExam, live), true);
        v.setChronometerCountDown(id, true);
        v.setViewVisibility(id, View.VISIBLE);
    }

    private static final class Factory implements RemoteViewsFactory {
        private final Context c;
        private final int appWidgetId, cap, level, theme, chipAlpha;
        private long builtAt;
        private List<WidgetDay.Chip> chips = new ArrayList<>();

        Factory(Context c, Uri data) {
            this.c = c;
            this.appWidgetId = parseWidgetId(data);
            this.cap = intParam(data, "cap", 2);
            this.level = intParam(data, "w", WidgetDay.WIDE);
            this.theme = intParam(data, "theme", ClassWidget.THEME_SYSTEM);
            this.chipAlpha = Math.max(0, Math.min(255, intParam(data, "ca", 255))); // 有背景图时课程条半透明
        }

        private static int parseWidgetId(Uri u) {
            if (u == null) return 0;
            try {
                String last = u.getLastPathSegment();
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
                builtAt = System.currentTimeMillis();
                chips = new ArrayList<>(ClassWidget.cardForWidget(c, appWidgetId, builtAt, cap, level).chips);
            } catch (Exception e) {
                chips = new ArrayList<>();
            }
        }

        @Override public void onDestroy() { chips.clear(); }

        @Override public int getCount() { return chips.size(); }

        @Override
        public RemoteViews getViewAt(int position) {
            if (position < 0 || position >= chips.size()) return new RemoteViews(c.getPackageName(), R.layout.widget_class_item);
            return item(c, chips.get(position), theme, chipAlpha, builtAt);
        }

        @Override public RemoteViews getLoadingView() { return null; }

        @Override public int getViewTypeCount() { return 1; }

        @Override public long getItemId(int position) { return position; }

        @Override public boolean hasStableIds() { return false; }
    }
}
