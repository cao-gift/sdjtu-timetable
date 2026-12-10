package com.ecut.campus;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

/**
 * 统一的「刻度 Gauge / 纸墨 & 磨砂玻璃」底部轻提示条（替代系统 Toast 与原生 Snackbar）：
 * - 支持普通轻提示与带「撤销」动作的可回退提示；
 * - 纸墨主题采用实心墨底 + 纸字 + 朱砂动作字；玻璃主题采用近不透明磨砂片 + 墨字；
 * - 自动避让底部系统导航栏与主页悬浮 CapsuleDock；无 Activity 宿主时静默退回系统 Toast。
 */
public final class GaugeNotice {

    private static final int TAG_KEY = 0x7F0B474E; // 'G' 'N'
    private static final long DURATION_SHORT = 2300L;
    private static final long DURATION_LONG = 3800L;
    private static final long DURATION_UNDO = 5000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private GaugeNotice() {}

    public static void show(Context ctx, CharSequence text) {
        showInternal(ctx, text, DURATION_SHORT, null, null, null);
    }

    public static void showLong(Context ctx, CharSequence text) {
        showInternal(ctx, text, DURATION_LONG, null, null, null);
    }

    public static void showUndo(Activity activity, CharSequence text, String actionLabel,
                                Runnable onAction, @Nullable Runnable onDismissedWithoutAction) {
        showInternal(activity, text, DURATION_UNDO, actionLabel, onAction, onDismissedWithoutAction);
    }

    private static void showInternal(Context ctx, CharSequence text, long durationMs,
                                     @Nullable String actionLabel,
                                     @Nullable Runnable onAction,
                                     @Nullable Runnable onDismissedWithoutAction) {
        if (ctx == null || text == null || text.length() == 0) return;
        Runnable task = () -> {
            Activity a = findActivity(ctx);
            if (a == null || a.isFinishing() || a.isDestroyed()) {
                Toast.makeText(ctx.getApplicationContext(), text,
                        durationMs >= DURATION_LONG ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show();
                if (onDismissedWithoutAction != null) onDismissedWithoutAction.run();
                return;
            }
            ViewGroup root = a.findViewById(android.R.id.content);
            if (!(root instanceof FrameLayout)) {
                Toast.makeText(a, text,
                        durationMs >= DURATION_LONG ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show();
                if (onDismissedWithoutAction != null) onDismissedWithoutAction.run();
                return;
            }
            attach(a, (FrameLayout) root, text, durationMs, actionLabel, onAction, onDismissedWithoutAction);
        };
        if (Looper.myLooper() == Looper.getMainLooper()) task.run();
        else MAIN.post(task);
    }

    private static final class Holder {
        final View view;
        final Runnable autoDismiss;
        final Runnable onDismissedWithoutAction;
        boolean closed;
        boolean actionTaken;

        Holder(View view, Runnable autoDismiss, @Nullable Runnable onDismissedWithoutAction) {
            this.view = view;
            this.autoDismiss = autoDismiss;
            this.onDismissedWithoutAction = onDismissedWithoutAction;
        }
    }

    private static void attach(Activity a, FrameLayout root, CharSequence text, long durationMs,
                               @Nullable String actionLabel,
                               @Nullable Runnable onAction,
                               @Nullable Runnable onDismissedWithoutAction) {
        Object prevObj = root.getTag(TAG_KEY);
        if (prevObj instanceof Holder) {
            dismissImmediate(root, (Holder) prevObj);
        }

        float d = a.getResources().getDisplayMetrics().density;
        LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int padH = Math.round(16 * d);
        int padV = Math.round(11 * d);
        bar.setPadding(padH, padV, padH, padV);
        bar.setElevation(Math.round((G.GLASS ? 4 : 6) * d));

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius((G.GLASS ? 20f : 6f) * d);
        if (G.GLASS) {
            bg.setColor(G.dialogSurfaceColor(a));
            bg.setStroke(Math.max(1, Math.round(d)), G.CARD_STROKE);
        } else {
            bg.setColor(G.INK);
            bg.setStroke(Math.max(1, Math.round(0.8f * d)), G.alpha(G.ON_INK, 0x22));
        }
        bar.setBackground(bg);

        TextView msg = new TextView(a);
        msg.setText(text);
        msg.setTextSize(13.5f);
        msg.setTextColor(G.GLASS ? G.INK : G.ON_INK);
        msg.setLineSpacing(2 * d, 1f);
        msg.setMaxLines(3);
        bar.addView(msg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Holder[] ref = new Holder[1];
        Runnable autoDismiss = () -> {
            if (ref[0] != null) dismissAnimated(root, ref[0]);
        };
        Holder holder = new Holder(bar, autoDismiss, onDismissedWithoutAction);
        ref[0] = holder;

        if (actionLabel != null && !actionLabel.isEmpty() && onAction != null) {
            TextView act = new TextView(a);
            act.setText(actionLabel);
            act.setTextSize(13f);
            act.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            act.setTextColor(G.GLASS ? G.alarm() : G.ACCENT);
            act.setGravity(Gravity.CENTER);
            act.setMinHeight(Math.round(36 * d));
            act.setPadding(Math.round(14 * d), Math.round(4 * d), Math.round(4 * d), Math.round(4 * d));
            act.setOnClickListener(v -> {
                if (holder.closed) return;
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                holder.actionTaken = true;
                dismissAnimated(root, holder);
                onAction.run();
            });
            bar.addView(act);
        }

        bar.setOnClickListener(v -> dismissAnimated(root, holder));

        int bottomMargin = computeBottomMargin(a, root, d);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        int side = Math.round(18 * d);
        lp.setMargins(side, 0, side, bottomMargin);

        root.setTag(TAG_KEY, holder);
        root.addView(bar, lp);
        bar.announceForAccessibility(text);

        if (ValueAnimator.areAnimatorsEnabled()) {
            bar.setAlpha(0f);
            bar.setTranslationY(24f * d);
            bar.animate().alpha(1f).setDuration(140L).start();
            SpringAnimation enter = new SpringAnimation(bar, DynamicAnimation.TRANSLATION_Y, 0f);
            enter.getSpring().setStiffness(SpringForce.STIFFNESS_MEDIUM).setDampingRatio(0.76f);
            enter.start();
        }
        MAIN.postDelayed(autoDismiss, durationMs);
    }

    private static int computeBottomMargin(Activity a, View root, float d) {
        int navBottom = 0;
        WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
        if (insets != null) {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.navigationBars()
                    | WindowInsetsCompat.Type.ime());
            navBottom = bars.bottom;
        }
        View dock = a.findViewById(R.id.text_dock);
        if (dock != null && dock.getVisibility() == View.VISIBLE && dock.getHeight() > 0) {
            ViewGroup.LayoutParams dlp = dock.getLayoutParams();
            int dockMargin = dlp instanceof ViewGroup.MarginLayoutParams
                    ? ((ViewGroup.MarginLayoutParams) dlp).bottomMargin : 0;
            return Math.max(navBottom, dockMargin) + dock.getHeight() + Math.round(12 * d);
        }
        return navBottom + Math.round(18 * d);
    }

    private static void dismissAnimated(FrameLayout root, Holder holder) {
        if (holder.closed) return;
        holder.closed = true;
        MAIN.removeCallbacks(holder.autoDismiss);
        if (root.getTag(TAG_KEY) == holder) root.setTag(TAG_KEY, null);
        Runnable notify = (!holder.actionTaken) ? holder.onDismissedWithoutAction : null;
        if (!ValueAnimator.areAnimatorsEnabled()) {
            root.removeView(holder.view);
            if (notify != null) notify.run();
            return;
        }
        float d = holder.view.getResources().getDisplayMetrics().density;
        holder.view.animate()
                .alpha(0f)
                .translationY(16f * d)
                .setDuration(150L)
                .withEndAction(() -> {
                    root.removeView(holder.view);
                    if (notify != null) notify.run();
                })
                .start();
    }

    private static void dismissImmediate(FrameLayout root, Holder holder) {
        if (holder.closed) return;
        holder.closed = true;
        MAIN.removeCallbacks(holder.autoDismiss);
        if (root.getTag(TAG_KEY) == holder) root.setTag(TAG_KEY, null);
        holder.view.animate().cancel();
        root.removeView(holder.view);
        if (!holder.actionTaken && holder.onDismissedWithoutAction != null) {
            holder.onDismissedWithoutAction.run();
        }
    }

    @Nullable
    private static Activity findActivity(Context ctx) {
        Context cur = ctx;
        while (cur instanceof ContextWrapper) {
            if (cur instanceof Activity) return (Activity) cur;
            cur = ((ContextWrapper) cur).getBaseContext();
        }
        return null;
    }
}
