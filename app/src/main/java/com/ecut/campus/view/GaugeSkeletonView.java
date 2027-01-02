package com.ecut.campus.view;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import com.ecut.campus.G;

/**
 * 纸墨风格加载骨架屏（替代转圈 ProgressBar）：发丝分隔线 + 等宽索引条 + 呼吸淡入占位块。
 * 系统关闭动画时保持静态。
 */
public class GaugeSkeletonView extends View {

    private int rows = 5;
    private float shimmerPhase = -0.3f;
    private ValueAnimator animator;
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shimmerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final android.graphics.Matrix shaderMatrix = new android.graphics.Matrix();
    private android.graphics.LinearGradient shimmerShader;
    private int lastShaderW;

    public GaugeSkeletonView(Context context) {
        this(context, null);
    }

    public GaugeSkeletonView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        barPaint.setStyle(Paint.Style.FILL);
        shimmerPaint.setStyle(Paint.Style.FILL);
        linePaint.setStyle(Paint.Style.STROKE);
    }

    public void setRows(int rows) {
        this.rows = Math.max(2, Math.min(8, rows));
        requestLayout();
        invalidate();
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = Math.round(rows * dp(64));
        setMeasuredDimension(w, resolveSize(h, heightMeasureSpec));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        syncAnimator();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimator();
        super.onDetachedFromWindow();
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(visibility);
        syncAnimator();
    }

    private void syncAnimator() {
        if (getVisibility() == VISIBLE && isAttachedToWindow() && com.ecut.campus.GaugeMotion.enabled()) {
            if (animator == null) {
                animator = ValueAnimator.ofFloat(-0.35f, 1.35f);
                animator.setDuration(1350L);
                animator.setInterpolator(com.ecut.campus.GaugeMotion.EASE_IN_OUT);
                animator.setRepeatMode(ValueAnimator.RESTART);
                animator.setRepeatCount(ValueAnimator.INFINITE);
                animator.addUpdateListener(a -> {
                    shimmerPhase = (float) a.getAnimatedValue();
                    invalidate();
                });
                animator.start();
            }
        } else {
            stopAnimator();
            shimmerPhase = -0.35f;
        }
    }

    private void stopAnimator() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int wInt = getWidth();
        if (wInt <= 0) return;
        float w = wInt;
        float rowH = dp(64);
        float r = dp(G.GLASS ? 8 : 3);

        // 克制的纸墨扫光：基础骨架低对比度，扫光带在纸墨同色相内微抬亮度，绝不刺眼
        int baseColor = G.alpha(G.INK, G.NIGHT ? 0x16 : 0x10);
        int peakColor = G.alpha(G.INK, G.NIGHT ? 0x2E : 0x22);
        barPaint.setColor(baseColor);
        linePaint.setColor(G.LINE);
        linePaint.setStrokeWidth(1f);

        boolean animateShimmer = animator != null && animator.isRunning();
        if (animateShimmer) {
            if (shimmerShader == null || lastShaderW != wInt) {
                lastShaderW = wInt;
                float bandW = Math.max(dp(90), w * 0.42f);
                shimmerShader = new android.graphics.LinearGradient(
                        0f, 0f, bandW, dp(18),
                        new int[]{baseColor, peakColor, baseColor},
                        new float[]{0f, 0.5f, 1f},
                        android.graphics.Shader.TileMode.CLAMP);
                shimmerPaint.setShader(shimmerShader);
            }
            shaderMatrix.setTranslate((shimmerPhase - 0.2f) * w, 0f);
            shimmerShader.setLocalMatrix(shaderMatrix);
        }
        Paint fillPaint = animateShimmer ? shimmerPaint : barPaint;

        float[] titleWidths = {0.48f, 0.36f, 0.54f, 0.42f, 0.50f};
        for (int i = 0; i < rows; i++) {
            float y = i * rowH;
            if (i > 0) canvas.drawLine(0, y, w, y, linePaint);
            // 序号占位
            rect.set(0, y + dp(18), dp(18), y + dp(28));
            canvas.drawRoundRect(rect, r, r, fillPaint);
            // 主标题占位
            float tw = w * titleWidths[i % titleWidths.length];
            rect.set(dp(28), y + dp(16), dp(28) + tw, y + dp(30));
            canvas.drawRoundRect(rect, r, r, fillPaint);
            // 副标题占位
            rect.set(dp(28), y + dp(38), dp(28) + tw * 0.68f, y + dp(47));
            canvas.drawRoundRect(rect, r, r, fillPaint);
            // 右侧数值占位
            rect.set(w - dp(44), y + dp(18), w, y + dp(36));
            canvas.drawRoundRect(rect, r, r, fillPaint);
        }
    }
}
