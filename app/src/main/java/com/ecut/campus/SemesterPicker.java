package com.ecut.campus;

import android.app.Dialog;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.ecut.campus.data.SemesterArchive;
import com.ecut.campus.data.Timetable;
import com.ecut.campus.data.TimetableStats;
import com.ecut.campus.view.FlowLayout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 学期切换弹窗（从 MainActivity 拆出）：点击切换、长按拖动排序、长按不动松手删除、新建学期。 */
final class SemesterPicker {

    private final MainActivity a;

    SemesterPicker(MainActivity a) {
        this.a = a;
    }

    private Dialog dialog;

    private FlowLayout semesterFlow;
    private TextView pickerHint;
    private List<SemesterArchive.Entry> semesterEntries;
    private String draggingSemesterId;
    private boolean dragMoved;
    private List<SemesterArchive.Entry> beforeDrag;
    private String displayedActiveId;
    private final int[] chipLocation = new int[2];

    private static final String HINT_DEFAULT = "点击切换 · 长按拖动排序 · 长按不动松手删除";

    void dismiss() {
        if (dialog != null && dialog.isShowing()) {
            try { dialog.dismiss(); } catch (Exception ignored) {}
        }
        dialog = null;
    }

    /** 学期切换：半透明胶囊，点击切换、长按拖动排序、长按不动松手删除。 */
    void show() {
        if (dialog != null && dialog.isShowing()) return;
        semesterEntries = SemesterArchive.listSemesters(a);
        beforeDrag = null;
        draggingSemesterId = null;
        dragMoved = false;

        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        float d = a.getResources().getDisplayMetrics().density;
        int pad = Math.round(18 * d);
        content.setPadding(pad, Math.round(6 * d), pad, Math.round(14 * d));

        TextView hint = new TextView(a);
        hint.setText(HINT_DEFAULT);
        hint.setTextSize(11.5f);
        hint.setTextColor(G.MUTE);
        content.addView(hint);
        pickerHint = hint;

        semesterFlow = new FlowLayout(a);
        content.addView(semesterFlow);
        rebuildSemesterChips();

        TextView createChip = newCapsule("＋ 新建学期课表", false, G.INK);
        createChip.setOnClickListener(v -> {
            dismissSemesterPicker();
            promptCreateSemester();
        });
        LinearLayout.LayoutParams createLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        createLp.topMargin = Math.round(12 * d);
        createChip.setLayoutParams(createLp);
        content.addView(createChip);

        ScrollView scroll = new ScrollView(a);
        scroll.addView(content);
        dialog = GaugeDialog.centerCustom(a, "SEMESTER · 学期管理", "选择学期", null,
                scroll, null, null, "关闭", null, true);
    }


    private void dismissSemesterPicker() {
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
    }

    private TextView newCapsule(String text, boolean active, int textColor) {
        TextView tv = new androidx.appcompat.widget.AppCompatTextView(a) {
            @Override public boolean dispatchTouchEvent(MotionEvent ev) {
                if (draggingSemesterId != null && getParent() == semesterFlow) {
                    boolean consumed = dragSemester(this, ev);
                    if (consumed && (ev.getActionMasked() == MotionEvent.ACTION_UP
                            || ev.getActionMasked() == MotionEvent.ACTION_CANCEL)) {
                        // 结束长按后清理原始按压状态，不能再触发普通切换。
                        MotionEvent cancel = MotionEvent.obtain(ev);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(cancel);
                        cancel.recycle();
                    }
                    if (consumed) return true;
                }
                return super.dispatchTouchEvent(ev);
            }
        };
        tv.setText(text);
        tv.setTextSize(13.5f);
        tv.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        tv.setTextColor(textColor);
        float d = a.getResources().getDisplayMetrics().density;
        int hPad = Math.round(16 * d), vPad = Math.round(9 * d);
        tv.setPadding(hPad, vPad, hPad, vPad);
        // Gauge 标签：与其它选择块一致——选中墨色实底，未选浅底（玻璃为半透明白）
        Ui.choice(tv, active, false);
        if (!active) tv.setTextColor(textColor);
        return tv;
    }

    private void rebuildSemesterChips() {
        semesterFlow.removeAllViews();
        displayedActiveId = SemesterArchive.activeSemesterId(a);
        for (int i = 0; i < semesterEntries.size(); i++) {
            semesterFlow.addView(buildSemesterChip(semesterEntries.get(i), displayedActiveId));
        }
    }

    private View buildSemesterChip(SemesterArchive.Entry entry, String activeId) {
        boolean isActive = entry.id.equals(activeId);
        TextView chip = newCapsule(entry.displayName() + (entry.custom ? "（自定义）" : "")
                + " · " + entry.courseCount + " 门", isActive,
                isActive ? G.INK : G.SUB2);
        if (entry.id.equals(draggingSemesterId)) chip.setAlpha(0.55f);
        chip.setOnClickListener(v -> {
            if (draggingSemesterId != null) return;
            int idx = semesterFlow.indexOfChild(v);
            if (idx < 0 || idx >= semesterEntries.size()) return;
            dismissSemesterPicker();
            switchToSemester(semesterEntries.get(idx).id);
        });
        chip.setOnLongClickListener(v -> {
            if (draggingSemesterId != null) return false;
            int idx = semesterFlow.indexOfChild(v);
            if (idx < 0 || idx >= semesterEntries.size()) return false;
            if (!v.isPressed()) {
                // 键盘或读屏长按没有后续拖动事件，直接进入原有的二次确认。
                confirmDeleteSemester(semesterEntries.get(idx));
                return true;
            }
            beforeDrag = new ArrayList<>(semesterEntries);
            draggingSemesterId = semesterEntries.get(idx).id;
            dragMoved = false;
            if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
            chip.setAlpha(0.55f);
            chip.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            SemesterArchive.Entry grabbed = semesterById(draggingSemesterId);
            if (grabbed != null && pickerHint != null) {
                pickerHint.setText(pickerHint.getContext().getString(R.string.text_semester_picker_picker_hint, grabbed.displayName()));
                pickerHint.setTextColor(G.INK);
            }
            return true;
        });
        return chip;
    }

    private boolean dragSemester(View v, MotionEvent ev) {
        if (draggingSemesterId == null) return false;
        if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_MOVE: {
                int cur = semesterIndexOf(draggingSemesterId);
                int target = capsuleIndexUnder(ev.getRawX(), ev.getRawY());
                if (cur >= 0 && target >= 0 && target != cur) {
                    Collections.swap(semesterEntries, cur, target);
                    dragMoved = true;
                    refreshChipVisualsInPlace();
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                boolean moved = dragMoved;
                String dragId = draggingSemesterId;
                draggingSemesterId = null;
                dragMoved = false;
                v.setAlpha(1f);
                if (pickerHint != null) {
                    pickerHint.setText(HINT_DEFAULT);
                    pickerHint.setTextColor(G.MUTE);
                }
                if (ev.getActionMasked() == MotionEvent.ACTION_UP) {
                    if (moved) {
                        persistSemesterOrder();
                        rebuildSemesterChips();
                    } else {
                        SemesterArchive.Entry e = dragId == null ? null : semesterById(dragId);
                        if (e != null) confirmDeleteSemester(e);
                    }
                } else {
                    if (beforeDrag != null) semesterEntries = beforeDrag;
                    refreshChipVisualsInPlace();
                }
                beforeDrag = null;
                if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            }
        }
        return false;
    }

    /** 拖动换位时原地刷新胶囊内容，不重建 view，保证触摸流不中断。 */
    private void refreshChipVisualsInPlace() {
        String activeId = displayedActiveId;
        for (int i = 0; i < semesterFlow.getChildCount() && i < semesterEntries.size(); i++) {
            TextView chip = (TextView) semesterFlow.getChildAt(i);
            SemesterArchive.Entry e = semesterEntries.get(i);
            boolean isActive = e.id.equals(activeId);
            chip.setText(chip.getContext().getString(R.string.text_semester_picker_chip,
                    e.displayName(),
                    (e.custom ? "（自定义）" : ""),
                    e.courseCount));
            Ui.choice(chip, isActive, false);
            if (!isActive) chip.setTextColor(G.SUB2);
            chip.setAlpha(e.id.equals(draggingSemesterId) ? 0.55f : 1f);
        }
    }

    private int semesterIndexOf(String id) {
        for (int i = 0; i < semesterEntries.size(); i++)
            if (semesterEntries.get(i).id.equals(id)) return i;
        return -1;
    }

    private SemesterArchive.Entry semesterById(String id) {
        for (SemesterArchive.Entry e : semesterEntries)
            if (e.id.equals(id)) return e;
        return null;
    }

    private int capsuleIndexUnder(float rawX, float rawY) {
        for (int i = 0; i < semesterFlow.getChildCount(); i++) {
            View c = semesterFlow.getChildAt(i);
            int[] loc = chipLocation;
            c.getLocationOnScreen(loc);
            if (rawX >= loc[0] && rawX < loc[0] + c.getWidth()
                    && rawY >= loc[1] && rawY < loc[1] + c.getHeight()) return i;
        }
        return -1;
    }

    private void persistSemesterOrder() {
        List<String> ids = new ArrayList<>();
        for (SemesterArchive.Entry e : semesterEntries) ids.add(e.id);
        SemesterArchive.reorderSave(a, ids);
    }

    private void confirmDeleteSemester(SemesterArchive.Entry entry) {
        String name = entry.displayName() + (entry.custom ? "（自定义）" : "");
        GaugeDialog.confirm(a, "DELETE · 删除学期", "删除学期",
                "删除「" + name + "」及其 " + entry.courseCount + " 门课程？不可恢复。",
                "删除", true, () -> {
                    boolean wasActive = entry.id.equals(SemesterArchive.activeSemesterId(a));
                    // 回退目标按显示顺序取删除后剩下的第一个学期
                    String fallback = "";
                    for (SemesterArchive.Entry e : semesterEntries) {
                        if (!e.id.equals(entry.id)) { fallback = e.id; break; }
                    }
                    if (!SemesterArchive.deleteSemester(a, entry.id)) {
                        GaugeNotice.show(a, "删除失败");
                        return;
                    }
                    if (wasActive && !fallback.isEmpty()) {
                        switchToSemester(fallback);
                    } else if (wasActive) {
                        android.content.Context app = a.getApplicationContext();
                        ClassWidget.updateAll(app);
                        ClassReminder.reschedule(app);
                        NextClassNotice.update(app);
                    }
                    a.refreshTimetableTab();
                    a.refreshSettingsTab();
                    GaugeNotice.show(a, "已删除：" + name);
                    dismissSemesterPicker();
                    show();
                });
    }

    private void switchToSemester(String semesterId) {
        Timetable target = SemesterArchive.loadSemester(a, semesterId);
        if (target == null) return;
        SemesterArchive.setActiveSemester(a, semesterId);
        SemesterArchive.syncActiveMirror(a, semesterId);

        // 归档是唯一主源；切换只恢复该学期的日期和周数，不回写 Prefs。
        String start = WeekMath.normalizeToMonday(target.semester.startDate);
        if (!start.isEmpty()) {
            Prefs.setCurrentWeek(a, WeekMath.currentWeek(start, WeekMath.openWeekSpan(start)));
        } else {
            // 历史学期没有真实开学日期，定位到课程最集中的一个周，避免落进空白周
            Prefs.setCurrentWeek(a, TimetableStats.busiestWeek(target));
        }

        android.content.Context app = a.getApplicationContext();
        ClassWidget.updateAll(app);
        ClassReminder.reschedule(app);
        NextClassNotice.update(app);
        a.refreshTimetableTab();
        a.refreshSettingsTab();
        GaugeNotice.show(a, "已切换到 " + target.semester.name);
    }

    private void promptCreateSemester() {
        android.widget.EditText input = new android.widget.EditText(a);
        input.setHint("如 2025-2026 学年第1学期");
        input.setSingleLine(true);
        input.setTextColor(G.INK);
        input.setHintTextColor(G.MUTE);
        input.setBackgroundResource(R.drawable.bg_gauge_input);
        GaugeDialog.sheet(a, "NEW · 新建学期", "新建学期课表",
                "学期第一周默认为今天，可稍后在「课表设置」修改。",
                Ui.dialogBox(a, input, -2), "创建", () -> {
                    String name = input.getText() == null ? "" : input.getText().toString().trim();
                    Timetable t = SemesterArchive.createCustomSemester(a, name);
                    Prefs.setCurrentWeek(a, 1);
                    android.content.Context app = a.getApplicationContext();
                    ClassWidget.updateAll(app);
                    ClassReminder.reschedule(app);
                    NextClassNotice.update(app);
                    a.refreshTimetableTab();
                    a.refreshSettingsTab();
                    GaugeNotice.show(a, "已创建并切换：" + t.semester.name);
                }, "取消", null, null);
    }
}
