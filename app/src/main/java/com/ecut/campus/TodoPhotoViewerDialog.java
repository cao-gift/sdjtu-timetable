package com.ecut.campus;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.widget.AppCompatImageView;

import java.util.ArrayList;
import java.util.List;

/**
 * 深墨全屏作业图片预览器：
 * 支持双指缩放（1x–4x）、双击放大/复原、放大后拖拽看细节（板书/习题），以及同条待办多图左右滑动切换。
 */
final class TodoPhotoViewerDialog {

    interface OnDeletePhoto {
        void onDelete(String filename);
    }

    private TodoPhotoViewerDialog() {}

    static void show(Activity a, List<String> filenames, int initialIndex, OnDeletePhoto onDelete) {
        if (a == null || a.isFinishing() || filenames == null || filenames.isEmpty()) return;
        final List<String> list = new ArrayList<>(filenames);
        final int[] cur = {Math.max(0, Math.min(list.size() - 1, initialIndex))};

        Dialog d = new Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        FrameLayout root = new FrameLayout(a);
        root.setBackgroundColor(0xF50E0E0D);

        TextView counter = new TextView(a);
        counter.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        counter.setTextSize(13f);
        counter.setTextColor(0xFFECEAE4);

        ZoomPhotoView photoView = new ZoomPhotoView(a);
        photoView.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
        root.addView(photoView);

        // 顶部深墨栏
        LinearLayout topBar = new LinearLayout(a);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(0xAA0E0E0D);
        int padH = Ui.dp(a, 14);
        int padTop = Ui.dp(a, 34);
        topBar.setPadding(padH, padTop, padH, Ui.dp(a, 10));

        TextView closeBtn = barButton(a, "‹ 关闭", 0xFFECEAE4);
        closeBtn.setOnClickListener(v -> d.dismiss());
        topBar.addView(closeBtn);

        counter.setGravity(Gravity.CENTER);
        topBar.addView(counter, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView delBtn = barButton(a, "删除", 0xFFFF5A2E);
        topBar.addView(delBtn);

        root.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // 底部操作提示与翻页按钮（多图时显示）
        LinearLayout bottomBar = new LinearLayout(a);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER);
        bottomBar.setPadding(padH, Ui.dp(a, 10), padH, Ui.dp(a, 24));
        bottomBar.setBackgroundColor(0x880E0E0D);

        TextView prevBtn = barButton(a, "‹ 上一张", 0xFFECEAE4);
        TextView hint = new TextView(a);
        hint.setText("双指缩放 · 双击放大");
        hint.setTextSize(11.5f);
        hint.setTextColor(0xFFB3B1AA);
        hint.setGravity(Gravity.CENTER);
        TextView nextBtn = barButton(a, "下一张 ›", 0xFFECEAE4);

        bottomBar.addView(prevBtn);
        bottomBar.addView(hint, new LinearLayout.LayoutParams(0, -2, 1f));
        bottomBar.addView(nextBtn);
        root.addView(bottomBar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        Runnable[] bind = new Runnable[1];
        bind[0] = () -> {
            if (list.isEmpty()) {
                d.dismiss();
                return;
            }
            cur[0] = Math.max(0, Math.min(list.size() - 1, cur[0]));
            String fn = list.get(cur[0]);
            Bitmap bmp = TodoPhotoStore.decodeThumb(a, fn, 1920);
            photoView.setImageBitmapReset(bmp);
            counter.setText((cur[0] + 1) + " / " + list.size());
            boolean multi = list.size() > 1;
            prevBtn.setVisibility(multi ? View.VISIBLE : View.INVISIBLE);
            nextBtn.setVisibility(multi ? View.VISIBLE : View.INVISIBLE);
            prevBtn.setAlpha(cur[0] > 0 ? 1f : 0.35f);
            nextBtn.setAlpha(cur[0] < list.size() - 1 ? 1f : 0.35f);
            hint.setText(multi ? "左右滑动切换 · 双指缩放" : "双指缩放 · 双击放大");
        };

        prevBtn.setOnClickListener(v -> {
            if (cur[0] > 0) { cur[0]--; bind[0].run(); }
        });
        nextBtn.setOnClickListener(v -> {
            if (cur[0] < list.size() - 1) { cur[0]++; bind[0].run(); }
        });
        photoView.setOnSwipeListener(delta -> {
            int next = cur[0] + delta;
            if (next >= 0 && next < list.size()) {
                cur[0] = next;
                bind[0].run();
            }
        });
        photoView.setOnSingleTapListener(() -> {
            boolean show = topBar.getVisibility() != View.VISIBLE;
            topBar.setVisibility(show ? View.VISIBLE : View.GONE);
            bottomBar.setVisibility(show ? View.VISIBLE : View.GONE);
        });
        delBtn.setOnClickListener(v -> {
            if (list.isEmpty()) return;
            String removed = list.remove(cur[0]);
            if (onDelete != null) onDelete.onDelete(removed);
            bind[0].run();
        });

        bind[0].run();
        d.setContentView(root, new ViewGroup.LayoutParams(-1, -1));
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0xF50E0E0D));
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        }
        d.show();
    }

    private static TextView barButton(Activity a, String text, int color) {
        TextView tv = new TextView(a);
        tv.setText(text);
        tv.setTextSize(14f);
        tv.setTextColor(color);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setGravity(Gravity.CENTER);
        tv.setMinHeight(Ui.dp(a, 44));
        tv.setPadding(Ui.dp(a, 12), 0, Ui.dp(a, 12), 0);
        return tv;
    }

    /** 轻量双指缩放 + 拖拽 + 双击放大 + 1x 态左右滑切图控件。 */
    private static final class ZoomPhotoView extends AppCompatImageView {

        interface OnSwipe { void onSwipe(int delta); }

        private final Matrix matrix = new Matrix();
        private final float[] values = new float[9];
        private final ScaleGestureDetector scaleDetector;
        private final GestureDetector gestureDetector;
        private float minScale = 1f, maxScale = 4f;
        private float lastX, lastY;
        private boolean dragging;
        private OnSwipe swipeListener;
        private Runnable singleTapListener;

        ZoomPhotoView(Context c) {
            super(c);
            setScaleType(ScaleType.MATRIX);
            scaleDetector = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override
                public boolean onScale(ScaleGestureDetector d) {
                    float cur = currentScale();
                    float factor = d.getScaleFactor();
                    float target = Math.max(minScale, Math.min(maxScale, cur * factor));
                    float actual = target / cur;
                    matrix.postScale(actual, actual, d.getFocusX(), d.getFocusY());
                    constrain();
                    setImageMatrix(matrix);
                    return true;
                }
            });
            gestureDetector = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onDoubleTap(MotionEvent e) {
                    float cur = currentScale();
                    if (cur > minScale * 1.15f) {
                        fitCenter();
                    } else {
                        float target = minScale * 2.4f;
                        float factor = target / cur;
                        matrix.postScale(factor, factor, e.getX(), e.getY());
                        constrain();
                        setImageMatrix(matrix);
                    }
                    return true;
                }

                @Override
                public boolean onSingleTapConfirmed(MotionEvent e) {
                    if (singleTapListener != null) singleTapListener.run();
                    return true;
                }

                @Override
                public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                    if (e1 == null || e2 == null) return false;
                    if (currentScale() <= minScale * 1.05f && Math.abs(vx) > 600 && Math.abs(vx) > Math.abs(vy)) {
                        if (swipeListener != null) swipeListener.onSwipe(vx < 0 ? 1 : -1);
                        return true;
                    }
                    return false;
                }
            });
        }

        void setOnSwipeListener(OnSwipe l) { swipeListener = l; }
        void setOnSingleTapListener(Runnable r) { singleTapListener = r; }

        void setImageBitmapReset(Bitmap bmp) {
            setImageBitmap(bmp);
            post(this::fitCenter);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            fitCenter();
        }

        private void fitCenter() {
            Drawable dr = getDrawable();
            if (dr == null || getWidth() <= 0 || getHeight() <= 0) return;
            float dw = dr.getIntrinsicWidth();
            float dh = dr.getIntrinsicHeight();
            if (dw <= 0 || dh <= 0) return;
            float vw = getWidth(), vh = getHeight();
            float s = Math.min(vw / dw, vh / dh);
            minScale = s;
            maxScale = s * 4f;
            matrix.reset();
            matrix.postScale(s, s);
            matrix.postTranslate((vw - dw * s) / 2f, (vh - dh * s) / 2f);
            setImageMatrix(matrix);
        }

        private float currentScale() {
            matrix.getValues(values);
            return values[Matrix.MSCALE_X];
        }

        private void constrain() {
            Drawable dr = getDrawable();
            if (dr == null) return;
            RectF rect = new RectF(0, 0, dr.getIntrinsicWidth(), dr.getIntrinsicHeight());
            matrix.mapRect(rect);
            float vw = getWidth(), vh = getHeight();
            float dx = 0f, dy = 0f;
            if (rect.width() <= vw) dx = vw / 2f - rect.centerX();
            else if (rect.left > 0) dx = -rect.left;
            else if (rect.right < vw) dx = vw - rect.right;

            if (rect.height() <= vh) dy = vh / 2f - rect.centerY();
            else if (rect.top > 0) dy = -rect.top;
            else if (rect.bottom < vh) dy = vh - rect.bottom;
            matrix.postTranslate(dx, dy);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            scaleDetector.onTouchEvent(e);
            gestureDetector.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastX = e.getX();
                    lastY = e.getY();
                    dragging = true;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (dragging && !scaleDetector.isInProgress() && currentScale() > minScale * 1.05f) {
                        matrix.postTranslate(e.getX() - lastX, e.getY() - lastY);
                        constrain();
                        setImageMatrix(matrix);
                    }
                    lastX = e.getX();
                    lastY = e.getY();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    break;
            }
            return true;
        }
    }
}
