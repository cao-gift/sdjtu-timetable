package com.ecut.campus;

import android.animation.ValueAnimator;
import android.os.Bundle;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

/**
 * 拨动周数：按住标题里的大号周数左右拖，像里程表一样一格一格滚，每过一周震一下，
 * 课表跟着实时换；松手停在那一周。单击立刻打开周菜单；
 * 边缘回弹与数字滚动均采用可打断的 SpringAnimation；同时提供 TalkBack 读屏手势支持。
 */
public final class WeekScrubber implements View.OnTouchListener {

    public interface Host {
        int viewedWeek();
        int actualWeek();
        int totalWeeks();
        /** 拖动中预览（只换标题和网格，不落盘）。 */
        void previewWeek(int week);
        /** 松手：真正切到这一周。 */
        void commitWeek(int week);
        void onTitleClick(View v);
    }

    private final Host host;
    private final GestureDetector detector;
    private final float stepPx;
    private final int slop;
    private float downX;
    private boolean scrubbing;
    private int baseWeek, shownWeek;
    private boolean atEdge;
    private SpringAnimation edgeSpring;
    private SpringAnimation rollSpring;

    public WeekScrubber(View title, Host host) {
        this.host = host;
        float d = title.getResources().getDisplayMetrics().density;
        stepPx = 26 * d;
        slop = ViewConfiguration.get(title.getContext()).getScaledTouchSlop();
        detector = new GestureDetector(title.getContext(), new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) { return true; }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                host.onTitleClick(title);
                return true;
            }
        });
        installAccessibility(title);
    }

    private void installAccessibility(View title) {
        title.setFocusable(true);
        ViewCompat.setAccessibilityDelegate(title, new AccessibilityDelegateCompat() {
            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull View hostView,
                                                          @NonNull AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(hostView, info);
                int cur = host.viewedWeek();
                int total = host.totalWeeks();
                int actual = host.actualWeek();
                String desc = "第 " + cur + " 周，共 " + total + " 周"
                        + (cur == actual ? "，当前为本周" : "，本周为第 " + actual + " 周")
                        + "。点按选择周次，上下滑动可切换上一周或下一周";
                info.setContentDescription(desc);
                info.setClassName("android.widget.SeekBar");
                info.setScrollable(total > 1);
                info.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK);
                if (cur < total) info.addAction(AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD);
                if (cur > 1) info.addAction(AccessibilityNodeInfoCompat.ACTION_SCROLL_BACKWARD);
            }

            @Override
            public boolean performAccessibilityAction(@NonNull View hostView, int action, Bundle args) {
                int cur = host.viewedWeek();
                int total = host.totalWeeks();
                if (action == AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD && cur < total) {
                    int next = clamp(cur + 1, total);
                    host.commitWeek(next);
                    hostView.announceForAccessibility("已切换到第 " + next + " 周");
                    return true;
                }
                if (action == AccessibilityNodeInfoCompat.ACTION_SCROLL_BACKWARD && cur > 1) {
                    int prev = clamp(cur - 1, total);
                    host.commitWeek(prev);
                    hostView.announceForAccessibility("已切换到第 " + prev + " 周");
                    return true;
                }
                if (action == AccessibilityNodeInfoCompat.ACTION_CLICK) {
                    host.onTitleClick(hostView);
                    return true;
                }
                return super.performAccessibilityAction(hostView, action, args);
            }
        });
    }

    /** 拖动距离换算成相对周数：每 stepPx 一周，向右为下一周。 */
    static int stepsFor(float dx, float stepPx) {
        if (stepPx <= 0) return 0;
        return (int) (dx / stepPx);
    }

    static int clamp(int w, int total) {
        return Math.max(1, Math.min(Math.max(1, total), w));
    }

    @Override
    public boolean onTouch(View v, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cancelSprings(v);
                downX = e.getRawX();
                scrubbing = false;
                baseWeek = host.viewedWeek();
                shownWeek = baseWeek;
                atEdge = false;
                break;
            case MotionEvent.ACTION_MOVE: {
                float dx = e.getRawX() - downX;
                if (!scrubbing && Math.abs(dx) > slop) {
                    scrubbing = true;
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                    MotionEvent cancel = MotionEvent.obtain(e);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    detector.onTouchEvent(cancel);
                    cancel.recycle();
                }
                if (scrubbing) {
                    int raw = baseWeek + stepsFor(dx, stepPx);
                    int w = clamp(raw, host.totalWeeks());
                    boolean edge = raw != w;
                    if (edge && !atEdge) {
                        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                        springEdgeBump(v, raw > w ? -10f : 10f);
                    }
                    atEdge = edge;
                    if (w != shownWeek) {
                        int dir = w > shownWeek ? 1 : -1;
                        shownWeek = w;
                        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                        host.previewWeek(w);
                        roll(v, dir);
                    }
                    return true;
                }
                break;
            }
            case MotionEvent.ACTION_UP:
                if (scrubbing) {
                    scrubbing = false;
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(false);
                    if (shownWeek != baseWeek) host.commitWeek(shownWeek);
                    return true;
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                cancelSprings(v);
                if (scrubbing) {
                    scrubbing = false;
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(false);
                    if (shownWeek != baseWeek) host.previewWeek(baseWeek);
                    shownWeek = baseWeek;
                    return true;
                }
                break;
        }
        return detector.onTouchEvent(e);
    }

    private void cancelSprings(View v) {
        if (edgeSpring != null) { edgeSpring.cancel(); edgeSpring = null; }
        if (rollSpring != null) { rollSpring.cancel(); rollSpring = null; }
        if (v != null) {
            v.animate().cancel();
            v.setTranslationX(0f);
            v.setTranslationY(0f);
            v.setAlpha(1f);
        }
    }

    private void springEdgeBump(View v, float offsetPx) {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            v.setTranslationX(0f);
            return;
        }
        if (edgeSpring != null) edgeSpring.cancel();
        v.setTranslationX(offsetPx);
        edgeSpring = new SpringAnimation(v, DynamicAnimation.TRANSLATION_X, 0f);
        edgeSpring.getSpring().setStiffness(SpringForce.STIFFNESS_MEDIUM).setDampingRatio(0.55f);
        edgeSpring.start();
    }

    /** 里程表式弹性滚动：新数字从拖动方向弹入，系统关闭动画时直接到位。 */
    private void roll(View v, int dir) {
        if (!(v instanceof TextView)) return;
        if (!ValueAnimator.areAnimatorsEnabled()) {
            v.setTranslationY(0f);
            v.setAlpha(1f);
            return;
        }
        if (rollSpring != null) rollSpring.cancel();
        v.animate().cancel();
        float h = Math.max(12f, v.getHeight() * 0.34f);
        v.setTranslationY(dir * h);
        v.setAlpha(0.45f);
        v.animate().alpha(1f).setDuration(120L).start();
        rollSpring = new SpringAnimation(v, DynamicAnimation.TRANSLATION_Y, 0f);
        rollSpring.getSpring().setStiffness(520f).setDampingRatio(0.74f);
        rollSpring.start();
    }
}
