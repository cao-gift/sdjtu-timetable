package com.ecut.campus;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

/**
 * Android 12+ Dock 真模糊层。
 *
 * 从主内容底部截取一条快照，用 RenderEffect 模糊后垫在 Dock 下；
 * 只在页面切换或纵向滚动后重算，横向切周不逐帧重绘。
 */
public class DockBlurView extends View {

    private View source;
    private Bitmap snapshot;
    private Canvas snapshotCanvas;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect srcRect = new Rect();
    private final RectF dstRect = new RectF();
    private boolean dirty = true;
    private final int extraTopPx;
    private static final int SCALE = 3;

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        prepareSnapshot(w, h);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        prepareSnapshot(getWidth(), getHeight());
    }

    private void prepareSnapshot(int w, int h) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || w <= 0 || h <= 0 || source == null) return;
        int bw = Math.max(1, w / SCALE);
        int bh = Math.max(1, (h + extraTopPx) / SCALE);
        if (snapshot != null && snapshot.getWidth() == bw && snapshot.getHeight() == bh) return;
        // RenderThread 可能还在引用上一帧，交由系统回收旧位图。
        snapshotCanvas = null;
        snapshot = null;
        // 极端窗口尺寸或内存紧张时只跳过模糊层，避免每帧反复尝试分配。
        if ((long) bw * bh > 1024 * 1024) return;
        try {
            Bitmap next = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            snapshotCanvas = new Canvas(next);
            snapshot = next;
            dirty = true;
        } catch (OutOfMemoryError unavailable) {
            snapshotCanvas = null;
            snapshot = null;
        }
    }

    public DockBlurView(Context context) {
        this(context, null);
    }

    public DockBlurView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        extraTopPx = Math.round(20 * getResources().getDisplayMetrics().density);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            setRenderEffect(RenderEffect.createBlurEffect(24f, 24f, Shader.TileMode.CLAMP));
        }
        // 胶囊形状：模糊层裁成和 Dock 一样的圆角
        setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), view.getHeight() / 2f);
            }
        });
        setClipToOutline(true);
    }

    public void setSource(View source) {
        this.source = source;
        prepareSnapshot(getWidth(), getHeight());
        markDirty();
    }

    public void markDirty() {
        dirty = true;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        if (source == null || source.getWidth() <= 0 || source.getHeight() <= 0) return;

        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (snapshot == null || snapshotCanvas == null) return;
        int srcTop = Math.max(0, getTop() - extraTopPx);
        if (dirty) {
            int save = snapshotCanvas.save();
            try {
                snapshot.eraseColor(0);
                snapshotCanvas.scale(1f / SCALE, 1f / SCALE);
                snapshotCanvas.translate(-getLeft(), -srcTop);
                source.draw(snapshotCanvas);
            } catch (IllegalArgumentException | IllegalStateException | OutOfMemoryError unsupported) {
                // 部分硬件位图不能画到软件画布，保留胶囊自己的底色。
                snapshot.eraseColor(0);
            } finally {
                snapshotCanvas.restoreToCount(save);
            }
            dirty = false;
        }

        int cropTop = Math.round((getTop() - srcTop) / (float) SCALE);
        srcRect.set(0, cropTop, snapshot.getWidth(), snapshot.getHeight());
        dstRect.set(0, 0, w, h);
        canvas.drawBitmap(snapshot, srcRect, dstRect, paint);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        snapshot = null;
        snapshotCanvas = null;
        dirty = true;
    }
}
