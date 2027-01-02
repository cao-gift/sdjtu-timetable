package com.ecut.campus;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.ecut.campus.data.CourseTodo;
import com.ecut.campus.data.Dates;
import com.ecut.campus.data.Timetable;
import com.ecut.campus.data.TimetableStore;

import java.io.File;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 课程作业与待办专页（纸墨 / 玻璃统一风格）：
 * - 传入具体课名时为单课模式；传入空串时为全局汇总时间轴模式（按截止日聚合全部课程作业并附课程色圆点）。
 * - 截止日期走 GaugeDialog + GaugePickers.date；附图点击进深墨全屏双指缩放看图；删除待办/附图立即生效并给「撤销」。
 */
public final class CourseTodoActivity extends AppCompatActivity {

    static final String EXTRA_COURSE = "course_name";
    static final String EXTRA_QUICK_ADD = "quick_add";
    private static final int REQ_PICK_PHOTO = 301;
    private static final int REQ_TAKE_PHOTO = 302;
    private static final int FILTER_PENDING = 0, FILTER_DONE = 1, FILTER_ALL = 2;

    public static Intent intent(Context c, String courseName) {
        return new Intent(c, CourseTodoActivity.class).putExtra(EXTRA_COURSE, courseName == null ? "" : courseName);
    }

    private String courseName = "";
    private boolean globalMode;
    private String draftCourse = "";
    private int filterMode = FILTER_PENDING;

    private CourseTodo book;
    private boolean loadCorrupted;
    private String loadQuarantineFile = "";
    private final List<String> availableCourses = new ArrayList<>();
    private final Map<String, Integer> courseColors = new HashMap<>();

    private EditText titleInput, noteInput;
    private TextView coursePickLabel, dueLabelView;
    private LinearLayout weekLoadCard, draftPhotoRow, filterBar, listCard;
    private int selectedWeekDayIdx = -1;
    private String draftDue = "";
    private final List<String> draftPhotos = new ArrayList<>();
    /** 非空表示正在为某条已有待办追加图片；为 null 表示给新待办草稿加图。 */
    private String photoTargetItemId;
    private File pendingCaptureFile;
    private PhotoImport photoImport;
    private final android.util.LruCache<String, Bitmap> thumbCache = new android.util.LruCache<>(4096) {
        @Override protected int sizeOf(String name, Bitmap bitmap) {
            return Math.max(1, bitmap.getAllocationByteCount() / 1024);
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        G.init(this);
        courseName = getIntent() == null ? "" : getIntent().getStringExtra(EXTRA_COURSE);
        if (courseName == null) courseName = "";
        courseName = courseName.trim();
        globalMode = courseName.isEmpty();
        draftCourse = courseName;
        String restoredTitle = "";
        String restoredNote = "";
        if (savedInstanceState != null) {
            String savedDraftCourse = savedInstanceState.getString("draft_course");
            if (savedDraftCourse != null && !savedDraftCourse.isEmpty()) draftCourse = savedDraftCourse;
            restoredTitle = savedInstanceState.getString("draft_title", "");
            restoredNote = savedInstanceState.getString("draft_note", "");
            draftDue = savedInstanceState.getString("draft_due", "");
            filterMode = savedInstanceState.getInt("filter_mode", FILTER_PENDING);
            selectedWeekDayIdx = savedInstanceState.getInt("selected_week_day_idx", -1);
            ArrayList<String> savedPhotos = savedInstanceState.getStringArrayList("draft_photos");
            if (savedPhotos != null) draftPhotos.addAll(savedPhotos);
            photoTargetItemId = savedInstanceState.getString("photo_target_item_id", null);
            String capPath = savedInstanceState.getString("pending_capture_path", null);
            if (capPath != null && !capPath.isEmpty()) pendingCaptureFile = new File(capPath);
        }
        CourseTodoStore.LoadResult loaded = CourseTodoStore.loadDetailed(this);
        book = loaded.book;
        loadCorrupted = loaded.corrupted;
        loadQuarantineFile = loaded.quarantineFile;
        loadCourseMeta();
        photoImport = new androidx.lifecycle.ViewModelProvider(this).get(PhotoImport.class);
        photoImport.result.observe(this, result -> {
            if (result == null) return;
            photoImport.result.setValue(null);
            photoImport.busy = false;
            if (result.error != null) {
                GaugeNotice.showLong(this, result.error);
            } else if (result.updated != null) {
                book = result.updated;
                renderList();
            } else {
                draftPhotos.add(result.draft.getName());
                renderDraft();
            }
        });

        LinearLayout col = Ui.page(this, globalMode ? "返回" : "课表",
                globalMode ? "作业与待办" : courseName,
                globalMode ? "全部课程作业时间轴 · 按截止日自动排序" : "作业截止提醒 · 支持拍照与相册附图");

        if (globalMode) {
            Ui.label(this, col, "WEEK LOAD · 本周负担概览");
            weekLoadCard = Ui.card(this, col);
        }

        Ui.label(this, col, "NEW · 新建作业或待办");
        LinearLayout form = Ui.card(this, col);
        LinearLayout pad = new LinearLayout(this);
        pad.setOrientation(LinearLayout.VERTICAL);
        pad.setPadding(Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16));
        form.addView(pad, new LinearLayout.LayoutParams(-1, -2));

        if (globalMode) {
            LinearLayout courseRow = new LinearLayout(this);
            courseRow.setOrientation(LinearLayout.HORIZONTAL);
            courseRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(-1, -2);
            cLp.bottomMargin = Ui.dp(this, 10);
            pad.addView(courseRow, cLp);

            coursePickLabel = new TextView(this);
            coursePickLabel.setTypeface(Typeface.MONOSPACE);
            coursePickLabel.setTextSize(12.5f);
            coursePickLabel.setTextColor(G.SUB);
            courseRow.addView(coursePickLabel, new LinearLayout.LayoutParams(0, -2, 1f));

            TextView pickCourseBtn = Ui.button(this, "选课程", false, v -> showCoursePicker());
            pickCourseBtn.setMinHeight(Ui.dp(this, 38));
            pickCourseBtn.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
            pickCourseBtn.setTextSize(12.5f);
            courseRow.addView(pickCourseBtn);
        }

        titleInput = new EditText(this);
        titleInput.setHint("作业内容，如：交第 3 章习题");
        titleInput.setSingleLine(true);
        titleInput.setTextSize(15f);
        titleInput.setTextColor(G.INK);
        titleInput.setHintTextColor(G.MUTE);
        titleInput.setBackgroundResource(R.drawable.bg_gauge_input);
        if (!restoredTitle.isEmpty()) titleInput.setText(restoredTitle);
        pad.addView(titleInput, new LinearLayout.LayoutParams(-1, -2));
        if (getIntent() != null && getIntent().getBooleanExtra(EXTRA_QUICK_ADD, false)) {
            titleInput.post(() -> titleInput.requestFocus());
        }

        noteInput = new EditText(this);
        noteInput.setHint("备注说明（可选，如题号、提交方式）");
        noteInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        noteInput.setMinLines(1);
        noteInput.setMaxLines(3);
        noteInput.setTextSize(13.5f);
        noteInput.setTextColor(G.INK);
        noteInput.setHintTextColor(G.MUTE);
        noteInput.setBackgroundResource(R.drawable.bg_gauge_input);
        if (!restoredNote.isEmpty()) noteInput.setText(restoredNote);
        LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(-1, -2);
        nLp.topMargin = Ui.dp(this, 10);
        pad.addView(noteInput, nLp);

        // 截止日期快捷选择
        LinearLayout dueRow = new LinearLayout(this);
        dueRow.setOrientation(LinearLayout.HORIZONTAL);
        dueRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(-1, -2);
        dLp.topMargin = Ui.dp(this, 12);
        pad.addView(dueRow, dLp);

        dueLabelView = new TextView(this);
        dueLabelView.setTypeface(Typeface.MONOSPACE);
        dueLabelView.setTextSize(12.5f);
        dueLabelView.setTextColor(G.SUB);
        dueRow.addView(dueLabelView, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView pickDueBtn = Ui.button(this, "设截止日", false, v -> showDuePicker());
        pickDueBtn.setMinHeight(Ui.dp(this, 40));
        pickDueBtn.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        pickDueBtn.setTextSize(13f);
        dueRow.addView(pickDueBtn);

        // 草稿图片预览条
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        draftPhotoRow = new LinearLayout(this);
        draftPhotoRow.setOrientation(LinearLayout.HORIZONTAL);
        hsv.addView(draftPhotoRow);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(-1, -2);
        hLp.topMargin = Ui.dp(this, 10);
        pad.addView(hsv, hLp);

        // 拍照 / 相册 / 添加按钮行
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(-1, -2);
        aLp.topMargin = Ui.dp(this, 12);
        pad.addView(actions, aLp);

        TextView camBtn = Ui.button(this, "拍照", false, v -> {
            photoTargetItemId = null;
            startTakePhoto();
        });
        TextView galBtn = Ui.button(this, "相册", false, v -> {
            photoTargetItemId = null;
            startPickPhoto();
        });
        TextView addBtn = Ui.button(this, "添加", true, v -> addDraftTodo());

        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, -2, 1f);
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, -2, 1f);
        b2.setMarginStart(Ui.dp(this, 8));
        LinearLayout.LayoutParams b3 = new LinearLayout.LayoutParams(0, -2, 1.2f);
        b3.setMarginStart(Ui.dp(this, 8));
        actions.addView(camBtn, b1);
        actions.addView(galBtn, b2);
        actions.addView(addBtn, b3);

        Ui.label(this, col, globalMode ? "TIMELINE · 全部待办时间轴" : "LIST · 待办与图片");
        if (globalMode) {
            filterBar = new LinearLayout(this);
            filterBar.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 38));
            fLp.bottomMargin = Ui.dp(this, 10);
            col.addView(filterBar, fLp);
        }
        listCard = Ui.card(this, col);

        renderDraft();
        renderList();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 回到前台时重新读取最新磁盘待办（同步桌面小组件的勾选/撤销），同时完整保留当前草稿输入。
        CourseTodoStore.LoadResult loaded = CourseTodoStore.loadDetailed(this);
        book = loaded.book;
        loadCorrupted = loaded.corrupted;
        loadQuarantineFile = loaded.quarantineFile;
        renderList();
    }

    private void loadCourseMeta() {
        availableCourses.clear();
        courseColors.clear();
        Timetable t = TimetableStore.load(this);
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        if (t != null && t.courses != null) {
            for (Timetable.Course c : t.courses) {
                if (c.name == null || c.name.trim().isEmpty()) continue;
                String name = c.name.trim();
                seen.add(name);
                int idx = Math.abs(c.colorIndex) % TimetableView.PALETTE_BG.length;
                courseColors.put(CourseTodo.normalizeCourseKey(name), TimetableView.courseFgColor(idx, G.NIGHT));
            }
        }
        availableCourses.addAll(seen);
    }

    private void showCoursePicker() {
        List<String> labels = new ArrayList<>();
        labels.add("通用待办（不关联课程）");
        labels.addAll(availableCourses);
        int checked = 0;
        if (!draftCourse.isEmpty()) {
            int pos = availableCourses.indexOf(draftCourse);
            if (pos >= 0) checked = pos + 1;
        }
        GaugeDialog.pickList(this, "COURSE · 关联课程", "选择作业所属课程",
                labels.toArray(new String[0]), checked, which -> {
                    draftCourse = which == 0 ? "" : availableCourses.get(which - 1);
                    renderDraft();
                });
    }

    private void showDuePicker() {
        String today = ClassPlans.ymd(System.currentTimeMillis());
        String tomorrow = Dates.addDays(today, 1);
        String after2 = Dates.addDays(today, 2);
        String nextWeek = Dates.addDays(today, 7);
        String[] opts = {
                "不设截止日期",
                "今天（" + Dates.md(today) + "）",
                "明天（" + Dates.md(tomorrow) + "）",
                "后天（" + Dates.md(after2) + "）",
                "一周后（" + Dates.md(nextWeek) + "）",
                "自定义日期…"
        };
        GaugeDialog.pickList(this, "DEADLINE · 截止日期", "选择截止日期", opts, -1, which -> {
            if (which == 0) { draftDue = ""; renderDraft(); }
            else if (which == 1) { draftDue = today; renderDraft(); }
            else if (which == 2) { draftDue = tomorrow; renderDraft(); }
            else if (which == 3) { draftDue = after2; renderDraft(); }
            else if (which == 4) { draftDue = nextWeek; renderDraft(); }
            else openCalendarPicker();
        });
    }

    private void openCalendarPicker() {
        Calendar cal = Calendar.getInstance();
        GaugePickers.date(this, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH),
                cal.get(Calendar.DAY_OF_MONTH), false, (y, m0, d) -> {
                    draftDue = String.format(Locale.US, "%04d-%02d-%02d", y, m0 + 1, d);
                    renderDraft();
                });
    }

    private void renderDraft() {
        if (coursePickLabel != null) {
            if (draftCourse.isEmpty()) {
                coursePickLabel.setText("所属课程：通用待办（不限课程）");
                coursePickLabel.setTextColor(G.MUTE);
            } else {
                coursePickLabel.setText(coursePickLabel.getContext().getString(R.string.text_course_todo_activity_course_pick_label, draftCourse));
                coursePickLabel.setTextColor(G.INK);
            }
        }
        if (draftDue.isEmpty()) {
            dueLabelView.setText("截止日期：未设置");
            dueLabelView.setTextColor(G.MUTE);
        } else {
            dueLabelView.setText(dueLabelView.getContext().getString(R.string.text_course_todo_activity_due_label_view, draftDue));
            dueLabelView.setTextColor(G.INK);
        }
        draftPhotoRow.removeAllViews();
        draftPhotoRow.setVisibility(draftPhotos.isEmpty() ? View.GONE : View.VISIBLE);
        List<String> snap = new ArrayList<>(draftPhotos);
        for (int i = 0; i < snap.size(); i++) {
            final int idx = i;
            draftPhotoRow.addView(thumbView(snap, idx, fn -> {
                draftPhotos.remove(fn);
                deletePhotoIfUnused(fn);
                renderDraft();
            }));
        }
    }

    private void addDraftTodo() {
        if (photoBusy()) return;
        String title = titleInput.getText().toString().trim();
        if (title.isEmpty()) {
            GaugeNotice.show(this, "请先填写作业或待办内容");
            return;
        }
        String note = noteInput.getText().toString().trim();
        String targetCourse = globalMode ? draftCourse : courseName;
        String dueSnap = draftDue;
        List<String> photosSnap = new ArrayList<>(draftPhotos);
        CourseTodoStore.MutateResult res = CourseTodoStore.mutate(this, latest -> {
            for (String name : photosSnap) {
                File photo = TodoPhotoStore.fileOf(this, name);
                if (photo == null || !photo.isFile() || photo.length() == 0) return false;
            }
            return latest.add(targetCourse, title, dueSnap, note, photosSnap) != null;
        });
        if (res.saved && !res.changed) {
            GaugeNotice.showLong(this, "附图缺失，已保留草稿，请移除或重新选择图片");
            return;
        }
        if (!res.saved) {
            GaugeNotice.showLong(this, "保存失败，已保留输入内容和附图，请重试");
            return;
        }
        book = res.book;
        if (!dueSnap.isEmpty()) Notify.requestPermissionIfNeeded(this);
        rescheduleAll();
        titleInput.setText("");
        noteInput.setText("");
        draftDue = "";
        draftPhotos.clear();
        renderDraft();
        renderList();
        GaugeNotice.show(this, "已添加");
    }

    private void renderFilterBar(int pendingCount, int doneCount) {
        if (filterBar == null) return;
        String[] labels = {
                "待办 (" + pendingCount + ")",
                "已完成 (" + doneCount + ")",
                "全部 (" + (pendingCount + doneCount) + ")"
        };
        com.ecut.campus.view.GaugeSegmentBar seg;
        if (filterBar.getChildCount() == 1 && filterBar.getChildAt(0) instanceof com.ecut.campus.view.GaugeSegmentBar) {
            seg = (com.ecut.campus.view.GaugeSegmentBar) filterBar.getChildAt(0);
        } else {
            filterBar.removeAllViews();
            filterBar.setBackground(null);
            filterBar.setPadding(0, 0, 0, 0);
            seg = new com.ecut.campus.view.GaugeSegmentBar(this);
            seg.setStyle(12f, true, true, 6);
            filterBar.addView(seg, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        seg.setItems(labels, filterMode, (v, idx) -> {
            if (filterMode == idx) return;
            filterMode = idx;
            renderList();
        });
    }

    private void renderWeekLoad() {
        if (!globalMode || weekLoadCard == null) return;
        weekLoadCard.removeAllViews();

        String todayYmd = ClassPlans.ymd(System.currentTimeMillis());
        String start = WeekMath.normalizeToMonday(Prefs.semesterStartDate(this));
        List<com.ecut.campus.data.WeekLoadSummary.DayLoad> days =
                com.ecut.campus.data.WeekLoadSummary.build(
                        TimetableStore.load(this),
                        ScheduleSettingsStore.load(this),
                        start,
                        ExamReminder.loadEntries(this),
                        book,
                        todayYmd);
        if (days.isEmpty()) return;

        // 顶部 7 列（周一..周日）：每列分别显示 课(节数) / 考(场数) / 作(截止数)
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.HORIZONTAL);
        grid.setPadding(Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10));

        for (int i = 0; i < days.size(); i++) {
            final int idx = i;
            com.ecut.campus.data.WeekLoadSummary.DayLoad d = days.get(i);
            boolean selected = (idx == selectedWeekDayIdx);

            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setPadding(Ui.dp(this, 2), Ui.dp(this, 6), Ui.dp(this, 2), Ui.dp(this, 6));
            GradientDrawable cbg = new GradientDrawable();
            cbg.setCornerRadius(Ui.dp(this, G.SMALL_RADIUS));
            if (selected) {
                cbg.setColor(G.CHIP);
                cbg.setStroke(Math.max(1, Ui.dp(this, 1.2f)), G.INK);
            } else {
                cbg.setColor(G.CLEAR);
            }
            cell.setBackground(cbg);

            TextView dowTv = new TextView(this);
            dowTv.setText(dowTv.getContext().getString(R.string.text_course_todo_activity_dow_tv, d.weekdayShort));
            dowTv.setTextSize(10.5f);
            dowTv.setTypeface(Typeface.MONOSPACE, d.isToday || selected ? Typeface.BOLD : Typeface.NORMAL);
            dowTv.setTextColor(d.isToday ? G.alarm() : (selected ? G.INK : G.SUB));
            cell.addView(dowTv);

            TextView domTv = new TextView(this);
            domTv.setText(d.dayOfMonth);
            domTv.setTextSize(10f);
            domTv.setTypeface(Typeface.MONOSPACE);
            domTv.setTextColor(d.isToday ? G.alarm() : G.MUTE);
            domTv.setPadding(0, 0, 0, Ui.dp(this, 4));
            cell.addView(domTv);

            cell.addView(loadCounterLine("课", d.classSections, d.classSections > 0 ? G.INK : G.MUTE));
            cell.addView(loadCounterLine("考", d.examCount, d.examCount > 0 ? G.alarm() : G.MUTE));
            cell.addView(loadCounterLine("作", d.dueTodoCount, d.dueTodoCount > 0 ? G.WARN : G.MUTE));

            cell.setContentDescription("周" + d.weekdayShort + "，" + d.dateYmd
                    + "，上课 " + d.classSections + " 节，考试 " + d.examCount
                    + " 场，截止作业 " + d.dueTodoCount + " 项。点按展开或收起明细");
            GaugeMotion.attachPress(cell, GaugeMotion.PRESS_CHIP);
            cell.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                selectedWeekDayIdx = (selectedWeekDayIdx == idx) ? -1 : idx;
                renderWeekLoad();
            });
            grid.addView(cell, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        weekLoadCard.addView(grid, new LinearLayout.LayoutParams(-1, -2));

        // 图例或展开的当天明细
        if (selectedWeekDayIdx >= 0 && selectedWeekDayIdx < days.size()) {
            com.ecut.campus.data.WeekLoadSummary.DayLoad sel = days.get(selectedWeekDayIdx);
            View hair = new View(this);
            hair.setBackgroundColor(G.LINE);
            weekLoadCard.addView(hair, new LinearLayout.LayoutParams(-1, 1));

            LinearLayout detail = new LinearLayout(this);
            detail.setOrientation(LinearLayout.VERTICAL);
            detail.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 12));

            TextView head = new TextView(this);
            head.setText(head.getContext().getString(R.string.text_course_todo_activity_head,
                    Dates.md(sel.dateYmd),
                    sel.weekdayShort,
                    (sel.isToday ? "（今天）" : ""),
                    sel.classSections,
                    sel.examCount,
                    sel.dueTodoCount));
            head.setTextSize(12f);
            head.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            head.setTextColor(G.INK);
            detail.addView(head);

            if (sel.isEmpty()) {
                TextView none = new TextView(this);
                none.setText("当天暂无课程、考试或截止作业。");
                none.setTextSize(12.5f);
                none.setTextColor(G.MUTE);
                none.setPadding(0, Ui.dp(this, 6), 0, 0);
                detail.addView(none);
            } else {
                addLoadDetailGroup(detail, "考试", sel.examDetails, G.alarm());
                addLoadDetailGroup(detail, "截止作业", sel.dueTodoDetails, G.WARN);
                addLoadDetailGroup(detail, "课程", sel.classDetails, G.SUB);
            }
            weekLoadCard.addView(detail, new LinearLayout.LayoutParams(-1, -2));
            if (GaugeMotion.enabled()) {
                detail.setAlpha(0f);
                detail.setTranslationY(-Ui.dp(this, 6));
                detail.animate().alpha(1f).translationY(0f)
                        .setDuration(GaugeMotion.DUR_STANDARD)
                        .setInterpolator(GaugeMotion.EASE_OUT)
                        .start();
            }
        } else {
            TextView tip = new TextView(this);
            tip.setText("课 = 上课节数 · 考 = 考试场数 · 作 = 截止作业 · 点击某天查看明细");
            tip.setTextSize(10.5f);
            tip.setTypeface(Typeface.MONOSPACE);
            tip.setTextColor(G.MUTE);
            tip.setGravity(Gravity.CENTER);
            tip.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 10), Ui.dp(this, 10));
            weekLoadCard.addView(tip, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private TextView loadCounterLine(String tag, int count, int color) {
        TextView tv = new TextView(this);
        tv.setText(tv.getContext().getString(R.string.text_course_block_actions_name_tv, tag, (count > 0 ? String.valueOf(count) : "·")));
        tv.setTextSize(11f);
        tv.setTypeface(Typeface.create(Typeface.MONOSPACE, count > 0 ? Typeface.BOLD : Typeface.NORMAL));
        tv.setTextColor(color);
        tv.setPadding(0, Ui.dp(this, 1), 0, Ui.dp(this, 1));
        return tv;
    }

    private void addLoadDetailGroup(LinearLayout parent, String label, List<String> rows, int labelColor) {
        if (rows == null || rows.isEmpty()) return;
        TextView cap = new TextView(this);
        cap.setText(label);
        cap.setTextSize(11f);
        cap.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        cap.setTextColor(labelColor);
        cap.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 2));
        parent.addView(cap);
        for (String line : rows) {
            TextView tv = new TextView(this);
            tv.setText(tv.getContext().getString(R.string.text_course_todo_activity_tv, line));
            tv.setTextSize(12.5f);
            tv.setTypeface(Typeface.MONOSPACE);
            tv.setTextColor(G.INK);
            tv.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 2));
            parent.addView(tv);
        }
    }

    private void renderList() {
        renderWeekLoad();
        listCard.removeAllViews();
        List<CourseTodo.Item> all = globalMode ? book.allItems() : book.forCourse(courseName);
        int pendingCount = 0, doneCount = 0;
        for (CourseTodo.Item it : all) {
            if (it.done) doneCount++; else pendingCount++;
        }
        if (globalMode) renderFilterBar(pendingCount, doneCount);

        List<CourseTodo.Item> items = new ArrayList<>();
        for (CourseTodo.Item it : all) {
            if (!globalMode || filterMode == FILTER_ALL
                    || (filterMode == FILTER_PENDING && !it.done)
                    || (filterMode == FILTER_DONE && it.done)) {
                items.add(it);
            }
        }

        if (loadCorrupted) {
            LinearLayout warnBox = new LinearLayout(this);
            warnBox.setOrientation(LinearLayout.VERTICAL);
            warnBox.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
            TextView warnTv = new TextView(this);
            warnTv.setText(warnTv.getContext().getString(R.string.text_course_todo_activity_warn_tv,
                    (loadQuarantineFile.isEmpty() ? "" : "（原始文件已隔离至 " + loadQuarantineFile + "）")));
            warnTv.setTextSize(12.5f);
            warnTv.setTextColor(G.WARN);
            warnBox.addView(warnTv);
            listCard.addView(warnBox);
            View hair = new View(this);
            hair.setBackgroundColor(G.LINE);
            listCard.addView(hair, new LinearLayout.LayoutParams(-1, 1));
        }

        if (items.isEmpty()) {
            TextView empty = new TextView(this);
            String emptyText;
            if (globalMode && filterMode == FILTER_PENDING && doneCount > 0) {
                emptyText = "全部作业都已完成，干得漂亮。可切换到「已完成」回看记录。";
            } else if (globalMode && filterMode == FILTER_DONE) {
                emptyText = "还没有已完成的作业记录。";
            } else {
                emptyText = "暂无作业或待办。设好截止日期后，会在截止前一天晚上与当天早晨提醒，并在桌面小组件提示。";
            }
            empty.setText(emptyText);
            empty.setTextSize(13f);
            empty.setTextColor(G.MUTE);
            empty.setPadding(Ui.dp(this, 18), Ui.dp(this, 20), Ui.dp(this, 18), Ui.dp(this, 20));
            listCard.addView(empty);
            return;
        }
        long now = System.currentTimeMillis();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                View hair = new View(this);
                hair.setBackgroundColor(G.LINE);
                listCard.addView(hair, new LinearLayout.LayoutParams(-1, 1));
            }
            listCard.addView(buildItemRow(items.get(i), now));
        }
    }

    private View buildItemRow(CourseTodo.Item item, long now) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12));

        // 全局模式：顶部显示所属课程色圆点 + 课程名标签
        if (globalMode) {
            LinearLayout courseTagRow = new LinearLayout(this);
            courseTagRow.setOrientation(LinearLayout.HORIZONTAL);
            courseTagRow.setGravity(Gravity.CENTER_VERTICAL);
            courseTagRow.setPadding(Ui.dp(this, 24), 0, 0, Ui.dp(this, 4));

            Integer matchedColor = courseColors.get(item.courseKey);
            int dotColor = item.done ? G.MUTE : (matchedColor != null ? matchedColor : G.SUB);
            View dot = new View(this);
            GradientDrawable dbg = new GradientDrawable();
            dbg.setShape(GradientDrawable.OVAL);
            dbg.setColor(dotColor);
            dot.setBackground(dbg);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(Ui.dp(this, 6), Ui.dp(this, 6));
            dlp.rightMargin = Ui.dp(this, 6);
            courseTagRow.addView(dot, dlp);

            TextView cname = new TextView(this);
            cname.setText(item.courseName.isEmpty() ? "通用待办" : item.courseName);
            cname.setTextSize(11.5f);
            cname.setTypeface(Typeface.DEFAULT_BOLD);
            cname.setTextColor(dotColor);
            courseTagRow.addView(cname);
            box.addView(courseTagRow);
        }

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView check = new TextView(this);
        check.setText(item.done ? "■ " : "□ ");
        check.setTypeface(Typeface.MONOSPACE);
        check.setTextColor(item.done ? G.MUTE : G.alarm());
        check.setTextSize(16f);
        check.setPadding(0, 0, Ui.dp(this, 4), 0);
        top.addView(check);

        TextView titleTv = new TextView(this);
        titleTv.setText(item.title);
        titleTv.setTextSize(15f);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setTextColor(item.done ? G.MUTE : G.INK);
        if (item.done) titleTv.setPaintFlags(titleTv.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
        top.addView(titleTv, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView addPic = new TextView(this);
        addPic.setText("＋图");
        addPic.setTypeface(Typeface.MONOSPACE);
        addPic.setTextSize(11.5f);
        addPic.setTextColor(G.SUB);
        addPic.setContentDescription("添加图片附件");
        addPic.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        addPic.setBackgroundResource(Ui.selectable(this, false));
        addPic.setOnClickListener(v -> showAttachDialog(item.id));
        GaugeMotion.attachPress(addPic, GaugeMotion.PRESS_CHIP);
        top.addView(addPic);

        TextView del = new TextView(this);
        del.setText("×");
        del.setTextSize(20f);
        del.setTextColor(G.MUTE);
        del.setContentDescription("删除待办");
        del.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4));
        del.setBackgroundResource(Ui.selectable(this, true));
        del.setOnClickListener(v -> deleteItemWithUndo(item));
        GaugeMotion.attachPress(del, GaugeMotion.PRESS_ICON);
        top.addView(del);

        top.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            CourseTodoStore.MutateResult res = CourseTodoStore.mutate(this, latest -> latest.toggle(item.id));
            if (!res.saved) {
                GaugeNotice.showLong(this, "保存完成状态失败，已恢复原状态，请重试");
                return;
            }
            book = res.book;
            rescheduleAll();
            boolean nowDone = !item.done;
            check.setText(nowDone ? "■ " : "□ ");
            check.setTextColor(nowDone ? G.MUTE : G.alarm());
            GaugeMotion.pop(check, 0.80f);
            if (globalMode && filterMode != FILTER_ALL && GaugeMotion.enabled()) {
                box.animate().alpha(0.25f).setDuration(120L).setInterpolator(GaugeMotion.EASE_EXIT)
                        .withEndAction(this::renderList).start();
            } else {
                renderList();
            }
        });
        box.addView(top);

        String dueText = CourseTodo.dueLabel(item, now);
        if (!dueText.isEmpty()) {
            TextView dueTv = new TextView(this);
            dueTv.setText(dueText);
            dueTv.setTypeface(Typeface.MONOSPACE);
            dueTv.setTextSize(11.5f);
            int days = CourseTodo.daysUntilDue(item, now);
            boolean urgent = !item.done && days <= 1 && days != Integer.MAX_VALUE;
            dueTv.setTextColor(item.done ? G.MUTE : (urgent ? G.alarm() : G.SUB));
            dueTv.setPadding(Ui.dp(this, 24), Ui.dp(this, 4), 0, 0);
            box.addView(dueTv);
        }

        if (!item.note.isEmpty()) {
            TextView noteTv = new TextView(this);
            noteTv.setText(item.note);
            noteTv.setTextSize(13f);
            noteTv.setTextColor(item.done ? G.MUTE : G.SUB);
            noteTv.setPadding(Ui.dp(this, 24), Ui.dp(this, 4), 0, 0);
            box.addView(noteTv);
        }

        if (!item.photos.isEmpty()) {
            HorizontalScrollView hsv = new HorizontalScrollView(this);
            hsv.setHorizontalScrollBarEnabled(false);
            LinearLayout strip = new LinearLayout(this);
            strip.setOrientation(LinearLayout.HORIZONTAL);
            strip.setPadding(Ui.dp(this, 24), Ui.dp(this, 8), 0, 0);
            List<String> photosCopy = new ArrayList<>(item.photos);
            for (int i = 0; i < photosCopy.size(); i++) {
                final int idx = i;
                strip.addView(thumbView(photosCopy, idx, fn -> deletePhotoWithUndo(item.id, fn)));
            }
            hsv.addView(strip);
            box.addView(hsv, new LinearLayout.LayoutParams(-1, -2));
        }

        return box;
    }

    /** 立即删除待办并提供底部「撤销」条；仅当写入成功且 Snackbar 关闭时未被重新引用才物理删图。 */
    private void deleteItemWithUndo(CourseTodo.Item item) {
        final CourseTodo.Item[] removedHolder = new CourseTodo.Item[1];
        final int[] rawIndexHolder = new int[]{-1};
        CourseTodoStore.MutateResult res = CourseTodoStore.mutate(this, latest -> {
            CourseTodo.Item cur = latest.findById(item.id);
            if (cur == null) return false;
            rawIndexHolder[0] = latest.items.indexOf(cur);
            removedHolder[0] = cur;
            return latest.remove(item.id);
        });
        if (!res.saved) {
            GaugeNotice.showLong(this, "删除保存失败，已保留该待办");
            return;
        }
        book = res.book;
        if (!res.changed || removedHolder[0] == null) {
            renderList();
            return;
        }
        CourseTodo.Item snapshotItem = removedHolder[0];
        int rawIndex = rawIndexHolder[0];
        List<String> orphanedPhotos = new ArrayList<>(snapshotItem.photos);
        rescheduleAll();
        renderList();

        GaugeNotice.showUndo(this, "已删除「" + snapshotItem.title + "」", "撤销", () -> {
            CourseTodoStore.MutateResult undoRes = CourseTodoStore.mutate(this, latest -> {
                if (latest.findById(snapshotItem.id) != null) return false;
                latest.restoreItem(snapshotItem, rawIndex);
                return true;
            });
            if (!undoRes.saved) {
                GaugeNotice.showLong(this, "撤销保存失败");
                return;
            }
            book = undoRes.book;
            rescheduleAll();
            renderList();
        }, () -> {
            for (String ph : orphanedPhotos) deletePhotoIfUnused(ph);
        });
    }

    /** 立即移除附图并提供「撤销」，避免手滑删掉黑板/习题照片。 */
    private void deletePhotoWithUndo(String itemId, String filename) {
        CourseTodoStore.MutateResult res = CourseTodoStore.mutate(this,
                latest -> latest.removePhoto(itemId, filename));
        if (!res.saved) {
            GaugeNotice.showLong(this, "移除附图保存失败，已保留原图");
            return;
        }
        book = res.book;
        renderList();
        if (!res.changed) return;

        GaugeNotice.showUndo(this, "已移除附图", "撤销", () -> {
            CourseTodoStore.MutateResult undoRes = CourseTodoStore.mutate(this,
                    latest -> latest.addPhoto(itemId, filename));
            if (!undoRes.saved) {
                GaugeNotice.showLong(this, "撤销保存失败");
                return;
            }
            book = undoRes.book;
            renderList();
        }, () -> deletePhotoIfUnused(filename));
    }

    private void deletePhotoIfUnused(String filename) {
        if (filename == null || filename.isEmpty()) return;
        if (draftPhotos.contains(filename)) return;
        thumbCache.remove(filename);
        Context app = getApplicationContext();
        Bg.run(() -> CourseTodoStore.deletePhotoIfUnused(app, filename));
    }

    private View thumbView(List<String> allPhotos, int index, TodoPhotoViewerDialog.OnDeletePhoto onDelete) {
        String filename = allPhotos.get(index);
        int size = Ui.dp(this, 68);
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.dp(this, G.SMALL_RADIUS));
        bg.setColor(G.CHIP);
        bg.setStroke(1, G.LINE);
        iv.setBackground(bg);
        iv.setClipToOutline(true);
        iv.setTag(filename);
        Bitmap cached = thumbCache.get(filename);
        if (cached != null && !cached.isRecycled()) {
            iv.setImageBitmap(cached);
        } else {
            Context app = getApplicationContext();
            int targetPx = size * 2;
            Bg.io(() -> TodoPhotoStore.decodeThumb(app, filename, targetPx), bmp -> {
                if (bmp == null) return;
                if (isFinishing() || isDestroyed()) {
                    bmp.recycle();
                    return;
                }
                thumbCache.put(filename, bmp);
                if (filename.equals(iv.getTag())) iv.setImageBitmap(bmp);
            });
        }
        iv.setContentDescription("作业图片附件，点击全屏缩放查看");
        iv.setOnClickListener(v -> TodoPhotoViewerDialog.show(this, allPhotos, index, onDelete));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.setMarginEnd(Ui.dp(this, 8));
        iv.setLayoutParams(lp);
        return iv;
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        thumbCache.evictAll();
    }

    @Override
    protected void onDestroy() {
        thumbCache.evictAll();
        super.onDestroy();
    }

    private void showAttachDialog(String itemId) {
        photoTargetItemId = itemId;
        GaugeDialog.pickList(this, "PHOTO · 作业附图", "添加图片",
                new String[]{"拍照（调用系统相机）", "从相册选择"}, -1, which -> {
                    if (which == 0) startTakePhoto();
                    else startPickPhoto();
                });
    }

    private void startPickPhoto() {
        if (photoBusy()) return;
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("image/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        ShareFiles.launch(this, Intent.createChooser(i, "选择作业图片"), REQ_PICK_PHOTO);
    }

    private void startTakePhoto() {
        if (photoBusy()) return;
        // 不声明 CAMERA 权限，直接调用系统相机拍照并回写到应用私有 FileProvider 路径。
        try {
            pendingCaptureFile = new File(TodoPhotoStore.dir(this), TodoPhotoStore.newFilename());
            Uri uri = TodoPhotoStore.uriForCapture(this, pendingCaptureFile);
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT, uri);
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(i, REQ_TAKE_PHOTO);
        } catch (Throwable e) {
            GaugeNotice.showLong(this, "无法打开相机，可改从相册选择图片");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_PHOTO && requestCode != REQ_TAKE_PHOTO) return;
        String target = photoTargetItemId;
        photoTargetItemId = null;
        File capture = requestCode == REQ_TAKE_PHOTO ? pendingCaptureFile : null;
        if (requestCode == REQ_TAKE_PHOTO) pendingCaptureFile = null;
        if (resultCode != RESULT_OK || photoBusy()) {
            if (capture != null) Bg.run(capture::delete);
            return;
        }
        Uri uri = requestCode == REQ_PICK_PHOTO && data != null ? data.getData() : null;
        photoImport.start(getApplicationContext(), target, capture, uri);
    }

    private boolean photoBusy() {
        if (!photoImport.busy) return false;
        GaugeNotice.show(this, "图片处理中，请稍候");
        return true;
    }

    @Override
    protected void onSaveInstanceState(@androidx.annotation.NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString("draft_course", draftCourse);
        if (titleInput != null) outState.putString("draft_title", titleInput.getText().toString());
        if (noteInput != null) outState.putString("draft_note", noteInput.getText().toString());
        outState.putString("draft_due", draftDue);
        outState.putInt("filter_mode", filterMode);
        outState.putInt("selected_week_day_idx", selectedWeekDayIdx);
        outState.putStringArrayList("draft_photos", new ArrayList<>(draftPhotos));
        if (photoTargetItemId != null) outState.putString("photo_target_item_id", photoTargetItemId);
        if (pendingCaptureFile != null) outState.putString("pending_capture_path", pendingCaptureFile.getAbsolutePath());
    }

    private record PhotoResult(File draft, CourseTodo updated, String error) {}

    /** 跨配置变化保留一次导入。只持有应用上下文，按启动时的待办 ID 保存。 */
    public static final class PhotoImport extends androidx.lifecycle.ViewModel {
        private final androidx.lifecycle.MutableLiveData<PhotoResult> result =
                new androidx.lifecycle.MutableLiveData<>();
        private boolean busy;
        private boolean cleared;

        void start(Context context, String target, File capture, Uri uri) {
            Context app = context.getApplicationContext();
            busy = true;
            Bg.io(() -> importPhoto(app, target, capture, uri), value -> {
                if (cleared) discardDraft(value);
                else result.setValue(value);
            });
        }

        @Override protected void onCleared() {
            cleared = true;
            discardDraft(result.getValue());
        }

        private void discardDraft(PhotoResult value) {
            if (value != null && value.draft != null) {
                Bg.run(value.draft::delete);
            }
        }

        private static PhotoResult importPhoto(Context app, String target, File capture, Uri uri) {
            String name;
            if (capture != null) {
                if (!TodoPhotoStore.compressInPlace(capture)) {
                    capture.delete();
                    return new PhotoResult(null, null, "拍照保存失败");
                }
                name = capture.getName();
            } else {
                name = TodoPhotoStore.importFromUri(app, uri);
                if (name == null) return new PhotoResult(null, null, "图片读取失败");
            }
            if (target == null) return new PhotoResult(TodoPhotoStore.fileOf(app, name), null, null);
            CourseTodoStore.MutateResult res = CourseTodoStore.mutate(app,
                    latest -> latest.addPhoto(target, name));
            if (!res.saved || !res.changed) {
                CourseTodoStore.deletePhotoIfUnused(app, name);
                return new PhotoResult(null, null, "附图保存失败，请重试");
            }
            return new PhotoResult(null, res.book, null);
        }
    }

    private void rescheduleAll() {
        ClassReminder.reschedule(this);
        TodoReminder.reschedule(this);
        ClassWidget.updateAll(getApplicationContext());
    }
}
