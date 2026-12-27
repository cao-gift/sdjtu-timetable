package com.ecut.campus;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;

/** 标题沿用 TextView 的键盘与无障碍点击，触摸额外支持横向切周。 */
public final class WeekTitleView extends androidx.appcompat.widget.AppCompatTextView {
    private WeekScrubber scrubber;

    public WeekTitleView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    void bind(WeekScrubber.Host host) {
        scrubber = new WeekScrubber(this, host);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (scrubber == null) return super.onTouchEvent(event);
        boolean handled = scrubber.handle(this, event);
        if (scrubber.tapped()) return performClick();
        return handled;
    }

    @Override public boolean performClick() {
        return super.performClick();
    }
}
