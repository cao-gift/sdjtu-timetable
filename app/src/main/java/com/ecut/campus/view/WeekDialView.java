package com.ecut.campus.view;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

import androidx.annotation.NonNull;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

import com.ecut.campus.G;

/**
 * 周数旋钮：竖向刻度滚轮，中央指针选中。
 * 上下拖动跟手、过格轻震、边缘弹性阻力与回弹、惯性减速吸附；点击刻度直接跳到该周。
 */
public class WeekDialView extends View {

    public interface OnWeekPicked { void onPicked(int week); }
    public interface OnWeekChanged { void onChanged(int week); }

    private int totalWeeks = 20;
    private int week = 1;
    private int actualWeek = 1;
    private float scrollPos = 0f;
    private OnWeekPicked pickListener;
    private OnWeekChanged changeListener;

    private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ruler = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fade = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint center = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint accent = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF centerBandRect = new RectF();
    private final RectF pointerRect = new RectF();
    private final PorterDuffXfermode dstOutMode = new PorterDuffXfermode(PorterDuff.Mode.DST_OUT);
    private LinearGradient topFadeShader;
    private LinearGradient bottomFadeShader;
    private final int touchSlop;

    private VelocityTracker velocityTracker;
    private float downY, lastY;
    private boolean dragging, dragMoved;
    private androidx.dynamicanimation.animation.SpringAnimation flingSpring;
    private static final float SPRING_SCALE = 100f;

    public WeekDialView(Context context) {
        super(context);
        tick.setTextAlign(Paint.Align.CENTER);
        center.setColor(G.INK);
        accent.setColor(G.alarm());
        ruler.setStyle(Paint.Style.STROKE);
        ruler.setStrokeCap(Paint.Cap.ROUND);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setFocusable(true);
        ViewCompat.setAccessibilityDelegate(this, new AccessibilityDelegateCompat() {
            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull View host,
                                                          @NonNull AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.SeekBar");
                info.setContentDescription("周次滚轮，当前第 " + week + " 周，共 " + totalWeeks + " 周"
                        + (week == actualWeek ? "，本周" : ""));
                info.setRangeInfo(AccessibilityNodeInfoCompat.RangeInfoCompat.obtain(
                        AccessibilityNodeInfoCompat.RangeInfoCompat.RANGE_TYPE_INT, 1, totalWeeks, week));
                info.setScrollable(totalWeeks > 1);
                if (week < totalWeeks) info.addAction(AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD);
                if (week > 1) info.addAction(AccessibilityNodeInfoCompat.ACTION_SCROLL_BACKWARD);
            }

            @Override
            public boolean performAccessibilityAction(@NonNull View host, int action, android.os.Bundle args) {
                if (action == AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD && week < totalWeeks) {
                    setWeek(week + 1);
                    announceForAccessibility("第 " + week + " 周");
                    return true;
                }
                if (action == AccessibilityNodeInfoCompat.ACTION_SCROLL_BACKWARD && week > 1) {
                    setWeek(week - 1);
                    announceForAccessibility("第 " + week + " 周");
                    return true;
                }
                return super.performAccessibilityAction(host, action, args);
            }
        });
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float fadeH = dp(40);
        topFadeShader = new LinearGradient(0, 0, 0, fadeH, 0xFF000000, 0x00000000, Shader.TileMode.CLAMP);
        bottomFadeShader = new LinearGradient(0, h, 0, h - fadeH, 0xFF000000, 0x00000000, Shader.TileMode.CLAMP);
    }

    public void configure(int current, int total, int actual) {
        totalWeeks = Math.max(1, total);
        actualWeek = Math.max(1, Math.min(totalWeeks, actual));
        setWeek(current);
    }

    public void setWeek(int w) {
        week = Math.max(1, Math.min(totalWeeks, w));
        scrollPos = week - 1;
        notifyChanged();
        invalidate();
    }

    public int week() { return week; }

    public void setOnWeekPicked(OnWeekPicked l) { pickListener = l; }
    public void setOnWeekChanged(OnWeekChanged l) { changeListener = l; }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    private void notifyChanged() {
        if (changeListener != null) changeListener.onChanged(week);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int layer = canvas.saveLayer(0, 0, getWidth(), getHeight(), null);
        int w = getWidth(), h = getHeight();
        float rowH = dp(40);
        float centerY = h / 2f;

        // 中央高亮带
        center.setColor(G.INK);
        center.setAlpha(24);
        centerBandRect.set(dp(8), centerY - rowH / 2, w - dp(8), centerY + rowH / 2);
        canvas.drawRoundRect(centerBandRect, dp(G.GLASS ? 14 : 6), dp(G.GLASS ? 14 : 6), center);
        center.setAlpha(255);

        int first = (int) Math.floor(scrollPos - h / 2f / rowH - 1);
        int last = (int) Math.ceil(scrollPos + h / 2f / rowH + 1);
        for (int w1 = first; w1 <= last; w1++) {
            if (w1 < 0 || w1 >= totalWeeks) continue;
            float y = centerY + (w1 - scrollPos) * rowH;
            float dist = Math.min(1f, Math.abs(y - centerY) / Math.max(1f, h / 2f));
            int n = w1 + 1;
            boolean isCurrent = n == week;
            boolean isActual = n == actualWeek;

            // 两侧精密刻度线（每 5 周长刻度，其余短刻度）
            boolean major = (n == 1) || (n % 5 == 0) || isCurrent;
            float tickLen = dp(major ? 12f : 6f);
            ruler.setStrokeWidth(dp(isCurrent ? 1.5f : 0.9f));
            ruler.setColor(isCurrent ? G.INK : blend(G.MUTE, dist));
            canvas.drawLine(dp(18), y, dp(18) + tickLen, y, ruler);
            canvas.drawLine(w - dp(18) - tickLen, y, w - dp(18), y, ruler);

            String num = n < 10 ? "0" + n : String.valueOf(n);
            String label = "第 " + num + " 周" + (isActual ? " · 本周" : "");
            tick.setTextSize(dp(isCurrent ? 17.5f : 15.5f));
            tick.setTypeface(Typeface.create(Typeface.MONOSPACE, isCurrent ? Typeface.BOLD : Typeface.NORMAL));
            tick.setColor(isCurrent ? (isActual ? G.alarm() : G.INK) : blend(G.SUB2, dist));
            canvas.drawText(label, w / 2f, y + dp(6), tick);

            if (isActual && !isCurrent) {
                accent.setAlpha(Math.round(255 * Math.max(0.25f, 1f - dist * 0.7f)));
                canvas.drawCircle(w - dp(36), y, dp(2.4f), accent);
            }
        }

        // 指针侧条
        center.setColor(week == actualWeek ? G.alarm() : G.INK);
        center.setAlpha(255);
        pointerRect.set(dp(6), centerY - dp(13), dp(10), centerY + dp(13));
        canvas.drawRoundRect(pointerRect, dp(2), dp(2), center);

        if (topFadeShader != null && bottomFadeShader != null) {
            float fadeH = dp(40);
            fade.setXfermode(dstOutMode);
            fade.setShader(topFadeShader);
            canvas.drawRect(0, 0, w, fadeH, fade);
            fade.setShader(bottomFadeShader);
            canvas.drawRect(0, h - fadeH, w, h, fade);
            fade.setShader(null);
            fade.setXfermode(null);
        }
        canvas.restoreToCount(layer);
    }

    private static int blend(int color, float dist) {
        int alpha = (int) (0x99 * Math.max(0f, 1f - dist * 0.82f));
        return (alpha << 24) | (color & 0x00FFFFFF);
    }

    @Override public boolean performClick() {
        boolean handled = super.performClick();
        if (pickListener == null) return handled;
        pickListener.onPicked(week);
        return true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (velocityTracker == null) velocityTracker = VelocityTracker.obtain();
        velocityTracker.addMovement(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                cancelFlingSilently();
                dragging = true;
                dragMoved = false;
                downY = lastY = event.getY();
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (!dragging) return true;
                float y = event.getY();
                if (!dragMoved && Math.abs(y - downY) < touchSlop) return true;
                if (!dragMoved) {
                    dragMoved = true;
                    lastY = y;
                    return true;
                }
                float dy = y - lastY;
                lastY = y;
                float rowH = dp(40);
                float delta = -dy / rowH;
                // 允许边缘轻微越界弹性拖动（最多 0.65 格），松手回弹
                float maxPos = totalWeeks - 1;
                boolean outOfBounds = (scrollPos < 0f && delta < 0f) || (scrollPos > maxPos && delta > 0f);
                if (outOfBounds) delta *= 0.28f;
                scrollPos = Math.max(-0.65f, Math.min(maxPos + 0.65f, scrollPos + delta));
                updateWeek(true);
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP: {
                dragging = false;
                velocityTracker.computeCurrentVelocity(1000);
                float vy = velocityTracker.getYVelocity();
                velocityTracker.recycle();
                velocityTracker = null;
                float rowH = dp(40);
                if (!dragMoved && Math.abs(event.getY() - downY) < touchSlop) {
                    int tapped = Math.max(1, Math.min(totalWeeks,
                            Math.round(scrollPos + (event.getY() - getHeight() / 2f) / rowH) + 1));
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    if (tapped == week) {
                        performClick();
                    } else {
                        animateTo(tapped - 1, 0f, false);
                    }
                    return true;
                }
                float maxPos = totalWeeks - 1;
                boolean overscrolled = scrollPos < 0f || scrollPos > maxPos;
                float velRows = -vy / rowH;
                float target;
                if (overscrolled) {
                    target = scrollPos < 0f ? 0f : maxPos;
                } else {
                    target = Math.max(0f, Math.min(maxPos, Math.round(scrollPos + velRows * 0.24f)));
                }
                animateTo(target, overscrolled ? 0f : velRows, overscrolled);
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                if (velocityTracker != null) { velocityTracker.recycle(); velocityTracker = null; }
                float clamped = Math.max(0f, Math.min(totalWeeks - 1, Math.round(scrollPos)));
                animateTo(clamped, 0f, scrollPos < 0f || scrollPos > totalWeeks - 1);
                return true;
        }
        return super.onTouchEvent(event);
    }

    private void updateWeek(boolean haptic) {
        int w = Math.max(1, Math.min(totalWeeks, Math.round(scrollPos) + 1));
        if (w != week) {
            week = w;
            if (haptic) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            notifyChanged();
        }
    }

    private void cancelFlingSilently() {
        if (flingSpring != null) {
            flingSpring.cancel();
            flingSpring = null;
        }
    }

    private void animateTo(float target, float rowVelocity, boolean bounce) {
        cancelFlingSilently();
        if (!com.ecut.campus.GaugeMotion.enabled()) {
            scrollPos = target;
            updateWeek(false);
            invalidate();
            return;
        }
        androidx.dynamicanimation.animation.FloatValueHolder holder =
                new androidx.dynamicanimation.animation.FloatValueHolder(scrollPos * SPRING_SCALE);
        androidx.dynamicanimation.animation.SpringAnimation anim =
                new androidx.dynamicanimation.animation.SpringAnimation(holder);
        anim.setSpring(bounce
                ? com.ecut.campus.GaugeMotion.smooth(target * SPRING_SCALE)
                : com.ecut.campus.GaugeMotion.gentle(target * SPRING_SCALE));
        anim.setMinimumVisibleChange(1f);
        if (Math.abs(rowVelocity) > 0.2f) {
            float cap = 22f;
            anim.setStartVelocity(Math.max(-cap, Math.min(cap, rowVelocity)) * SPRING_SCALE);
        }
        anim.addUpdateListener((a, val, vel) -> {
            scrollPos = val / SPRING_SCALE;
            updateWeek(true);
            invalidate();
        });
        anim.addEndListener((a, canceled, val, vel) -> {
            if (flingSpring == a) flingSpring = null;
            if (!canceled) {
                scrollPos = target;
                updateWeek(false);
                invalidate();
            }
        });
        flingSpring = anim;
        anim.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelFlingSilently();
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
        super.onDetachedFromWindow();
    }
}
