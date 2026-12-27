package com.ecut.campus;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.ecut.campus.data.Dates;
import com.ecut.campus.data.Timetable;
import com.ecut.campus.data.TimetableStore;
import com.ecut.campus.view.RulerDialView;
import com.google.android.material.snackbar.Snackbar;

import java.util.Locale;

/** 课块交互面板（统一 GaugeDialog 纸墨/玻璃风格）：长按停课 / 调课 / 作业 / 备注，点击已标记或冲突叠卡可查看调整。 */
final class CourseBlockActions {

    private CourseBlockActions() {}

    interface Editor {
        void open(Timetable.Course c, Timetable.Session s);
    }

    static void onLongPress(Activity a, Timetable.Course c, Timetable.Session s, boolean active, String label,
                            String adjustId, boolean extra, int week, Runnable refresh, Editor editor) {
        if (label != null) {
            onMarked(a, c, s, label, adjustId, extra, refresh, editor);
            return;
        }
        if (!active) {
            editor.open(c, s);
            return;
        }
        String cap = "WEEK " + String.format(Locale.US, "%02d", week) + " · " + Dates.cnDay(s.dayOfWeek) + " "
                + (s.hasCustomTime() ? s.timeStart + "-" + s.timeEnd : s.startSection + "-" + s.endSection + "节");
        boolean hasNote = c.note != null && !c.note.isEmpty();
        String noteItem = hasNote ? "备注：" + (c.note.length() > 16 ? c.note.substring(0, 16) + "…" : c.note) : "写备注…";
        int pendingTodos = CourseTodoStore.load(a).pendingForCourse(c.name).size();
        String todoItem = pendingTodos > 0 ? "作业与待办（" + pendingTodos + " 项未完成）" : "作业与待办…";
        GaugeDialog.pickList(a, cap, c.name,
                new String[]{"仅本周停课", "调到其他时间…", todoItem, noteItem, "编辑课程"},
                -1, which -> {
                    if (which == 0) cancelOnce(a, c, s, week, refresh);
                    else if (which == 1) showMoveDialog(a, c, s, week, refresh);
                    else if (which == 2) showTodoDialog(a, c.name, refresh);
                    else if (which == 3) showNoteDialog(a, c, refresh);
                    else editor.open(c, s);
                });
    }

    static void onMarked(Activity a, Timetable.Course c, Timetable.Session s, String label, String adjustId,
                         boolean extra, Runnable refresh, Editor editor) {
        String time = s.hasCustomTime() ? s.timeStart + "-" + s.timeEnd : s.startSection + "-" + s.endSection + "节";
        String msg;
        switch (label) {
            case "放假": msg = "这天放假，课自动置灰。"; break;
            case "停课": msg = "这一周停一次，其它周照常。"; break;
            case "已调走": msg = "这次课调到别的时间了，那边会显示「调课」。"; break;
            case "补课": msg = "调休补课日，上的是被换掉那天的课。"; break;
            default: msg = "这次课是从别的时间调过来的。"; break;
        }
        msg = Dates.cnDay(s.dayOfWeek) + " " + time + (s.location.isEmpty() ? "" : " · " + s.location) + "\n\n" + msg;
        Runnable editAct = extra ? null : () -> editor.open(c, s);
        String editLbl = extra ? null : "编辑课程";
        if (adjustId != null && !adjustId.isEmpty()) {
            boolean dayRule = "放假".equals(label) || "补课".equals(label);
            GaugeDialog.info(a, "ADJUST · " + label, c.name, msg,
                    dayRule ? "取消这天的安排" : "恢复原样",
                    () -> {
                        changeAdjust(a, null, adjustId, "已恢复", refresh);
                    },
                    "关闭", editLbl, editAct);
        } else {
            GaugeDialog.info(a, "ADJUST · " + label, c.name, msg,
                    "知道了", null, null, editLbl, editAct);
        }
    }

    /** 打开课程作业与待办专页（支持截止提醒、备注与拍照/相册附图）。 */
    static void showTodoDialog(Activity a, String courseName, Runnable refresh) {
        if (a == null || a.isFinishing()) return;
        a.startActivity(CourseTodoActivity.intent(a, courseName));
    }

    /**
     * 点击重修/选课时间冲突叠卡簇时弹出完整对比卡片，清晰展示每门冲突课程的节次、周次、教室、教师与快捷操作。
     */
    static void onConflictClick(Activity a, java.util.List<TimetableView.ConflictItem> items,
                                Timetable.Course tapped, int week, Runnable refresh, Editor editor) {
        if (a == null || a.isFinishing() || items == null || items.isEmpty()) return;
        float d = a.getResources().getDisplayMetrics().density;
        int day = items.get(0).displaySession.dayOfWeek;
        com.ecut.campus.data.CourseTodo todoBook = CourseTodoStore.load(a);

        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        int padH = Math.round(18 * d);
        root.setPadding(padH, Math.round(4 * d), padH, Math.round(12 * d));

        int examCount = 0;
        for (TimetableView.ConflictItem ci : items) if (ci.exam != null) examCount++;
        boolean allSameCourseSlots = examCount == 0 && items.size() > 1 && allSameCourse(items);

        TextView hint = new TextView(a);
        if (examCount > 0 && examCount < items.size()) {
            hint.setText(hint.getContext().getString(R.string.text_course_block_actions_hint, examCount, (items.size() - examCount)));
        } else if (examCount > 1) {
            hint.setText(hint.getContext().getString(R.string.text_course_block_actions_hint_2, examCount));
        } else if (allSameCourseSlots) {
            hint.setText(hint.getContext().getString(R.string.text_course_block_actions_hint_3, items.size()));
        } else {
            hint.setText(hint.getContext().getString(R.string.text_course_block_actions_hint_4, items.size()));
        }
        hint.setTextSize(12.5f);
        hint.setTextColor(G.SUB);
        hint.setPadding(0, 0, 0, Math.round(10 * d));
        root.addView(hint);

        final Dialog[] holder = new Dialog[1];
        for (int i = 0; i < items.size(); i++) {
            TimetableView.ConflictItem ci = items.get(i);
            if (ci.exam != null) {
                View examCard = buildConflictExamCard(a, d, ci, holder, editor);
                LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
                if (i > 0) cardLp.topMargin = Math.round(10 * d);
                root.addView(examCard, cardLp);
                continue;
            }
            Timetable.Course c = ci.course;
            Timetable.Session ds = ci.displaySession;
            Timetable.Session ps = ci.primarySession != null ? ci.primarySession : ds;
            int colorIdx = Math.abs(c.colorIndex) % TimetableView.PALETTE_BG.length;
            int barColor = TimetableView.courseFgColor(colorIdx, G.NIGHT);

            LinearLayout card = new LinearLayout(a);
            card.setOrientation(LinearLayout.HORIZONTAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius((G.GLASS ? 14f : 6f) * d);
            bg.setColor(G.CHIP);
            bg.setStroke(Math.max(1, Math.round(d)), G.CARD_STROKE);
            card.setBackground(bg);

            View colorBar = new View(a);
            GradientDrawable barBg = new GradientDrawable();
            float rLeft = (G.GLASS ? 14f : 6f) * d;
            barBg.setCornerRadii(new float[]{rLeft, rLeft, 0, 0, 0, 0, rLeft, rLeft});
            barBg.setColor(barColor);
            colorBar.setBackground(barBg);
            card.addView(colorBar, new LinearLayout.LayoutParams(Math.round(4 * d), -1));

            LinearLayout body = new LinearLayout(a);
            body.setOrientation(LinearLayout.VERTICAL);
            int cp = Math.round(12 * d);
            body.setPadding(cp, Math.round(10 * d), cp, Math.round(10 * d));

            LinearLayout titleRow = new LinearLayout(a);
            titleRow.setOrientation(LinearLayout.HORIZONTAL);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView nameTv = new TextView(a);
            String prefix = ci.label != null ? "[" + ci.label + "] " : "";
            nameTv.setText(nameTv.getContext().getString(R.string.text_course_block_actions_name_tv, prefix, (c.name == null ? "" : c.name)));
            nameTv.setTextSize(15f);
            nameTv.setTypeface(Typeface.DEFAULT_BOLD);
            nameTv.setTextColor(G.INK);
            titleRow.addView(nameTv, new LinearLayout.LayoutParams(0, -2, 1f));

            TextView secPill = new TextView(a);
            String secText = ds.hasCustomTime()
                    ? ds.timeStart + "–" + ds.timeEnd
                    : ds.startSection + "-" + ds.endSection + "节";
            secPill.setText(secText);
            secPill.setTextSize(11f);
            secPill.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            secPill.setTextColor(barColor);
            secPill.setPadding(Math.round(8 * d), Math.round(3 * d), Math.round(8 * d), Math.round(3 * d));
            GradientDrawable spBg = new GradientDrawable();
            spBg.setCornerRadius((G.GLASS ? 10f : 4f) * d);
            spBg.setColor(G.alpha(barColor, G.NIGHT ? 0x28 : 0x16));
            secPill.setBackground(spBg);
            LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(-2, -2);
            spLp.setMarginStart(Math.round(8 * d));
            titleRow.addView(secPill, spLp);
            body.addView(titleRow);

            StringBuilder meta = new StringBuilder();
            String weeksExpr = com.ecut.campus.data.WeekRange.weekExpr(ps.weeks);
            if (!weeksExpr.isEmpty()) meta.append("第").append(weeksExpr).append("周");
            String teacher = ds.teacherFor(week, c.teacher).trim();
            if (!teacher.isEmpty()) {
                if (meta.length() > 0) meta.append("  ·  ");
                meta.append(teacher);
            }
            if (ds.location != null && !ds.location.trim().isEmpty()) {
                if (meta.length() > 0) meta.append("\n");
                meta.append(ds.location.trim());
            }
            int todos = c.name == null ? 0 : todoBook.pendingForCourse(c.name).size();
            if (todos > 0) {
                meta.append(meta.length() > 0 ? "  ·  " : "").append("待办 ").append(todos).append(" 项");
            }
            if (meta.length() > 0) {
                TextView metaTv = new TextView(a);
                metaTv.setText(meta.toString());
                metaTv.setTextSize(12.5f);
                metaTv.setTextColor(G.SUB);
                metaTv.setPadding(0, Math.round(4 * d), 0, 0);
                body.addView(metaTv);
            }

            LinearLayout actions = new LinearLayout(a);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            actions.setPadding(0, Math.round(8 * d), 0, 0);

            if (ci.label == null) {
                actions.addView(conflictActionChip(a, "本周停课", false, v -> {
                    if (holder[0] != null) holder[0].dismiss();
                    cancelOnce(a, c, ps, week, refresh);
                }));
            }
            LinearLayout.LayoutParams gapLp = new LinearLayout.LayoutParams(-2, -2);
            gapLp.setMarginStart(Math.round(8 * d));
            actions.addView(conflictActionChip(a, todos > 0 ? "待办 (" + todos + ")" : "待办", false, v -> {
                if (holder[0] != null) holder[0].dismiss();
                showTodoDialog(a, c.name, refresh);
            }), gapLp);

            LinearLayout.LayoutParams editLp = new LinearLayout.LayoutParams(-2, -2);
            editLp.setMarginStart(Math.round(8 * d));
            actions.addView(conflictActionChip(a, ci.label != null ? "调整" : "查看 / 编辑", true, v -> {
                if (holder[0] != null) holder[0].dismiss();
                if (ci.label != null) onMarked(a, c, ps, ci.label, ci.adjustId, ci.extra, refresh, editor);
                else editor.open(c, ps);
            }), editLp);

            body.addView(actions);
            card.setOnClickListener(v -> {
                if (holder[0] != null) holder[0].dismiss();
                if (ci.label != null) onMarked(a, c, ps, ci.label, ci.adjustId, ci.extra, refresh, editor);
                else editor.open(c, ps);
            });
            card.addView(body, new LinearLayout.LayoutParams(0, -2, 1f));

            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) cardLp.topMargin = Math.round(10 * d);
            root.addView(card, cardLp);
        }

        String sheetTitle = examCount > 0 ? "时间冲突 · 共 " + items.size() + " 项"
                : (allSameCourseSlots ? "选择目标时段" : "冲突课程对比");
        holder[0] = GaugeDialog.sheet(a,
                "CONFLICT · 第 " + String.format(Locale.US, "%02d", week) + " 周" + Dates.cnDay(day),
                sheetTitle, null, root, null, null, "关闭", null, null);
    }

    private static boolean allSameCourse(java.util.List<TimetableView.ConflictItem> items) {
        Timetable.Course first = items.get(0).course;
        if (first == null) return false;
        for (int i = 1; i < items.size(); i++) {
            if (items.get(i).course != first) return false;
        }
        return true;
    }

    private static View buildConflictExamCard(Activity a, float d, TimetableView.ConflictItem ci, Dialog[] holder, Editor editor) {
        com.ecut.campus.data.ExamCountdown.Entry ex = ci.exam;
        int barColor = G.alarm();

        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius((G.GLASS ? 14f : 6f) * d);
        bg.setColor(G.CHIP);
        bg.setStroke(Math.max(1, Math.round(d)), G.alpha(barColor, 0x55));
        card.setBackground(bg);

        View colorBar = new View(a);
        GradientDrawable barBg = new GradientDrawable();
        float rLeft = (G.GLASS ? 14f : 6f) * d;
        barBg.setCornerRadii(new float[]{rLeft, rLeft, 0, 0, 0, 0, rLeft, rLeft});
        barBg.setColor(barColor);
        colorBar.setBackground(barBg);
        card.addView(colorBar, new LinearLayout.LayoutParams(Math.round(4 * d), -1));

        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        int cp = Math.round(12 * d);
        body.setPadding(cp, Math.round(10 * d), cp, Math.round(10 * d));

        LinearLayout titleRow = new LinearLayout(a);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView nameTv = new TextView(a);
        nameTv.setText(nameTv.getContext().getString(R.string.text_course_block_actions_name_tv_2, ex.name));
        nameTv.setTextSize(15f);
        nameTv.setTypeface(Typeface.DEFAULT_BOLD);
        nameTv.setTextColor(G.INK);
        titleRow.addView(nameTv, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView secPill = new TextView(a);
        String timeText = ci.displaySession.hasCustomTime()
                ? ci.displaySession.timeStart + "–" + ci.displaySession.timeEnd
                : com.ecut.campus.data.ExamCountdown.countdownLabel(ex, System.currentTimeMillis());
        secPill.setText(timeText);
        secPill.setTextSize(11f);
        secPill.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        secPill.setTextColor(barColor);
        secPill.setPadding(Math.round(8 * d), Math.round(3 * d), Math.round(8 * d), Math.round(3 * d));
        GradientDrawable spBg = new GradientDrawable();
        spBg.setCornerRadius((G.GLASS ? 10f : 4f) * d);
        spBg.setColor(G.alpha(barColor, G.NIGHT ? 0x28 : 0x16));
        secPill.setBackground(spBg);
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(-2, -2);
        spLp.setMarginStart(Math.round(8 * d));
        titleRow.addView(secPill, spLp);
        body.addView(titleRow);

        StringBuilder meta = new StringBuilder();
        meta.append(com.ecut.campus.data.ExamCountdown.countdownLabel(ex, System.currentTimeMillis()));
        if (!ex.room.isEmpty()) meta.append("  ·  考场 ").append(ex.room);
        if (!ex.seat.isEmpty()) meta.append("  ·  座 ").append(ex.seat);
        if (!ex.invigilator.isEmpty()) meta.append("\n监考：").append(ex.invigilator);
        TextView metaTv = new TextView(a);
        metaTv.setText(meta.toString());
        metaTv.setTextSize(12.5f);
        metaTv.setTextColor(G.SUB);
        metaTv.setPadding(0, Math.round(4 * d), 0, 0);
        body.addView(metaTv);

        LinearLayout actions = new LinearLayout(a);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        actions.setPadding(0, Math.round(8 * d), 0, 0);
        Runnable openExamDetail = () -> {
            if (holder[0] != null) holder[0].dismiss();
            String cd = com.ecut.campus.data.ExamCountdown.countdownLabel(ex, System.currentTimeMillis());
            StringBuilder msg = new StringBuilder();
            msg.append("倒计时：").append(cd);
            if (!ex.timeRaw.isEmpty()) msg.append("\n时间：").append(ex.timeRaw);
            msg.append("\n考场：").append(ex.room.isEmpty() ? "考场待定" : ex.room);
            if (!ex.seat.isEmpty()) msg.append("\n座位号：").append(ex.seat);
            if (!ex.invigilator.isEmpty()) msg.append("\n监考老师：").append(ex.invigilator);
            GaugeDialog.info(a, "EXAM · 考试安排", ex.name, msg.toString(),
                    "全部考试", () -> a.startActivity(new android.content.Intent(a, SdjtuExamActivity.class)),
                    "关闭");
        };
        if (ci.replacedCourse != null && ci.replacedSession != null && editor != null) {
            actions.addView(conflictActionChip(a, "查看原课程", false, v -> {
                if (holder[0] != null) holder[0].dismiss();
                editor.open(ci.replacedCourse, ci.replacedSession);
            }));
        }
        actions.addView(conflictActionChip(a, "查看考试", true, v -> openExamDetail.run()));
        body.addView(actions);
        card.setOnClickListener(v -> openExamDetail.run());
        card.addView(body, new LinearLayout.LayoutParams(0, -2, 1f));
        return card;
    }

    private static TextView conflictActionChip(Activity a, String text, boolean primary, View.OnClickListener onClick) {
        float d = a.getResources().getDisplayMetrics().density;
        TextView tv = new TextView(a);
        tv.setText(text);
        tv.setTextSize(12f);
        tv.setTypeface(Typeface.create("sans-serif-medium", primary ? Typeface.BOLD : Typeface.NORMAL));
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(Math.round(11 * d), Math.round(6 * d), Math.round(11 * d), Math.round(6 * d));
        tv.setMinHeight(Math.round(32 * d));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius((G.GLASS ? 16f : 5f) * d);
        if (primary) {
            bg.setColor(G.INK);
            tv.setTextColor(G.ON_INK);
        } else {
            bg.setColor(G.CARD);
            bg.setStroke(Math.max(1, Math.round(d)), G.CARD_STROKE);
            tv.setTextColor(G.INK);
        }
        tv.setBackground(bg);
        tv.setOnClickListener(onClick);
        return tv;
    }

    /** 课程备注（作业、带什么、提醒）：按课程标识保存，课块右上角显示小点。 */
    private static void showNoteDialog(Activity a, Timetable.Course c, Runnable refresh) {
        float d = a.getResources().getDisplayMetrics().density;
        EditText et = new EditText(a);
        et.setHint("比如：周三前交第三章作业");
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        et.setMinLines(2);
        et.setTextSize(14f);
        et.setTextColor(G.INK);
        et.setHintTextColor(G.MUTE);
        et.setBackgroundResource(R.drawable.bg_gauge_input);
        et.setText(c.note == null ? "" : c.note);
        et.setSelection(et.getText().length());
        LinearLayout wrap = new LinearLayout(a);
        int pad = Math.round(20 * d);
        wrap.setPadding(pad, Math.round(4 * d), pad, Math.round(14 * d));
        wrap.addView(et, new LinearLayout.LayoutParams(-1, -2));

        boolean hasNote = c.note != null && !c.note.isEmpty();
        GaugeDialog.sheet(a, "NOTE · 课程备注", c.name, null, wrap,
                "保存", () -> saveNote(a, c.key, et.getText().toString().trim(), refresh),
                "取消",
                hasNote ? "清空" : null,
                hasNote ? () -> saveNote(a, c.key, "", refresh) : null);
    }

    private static void saveNote(Activity a, String key, String note, Runnable refresh) {
        try {
            if (CampusSyncClient.commitCourseEdit(() -> {
                if (key == null || key.isEmpty()) return false;
                Timetable t = TimetableStore.load(a);
                Timetable.Course target = null;
                for (Timetable.Course x : t.courses) {
                    if (!key.equals(x.key)) continue;
                    if (target != null) return false;
                    target = x;
                }
                if (target == null) return false;
                target.note = note;
                return TimetableStore.save(a, t);
            })) {
                if (refresh != null) refresh.run();
                return;
            }
        } catch (Exception ignored) {}
        GaugeNotice.show(a, "备注保存失败，请刷新后重试");
    }

    private static Timetable.Adjust sourceOf(String type, Timetable.Course c, Timetable.Session s, int week) {
        Timetable.Adjust adj = new Timetable.Adjust();
        adj.type = type;
        adj.name = c.name;
        adj.courseKey = c.key == null ? "" : c.key;
        adj.week = week;
        adj.day = s.dayOfWeek;
        adj.sourceSlot = Timetable.Adjust.slotOf(c, s, week);
        adj.start = s.startSection;
        adj.end = s.endSection;
        return adj;
    }

    // 只记录这一条调整的前后状态。同步、其他编辑和切换学期后禁止整表回滚。
    private static void changeAdjust(Activity a, Timetable.Adjust add, String removeId,
                                     String msg, Runnable refresh) {
        String[] term = new String[1];
        Timetable.Adjust[] previous = new Timetable.Adjust[1];
        try {
            if (!CampusSyncClient.commitCourseEdit(() -> {
                Timetable t = TimetableStore.load(a);
                term[0] = t.semester.id;
                for (Timetable.Adjust x : t.adjusts) {
                    if (add == null ? removeId.equals(x.id) : x.sameAs(add)) {
                        previous[0] = x;
                        break;
                    }
                }
                Timetable.Adjust old = previous[0];
                if (add == null && old == null) return false;
                if (old != null) t.adjusts.remove(old);
                if (add != null) {
                    add.id = old == null ? java.util.UUID.randomUUID().toString() : old.id;
                    if (old != null && add.note.isEmpty()) add.note = old.note;
                    if (old != null && add.toLocation.isEmpty()) add.toLocation = old.toLocation;
                    t.adjusts.add(add);
                }
                return TimetableStore.save(a, t);
            })) {
                GaugeNotice.show(a, "调整保存失败，请刷新后重试");
                return;
            }
        } catch (Exception e) {
            GaugeNotice.show(a, "调整保存失败，请重试");
            return;
        }
        if (refresh != null) refresh.run();
        refreshSchedule(a);
        GaugeNotice.showUndo(a, msg, "撤销", () -> {
            try {
                if (!CampusSyncClient.commitCourseEdit(() -> {
                    Timetable t = TimetableStore.load(a);
                    if (!java.util.Objects.equals(term[0], t.semester.id)) return false;
                    Timetable.Adjust current = null;
                    for (Timetable.Adjust x : t.adjusts) {
                        if (!(add == null ? removeId : add.id).equals(x.id)) continue;
                        if (current != null) return false;
                        current = x;
                    }
                    if (add == null) {
                        if (current != null) return false;
                        for (Timetable.Adjust x : t.adjusts) if (x.sameAs(previous[0])) return false;
                    } else {
                        if (current == null || !current.sameAs(add) || !current.note.equals(add.note)
                                || !current.toLocation.equals(add.toLocation)) return false;
                        t.adjusts.remove(current);
                    }
                    if (previous[0] != null) t.adjusts.add(previous[0]);
                    return TimetableStore.save(a, t);
                })) {
                    GaugeNotice.show(a, "无法撤销，请刷新后重试");
                    return;
                }
            } catch (Exception e) {
                GaugeNotice.show(a, "撤销失败，请重试");
                return;
            }
            refreshSchedule(a);
            if (refresh != null) refresh.run();
        }, null);
    }

    private static void refreshSchedule(Activity a) {
        android.content.Context app = a.getApplicationContext();
        ClassWidget.updateAll(app);
        ClassReminder.reschedule(app);
        NextClassNotice.update(app);
        CalendarSyncManager.syncIfEnabledAsync(app);
    }

    private static void cancelOnce(Activity a, Timetable.Course c, Timetable.Session s, int week, Runnable refresh) {
        changeAdjust(a, sourceOf(Timetable.Adjust.CANCEL, c, s, week), null,
                "第" + week + "周" + Dates.cnDay(s.dayOfWeek) + "「" + c.name + "」停一次", refresh);
    }

    /** 纸墨刻度调课面板：刻度尺选周次 + 7 天胶囊条 + 节次区间步进选择 + 新地点输入框，告别 4 列原生 NumberPicker。 */
    private static void showMoveDialog(Activity a, Timetable.Course c, Timetable.Session s, int week, Runnable refresh) {
        float d = a.getResources().getDisplayMetrics().density;
        int maxWeek = Math.max(week, Prefs.totalWeeks(a));
        int maxSec = ScheduleSettingsStore.load(a).sectionCount();
        final int[] picked = {
                week,
                Math.max(1, Math.min(7, s.dayOfWeek)),
                Math.max(1, Math.min(maxSec, s.startSection)),
                Math.max(1, Math.min(maxSec, Math.max(s.startSection, s.endSection)))
        };

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int padH = Math.round(20 * d);
        box.setPadding(padH, Math.round(4 * d), padH, Math.round(14 * d));

        // 01 周次刻度尺
        box.addView(miniCaption(a, "WEEK · 调到第几周"));
        RulerDialView weekDial = new RulerDialView(a);
        weekDial.setCompact(true);
        weekDial.configureScaled(1, maxWeek, picked[0], 1, 5, 5, "周");
        weekDial.setOnValueChanged(v -> picked[0] = v);
        box.addView(weekDial, new LinearLayout.LayoutParams(-1, -2));

        // 02 星期 7 格胶囊
        TextView dayCap = miniCaption(a, "DAY · 星期");
        dayCap.setPadding(0, Math.round(10 * d), 0, Math.round(6 * d));
        box.addView(dayCap);
        LinearLayout dayRow = new LinearLayout(a);
        dayRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView[] dayChips = new TextView[7];
        String[] days = {"一", "二", "三", "四", "五", "六", "日"};
        for (int i = 0; i < 7; i++) {
            final int dayIdx = i + 1;
            TextView tv = new TextView(a);
            tv.setText(days[i]);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(13f);
            tv.setMinHeight(Math.round(38 * d));
            Ui.choice(tv, picked[1] == dayIdx, false);
            dayChips[i] = tv;
            tv.setOnClickListener(v -> {
                picked[1] = dayIdx;
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                for (int j = 0; j < 7; j++) Ui.choice(dayChips[j], picked[1] == j + 1, false);
            });
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, Math.round(38 * d), 1f);
            if (i > 0) dlp.leftMargin = Math.round(5 * d);
            dayRow.addView(tv, dlp);
        }
        box.addView(dayRow);

        // 03 节次步进（开始节 / 结束节）
        TextView secCap = miniCaption(a, "SECTION · 节次区间");
        secCap.setPadding(0, Math.round(14 * d), 0, Math.round(6 * d));
        box.addView(secCap);

        LinearLayout secRow = new LinearLayout(a);
        secRow.setOrientation(LinearLayout.HORIZONTAL);
        secRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView startRead = new TextView(a);
        TextView endRead = new TextView(a);
        Runnable syncSec = () -> {
            startRead.setText(String.format(Locale.US, "第 %02d 节", picked[2]));
            endRead.setText(String.format(Locale.US, "第 %02d 节", picked[3]));
        };
        secRow.addView(sectionStepper(a, "从", startRead,
                () -> { if (picked[2] > 1) { picked[2]--; syncSec.run(); } },
                () -> { if (picked[2] < maxSec) { picked[2]++; if (picked[3] < picked[2]) picked[3] = picked[2]; syncSec.run(); } }),
                new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams endLp = new LinearLayout.LayoutParams(0, -2, 1f);
        endLp.leftMargin = Math.round(10 * d);
        secRow.addView(sectionStepper(a, "到", endRead,
                () -> { if (picked[3] > 1) { picked[3]--; if (picked[2] > picked[3]) picked[2] = picked[3]; syncSec.run(); } },
                () -> { if (picked[3] < maxSec) { picked[3]++; syncSec.run(); } }),
                endLp);
        syncSec.run();
        box.addView(secRow);

        // 04 新地点
        EditText loc = new EditText(a);
        loc.setHint("新地点（不变就留空）");
        loc.setSingleLine(true);
        loc.setTextSize(14f);
        loc.setTextColor(G.INK);
        loc.setHintTextColor(G.MUTE);
        loc.setBackgroundResource(R.drawable.bg_gauge_input);
        LinearLayout.LayoutParams locLp = new LinearLayout.LayoutParams(-1, -2);
        locLp.topMargin = Math.round(14 * d);
        box.addView(loc, locLp);

        GaugeDialog.sheet(a, "MOVE · 临时调课", c.name, null, box,
                "调过去", () -> {
                    Timetable.Adjust adj = sourceOf(Timetable.Adjust.MOVE, c, s, week);
                    adj.toWeek = picked[0];
                    adj.toDay = picked[1];
                    adj.toStart = picked[2];
                    adj.toEnd = picked[3];
                    adj.toLocation = loc.getText().toString().trim();
                    if (adj.toWeek == week && adj.toDay == s.dayOfWeek && adj.toStart == s.startSection
                            && adj.toEnd == s.endSection && adj.toLocation.isEmpty()) return;
                    changeAdjust(a, adj, null, "已调到第" + adj.toWeek + "周" + Dates.cnDay(adj.toDay)
                            + " " + adj.toStart + "-" + adj.toEnd + "节", refresh);
                },
                "取消", null, null);
    }

    private static LinearLayout sectionStepper(Activity a, String label, TextView readout,
                                               Runnable onMinus, Runnable onPlus) {
        float d = a.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(Math.round(8 * d), Math.round(6 * d), Math.round(8 * d), Math.round(6 * d));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(G.SMALL_RADIUS * d);
        bg.setColor(G.CHIP);
        box.setBackground(bg);

        TextView minus = miniStepBtn(a, "−", onMinus);
        readout.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        readout.setTextSize(13f);
        readout.setTextColor(G.INK);
        readout.setGravity(Gravity.CENTER);
        readout.setContentDescription(label);
        TextView plus = miniStepBtn(a, "+", onPlus);

        box.addView(minus, new LinearLayout.LayoutParams(Math.round(32 * d), Math.round(32 * d)));
        box.addView(readout, new LinearLayout.LayoutParams(0, -2, 1f));
        box.addView(plus, new LinearLayout.LayoutParams(Math.round(32 * d), Math.round(32 * d)));
        return box;
    }

    private static TextView miniStepBtn(Activity a, String text, Runnable onClick) {
        float d = a.getResources().getDisplayMetrics().density;
        TextView tv = new TextView(a);
        tv.setText(text);
        tv.setTextSize(16f);
        tv.setTextColor(G.INK);
        tv.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(G.SMALL_RADIUS * d);
        bg.setColor(G.CARD);
        bg.setStroke(Math.max(1, Math.round(d)), G.CARD_STROKE);
        tv.setBackground(bg);
        tv.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            onClick.run();
        });
        return tv;
    }

    private static TextView miniCaption(Activity a, String text) {
        TextView tv = new TextView(a);
        tv.setText(text);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setLetterSpacing(0.06f);
        tv.setTextSize(10.5f);
        tv.setTextColor(G.MUTE);
        return tv;
    }
}
