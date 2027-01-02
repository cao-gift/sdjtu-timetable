package com.ecut.campus;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.ecut.campus.data.PinLauncher;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/**
 * 添加桌面组件的小卡片：长按图标的「添加今日课程组件」/「添加下一节课组件」和设置 → 通用 → 桌面组件 都打开这里。
 * 页面在前台时用 Activity 自己去请桌面放置（打开时自动请一次），等桌面回调「放好了」再显示「已添加」并关闭。
 * vivo / 小米等桌面没开「桌面快捷方式」权限时会悄悄不弹窗：约 3 秒没动静就换成帮助状态（去开权限 / 再试 / 手动步骤）。
 * 已知开了权限也不弹的桌面（vivo / iQOO OriginOS，见 data/PinLauncher）：不自动请求，直接给大号手动步骤。
 */
public final class PinWidgetActivity extends AppCompatActivity {

    static final String EXTRA_WIDGET = "widget";
    private static final long WAIT_MS = 3000;
    private static final long AFTER_RETURN_MS = 1500;

    /** 正在前台的卡片，桌面回调（ClassWidget 收到 ACTION_PINNED）时交给它。 */
    private static WeakReference<PinWidgetActivity> live = new WeakReference<>(null);

    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean manualLauncher;
    private boolean autoAsked, asking, pausedWhileAsking, done, fromSettings;
    private int countBefore;

    private TextView status, steps;
    private Button primary, secondary;

    static String manual() {
        return "手动添加：长按桌面空白处 → 小组件 → 搜「驴驴课表」 → 今日课程";
    }

    static Intent intent(Context c) {
        return new Intent(c, PinWidgetActivity.class);
    }

    /** 设置里的按钮：让用户选择要添加的 14 款桌面小组件之一。 */
    static void choose(android.app.Activity a) {
        GaugeDialog.pickList(a, "WIDGET · 桌面小组件", "选择要添加的桌面组件",
                new String[]{
                        "智能校园信息卡（4×2 旗舰）",
                        "作业待办清单（4×2，可桌面勾选）",
                        "当前空闲教室（4×2，实时查询）",
                        "明日课表（4×2，早八与跨楼提示）",
                        "近期考试安排（4×2，未来3-5场）",
                        "学期进度刻度（2×2环形 / 4×1刻度）",
                        "校园快捷工具箱（4×1 / 4×2）",
                        "课程时间轴（4×4，含休息与考试）",
                        "校园天气与出行（4×2，带伞与跨楼）",
                        "今日课程（4×2，可缩 2×2）",
                        "本周课表网格（4×4，支持切周）",
                        "下一节课倒计时（2×2）",
                        "今日进度条（4×1）",
                        "考试倒计时（2×2，支持切场）"
                }, -1, which -> {
                    String[] keys = {"smart", "todo", "freeroom", "tomorrow", "examlist", "term",
                            "toolbox", "timeline", "weather", "class", "week", "countdown", "progress", "exam"};
                    Intent i = intent(a);
                    i.putExtra(EXTRA_WIDGET, keys[Math.max(0, Math.min(keys.length - 1, which))]);
                    a.startActivity(i);
                });
    }

    /** ClassWidget 收到桌面的「放好了」回调时调用；有卡片在就由卡片显示，返回 false 则由调用方弹 toast。 */
    static boolean onPinned() {
        PinWidgetActivity a = live.get();
        if (a == null || a.isFinishing()) return false;
        a.ui.post(a::showDone);
        return true;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        G.init(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_pin_widget);
        EdgeToEdge.applyContent(this, false);
        if (savedInstanceState != null) autoAsked = savedInstanceState.getBoolean("asked");

        View card = findViewById(R.id.pin_card);
        GradientDrawable bg = new GradientDrawable();
        float d = getResources().getDisplayMetrics().density;
        bg.setCornerRadius((G.GLASS ? 26f : G.CARD_RADIUS) * d);
        bg.setColor(G.dialogSurfaceColor(this));
        bg.setStroke(Math.max(1, (int) (d * (G.GLASS ? 1f : 0.5f))),
                G.GLASS ? getColor(R.color.glass_dialog_stroke) : G.CARD_STROKE);
        card.setBackground(bg);

        status = findViewById(R.id.pin_status);
        steps = findViewById(R.id.pin_steps);
        primary = findViewById(R.id.btn_pin_primary);
        secondary = findViewById(R.id.btn_pin_secondary);
        View scrim = findViewById(R.id.pin_scrim);
        scrim.setOnClickListener(v -> finish());
        View closeBtn = findViewById(R.id.btn_pin_close);
        closeBtn.setOnClickListener(v -> finish());
        GaugeMotion.attachPress(primary, GaugeMotion.PRESS_BUTTON);
        GaugeMotion.attachPress(secondary, GaugeMotion.PRESS_BUTTON);
        GaugeMotion.attachPress(closeBtn, GaugeMotion.PRESS_ICON);
        manualLauncher = ignoresPin();
        bindWidget();
        showStart();

        if (GaugeMotion.enabled()) {
            scrim.setAlpha(0f);
            scrim.animate().alpha(1f).setDuration(GaugeMotion.DUR_MICRO)
                    .setInterpolator(GaugeMotion.EASE_OUT).start();
            card.setAlpha(0f);
            card.setTranslationY(24f * d);
            card.setScaleX(0.96f);
            card.setScaleY(0.96f);
            card.animate().alpha(1f).setDuration(GaugeMotion.DUR_MICRO)
                    .setInterpolator(GaugeMotion.EASE_OUT).start();
            androidx.dynamicanimation.animation.SpringAnimation sy =
                    new androidx.dynamicanimation.animation.SpringAnimation(
                            card, androidx.dynamicanimation.animation.DynamicAnimation.TRANSLATION_Y, 0f);
            sy.setSpring(GaugeMotion.smooth(0f));
            sy.start();
            androidx.dynamicanimation.animation.SpringAnimation sx =
                    new androidx.dynamicanimation.animation.SpringAnimation(
                            card, androidx.dynamicanimation.animation.DynamicAnimation.SCALE_X, 1f);
            sx.setSpring(GaugeMotion.snappy(1f));
            sx.start();
            androidx.dynamicanimation.animation.SpringAnimation scy =
                    new androidx.dynamicanimation.animation.SpringAnimation(
                            card, androidx.dynamicanimation.animation.DynamicAnimation.SCALE_Y, 1f);
            scy.setSpring(GaugeMotion.snappy(1f));
            scy.start();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent == null) return;
        setIntent(intent);
        autoAsked = false;
        asking = false;
        pausedWhileAsking = false;
        done = false;
        ui.removeCallbacks(timeout);
        ui.removeCallbacks(afterReturn);
        bindWidget();
        showStart();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("asked", autoAsked);
    }

    @Override
    protected void onResume() {
        super.onResume();
        live = new WeakReference<>(this);
        if (done) return;
        if (asking && pausedWhileAsking) {
            // 桌面的确认窗口关掉回来了：可能刚放好（回调稍后才到），也可能点了取消
            ui.removeCallbacks(timeout);
            ui.postDelayed(afterReturn, AFTER_RETURN_MS);
        } else if (fromSettings) {
            fromSettings = false;
            ui.postDelayed(this::ask, 400); // 从权限页回来，自动再试一次
        } else if (!autoAsked && !manualLauncher) {
            autoAsked = true;
            ui.postDelayed(this::ask, 350); // 等页面真正显示出来再请，桌面才认这是前台请求
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (asking) pausedWhileAsking = true; // 桌面弹出了确认窗口，盖住了这里
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (live.get() == this) live = new WeakReference<>(null);
        super.onDestroy();
    }

    private Class<?> selectedProvider() {
        String k = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_WIDGET);
        if ("smart".equals(k)) return SmartCampusWidget.class;
        if ("todo".equals(k)) return TodoListWidget.class;
        if ("freeroom".equals(k)) return FreeRoomWidget.class;
        if ("tomorrow".equals(k)) return TomorrowWidget.class;
        if ("examlist".equals(k)) return ExamListWidget.class;
        if ("term".equals(k)) return TermProgressWidget.class;
        if ("toolbox".equals(k)) return ToolboxWidget.class;
        if ("timeline".equals(k)) return TimelineWidget.class;
        if ("weather".equals(k)) return WeatherTravelWidget.class;
        if ("week".equals(k)) return WeekGridWidget.class;
        if ("countdown".equals(k)) return CountdownWidget.class;
        if ("progress".equals(k)) return DayProgressWidget.class;
        if ("exam".equals(k)) return ExamCountdownWidget.class;
        return ClassWidget.class;
    }

    private void bindWidget() {
        ((ImageView) findViewById(R.id.pin_preview)).setImageResource(
                R.drawable.widget_classes_preview);
        Class<?> p = selectedProvider();
        String label = "今日课程 · 4×2，可拉成 2×2";
        if (p == SmartCampusWidget.class) label = "智能校园信息卡 · 4×2 旗舰聚合";
        else if (p == TodoListWidget.class) label = "作业待办清单 · 4×2 桌面勾选";
        else if (p == FreeRoomWidget.class) label = "当前空闲教室 · 4×2 短时实时查询";
        else if (p == TomorrowWidget.class) label = "明日课表 · 4×2 早八与考试提示";
        else if (p == ExamListWidget.class) label = "近期考试安排 · 4×2 未来考试列表";
        else if (p == TermProgressWidget.class) label = "学期进度刻度 · 2×2 环形 / 4×1 刻度";
        else if (p == ToolboxWidget.class) label = "校园快捷工具箱 · 4×1 / 4×2 自定义入口";
        else if (p == TimelineWidget.class) label = "课程时间轴 · 4×4 今日课程与午休";
        else if (p == WeatherTravelWidget.class) label = "校园天气与出行 · 4×2 带伞与跨楼";
        else if (p == WeekGridWidget.class) label = "本周课表网格 · 4×4 支持切周";
        else if (p == CountdownWidget.class) label = "下一节课倒计时 · 2×2";
        else if (p == DayProgressWidget.class) label = "今日进度条 · 4×1";
        else if (p == ExamCountdownWidget.class) label = "考试倒计时 · 2×2 支持切场";
        ((TextView) findViewById(R.id.pin_name)).setText(label);
    }

    /** 默认桌面会忽略放置请求吗（包名在名单里，或厂商是 vivo / iQOO）。 */
    private boolean ignoresPin() {
        String home = null;
        try {
            Intent h = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            android.content.pm.ResolveInfo ri = getPackageManager()
                    .resolveActivity(h, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            if (ri != null && ri.activityInfo != null) home = ri.activityInfo.packageName;
        } catch (Exception ignored) {
            // 解析不到就只看厂商
        }
        return PinLauncher.ignoresPinRequest(home, Build.MANUFACTURER);
    }

    private void showStart() {
        if (manualLauncher) showManual();
        else showReady();
    }

    /** 不弹窗的桌面：一打开就给大号手动步骤，一键添加降为小字按钮。 */
    private void showManual() {
        asking = false;
        pausedWhileAsking = false;
        ui.removeCallbacks(timeout);
        ui.removeCallbacks(afterReturn);
        status.setText("这台手机的桌面不会弹出添加窗口，按下面几步手动加，十秒就好：");
        steps.setText(PinLauncher.originSteps());
        steps.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 18);
        steps.setTextColor(G.INK);
        steps.setLineSpacing(10 * getResources().getDisplayMetrics().density, 1f);
        steps.setVisibility(View.VISIBLE);
        primary.setText("知道了");
        primary.setEnabled(true);
        primary.setOnClickListener(v -> finish());
        secondary.setVisibility(View.GONE);
        TextView tryAnyway = findViewById(R.id.btn_pin_try);
        tryAnyway.setVisibility(View.VISIBLE);
        tryAnyway.setOnClickListener(v -> tryAnyway());
    }

    /** 「仍然试试一键添加」：只发一次请求，不等、不跳权限页；桌面真放好了回调照样会到。 */
    private void tryAnyway() {
        if (done || isFinishing()) return;
        try {
            AppWidgetManager m = AppWidgetManager.getInstance(this);
            if (m != null && m.isRequestPinAppWidgetSupported()) {
                countBefore = placed();
                m.requestPinAppWidget(new ComponentName(this, selectedProvider()),
                        null, pinCallback());
                GaugeNotice.showLong(this, "已经请过桌面了；没弹窗的话就按上面几步手动加");
                return;
            }
        } catch (Exception ignored) {
            // 落到下面的提示
        }
        GaugeNotice.showLong(this, "这个桌面不支持一键添加，按上面几步手动加");
    }

    private PendingIntent pinCallback() {
        Intent cb = new Intent(this, ClassWidget.class).setAction(ClassWidget.ACTION_PINNED)
                .putExtra(EXTRA_WIDGET, "class");
        int flags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
        return PendingIntent.getBroadcast(this, 74, cb, flags);
    }

    private String widgetShortName() {
        Class<?> p = selectedProvider();
        if (p == SmartCampusWidget.class) return "智能校园信息卡";
        if (p == TodoListWidget.class) return "作业待办清单";
        if (p == FreeRoomWidget.class) return "当前空闲教室";
        if (p == TomorrowWidget.class) return "明日课表";
        if (p == ExamListWidget.class) return "近期考试安排";
        if (p == TermProgressWidget.class) return "学期进度刻度";
        if (p == ToolboxWidget.class) return "校园快捷工具箱";
        if (p == TimelineWidget.class) return "课程时间轴";
        if (p == WeatherTravelWidget.class) return "校园天气与出行";
        if (p == WeekGridWidget.class) return "本周课表网格";
        if (p == CountdownWidget.class) return "下一节课倒计时";
        if (p == DayProgressWidget.class) return "今日进度条";
        if (p == ExamCountdownWidget.class) return "考试倒计时";
        return "今日课程";
    }

    private String widgetReadyDesc() {
        Class<?> p = selectedProvider();
        if (p == SmartCampusWidget.class) return "按当前时间智能展示上课倒计时、临近考试或待办，一卡掌握今日校园。";
        if (p == TodoListWidget.class) return "直接在桌面查看与勾选作业待办，支持单课程筛选与 5 秒撤销。";
        if (p == FreeRoomWidget.class) return "按当前时段展示本教学楼空闲教室，收藏的常用教室自动置顶。";
        if (p == TomorrowWidget.class) return "提前预告明日课程、早八提醒与明日考试安排。";
        if (p == ExamListWidget.class) return "一览近期 3–5 场考试时间、考场与倒计时天数。";
        if (p == TermProgressWidget.class) return "2×2 环形仪表或 4×1 刻度尺，轻点右上角切换 6 种统计模式。";
        if (p == ToolboxWidget.class) return "4×1 横排或 4×2 网格一键直达课表、成绩、空教室与待办。";
        if (p == TimelineWidget.class) return "按时间轴展示今日完整课程、午休间隔与考试安排。";
        if (p == WeatherTravelWidget.class) return "结合下节课时间提示课前/下课带伞、换楼与跨校区出行。";
        if (p == WeekGridWidget.class) return "整周课表浓缩在桌面，轻点顶部左右切换周次。";
        if (p == CountdownWidget.class) return "2×2 大号等宽倒计时，正在上的课同步显示进度条。";
        if (p == DayProgressWidget.class) return "4×1 紧凑进度条，一眼掌握今日已完节数与下课时间。";
        if (p == ExamCountdownWidget.class) return "2×2 考试倒计时，支持左右切换查看每一场考试。";
        return "今天剩下的课一门一条，正在上的有倒计时；拉成 2×2 也能看。";
    }

    private void showReady() {
        status.setText(widgetReadyDesc());
        steps.setVisibility(View.GONE);
        primary.setText("添加到桌面");
        primary.setEnabled(true);
        primary.setOnClickListener(v -> ask());
        secondary.setVisibility(View.GONE);
    }

    private void showWaiting() {
        status.setText("正在请桌面放置…在弹出的窗口里点「添加」就好。");
        steps.setVisibility(View.GONE);
        primary.setText("等待桌面…");
        primary.setEnabled(false);
        secondary.setVisibility(View.GONE);
    }

    /** 帮助状态：noPopup = 桌面根本没弹窗；否则是弹过窗口但没放上。 */
    private void showHelp(boolean noPopup) {
        asking = false;
        pausedWhileAsking = false;
        status.setText(noPopup
                ? "系统没弹出添加窗口。vivo、小米、OPPO、华为等手机要先给驴驴课表开「桌面快捷方式」权限，开好回来会自动再试。"
                : "还没添加上。如果是点了取消，再试一次就好；窗口没出现的话，先去开「桌面快捷方式」权限。");
        steps.setText(steps.getContext().getString(R.string.text_pin_widget_activity_steps, widgetShortName()));
        steps.setVisibility(View.VISIBLE);
        primary.setText("去开启权限");
        primary.setEnabled(true);
        primary.setOnClickListener(v -> openPermission());
        secondary.setText("再试一次");
        secondary.setVisibility(View.VISIBLE);
        secondary.setOnClickListener(v -> ask());
    }

    private void showDone() {
        if (done || isFinishing()) return;
        done = true;
        asking = false;
        ui.removeCallbacks(timeout);
        ui.removeCallbacks(afterReturn);
        status.setText("已添加，回桌面看看吧。");
        GaugeMotion.fadeVisibility(steps, false);
        GaugeMotion.fadeVisibility(findViewById(R.id.btn_pin_try), false);
        GaugeMotion.fadeVisibility(secondary, false);
        primary.setText("已添加");
        primary.setEnabled(false);
        GaugeMotion.pop(primary, 0.94f);
        ClassWidget.updateAll(this);
        ui.postDelayed(this::finish, 1100);
    }

    private final Runnable timeout = () -> {
        if (done || !asking) return;
        if (placedMore()) { showDone(); return; }
        if (!pausedWhileAsking) showHelp(true); // 3 秒内既没回调、页面也没被盖住 → 桌面没弹窗
    };

    private final Runnable afterReturn = () -> {
        if (done) return;
        if (placedMore()) showDone();
        else showHelp(false);
    };

    private int placed() {
        try {
            AppWidgetManager m = AppWidgetManager.getInstance(this);
            return ClassWidget.ids(this, m, selectedProvider()).length;
        } catch (Exception e) {
            return 0;
        }
    }

    /** 有的桌面放好了却不回调：数一下这种组件是不是多了一个。 */
    private boolean placedMore() {
        return placed() > countBefore;
    }

    /** 用 Activity 自己（前台）请桌面放置。 */
    private void ask() {
        if (done || isFinishing()) return;
        if (manualLauncher) { showManual(); return; }
        ui.removeCallbacks(timeout);
        ui.removeCallbacks(afterReturn);
        boolean sent = false;
        try {
            AppWidgetManager m = AppWidgetManager.getInstance(this);
            if (m != null && m.isRequestPinAppWidgetSupported()) {
                countBefore = placed();
                PendingIntent ok = pinCallback();
                Class<?> provider = selectedProvider();
                asking = true;
                pausedWhileAsking = false;
                sent = m.requestPinAppWidget(new ComponentName(this, provider), null, ok);
            }
        } catch (Exception e) {
            sent = false;
        }
        if (!sent) {
            asking = false;
            showHelp(true);
            return;
        }
        showWaiting();
        ui.postDelayed(timeout, WAIT_MS);
    }

    /** 打开各家系统的「桌面快捷方式」权限页，都打不开就去应用详情页。 */
    private void openPermission() {
        String pkg = getPackageName();
        String brand = (Build.MANUFACTURER + " " + Build.BRAND).toLowerCase(java.util.Locale.ROOT);
        List<Intent> tries = new ArrayList<>();
        if (brand.contains("vivo") || brand.contains("iqoo")) {
            tries.add(comp("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.SoftPermissionDetailActivity")
                    .setAction("secure.intent.action.softPermissionDetail").putExtra("packagename", pkg));
            tries.add(comp("com.iqoo.secure", "com.iqoo.secure.safeguard.SoftPermissionDetailActivity").putExtra("packagename", pkg));
            tries.add(comp("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.PurviewTabActivity").putExtra("packagename", pkg));
        } else if (brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco")) {
            tries.add(comp("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
                    .setAction("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", pkg));
            tries.add(comp("com.miui.securitycenter", "com.miui.permcenter.permissions.AppPermissionsEditorActivity")
                    .setAction("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", pkg));
            tries.add(new Intent("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", pkg));
        } else if (brand.contains("oppo") || brand.contains("realme") || brand.contains("oneplus")) {
            tries.add(comp("com.coloros.safecenter", "com.coloros.safecenter.permission.PermissionManagerActivity").putExtra("packageName", pkg));
            tries.add(comp("com.oplus.safecenter", "com.oplus.safecenter.permission.PermissionManagerActivity").putExtra("packageName", pkg));
            tries.add(comp("com.coloros.safecenter", "com.coloros.privacypermissionsentry.PermissionTopActivity"));
        } else if (brand.contains("huawei") || brand.contains("honor")) {
            tries.add(comp("com.huawei.systemmanager", "com.huawei.permissionmanager.ui.SingleAppActivity").putExtra("packageName", pkg));
            tries.add(comp("com.huawei.systemmanager", "com.huawei.permissionmanager.ui.MainActivity").putExtra("packageName", pkg));
            tries.add(comp("com.hihonor.systemmanager", "com.hihonor.permissionmanager.ui.MainActivity").putExtra("packageName", pkg));
        }
        tries.add(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null)));
        for (Intent i : tries) {
            try {
                startActivity(i);
                fromSettings = true;
                GaugeNotice.showLong(this, "找到「桌面快捷方式」打开，再回到驴驴课表");
                return;
            } catch (Exception ignored) {
                // 这家没有这个页面，或不让打开，试下一个
            }
        }
        GaugeNotice.showLong(this, "打不开权限页，去 设置 → 应用 → 驴驴课表 → 权限 里找「桌面快捷方式」");
    }

    private static Intent comp(String pkg, String cls) {
        return new Intent().setComponent(new ComponentName(pkg, cls));
    }
}
