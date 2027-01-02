package com.ecut.campus.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.dynamicanimation.animation.FloatValueHolder;
import androidx.dynamicanimation.animation.SpringAnimation;

import com.ecut.campus.G;
import com.ecut.campus.GaugeMotion;
import com.ecut.campus.Ui;

/**
 * 统一分段控制器（Gauge / Apple Segmented Control）：
 * 选中墨块在所有选项背后用弹性弹簧连续滑行，不销毁重建子 View，点击瞬间可打断接管。
 */
public class GaugeSegmentBar extends LinearLayout {

    public interface OnSelectListener {
        void onSelect(View itemView, int index);
    }

    private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF pillRect = new RectF();
    private final float density;

    private String[] labels = new String[0];
    private int selectedIndex = 0;
    private float pillLeft = -1f, pillRight = -1f;
    private float animFromLeft, animFromRight, animToLeft, animToRight;
    private SpringAnimation slideSpring;
    private OnSelectListener listener;
    private boolean monospace;
    private boolean equalWeight = true;
    private float textSizeSp = 12.5f;
    private int itemPadH = 10;

    public GaugeSegmentBar(Context context) {
        this(context, null);
    }

    public GaugeSegmentBar(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        density = context.getResources().getDisplayMetrics().density;
        setOrientation(HORIZONTAL);
        setWillNotDraw(false);
        setClipToPadding(false);
    }

    public void setStyle(float textSizeSp, boolean monospace, boolean equalWeight, int itemPadHDp) {
        this.textSizeSp = textSizeSp;
        this.monospace = monospace;
        this.equalWeight = equalWeight;
        this.itemPadH = itemPadHDp;
    }

    public void setItems(String[] newLabels, int initialSelected, OnSelectListener l) {
        this.listener = l;
        boolean sameStructure = labels.length == newLabels.length && getChildCount() == newLabels.length;
        int pad = Math.round((equalWeight ? 3 : 2) * density);
        setPadding(pad, pad, pad, pad);
        setBackground(Ui.segmentBox(getContext()));

        if (sameStructure) {
            labels = newLabels.clone();
            for (int i = 0; i < labels.length; i++) {
                TextView tv = (TextView) getChildAt(i);
                tv.setText(labels[i]);
            }
            setSelectedIndex(initialSelected, isLaidOut());
            return;
        }

        cancelSpring();
        removeAllViews();
        labels = newLabels.clone();
        selectedIndex = Math.max(0, Math.min(Math.max(0, labels.length - 1), initialSelected));
        pillLeft = -1f;
        pillRight = -1f;

        int padH = Math.round(itemPadH * density);
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView tv = new TextView(getContext());
            tv.setText(labels[i]);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(textSizeSp);
            tv.setSingleLine(true);
            if (!equalWeight) tv.setPadding(padH, 0, padH, 0);
            tv.setBackground(null);
            GaugeMotion.attachPress(tv, GaugeMotion.PRESS_CHIP);
            tv.setOnClickListener(v -> {
                if (idx == selectedIndex) return;
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                setSelectedIndex(idx, true);
                if (listener != null) listener.onSelect(v, idx);
            });
            LayoutParams lp = equalWeight
                    ? new LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                    : new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT);
            addView(tv, lp);
        }
        updateTextStyles(selectedIndex);
    }

    public void setSelectedIndex(int index, boolean animate) {
        if (labels.length == 0) return;
        int clamped = Math.max(0, Math.min(labels.length - 1, index));
        boolean changed = clamped != selectedIndex;
        selectedIndex = clamped;
        updateTextStyles(selectedIndex);
        if (!isLaidOut() || getChildCount() <= selectedIndex) {
            pillLeft = -1f;
            pillRight = -1f;
            invalidate();
            return;
        }
        View target = getChildAt(selectedIndex);
        float toL = target.getLeft();
        float toR = target.getRight();
        if (!animate || !GaugeMotion.enabled() || pillLeft < 0f || !changed) {
            cancelSpring();
            pillLeft = toL;
            pillRight = toR;
            invalidate();
            return;
        }
        cancelSpring();
        animFromLeft = pillLeft;
        animFromRight = pillRight;
        animToLeft = toL;
        animToRight = toR;
        FloatValueHolder holder = new FloatValueHolder(0f);
        SpringAnimation anim = new SpringAnimation(holder);
        anim.setSpring(GaugeMotion.snappy(1000f));
        anim.setMinimumVisibleChange(1f);
        anim.addUpdateListener((a, val, vel) -> {
            float t = val / 1000f;
            pillLeft = animFromLeft + (animToLeft - animFromLeft) * t;
            pillRight = animFromRight + (animToRight - animFromRight) * t;
            invalidate();
        });
        anim.addEndListener((a, canceled, val, vel) -> {
            if (slideSpring == a) slideSpring = null;
            if (!canceled) {
                pillLeft = animToLeft;
                pillRight = animToRight;
                invalidate();
            }
        });
        slideSpring = anim;
        anim.start();
    }

    private void updateTextStyles(int active) {
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (!(child instanceof TextView)) continue;
            TextView tv = (TextView) child;
            boolean on = i == active;
            tv.setTextColor(on ? G.ON_INK : G.SUB);
            if (monospace) {
                tv.setTypeface(Typeface.create(Typeface.MONOSPACE, on ? Typeface.BOLD : Typeface.NORMAL));
            } else {
                tv.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            }
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (slideSpring == null && selectedIndex >= 0 && selectedIndex < getChildCount()) {
            View target = getChildAt(selectedIndex);
            pillLeft = target.getLeft();
            pillRight = target.getRight();
        }
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        if (pillLeft >= 0f && pillRight > pillLeft && getHeight() > 0) {
            pillPaint.setColor(G.INK);
            float padTop = getPaddingTop();
            float padBot = getHeight() - getPaddingBottom();
            pillRect.set(pillLeft, padTop, pillRight, padBot);
            float r = (G.GLASS ? 16f : 4f) * density;
            canvas.drawRoundRect(pillRect, r, r, pillPaint);
        }
        super.dispatchDraw(canvas);
    }

    private void cancelSpring() {
        if (slideSpring != null) {
            slideSpring.cancel();
            slideSpring = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelSpring();
        super.onDetachedFromWindow();
    }
}
