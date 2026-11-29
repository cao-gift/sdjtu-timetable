package com.ecut.campus.fun;

import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.ecut.campus.CourseTodoActivity;
import com.ecut.campus.CourseTodoStore;
import com.ecut.campus.G;
import com.ecut.campus.GaugeDialog;
import com.ecut.campus.Prefs;
import com.ecut.campus.R;
import com.ecut.campus.Ui;
import com.ecut.campus.data.AbsenceBook;
import com.ecut.campus.data.ClassPrice;
import com.ecut.campus.data.Grades;
import com.ecut.campus.data.GradesStore;
import com.ecut.campus.data.Timetable;
import com.ecut.campus.data.TimetableStore;

import java.util.List;
import java.util.Locale;

/** 二级页「小工具」：GPA 目标模拟器、学费（这节课值多少钱）、缺勤安全气囊总览、全局作业与待办。全部本地。 */
public class FunActivity extends AppCompatActivity {

    /** 从课程详情点「填一下学费」进来：直接弹学费框。 */
    public static final String EXTRA_EDIT_TUITION = "edit_tuition";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        G.init(this);
        if (savedInstanceState == null && getIntent().getBooleanExtra(EXTRA_EDIT_TUITION, false)) {
            getWindow().getDecorView().post(this::editTuition);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        LinearLayout col = Ui.page(this, "设置", "小工具", "纯本地计算，不联网");

        Ui.label(this, col, "ACADEMIC · 学业");
        LinearLayout ac = Ui.card(this, col);
        Grades grades = GradesStore.load(this);
        grades.recomputeAll();
        String gpaSub = grades.totalCourseCount() > 0
                ? String.format(Locale.US, "当前 GPA %.2f · 反推目标均分与预估成绩", grades.summary.gpa)
                : "反推目标均分 · 预估后续课程绩点变化";
        Ui.row(this, ac, "01", "GPA 目标模拟器", gpaSub, "›",
                v -> startActivity(new Intent(this, GpaSimulatorActivity.class)));

        Ui.label(this, col, "TIMETABLE · 课表");
        LinearLayout tt = Ui.card(this, col);
        Timetable cur = TimetableStore.load(this);
        int totalWeeks = Prefs.totalWeeks(this);

        double tuition = FunPrefs.tuition(this);
        String priceSub;
        if (tuition <= 0) {
            priceSub = "填学期学费，算每节课成本";
        } else {
            int total = ClassPrice.totalSections(cur, totalWeeks);
            double per = ClassPrice.perSection(tuition, total);
            priceSub = "¥" + ClassPrice.yuan(tuition) + "/学期"
                    + (per > 0 ? " · 约 ¥" + ClassPrice.yuan(per) + "/节" : " · 课表为空");
        }
        Ui.row(this, tt, "01", "这节课值多少钱", priceSub, tuition > 0 ? "改" : "填", v -> editTuition());

        AbsenceBook absBook = FunPrefs.absence(this, cur);
        List<AbsenceBook.OverviewEntry> overview = absBook.buildOverview(cur, totalWeeks);
        int warnN = 0, recN = 0;
        for (AbsenceBook.OverviewEntry e : overview) {
            if (e.warn) warnN++;
            if (e.counts.used() > 0 || e.counts.called > 0) recN++;
        }
        String absSub = warnN > 0 ? (warnN + " 门接近或超过 1/3 上限 · 点击查看全部考勤")
                : (recN > 0 ? ("已记录 " + recN + " 门课程考勤 · 点击查看仪表盘")
                : "记录请假缺勤，近 1/3 描红提醒");
        Ui.row(this, tt, "02", "缺勤安全气囊", absSub, "›",
                v -> startActivity(new Intent(this, AbsenceOverviewActivity.class)));

        int pendingTodos = CourseTodoStore.load(this).pendingTotalCount();
        String todoSub = pendingTodos > 0
                ? ("还有 " + pendingTodos + " 项未完成作业 · 按截止日聚合查看")
                : "汇总全部课程作业、截止提醒与附图";
        Ui.row(this, tt, "03", "作业与待办", todoSub, "›",
                v -> startActivity(CourseTodoActivity.intent(this, "")));
    }

    private void editTuition() {
        EditText et = new EditText(this);
        et.setText(FunPrefs.tuitionRaw(this));
        et.setSingleLine(true);
        et.setHint("例如 5500");
        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        et.setBackgroundResource(R.drawable.bg_gauge_input);
        LinearLayout box = Ui.dialogBox(this, et, Ui.dp(this, 46));
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 4), Ui.dp(this, 20), Ui.dp(this, 14));
        GaugeDialog.sheet(this, "TUITION · 学费折算", "每学期学费（元）",
                "只用来算「这节课值多少钱」，只存在本机。清空就不再显示。", box,
                "保存", () -> {
                    String raw = et.getText().toString().trim();
                    if (!raw.isEmpty() && ClassPrice.parseTuition(raw) <= 0) {
                        Toast.makeText(this, "没看懂这个数，填个整数就行", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    FunPrefs.setTuitionRaw(this, raw);
                    render();
                }, "取消", "清空", () -> {
                    FunPrefs.setTuitionRaw(this, "");
                    render();
                });
    }
}
