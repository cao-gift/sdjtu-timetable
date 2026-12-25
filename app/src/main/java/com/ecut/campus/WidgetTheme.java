package com.ecut.campus;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.DisplayMetrics;
import android.widget.RemoteViews;

import com.ecut.campus.data.WidgetLook;
import com.ecut.campus.data.WidgetStyle;

/**
 * 全部 8 款桌面小组件共用的统一外观渲染器：
 * 按全局或单实例（appWidgetId）配置，生成 6 种风格（纸墨白 / 纸墨黑 / 液态玻璃 / 奶油彩色 / 极简透明 / 自定义壁纸）
 * 的底板位图与高对比度前景色板。
 */
final class WidgetTheme {

    private WidgetTheme() {}

    static final class Resolved {
        WidgetStyle.Config config;
        WidgetStyle.ResolvedColors colors;
        Bitmap bgBitmap;
        int ink;
        int sub;
        int accent;
        int line;
        int chipAlpha;
        int itemTheme;
        boolean night;
        boolean darkText;
        boolean transparent;
        boolean compact;
        boolean hasPhoto;
    }

    static Resolved resolve(Context c, int appWidgetId, int[] sizeDp, int photoLong, float[] chipsBand) {
        WidgetStyle.Config cfg = WidgetPrefs.loadFor(c, appWidgetId);
        return resolveWithConfig(c, cfg, sizeDp, photoLong, chipsBand);
    }

    static Resolved resolveWithConfig(Context c, WidgetStyle.Config cfg, int[] sizeDp,
                                      int photoLong, float[] chipsBand) {
        return resolveWithConfig(c, cfg, sizeDp, photoLong, chipsBand, -1);
    }

    static Resolved resolveWithConfig(Context c, WidgetStyle.Config cfg, int[] sizeDp,
                                      int photoLong, float[] chipsBand, int maskOverride) {
        int appTheme = ClassWidget.theme(c);
        boolean sysNight = ClassWidget.isNight(c, appTheme);
        boolean hasPhoto = WidgetBg.active(c);
        WidgetStyle.ResolvedColors rc = WidgetStyle.resolveColors(cfg, sysNight, hasPhoto);

        Resolved r = new Resolved();
        r.config = cfg != null ? cfg : new WidgetStyle.Config();
        r.colors = rc;
        r.ink = rc.inkColor;
        r.sub = rc.subColor;
        r.accent = rc.accentColor;
        r.line = rc.lineColor;
        r.chipAlpha = rc.chipAlpha;
        r.night = rc.nightPalette;
        r.darkText = rc.darkText;
        r.transparent = rc.transparent;
        r.compact = r.config.density == WidgetStyle.DENSITY_COMPACT;
        r.itemTheme = r.night ? ClassWidget.THEME_NIGHT : ClassWidget.THEME_DAY;
        r.hasPhoto = false;

        int[] dp = (sizeDp != null && sizeDp.length >= 2) ? sizeDp : new int[]{250, 165};

        if (rc.usePhoto && photoLong > 0) {
            int mask = maskOverride >= 0 ? maskOverride : Prefs.widgetMask(c);
            WidgetBg.Look look = WidgetBg.compose(c, dp, sysNight, mask, photoLong, chipsBand, rc.cornerDp);
            if (look != null && look.bitmap != null) {
                r.bgBitmap = look.bitmap;
                r.hasPhoto = true;
                r.darkText = look.darkText;
                r.night = sysNight;
                r.itemTheme = sysNight ? ClassWidget.THEME_NIGHT : ClassWidget.THEME_DAY;
                r.ink = look.darkText ? ClassWidget.INK_ON_LIGHT : ClassWidget.INK_ON_DARK;
                r.sub = look.darkText ? ClassWidget.SUB_ON_LIGHT : ClassWidget.SUB_ON_DARK;
                r.accent = look.darkText ? ClassWidget.ACCENT_ON_LIGHT : ClassWidget.ACCENT_ON_DARK;
                r.line = look.darkText ? 0x22000000 : 0x2CFFFFFF;
                r.chipAlpha = ClassWidget.chipAlpha(c, look, r.itemTheme, sysNight);
                return r;
            }
        }

        if (!rc.transparent) {
            r.bgBitmap = drawCardBitmap(c, dp, rc, r.config.style == WidgetStyle.STYLE_GLASS);
        }
        return r;
    }

    /** 把解析好的统一底板应用到 RemoteViews 的背景 ImageView。 */
    static void applyBackground(RemoteViews rv, int bgViewId, Resolved r) {
        if (r == null || r.transparent || r.bgBitmap == null) {
            rv.setImageViewResource(bgViewId, android.R.color.transparent);
        } else {
            rv.setImageViewBitmap(bgViewId, r.bgBitmap);
        }
    }

    /** 按当前底板明暗为横向 ProgressBar 适配高对比度轨道与进度色（API 31+ 生效，旧版沿用 XML 主题色）。 */
    static void tintProgressBar(RemoteViews rv, int barId, Resolved r) {
        if (rv == null || r == null || android.os.Build.VERSION.SDK_INT < 31) return;
        int track = r.darkText ? 0x26000000 : 0x38FFFFFF;
        rv.setColorStateList(barId, "setProgressBackgroundTintList",
                android.content.res.ColorStateList.valueOf(track));
        rv.setColorStateList(barId, "setProgressTintList",
                android.content.res.ColorStateList.valueOf(r.accent));
    }

    /** 绘制自定义圆角、不透明度、纸墨描边或液态玻璃高光边缘的底板位图（长边 ≤ 360px 节省 IPC 与内存）。 */
    static Bitmap drawCardBitmap(Context c, int[] dpSize, WidgetStyle.ResolvedColors rc, boolean glassStyle) {
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        float d = dm.density;
        int wpx = Math.max(80, Math.round(dpSize[0] * d));
        int hpx = Math.max(40, Math.round(dpSize[1] * d));
        int[] cap = WidgetLook.fitBitmapCap(wpx, hpx, dm.widthPixels, dm.heightPixels);
        int[] fit = WidgetLook.fitLongSide(cap[0], cap[1], 360);
        int W = fit[0], H = fit[1];
        float s = W / (float) Math.max(1, wpx);
        float px = d * s;

        Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        float radius = rc.cornerDp * px;
        RectF full = new RectF(0, 0, W, H);

        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setStyle(Paint.Style.FILL);
        if (glassStyle && rc.effectiveOpacity > 0) {
            int topCol = rc.bgColor;
            int botAlpha = Math.max(0, ((topCol >>> 24) - 18));
            int botCol = (botAlpha << 24) | (topCol & 0x00FFFFFF);
            fill.setShader(new LinearGradient(0, 0, 0, H, topCol, botCol, Shader.TileMode.CLAMP));
        } else {
            fill.setColor(rc.bgColor);
        }
        cv.drawRoundRect(full, radius, radius, fill);

        if (glassStyle && rc.effectiveOpacity > 10) {
            Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
            sheen.setStyle(Paint.Style.STROKE);
            float shW = Math.max(1f, 0.9f * px);
            sheen.setStrokeWidth(shW);
            sheen.setColor(rc.darkText ? 0x66FFFFFF : 0x26FFFFFF);
            cv.drawLine(radius, shW, Math.max(radius, W - radius), shW, sheen);
        }

        if (rc.effectiveOpacity > 5 && (rc.strokeColor >>> 24) > 0) {
            Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
            stroke.setStyle(Paint.Style.STROKE);
            float sw = Math.max(1f, (glassStyle ? 1.2f : 0.85f) * px);
            stroke.setStrokeWidth(sw);
            stroke.setColor(rc.strokeColor);
            RectF inset = new RectF(sw / 2f, sw / 2f, W - sw / 2f, H - sw / 2f);
            cv.drawRoundRect(inset, Math.max(0, radius - sw / 2f), Math.max(0, radius - sw / 2f), stroke);
        }
        return out;
    }
}
