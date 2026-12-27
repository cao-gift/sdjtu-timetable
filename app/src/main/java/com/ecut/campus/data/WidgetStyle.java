package com.ecut.campus.data;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 桌面小组件统一外观与信息显示配置（纯 Java，无 Android 依赖，便于 JVM 单测）。
 *
 * 六种预设风格（遵循 DESIGN.md「刻度 Gauge / 纸墨 / 磨砂玻璃」气质）：
 * 0 = 纸墨白（米白底、近黑墨字、发丝细线）
 * 1 = 纸墨黑（深灰墨底、柔和暖白字、暗细线）
 * 2 = 液态玻璃（半透明底板、高光细描边）
 * 3 = 奶油彩色（暖米低饱和底板、柔和圆角）
 * 4 = 极简透明（无底板、清晰文字与轻量可读性保护）
 * 5 = 自定义壁纸（复用自选图片 + 遮罩浓度）
 */
public final class WidgetStyle {

    public static final int STYLE_PAPER_LIGHT = 0;
    public static final int STYLE_PAPER_DARK = 1;
    public static final int STYLE_GLASS = 2;
    public static final int STYLE_CREAM = 3;
    public static final int STYLE_TRANSPARENT = 4;
    public static final int STYLE_PHOTO = 5;
    public static final int STYLE_COUNT = 6;

    /** 透明风格文字深浅：0=跟随系统深浅色，1=浅色字（深色壁纸），2=深色字（浅色壁纸）。 */
    public static final int TEXT_TONE_AUTO = 0;
    public static final int TEXT_TONE_LIGHT = 1;
    public static final int TEXT_TONE_DARK = 2;

    /** 信息密度：0=标准，1=紧凑。 */
    public static final int DENSITY_NORMAL = 0;
    public static final int DENSITY_COMPACT = 1;

    /** 智能校园信息卡优先级策略：0=自动情境，1=考试优先，2=课表优先，3=作业优先。 */
    public static final int SMART_PRIO_AUTO = 0;
    public static final int SMART_PRIO_EXAM = 1;
    public static final int SMART_PRIO_CLASS = 2;
    public static final int SMART_PRIO_TODO = 3;

    public static final int OPACITY_MIN = 0;
    public static final int OPACITY_MAX = 100;
    public static final int OPACITY_DEFAULT = 100;

    public static final int CORNER_MIN = 6;
    public static final int CORNER_MAX = 28;
    public static final int CORNER_DEFAULT = 20;

    public static final String[] STYLE_NAMES = {
            "纸墨白", "纸墨黑", "液态玻璃", "奶油彩色", "极简透明", "自定义壁纸"
    };

    public static final String[] STYLE_DESCS = {
            "米白纸底、深墨文字、发丝细线",
            "深灰墨底、柔和暖白字、低眩光",
            "半透明底板、柔和通透、高光边缘",
            "暖米低饱和柔色、温和护眼",
            "无卡片底板、直接融入桌面壁纸",
            "自选相册照片、遮罩浓度无级可调"
    };

    public static final String[] SMART_PRIO_NAMES = {
            "自动情境", "考试优先", "课表优先", "作业优先"
    };

    private static final Pattern BUILDING_CN = Pattern.compile(
            "((?:无影山|长清|威海)?(?:[\\u4e00-\\u9fa5A-Za-z0-9]{1,8}?(?:教学楼|实验楼|综合楼|实训楼|办公楼|图书馆|体育馆|工程楼|信息楼|机电楼|交通楼|主楼|副楼|楼|馆|座|栋|区)))");
    private static final Pattern BUILDING_DASH = Pattern.compile("^([A-Za-z0-9]{1,4})\\s*[-—–]\\s*\\d+");
    private static final Pattern BUILDING_PREFIX = Pattern.compile("^([A-Za-z])\\d{3,4}\\b");

    private WidgetStyle() {}

    public static final class Config {
        public int style = STYLE_PAPER_LIGHT;
        public boolean followSystem = true;
        /** 背景不透明度 0..100（透明风格固定 0）。 */
        public int bgOpacity = OPACITY_DEFAULT;
        /** 卡片圆角 dp（6..28）。 */
        public int cornerDp = CORNER_DEFAULT;
        /** 透明风格文字深浅（TEXT_TONE_*）。 */
        public int transparentTextTone = TEXT_TONE_AUTO;
        /** 信息密度（DENSITY_NORMAL / DENSITY_COMPACT）。 */
        public int density = DENSITY_NORMAL;
        /** 显示开关。 */
        public boolean showRoom = true;
        public boolean showTeacher = false;
        public boolean showCourseCode = false;
        public boolean showExams = true;
        public boolean showTodos = true;
        public boolean hideFinished = true;
        public boolean hideSeat = false;
        public boolean autoTomorrowEvening = true;
        /** 智能校园信息卡优先级（SMART_PRIO_*）。 */
        public int smartPriority = SMART_PRIO_AUTO;
        /** 作业待办小组件可选课程过滤（空串=全部课程）。 */
        public String todoCourseFilter = "";
        /** #08 快捷工具箱自定义入口（逗号分隔 key）。 */
        public String toolboxActions = WidgetToolbox.DEFAULT_CSV;
        /** #03 空闲教室目标时段预设（WidgetFreeRoom.TARGET_*）。 */
        public int freeRoomTarget = WidgetFreeRoom.TARGET_NOW;
        /** #07 学期进度「距离毕业」目标日期（yyyy-MM-dd，可选）。 */
        public String graduationDate = "";

        public Config copy() {
            Config c = new Config();
            c.style = style;
            c.followSystem = followSystem;
            c.bgOpacity = bgOpacity;
            c.cornerDp = cornerDp;
            c.transparentTextTone = transparentTextTone;
            c.density = density;
            c.showRoom = showRoom;
            c.showTeacher = showTeacher;
            c.showCourseCode = showCourseCode;
            c.showExams = showExams;
            c.showTodos = showTodos;
            c.hideFinished = hideFinished;
            c.hideSeat = hideSeat;
            c.autoTomorrowEvening = autoTomorrowEvening;
            c.smartPriority = smartPriority;
            c.todoCourseFilter = todoCourseFilter;
            c.toolboxActions = toolboxActions;
            c.freeRoomTarget = freeRoomTarget;
            c.graduationDate = graduationDate;
            return c;
        }
    }

    /** 颜色解析结果（不含 Android 依赖）。 */
    public static final class ResolvedColors {
        public int bgColor;
        public int strokeColor;
        public int inkColor;
        public int subColor;
        public int accentColor;
        public int lineColor;
        public boolean darkText;
        public boolean nightPalette;
        public boolean transparent;
        public boolean usePhoto;
        public int effectiveOpacity;
        public int cornerDp;
        public int chipAlpha;
    }

    public static int clampStyle(int style) {
        return Math.max(0, Math.min(STYLE_COUNT - 1, style));
    }

    public static int clampOpacity(int opacity) {
        return Math.max(OPACITY_MIN, Math.min(OPACITY_MAX, opacity));
    }

    public static int clampCorner(int cornerDp) {
        return Math.max(CORNER_MIN, Math.min(CORNER_MAX, cornerDp));
    }

    public static int clampSmartPriority(int prio) {
        return Math.max(SMART_PRIO_AUTO, Math.min(SMART_PRIO_TODO, prio));
    }

    public static String styleName(int style) {
        return STYLE_NAMES[clampStyle(style)];
    }

    /** 按风格、深浅色与不透明度计算底板/描边/文字/分隔线色值。 */
    public static ResolvedColors resolveColors(Config cfg, boolean systemNight, boolean hasCustomPhoto) {
        Config c = cfg != null ? cfg : new Config();
        int style = clampStyle(c.style);
        if (style == STYLE_PHOTO && !hasCustomPhoto) {
            style = systemNight ? STYLE_PAPER_DARK : STYLE_PAPER_LIGHT;
        }
        ResolvedColors r = new ResolvedColors();
        r.cornerDp = clampCorner(c.cornerDp);
        r.usePhoto = (style == STYLE_PHOTO && hasCustomPhoto);
        r.transparent = (style == STYLE_TRANSPARENT);

        int op = clampOpacity(c.bgOpacity);
        if (style == STYLE_PAPER_LIGHT) {
            boolean night = c.followSystem && systemNight;
            r.nightPalette = night;
            r.darkText = !night;
            r.effectiveOpacity = op;
            int base = night ? 0x171716 : 0xF8F7F3;
            r.bgColor = withAlpha(base, op);
            r.strokeColor = night ? 0x26FFFFFF : 0x14000000;
            r.inkColor = night ? 0xFFECEAE4 : 0xFF111111;
            r.subColor = night ? 0xFFA2A099 : 0xFF5C5B55;
            r.accentColor = night ? 0xFFFF6A40 : 0xFFFF4A1C;
            r.lineColor = night ? 0x28FFFFFF : 0x1C000000;
            r.chipAlpha = op < 75 ? Math.max(175, Math.round(op * 2.55f)) : 255;
        } else if (style == STYLE_PAPER_DARK) {
            r.nightPalette = true;
            r.darkText = false;
            r.effectiveOpacity = op;
            r.bgColor = withAlpha(0x161615, op);
            r.strokeColor = 0x28FFFFFF;
            r.inkColor = 0xFFF2F0EA;
            r.subColor = 0xFFA6A49C;
            r.accentColor = 0xFFFF6A40;
            r.lineColor = 0x28FFFFFF;
            r.chipAlpha = op < 75 ? Math.max(185, Math.round(op * 2.55f)) : 255;
        } else if (style == STYLE_GLASS) {
            boolean night = c.followSystem && systemNight;
            r.nightPalette = night;
            r.darkText = !night;
            int effOp = Math.min(op, 86);
            if (op == OPACITY_DEFAULT) effOp = night ? 74 : 82;
            r.effectiveOpacity = effOp;
            r.bgColor = withAlpha(night ? 0x1B1B1D : 0xF5F4F0, effOp);
            r.strokeColor = night ? 0x38FFFFFF : 0xCCFFFFFF;
            r.inkColor = night ? 0xFFF2F1EC : 0xFF161618;
            r.subColor = night ? 0xFFB8B6AE : 0xFF55554F;
            r.accentColor = night ? 0xFFFF6A40 : 0xFFFF4A1C;
            r.lineColor = night ? 0x2AFFFFFF : 0x22000000;
            r.chipAlpha = night ? 215 : 225;
        } else if (style == STYLE_CREAM) {
            boolean night = c.followSystem && systemNight;
            r.nightPalette = night;
            r.darkText = !night;
            r.effectiveOpacity = op;
            r.bgColor = withAlpha(night ? 0x241F19 : 0xF5EDE0, op);
            r.strokeColor = night ? 0x28F2DFC6 : 0x227B5E3B;
            r.inkColor = night ? 0xFFF4ECDF : 0xFF2B2118;
            r.subColor = night ? 0xFFC2B29C : 0xFF74614C;
            r.accentColor = night ? 0xFFFF7A4D : 0xFFD94B20;
            r.lineColor = night ? 0x28F2DFC6 : 0x207B5E3B;
            r.chipAlpha = op < 80 ? Math.max(185, Math.round(op * 2.55f)) : 245;
        } else if (style == STYLE_TRANSPARENT) {
            boolean darkText;
            if (c.transparentTextTone == TEXT_TONE_LIGHT) darkText = false;
            else if (c.transparentTextTone == TEXT_TONE_DARK) darkText = true;
            else darkText = !systemNight;
            r.darkText = darkText;
            r.nightPalette = !darkText;
            r.effectiveOpacity = 0;
            r.bgColor = 0x00000000;
            r.strokeColor = 0x00000000;
            r.inkColor = darkText ? 0xFF111111 : 0xFFF7F6F2;
            r.subColor = darkText ? 0xDD3D3C38 : 0xE6E4E2DA;
            r.accentColor = darkText ? 0xFFD83A10 : 0xFFFF7A4D;
            r.lineColor = darkText ? 0x30000000 : 0x40FFFFFF;
            r.chipAlpha = 185;
        } else {
            // STYLE_PHOTO：最终深浅字由 WidgetBg.compose 按裁切图灰度覆盖
            r.nightPalette = systemNight;
            r.darkText = !systemNight;
            r.effectiveOpacity = op;
            r.bgColor = withAlpha(systemNight ? 0x1C1C1A : 0xF8F7F3, op);
            r.strokeColor = systemNight ? 0x26FFFFFF : 0x16000000;
            r.inkColor = systemNight ? 0xFFF4F3EE : 0xFF111111;
            r.subColor = systemNight ? 0xFFE2E0D8 : 0xFF3D3C38;
            r.accentColor = systemNight ? 0xFFFF8A5E : 0xFFD83A10;
            r.lineColor = systemNight ? 0x2AFFFFFF : 0x1C000000;
            r.chipAlpha = 210;
        }
        return r;
    }

    public static int withAlpha(int rgb24, int opacityPercent) {
        int a = Math.round(clampOpacity(opacityPercent) * 255f / 100f);
        return (a << 24) | (rgb24 & 0x00FFFFFF);
    }

    /** 提取教室所属教学楼/楼栋名，便于判断连续两节课是否跨楼。 */
    public static String buildingOf(String location) {
        if (location == null) return "";
        String s = location.trim();
        if (s.isEmpty()) return "";
        Matcher m = BUILDING_CN.matcher(s);
        if (m.find()) return m.group(1).trim();
        Matcher dm = BUILDING_DASH.matcher(s);
        if (dm.find()) return dm.group(1).trim() + "号楼";
        Matcher pm = BUILDING_PREFIX.matcher(s);
        if (pm.find()) return pm.group(1).toUpperCase(java.util.Locale.ROOT) + "楼";
        int sp = s.indexOf(' ');
        if (sp > 0) return s.substring(0, sp).trim();
        return "";
    }

    /**
     * 比较两节课教室差异：
     * - 同教室或任一方为空 → ""
     * - 不同教学楼 → "需换楼"
     * - 同楼不同教室（或无法识别楼栋但教室不同） → "换教室"
     */
    public static String roomChangeHint(String prevLocation, String nextLocation) {
        String a = prevLocation == null ? "" : prevLocation.trim();
        String b = nextLocation == null ? "" : nextLocation.trim();
        if (a.isEmpty() || b.isEmpty() || a.equalsIgnoreCase(b)) return "";
        String ba = buildingOf(a);
        String bb = buildingOf(b);
        if (!ba.isEmpty() && !bb.isEmpty() && !ba.equalsIgnoreCase(bb)) {
            return "需换楼";
        }
        return "换教室";
    }
}
