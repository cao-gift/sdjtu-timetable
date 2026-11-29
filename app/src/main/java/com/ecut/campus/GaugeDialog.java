package com.ecut.campus;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.Locale;

/**
 * 统一的「刻度 Gauge / 纸墨 & 磨砂玻璃」弹窗与底部选择面板。
 * 替代系统默认 AlertDialog / NumberPicker / 原生单选框，保证浅色、深色、磨砂玻璃与宽字距字体下观感一致。
 */
public final class GaugeDialog {

    public interface OnPick {
        void onPick(int index);
    }

    private GaugeDialog() {}

    /**
     * 纸墨列表选择面板（底部弹出）：支持纯动作列表（checkedIndex < 0）或单选列表（checkedIndex >= 0）。
     */
    public static Dialog pickList(Activity a, @Nullable String caption, String title,
                                  String[] items, int checkedIndex, OnPick onPick) {
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);

        final Dialog[] holder = new Dialog[1];
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            if (i > 0) {
                View hair = new View(a);
                hair.setBackgroundColor(G.LINE);
                LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, 1);
                hlp.leftMargin = dp(a, 46);
                hlp.rightMargin = dp(a, 18);
                list.addView(hair, hlp);
            }
            boolean selected = checkedIndex >= 0 && i == checkedIndex;
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(a, 52));
            row.setPadding(dp(a, 18), dp(a, 12), dp(a, 18), dp(a, 12));
            row.setBackgroundResource(Ui.selectable(a, false));

            TextView lead = new TextView(a);
            lead.setTypeface(Typeface.MONOSPACE, selected ? Typeface.BOLD : Typeface.NORMAL);
            lead.setTextSize(selected ? 12f : 11f);
            if (checkedIndex >= 0) {
                lead.setText(selected ? "●" : "○");
                lead.setTextColor(selected ? (G.GLASS ? G.INK : G.ACCENT) : G.MUTE);
            } else {
                lead.setText(String.format(Locale.US, "%02d", i + 1));
                lead.setTextColor(G.MUTE);
            }
            row.addView(lead, new LinearLayout.LayoutParams(dp(a, 28), -2));

            TextView tv = new TextView(a);
            tv.setText(items[i]);
            tv.setTextSize(15f);
            tv.setTextColor(G.INK);
            tv.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            row.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));

            if (selected) {
                TextView mark = new TextView(a);
                mark.setText("当前");
                mark.setTypeface(Typeface.MONOSPACE);
                mark.setTextSize(11f);
                mark.setTextColor(G.MUTE);
                mark.setPadding(dp(a, 8), 0, 0, 0);
                row.addView(mark);
            }

            row.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                if (holder[0] != null) holder[0].dismiss();
                if (onPick != null) onPick.onPick(idx);
            });
            list.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }

        holder[0] = showSheet(a, caption, title, null, list, null, null, "取消", null, null, false, true);
        return holder[0];
    }

    /** 纸墨确认弹窗（可标记危险操作按钮为朱砂/砖红）。 */
    public static Dialog confirm(Activity a, @Nullable String caption, String title, String message,
                                 String positiveLabel, boolean danger, Runnable onConfirm) {
        return showCenter(a, caption, title, message, null, positiveLabel, onConfirm,
                "取消", null, null, danger, true);
    }

    /** 纸墨信息卡（如考试详情、调休说明、已标记课块恢复）。 */
    public static Dialog info(Activity a, @Nullable String caption, String title, String message,
                              String positiveLabel, @Nullable Runnable onPositive,
                              @Nullable String negativeLabel) {
        return showCenter(a, caption, title, message, null, positiveLabel, onPositive,
                negativeLabel, null, null, false, true);
    }

    /** 带中性按钮的信息卡（例如「恢复原样 / 编辑课程 / 关闭」）。 */
    public static Dialog info(Activity a, @Nullable String caption, String title, String message,
                              String positiveLabel, @Nullable Runnable onPositive,
                              @Nullable String negativeLabel,
                              @Nullable String neutralLabel, @Nullable Runnable onNeutral) {
        return showCenter(a, caption, title, message, null, positiveLabel, onPositive,
                negativeLabel, neutralLabel, onNeutral, false, true);
    }

    /** 自定义内容面板（底部弹出，适合输入、调课选择等交互表单）。 */
    public static Dialog sheet(Activity a, @Nullable String caption, String title, @Nullable String message,
                               View body, @Nullable String positiveLabel, @Nullable Runnable onPositive,
                               @Nullable String negativeLabel,
                               @Nullable String neutralLabel, @Nullable Runnable onNeutral) {
        return showSheet(a, caption, title, message, body, positiveLabel, onPositive,
                negativeLabel, neutralLabel, onNeutral, false, true);
    }

    /** 居中自定义弹窗（支持不可点击外部关闭，适合同步进度卡等）。 */
    public static Dialog centerCustom(Activity a, @Nullable String caption, String title, @Nullable String message,
                                      @Nullable View body, @Nullable String positiveLabel, @Nullable Runnable onPositive,
                                      @Nullable String negativeLabel, @Nullable Runnable onNegative,
                                      boolean cancelable) {
        Dialog d = buildDialog(a, false, cancelable);
        LinearLayout card = buildCard(a, false);
        addHeader(a, card, caption, title, message);
        if (body != null) {
            card.addView(body, new LinearLayout.LayoutParams(-1, -2));
        }
        addActions(a, d, card, positiveLabel, onPositive, negativeLabel, onNegative, null, null, false);
        wrapAndShow(a, d, card, false);
        return d;
    }

    private static Dialog showSheet(Activity a, @Nullable String caption, String title, @Nullable String message,
                                    @Nullable View body,
                                    @Nullable String positiveLabel, @Nullable Runnable onPositive,
                                    @Nullable String negativeLabel,
                                    @Nullable String neutralLabel, @Nullable Runnable onNeutral,
                                    boolean danger, boolean cancelable) {
        Dialog d = buildDialog(a, true, cancelable);
        LinearLayout card = buildCard(a, true);
        // 顶部极简抓手条（仅底部面板）
        View handle = new View(a);
        GradientDrawable hbg = new GradientDrawable();
        hbg.setCornerRadius(dp(a, 2));
        hbg.setColor(G.STROKE);
        handle.setBackground(hbg);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(a, 34), dp(a, 3.5f));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.topMargin = dp(a, 10);
        hlp.bottomMargin = dp(a, 4);
        card.addView(handle, hlp);

        addHeader(a, card, caption, title, message);
        if (body != null) {
            ScrollView sv = new ScrollView(a);
            sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
            sv.addView(body, new ViewGroup.LayoutParams(-1, -2));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, 0, 1f);
            card.addView(sv, slp);
        }
        addActions(a, d, card, positiveLabel, onPositive, negativeLabel, null, neutralLabel, onNeutral, danger);
        wrapAndShow(a, d, card, true);
        return d;
    }

    private static Dialog showCenter(Activity a, @Nullable String caption, String title, @Nullable String message,
                                     @Nullable View body,
                                     @Nullable String positiveLabel, @Nullable Runnable onPositive,
                                     @Nullable String negativeLabel,
                                     @Nullable String neutralLabel, @Nullable Runnable onNeutral,
                                     boolean danger, boolean cancelable) {
        Dialog d = buildDialog(a, false, cancelable);
        LinearLayout card = buildCard(a, false);
        addHeader(a, card, caption, title, message);
        if (body != null) {
            card.addView(body, new LinearLayout.LayoutParams(-1, -2));
        }
        addActions(a, d, card, positiveLabel, onPositive, negativeLabel, null, neutralLabel, onNeutral, danger);
        wrapAndShow(a, d, card, false);
        return d;
    }

    private static Dialog buildDialog(Activity a, boolean sheet, boolean cancelable) {
        Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setCancelable(cancelable);
        d.setCanceledOnTouchOutside(cancelable);
        return d;
    }

    private static LinearLayout buildCard(Activity a, boolean sheet) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        float r = dp(a, G.GLASS ? 22f : (sheet ? 14f : 8f));
        if (sheet) {
            bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        } else {
            bg.setCornerRadius(r);
        }
        bg.setColor(G.dialogSurfaceColor(a));
        bg.setStroke(Math.max(1, dp(a, G.GLASS ? 1f : 0.8f)),
                G.GLASS ? a.getColor(R.color.glass_dialog_stroke) : G.CARD_STROKE);
        card.setBackground(bg);
        card.setClipToOutline(true);
        return card;
    }

    private static void addHeader(Activity a, LinearLayout card, @Nullable String caption,
                                  @Nullable String title, @Nullable String message) {
        boolean hasCap = !TextUtils.isEmpty(caption);
        boolean hasTitle = !TextUtils.isEmpty(title);
        boolean hasMsg = !TextUtils.isEmpty(message);
        if (!hasCap && !hasTitle && !hasMsg) return;

        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(a, 20), dp(a, 14), dp(a, 20), dp(a, 10));

        if (hasCap) {
            TextView cap = new TextView(a);
            cap.setText(caption);
            cap.setTypeface(Typeface.MONOSPACE);
            cap.setLetterSpacing(0.08f);
            cap.setTextSize(10.5f);
            cap.setTextColor(G.MUTE);
            head.addView(cap);
        }
        if (hasTitle) {
            TextView tv = new TextView(a);
            tv.setText(title);
            tv.setTextSize(17.5f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setTextColor(G.INK);
            if (hasCap) tv.setPadding(0, dp(a, 4), 0, 0);
            head.addView(tv);
        }
        if (hasMsg) {
            TextView mv = new TextView(a);
            mv.setText(message);
            mv.setTextSize(13.5f);
            mv.setTextColor(G.SUB);
            mv.setLineSpacing(dp(a, 3), 1f);
            mv.setPadding(0, dp(a, 8), 0, 0);
            head.addView(mv);
        }
        card.addView(head, new LinearLayout.LayoutParams(-1, -2));
    }

    private static void addActions(Activity a, Dialog d, LinearLayout card,
                                   @Nullable String positiveLabel, @Nullable Runnable onPositive,
                                   @Nullable String negativeLabel, @Nullable Runnable onNegative,
                                   @Nullable String neutralLabel, @Nullable Runnable onNeutral,
                                   boolean danger) {
        boolean hasPos = !TextUtils.isEmpty(positiveLabel);
        boolean hasNeg = !TextUtils.isEmpty(negativeLabel);
        boolean hasNeu = !TextUtils.isEmpty(neutralLabel);
        if (!hasPos && !hasNeg && !hasNeu) {
            card.setPadding(0, 0, 0, dp(a, 10));
            return;
        }
        View hair = new View(a);
        hair.setBackgroundColor(G.LINE);
        card.addView(hair, new LinearLayout.LayoutParams(-1, 1));

        LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        bar.setPadding(dp(a, 14), dp(a, 10), dp(a, 14), dp(a, 12));

        if (hasNeu) {
            TextView neu = actionTextBtn(a, neutralLabel, G.SUB, false);
            neu.setOnClickListener(v -> {
                d.dismiss();
                if (onNeutral != null) onNeutral.run();
            });
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-2, dp(a, 42));
            bar.addView(neu, nlp);
            View spacer = new View(a);
            bar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        }

        if (hasNeg) {
            TextView neg = actionTextBtn(a, negativeLabel, G.SUB, false);
            neg.setOnClickListener(v -> {
                d.dismiss();
                if (onNegative != null) onNegative.run();
            });
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-2, dp(a, 42));
            if (hasPos) nlp.rightMargin = dp(a, 8);
            bar.addView(neg, nlp);
        }

        if (hasPos) {
            TextView pos = Ui.button(a, positiveLabel, !danger, v -> {
                d.dismiss();
                if (onPositive != null) onPositive.run();
            });
            pos.setMinHeight(dp(a, 42));
            pos.setPadding(dp(a, 18), 0, dp(a, 18), 0);
            if (danger) {
                pos.setTextColor(G.alarm());
            }
            bar.addView(pos, new LinearLayout.LayoutParams(-2, dp(a, 42)));
        }

        card.addView(bar, new LinearLayout.LayoutParams(-1, -2));
    }

    private static TextView actionTextBtn(Activity a, String label, int color, boolean bold) {
        TextView tv = new TextView(a);
        tv.setText(label);
        tv.setTextSize(14f);
        tv.setTextColor(color);
        tv.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(a, 14), 0, dp(a, 14), 0);
        tv.setBackgroundResource(Ui.selectable(a, false));
        return tv;
    }

    private static void wrapAndShow(Activity a, Dialog d, LinearLayout card, boolean sheet) {
        FrameLayout frame = new FrameLayout(a);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (sheet) {
            lp.gravity = Gravity.BOTTOM;
            int maxH = Math.round(a.getResources().getDisplayMetrics().heightPixels * 0.82f);
            card.setLayoutParams(lp);
            frame.addView(card, lp);
            // 防止超长列表超出屏幕
            frame.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if (card.getHeight() > maxH) {
                    ViewGroup.LayoutParams clp = card.getLayoutParams();
                    clp.height = maxH;
                    card.setLayoutParams(clp);
                }
            });
        } else {
            int margin = dp(a, 22);
            lp.setMargins(margin, margin, margin, margin);
            lp.gravity = Gravity.CENTER;
            frame.addView(card, lp);
        }
        d.setContentView(frame);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            w.setDimAmount(G.GLASS ? 0.24f : 0.30f);
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    sheet ? WindowManager.LayoutParams.WRAP_CONTENT : WindowManager.LayoutParams.WRAP_CONTENT);
            w.setGravity(sheet ? Gravity.BOTTOM : Gravity.CENTER);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        if (!a.isFinishing() && !a.isDestroyed()) {
            d.show();
        }
    }

    private static int dp(Activity a, float v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }
}
