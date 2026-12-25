package com.ecut.campus;

import android.app.Activity;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

/**
 * 首次启动与登录入口的隐私政策合规提示。
 *
 * 严格遵循「先同意、再联网」原则：在用户点击同意前，不触发任何后台同步、天气联网或自动更新检查。
 */
final class PrivacyConsent {

    static final String PRIVACY_URL = "https://lvlv.freeblock.cn/privacy.html";

    private static java.lang.ref.WeakReference<AlertDialog> activeFirstLaunch;
    private static java.lang.ref.WeakReference<Activity> activeHost;

    private PrivacyConsent() {}

    static void dismissIfShowing(Activity activity) {
        if (activeHost != null && activeHost.get() == activity && activeFirstLaunch != null) {
            AlertDialog dlg = activeFirstLaunch.get();
            if (dlg != null && dlg.isShowing()) {
                try { dlg.dismiss(); } catch (Exception ignored) {}
            }
            activeFirstLaunch = null;
            activeHost = null;
        }
    }

    static void showFirstLaunchIfNeeded(Activity activity, @Nullable Runnable onAccepted) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        if (Prefs.isPrivacyAccepted(activity)) return;
        if (activeFirstLaunch != null) {
            AlertDialog prev = activeFirstLaunch.get();
            Activity prevHost = activeHost == null ? null : activeHost.get();
            if (prev != null && prev.isShowing() && prevHost == activity) return;
            if (prev != null && prev.isShowing()) {
                try { prev.dismiss(); } catch (Exception ignored) {}
            }
            activeFirstLaunch = null;
            activeHost = null;
        }

        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int hPad = Ui.dp(activity, 24);
        int vPad = Ui.dp(activity, 12);
        box.setPadding(hPad, vPad, hPad, Ui.dp(activity, 4));

        TextView body = new TextView(activity);
        body.setTextSize(14f);
        body.setTextColor(G.SUB);
        body.setLineSpacing(Ui.dp(activity, 3), 1f);
        body.setText(buildSummarySpan(activity));
        body.setMovementMethod(LinkMovementMethod.getInstance());
        body.setHighlightColor(0x00000000);
        box.addView(body);

        ScrollView sv = new ScrollView(activity);
        sv.addView(box);

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("隐私政策与使用提示")
                .setView(sv)
                .setCancelable(false)
                .setNegativeButton("不同意并退出", (d, w) -> {
                    activeFirstLaunch = null;
                    activeHost = null;
                    activity.finishAffinity();
                })
                .setPositiveButton("同意并继续", (d, w) -> {
                    activeFirstLaunch = null;
                    activeHost = null;
                    Prefs.setPrivacyAccepted(activity, true);
                    if (onAccepted != null) onAccepted.run();
                })
                .create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(d -> {
            if (activeFirstLaunch != null && activeFirstLaunch.get() == dialog) {
                activeFirstLaunch = null;
                activeHost = null;
            }
        });
        activeFirstLaunch = new java.lang.ref.WeakReference<>(dialog);
        activeHost = new java.lang.ref.WeakReference<>(activity);
        dialog.show();
    }

    /** 构造带可点击《隐私政策》链接的提示文本（供登录弹窗复用）。 */
    static CharSequence clickableNotice(Activity activity, String prefix, String linkText, String suffix) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        if (prefix != null) sb.append(prefix);
        int start = sb.length();
        sb.append(linkText);
        int end = sb.length();
        if (suffix != null) sb.append(suffix);
        sb.setSpan(new ClickableSpan() {
            @Override
            public void onClick(@NonNull View widget) {
                showFullPolicy(activity);
            }

            @Override
            public void updateDrawState(@NonNull TextPaint ds) {
                super.updateDrawState(ds);
                ds.setColor(G.alarm());
                ds.setUnderlineText(true);
            }
        }, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sb;
    }

    /** 应用内直接阅读完整隐私政策（离线可用，并支持跳转官网在线版）。 */
    static void showFullPolicy(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int hPad = Ui.dp(activity, 22);
        box.setPadding(hPad, Ui.dp(activity, 12), hPad, Ui.dp(activity, 8));

        TextView tv = new TextView(activity);
        tv.setTextSize(13.5f);
        tv.setTextColor(G.SUB);
        tv.setLineSpacing(Ui.dp(activity, 3), 1f);
        tv.setText(FULL_POLICY_TEXT);
        box.addView(tv);

        ScrollView sv = new ScrollView(activity);
        sv.addView(box);

        new AlertDialog.Builder(activity)
                .setTitle("驴驴课表隐私政策")
                .setView(sv)
                .setNeutralButton("在线完整版", (d, w) -> Updater.open(activity, PRIVACY_URL))
                .setPositiveButton("知道了", null)
                .show();
    }

    private static CharSequence buildSummarySpan(Activity activity) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append("欢迎使用驴驴课表！我们非常重视您的个人信息与隐私安全，请在使用前仔细阅读并充分理解");
        int start = sb.length();
        sb.append("《驴驴课表隐私政策》");
        int end = sb.length();
        sb.append("。\n\n");
        sb.append("• 纯本机存储：课表、成绩、培养方案、考试安排与作业待办均仅保存在您设备本地，无自建云端服务器。\n");
        sb.append("• 零定位零相机：本应用不申请位置权限与相机权限，不接入任何第三方广告或统计 SDK。\n");
        sb.append("• 按需联网：仅在您同意后，用于访问学校统一门户同步个人教务数据、按所选校区固定坐标获取天气提示，以及检查应用更新。\n");
        sb.append("• 可选权限：日历读写、通知等权限仅在您主动使用对应功能时申请，拒绝不影响基础课表使用。\n\n");
        sb.append("点击「同意并继续」即表示您已阅读并同意上述政策；如不同意，可点击「不同意并退出」。");

        sb.setSpan(new ClickableSpan() {
            @Override
            public void onClick(@NonNull View widget) {
                showFullPolicy(activity);
            }

            @Override
            public void updateDrawState(@NonNull TextPaint ds) {
                super.updateDrawState(ds);
                ds.setColor(G.alarm());
                ds.setUnderlineText(true);
            }
        }, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sb;
    }

    private static final String FULL_POLICY_TEXT =
            "应用名称：驴驴课表（app.lvlv.timetable）\n"
                    + "更新日期：2026 年 11 月 29 日\n\n"
                    + "一、核心承诺\n"
                    + "驴驴课表是面向山东交通学院在校学生的非官方校园课表工具。本应用无独立账号体系、无自建云端服务器、不收集或上传您的学籍与个人数据、不接入任何第三方广告或统计埋点 SDK。\n\n"
                    + "二、数据存储与安全\n"
                    + "1. 课表、成绩、培养方案、考试安排、同学课表与作业待办均仅保存在本机应用私有目录中。\n"
                    + "2. 可选「自动登录」功能保存的学校统一门户账号密码采用 Android Keystore 托管的 AES-256-GCM 本机加密存储，且禁止系统云备份，可随时在「设置 → 教务账号 → 管理自动登录」中一键忘记并删除。\n"
                    + "3. 导出全量备份或诊断包时均自动排除账号密码、Cookie 与真实姓名学号。\n\n"
                    + "三、系统权限与联网说明\n"
                    + "1. 网络访问：用于直连山东交通学院官方统一门户（*.sdjtu.edu.cn）、按所选校区固定经纬度请求 Open-Meteo 天气预报（开启课块下雨提示时，不获取设备定位）及检查版本更新。\n"
                    + "2. 日历读写（可选）：仅在您主动点击「同步到手机日历」时申请，用于在本机独立账户「驴驴课表」中写入或更新课表与考试日程。\n"
                    + "3. 通知与闹钟（可选）：仅在您开启上课/考试/作业/调课/新成绩提醒时使用。\n"
                    + "4. 本应用不申请位置权限（ACCESS_COARSE_LOCATION / ACCESS_FINE_LOCATION）与相机权限（CAMERA）。\n\n"
                    + "四、您的隐私权利\n"
                    + "您可随时在「设置 → 通用设置 → 高级选项 → 清空本地数据」中彻底删除本机全部数据，或在系统设置中撤回任意可选权限。卸载应用即彻底清除全部本地数据。\n\n"
                    + "五、联系我们\n"
                    + "联系邮箱：3514088137@qq.com\n"
                    + "完整隐私政策网址：https://lvlv.freeblock.cn/privacy.html";
}
