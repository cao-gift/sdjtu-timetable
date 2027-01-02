package com.ecut.campus.fun;

import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.ecut.campus.CourseEditActivity;
import com.ecut.campus.G;
import com.ecut.campus.Prefs;
import com.ecut.campus.Ui;
import com.ecut.campus.data.AbsenceBook;
import com.ecut.campus.data.Timetable;
import com.ecut.campus.data.TimetableStore;
import com.google.android.material.snackbar.Snackbar;

import java.util.List;

/**
 * 小工具：缺勤安全气囊全局总览仪表盘（纸墨 / 玻璃统一风格）。
 * 按距 1/3 缺勤上限的风险程度降序展示本学期全部课程，支持页内一键 +请假 / +缺勤 / +被点名 并附带底部撤销条。
 */
public class AbsenceOverviewActivity extends AppCompatActivity {

    private Timetable timetable;
    private AbsenceBook book;
    private int totalWeeks;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        G.init(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        int savedScrollY = 0;
        View contentRoot = findViewById(android.R.id.content);
        if (contentRoot instanceof ViewGroup && ((ViewGroup) contentRoot).getChildCount() > 0) {
            View first = ((ViewGroup) contentRoot).getChildAt(0);
            if (first instanceof android.widget.ScrollView) savedScrollY = first.getScrollY();
        }
        final int restoreY = savedScrollY;
        timetable = TimetableStore.load(this);
        totalWeeks = Prefs.totalWeeks(this);
        book = FunPrefs.absence(this, timetable);
        List<AbsenceBook.OverviewEntry> entries = book.buildOverview(timetable, totalWeeks);

        int warnCount = 0;
        int recordedCount = 0;
        for (AbsenceBook.OverviewEntry e : entries) {
            if (e.warn) warnCount++;
            if (e.counts.used() > 0 || e.counts.called > 0) recordedCount++;
        }

        LinearLayout col = Ui.page(this, "小工具", "缺勤安全气囊",
                "请假 + 缺勤达本学期总课次 1/3 时预警 · 仅保存在本机");

        // 顶部汇总仪表卡
        LinearLayout hero = Ui.card(this, col);
        LinearLayout heroPad = new LinearLayout(this);
        heroPad.setOrientation(LinearLayout.VERTICAL);
        heroPad.setPadding(Ui.dp(this, 18), Ui.dp(this, 14), Ui.dp(this, 18), Ui.dp(this, 16));
        hero.addView(heroPad);

        TextView cap = mono("OVERVIEW · 考勤概览", 11f, G.MUTE, false);
        heroPad.addView(cap);

        LinearLayout metrics = new LinearLayout(this);
        metrics.setOrientation(LinearLayout.HORIZONTAL);
        metrics.setPadding(0, Ui.dp(this, 10), 0, 0);
        metrics.addView(metricCol(String.valueOf(entries.size()), "本学期课程", G.INK),
                new LinearLayout.LayoutParams(0, -2, 1f));
        metrics.addView(metricCol(String.valueOf(recordedCount), "已有记录", G.INK),
                new LinearLayout.LayoutParams(0, -2, 1f));
        metrics.addView(metricCol(String.valueOf(warnCount), "接近/超限", warnCount > 0 ? G.alarm() : G.INK),
                new LinearLayout.LayoutParams(0, -2, 1f));
        heroPad.addView(metrics);

        Ui.label(this, col, "COURSES · 各科考勤刻度");
        LinearLayout listCard = Ui.card(this, col);
        if (entries.isEmpty()) {
            Ui.row(this, listCard, "--", "当前学期暂无课程", "先在课表页同步或添加课程", "", null);
            return;
        }

        for (int i = 0; i < entries.size(); i++) {
            if (i > 0) {
                View hair = new View(this);
                hair.setBackgroundColor(G.LINE);
                listCard.addView(hair, new LinearLayout.LayoutParams(-1, 1));
            }
            listCard.addView(buildCourseRow(entries.get(i)));
        }
        if (restoreY > 0 && col.getParent() instanceof android.widget.ScrollView) {
            android.widget.ScrollView sv = (android.widget.ScrollView) col.getParent();
            sv.post(() -> sv.scrollTo(0, restoreY));
        }
    }

    private LinearLayout metricCol(String value, String caption, int color) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(mono(value, 28f, color, true));
        TextView c = new TextView(this);
        c.setText(caption);
        c.setTextSize(11f);
        c.setTextColor(G.MUTE);
        c.setPadding(0, Ui.dp(this, 2), 0, 0);
        box.addView(c);
        return box;
    }

    private View buildCourseRow(AbsenceBook.OverviewEntry entry) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView nameTv = new TextView(this);
        nameTv.setText(entry.courseName);
        nameTv.setTextSize(15.5f);
        nameTv.setTypeface(Typeface.DEFAULT_BOLD);
        nameTv.setTextColor(G.INK);
        nameTv.setOnClickListener(v -> openCourseDetail(entry.courseKey));
        top.addView(nameTv, new LinearLayout.LayoutParams(0, -2, 1f));

        String ratioText = entry.sessions == 0 ? "未排课"
                : entry.limit == 0 ? (entry.counts.used() + " / <1")
                : (entry.counts.used() + " / " + entry.limit);
        TextView ratioTv = mono(ratioText, 13.5f, entry.warn ? G.alarm() : G.INK, true);
        top.addView(ratioTv);
        box.addView(top);

        // 3dp 细刻度进度条（零重排 GPU scaleX）
        FrameLayout track = new FrameLayout(this);
        track.setBackgroundColor(G.HAIR);
        View fill = new View(this);
        fill.setBackgroundColor(entry.warn ? G.alarm() : G.INK);
        fill.setPivotX(0f);
        fill.setScaleX(0f);
        track.addView(fill, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 3));
        tlp.topMargin = Ui.dp(this, 8);
        box.addView(track, tlp);
        final float targetRatio = (float) entry.ratio;
        track.post(() -> com.ecut.campus.GaugeMotion.animateBarFraction(fill, targetRatio, true));

        String sub = "请假 " + entry.counts.leave + "  ·  缺勤 " + entry.counts.absent
                + "  ·  被点名 " + entry.counts.called
                + (entry.sessions > 0 ? "  ·  共 " + entry.sessions + " 次课" : "");
        if (entry.exceeded) sub += " · 已超 1/3";
        else if (entry.warn) sub += " · 接近上限";
        TextView subTv = mono(sub, 11f, entry.warn ? G.alarm() : G.SUB, false);
        subTv.setPadding(0, Ui.dp(this, 6), 0, 0);
        box.addView(subTv);

        // 快捷操作行：+请假 / +缺勤 / +被点名
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, Ui.dp(this, 10), 0, 0);

        actions.addView(quickChip("+1 请假", false, v -> bumpWithUndo(v, entry.courseName, 0, 1)),
                new LinearLayout.LayoutParams(0, Ui.dp(this, 34), 1f));
        LinearLayout.LayoutParams m2 = new LinearLayout.LayoutParams(0, Ui.dp(this, 34), 1f);
        m2.leftMargin = Ui.dp(this, 8);
        actions.addView(quickChip("+1 缺勤", entry.warn, v -> bumpWithUndo(v, entry.courseName, 1, 1)), m2);
        LinearLayout.LayoutParams m3 = new LinearLayout.LayoutParams(0, Ui.dp(this, 34), 1f);
        m3.leftMargin = Ui.dp(this, 8);
        actions.addView(quickChip("+1 被点名", false, v -> bumpWithUndo(v, entry.courseName, 2, 1)), m3);
        box.addView(actions);

        return box;
    }

    private TextView quickChip(String label, boolean highlightDanger, View.OnClickListener onClick) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(12f);
        tv.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        tv.setTextColor(highlightDanger ? G.alarm() : G.INK);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.dp(this, G.SMALL_RADIUS));
        bg.setColor(G.CHIP);
        bg.setStroke(Math.max(1, Ui.dp(this, 0.8f)), highlightDanger ? G.alarm() : G.CARD_STROKE);
        tv.setBackground(bg);
        com.ecut.campus.GaugeMotion.attachPress(tv, com.ecut.campus.GaugeMotion.PRESS_CHIP);
        tv.setOnClickListener(onClick);
        return tv;
    }

    private void bumpWithUndo(View v, String courseName, int which, int delta) {
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        book.bump(courseName, which, delta);
        FunPrefs.saveAbsence(this, timetable, book);
        render();

        String[] what = {"请假", "缺勤", "被点名"};
        com.ecut.campus.GaugeNotice.showUndo(this, "「" + courseName + "」" + what[which] + " +1", "撤销", () -> {
            book.bump(courseName, which, -delta);
            FunPrefs.saveAbsence(this, timetable, book);
            render();
        }, null);
    }

    private void openCourseDetail(String courseKey) {
        if (timetable == null || timetable.courses == null) return;
        for (Timetable.Course c : timetable.courses) {
            if (AbsenceBook.key(c.name).equals(courseKey)) {
                Intent i = new Intent(this, CourseEditActivity.class);
                i.putExtra(CourseEditActivity.EXTRA_COURSE_KEY, c.key);
                startActivity(i);
                return;
            }
        }
    }

    private TextView mono(String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        tv.setTypeface(bold ? Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) : Typeface.MONOSPACE);
        return tv;
    }
}
