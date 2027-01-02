package com.ecut.campus;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.ecut.campus.data.Timetable;
import com.ecut.campus.data.TimetableShare;
import com.ecut.campus.data.TimetableStore;

import java.util.Locale;

/** 三级页：分享课表（纸墨课表图片导出 + 扫码二维码 + 文本分享码）。 */
public class ShareActivity extends AppCompatActivity {

    private boolean posterIncludeQr = true;
    private boolean posterCurrentWeek = true;
    private boolean posterDarkMode = false;
    private volatile int posterReqSeq = 0;
    private boolean posterPending;
    private Bitmap posterPreview;
    private Bitmap qrBitmap;
    private ImageView posterImageView;
    private ImageView qrImageView;
    private Timetable timetable;
    private ScheduleSettings sched;
    private String shareCode;
    private int currentWeek = 1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        G.init(this);
        posterDarkMode = G.NIGHT;
        timetable = TimetableStore.load(this);
        sched = ScheduleSettingsStore.load(this);
        currentWeek = Prefs.hasCurrentWeek(this) ? Prefs.currentWeek(this) : 1;

        LinearLayout col = Ui.page(this, "同学", "分享我的课表", "导出纸墨课表图片、扫码二维码或分享码");

        if (timetable.courses.isEmpty()) {
            Ui.label(this, col, "EMPTY");
            Ui.text(this, col, "还没有课表。先在课表页同步或导入。", 14f, G.SUB);
            return;
        }
        try {
            shareCode = TimetableShare.encode(timetable, Prefs.shareName(this), sched.toShare());
        } catch (Exception e) {
            shareCode = "";
            posterIncludeQr = false;
            Ui.text(this, col, "无法生成分享码，仍可导出课表图片或在设置里导出课表文件。", 14f, G.SUB);
        }

        // ===== 01 纸墨课表图片导出 =====
        Ui.label(this, col, "POSTER · 纸墨课表图片");
        LinearLayout posterCard = Ui.card(this, col);
        LinearLayout pPad = new LinearLayout(this);
        pPad.setOrientation(LinearLayout.VERTICAL);
        pPad.setPadding(Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16));
        posterCard.addView(pPad);

        // 选项切换行（本周/全学期 + 附带二维码 + 浅纸/深墨）
        LinearLayout optRow = new LinearLayout(this);
        optRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView weekToggle = new TextView(this);
        TextView qrToggle = new TextView(this);
        if (shareCode.isEmpty()) qrToggle.setVisibility(android.view.View.GONE);
        TextView darkToggle = new TextView(this);
        weekToggle.setGravity(Gravity.CENTER);
        qrToggle.setGravity(Gravity.CENTER);
        darkToggle.setGravity(Gravity.CENTER);
        weekToggle.setTextSize(11.5f);
        qrToggle.setTextSize(11.5f);
        darkToggle.setTextSize(11.5f);
        weekToggle.setPadding(Ui.dp(this, 6), Ui.dp(this, 7), Ui.dp(this, 6), Ui.dp(this, 7));
        qrToggle.setPadding(Ui.dp(this, 6), Ui.dp(this, 7), Ui.dp(this, 6), Ui.dp(this, 7));
        darkToggle.setPadding(Ui.dp(this, 6), Ui.dp(this, 7), Ui.dp(this, 6), Ui.dp(this, 7));
        Runnable refreshOpts = () -> {
            weekToggle.setText(posterCurrentWeek
                    ? String.format(Locale.US, "第 %02d 周", currentWeek) : "全学期");
            Ui.choice(weekToggle, posterCurrentWeek, false);
            qrToggle.setText(posterIncludeQr ? "二维码：开" : "二维码：关");
            Ui.choice(qrToggle, posterIncludeQr, false);
            darkToggle.setText(posterDarkMode ? "深墨底" : "浅纸底");
            Ui.choice(darkToggle, posterDarkMode, false);
        };
        weekToggle.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            posterCurrentWeek = !posterCurrentWeek;
            refreshOpts.run();
            rebuildPosterPreview();
        });
        qrToggle.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            posterIncludeQr = !posterIncludeQr;
            refreshOpts.run();
            rebuildPosterPreview();
        });
        darkToggle.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            posterDarkMode = !posterDarkMode;
            refreshOpts.run();
            rebuildPosterPreview();
        });
        refreshOpts.run();
        optRow.addView(weekToggle, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(0, -2, 1f);
        qlp.leftMargin = Ui.dp(this, 6);
        optRow.addView(qrToggle, qlp);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, -2, 0.85f);
        dlp.leftMargin = Ui.dp(this, 6);
        optRow.addView(darkToggle, dlp);
        pPad.addView(optRow);

        FrameLayout previewFrame = new FrameLayout(this);
        GradientDrawable pbg = new GradientDrawable();
        pbg.setCornerRadius(Ui.dp(this, 8));
        pbg.setColor(G.PAPER);
        pbg.setStroke(Math.max(1, Ui.dp(this, 1)), G.LINE);
        previewFrame.setBackground(pbg);
        previewFrame.setClipToOutline(true);
        posterImageView = new ImageView(this);
        posterImageView.setAdjustViewBounds(true);
        posterImageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        posterImageView.setMaxHeight(Ui.dp(this, 360));
        posterImageView.setContentDescription("纸墨课表图片预览");
        previewFrame.addView(posterImageView, new FrameLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams pfl = new LinearLayout.LayoutParams(-1, -2);
        pfl.topMargin = Ui.dp(this, 12);
        pPad.addView(previewFrame, pfl);

        LinearLayout pActions = new LinearLayout(this);
        pActions.setOrientation(LinearLayout.HORIZONTAL);
        TextView saveImgBtn = Ui.button(this, "存到相册", true, v -> exportPoster(true));
        TextView shareImgBtn = Ui.button(this, "分享图片", false, v -> exportPoster(false));
        pActions.addView(saveImgBtn, new LinearLayout.LayoutParams(0, Ui.dp(this, 46), 1f));
        LinearLayout.LayoutParams sil = new LinearLayout.LayoutParams(0, Ui.dp(this, 46), 1f);
        sil.leftMargin = Ui.dp(this, 10);
        pActions.addView(shareImgBtn, sil);
        LinearLayout.LayoutParams pal = new LinearLayout.LayoutParams(-1, -2);
        pal.topMargin = Ui.dp(this, 12);
        pPad.addView(pActions, pal);

        rebuildPosterPreview();

        if (shareCode.isEmpty()) return;

        // ===== 02 扫码二维码与分享码 =====
        Ui.label(this, col, "QR & CODE · 同学扫码导入");
        FrameLayout qrBox = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.dp(this, 8));
        bg.setColor(G.CARD);
        bg.setStroke(Math.max(1, Ui.dp(this, 1)), G.LINE);
        qrBox.setBackground(bg);
        int pad = Ui.dp(this, 16);
        qrBox.setPadding(pad, pad, pad, pad);
        ImageView iv = new ImageView(this);
        iv.setAdjustViewBounds(true);
        qrImageView = iv;
        // 二维码始终用高对比「深墨前景色 + 浅纸静区」，避免深色模式反色影响扫码识别
        int qrDark = androidx.core.content.ContextCompat.getColor(this, R.color.g_ink);
        int qrLight = androidx.core.content.ContextCompat.getColor(this, R.color.g_card);
        if (G.NIGHT) {
            int swap = qrDark;
            qrDark = qrLight;
            qrLight = swap;
        }
        final int finalQrDark = qrDark;
        final int finalQrLight = qrLight;
        qrBox.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        col.addView(qrBox, new LinearLayout.LayoutParams(-1, -2));

        TextView meta = new TextView(this);
        meta.setText(meta.getContext().getString(R.string.text_share_activity_meta, timetable.courses.size(), shareCode.length()));
        meta.setTypeface(Typeface.MONOSPACE);
        meta.setTextSize(11f);
        meta.setTextColor(G.MUTE);
        meta.setGravity(Gravity.CENTER);
        meta.setPadding(0, Ui.dp(this, 8), 0, 0);
        col.addView(meta, new LinearLayout.LayoutParams(-1, -2));

        Bg.io(() -> QrBitmap.make(shareCode, 900, finalQrDark, finalQrLight), qr -> {
            if (isFinishing() || isDestroyed()) {
                if (qr != null) qr.recycle();
                return;
            }
            if (qr != null) {
                Bitmap old = qrBitmap;
                qrBitmap = qr;
                iv.setImageBitmap(qr);
                if (old != null && old != qr && !old.isRecycled()) old.recycle();
            } else {
                meta.setText(meta.getContext().getString(R.string.text_share_activity_meta_2, timetable.courses.size(), shareCode.length()));
            }
        });

        String message = (Prefs.shareName(this).isEmpty() ? "我" : Prefs.shareName(this))
                + "的课表，用「驴驴课表」→ 设置 → 同学课表 → 粘贴分享码 导入：\n" + shareCode;

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView send = Ui.button(this, "发给同学", true, v -> {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_TEXT, message);
            ShareFiles.launch(this, Intent.createChooser(i, "发给同学"), -1);
        });
        TextView copy = Ui.button(this, "复制分享码", false, v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("驴驴课表", message));
            GaugeNotice.show(this, "已复制，去微信粘贴给同学");
        });
        row.addView(send, new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f));
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f);
        cl.leftMargin = Ui.dp(this, 10);
        row.addView(copy, cl);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
        rl.topMargin = Ui.dp(this, 14);
        col.addView(row, rl);

        TextView tip = new TextView(this);
        tip.setText("面对面：对方在「同学课表 → 识别同学二维码」拍照或选图识别。\n不在身边：发分享码，对方复制整段消息后点「粘贴分享码」。");
        tip.setTextSize(12f);
        tip.setTextColor(G.SUB);
        tip.setLineSpacing(0, 1.3f);
        tip.setPadding(0, Ui.dp(this, 14), 0, 0);
        col.addView(tip);
    }

    private void rebuildPosterPreview() {
        int week = posterCurrentWeek ? currentWeek : 0;
        int days = Prefs.displayDays(this);
        boolean qr = posterIncludeQr;
        boolean dark = posterDarkMode;
        final int seq = ++posterReqSeq;
        posterPending = true;
        android.content.Context app = getApplicationContext();
        Bg.io(() -> {
            if (seq != posterReqSeq) return null;
            try {
                return TimetablePoster.render(app, timetable, sched, week, days, qr, shareCode, dark);
            } catch (RuntimeException | OutOfMemoryError error) {
                return null;
            }
        }, bmp -> {
            if (isFinishing() || isDestroyed() || seq != posterReqSeq) {
                if (bmp != null) bmp.recycle();
                return;
            }
            posterPending = false;
            posterPreview = bmp;
            if (posterImageView != null) {
                boolean hadPrev = posterImageView.getDrawable() != null;
                posterImageView.setImageBitmap(bmp);
                if (bmp != null && hadPrev && GaugeMotion.enabled()) {
                    posterImageView.animate().cancel();
                    posterImageView.setAlpha(0.55f);
                    posterImageView.animate().alpha(1f)
                            .setDuration(GaugeMotion.DUR_STANDARD)
                            .setInterpolator(GaugeMotion.EASE_OUT)
                            .start();
                }
            }
            if (bmp == null) GaugeNotice.showLong(this, "课表图片生成失败，请切换选项后重试");
        });
    }

    private void exportPoster(boolean saveGallery) {
        if (posterPending || posterPreview == null || posterPreview.isRecycled()) {
            GaugeNotice.show(this, posterPending ? "图片正在生成，请稍候" : "请切换选项重新生成图片");
            return;
        }
        String suffix = (posterCurrentWeek ? ("w" + currentWeek) : "all") + (posterDarkMode ? "_dark" : "");
        String fn = "lvlv_timetable_" + suffix + ".png";
        if (saveGallery) TimetablePoster.saveToGallery(this, posterPreview, fn);
        else TimetablePoster.share(this, posterPreview, fn);
    }

    @Override
    protected void onDestroy() {
        posterReqSeq++;
        if (posterImageView != null) posterImageView.setImageDrawable(null);
        if (qrImageView != null) qrImageView.setImageDrawable(null);
        // 正在导出的后台任务仍可能读取这张图，由最后一个持有者释放。
        posterPreview = null;
        if (qrBitmap != null && !qrBitmap.isRecycled()) {
            qrBitmap.recycle();
            qrBitmap = null;
        }
        super.onDestroy();
    }
}
