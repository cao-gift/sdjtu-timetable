package com.ecut.campus.fun;

import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.ecut.campus.G;
import com.ecut.campus.GaugeDialog;
import com.ecut.campus.R;
import com.ecut.campus.SdjtuStudyStore;
import com.ecut.campus.Ui;
import com.ecut.campus.data.CourseTodo;
import com.ecut.campus.data.GpaSimulator;
import com.ecut.campus.data.Grades;
import com.ecut.campus.data.GradesStore;
import com.ecut.campus.data.Timetable;
import com.ecut.campus.data.TimetableStore;
import com.ecut.campus.view.RulerDialView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 小工具：GPA 目标模拟器（纸墨 / 玻璃 Gauge 风格）。
 * - TARGET · 目标反推：支持横向刻度尺拨盘（0.05 步进）与输入双向联动，实时反推所需均分与均绩。
 * - SIMULATE · 预估课程：支持「一键导入本学期在读课程」，轻点课程行用刻度尺调预估分，实时推算总 GPA 变化。
 */
public class GpaSimulatorActivity extends AppCompatActivity {

    private GpaSimulator.Baseline baseline;
    private Grades cachedGrades;
    private boolean customBaseline;
    private boolean syncingDial;
    private final List<GpaSimulator.PlannedCourse> planned = new ArrayList<>();

    private TextView tvBaseGpa, tvBaseMeta;
    private EditText etTargetGpa, etRemainCredits;
    private RulerDialView targetGpaDial;
    private TextView tvTargetHeadline, tvTargetDetail;
    private EditText etCourseName, etCourseCredit, etCourseScore;
    private TextView tvProjGpa, tvProjMeta;
    private LinearLayout plannedListBox;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        G.init(this);
        cachedGrades = GradesStore.load(this);
        cachedGrades.recomputeAll();
        baseline = GpaSimulator.Baseline.fromGrades(cachedGrades);

        LinearLayout col = Ui.page(this, "小工具", "GPA 目标模拟器", "刻度反推目标均分 · 一键导入在读课测算");

        // ===== 顶部基准卡 =====
        LinearLayout hero = Ui.card(this, col);
        LinearLayout heroPad = paddedBox(18, 16, 18, 16);
        hero.addView(heroPad);

        LinearLayout heroTop = new LinearLayout(this);
        heroTop.setOrientation(LinearLayout.HORIZONTAL);
        heroTop.setGravity(Gravity.CENTER_VERTICAL);
        TextView cap = monoText("CURRENT · 当前基准", 11f, G.MUTE, false);
        heroTop.addView(cap, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView editBase = monoText("自定义基准 ›", 11.5f, G.INK, true);
        editBase.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), 0, Ui.dp(this, 4));
        editBase.setOnClickListener(v -> showEditBaselineDialog());
        heroTop.addView(editBase);
        heroPad.addView(heroTop);

        tvBaseGpa = monoText("0.00", 42f, G.INK, true);
        tvBaseGpa.setPadding(0, Ui.dp(this, 4), 0, 0);
        heroPad.addView(tvBaseGpa);

        tvBaseMeta = Ui.text(this, heroPad, "", 12.5f, G.SUB);
        tvBaseMeta.setTypeface(Typeface.MONOSPACE);

        // ===== 01 目标反推 =====
        Ui.label(this, col, "TARGET · 目标反推");
        LinearLayout targetCard = Ui.card(this, col);
        LinearLayout targetPad = paddedBox(18, 16, 18, 16);
        targetCard.addView(targetPad);

        // 刻度尺拨盘微调目标 GPA（1.00–5.00，每格 0.05）
        TextView dialHint = monoText("DIAL · 左右拨动刻度微调目标 GPA", 10.5f, G.MUTE, false);
        targetPad.addView(dialHint);
        targetGpaDial = new RulerDialView(this);
        targetGpaDial.setCompact(true);
        double defTarget = parseDouble(defaultTargetText(), 3.50);
        int defStep = Math.max(20, Math.min(100, (int) Math.round(defTarget * 20.0)));
        targetGpaDial.configureScaled(20, 100, defStep, 20, 5, 10, "GPA");
        targetGpaDial.setOnValueChanged(step -> {
            syncingDial = true;
            String txt = String.format(Locale.US, "%.2f", step / 20.0);
            etTargetGpa.setText(txt);
            etTargetGpa.setSelection(txt.length());
            syncingDial = false;
            refreshTarget();
        });
        targetPad.addView(targetGpaDial, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setPadding(0, Ui.dp(this, 6), 0, 0);
        etTargetGpa = inputBox("目标 GPA", "如 3.20");
        etRemainCredits = inputBox("剩余学分", "如 20");
        etTargetGpa.setText(defaultTargetText());
        etRemainCredits.setText(R.string.text_gpa_simulator_activity_et_remain_credits);

        LinearLayout leftCol = labeledInput("目标 GPA（满分 5.0）", etTargetGpa);
        LinearLayout rightCol = labeledInput("剩余 / 计划学分", etRemainCredits);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(0, -2, 1f);
        rLp.setMarginStart(Ui.dp(this, 10));
        inputRow.addView(leftCol, new LinearLayout.LayoutParams(0, -2, 1f));
        inputRow.addView(rightCol, rLp);
        targetPad.addView(inputRow);

        // 快捷目标胶囊
        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        presetRow.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 12));
        for (String val : new String[]{"3.00", "3.20", "3.50", "3.80", "4.00"}) {
            TextView chip = monoText(val, 11.5f, G.SUB, true);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
            GradientDrawable cbg = new GradientDrawable();
            cbg.setCornerRadius(Ui.dp(this, G.SMALL_RADIUS));
            cbg.setColor(G.CHIP);
            chip.setBackground(cbg);
            com.ecut.campus.GaugeMotion.attachPress(chip, com.ecut.campus.GaugeMotion.PRESS_CHIP);
            chip.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                etTargetGpa.setText(val);
                etTargetGpa.setSelection(val.length());
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (presetRow.getChildCount() > 0) clp.setMarginStart(Ui.dp(this, 6));
            presetRow.addView(chip, clp);
        }
        targetPad.addView(presetRow);

        // 结果框
        LinearLayout resultBox = paddedBox(14, 12, 14, 12);
        GradientDrawable rbg = new GradientDrawable();
        rbg.setCornerRadius(Ui.dp(this, G.SMALL_RADIUS));
        rbg.setColor(G.CHIP);
        resultBox.setBackground(rbg);
        tvTargetHeadline = monoText("—", 24f, G.INK, true);
        resultBox.addView(tvTargetHeadline);
        tvTargetDetail = Ui.text(this, resultBox, "", 12.5f, G.SUB);
        tvTargetDetail.setPadding(0, Ui.dp(this, 4), 0, 0);
        targetPad.addView(resultBox);

        TextWatcher recalc = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (!syncingDial && targetGpaDial != null) {
                    double t = parseDouble(etTargetGpa.getText().toString(), -1);
                    if (t >= 1.0 && t <= 5.0) {
                        targetGpaDial.setValueQuiet((int) Math.round(t * 20.0));
                    }
                }
                refreshTarget();
            }
            @Override public void afterTextChanged(Editable s) {}
        };
        etTargetGpa.addTextChangedListener(recalc);
        etRemainCredits.addTextChangedListener(recalc);

        // ===== 02 预估课程 =====
        LinearLayout simHeadRow = new LinearLayout(this);
        simHeadRow.setOrientation(LinearLayout.HORIZONTAL);
        simHeadRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams shLp = new LinearLayout.LayoutParams(-1, -2);
        shLp.topMargin = Ui.dp(this, 22);
        shLp.bottomMargin = Ui.dp(this, 8);
        TextView simLbl = monoText("SIMULATE · 预估课程成绩", 11f, G.MUTE, false);
        simLbl.setLetterSpacing(0.08f);
        simHeadRow.addView(simLbl, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView importCurBtn = monoText("＋ 导入在读课", 11.5f, G.INK, true);
        importCurBtn.setPadding(Ui.dp(this, 10), Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5));
        GradientDrawable ibg = new GradientDrawable();
        ibg.setCornerRadius(Ui.dp(this, G.SMALL_RADIUS));
        ibg.setColor(G.CARD);
        ibg.setStroke(Math.max(1, Ui.dp(this, 1)), G.CARD_STROKE);
        importCurBtn.setBackground(ibg);
        com.ecut.campus.GaugeMotion.attachPress(importCurBtn, com.ecut.campus.GaugeMotion.PRESS_CHIP);
        importCurBtn.setOnClickListener(v -> importCurrentSemesterCourses());
        simHeadRow.addView(importCurBtn);
        col.addView(simHeadRow, shLp);

        LinearLayout simCard = Ui.card(this, col);
        LinearLayout simPad = paddedBox(18, 16, 18, 16);
        simCard.addView(simPad);

        LinearLayout projBar = new LinearLayout(this);
        projBar.setOrientation(LinearLayout.HORIZONTAL);
        projBar.setGravity(Gravity.BOTTOM);
        tvProjGpa = monoText("0.00", 30f, G.INK, true);
        projBar.addView(tvProjGpa);
        tvProjMeta = Ui.text(this, projBar, "", 12f, G.SUB);
        tvProjMeta.setTypeface(Typeface.MONOSPACE);
        tvProjMeta.setPadding(Ui.dp(this, 10), 0, 0, Ui.dp(this, 4));
        simPad.addView(projBar);

        etCourseName = new EditText(this);
        etCourseName.setHint("课程名（可选，如 高等数学）");
        etCourseName.setSingleLine(true);
        etCourseName.setTextSize(14f);
        etCourseName.setTextColor(G.INK);
        etCourseName.setHintTextColor(G.MUTE);
        etCourseName.setBackgroundResource(R.drawable.bg_gauge_input);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 44));
        nameLp.topMargin = Ui.dp(this, 12);
        simPad.addView(etCourseName, nameLp);

        LinearLayout addRow = new LinearLayout(this);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams addRowLp = new LinearLayout.LayoutParams(-1, -2);
        addRowLp.topMargin = Ui.dp(this, 8);
        etCourseCredit = inputBox("学分", "学分 如 3.0");
        etCourseScore = inputBox("预估分", "分数 如 85");
        TextView addBtn = Ui.button(this, "添加", true, v -> addPlannedCourse());
        addBtn.setMinHeight(Ui.dp(this, 44));
        addBtn.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);

        addRow.addView(etCourseCredit, new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1f));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1f);
        scLp.setMarginStart(Ui.dp(this, 8));
        addRow.addView(etCourseScore, scLp);
        LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(-2, Ui.dp(this, 44));
        abLp.setMarginStart(Ui.dp(this, 8));
        addRow.addView(addBtn, abLp);
        simPad.addView(addRow, addRowLp);

        plannedListBox = new LinearLayout(this);
        plannedListBox.setOrientation(LinearLayout.VERTICAL);
        plannedListBox.setPadding(0, Ui.dp(this, 10), 0, 0);
        simPad.addView(plannedListBox);

        refreshAll();
    }

    /** 一键导入本学期在读且未出分课程，学分自动从课表/培养方案反查，默认预估 85 分（轻点行可用刻度尺微调）。 */
    private void importCurrentSemesterCourses() {
        Timetable tt = TimetableStore.load(this);
        JSONObject planData = SdjtuStudyStore.loadPlanData(this);
        List<GpaSimulator.PlannedCourse> extracted = GpaSimulator.extractCurrentCourses(tt, planData, cachedGrades, 85.0);
        if (extracted.isEmpty()) {
            com.ecut.campus.GaugeNotice.show(this, "当前学期课表为空，或本学期课程已全部出分");
            return;
        }
        Set<String> existing = new HashSet<>();
        for (GpaSimulator.PlannedCourse c : planned) {
            existing.add(CourseTodo.normalizeCourseKey(c.name));
        }
        int added = 0;
        for (GpaSimulator.PlannedCourse c : extracted) {
            String nk = CourseTodo.normalizeCourseKey(c.name);
            if (!existing.add(nk)) continue;
            planned.add(c);
            added++;
        }
        if (added == 0) {
            com.ecut.campus.GaugeNotice.show(this, "本学期在读课程已在预估列表中");
            return;
        }
        // 同步把当前全部预估课程总学分带入上方剩余学分，方便联动反推
        double totalPlannedCredits = 0.0;
        for (GpaSimulator.PlannedCourse c : planned) {
            if (c.credit > 0) totalPlannedCredits += c.credit;
        }
        if (totalPlannedCredits > 0) {
            etRemainCredits.setText(formatNum(totalPlannedCredits));
        }
        refreshProjection();
        com.ecut.campus.GaugeNotice.showLong(this, "已导入 " + added + " 门在读课（轻点任意行可拨刻度改预估分）");
    }

    /** 轻点已添加的预估课程行：弹出纸墨刻度尺拨盘调预估分数与学分。 */
    private void editPlannedCourse(int index) {
        if (index < 0 || index >= planned.size()) return;
        GpaSimulator.PlannedCourse cur = planned.get(index);
        LinearLayout box = paddedBox(20, 4, 20, 14);
        final int[] scoreHolder = {(int) Math.round(cur.score)};

        box.addView(monoText("SCORE · 拨动刻度调节预估分数", 10.5f, G.MUTE, false));
        RulerDialView dial = new RulerDialView(this);
        dial.setCompact(true);
        dial.configureScaled(0, 100, scoreHolder[0], 1, 5, 10, "分");
        dial.setOnValueChanged(v -> scoreHolder[0] = v);
        box.addView(dial, new LinearLayout.LayoutParams(-1, -2));

        EditText etCr = inputBox("学分", "如 3.0");
        etCr.setText(formatNum(cur.credit));
        LinearLayout crCol = labeledInput("课程学分", etCr);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(this, 8);
        box.addView(crCol, lp);

        GaugeDialog.sheet(this, "ESTIMATE · 调整预估", cur.name, null, box,
                "应用", () -> {
                    double cr = parseDouble(etCr.getText().toString(), cur.credit);
                    if (cr <= 0 || cr > 40) cr = cur.credit;
                    planned.set(index, new GpaSimulator.PlannedCourse(cur.name, cr, scoreHolder[0]));
                    refreshProjection();
                }, "取消", "移除", () -> {
                    planned.remove(index);
                    refreshProjection();
                });
    }

    private String defaultTargetText() {
        if (baseline.credits <= 0) return "3.50";
        double bumped = Math.min(4.8, Math.ceil((baseline.gpa + 0.15) * 10.0) / 10.0);
        return String.format(Locale.US, "%.2f", Math.max(3.0, bumped));
    }

    private void refreshAll() {
        if (baseline.credits > 0) {
            com.ecut.campus.GaugeMotion.animateNumber(tvBaseGpa, baseline.gpa, "%.2f");
        } else {
            com.ecut.campus.GaugeMotion.resetNumber(tvBaseGpa);
            tvBaseGpa.setText("—");
        }
        if (baseline.credits <= 0) {
            tvBaseMeta.setText(R.string.text_gpa_simulator_activity_tv_base_meta);
        } else {
            tvBaseMeta.setText(String.format(Locale.US, "已修 %.1f 学分%s",
                    baseline.credits, customBaseline ? " · 手动基准" : (" · " + baseline.courseCount + " 门计绩点课程")));
        }
        refreshTarget();
        refreshProjection();
    }

    private void refreshTarget() {
        double target = parseDouble(etTargetGpa.getText().toString(), -1);
        double remain = parseDouble(etRemainCredits.getText().toString(), -1);
        GpaSimulator.TargetResult res = GpaSimulator.computeTarget(baseline, target, remain);
        tvTargetHeadline.setText(res.headline);
        if (res.status == GpaSimulator.TargetResult.Status.IMPOSSIBLE) {
            tvTargetHeadline.setTextColor(G.alarm());
        } else if (res.status == GpaSimulator.TargetResult.Status.REACHED) {
            tvTargetHeadline.setTextColor(G.OK);
        } else {
            tvTargetHeadline.setTextColor(G.INK);
        }
        tvTargetDetail.setText(res.detail);
    }

    private void addPlannedCourse() {
        double credit = parseDouble(etCourseCredit.getText().toString(), -1);
        double score = parseDouble(etCourseScore.getText().toString(), -1);
        if (credit <= 0 || credit > 40) {
            com.ecut.campus.GaugeNotice.show(this, "请填写有效学分（如 2.0 或 3.5）");
            return;
        }
        if (score < 0 || score > 100) {
            com.ecut.campus.GaugeNotice.show(this, "请填写 0–100 的预估分数");
            return;
        }
        String name = etCourseName.getText().toString().trim();
        if (name.isEmpty()) name = "预估课程 " + (planned.size() + 1);
        planned.add(new GpaSimulator.PlannedCourse(name, credit, score));
        etCourseName.setText("");
        etCourseScore.setText("");
        refreshProjection();
    }

    private void refreshProjection() {
        GpaSimulator.Projection p = GpaSimulator.project(baseline, planned);
        if (p.totalCredits > 0) {
            com.ecut.campus.GaugeMotion.animateNumber(tvProjGpa, p.projectedGpa, "%.2f");
        } else {
            com.ecut.campus.GaugeMotion.resetNumber(tvProjGpa);
            tvProjGpa.setText("—");
        }
        if (planned.isEmpty()) {
            tvProjMeta.setText("添加课程或点右上角「导入在读课」实时测算");
            tvProjMeta.setTextColor(G.MUTE);
        } else {
            String sign = p.delta > 0 ? "+" : "";
            tvProjMeta.setText(String.format(Locale.US, "预计总 GPA（%s%.2f · +%s 学分）",
                    sign, p.delta, formatNum(p.addedCredits)));
            tvProjMeta.setTextColor(p.delta < 0 ? G.alarm() : G.SUB);
        }

        plannedListBox.removeAllViews();
        for (int i = 0; i < planned.size(); i++) {
            final int idx = i;
            GpaSimulator.PlannedCourse c = planned.get(i);
            View hair = new View(this);
            hair.setBackgroundColor(G.LINE);
            plannedListBox.addView(hair, new LinearLayout.LayoutParams(-1, 1));

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
            row.setBackgroundResource(Ui.selectable(this, false));
            row.setOnClickListener(v -> editPlannedCourse(idx));

            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            TextView title = Ui.text(this, left, c.name, 14f, G.INK);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            TextView sub = monoText(String.format(Locale.US, "%s 学分 · %.0f 分 → 绩点 %.2f · 点此调分",
                    formatNum(c.credit), c.score, c.gradePoint()), 11.5f, G.SUB, false);
            sub.setPadding(0, Ui.dp(this, 2), 0, 0);
            left.addView(sub);
            row.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));

            TextView del = monoText("×", 20f, G.MUTE, false);
            del.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
            del.setOnClickListener(v -> {
                planned.remove(idx);
                refreshProjection();
            });
            row.addView(del);
            plannedListBox.addView(row);
        }
    }

    private void showEditBaselineDialog() {
        LinearLayout box = paddedBox(20, 4, 20, 14);

        EditText etGpa = inputBox("当前 GPA", "例如 3.10");
        EditText etCr = inputBox("已修学分", "例如 60");
        if (baseline.credits > 0) {
            etGpa.setText(String.format(Locale.US, "%.2f", baseline.gpa));
            etCr.setText(formatNum(baseline.credits));
        }
        box.addView(labeledInput("当前总 GPA", etGpa));
        LinearLayout crCol = labeledInput("已修总学分", etCr);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(this, 10);
        box.addView(crCol, lp);

        GaugeDialog.sheet(this, "BASELINE · 基准设置", "自定义当前基准",
                "仅用于本次模拟，不修改本地成绩档案。", box,
                "应用", () -> {
                    double gpa = parseDouble(etGpa.getText().toString(), -1);
                    double cr = parseDouble(etCr.getText().toString(), -1);
                    if (gpa < 0 || gpa > 5.0 || cr <= 0) {
                        com.ecut.campus.GaugeNotice.show(this, "请填写 0–5.0 的 GPA 与大于 0 的已修学分");
                        return;
                    }
                    baseline = GpaSimulator.Baseline.of(gpa, cr);
                    customBaseline = true;
                    refreshAll();
                }, "取消", "恢复本地成绩", () -> {
                    baseline = GpaSimulator.Baseline.fromGrades(cachedGrades);
                    customBaseline = false;
                    refreshAll();
                });
    }

    private LinearLayout paddedBox(int l, int t, int r, int b) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, l), Ui.dp(this, t), Ui.dp(this, r), Ui.dp(this, b));
        return box;
    }

    private LinearLayout labeledInput(String label, EditText et) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView tv = monoText(label, 11f, G.MUTE, false);
        tv.setPadding(0, 0, 0, Ui.dp(this, 4));
        col.addView(tv);
        col.addView(et, new LinearLayout.LayoutParams(-1, Ui.dp(this, 44)));
        return col;
    }

    private EditText inputBox(String desc, String hint) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setContentDescription(desc);
        et.setSingleLine(true);
        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        et.setTypeface(Typeface.MONOSPACE);
        et.setTextSize(14f);
        et.setTextColor(G.INK);
        et.setHintTextColor(G.MUTE);
        et.setBackgroundResource(R.drawable.bg_gauge_input);
        return et;
    }

    private TextView monoText(String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        tv.setTypeface(bold ? Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) : Typeface.MONOSPACE);
        return tv;
    }

    private static double parseDouble(String raw, double fallback) {
        if (raw == null || raw.trim().isEmpty()) return fallback;
        try { return Double.parseDouble(raw.trim()); } catch (NumberFormatException e) { return fallback; }
    }

    private static String formatNum(double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-6) return String.valueOf((long) Math.rint(v));
        return String.format(Locale.US, "%.1f", v);
    }
}
