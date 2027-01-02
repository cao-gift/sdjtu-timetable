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
        wrapAndShow(a, d, card, null, false);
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
        ScrollView sv = null;
        if (body != null) {
            sv = new ScrollView(a);
            sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
            sv.addView(body, new ViewGroup.LayoutParams(-1, -2));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, 0, 1f);
            card.addView(sv, slp);
        }
        addActions(a, d, card, positiveLabel, onPositive, negativeLabel, null, neutralLabel, onNeutral, danger);
        wrapAndShow(a, d, card, sv, true);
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
        wrapAndShow(a, d, card, null, false);
        return d;
    }

    private static Dialog buildDialog(Activity a, boolean sheet, boolean cancelable) {
        AnimatedGaugeDialog d = new AnimatedGaugeDialog(a, sheet);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setCancelable(cancelable);
        d.setCanceledOnTouchOutside(cancelable);
        return d;
    }

    /** 统一弹簧进场与丝滑退场的 Gauge 对话框（支持底部面板手势下拉关闭与宽屏最大宽度约束）。 */
    private static final class AnimatedGaugeDialog extends Dialog {
        final boolean sheet;
        private final Activity host;
        private View cardView;
        private View scrollView;
        private boolean dismissing;
        private float baseDim;

        AnimatedGaugeDialog(Activity a, boolean sheet) {
            super(a);
            this.host = a;
            this.sheet = sheet;
        }

        void bindMotionViews(View card, @Nullable View scroll, float dimAmount) {
            this.cardView = card;
            this.scrollView = scroll;
            this.baseDim = dimAmount;
            if (sheet) {
                installSheetDragToDismiss(card, scroll);
            }
        }

        @Override
        public void show() {
            super.show();
            if (cardView == null || !GaugeMotion.enabled()) return;
            if (sheet) {
                cardView.setAlpha(0f);
                cardView.post(() -> {
                    if (dismissing || !isShowing()) return;
                    float h = Math.max(cardView.getHeight(), dp(host, 240));
                    cardView.setTranslationY(h * 0.45f);
                    cardView.animate()
                            .alpha(1f)
                            .setDuration(GaugeMotion.DUR_MICRO)
                            .setInterpolator(GaugeMotion.EASE_OUT)
                            .start();
                    androidx.dynamicanimation.animation.SpringAnimation sy =
                            new androidx.dynamicanimation.animation.SpringAnimation(
                                    cardView, androidx.dynamicanimation.animation.DynamicAnimation.TRANSLATION_Y, 0f);
                    sy.setSpring(GaugeMotion.smooth(0f));
                    sy.start();
                });
            } else {
                cardView.setAlpha(0f);
                cardView.setScaleX(0.94f);
                cardView.setScaleY(0.94f);
                cardView.animate()
                        .alpha(1f)
                        .setDuration(GaugeMotion.DUR_MICRO)
                        .setInterpolator(GaugeMotion.EASE_OUT)
                        .start();
                androidx.dynamicanimation.animation.SpringAnimation sx =
                        new androidx.dynamicanimation.animation.SpringAnimation(
                                cardView, androidx.dynamicanimation.animation.DynamicAnimation.SCALE_X, 1f);
                sx.setSpring(GaugeMotion.snappy(1f));
                sx.start();
                androidx.dynamicanimation.animation.SpringAnimation sy =
                        new androidx.dynamicanimation.animation.SpringAnimation(
                                cardView, androidx.dynamicanimation.animation.DynamicAnimation.SCALE_Y, 1f);
                sy.setSpring(GaugeMotion.snappy(1f));
                sy.start();
            }
        }

        void dismissImmediate() {
            dismissing = true;
            if (cardView != null) cardView.animate().cancel();
            if (isShowing()) super.dismiss();
        }

        @Override
        public void dismiss() {
            if (dismissing) return;
            if (!isShowing() || cardView == null || !GaugeMotion.enabled()
                    || host.isFinishing() || host.isDestroyed()) {
                dismissing = true;
                super.dismiss();
                return;
            }
            dismissing = true;
            cardView.animate().cancel();
            if (sheet) {
                float dist = Math.max(cardView.getHeight(), dp(host, 220));
                cardView.animate()
                        .translationY(dist * 0.55f)
                        .alpha(0f)
                        .setDuration(155L)
                        .setInterpolator(GaugeMotion.EASE_EXIT)
                        .withEndAction(() -> {
                            if (isShowing()) super.dismiss();
                        })
                        .start();
            } else {
                cardView.animate()
                        .scaleX(0.96f)
                        .scaleY(0.96f)
                        .alpha(0f)
                        .setDuration(125L)
                        .setInterpolator(GaugeMotion.EASE_EXIT)
                        .withEndAction(() -> {
                            if (isShowing()) super.dismiss();
                        })
                        .start();
            }
        }

        @android.annotation.SuppressLint("ClickableViewAccessibility")
        private void installSheetDragToDismiss(View card, @Nullable View scroll) {
            final float slop = android.view.ViewConfiguration.get(host).getScaledTouchSlop();
            final float d = host.getResources().getDisplayMetrics().density;
            final float[] downY = {0f};
            final boolean[] dragging = {false};
            final android.view.VelocityTracker[] vt = {null};
            card.setOnTouchListener((v, e) -> {
                if (dismissing) return false;
                if (vt[0] == null) vt[0] = android.view.VelocityTracker.obtain();
                vt[0].addMovement(e);
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        downY[0] = e.getRawY();
                        dragging[0] = false;
                        return true;
                    case android.view.MotionEvent.ACTION_MOVE: {
                        float dy = e.getRawY() - downY[0];
                        boolean scrollAtTop = scroll == null || !scroll.canScrollVertically(-1);
                        if (!dragging[0] && Math.abs(dy) > slop && (dy > 0f && scrollAtTop || dy < 0f && scrollAtTop)) {
                            dragging[0] = true;
                        }
                        if (dragging[0]) {
                            float ty = dy >= 0f ? dy : GaugeMotion.rubberBand(dy, 18f * d);
                            card.setTranslationY(ty);
                            Window w = getWindow();
                            if (w != null && baseDim > 0f && card.getHeight() > 0) {
                                float p = Math.max(0f, Math.min(1f, dy / (card.getHeight() * 0.9f)));
                                w.setDimAmount(baseDim * (1f - p * 0.85f));
                            }
                            return true;
                        }
                        return false;
                    }
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL: {
                        float vy = 0f;
                        if (vt[0] != null) {
                            vt[0].computeCurrentVelocity(1000);
                            vy = vt[0].getYVelocity();
                            vt[0].recycle();
                            vt[0] = null;
                        }
                        if (dragging[0]) {
                            dragging[0] = false;
                            float dy = e.getRawY() - downY[0];
                            float threshold = Math.max(dp(host, 84), card.getHeight() * 0.28f);
                            boolean shouldClose = e.getActionMasked() == android.view.MotionEvent.ACTION_UP
                                    && (dy > threshold || (dy > dp(host, 24) && vy > 900f * d));
                            if (shouldClose) {
                                dismiss();
                            } else {
                                Window w = getWindow();
                                if (w != null) w.setDimAmount(baseDim);
                                androidx.dynamicanimation.animation.SpringAnimation back =
                                        new androidx.dynamicanimation.animation.SpringAnimation(
                                                card, androidx.dynamicanimation.animation.DynamicAnimation.TRANSLATION_Y, 0f);
                                back.setSpring(GaugeMotion.smooth(0f));
                                back.start();
                            }
                            return true;
                        }
                        return false;
                    }
                }
                return false;
            });
        }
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
        GaugeMotion.attachPress(tv, GaugeMotion.PRESS_CHIP);
        return tv;
    }

    private static void wrapAndShow(Activity a, Dialog d, LinearLayout card, @Nullable View scrollView, boolean sheet) {
        FrameLayout frame = new FrameLayout(a);
        int screenW = a.getResources().getDisplayMetrics().widthPixels;
        int maxW = dp(a, sheet ? 560 : 440);
        int cardW = sheet
                ? Math.min(screenW, maxW)
                : Math.min(screenW - dp(a, 44), maxW);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                cardW, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (sheet) {
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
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
        float dim = G.GLASS ? 0.24f : 0.30f;
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            w.setWindowAnimations(0);
            w.setDimAmount(dim);
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
            w.setGravity(sheet ? Gravity.BOTTOM : Gravity.CENTER);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        if (d instanceof AnimatedGaugeDialog) {
            ((AnimatedGaugeDialog) d).bindMotionViews(card, scrollView, dim);
        }
        if (!a.isFinishing() && !a.isDestroyed()) {
            if (a instanceof androidx.lifecycle.LifecycleOwner owner) {
                // Activity 重建时关闭仍在显示的窗口。保留调用方自己的 dismiss 回调。
                androidx.lifecycle.DefaultLifecycleObserver observer = new androidx.lifecycle.DefaultLifecycleObserver() {
                    @Override public void onDestroy(androidx.lifecycle.LifecycleOwner source) {
                        if (d instanceof AnimatedGaugeDialog) ((AnimatedGaugeDialog) d).dismissImmediate();
                        else if (d.isShowing()) d.dismiss();
                    }
                };
                frame.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                    @Override public void onViewAttachedToWindow(View view) {
                        owner.getLifecycle().addObserver(observer);
                    }

                    @Override public void onViewDetachedFromWindow(View view) {
                        owner.getLifecycle().removeObserver(observer);
                    }
                });
            }
            d.show();
        }
    }

    private static int dp(Activity a, float v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }
}
