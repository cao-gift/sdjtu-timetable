package com.ecut.campus.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.dynamicanimation.animation.FloatValueHolder;
import androidx.dynamicanimation.animation.SpringAnimation;

import com.ecut.campus.G;
import com.ecut.campus.GaugeMotion;

import java.util.ArrayList;
import java.util.List;

/**
 * 统一刻度下划线页签条（成绩学期切换 / 培养方案学期切换）：
 * 底部 2dp 墨线随选中项弹性平滑滑行并自动居中滚动，不再销毁重建视图。
 */
public class GaugeTabStrip extends LinearLayout {

    public interface OnTabClick {
        void onSelect(String id);
    }

    private final Paint indicatorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private final List<String> ids = new ArrayList<>();
    private final List<String> labels = new ArrayList<>();
    private int selectedIndex = 0;
    private float indLeft = -1f, indRight = -1f;
    private float fromLeft, fromRight, toLeft, toRight;
    private SpringAnimation spring;
    private OnTabClick listener;

    public GaugeTabStrip(Context context) {
        this(context, null);
    }

    public GaugeTabStrip(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        density = context.getResources().getDisplayMetrics().density;
        setOrientation(HORIZONTAL);
        setWillNotDraw(false);
    }

    public void bind(List<String> newIds, List<String> newLabels, String selectedId, OnTabClick onSelect) {
        this.listener = onSelect;
        int nextIdx = Math.max(0, newIds.indexOf(selectedId));
        boolean same = newIds.equals(ids) && newLabels.equals(labels) && getChildCount() == newIds.size();
        if (same) {
            setSelectedIndex(nextIdx, isLaidOut());
            return;
        }
        cancelSpring();
        removeAllViews();
        ids.clear();
        ids.addAll(newIds);
        labels.clear();
        labels.addAll(newLabels);
        selectedIndex = nextIdx;
        indLeft = -1f;
        indRight = -1f;

        int padEnd = Math.round(18 * density);
        int padTop = Math.round(4 * density);
        int padBot = Math.round(10 * density);
        for (int i = 0; i < ids.size(); i++) {
            final int idx = i;
            final String id = ids.get(i);
            TextView tv = new TextView(getContext());
            tv.setText(labels.get(i));
            tv.setTextSize(13f);
            tv.setSingleLine(true);
            tv.setPadding(0, padTop, 0, padBot);
            GaugeMotion.attachPress(tv, GaugeMotion.PRESS_CHIP);
            tv.setOnClickListener(v -> {
                if (idx == selectedIndex) return;
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                setSelectedIndex(idx, true);
                if (listener != null) listener.onSelect(id);
            });
            LayoutParams lp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            if (i < ids.size() - 1) lp.setMarginEnd(padEnd);
            addView(tv, lp);
        }
        updateTextStyles();
        post(this::scrollSelectedIntoView);
    }

    private void setSelectedIndex(int idx, boolean animate) {
        if (ids.isEmpty()) return;
        int clamped = Math.max(0, Math.min(ids.size() - 1, idx));
        boolean changed = clamped != selectedIndex;
        selectedIndex = clamped;
        updateTextStyles();
        if (!isLaidOut() || selectedIndex >= getChildCount()) {
            indLeft = -1f;
            indRight = -1f;
            invalidate();
            return;
        }
        View target = getChildAt(selectedIndex);
        float nl = target.getLeft();
        float nr = target.getRight();
        scrollSelectedIntoView();
        if (!animate || !GaugeMotion.enabled() || indLeft < 0f || !changed) {
            cancelSpring();
            indLeft = nl;
            indRight = nr;
            invalidate();
            return;
        }
        cancelSpring();
        fromLeft = indLeft;
        fromRight = indRight;
        toLeft = nl;
        toRight = nr;
        FloatValueHolder holder = new FloatValueHolder(0f);
        SpringAnimation anim = new SpringAnimation(holder);
        anim.setSpring(GaugeMotion.smooth(1000f));
        anim.setMinimumVisibleChange(1f);
        anim.addUpdateListener((a, val, vel) -> {
            float t = val / 1000f;
            indLeft = fromLeft + (toLeft - fromLeft) * t;
            indRight = fromRight + (toRight - fromRight) * t;
            invalidate();
        });
        anim.addEndListener((a, canceled, val, vel) -> {
            if (spring == a) spring = null;
            if (!canceled) {
                indLeft = toLeft;
                indRight = toRight;
                invalidate();
            }
        });
        spring = anim;
        anim.start();
    }

    private void scrollSelectedIntoView() {
        if (!(getParent() instanceof HorizontalScrollView)) return;
        if (selectedIndex < 0 || selectedIndex >= getChildCount()) return;
        HorizontalScrollView hsv = (HorizontalScrollView) getParent();
        View child = getChildAt(selectedIndex);
        int targetX = Math.max(0, child.getLeft() - (hsv.getWidth() - child.getWidth()) / 2);
        if (GaugeMotion.enabled()) hsv.smoothScrollTo(targetX, 0);
        else hsv.scrollTo(targetX, 0);
    }

    private void updateTextStyles() {
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (!(v instanceof TextView)) continue;
            TextView tv = (TextView) v;
            boolean on = i == selectedIndex;
            tv.setTextColor(on ? G.INK : G.MUTE);
            tv.setTypeface(Typeface.create(Typeface.MONOSPACE, on ? Typeface.BOLD : Typeface.NORMAL));
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (spring == null && selectedIndex >= 0 && selectedIndex < getChildCount()) {
            View child = getChildAt(selectedIndex);
            indLeft = child.getLeft();
            indRight = child.getRight();
        }
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (indLeft >= 0f && indRight > indLeft && getHeight() > 0) {
            indicatorPaint.setColor(G.INK);
            float h = 2f * density;
            canvas.drawRect(indLeft, getHeight() - h, indRight, getHeight(), indicatorPaint);
        }
    }

    private void cancelSpring() {
        if (spring != null) {
            spring.cancel();
            spring = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelSpring();
        super.onDetachedFromWindow();
    }
}
