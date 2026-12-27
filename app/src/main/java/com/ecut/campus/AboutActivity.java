package com.ecut.campus;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

/** 二级页：关于。项目主页、检查更新、隐私声明与联系方式。 */
public class AboutActivity extends AppCompatActivity {
    private TextView updateTrail;
    private TextView updateSub;
    private boolean checking;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        G.init(this);
        render();
        if (Updater.hasUpdateSource() && Prefs.isPrivacyAccepted(this)) check(false);
    }

    private static String rowIndex(int n) {
        return String.format(java.util.Locale.US, "%02d", n);
    }

    private void render() {
        LinearLayout col = Ui.page(this, "设置", getString(R.string.app_name), "v" + BuildConfig.VERSION_NAME
                + " · 山东交通学院校园课表工具");

        Ui.label(this, col, "PROJECT · 项目");
        LinearLayout c1 = Ui.card(this, col);
        int idx = 1;
        if (Updater.hasOfficialSite()) {
            Ui.row(this, c1, rowIndex(idx++), "官方网站", "获取最新版与更新日志", "访问 ›",
                    v -> Updater.open(this, Updater.SITE_URL));
        }
        if (Updater.hasUpdateSource()) {
            String cachedTag = Updater.availableUpdateTag(this);
            boolean hasCached = !cachedTag.isEmpty();
            View upd = Ui.row(this, c1, rowIndex(idx++), "检查更新",
                    hasCached ? ("发现新版本 " + cachedTag) : "点击检测是否有新版本",
                    hasCached ? "● NEW" : "检查", v -> check(true));
            bindUpdateRow(upd);
            if (hasCached) setUpdate("发现新版本 " + cachedTag, "● NEW", G.alarm());
        }
        if (Updater.hasUpdateSource()) {
            final View[] autoRow = new View[1];
            autoRow[0] = Ui.row(this, c1, rowIndex(idx++), "自动检查更新", "联网时静默检测新版本",
                    Prefs.updateAutoCheck(this) ? "ON" : "OFF", v -> {
                        boolean next = !Prefs.updateAutoCheck(this);
                        Prefs.setUpdateAutoCheck(this, next);
                        if (autoRow[0] instanceof LinearLayout) {
                            LinearLayout r = (LinearLayout) autoRow[0];
                            if (r.getChildCount() > 2 && r.getChildAt(2) instanceof TextView) {
                                ((TextView) r.getChildAt(2)).setText(next ? "ON" : "OFF");
                            }
                        }
                    });
        }
        if (Updater.hasReleaseRepository()) {
            Ui.row(this, c1, rowIndex(idx++), "开源仓库", "查看源码与问题反馈", "访问 ›",
                    v -> Updater.open(this, Updater.REPO_URL));
        }
        Ui.row(this, c1, rowIndex(idx++), "隐私声明", "本地存储与权限使用说明", "查看 ›",
                v -> PrivacyConsent.showFullPolicy(this));

        Ui.label(this, col, "CONTACT · 联系反馈");
        LinearLayout c2 = Ui.card(this, col);
        Ui.row(this, c2, "01", "联系邮箱", Updater.FEEDBACK_EMAIL, "COPY", v -> copyEmail());

        TextView note = Ui.text(this, col,
                "非官方校园工具，数据以学校教务为准。\n课表、成绩与可选自动登录凭据均仅保存在本机。",
                12f, G.MUTE);
        note.setGravity(Gravity.CENTER);
        note.setLineSpacing(Ui.dp(this, 3), 1f);
        note.setPadding(Ui.dp(this, 8), Ui.dp(this, 22), Ui.dp(this, 8), 0);

        TextView ver = Ui.text(this, col, "v" + BuildConfig.VERSION_NAME + " · BUILD " + BuildConfig.VERSION_CODE,
                11f, G.MUTE);
        ver.setGravity(Gravity.CENTER);
        ver.setTypeface(android.graphics.Typeface.MONOSPACE);
        ver.setPadding(Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 8));
    }

    /** Ui.row 返回的行：[序号, 文字列, 右侧]；拿到副标题和右侧标记，用来显示检查结果。 */
    private void bindUpdateRow(View row) {
        LinearLayout r = (LinearLayout) row;
        LinearLayout texts = (LinearLayout) r.getChildAt(1);
        updateSub = texts.getChildCount() > 1 ? (TextView) texts.getChildAt(1) : null;
        updateTrail = (TextView) r.getChildAt(2);
    }

    private void setUpdate(String sub, String trail, int color) {
        if (updateSub != null) updateSub.setText(sub);
        if (updateTrail != null) {
            updateTrail.setText(trail);
            updateTrail.setTextColor(color);
        }
    }

    private void check(boolean userTap) {
        if (checking) return;
        checking = true;
        setUpdate("正在检查…", "…", G.MUTE);
        Updater.fetchLatest(this, r -> {
            checking = false;
            if (isFinishing()) return;
            if (r == null) {
                setUpdate(Updater.hasOfficialSite()
                        ? "检查更新失败，稍后再试或访问官网"
                        : "连不上更新源，稍后再试", "重试", G.MUTE);
                return;
            }
            Updater.recordCheckResult(this, r);
            if (Updater.isNewer(r)) {
                setUpdate("新版本 " + r.tag + " 可以下载", "● NEW", G.alarm());
                if (userTap) Updater.showDialog(this, r, false);
            } else {
                setUpdate("已是最新版本", "✓", G.MUTE);
                if (userTap) GaugeNotice.show(this, "已是最新版本");
            }
        });
    }

    private void copyEmail() {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("email", Updater.FEEDBACK_EMAIL));
        }
        GaugeNotice.show(this, "已复制 " + Updater.FEEDBACK_EMAIL);
    }
}
