package com.ecut.campus;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.graphics.drawable.GradientDrawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.FloatValueHolder;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import java.util.Locale;

/**
 * 驴驴课表统一动效语言（Gauge Motion Language）：
 * - 一套物理弹簧参数 + 一套标准缓动曲线 + 一套节奏时长，全应用共享；
 * - 全部动画尊重系统「减少动态效果 / 关闭动画」开关（关闭时直接无闪烁到位）；
 * - 所有属性动画仅操作 GPU 合成属性（translation / scale / alpha / rotation），可随时被打断接管。
 */
public final class GaugeMotion {

    private GaugeMotion() {}

    // ==================== 统一物理弹簧参数（近临界阻尼，克制不松垮） ====================

    /** 轻触微交互：按钮回弹、开关切换、勾选微弹、分段滑块（快速利落，无多余晃动）。 */
    public static final float STIFFNESS_SNAPPY = 620f;
    public static final float DAMPING_SNAPPY = 0.88f;

    /** 空间位移：页面/面板滑入、Dock 胶囊、课表切周吸附、悬浮提示条。 */
    public static final float STIFFNESS_SMOOTH = 440f;
    public static final float DAMPING_SMOOTH = 0.89f;

    /** 大幅过渡与读数：进度条、拨盘惯性回弹、图片缩放归位、图表焦点。 */
    public static final float STIFFNESS_GENTLE = 300f;
    public static final float DAMPING_GENTLE = 0.92f;

    /** 按下即时阻尼反馈（手指落下的瞬间响应）。 */
    public static final float STIFFNESS_PRESS = 780f;
    public static final float DAMPING_PRESS = 0.92f;

    // ==================== 统一缓动曲线（Apple 风格快起柔停） ====================

    /** 标准进入 / 移动：起手干脆、落地几乎无加速度突变。 */
    public static final Interpolator EASE_OUT = new PathInterpolator(0.22f, 1f, 0.36f, 1f);
    /** 平滑对称变换：颜色渐变、形态切换、透明度交叉。 */
    public static final Interpolator EASE_IN_OUT = new PathInterpolator(0.42f, 0f, 0.20f, 1f);
    /** 退场消失：干净利落，比进场更快。 */
    public static final Interpolator EASE_EXIT = new PathInterpolator(0.40f, 0f, 1f, 1f);

    // ==================== 统一节奏时长（ms） ====================

    public static final long DUR_PRESS = 85L;
    public static final long DUR_MICRO = 140L;
    public static final long DUR_STANDARD = 220L;
    public static final long DUR_EMPHASIS = 320L;

    // View tag 键：记录可打断的弹簧与数值动画，防止重复点击叠加或视图复用串写
    private static final int TAG_PRESS_SX = 0x7F0B6D01;
    private static final int TAG_PRESS_SY = 0x7F0B6D02;
    private static final int TAG_PRESS_INSTALLED = 0x7F0B6D03;
    private static final int TAG_NUMBER_ANIM = 0x7F0B6D04;
    private static final int TAG_NUMBER_VALUE = 0x7F0B6D05;
    private static final int TAG_BAR_SPRING = 0x7F0B6D06;
    private static final int TAG_EXPAND_ANIM = 0x7F0B6D07;
    private static final int TAG_VIS_TOKEN = 0x7F0B6D08;
    private static final int TAG_COLOR_ANIM = 0x7F0B6D09;

    /** 系统是否允许播放动画（尊重无障碍「移除动画」与开发者动画缩放=0）。 */
    public static boolean enabled() {
        return ValueAnimator.areAnimatorsEnabled();
    }

    /** 构造标准弹簧力。 */
    public static SpringForce spring(float target, float stiffness, float damping) {
        return new SpringForce(target).setStiffness(stiffness).setDampingRatio(damping);
    }

    public static SpringForce snappy(float target) {
        return spring(target, STIFFNESS_SNAPPY, DAMPING_SNAPPY);
    }

    public static SpringForce smooth(float target) {
        return spring(target, STIFFNESS_SMOOTH, DAMPING_SMOOTH);
    }

    public static SpringForce gentle(float target) {
        return spring(target, STIFFNESS_GENTLE, DAMPING_GENTLE);
    }

    // ==================== 1. 轻触按压物理反馈（可打断、不拦截点击/滚动） ====================

    public static final float PRESS_BUTTON = 0.965f;
    public static final float PRESS_CHIP = 0.945f;
    public static final float PRESS_ICON = 0.90f;
    public static final float PRESS_CARD = 0.985f;

    /**
     * 为任意可点击控件挂载统一按压微缩反馈（按下轻收、松手或取消弹簧回弹）。
     * TouchListener 始终返回 false，不干扰 OnClick / OnLongClick / ScrollView 滚动拦截。
     */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    public static void attachPress(@Nullable View view, float pressedScale) {
        if (view == null) return;
        if (Boolean.TRUE.equals(view.getTag(TAG_PRESS_INSTALLED))) return;
        view.setTag(TAG_PRESS_INSTALLED, Boolean.TRUE);
        view.setOnTouchListener((v, e) -> {
            if (!v.isEnabled() || !v.isClickable()) return false;
            int act = e.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                animatePressState(v, pressedScale);
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                animatePressState(v, 1f);
            }
            return false;
        });
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {}
            @Override public void onViewDetachedFromWindow(View v) {
                cancelPressSprings(v);
                v.setScaleX(1f);
                v.setScaleY(1f);
            }
        });
    }

    private static void cancelPressSprings(View v) {
        Object sx = v.getTag(TAG_PRESS_SX);
        if (sx instanceof SpringAnimation) ((SpringAnimation) sx).cancel();
        Object sy = v.getTag(TAG_PRESS_SY);
        if (sy instanceof SpringAnimation) ((SpringAnimation) sy).cancel();
        v.setTag(TAG_PRESS_SX, null);
        v.setTag(TAG_PRESS_SY, null);
    }

    private static void animatePressState(View v, float targetScale) {
        if (!enabled()) {
            v.setScaleX(1f);
            v.setScaleY(1f);
            return;
        }
        float stiffness = targetScale < 1f ? STIFFNESS_PRESS : STIFFNESS_SNAPPY;
        float damping = targetScale < 1f ? DAMPING_PRESS : DAMPING_SNAPPY;

        SpringAnimation sx = getOrCreateSpring(v, TAG_PRESS_SX, DynamicAnimation.SCALE_X, targetScale, stiffness, damping);
        SpringAnimation sy = getOrCreateSpring(v, TAG_PRESS_SY, DynamicAnimation.SCALE_Y, targetScale, stiffness, damping);
        sx.animateToFinalPosition(targetScale);
        sy.animateToFinalPosition(targetScale);
    }

    private static SpringAnimation getOrCreateSpring(
            View v, int tagKey, DynamicAnimation.ViewProperty prop,
            float target, float stiffness, float damping) {
        Object existing = v.getTag(tagKey);
        SpringAnimation anim;
        if (existing instanceof SpringAnimation) {
            anim = (SpringAnimation) existing;
        } else {
            anim = new SpringAnimation(v, prop, target);
            v.setTag(tagKey, anim);
        }
        anim.setSpring(spring(target, stiffness, damping));
        return anim;
    }

    /** 轻盈微弹确认（用于开关切换、勾选、色点选中、加减步进）。 */
    public static void pop(@Nullable View v, float fromScale) {
        if (v == null) return;
        if (!enabled()) {
            v.setScaleX(1f);
            v.setScaleY(1f);
            return;
        }
        v.setScaleX(fromScale);
        v.setScaleY(fromScale);
        SpringAnimation sx = getOrCreateSpring(v, TAG_PRESS_SX, DynamicAnimation.SCALE_X, 1f, STIFFNESS_SNAPPY, 0.72f);
        SpringAnimation sy = getOrCreateSpring(v, TAG_PRESS_SY, DynamicAnimation.SCALE_Y, 1f, STIFFNESS_SNAPPY, 0.72f);
        sx.animateToFinalPosition(1f);
        sy.animateToFinalPosition(1f);
    }

    /** 校验失败/受阻时的克制水平轻抖（2 次衰减，清晰交代「未通过」）。 */
    public static void shake(@Nullable View v) {
        if (v == null || !enabled()) return;
        float d = v.getResources().getDisplayMetrics().density;
        v.animate().cancel();
        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(260L);
        anim.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            float decay = 1f - t;
            float dx = (float) Math.sin(t * Math.PI * 3.5) * 6.5f * d * decay;
            v.setTranslationX(dx);
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) { v.setTranslationX(0f); }
            @Override public void onAnimationCancel(Animator animation) { v.setTranslationX(0f); }
        });
        anim.start();
    }

    // ==================== 2. 出现 / 消失 / 展开收起（可打断、不闪不跳） ====================

    /**
     * 带方向的轻量显隐过渡（用于胶囊按钮、横幅、骨架屏/空态切换）。
     * 通过 token 防止快速反复切换时旧的退场回调把刚显示的视图设成 GONE。
     */
    public static void setVisible(@Nullable View v, boolean show, float offsetXDp, float offsetYDp, float hiddenScale) {
        if (v == null) return;
        int nextToken = (v.getTag(TAG_VIS_TOKEN) instanceof Integer ? (Integer) v.getTag(TAG_VIS_TOKEN) : 0) + 1;
        v.setTag(TAG_VIS_TOKEN, nextToken);

        boolean currentlyVisible = v.getVisibility() == View.VISIBLE && v.getAlpha() > 0.02f;
        if (!enabled() || v.getWidth() == 0 && !show) {
            v.animate().cancel();
            v.setAlpha(1f);
            v.setTranslationX(0f);
            v.setTranslationY(0f);
            v.setScaleX(1f);
            v.setScaleY(1f);
            v.setVisibility(show ? View.VISIBLE : View.GONE);
            return;
        }
        float d = v.getResources().getDisplayMetrics().density;
        if (show) {
            if (currentlyVisible && v.getAlpha() >= 0.98f && Math.abs(v.getTranslationX()) < 1f
                    && Math.abs(v.getTranslationY()) < 1f) {
                return;
            }
            v.animate().cancel();
            if (v.getVisibility() != View.VISIBLE) {
                v.setVisibility(View.VISIBLE);
                v.setAlpha(0f);
                v.setTranslationX(offsetXDp * d);
                v.setTranslationY(offsetYDp * d);
                v.setScaleX(hiddenScale);
                v.setScaleY(hiddenScale);
            }
            v.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .translationY(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(DUR_STANDARD)
                    .setInterpolator(EASE_OUT)
                    .setListener(null)
                    .start();
        } else {
            if (v.getVisibility() != View.VISIBLE) return;
            v.animate().cancel();
            v.animate()
                    .alpha(0f)
                    .translationX(offsetXDp * d * 0.6f)
                    .translationY(offsetYDp * d * 0.6f)
                    .scaleX(hiddenScale)
                    .scaleY(hiddenScale)
                    .setDuration(DUR_MICRO)
                    .setInterpolator(EASE_EXIT)
                    .withEndAction(() -> {
                        if (Integer.valueOf(nextToken).equals(v.getTag(TAG_VIS_TOKEN))) {
                            v.setVisibility(View.GONE);
                            v.setAlpha(1f);
                            v.setTranslationX(0f);
                            v.setTranslationY(0f);
                            v.setScaleX(1f);
                            v.setScaleY(1f);
                        }
                    })
                    .start();
        }
    }

    /** 简洁淡入淡出显隐（适合骨架屏、空态、状态行）。 */
    public static void fadeVisibility(@Nullable View v, boolean show) {
        setVisible(v, show, 0f, show ? 4f : 0f, 1f);
    }

    /** 丝滑展开 / 收起面板（例如设置页高级选项、每周负担明细）。 */
    public static void expandCollapse(@Nullable View body, boolean expand, @Nullable Runnable onFrame) {
        if (body == null) return;
        Object prev = body.getTag(TAG_EXPAND_ANIM);
        if (prev instanceof ValueAnimator) {
            ((ValueAnimator) prev).cancel();
            body.setTag(TAG_EXPAND_ANIM, null);
        }
        if (!enabled()) {
            ViewGroup.LayoutParams lp = body.getLayoutParams();
            if (lp != null) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                body.setLayoutParams(lp);
            }
            body.setAlpha(1f);
            body.setVisibility(expand ? View.VISIBLE : View.GONE);
            if (onFrame != null) onFrame.run();
            return;
        }
        View parent = body.getParent() instanceof View ? (View) body.getParent() : null;
        int width = body.getWidth() > 0 ? body.getWidth()
                : (parent != null && parent.getWidth() > 0 ? parent.getWidth()
                : body.getResources().getDisplayMetrics().widthPixels);
        if (expand) {
            int startH = body.getVisibility() == View.VISIBLE ? body.getHeight() : 0;
            body.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int targetH = body.getMeasuredHeight();
            if (targetH <= 0) {
                body.setVisibility(View.VISIBLE);
                body.setAlpha(1f);
                return;
            }
            ViewGroup.LayoutParams lp = body.getLayoutParams();
            lp.height = startH;
            body.setLayoutParams(lp);
            body.setAlpha(startH == 0 ? 0f : body.getAlpha());
            body.setVisibility(View.VISIBLE);
            ValueAnimator anim = ValueAnimator.ofInt(startH, targetH);
            anim.setDuration(DUR_STANDARD);
            anim.setInterpolator(EASE_OUT);
            anim.addUpdateListener(a -> {
                ViewGroup.LayoutParams p = body.getLayoutParams();
                p.height = (int) a.getAnimatedValue();
                body.setLayoutParams(p);
                body.setAlpha(Math.min(1f, a.getAnimatedFraction() * 1.35f));
                if (onFrame != null) onFrame.run();
            });
            anim.addListener(new AnimatorListenerAdapter() {
                private boolean canceled;
                @Override public void onAnimationCancel(Animator animation) { canceled = true; }
                @Override public void onAnimationEnd(Animator animation) {
                    if (body.getTag(TAG_EXPAND_ANIM) == animation) body.setTag(TAG_EXPAND_ANIM, null);
                    if (!canceled) {
                        ViewGroup.LayoutParams p = body.getLayoutParams();
                        p.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                        body.setLayoutParams(p);
                        body.setAlpha(1f);
                        if (onFrame != null) onFrame.run();
                    }
                }
            });
            body.setTag(TAG_EXPAND_ANIM, anim);
            anim.start();
        } else {
            if (body.getVisibility() != View.VISIBLE) return;
            int startH = body.getHeight();
            if (startH <= 0) {
                body.setVisibility(View.GONE);
                return;
            }
            ValueAnimator anim = ValueAnimator.ofInt(startH, 0);
            anim.setDuration(180L);
            anim.setInterpolator(EASE_OUT);
            anim.addUpdateListener(a -> {
                ViewGroup.LayoutParams p = body.getLayoutParams();
                p.height = (int) a.getAnimatedValue();
                body.setLayoutParams(p);
                body.setAlpha(Math.max(0f, 1f - a.getAnimatedFraction() * 1.4f));
                if (onFrame != null) onFrame.run();
            });
            anim.addListener(new AnimatorListenerAdapter() {
                private boolean canceled;
                @Override public void onAnimationCancel(Animator animation) { canceled = true; }
                @Override public void onAnimationEnd(Animator animation) {
                    if (body.getTag(TAG_EXPAND_ANIM) == animation) body.setTag(TAG_EXPAND_ANIM, null);
                    if (!canceled) {
                        body.setVisibility(View.GONE);
                        ViewGroup.LayoutParams p = body.getLayoutParams();
                        p.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                        body.setLayoutParams(p);
                        body.setAlpha(1f);
                        if (onFrame != null) onFrame.run();
                    }
                }
            });
            body.setTag(TAG_EXPAND_ANIM, anim);
            anim.start();
        }
    }

    // ==================== 3. 数值滚动与进度条（零重排、等宽不抖） ====================

    /**
     * 等宽数字平滑滚变（例如 GPA 3.72 → 3.85、加权 87.5 → 90.2）。
     * 首次赋值直接显示；当目标与上次值差值极小时直接落位；系统关动画时直接落位。
     */
    public static void animateNumber(@Nullable TextView tv, double target, String format) {
        if (tv == null) return;
        Object oldAnim = tv.getTag(TAG_NUMBER_ANIM);
        if (oldAnim instanceof ValueAnimator) {
            ((ValueAnimator) oldAnim).cancel();
            tv.setTag(TAG_NUMBER_ANIM, null);
        }
        Object prevObj = tv.getTag(TAG_NUMBER_VALUE);
        tv.setTag(TAG_NUMBER_VALUE, target);
        if (!(prevObj instanceof Double) || !enabled() || !tv.isAttachedToWindow()) {
            tv.setText(String.format(Locale.US, format, target));
            return;
        }
        double from = (Double) prevObj;
        if (Math.abs(target - from) < 1e-4) {
            tv.setText(String.format(Locale.US, format, target));
            return;
        }
        ValueAnimator anim = ValueAnimator.ofFloat((float) from, (float) target);
        anim.setDuration(240L);
        anim.setInterpolator(EASE_OUT);
        anim.addUpdateListener(a -> tv.setText(String.format(Locale.US, format, (Float) a.getAnimatedValue())));
        anim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (tv.getTag(TAG_NUMBER_ANIM) == animation) tv.setTag(TAG_NUMBER_ANIM, null);
                tv.setText(String.format(Locale.US, format, target));
            }
        });
        tv.setTag(TAG_NUMBER_ANIM, anim);
        anim.start();
    }

    /** 清除数值缓存（例如文本变为「•••」或「—」时调用，避免下次从旧数误滚）。 */
    public static void resetNumber(@Nullable TextView tv) {
        if (tv == null) return;
        Object oldAnim = tv.getTag(TAG_NUMBER_ANIM);
        if (oldAnim instanceof ValueAnimator) {
            ((ValueAnimator) oldAnim).cancel();
            tv.setTag(TAG_NUMBER_ANIM, null);
        }
        tv.setTag(TAG_NUMBER_VALUE, null);
    }

    /**
     * 零重排进度条动画：直接操作 GPU scaleX（pivotX = 0），绝不在每帧修改 LayoutParams.width。
     * 调用方只需把 bar 设为 MATCH_PARENT 宽（或目标满宽）即可。
     */
    public static void animateBarFraction(@Nullable View bar, float targetFraction, boolean animate) {
        if (bar == null) return;
        float clamped = Math.max(0f, Math.min(1f, targetFraction));
        Object prev = bar.getTag(TAG_BAR_SPRING);
        if (prev instanceof SpringAnimation) {
            ((SpringAnimation) prev).cancel();
            bar.setTag(TAG_BAR_SPRING, null);
        }
        bar.setPivotX(0f);
        if (!animate || !enabled()) {
            bar.setScaleX(clamped);
            return;
        }
        final float SCALE = 1000f;
        FloatValueHolder holder = new FloatValueHolder(bar.getScaleX() * SCALE);
        SpringAnimation anim = new SpringAnimation(holder);
        anim.setSpring(gentle(clamped * SCALE));
        anim.setMinimumVisibleChange(1f);
        anim.addUpdateListener((a, val, vel) -> bar.setScaleX(Math.max(0f, Math.min(1f, val / SCALE))));
        anim.addEndListener((a, canceled, val, vel) -> {
            if (bar.getTag(TAG_BAR_SPRING) == a) bar.setTag(TAG_BAR_SPRING, null);
            if (!canceled) bar.setScaleX(clamped);
        });
        bar.setTag(TAG_BAR_SPRING, anim);
        anim.start();
    }

    /** 胶囊开关/标签底色与文字色的平滑过渡（用于 ON/OFF 切换等）。 */
    public static void morphPill(@Nullable TextView pill, int fromBg, int toBg, int fromFg, int toFg, float cornerPx) {
        if (pill == null) return;
        Object old = pill.getTag(TAG_COLOR_ANIM);
        if (old instanceof ValueAnimator) {
            ((ValueAnimator) old).cancel();
            pill.setTag(TAG_COLOR_ANIM, null);
        }
        GradientDrawable bg = pill.getBackground() instanceof GradientDrawable
                ? (GradientDrawable) pill.getBackground()
                : new GradientDrawable();
        bg.setCornerRadius(cornerPx);
        pill.setBackground(bg);

        if (!enabled() || fromBg == toBg && fromFg == toFg) {
            bg.setColor(toBg);
            pill.setTextColor(toFg);
            return;
        }
        ArgbEvaluator eval = new ArgbEvaluator();
        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(DUR_MICRO);
        anim.setInterpolator(EASE_IN_OUT);
        anim.addUpdateListener(a -> {
            float f = a.getAnimatedFraction();
            bg.setColor((Integer) eval.evaluate(f, fromBg, toBg));
            pill.setTextColor((Integer) eval.evaluate(f, fromFg, toFg));
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (pill.getTag(TAG_COLOR_ANIM) == animation) pill.setTag(TAG_COLOR_ANIM, null);
                bg.setColor(toBg);
                pill.setTextColor(toFg);
            }
        });
        pill.setTag(TAG_COLOR_ANIM, anim);
        anim.start();
    }

    /** 里程表式数字纵向轻滚（用于课表周数标题切换）。 */
    public static void rollText(@Nullable TextView tv, CharSequence nextText, int direction) {
        if (tv == null) return;
        if (!enabled() || direction == 0 || tv.getHeight() <= 0) {
            tv.animate().cancel();
            tv.setTranslationY(0f);
            tv.setAlpha(1f);
            tv.setText(nextText);
            return;
        }
        tv.animate().cancel();
        tv.setText(nextText);
        float offset = Math.min(20f * tv.getResources().getDisplayMetrics().density, tv.getHeight() * 0.28f);
        tv.setTranslationY(direction * offset);
        tv.setAlpha(0.35f);
        tv.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(190L)
                .setInterpolator(EASE_OUT)
                .start();
    }

    /** 旋转图标平滑收尾：从当前角度继续向前转满整圈停正，不生硬归零。 */
    public static void settleRotationToZero(@Nullable View v) {
        if (v == null) return;
        float cur = v.getRotation() % 360f;
        if (cur < 0f) cur += 360f;
        v.animate().cancel();
        if (!enabled() || cur < 2f || cur > 358f) {
            v.setRotation(0f);
            return;
        }
        float remaining = 360f - cur;
        long dur = Math.max(120L, Math.min(340L, Math.round(remaining / 360f * 420f)));
        v.animate()
                .rotation(cur + remaining)
                .setDuration(dur)
                .setInterpolator(EASE_OUT)
                .withEndAction(() -> v.setRotation(0f))
                .start();
    }

    /** 渐进阻尼橡皮筋（Apple 风格边界弹性：越拉阻力越大，永不硬撞墙）。 */
    public static float rubberBand(float overscroll, float maxTravel) {
        if (maxTravel <= 0f || overscroll == 0f) return 0f;
        float sign = Math.signum(overscroll);
        float abs = Math.abs(overscroll);
        // 经典的 (1 - 1 / (x*c/d + 1)) * d 曲线
        float c = 0.55f;
        return sign * (1f - 1f / (abs * c / maxTravel + 1f)) * maxTravel;
    }
}
