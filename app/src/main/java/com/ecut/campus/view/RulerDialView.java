package com.ecut.campus.view;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.NonNull;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

import com.ecut.campus.G;

import java.util.Locale;

/**
 * 刻度拨盘：横向刻度尺，中央指针读数。左右拖动跟手、带惯性、松手吸附到整数刻度，
 * 每过一格轻震一下。支持整数刻度（如分钟、百分比）和小数刻度（如 GPA 0.05 步进）以及紧凑嵌入式高度。
 */
public class RulerDialView extends View {

    public interface OnValueChanged { void onChanged(int value); }
    public interface OnValueSettled { void onSettled(int value); }

    private int min = 0, max = 100, value = 45;
    private int scaleDivisor = 1;   // 实际读数 = value / scaleDivisor（如 20 表示每格 0.05）
    private int majorEvery = 5;
    private int labelEvery = 10;
    private boolean compact;
    private String unit = "分钟";
    private float pos;              // 浮点读数（拖动中）
    private float lastX;
    private boolean dragging;
    private VelocityTracker tracker;
    private androidx.dynamicanimation.animation.SpringAnimation springAnim;
    private OnValueChanged listener;
    private OnValueSettled settledListener;
    private int lastTick;
    private static final float SPRING_SCALE = 100f;

    private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint big = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pointer = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF ptrRect = new RectF();

    public RulerDialView(Context c) {
        super(c);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.MONOSPACE);
        big.setTextAlign(Paint.Align.CENTER);
        big.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        setFocusable(true);
        ViewCompat.setAccessibilityDelegate(this, new AccessibilityDelegateCompat() {
            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull View host,
                                                          @NonNull AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.SeekBar");
                info.setContentDescription(accessibilityReading());
                info.setRangeInfo(AccessibilityNodeInfoCompat.RangeInfoCompat.obtain(
                        AccessibilityNodeInfoCompat.RangeInfoCompat.RANGE_TYPE_INT,
                        min, max, value));
                info.setScrollable(max > min);
                if (value < max) info.addAction(AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD);
                if (value > min) info.addAction(AccessibilityNodeInfoCompat.ACTION_SCROLL_BACKWARD);
                info.addAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_SET_PROGRESS);
            }

            @Override
            public boolean performAccessibilityAction(@NonNull View host, int action, Bundle args) {
                int step = Math.max(1, (max - min) >= 40 ? majorEvery : 1);
                if (action == AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD && value < max) {
                    applyAccessibleValue(clamp(value + step, min, max));
                    return true;
                }
                if (action == AccessibilityNodeInfoCompat.ACTION_SCROLL_BACKWARD && value > min) {
                    applyAccessibleValue(clamp(value - step, min, max));
                    return true;
                }
                if (action == AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_SET_PROGRESS.getId()
                        && args != null) {
                    float target = args.getFloat(AccessibilityNodeInfoCompat.ACTION_ARGUMENT_PROGRESS_VALUE, value);
                    applyAccessibleValue(clamp(Math.round(target), min, max));
                    return true;
                }
                return super.performAccessibilityAction(host, action, args);
            }
        });
    }

    private String accessibilityReading() {
        String num = formatReading(value, scaleDivisor);
        String lo = formatReading(min, scaleDivisor);
        String hi = formatReading(max, scaleDivisor);
        return "刻度尺，当前 " + num + (unit.isEmpty() ? "" : " " + unit)
                + "，范围 " + lo + " 到 " + hi + (unit.isEmpty() ? "" : " " + unit);
    }

    private void applyAccessibleValue(int next) {
        cancelAnimSilently();
        value = next;
        pos = next;
        lastTick = next;
        invalidate();
        if (listener != null) listener.onChanged(next);
        if (settledListener != null) settledListener.onSettled(next);
        announceForAccessibility(formatReading(next, scaleDivisor) + (unit.isEmpty() ? "" : " " + unit));
    }

    public void configure(int min, int max, int value, String unit) {
        configureScaled(min, max, value, 1, 5, 10, unit);
    }

    /** 配置带小数缩放的刻度尺（例如 min=20, max=100, divisor=20 表示 1.00~5.00，每格 0.05）。 */
    public void configureScaled(int min, int max, int value, int divisor,
                                int majorEvery, int labelEvery, String unit) {
        this.min = min;
        this.max = Math.max(min, max);
        this.scaleDivisor = Math.max(1, divisor);
        this.majorEvery = Math.max(1, majorEvery);
        this.labelEvery = Math.max(1, labelEvery);
        this.unit = unit == null ? "" : unit;
        this.value = clamp(value, this.min, this.max);
        pos = this.value;
        lastTick = this.value;
        invalidate();
    }

    /** 紧凑模式（88dp 高）：适合直接嵌在设置卡或模拟卡内部替代系统 SeekBar。 */
    public void setCompact(boolean compact) {
        if (this.compact == compact) return;
        this.compact = compact;
        requestLayout();
        invalidate();
    }

    /** 外部联动更新刻度位置，不触发 OnValueChanged 回调，避免循环更新。 */
    public void setValueQuiet(int next) {
        int clamped = clamp(next, min, max);
        cancelAnimSilently();
        if (dragging) return;
        value = clamped;
        pos = clamped;
        lastTick = clamped;
        invalidate();
    }

    public void setOnValueChanged(OnValueChanged l) { listener = l; }

    public void setOnValueSettled(OnValueSettled l) { settledListener = l; }

    public int value() { return value; }

    static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    /** 读数四舍五入并夹在范围内（纯计算，便于单测）。 */
    static int snap(float p, int lo, int hi) { return clamp(Math.round(p), lo, hi); }

    /** 格式化刻度中央主读数（纯计算，便于单测）。 */
    public static String formatReading(int stepValue, int divisor) {
        if (divisor <= 1) return String.valueOf(stepValue);
        double real = stepValue / (double) divisor;
        if (divisor >= 20) return String.format(Locale.US, "%.2f", real);
        return String.format(Locale.US, "%.1f", real);
    }

    /** 格式化刻度轨下方主标尺文字（纯计算，便于单测）。 */
    public static String formatScaleLabel(int stepValue, int divisor) {
        if (divisor <= 1) return String.valueOf(stepValue);
        double real = stepValue / (double) divisor;
        if (Math.abs(real - Math.rint(real)) < 1e-6) {
            return String.format(Locale.US, "%.1f", real);
        }
        return String.format(Locale.US, "%.1f", real);
    }

    private float spacing() { return (compact ? 9.5f : 11f) * getResources().getDisplayMetrics().density; }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), Math.round(dp(compact ? 88 : 132)));
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        float cx = w / 2f;
        float base = h - dp(compact ? 18 : 26);
        float sp = spacing();

        big.setColor(G.INK);
        big.setTextSize(dp(compact ? 24 : 40));
        int snapped = snap(pos, min, max);
        String num = formatReading(snapped, scaleDivisor);
        float numY = dp(compact ? 27 : 46);
        c.drawText(num, cx, numY, big);
        if (!unit.isEmpty()) {
            text.setTextSize(dp(compact ? 10.5f : 11f));
            text.setColor(G.MUTE);
            float nw = big.measureText(num);
            text.setTextAlign(Paint.Align.LEFT);
            c.drawText(unit, cx + nw / 2f + dp(4), numY, text);
            text.setTextAlign(Paint.Align.CENTER);
        }

        int first = (int) Math.floor(pos - cx / sp) - 1;
        int last = (int) Math.ceil(pos + cx / sp) + 1;
        float majorLen = dp(compact ? 16 : 22);
        float minorLen = dp(compact ? 9 : 12);
        text.setTextSize(dp(compact ? 9.5f : 11f));
        for (int v = Math.max(min, first); v <= Math.min(max, last); v++) {
            float x = cx + (v - pos) * sp;
            float dist = Math.abs(x - cx) / Math.max(1f, cx);
            int alpha = (int) (255 * Math.max(0.12f, 1f - dist * dist));
            boolean major = v % majorEvery == 0;
            tick.setColor(G.alpha(G.INK, major ? alpha : alpha / 2));
            tick.setStrokeWidth(dp(major ? 1.4f : 1f));
            float len = major ? majorLen : minorLen;
            c.drawLine(x, base - len, x, base, tick);
            if (v % labelEvery == 0) {
                text.setColor(G.alpha(G.MUTE, alpha));
                c.drawText(formatScaleLabel(v, scaleDivisor), x, base + dp(compact ? 13 : 16), text);
            }
        }
        pointer.setColor(G.GLASS ? G.INK : G.ACCENT);
        float ptrTop = base - dp(compact ? 23 : 34);
        ptrRect.set(cx - dp(1.2f), ptrTop, cx + dp(1.2f), base + dp(2));
        c.drawRoundRect(ptrRect, dp(1.2f), dp(1.2f), pointer);
        c.drawCircle(cx, ptrTop - dp(2), dp(compact ? 2.6f : 3.2f), pointer);
    }

    private int valueOnDown;
    private float downX;
    private boolean moved;

    @Override public boolean performClick() {
        super.performClick();
        animateTo(snap(pos, min, max), 0f);
        return true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (tracker == null) tracker = VelocityTracker.obtain();
        tracker.addMovement(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cancelAnimSilently();
                valueOnDown = value;
                downX = lastX = e.getX();
                moved = false;
                dragging = true;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (Math.abs(e.getX() - downX) > android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop())
                    moved = true;
                float dx = e.getX() - lastX;
                lastX = e.getX();
                float delta = -dx / spacing();
                if ((pos < min && delta < 0f) || (pos > max && delta > 0f)) {
                    delta *= 0.28f;
                }
                moveTo(pos + delta);
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                tracker.computeCurrentVelocity(1000);
                float vx = tracker.getXVelocity();
                tracker.recycle();
                tracker = null;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                if (e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                    animateTo(valueOnDown, 0f);
                    return true;
                }
                if (!moved) {
                    float tappedPos = pos + (e.getX() - getWidth() / 2f) / spacing();
                    int tapped = snap(tappedPos, min, max);
                    if (tapped != value) {
                        animateTo(tapped, 0f);
                        return true;
                    }
                    return performClick();
                }
                float velUnits = -vx / spacing();
                float target = snap(pos + velUnits * 0.22f, min, max);
                animateTo(target, velUnits);
                return true;
        }
        return super.onTouchEvent(e);
    }

    private void moveTo(float p) {
        pos = Math.max(min - 0.85f, Math.min(max + 0.85f, p));
        int v = snap(pos, min, max);
        if (v != lastTick) {
            lastTick = v;
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            value = v;
            if (listener != null) listener.onChanged(v);
        }
        invalidate();
    }

    private void cancelAnimSilently() {
        if (springAnim != null) {
            springAnim.cancel();
            springAnim = null;
        }
    }

    private void animateTo(float target, float unitVelocity) {
        cancelAnimSilently();
        if (!com.ecut.campus.GaugeMotion.enabled()) {
            moveTo(target);
            if (settledListener != null) settledListener.onSettled(value);
            return;
        }
        androidx.dynamicanimation.animation.FloatValueHolder holder =
                new androidx.dynamicanimation.animation.FloatValueHolder(pos * SPRING_SCALE);
        androidx.dynamicanimation.animation.SpringAnimation anim =
                new androidx.dynamicanimation.animation.SpringAnimation(holder);
        anim.setSpring(com.ecut.campus.GaugeMotion.gentle(target * SPRING_SCALE));
        anim.setMinimumVisibleChange(1f);
        if (Math.abs(unitVelocity) > 0.2f) {
            float cap = 28f;
            anim.setStartVelocity(Math.max(-cap, Math.min(cap, unitVelocity)) * SPRING_SCALE);
        }
        anim.addUpdateListener((a, val, vel) -> moveTo(val / SPRING_SCALE));
        anim.addEndListener((a, canceled, val, vel) -> {
            if (springAnim == a) springAnim = null;
            if (!canceled) {
                moveTo(target);
                if (settledListener != null) settledListener.onSettled(value);
            }
        });
        springAnim = anim;
        anim.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelAnimSilently();
        if (tracker != null) {
            tracker.recycle();
            tracker = null;
        }
        super.onDetachedFromWindow();
    }
}
