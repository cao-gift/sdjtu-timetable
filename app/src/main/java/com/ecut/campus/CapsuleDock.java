package com.ecut.campus;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewOutlineProvider;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.customview.widget.ExploreByTouchHelper;
import androidx.dynamicanimation.animation.FloatValueHolder;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import java.util.List;

/**
 * 悬浮胶囊 Dock：两个入口画在一颗胶囊里，选中块是一颗小胶囊。
 *
 * 点一下：选中块用弹性（Spring）物理平滑滑过去，可随时被手指打断；
 * 按住左右拖：选中块跟着手指走并带速度松手回弹，经过入口轻震一下；
 * 支持 TalkBack 读屏逐项聚焦与双击切页。
 */
public class CapsuleDock extends View {

    public interface OnTabSelectedListener {
        void onTabSelected(int index);
    }

    private static final String[] LABELS = {"课表", "设置"};
    private static final int[] ICONS = {R.drawable.ic_nav_timetable, R.drawable.ic_nav_settings};
    private static final float SPRING_SCALE = 1000f;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Drawable[] icons = new Drawable[ICONS.length];
    private final boolean[] badges = new boolean[LABELS.length];
    private final RectF tmp = new RectF();
    private final float density;

    private int selected = 0;
    /** 选中块中心所在的位置，单位「格」（0..n-1，可以是小数）。 */
    private float pos = 0f;
    /** 选中块平滑拉伸因子（拖动中展开至 1.07、按下轻压至 0.96，统一弹簧过渡）。 */
    private float pillStretch = 1f;
    private float pillVelocity = 0f;
    private final float[] badgeScale = new float[LABELS.length];
    private SpringAnimation springAnim;
    private SpringAnimation stretchSpring;
    private final SpringAnimation[] badgeSprings = new SpringAnimation[LABELS.length];
    private VelocityTracker velocityTracker;
    private OnTabSelectedListener listener;
    private OnTabSelectedListener reselect;
    private final DockTouchHelper a11yHelper;

    private boolean dragging;
    private float downX, downY;
    /** 按下时预览要切去的那一格（-1 = 没按着），松手才真正切。 */
    private int pressedSlot = -1;
    private int lastHoverTab = -1;

    public CapsuleDock(Context context) {
        this(context, null);
    }

    public CapsuleDock(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(13f * getResources().getDisplayMetrics().scaledDensity);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(Math.max(1f, density * 0.8f));
        for (int i = 0; i < ICONS.length; i++) {
            Drawable d = ContextCompat.getDrawable(context, ICONS[i]);
            icons[i] = d == null ? null : d.mutate();
        }
        setClickable(true);
        setFocusable(true);
        setElevation(G.GLASS ? 0f : 8f * density);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), view.getHeight() / 2f);
            }
        });
        a11yHelper = new DockTouchHelper(this);
        ViewCompat.setAccessibilityDelegate(this, a11yHelper);
        updateDescription();
    }

    public void setOnTabSelectedListener(OnTabSelectedListener l) {
        this.listener = l;
    }

    /** 点已经选中的那一项（比如在课表页再点「课表」= 回到本周）。 */
    public void setOnTabReselectedListener(OnTabSelectedListener l) {
        this.reselect = l;
    }

    /** 外部切页时同步选中块（animate=false 或还没布局时直接就位）。 */
    public void setSelected(int index, boolean animate) {
        index = Math.max(0, Math.min(LABELS.length - 1, index));
        selected = index;
        updateDescription();
        a11yHelper.invalidateRoot();
        if (!animate || getWidth() == 0 || !ValueAnimator.areAnimatorsEnabled()) {
            cancelSpring();
            pos = index;
            invalidate();
            return;
        }
        animateTo(index, 0f);
    }

    private void updateDescription() {
        setContentDescription("底部导航，当前：" + LABELS[selected]);
    }

    public int selectedTab() {
        return selected;
    }

    /** 控制指定页签的红点角标（如设置页签的新版本提醒）。 */
    public void setBadge(int index, boolean show) {
        if (index < 0 || index >= badges.length || badges[index] == show) return;
        badges[index] = show;
        a11yHelper.invalidateVirtualView(index);
        float target = show ? 1f : 0f;
        if (badgeSprings[index] != null) {
            badgeSprings[index].cancel();
            badgeSprings[index] = null;
        }
        if (!GaugeMotion.enabled() || !isAttachedToWindow()) {
            badgeScale[index] = target;
            invalidate();
            return;
        }
        FloatValueHolder holder = new FloatValueHolder(badgeScale[index] * SPRING_SCALE);
        SpringAnimation anim = new SpringAnimation(holder);
        anim.setSpring(GaugeMotion.snappy(target * SPRING_SCALE));
        anim.setMinimumVisibleChange(1f);
        anim.addUpdateListener((a, val, vel) -> {
            badgeScale[index] = Math.max(0f, val / SPRING_SCALE);
            invalidate();
        });
        anim.addEndListener((a, canceled, val, vel) -> {
            if (badgeSprings[index] == a) badgeSprings[index] = null;
            if (!canceled) {
                badgeScale[index] = target;
                invalidate();
            }
        });
        badgeSprings[index] = anim;
        anim.start();
    }

    private void cancelSpring() {
        if (springAnim != null) {
            springAnim.cancel();
            springAnim = null;
        }
        pillVelocity = 0f;
    }

    private void animateStretchTo(float target) {
        if (stretchSpring != null) {
            stretchSpring.cancel();
            stretchSpring = null;
        }
        if (!GaugeMotion.enabled()) {
            pillStretch = target;
            invalidate();
            return;
        }
        FloatValueHolder holder = new FloatValueHolder(pillStretch * SPRING_SCALE);
        SpringAnimation anim = new SpringAnimation(holder);
        anim.setSpring(GaugeMotion.snappy(target * SPRING_SCALE));
        anim.setMinimumVisibleChange(1f);
        anim.addUpdateListener((a, val, vel) -> {
            pillStretch = val / SPRING_SCALE;
            invalidate();
        });
        anim.addEndListener((a, canceled, val, vel) -> {
            if (stretchSpring == a) stretchSpring = null;
            if (!canceled) {
                pillStretch = target;
                invalidate();
            }
        });
        stretchSpring = anim;
        anim.start();
    }

    private void animateTo(int index, float slotVelocityPerSec) {
        cancelSpring();
        if (!GaugeMotion.enabled()) {
            pos = index;
            invalidate();
            return;
        }
        FloatValueHolder holder = new FloatValueHolder(pos * SPRING_SCALE);
        SpringAnimation anim = new SpringAnimation(holder);
        SpringForce force = GaugeMotion.smooth(index * SPRING_SCALE);
        anim.setSpring(force);
        anim.setMinimumVisibleChange(1f);
        if (slotVelocityPerSec != 0f) {
            float clamped = Math.max(-8f, Math.min(8f, slotVelocityPerSec));
            anim.setStartVelocity(clamped * SPRING_SCALE);
        }
        anim.addUpdateListener((animation, value, velocity) -> {
            pos = value / SPRING_SCALE;
            pillVelocity = velocity / SPRING_SCALE;
            invalidate();
        });
        anim.addEndListener((animation, canceled, value, velocity) -> {
            if (springAnim == animation) springAnim = null;
            pillVelocity = 0f;
            if (!canceled) {
                pos = index;
                invalidate();
            }
        });
        springAnim = anim;
        anim.start();
    }

    private float pad() {
        return 5f * density;
    }

    private float cellWidth() {
        return (getWidth() - pad() * 2f) / LABELS.length;
    }

    /** 手指 x → 格位置（小数，夹在 0..n-1）。 */
    static float slotAt(float x, float left, float cell, int n) {
        if (cell <= 0) return 0f;
        float p = (x - left) / cell - 0.5f;
        return Math.max(0f, Math.min(n - 1, p));
    }

    private void selectTabByUser(int target, boolean wasDrag, float velocitySlotsPerSec) {
        animateTo(target, velocitySlotsPerSec);
        if (target != selected) {
            selected = target;
            updateDescription();
            a11yHelper.invalidateRoot();
            if (!wasDrag) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            if (listener != null) listener.onTabSelected(target);
        } else if (!wasDrag && reselect != null) {
            reselect.onTabSelected(target);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float cell = cellWidth();
        if (velocityTracker == null) velocityTracker = VelocityTracker.obtain();
        velocityTracker.addMovement(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cancelSpring();
                downX = e.getX();
                downY = e.getY();
                dragging = false;
                lastHoverTab = selected;
                pressedSlot = Math.round(slotAt(e.getX(), pad(), cell, LABELS.length));
                if (pressedSlot == selected) animateStretchTo(0.955f);
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dx = Math.abs(e.getX() - downX), dy = Math.abs(e.getY() - downY);
                if (!dragging && dx > 12f * density && dx > dy * 1.5f) {
                    dragging = true;
                    pressedSlot = -1;
                    cancelSpring();
                    animateStretchTo(1.065f);
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                }
                if (dragging) {
                    pos = slotAt(e.getX(), pad(), cell, LABELS.length);
                    int hover = Math.round(pos);
                    if (hover != lastHoverTab) {
                        lastHoverTab = hover;
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    }
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                boolean wasDrag = dragging;
                float velSlots = 0f;
                if (wasDrag && cell > 0f && velocityTracker != null) {
                    velocityTracker.computeCurrentVelocity(1000);
                    velSlots = velocityTracker.getXVelocity() / cell;
                }
                recycleVelocity();
                int target = wasDrag ? Math.round(pos)
                        : (pressedSlot >= 0 ? pressedSlot : Math.round(slotAt(e.getX(), pad(), cell, LABELS.length)));
                dragging = false;
                pressedSlot = -1;
                animateStretchTo(1f);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                if (!wasDrag) performClick();
                selectTabByUser(target, wasDrag, velSlots);
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                recycleVelocity();
                dragging = false;
                pressedSlot = -1;
                animateStretchTo(1f);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                animateTo(selected, 0f);
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }

    private void recycleVelocity() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelSpring();
        if (stretchSpring != null) {
            stretchSpring.cancel();
            stretchSpring = null;
        }
        for (int i = 0; i < badgeSprings.length; i++) {
            if (badgeSprings[i] != null) {
                badgeSprings[i].cancel();
                badgeSprings[i] = null;
            }
        }
        recycleVelocity();
        super.onDetachedFromWindow();
    }

    @Override
    public boolean dispatchHoverEvent(MotionEvent event) {
        return a11yHelper.dispatchHoverEvent(event) || super.dispatchHoverEvent(event);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        return a11yHelper.dispatchKeyEvent(event) || super.dispatchKeyEvent(event);
    }

    @Override
    protected void onFocusChanged(boolean gainFocus, int direction, @Nullable Rect previouslyFocusedRect) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
        a11yHelper.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float r = h / 2f;

        int pillColor, onPill, offColor;
        if (G.GLASS) {
            // 底栏压在课表上：从主题色板取高不透明度磨砂色，深浅色自动跟随
            int dockFill = ContextCompat.getColor(getContext(), R.color.glass_dialog);
            bgPaint.setColor(G.alpha(dockFill, 0xDE));
            strokePaint.setColor(G.CARD_STROKE);
            pillColor = G.alpha(G.INK, 0x14);
            offColor = G.SUB;
        } else {
            bgPaint.setColor(G.alpha(G.CARD, 0xF2));
            strokePaint.setColor(G.alpha(G.INK, 0x1C));
            pillColor = G.alpha(G.INK, G.NIGHT ? 0x1A : 0x0F);
            offColor = G.mix(G.SUB, G.MUTE, 0.4f);
        }
        onPill = G.INK;
        tmp.set(0, 0, w, h);
        canvas.drawRoundRect(tmp, r, r, bgPaint);
        float hs = strokePaint.getStrokeWidth() / 2f;
        tmp.set(hs, hs, w - hs, h - hs);
        canvas.drawRoundRect(tmp, r, r, strokePaint);

        float cell = cellWidth();
        float p = pad();
        float speedStretch = Math.min(0.045f, Math.abs(pillVelocity) * 0.008f);
        float stretch = pillStretch + speedStretch;
        float cx = p + cell * (pos + 0.5f);
        float halfW = Math.min((w - p * 2f) / 2f, cell / 2f * stretch);
        float left = Math.max(p, cx - halfW);
        float right = Math.min(w - p, cx + halfW);
        tmp.set(left, p, right, h - p);
        pillPaint.setColor(pillColor);
        float pr = tmp.height() / 2f;
        canvas.drawRoundRect(tmp, pr, pr, pillPaint);
        if (pressedSlot >= 0 && pressedSlot != Math.round(pos)) {
            float pcx = p + cell * (pressedSlot + 0.5f);
            tmp.set(pcx - cell / 2f, p, pcx + cell / 2f, h - p);
            pillPaint.setColor(G.alpha(G.INK, 0x0A));
            canvas.drawRoundRect(tmp, pr, pr, pillPaint);
        }

        float iconSize = 18f * density;
        float gap = 6f * density;
        int offAlpha = (offColor >>> 24) & 0xFF;
        for (int i = 0; i < LABELS.length; i++) {
            float icx = p + cell * (i + 0.5f);
            float near = Math.max(0f, 1f - Math.abs(pos - i));
            int color = G.alpha(G.mix(offColor | 0xFF000000, onPill, near),
                    Math.round(offAlpha + (255 - offAlpha) * near));
            textPaint.setColor(color);
            textPaint.setTypeface(near > 0.5f ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            float textW = textPaint.measureText(LABELS[i]);
            float total = iconSize + gap + textW;
            float startX = icx - total / 2f;
            Drawable d = icons[i];
            if (d != null) {
                int top = Math.round(h / 2f - iconSize / 2f);
                d.setBounds(Math.round(startX), top, Math.round(startX + iconSize), Math.round(top + iconSize));
                d.setTint(color);
                d.draw(canvas);
            }
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float baseline = h / 2f - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(LABELS[i], startX + iconSize + gap + textW / 2f, baseline, textPaint);
            if (badgeScale[i] > 0.01f) {
                badgePaint.setColor(G.alarm());
                float dotR = 3.5f * density * badgeScale[i];
                float dotX = startX + total + 5f * density;
                float dotY = h / 2f - 6.5f * density;
                canvas.drawCircle(dotX, dotY, dotR, badgePaint);
            }
        }
    }

    /** TalkBack 虚拟节点代理：把底部导航两个胶囊格暴露为独立可选页签。 */
    private final class DockTouchHelper extends ExploreByTouchHelper {
        DockTouchHelper(@NonNull View host) {
            super(host);
        }

        @Override
        protected int getVirtualViewAt(float x, float y) {
            float cell = cellWidth();
            if (cell <= 0f) return INVALID_ID;
            int idx = (int) ((x - pad()) / cell);
            return (idx >= 0 && idx < LABELS.length) ? idx : INVALID_ID;
        }

        @Override
        protected void getVisibleVirtualViews(List<Integer> virtualViewIds) {
            for (int i = 0; i < LABELS.length; i++) virtualViewIds.add(i);
        }

        @Override
        protected void onPopulateNodeForVirtualView(int virtualViewId, @NonNull AccessibilityNodeInfoCompat node) {
            if (virtualViewId < 0 || virtualViewId >= LABELS.length) return;
            String label = LABELS[virtualViewId];
            if (badges[virtualViewId]) label += "，有新版本提示";
            if (virtualViewId == selected && virtualViewId == 0) {
                label += "，再次点按可回到本周";
            }
            node.setContentDescription(label);
            node.setClassName("android.widget.TabWidget");
            node.setSelected(virtualViewId == selected);
            node.setClickable(true);
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK);
            float p = pad();
            float cell = Math.max(1f, cellWidth());
            int left = Math.round(p + cell * virtualViewId);
            int right = Math.round(p + cell * (virtualViewId + 1));
            node.setBoundsInParent(new Rect(left, 0, Math.max(left + 1, right), Math.max(1, getHeight())));
        }

        @Override
        protected boolean onPerformActionForVirtualView(int virtualViewId, int action, @Nullable Bundle arguments) {
            if (action == AccessibilityNodeInfoCompat.ACTION_CLICK
                    && virtualViewId >= 0 && virtualViewId < LABELS.length) {
                selectTabByUser(virtualViewId, false, 0f);
                return true;
            }
            return false;
        }
    }
}
