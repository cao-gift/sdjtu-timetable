package com.ecut.campus;

import android.app.Dialog;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.ecut.campus.view.WeekDialView;

/** 旋钮选周（从 MainActivity 拆出）：底部 Gauge 面板竖向拖动刻度盘，中央指针所指周即选中；底部按钮确认。 */
final class WeekPickerDialog {
    private WeekPickerDialog() {}

    static void show(MainActivity a, int current, int total, int actual) {
        Dialog[] holder = new Dialog[1];
        Runnable dismiss = () -> { if (holder[0] != null && holder[0].isShowing()) holder[0].dismiss(); };
        float d = a.getResources().getDisplayMetrics().density;
        int pad = Math.round(16 * d);

        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(pad, Math.round(4 * d), pad, Math.round(14 * d));

        WeekDialView dial = new WeekDialView(a);
        dial.configure(current, total, actual);
        dial.setOnWeekPicked(w -> {
            dismiss.run();
            a.jumpToWeek(w);
        });
        content.addView(dial, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(236 * d)));

        TextView ok = Ui.button(a,
                a.getString(R.string.text_week_picker_dialog_ok, current), true, v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    dismiss.run();
                    a.jumpToWeek(dial.week());
                });
        ok.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        ok.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(48 * d));
        okLp.topMargin = Math.round(12 * d);
        content.addView(ok, okLp);
        dial.setOnWeekChanged(w -> ok.setText(ok.getContext().getString(R.string.text_week_picker_dialog_ok_2, w, " 周")));

        holder[0] = GaugeDialog.sheet(a, "WEEK · 切换周次", "选择查看周次", null, content,
                null, null, "取消",
                current != actual ? ("回本周（第 " + actual + " 周）") : null,
                current != actual ? () -> a.jumpToWeek(actual) : null);
    }
}

