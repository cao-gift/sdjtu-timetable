package com.ecut.campus;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.ecut.campus.data.CourseTodo;
import com.ecut.campus.data.Dates;
import com.ecut.campus.data.Timetable;
import com.ecut.campus.data.TimetableStore;
import com.ecut.campus.data.WidgetDay;
import com.ecut.campus.data.WidgetExam;
import com.ecut.campus.data.WidgetExamList;
import com.ecut.campus.data.WidgetFreeRoom;
import com.ecut.campus.data.WidgetLook;
import com.ecut.campus.data.WidgetProgress;
import com.ecut.campus.data.WidgetSmartCard;
import com.ecut.campus.data.WidgetStyle;
import com.ecut.campus.data.WidgetTermProgress;
import com.ecut.campus.data.WidgetTimeline;
import com.ecut.campus.data.WidgetTodo;
import com.ecut.campus.data.WidgetTomorrow;
import com.ecut.campus.data.WidgetToolbox;
import com.ecut.campus.data.WidgetWeatherTravel;
import com.ecut.campus.view.RulerDialView;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * 桌面小组件实时预览与统一外观中心（Gauge / 纸墨规范）：
 * - 全部 8 款小组件真实数据实时预览 + 一键添加至桌面；
 * - 6 种统一风格（纸墨白/黑、液态玻璃、奶油彩色、极简透明、自定义壁纸）+ 不透明度/圆角/遮罩刻度尺；
 * - 信息显示开关 + 已添加实例独立覆盖（单个小组件可设透明/深色/指定课程互不影响）；
 * - 刷新状态与后台运行诊断。
 */
public final class WidgetCenterActivity extends AppCompatActivity {

    static final String EXTRA_INSTANCE_ID = "instance_id";
    static final String EXTRA_INSTANCE_TITLE = "instance_title";
    static final String EXTRA_INITIAL_TAB = "initial_tab";

    private static final String[] WIDGET_KEYS = {
            "smart", "todo", "freeroom", "tomorrow", "examlist", "term", "toolbox", "timeline", "weather",
            "class", "week", "countdown", "progress", "exam"
    };
    private static final String[] WIDGET_TITLES = {
            "智能校园卡", "作业待办", "空闲教室", "明日课表", "近期考试", "学期进度", "快捷工具箱", "课程时间轴", "天气出行",
            "今日课程", "本周课表", "下节倒计时", "今日进度", "考试倒计时"
    };
    private static final String[] WIDGET_SIZES = {
            "4×2 旗舰", "4×2 清单", "4×2 实时", "4×2 明日", "4×2 列表", "2×2/4×1", "4×1/4×2", "4×4 时间轴", "4×2 出行",
            "4×2 / 2×2", "4×4 网格", "2×2 仪表", "4×1 刻度", "2×2 / 4×2"
    };
    private static final Class<?>[] WIDGET_PROVIDERS = {
            SmartCampusWidget.class, TodoListWidget.class, FreeRoomWidget.class, TomorrowWidget.class,
            ExamListWidget.class, TermProgressWidget.class, ToolboxWidget.class, TimelineWidget.class,
            WeatherTravelWidget.class, ClassWidget.class, WeekGridWidget.class, CountdownWidget.class,
            DayProgressWidget.class, ExamCountdownWidget.class
    };

    private int instanceId = 0;
    private int selectedTab = 0;
    private int previewBackdropMode = 0; // 0 = 浅壁纸, 1 = 暗壁纸, 2 = 格子底
    private int previewMask = -1;
    private WidgetStyle.Config cfg;

    private FrameLayout wallpaperBox;
    private FrameLayout previewHost;
    private LinearLayout backdropToggleRow;
    private LinearLayout tabStrip;
    private LinearLayout styleGrid;
    private LinearLayout extraStyleBox;
    private LinearLayout placedCard;
    private TextView previewCaption, pinBtn, refreshSub;
    private TextView densityRowSub, densityRowTrail, smartRowSub, todoFilterRowSub,
            freeRoomRowSub, favRoomsRowSub, toolboxRowSub, gradRowSub;
    private MaterialSwitch swShowRoom, swShowTeacher, swShowCourseCode, swShowExams,
            swShowTodos, swHideFinished, swHideSeat, swAutoTomorrow;
    private boolean syncingSwitches;

    static Intent intent(Context c) {
        return new Intent(c, WidgetCenterActivity.class);
    }

    static Intent intentForInstance(Context c, int appWidgetId, String title, int tabIdx) {
        return new Intent(c, WidgetCenterActivity.class)
                .putExtra(EXTRA_INSTANCE_ID, appWidgetId)
                .putExtra(EXTRA_INSTANCE_TITLE, title)
                .putExtra(EXTRA_INITIAL_TAB, tabIdx);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        G.init(this);
        instanceId = getIntent() == null ? 0 : getIntent().getIntExtra(EXTRA_INSTANCE_ID, 0);
        selectedTab = getIntent() == null ? 0 : Math.max(0, Math.min(WIDGET_KEYS.length - 1,
                getIntent().getIntExtra(EXTRA_INITIAL_TAB, 0)));
        String instTitle = getIntent() == null ? "" : getIntent().getStringExtra(EXTRA_INSTANCE_TITLE);
        cfg = instanceId > 0 ? WidgetPrefs.loadFor(this, instanceId) : WidgetPrefs.loadGlobal(this);

        boolean singleMode = instanceId > 0;
        LinearLayout col = Ui.page(this, singleMode ? "小组件中心" : "设置",
                singleMode ? ("独立外观 · " + (instTitle == null ? "#" + instanceId : instTitle)) : "桌面小组件中心",
                singleMode
                        ? "此实例的风格、透明度与显示设置独立生效，不影响其他桌面组件"
                        : "14 款纸墨仪表小组件 · 统一外观、实时预览与独立配置");

        // 1. 实时预览区
        Ui.label(this, col, singleMode ? "INSTANCE PREVIEW · 实例预览" : "LIVE PREVIEW · 实时数据预览");
        LinearLayout previewCard = Ui.card(this, col);
        LinearLayout previewPad = new LinearLayout(this);
        previewPad.setOrientation(LinearLayout.VERTICAL);
        previewPad.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14));
        previewCard.addView(previewPad, new LinearLayout.LayoutParams(-1, -2));

        if (!singleMode) {
            HorizontalScrollView hsv = new HorizontalScrollView(this);
            hsv.setHorizontalScrollBarEnabled(false);
            tabStrip = new LinearLayout(this);
            tabStrip.setOrientation(LinearLayout.HORIZONTAL);
            hsv.addView(tabStrip);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
            hlp.bottomMargin = Ui.dp(this, 12);
            previewPad.addView(hsv, hlp);
            renderTabStrip();
        }

        previewBackdropMode = G.NIGHT ? 1 : 0;
        previewMask = Prefs.widgetMask(this);

        // 预览背景模拟桌面壁纸，支持切换浅壁纸 / 暗壁纸 / 棋盘格直观感受透明与玻璃效果
        backdropToggleRow = new LinearLayout(this);
        backdropToggleRow.setOrientation(LinearLayout.HORIZONTAL);
        backdropToggleRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams btlp = new LinearLayout.LayoutParams(-1, -2);
        btlp.bottomMargin = Ui.dp(this, 8);
        previewPad.addView(backdropToggleRow, btlp);

        wallpaperBox = new FrameLayout(this);
        wallpaperBox.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14));
        previewHost = new FrameLayout(this);
        wallpaperBox.addView(previewHost, new FrameLayout.LayoutParams(-1, -2));
        previewPad.addView(wallpaperBox, new LinearLayout.LayoutParams(-1, -2));
        renderBackdropToggle();
        applyPreviewBackdrop();

        LinearLayout actionBar = new LinearLayout(this);
        actionBar.setOrientation(LinearLayout.HORIZONTAL);
        actionBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
        alp.topMargin = Ui.dp(this, 12);
        previewPad.addView(actionBar, alp);

        previewCaption = new TextView(this);
        previewCaption.setTypeface(Typeface.MONOSPACE);
        previewCaption.setTextSize(11.5f);
        previewCaption.setTextColor(G.SUB);
        actionBar.addView(previewCaption, new LinearLayout.LayoutParams(0, -2, 1f));

        if (!singleMode) {
            pinBtn = Ui.button(this, "添加到桌面", true, v -> {
                Intent i = PinWidgetActivity.intent(this)
                        .putExtra(PinWidgetActivity.EXTRA_WIDGET, WIDGET_KEYS[selectedTab]);
                startActivity(i);
            });
            pinBtn.setMinHeight(Ui.dp(this, 40));
            pinBtn.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
            actionBar.addView(pinBtn);
        } else if (WidgetPrefs.hasInstanceOverride(this, instanceId)) {
            TextView resetBtn = Ui.button(this, "恢复跟随全局", false, v -> {
                WidgetPrefs.clearInstanceOverride(this, instanceId);
                cfg = WidgetPrefs.loadFor(this, instanceId);
                ClassWidget.updateAll(getApplicationContext());
                GaugeNotice.show(this, "已恢复跟随全局外观");
                v.setVisibility(View.GONE);
                refreshAllInPlace();
            });
            resetBtn.setMinHeight(Ui.dp(this, 40));
            resetBtn.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
            actionBar.addView(resetBtn);
        }

        // 2. 六种外观风格
        Ui.label(this, col, "STYLE · 六种外观风格");
        LinearLayout styleCard = Ui.card(this, col);
        LinearLayout stylePad = new LinearLayout(this);
        stylePad.setOrientation(LinearLayout.VERTICAL);
        stylePad.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 16));
        styleCard.addView(stylePad, new LinearLayout.LayoutParams(-1, -2));

        styleGrid = new LinearLayout(this);
        styleGrid.setOrientation(LinearLayout.VERTICAL);
        stylePad.addView(styleGrid, new LinearLayout.LayoutParams(-1, -2));

        extraStyleBox = new LinearLayout(this);
        extraStyleBox.setOrientation(LinearLayout.VERTICAL);
        stylePad.addView(extraStyleBox, new LinearLayout.LayoutParams(-1, -2));

        // 3. 信息显示与智能规则
        Ui.label(this, col, "DISPLAY · 信息显示与交互");
        LinearLayout dispCard = Ui.card(this, col);
        swShowRoom = addSwitchRow(dispCard, "01", "显示上课教室", "隐藏后仅显示课程名与时间", cfg.showRoom, v -> {
            cfg.showRoom = v;
            commitConfig();
        });
        swShowTeacher = addSwitchRow(dispCard, "02", "显示任课教师", "在宽尺寸课程条中附加教师姓名", cfg.showTeacher, v -> {
            cfg.showTeacher = v;
            commitConfig();
        });
        swShowCourseCode = addSwitchRow(dispCard, "03", "显示课程编号", "在课程名后附加 [课程号]", cfg.showCourseCode, v -> {
            cfg.showCourseCode = v;
            commitConfig();
        });
        swShowExams = addSwitchRow(dispCard, "04", "融合考试安排", "在今日课程、整周课表与智能卡中优先显示考试", cfg.showExams, v -> {
            cfg.showExams = v;
            commitConfig();
        });
        swShowTodos = addSwitchRow(dispCard, "05", "显示作业待办", "在课程条与智能卡底部显示临近截止作业", cfg.showTodos, v -> {
            cfg.showTodos = v;
            commitConfig();
        });
        swHideFinished = addSwitchRow(dispCard, "06", "隐藏已结束课程", "今日课程小组件只保留尚未下课的课程", cfg.hideFinished, v -> {
            cfg.hideFinished = v;
            commitConfig();
        });
        swHideSeat = addSwitchRow(dispCard, "07", "隐藏考试座位号", "桌面展示考场时隐藏具体座位号，保护隐私", cfg.hideSeat, v -> {
            cfg.hideSeat = v;
            commitConfig();
        });
        swAutoTomorrow = addSwitchRow(dispCard, "08", "今日课毕自动预告明天", "今天课程全部上完后在今日课程卡预告明日安排", cfg.autoTomorrowEvening, v -> {
            cfg.autoTomorrowEvening = v;
            commitConfig();
        });

        View rDensity = Ui.row(this, dispCard, "09", "信息密度",
                cfg.density == WidgetStyle.DENSITY_COMPACT ? "紧凑（可多显示 1 条内容）" : "标准（舒展易读）",
                cfg.density == WidgetStyle.DENSITY_COMPACT ? "紧凑" : "标准",
                v -> {
                    cfg.density = cfg.density == WidgetStyle.DENSITY_COMPACT
                            ? WidgetStyle.DENSITY_NORMAL : WidgetStyle.DENSITY_COMPACT;
                    commitConfig();
                    refreshConfigRows();
                });
        densityRowSub = findSubText(rDensity);
        densityRowTrail = findTrailText(rDensity);

        View rSmart = Ui.row(this, dispCard, "10", "智能校园卡优先级",
                "当前：" + WidgetStyle.SMART_PRIO_NAMES[WidgetStyle.clampSmartPriority(cfg.smartPriority)],
                "›",
                v -> GaugeDialog.pickList(this, "SMART · 情境优先级", "选择智能校园信息卡的优先展示策略",
                        WidgetStyle.SMART_PRIO_NAMES, cfg.smartPriority, w -> {
                            cfg.smartPriority = w;
                            commitConfig();
                            refreshConfigRows();
                        }));
        smartRowSub = findSubText(rSmart);

        View rTodo = Ui.row(this, dispCard, "11", "作业清单课程筛选",
                cfg.todoCourseFilter.isEmpty() ? "全部课程待办" : ("仅显示「" + cfg.todoCourseFilter + "」"),
                "›",
                v -> pickTodoCourseFilter());
        todoFilterRowSub = findSubText(rTodo);

        View rFreeRoom = Ui.row(this, dispCard, "12", "空闲教室目标时段",
                WidgetFreeRoom.TARGET_LABELS[Math.max(0, Math.min(WidgetFreeRoom.TARGET_LABELS.length - 1, cfg.freeRoomTarget))],
                "›",
                v -> GaugeDialog.pickList(this, "ROOMS · 目标时段", "空闲教室小组件默认筛选连空时段",
                        WidgetFreeRoom.TARGET_LABELS, cfg.freeRoomTarget, w -> {
                            cfg.freeRoomTarget = w;
                            commitConfig();
                            refreshConfigRows();
                        }));
        freeRoomRowSub = findSubText(rFreeRoom);

        View rFav = Ui.row(this, dispCard, "13", "收藏常用教室",
                formatFavSummary(),
                "›",
                v -> editFavoriteRooms());
        favRoomsRowSub = findSubText(rFav);

        View rToolbox = Ui.row(this, dispCard, "14", "快捷工具箱入口",
                formatToolboxSummary(),
                "›",
                v -> pickToolboxActions());
        toolboxRowSub = findSubText(rToolbox);

        View rGrad = Ui.row(this, dispCard, "15", "毕业倒计时日期",
                Dates.valid(cfg.graduationDate) ? cfg.graduationDate.replace('-', '.') : "未设置（用于学期进度「距离毕业」模式）",
                "›",
                v -> pickGraduationDate());
        gradRowSub = findSubText(rGrad);

        // 4. 已添加的小组件（支持单实例独立配置）
        if (!singleMode) {
            Ui.label(this, col, "PLACED · 已添加的桌面组件（点按可独立配置）");
            placedCard = Ui.card(this, col);
            renderPlacedWidgets();

            Ui.label(this, col, "STATUS · 刷新与后台诊断");
            LinearLayout statusCard = Ui.card(this, col);
            View r1 = Ui.row(this, statusCard, "01", "立即刷新全部小组件", buildRefreshStatus(), "↻", v -> {
                ClassWidget.updateAll(getApplicationContext());
                GaugeNotice.show(this, "已刷新全部桌面小组件");
                if (refreshSub != null) refreshSub.setText(buildRefreshStatus());
            });
            refreshSub = findSubText(r1);
            Ui.row(this, statusCard, "02", "后台运行诊断", BgAllow.status(this), "›", v -> BgAllow.show(this));
            Ui.row(this, statusCard, "03", "手动添加教程", "vivo / 小米 / 华为等系统添加步骤", "›",
                    v -> GaugeDialog.info(this, "GUIDE · 添加教程", "手动添加桌面小组件",
                            "1. 回到手机桌面，双指捏合或长按空白处\n"
                                    + "2. 点击「小组件」（vivo 叫「原子组件」）\n"
                                    + "3. 搜索「驴驴课表」\n"
                                    + "4. 选择心仪的小组件拖到桌面即可\n\n"
                                    + "添加后可回到本页为每个组件单独设置透明、深色或壁纸风格。",
                            "知道了", null, null));
        }

        renderStyleGrid();
        renderExtraStyleControls();
        renderPreview();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (tabStrip != null) renderTabStrip();
        if (placedCard != null) renderPlacedWidgets();
        if (refreshSub != null) refreshSub.setText(buildRefreshStatus());
    }

    @Override
    protected void onActivityResult(int req, int res, @Nullable Intent data) {
        super.onActivityResult(req, res, data);
        if (req == WidgetBg.REQ_PICK && res == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            GaugeNotice.show(this, "正在处理壁纸…");
            Context app = getApplicationContext();
            long generation = WidgetBg.beginImport();
            Bg.io(() -> {
                boolean ok = WidgetBg.importFrom(app, uri, generation, () -> {
                    cfg.style = WidgetStyle.STYLE_PHOTO;
                    if (instanceId > 0) WidgetPrefs.saveForInstance(app, instanceId, cfg);
                    else WidgetPrefs.saveGlobal(app, cfg);
                });
                if (ok) ClassWidget.updateAll(app);
                return ok;
            }, ok -> {
                if (isFinishing() || isDestroyed()) return;
                if (ok) {
                    renderStyleGrid();
                    renderExtraStyleControls();
                    renderPreview();
                    GaugeNotice.show(this, "自定义壁纸已应用");
                } else {
                    GaugeNotice.show(this, "无法读取该图片，请换一张重试");
                }
            });
        }
    }

    private void commitConfig() {
        if (instanceId > 0) WidgetPrefs.saveForInstance(this, instanceId, cfg);
        else WidgetPrefs.saveGlobal(this, cfg);
        ClassWidget.updateAll(getApplicationContext());
        renderPreview();
    }

    private void renderBackdropToggle() {
        if (backdropToggleRow == null) return;
        backdropToggleRow.removeAllViews();
        TextView cap = new TextView(this);
        cap.setText(R.string.text_widget_center_activity_cap);
        cap.setTypeface(Typeface.MONOSPACE);
        cap.setTextSize(10f);
        cap.setTextColor(G.MUTE);
        backdropToggleRow.addView(cap, new LinearLayout.LayoutParams(0, -2, 1f));

        String[] names = {"浅壁纸", "暗壁纸", "格纹"};
        for (int i = 0; i < names.length; i++) {
            final int mode = i;
            boolean on = previewBackdropMode == mode;
            TextView tv = new TextView(this);
            tv.setText(names[i]);
            tv.setTextSize(11f);
            tv.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tv.setTextColor(on ? G.ON_INK : G.SUB);
            tv.setGravity(Gravity.CENTER);
            tv.setMinHeight(Ui.dp(this, 36));
            tv.setPadding(Ui.dp(this, 10), Ui.dp(this, 7), Ui.dp(this, 10), Ui.dp(this, 7));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(Ui.dp(this, 10));
            bg.setColor(on ? G.INK : G.CHIP);
            tv.setBackground(bg);
            GaugeMotion.attachPress(tv, GaugeMotion.PRESS_CHIP);
            tv.setOnClickListener(v -> {
                if (previewBackdropMode == mode) return;
                v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                previewBackdropMode = mode;
                renderBackdropToggle();
                applyPreviewBackdrop();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.leftMargin = Ui.dp(this, 6);
            backdropToggleRow.addView(tv, lp);
        }
    }

    private void applyPreviewBackdrop() {
        if (wallpaperBox == null) return;
        if (previewBackdropMode == 2) {
            final int cell = Ui.dp(this, 12);
            final float rad = Ui.dp(this, 14);
            wallpaperBox.setBackground(new android.graphics.drawable.Drawable() {
                private final android.graphics.Paint p1 = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                private final android.graphics.Paint p2 = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                private final android.graphics.Path clip = new android.graphics.Path();
                private final android.graphics.RectF rect = new android.graphics.RectF();
                @Override public void draw(android.graphics.Canvas canvas) {
                    rect.set(getBounds());
                    clip.reset();
                    clip.addRoundRect(rect, rad, rad, android.graphics.Path.Direction.CW);
                    canvas.save();
                    canvas.clipPath(clip);
                    p1.setColor(G.NIGHT ? 0xFF222429 : 0xFFE3E1DA);
                    p2.setColor(G.NIGHT ? 0xFF191B20 : 0xFFD4D2CA);
                    canvas.drawRect(rect, p1);
                    for (int y = (int) rect.top; y < rect.bottom; y += cell) {
                        int row = (y - (int) rect.top) / cell;
                        for (int x = (int) rect.left; x < rect.right; x += cell) {
                            int col = (x - (int) rect.left) / cell;
                            if (((row + col) & 1) == 1) {
                                canvas.drawRect(x, y, x + cell, y + cell, p2);
                            }
                        }
                    }
                    canvas.restore();
                }
                @Override public void setAlpha(int alpha) {}
                @Override public void setColorFilter(android.graphics.ColorFilter colorFilter) {}
                @Override public int getOpacity() { return android.graphics.PixelFormat.OPAQUE; }
            });
        } else {
            int[] cols = previewBackdropMode == 1
                    ? new int[]{0xFF1F2229, 0xFF14171D}
                    : new int[]{0xFFDDD9D0, 0xFFC7CFD6};
            GradientDrawable wpBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, cols);
            wpBg.setCornerRadius(Ui.dp(this, 14));
            wallpaperBox.setBackground(wpBg);
        }
    }

    private void refreshConfigRows() {
        syncingSwitches = true;
        try {
            if (swShowRoom != null) swShowRoom.setChecked(cfg.showRoom);
            if (swShowTeacher != null) swShowTeacher.setChecked(cfg.showTeacher);
            if (swShowCourseCode != null) swShowCourseCode.setChecked(cfg.showCourseCode);
            if (swShowExams != null) swShowExams.setChecked(cfg.showExams);
            if (swShowTodos != null) swShowTodos.setChecked(cfg.showTodos);
            if (swHideFinished != null) swHideFinished.setChecked(cfg.hideFinished);
            if (swHideSeat != null) swHideSeat.setChecked(cfg.hideSeat);
            if (swAutoTomorrow != null) swAutoTomorrow.setChecked(cfg.autoTomorrowEvening);
        } finally {
            syncingSwitches = false;
        }
        if (densityRowSub != null) {
            densityRowSub.setText(cfg.density == WidgetStyle.DENSITY_COMPACT
                    ? "紧凑（可多显示 1 条内容）" : "标准（舒展易读）");
        }
        if (densityRowTrail != null) {
            densityRowTrail.setText(cfg.density == WidgetStyle.DENSITY_COMPACT ? "紧凑" : "标准");
        }
        if (smartRowSub != null) {
            smartRowSub.setText(smartRowSub.getContext().getString(R.string.text_widget_center_activity_smart_row_sub,
                    WidgetStyle.SMART_PRIO_NAMES[WidgetStyle.clampSmartPriority(cfg.smartPriority)]));
        }
        if (todoFilterRowSub != null) {
            todoFilterRowSub.setText(cfg.todoCourseFilter.isEmpty()
                    ? "全部课程待办" : ("仅显示「" + cfg.todoCourseFilter + "」"));
        }
        if (freeRoomRowSub != null) {
            freeRoomRowSub.setText(WidgetFreeRoom.TARGET_LABELS[Math.max(0,
                    Math.min(WidgetFreeRoom.TARGET_LABELS.length - 1, cfg.freeRoomTarget))]);
        }
        if (favRoomsRowSub != null) {
            favRoomsRowSub.setText(formatFavSummary());
        }
        if (toolboxRowSub != null) {
            toolboxRowSub.setText(formatToolboxSummary());
        }
        if (gradRowSub != null) {
            gradRowSub.setText(Dates.valid(cfg.graduationDate)
                    ? cfg.graduationDate.replace('-', '.') : "未设置（用于学期进度「距离毕业」模式）");
        }
    }

    private void refreshAllInPlace() {
        refreshConfigRows();
        renderTabStrip();
        renderStyleGrid();
        renderExtraStyleControls();
        renderPreview();
        if (placedCard != null) renderPlacedWidgets();
    }

    private void renderTabStrip() {
        if (tabStrip == null) return;
        tabStrip.removeAllViews();
        AppWidgetManager wm = AppWidgetManager.getInstance(this);
        for (int i = 0; i < WIDGET_TITLES.length; i++) {
            final int idx = i;
            boolean sel = idx == selectedTab;
            int placedN = wm == null ? 0 : ClassWidget.ids(this, wm, WIDGET_PROVIDERS[i]).length;
            TextView tv = new TextView(this);
            tv.setText(placedN > 0 ? (WIDGET_TITLES[i] + " · " + placedN) : WIDGET_TITLES[i]);
            tv.setTextSize(12.5f);
            tv.setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tv.setTextColor(sel ? G.ON_INK : G.SUB);
            tv.setPadding(Ui.dp(this, 12), Ui.dp(this, 7), Ui.dp(this, 12), Ui.dp(this, 7));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(Ui.dp(this, G.GLASS ? 18 : 6));
            bg.setColor(sel ? G.INK : G.CHIP);
            tv.setBackground(bg);
            GaugeMotion.attachPress(tv, GaugeMotion.PRESS_CHIP);
            tv.setOnClickListener(v -> {
                if (selectedTab == idx) return;
                v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                selectedTab = idx;
                renderTabStrip();
                renderPreview(true);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) lp.leftMargin = Ui.dp(this, 8);
            tabStrip.addView(tv, lp);
        }
        if (tabStrip.getParent() instanceof HorizontalScrollView && selectedTab < tabStrip.getChildCount()) {
            HorizontalScrollView hsv = (HorizontalScrollView) tabStrip.getParent();
            View selView = tabStrip.getChildAt(selectedTab);
            tabStrip.post(() -> {
                int targetX = Math.max(0, selView.getLeft() - (hsv.getWidth() - selView.getWidth()) / 2);
                if (GaugeMotion.enabled()) hsv.smoothScrollTo(targetX, 0);
                else hsv.scrollTo(targetX, 0);
            });
        }
    }

    private static final int[] STYLE_SWATCH_FILL = {
            0xFFF8F7F3, 0xFF1A1A18, 0xB8EEF2F7, 0xFFFAF3E6, 0x00000000, 0xFF7B8E9B
    };
    private static final int[] STYLE_SWATCH_STROKE = {
            0xFFCBC9C1, 0xFF42423D, 0xFF9FB0C2, 0xFFDCC7A3, 0xFF888882, 0xFF5A6C78
    };

    private void renderStyleGrid() {
        styleGrid.removeAllViews();
        for (int row = 0; row < 2; row++) {
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-1, -2);
            if (row > 0) llp.topMargin = Ui.dp(this, 8);
            styleGrid.addView(line, llp);

            for (int col = 0; col < 3; col++) {
                int st = row * 3 + col;
                boolean sel = cfg.style == st;
                LinearLayout tile = new LinearLayout(this);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setPadding(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10));
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(Ui.dp(this, G.GLASS ? 14 : 8));
                bg.setColor(sel ? G.INK : G.CHIP);
                if (!sel) bg.setStroke(Math.max(1, Ui.dp(this, 0.8f)), G.LINE);
                tile.setBackground(bg);

                LinearLayout topLine = new LinearLayout(this);
                topLine.setOrientation(LinearLayout.HORIZONTAL);
                topLine.setGravity(Gravity.CENTER_VERTICAL);

                View swatch = new View(this);
                GradientDrawable sbg = new GradientDrawable();
                sbg.setShape(GradientDrawable.OVAL);
                sbg.setColor(STYLE_SWATCH_FILL[st]);
                sbg.setStroke(Math.max(1, Ui.dp(this, 1.2f)),
                        sel ? G.alpha(G.ON_INK, 180) : STYLE_SWATCH_STROKE[st]);
                swatch.setBackground(sbg);
                LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(Ui.dp(this, 10), Ui.dp(this, 10));
                swLp.setMarginEnd(Ui.dp(this, 6));
                topLine.addView(swatch, swLp);

                TextView name = new TextView(this);
                name.setText(WidgetStyle.STYLE_NAMES[st]);
                name.setTextSize(12.5f);
                name.setMaxLines(1);
                name.setEllipsize(TextUtils.TruncateAt.END);
                name.setTypeface(Typeface.DEFAULT_BOLD);
                name.setTextColor(sel ? G.ON_INK : G.INK);
                topLine.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
                tile.addView(topLine);

                TextView tag = new TextView(this);
                tag.setText(String.format(Locale.US, "0%d", st + 1));
                tag.setTypeface(Typeface.MONOSPACE);
                tag.setTextSize(10f);
                tag.setTextColor(sel ? G.alpha(G.ON_INK, 180) : G.MUTE);
                tag.setPadding(0, Ui.dp(this, 3), 0, 0);
                tile.addView(tag);
                GaugeMotion.attachPress(tile, GaugeMotion.PRESS_CARD);
                tile.setOnClickListener(v -> {
                    if (st == WidgetStyle.STYLE_PHOTO && !WidgetBg.active(this)) {
                        WidgetBg.pick(this);
                        return;
                    }
                    cfg.style = st;
                    commitConfig();
                    renderStyleGrid();
                    renderExtraStyleControls();
                });

                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
                if (col > 0) tlp.leftMargin = Ui.dp(this, 8);
                line.addView(tile, tlp);
            }
        }
    }

    private void renderExtraStyleControls() {
        extraStyleBox.removeAllViews();

        // 当前风格说明
        TextView desc = new TextView(this);
        desc.setText(WidgetStyle.STYLE_DESCS[WidgetStyle.clampStyle(cfg.style)]);
        desc.setTextSize(12f);
        desc.setTextColor(G.SUB);
        desc.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 4));
        extraStyleBox.addView(desc);

        // 自定义壁纸：选图 + 遮罩刻度
        if (cfg.style == WidgetStyle.STYLE_PHOTO) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            rlp.topMargin = Ui.dp(this, 8);
            extraStyleBox.addView(row, rlp);

            TextView pickBtn = Ui.button(this, WidgetBg.active(this) ? "更换壁纸图片" : "选择壁纸图片", true,
                    v -> WidgetBg.pick(this));
            pickBtn.setMinHeight(Ui.dp(this, 40));
            row.addView(pickBtn, new LinearLayout.LayoutParams(0, -2, 1f));

            if (WidgetBg.active(this)) {
                TextView clearBtn = Ui.button(this, "清除图片", false, v -> {
                    WidgetBg.clear(this, true);
                    cfg.style = WidgetStyle.STYLE_PAPER_LIGHT;
                    commitConfig();
                    renderStyleGrid();
                    renderExtraStyleControls();
                });
                clearBtn.setMinHeight(Ui.dp(this, 40));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
                clp.leftMargin = Ui.dp(this, 8);
                clearBtn.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
                row.addView(clearBtn, clp);
            }

            addDialSection(extraStyleBox, "MASK · 壁纸遮罩浓度", Prefs.widgetMask(this),
                    WidgetLook.MASK_MIN, WidgetLook.MASK_MAX, "%",
                    val -> {
                        previewMask = val;
                        renderPreview();
                    },
                    val -> {
                        previewMask = val;
                        Prefs.setWidgetMask(this, val);
                        ClassWidget.updateAll(getApplicationContext());
                        renderPreview();
                    });
        } else if (cfg.style == WidgetStyle.STYLE_TRANSPARENT) {
            // 极简透明：文字深浅选择
            com.ecut.campus.view.GaugeSegmentBar toneSeg = new com.ecut.campus.view.GaugeSegmentBar(this);
            toneSeg.setStyle(12f, false, true, 6);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 42));
            slp.topMargin = Ui.dp(this, 8);
            extraStyleBox.addView(toneSeg, slp);
            String[] tones = {"自动文字色", "浅色字（暗壁纸）", "深色字（亮壁纸）"};
            toneSeg.setItems(tones, cfg.transparentTextTone, (v, tone) -> {
                cfg.transparentTextTone = tone;
                commitConfig();
            });
        } else {
            // 非透明/非壁纸风格：背景不透明度刻度尺
            addDialSection(extraStyleBox, "OPACITY · 背景不透明度", cfg.bgOpacity,
                    20, 100, "%",
                    val -> {
                        cfg.bgOpacity = val;
                        renderPreview();
                    },
                    val -> {
                        cfg.bgOpacity = val;
                        commitConfig();
                    });
        }

        // 所有非透明风格：圆角刻度尺
        if (cfg.style != WidgetStyle.STYLE_TRANSPARENT) {
            addDialSection(extraStyleBox, "RADIUS · 卡片圆角", cfg.cornerDp,
                    WidgetStyle.CORNER_MIN, WidgetStyle.CORNER_MAX, "dp",
                    val -> {
                        cfg.cornerDp = val;
                        renderPreview();
                    },
                    val -> {
                        cfg.cornerDp = val;
                        commitConfig();
                    });
        }

        // 纸墨白/液态玻璃/奶油彩色支持「跟随系统深浅色」
        if (cfg.style == WidgetStyle.STYLE_PAPER_LIGHT
                || cfg.style == WidgetStyle.STYLE_GLASS
                || cfg.style == WidgetStyle.STYLE_CREAM) {
            LinearLayout fRow = new LinearLayout(this);
            fRow.setOrientation(LinearLayout.HORIZONTAL);
            fRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-1, -2);
            flp.topMargin = Ui.dp(this, 10);
            extraStyleBox.addView(fRow, flp);

            TextView ft = new TextView(this);
            ft.setText("跟随系统深浅色");
            ft.setTextSize(13.5f);
            ft.setTextColor(G.INK);
            fRow.addView(ft, new LinearLayout.LayoutParams(0, -2, 1f));

            MaterialSwitch sw = new MaterialSwitch(this);
            sw.setChecked(cfg.followSystem);
            sw.setOnCheckedChangeListener((b, on) -> {
                cfg.followSystem = on;
                commitConfig();
            });
            fRow.addView(sw);
        }
    }

    private void addDialSection(LinearLayout parent, String label, int current, int min, int max, String unit,
                                RulerDialView.OnValueChanged onDrag, RulerDialView.OnValueChanged onSettle) {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
        hlp.topMargin = Ui.dp(this, 12);
        parent.addView(head, hlp);

        TextView lt = new TextView(this);
        lt.setText(label);
        lt.setTypeface(Typeface.MONOSPACE);
        lt.setTextSize(10.5f);
        lt.setTextColor(G.MUTE);
        head.addView(lt, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView vt = new TextView(this);
        vt.setText(vt.getContext().getString(R.string.text_value_with_unit, current, unit));
        vt.setTypeface(Typeface.MONOSPACE);
        vt.setTextSize(12f);
        vt.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        vt.setTextColor(G.INK);
        head.addView(vt);

        RulerDialView dial = new RulerDialView(this);
        dial.setCompact(true);
        int span = max - min;
        int major = span >= 50 ? 10 : 5;
        int mid = span >= 50 ? 5 : 2;
        dial.configureScaled(min, max, current, 1, mid, major, unit);
        dial.setOnValueChanged(v -> {
            vt.setText(vt.getContext().getString(R.string.text_value_with_unit, v, unit));
            if (onDrag != null) onDrag.onChanged(v);
        });
        dial.setOnValueSettled(v -> {
            vt.setText(vt.getContext().getString(R.string.text_value_with_unit, v, unit));
            if (onSettle != null) onSettle.onChanged(v);
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, -2);
        dlp.topMargin = Ui.dp(this, 4);
        parent.addView(dial, dlp);
    }

    private void renderPreview() {
        renderPreview(false);
    }

    private void renderPreview(boolean animateTransition) {
        previewHost.removeAllViews();
        if (animateTransition && GaugeMotion.enabled()) {
            previewHost.animate().cancel();
            previewHost.setAlpha(0.55f);
            previewHost.setScaleX(0.985f);
            previewHost.setScaleY(0.985f);
            previewHost.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(GaugeMotion.DUR_STANDARD)
                    .setInterpolator(GaugeMotion.EASE_OUT)
                    .start();
        }
        previewCaption.setText(previewCaption.getContext().getString(R.string.text_widget_center_activity_preview_caption,
                WIDGET_TITLES[selectedTab],
                WIDGET_SIZES[selectedTab],
                WidgetStyle.styleName(cfg.style)));

        long now = System.currentTimeMillis();
        String key = WIDGET_KEYS[selectedTab];

        if ("week".equals(key)) {
            ImageView iv = new ImageView(this);
            Bitmap bmp = WeekGridWidget.drawPreview(this, cfg, new int[]{300, 250}, previewMask);
            iv.setImageBitmap(bmp);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setAdjustViewBounds(true);
            previewHost.addView(iv, new FrameLayout.LayoutParams(-1, Ui.dp(this, 240)));
            return;
        }
        if ("term".equals(key)) {
            LinearLayout pair = new LinearLayout(this);
            pair.setOrientation(LinearLayout.VERTICAL);
            pair.setGravity(Gravity.CENTER_HORIZONTAL);
            int mode = instanceId > 0 ? WidgetPrefs.termMode(this, instanceId) : WidgetTermProgress.MODE_TERM;
            ImageView ring = new ImageView(this);
            ring.setImageBitmap(TermProgressWidget.drawPreview(this, cfg, new int[]{165, 165}, mode, previewMask));
            ring.setScaleType(ImageView.ScaleType.FIT_CENTER);
            pair.addView(ring, new LinearLayout.LayoutParams(Ui.dp(this, 165), Ui.dp(this, 165)));

            ImageView bar = new ImageView(this);
            bar.setImageBitmap(TermProgressWidget.drawPreview(this, cfg, new int[]{300, 62}, mode, previewMask));
            bar.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 62));
            blp.topMargin = Ui.dp(this, 10);
            pair.addView(bar, blp);
            previewHost.addView(pair, new FrameLayout.LayoutParams(-1, -2));
            return;
        }

        int targetH = "progress".equals(key) ? 74
                : ("timeline".equals(key) ? 236
                : ("countdown".equals(key) || "exam".equals(key) ? 148 : 164));
        int[] dp = new int[]{"countdown".equals(key) || "exam".equals(key) ? 168 : 290, targetH};
        WidgetTheme.Resolved tr = WidgetTheme.resolveWithConfig(this, cfg, dp, 640, null, previewMask);

        FrameLayout card = new FrameLayout(this);
        if (!tr.transparent && tr.bgBitmap != null) {
            ImageView bg = new ImageView(this);
            bg.setImageBitmap(tr.bgBitmap);
            bg.setScaleType(ImageView.ScaleType.FIT_XY);
            card.addView(bg, new FrameLayout.LayoutParams(-1, -1));
        }

        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setPadding(Ui.dp(this, 14), Ui.dp(this, 11), Ui.dp(this, 14), Ui.dp(this, 11));
        card.addView(inner, new FrameLayout.LayoutParams(-1, -1));

        if ("smart".equals(key)) {
            renderSmartPreview(inner, tr, now);
        } else if ("todo".equals(key)) {
            renderTodoPreview(inner, tr, now);
        } else if ("freeroom".equals(key)) {
            renderFreeRoomPreview(inner, tr, now);
        } else if ("tomorrow".equals(key)) {
            renderTomorrowPreview(inner, tr, now);
        } else if ("examlist".equals(key)) {
            renderExamListPreview(inner, tr, now);
        } else if ("toolbox".equals(key)) {
            renderToolboxPreview(inner, tr);
        } else if ("timeline".equals(key)) {
            renderTimelinePreview(inner, tr, now);
        } else if ("weather".equals(key)) {
            renderWeatherPreview(inner, tr, now);
        } else if ("countdown".equals(key)) {
            renderCountdownPreview(inner, tr, now);
        } else if ("progress".equals(key)) {
            renderProgressPreview(inner, tr, now);
        } else if ("exam".equals(key)) {
            renderExamPreview(inner, tr, now);
        } else {
            renderClassPreview(inner, tr, now);
        }

        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                "countdown".equals(key) || "exam".equals(key) ? Ui.dp(this, 178) : -1,
                Ui.dp(this, targetH));
        clp.gravity = Gravity.CENTER_HORIZONTAL;
        previewHost.addView(card, clp);
    }

    private void renderSmartPreview(LinearLayout inner, WidgetTheme.Resolved tr, long now) {
        WidgetSmartCard.Snapshot s = SmartCampusWidget.buildSnapshot(this, cfg, now);
        addHeaderRow(inner, s.headerLeft, s.headerRight, tr.sub, s.urgent ? tr.accent : tr.sub);
        addMonoLine(inner, s.statusBadge, 10.5f, s.urgent ? tr.accent : tr.sub, true, 5);

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.HORIZONTAL);
        mid.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        addText(left, s.mainTitle, 16f, tr.ink, true, 1);
        addText(left, s.mainSub, 11.5f, tr.sub, false, 1);
        mid.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView rd = new TextView(this);
        rd.setText(s.readout);
        rd.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        rd.setTextSize(20f);
        rd.setTextColor(s.urgent ? tr.accent : tr.ink);
        mid.addView(rd);
        inner.addView(mid, new LinearLayout.LayoutParams(-1, 0, 1f));

        if (!s.footer.isEmpty()) addMonoLine(inner, s.footer, 11f, tr.sub, false, 2);
    }

    private void renderTodoPreview(LinearLayout inner, WidgetTheme.Resolved tr, long now) {
        WidgetTodo.Card c = WidgetTodo.build(CourseTodoStore.load(this), now, 3, cfg.todoCourseFilter,
                WidgetPrefs.todoUndoId(this, instanceId), WidgetPrefs.todoUndoAt(this, instanceId));
        addHeaderRow(inner, c.headerTitle, c.countLabel + "  ＋", tr.ink,
                c.overdueCount > 0 ? tr.accent : tr.sub);
        if (c.rows.isEmpty()) {
            addText(inner, c.emptyNote, 12f, tr.sub, false, 2);
        } else {
            for (WidgetTodo.Row r : c.rows) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.topMargin = Ui.dp(this, 6);
                inner.addView(row, lp);

                boolean urgent = r.urgency >= WidgetTodo.URGENCY_TODAY;
                TextView chk = new TextView(this);
                chk.setText("○ ");
                chk.setTextColor(urgent ? tr.accent : tr.ink);
                chk.setTypeface(Typeface.MONOSPACE);
                row.addView(chk);

                LinearLayout box = new LinearLayout(this);
                box.setOrientation(LinearLayout.VERTICAL);
                addText(box, r.title, 12.5f, tr.ink, true, 1);
                addText(box, r.dueLabel, 10.5f, urgent ? tr.accent : tr.sub, false, 1);
                row.addView(box, new LinearLayout.LayoutParams(0, -2, 1f));
            }
        }
    }

    private void renderTomorrowPreview(LinearLayout inner, WidgetTheme.Resolved tr, long now) {
        WidgetTomorrow.Card c = TomorrowWidget.buildCard(this, cfg, 2, now);
        addHeaderRow(inner, c.headerLeft,
                (c.alertTag.isEmpty() ? "" : c.alertTag + " · ") + c.headerRight,
                tr.ink, c.alertUrgent ? tr.accent : tr.sub);
        if (c.rows.isEmpty()) {
            addText(inner, c.emptyNote, 12f, tr.sub, false, 2);
        } else {
            for (WidgetTomorrow.Row r : c.rows) {
                addPreviewChip(inner, r.timeText + "  " + r.name, r.subText, r.tag,
                        r.colorIndex, r.isExam, tr);
            }
        }
        if (!c.footer.isEmpty()) addMonoLine(inner, c.footer, 10.5f, tr.sub, false, 6);
    }

    private void renderClassPreview(LinearLayout inner, WidgetTheme.Resolved tr, long now) {
        WidgetDay.Card c = WidgetDay.buildEnhanced(
                ClassWidget.state(ClassPlans.load(this),
                        com.ecut.campus.data.Dates.valid(WeekMath.normalizeToMonday(Prefs.semesterStartDate(this)))
                                ? com.ecut.campus.data.Dates.weekOf(
                                        WeekMath.normalizeToMonday(Prefs.semesterStartDate(this)), ClassPlans.ymd(now))
                                : 0),
                ClassPlans.ymd(now),
                Math.max(1, WeekMath.currentWeek(WeekMath.normalizeToMonday(Prefs.semesterStartDate(this)), Prefs.totalWeeks(this))),
                WeekMath.normalizeToMonday(Prefs.semesterStartDate(this)),
                ClassPlans.day(ClassPlans.load(this), ClassPlans.ymd(now)),
                ClassPlans.day(ClassPlans.load(this), com.ecut.campus.data.Dates.addDays(ClassPlans.ymd(now), 1)),
                ClassPlans.nowMinutes(now), 2, WidgetDay.WIDE, null,
                TodoReminder.upcomingWidgetHint(this, now), 0, ExamReminder.loadEntries(this),
                CourseTodoStore.load(this).pendingCounts(), CourseTodoStore.load(this).urgentCourseKeys(now), cfg);
        addHeaderRow(inner, c.title, "明天 ›", tr.ink, tr.sub);
        addMonoLine(inner, c.sub, 10.5f, tr.sub, false, 2);
        if (c.chips.isEmpty()) {
            addText(inner, c.note, 12f, tr.sub, false, 2);
        } else {
            for (WidgetDay.Chip ch : c.chips) {
                addPreviewChip(inner, ch.name, ch.line, ch.tag, ch.colorIndex, ch.isExam, tr);
            }
        }
    }

    private void renderCountdownPreview(LinearLayout inner, WidgetTheme.Resolved tr, long now) {
        WidgetProgress.Snapshot s = CountdownWidget.buildSnapshot(this, now);
        boolean urgent = s.mode == WidgetProgress.MODE_LIVE;
        addMonoLine(inner, s.badge, 10f, urgent ? tr.accent : tr.sub, true, 0);
        TextView rd = new TextView(this);
        rd.setText(s.primaryReadout);
        rd.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        rd.setTextSize(26f);
        rd.setTextColor(urgent ? tr.accent : tr.ink);
        rd.setGravity(Gravity.CENTER_VERTICAL);
        inner.addView(rd, new LinearLayout.LayoutParams(-1, 0, 1f));
        addText(inner, s.title, 13.5f, tr.ink, true, 1);
        addMonoLine(inner, s.detail, 10.5f, tr.sub, false, 2);
    }

    private void renderProgressPreview(LinearLayout inner, WidgetTheme.Resolved tr, long now) {
        WidgetProgress.Snapshot s = CountdownWidget.buildSnapshot(this, now);
        String ratio = s.totalCount > 0
                ? ("已完 " + s.completedCount + "/" + s.totalCount + " · 剩" + s.remainingCount)
                : s.primaryReadout;
        addHeaderRow(inner, s.title, ratio, tr.ink, s.mode == WidgetProgress.MODE_LIVE ? tr.accent : tr.sub);
        View bar = new View(this);
        bar.setBackgroundColor(tr.accent);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 3));
        blp.topMargin = Ui.dp(this, 6);
        blp.bottomMargin = Ui.dp(this, 6);
        inner.addView(bar, blp);
        String det = s.detail + (s.dayEndTime.isEmpty() ? "" : (" · " + s.dayEndTime + " 结束"));
        addMonoLine(inner, det, 10.5f, tr.sub, false, 0);
    }

    private void renderExamPreview(LinearLayout inner, WidgetTheme.Resolved tr, long now) {
        org.json.JSONObject snap = SdjtuStudyStore.load(this, SdjtuAcademicPages.Feature.EXAMS);
        long synced = snap == null ? 0L : snap.optLong("syncedAt", 0L);
        WidgetExam.Snapshot s = WidgetExam.build(ExamReminder.loadEntries(this), now, synced, 0, cfg.hideSeat);
        addHeaderRow(inner, s.badge, s.totalUpcoming >= 2 ? "‹  ›" : "", s.urgent ? tr.accent : tr.sub, tr.sub);
        TextView rd = new TextView(this);
        rd.setText(s.readout);
        rd.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        rd.setTextSize(26f);
        rd.setTextColor(s.urgent ? tr.accent : tr.ink);
        rd.setGravity(Gravity.CENTER_VERTICAL);
        inner.addView(rd, new LinearLayout.LayoutParams(-1, 0, 1f));
        addText(inner, s.title, 13.5f, tr.ink, true, 1);
        addMonoLine(inner, s.detail, 10.5f, tr.sub, false, 2);
    }

    private void renderFreeRoomPreview(LinearLayout inner, WidgetTheme.Resolved tr, long now) {
        WidgetFreeRoom.Card c = FreeRoomWidget.buildCard(this, cfg, 3, now);
        addHeaderRow(inner, "空闲教室", "↻  ⋯", tr.ink, tr.sub);
        addMonoLine(inner, c.placeLabel + (c.targetLabel.isEmpty() ? "" : (" · " + c.targetLabel)),
                10.5f, tr.sub, false, 2);
        if (c.rows.isEmpty()) {
            addText(inner, c.emptyNote, 12f, tr.sub, false, 2);
        } else {
            for (int i = 0; i < c.rows.size(); i++) {
                WidgetFreeRoom.Row r = c.rows.get(i);
                addHeaderRow(inner, (r.favorite ? "★ " : "") + r.shortName + "   " + r.untilLabel,
                        r.durationLabel, tr.ink, i == 0 ? tr.accent : tr.ink);
            }
        }
        addMonoLine(inner, c.footer, 10f, tr.sub, false, 6);
    }

    private void renderExamListPreview(LinearLayout inner, WidgetTheme.Resolved tr, long now) {
        WidgetExamList.Card c = ExamListWidget.buildCard(this, cfg, 3, now);
        addHeaderRow(inner, c.headerLeft, c.headerRight, tr.ink, c.remainingCount > 0 ? tr.accent : tr.sub);
        if (c.rows.isEmpty()) {
            addText(inner, c.emptyNote, 12f, tr.sub, false, 2);
        } else {
            for (WidgetExamList.Row r : c.rows) {
                addHeaderRow(inner, r.dateShort + "  " + r.name, r.countdown,
                        r.isToday ? tr.accent : tr.ink, r.isToday ? tr.accent : tr.sub);
                addMonoLine(inner, "       " + r.detail, 10.5f, tr.sub, false, 1);
            }
        }
    }

    private void renderToolboxPreview(LinearLayout inner, WidgetTheme.Resolved tr) {
        List<WidgetToolbox.Action> actions = WidgetToolbox.resolve(cfg.toolboxActions, 6);
        for (int row = 0; row < 3; row++) {
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            for (int col = 0; col < 2; col++) {
                int idx = row * 2 + col;
                if (idx >= actions.size()) continue;
                WidgetToolbox.Action a = actions.get(idx);
                TextView cell = new TextView(this);
                cell.setText(cell.getContext().getString(R.string.text_widget_center_activity_cell, a.glyph, a.fullLabel));
                cell.setTextSize(13f);
                cell.setTypeface(Typeface.DEFAULT_BOLD);
                cell.setTextColor(idx == 0 ? tr.accent : tr.ink);
                cell.setGravity(Gravity.CENTER_VERTICAL);
                cell.setPadding(Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8));
                line.addView(cell, new LinearLayout.LayoutParams(0, -2, 1f));
            }
            inner.addView(line, new LinearLayout.LayoutParams(-1, 0, 1f));
        }
    }

    private void renderTimelinePreview(LinearLayout inner, WidgetTheme.Resolved tr, long now) {
        WidgetTimeline.Card c = TimelineWidget.buildCard(this, cfg, now);
        addHeaderRow(inner, c.headerLeft, c.headerRight, tr.ink, tr.sub);
        if (c.nodes.isEmpty()) {
            addText(inner, c.emptyNote, 12f, tr.sub, false, 2);
        } else {
            int max = Math.min(5, c.nodes.size());
            for (int i = 0; i < max; i++) {
                WidgetTimeline.Node n = c.nodes.get(i);
                String dot = n.status == WidgetTimeline.STATUS_BREAK ? "┆"
                        : (n.status == WidgetTimeline.STATUS_LIVE ? "●" : (n.isExam ? "◆" : "○"));
                int tc = n.status == WidgetTimeline.STATUS_LIVE ? tr.accent
                        : (n.status == WidgetTimeline.STATUS_PAST ? G.alpha(tr.ink, 120) : tr.ink);
                addHeaderRow(inner, n.timeText + " " + dot + " " + n.title, n.rightBadge, tc,
                        n.status == WidgetTimeline.STATUS_LIVE ? tr.accent : tr.sub);
                if (!n.subText.isEmpty()) addMonoLine(inner, "       " + n.subText, 10.5f, tr.sub, false, 1);
            }
        }
    }

    private void renderWeatherPreview(LinearLayout inner, WidgetTheme.Resolved tr, long now) {
        WidgetWeatherTravel.Snapshot s = WeatherTravelWidget.buildSnapshot(this, cfg, now);
        addHeaderRow(inner, s.campusName, s.weatherReadout + "  ↻", tr.sub,
                s.needsUmbrella ? tr.accent : tr.ink);
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setGravity(Gravity.CENTER_VERTICAL);
        addText(mid, s.headline, 15.5f, tr.ink, true, 1);
        addText(mid, s.courseLine, 12f, tr.sub, false, 1);
        inner.addView(mid, new LinearLayout.LayoutParams(-1, 0, 1f));
        addMonoLine(inner, s.advisory, 11f, s.urgent ? tr.accent : tr.sub, true, 2);
    }

    private void addHeaderRow(LinearLayout parent, String left, String right, int leftCol, int rightCol) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView l = new TextView(this);
        l.setText(left);
        l.setTextSize(14f);
        l.setTypeface(Typeface.DEFAULT_BOLD);
        l.setTextColor(leftCol);
        l.setSingleLine(true);
        l.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(l, new LinearLayout.LayoutParams(0, -2, 1f));
        if (right != null && !right.isEmpty()) {
            TextView r = new TextView(this);
            r.setText(right);
            r.setTypeface(Typeface.MONOSPACE);
            r.setTextSize(10.5f);
            r.setTextColor(rightCol);
            r.setPadding(Ui.dp(this, 6), 0, 0, 0);
            row.addView(r);
        }
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private void addText(LinearLayout parent, String txt, float sp, int color, boolean bold, int maxLines) {
        TextView tv = new TextView(this);
        tv.setText(txt);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setMaxLines(maxLines);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        parent.addView(tv, new LinearLayout.LayoutParams(-1, -2));
    }

    private void addMonoLine(LinearLayout parent, String txt, float sp, int color, boolean bold, int topDp) {
        TextView tv = new TextView(this);
        tv.setText(txt);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        tv.setTypeface(bold ? Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) : Typeface.MONOSPACE);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        if (topDp > 0) lp.topMargin = Ui.dp(this, topDp);
        parent.addView(tv, lp);
    }

    private void addPreviewChip(LinearLayout parent, String name, String sub, String tag,
                                int colorIndex, boolean isExam, WidgetTheme.Resolved tr) {
        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.VERTICAL);
        chip.setPadding(Ui.dp(this, 9), Ui.dp(this, 5), Ui.dp(this, 9), Ui.dp(this, 5));
        GradientDrawable cbg = new GradientDrawable();
        cbg.setCornerRadius(Ui.dp(this, 8));
        int fill = isExam ? (tr.night ? 0xFF3A221C : 0xFFFAEAE4)
                : TimetableView.paletteBg(colorIndex, tr.night);
        cbg.setColor(G.alpha(fill, tr.chipAlpha));
        chip.setBackground(cbg);

        // 条块字色与条块自身底色（tr.night）配对，防止壁纸反色时出现白底白字或黑底黑字
        int chipInk = tr.night ? 0xFFECEAE4 : 0xFF111111;
        int chipSub = tr.night ? 0xFFB3B1AA : 0xFF55554F;
        int chipAccent = tr.night ? 0xFFFF6A40 : 0xFFFF4A1C;

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        TextView nt = new TextView(this);
        nt.setText(name);
        nt.setTextSize(12.5f);
        nt.setTypeface(Typeface.DEFAULT_BOLD);
        nt.setTextColor(chipInk);
        nt.setSingleLine(true);
        nt.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(nt, new LinearLayout.LayoutParams(0, -2, 1f));
        if (tag != null && !tag.isEmpty()) {
            TextView tt = new TextView(this);
            tt.setText(tag);
            tt.setTypeface(Typeface.MONOSPACE);
            tt.setTextSize(10f);
            tt.setTextColor(chipAccent);
            top.addView(tt);
        }
        chip.addView(top);
        if (sub != null && !sub.isEmpty()) {
            addText(chip, sub, 10.5f, chipSub, false, 1);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(this, 5);
        parent.addView(chip, lp);
    }

    private MaterialSwitch addSwitchRow(LinearLayout card, String idx, String title, String sub, boolean checked,
                                        java.util.function.Consumer<Boolean> onToggle) {
        if (card.getChildCount() > 0) {
            View hair = new View(this);
            hair.setBackgroundColor(G.LINE);
            LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, 1);
            hp.leftMargin = Ui.dp(this, 48);
            card.addView(hair, hp);
        }
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(Ui.dp(this, 56));
        r.setPadding(Ui.dp(this, 18), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));

        TextView it = new TextView(this);
        it.setText(idx);
        it.setTypeface(Typeface.MONOSPACE);
        it.setTextSize(11f);
        it.setTextColor(G.MUTE);
        r.addView(it, new LinearLayout.LayoutParams(Ui.dp(this, 30), -2));

        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);
        addText(txt, title, 14.5f, G.INK, true, 1);
        addText(txt, sub, 12f, G.SUB, false, 1);
        r.addView(txt, new LinearLayout.LayoutParams(0, -2, 1f));

        MaterialSwitch sw = new MaterialSwitch(this);
        sw.setChecked(checked);
        sw.setOnCheckedChangeListener((b, on) -> {
            if (!syncingSwitches) onToggle.accept(on);
        });
        r.addView(sw);
        r.setOnClickListener(v -> sw.toggle());
        card.addView(r, new LinearLayout.LayoutParams(-1, -2));
        return sw;
    }

    private void renderPlacedWidgets() {
        if (placedCard == null) return;
        placedCard.removeAllViews();
        AppWidgetManager m = AppWidgetManager.getInstance(this);
        int count = 0;
        if (m != null) {
            for (int i = 0; i < WIDGET_PROVIDERS.length; i++) {
                int[] ids = ClassWidget.ids(this, m, WIDGET_PROVIDERS[i]);
                for (int wid : ids) {
                    count++;
                    boolean custom = WidgetPrefs.hasInstanceOverride(this, wid);
                    WidgetStyle.Config ic = WidgetPrefs.loadFor(this, wid);
                    String title = WIDGET_TITLES[i] + " #" + wid;
                    String sub = (custom ? "独立配置 · " : "跟随全局 · ") + WidgetStyle.styleName(ic.style);
                    final int tabIdx = i;
                    Ui.row(this, placedCard, String.format(Locale.US, "%02d", count), title, sub,
                            custom ? "独立 ›" : "配置 ›",
                            v -> startActivity(intentForInstance(this, wid, WIDGET_TITLES[tabIdx], tabIdx)));
                }
            }
        }
        if (count == 0) {
            Ui.row(this, placedCard, "··", "尚未添加任何桌面小组件",
                    "在上方预览卡片点「添加到桌面」即可放置", "", null);
        }
    }

    private void pickTodoCourseFilter() {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        Timetable tt = TimetableStore.load(this);
        if (tt != null) {
            for (Timetable.Course c : tt.courses) {
                if (c != null && c.name != null && !c.name.trim().isEmpty()) names.add(c.name.trim());
            }
        }
        CourseTodo book = CourseTodoStore.load(this);
        for (CourseTodo.Item it : book.items) {
            if (it != null && it.courseName != null && !it.courseName.trim().isEmpty()) {
                names.add(it.courseName.trim());
            }
        }
        List<String> opts = new ArrayList<>();
        opts.add("全部课程待办");
        opts.addAll(names);
        int cur = 0;
        for (int i = 1; i < opts.size(); i++) {
            if (opts.get(i).equals(cfg.todoCourseFilter)) { cur = i; break; }
        }
        GaugeDialog.pickList(this, "TODO · 筛选课程", "作业待办小组件显示的课程范围",
                opts.toArray(new String[0]), cur, w -> {
                    cfg.todoCourseFilter = w == 0 ? "" : opts.get(w);
                    commitConfig();
                    refreshConfigRows();
                });
    }

    private String formatFavSummary() {
        java.util.Set<String> favs = WidgetPrefs.favoriteRooms(this);
        if (favs.isEmpty()) return "未收藏 · 收藏的教室会在空闲组件中置顶";
        return String.join("、", favs);
    }

    private void editFavoriteRooms() {
        android.widget.EditText et = new android.widget.EditText(this);
        et.setHint("多个教室用逗号或空格分隔，如 1203, 1305");
        et.setText(String.join(", ", WidgetPrefs.favoriteRooms(this)));
        et.setTextColor(G.INK);
        et.setHintTextColor(G.MUTE);
        et.setBackgroundResource(R.drawable.bg_gauge_input);
        GaugeDialog.sheet(this, "ROOMS · 收藏常用教室", "常用教室置顶",
                "空闲教室小组件会优先把已收藏的空闲教室排在最前面。",
                Ui.dialogBox(this, et, -2),
                "保存", () -> {
                    String raw = et.getText() == null ? "" : et.getText().toString();
                    java.util.Set<String> set = new LinkedHashSet<>();
                    for (String p : raw.split("[,，、\\s]+")) {
                        String clean = p.trim();
                        if (!clean.isEmpty()) set.add(clean);
                    }
                    WidgetPrefs.setFavoriteRooms(this, set);
                    ClassWidget.updateAll(getApplicationContext());
                    GaugeNotice.show(this, set.isEmpty() ? "已清空收藏教室" : "已保存 " + set.size() + " 间常用教室");
                    refreshConfigRows();
                    renderPreview();
                }, "取消", null, null);
    }

    private String formatToolboxSummary() {
        List<WidgetToolbox.Action> list = WidgetToolbox.resolve(cfg.toolboxActions, 6);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(" · ");
            sb.append(list.get(i).shortLabel);
        }
        return sb.toString();
    }

    private void pickToolboxActions() {
        List<WidgetToolbox.Action> all = WidgetToolbox.allActions();
        List<String> selected = new ArrayList<>();
        for (WidgetToolbox.Action a : WidgetToolbox.resolve(cfg.toolboxActions, 6)) {
            selected.add(a.key);
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 18), Ui.dp(this, 6), Ui.dp(this, 18), 0);

        for (WidgetToolbox.Action a : all) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            TextView tv = new TextView(this);
            tv.setText(tv.getContext().getString(R.string.text_widget_center_activity_cell, a.glyph, a.fullLabel));
            tv.setTextSize(14f);
            tv.setTextColor(G.INK);
            row.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));

            MaterialSwitch sw = new MaterialSwitch(this);
            sw.setChecked(selected.contains(a.key));
            sw.setOnCheckedChangeListener((b, on) -> {
                if (on) {
                    if (selected.size() >= 6) {
                        sw.setChecked(false);
                        GaugeNotice.show(this, "最多选择 6 个快捷入口");
                        return;
                    }
                    if (!selected.contains(a.key)) selected.add(a.key);
                } else {
                    selected.remove(a.key);
                }
            });
            row.addView(sw);
            box.addView(row);
        }

        GaugeDialog.sheet(this, "TOOLBOX · 自定义入口", "选择最多 6 个快捷入口",
                "4×1 模式显示前 4 项，4×2 模式显示全部 6 项。",
                box, "保存", () -> {
                    cfg.toolboxActions = WidgetToolbox.toCsv(selected);
                    commitConfig();
                    refreshConfigRows();
                }, "取消", null, null);
    }

    private void pickGraduationDate() {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        int y = cal.get(java.util.Calendar.YEAR) + 1;
        int m0 = 5; // 6月
        int d = 30;
        if (Dates.valid(cfg.graduationDate)) {
            String[] p = cfg.graduationDate.split("-");
            try {
                y = Integer.parseInt(p[0]);
                m0 = Integer.parseInt(p[1]) - 1;
                d = Integer.parseInt(p[2]);
            } catch (Exception ignored) {}
        }
        GaugePickers.date(this, y, m0, d, false, (yy, mm0, dd) -> {
            cfg.graduationDate = String.format(Locale.US, "%04d-%02d-%02d", yy, mm0 + 1, dd);
            commitConfig();
            refreshConfigRows();
        });
    }

    private String buildRefreshStatus() {
        int placed = ClassWidget.placedCount(this);
        long last = Prefs.widgetBgRefreshAt(this);
        String t = last > 0L
                ? new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(last))
                : "尚无记录";
        return "已放置 " + placed + " 个 · 最近刷新：" + t;
    }

    private static TextView findSubText(View row) {
        if (!(row instanceof ViewGroup)) return null;
        ViewGroup vg = (ViewGroup) row;
        if (vg.getChildCount() >= 2 && vg.getChildAt(1) instanceof ViewGroup) {
            ViewGroup texts = (ViewGroup) vg.getChildAt(1);
            if (texts.getChildCount() >= 2 && texts.getChildAt(1) instanceof TextView) {
                return (TextView) texts.getChildAt(1);
            }
        }
        return null;
    }

    private static TextView findTrailText(View row) {
        if (!(row instanceof ViewGroup)) return null;
        ViewGroup vg = (ViewGroup) row;
        if (vg.getChildCount() >= 3 && vg.getChildAt(2) instanceof TextView) {
            return (TextView) vg.getChildAt(2);
        }
        return null;
    }
}
