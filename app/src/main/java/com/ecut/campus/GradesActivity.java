package com.ecut.campus;

import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.ecut.campus.data.Grades;
import com.ecut.campus.data.GradesStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 独立成绩页，从设置首页进入。 */
public class GradesActivity extends AppCompatActivity {

    private Grades currentGrades = new Grades();
    private String selectedSemesterFilter = "ALL";
    private int sortMode = com.ecut.campus.data.GradeSort.DEFAULT;
    private CampusSyncClient activeSync;
    private boolean awaitingLogin;
    private String lastSyncError = "";

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        G.init(this);
        setContentView(R.layout.activity_grades);
        EdgeToEdge.applyContent(this, false);

        View backBtn = findViewById(R.id.btn_grades_back);
        backBtn.setOnClickListener(v -> finish());
        GaugeMotion.attachPress(backBtn, GaugeMotion.PRESS_ICON);

        View exportBtn = findViewById(R.id.btn_export_grades);
        if (exportBtn != null) {
            exportBtn.setOnClickListener(v -> showExportMenu());
            GaugeMotion.attachPress(exportBtn, GaugeMotion.PRESS_BUTTON);
        }
        View syncBtn = findViewById(R.id.btn_sync_grades);
        if (syncBtn != null) {
            syncBtn.setOnClickListener(v -> syncGrades());
            GaugeMotion.attachPress(syncBtn, GaugeMotion.PRESS_BUTTON);
        }
        View emptySyncBtn = findViewById(R.id.btn_empty_sync_grades);
        if (emptySyncBtn != null) {
            emptySyncBtn.setOnClickListener(v -> syncGrades());
            GaugeMotion.attachPress(emptySyncBtn, GaugeMotion.PRESS_BUTTON);
        }

        banner = new SessionBanner(this, this::loginFromBanner);
        ViewGroup root = (ViewGroup) findViewById(R.id.grades_sync_host).getParent();
        LinearLayout.LayoutParams bannerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bannerLp.setMargins(dp(18), 0, dp(18), dp(8));
        root.addView(banner.view(), 2, bannerLp);

        refresh();
    }

    private SessionBanner banner;

    private void updateBanner() {
        if (banner == null) return;
        boolean busy = activeSync != null && activeSync.isRunning();
        banner.update(false, busy, !awaitingLogin);
    }

    /** 提示条「重新登录」：登录完成后 onActivityResult 继续同步成绩。 */
    private void loginFromBanner() {
        if (awaitingLogin || (activeSync != null && activeSync.isRunning())) return;
        awaitingLogin = true;
        refresh();
        WebShellActivity.startManualLoginForSync(this, WebShellActivity.REQ_SDJTU_GRADES, "成绩", null);
    }

    /** 轻量行视图复用池：切学期或切换分数排序时复用已 inflate 的 item_grade_card，避免高年级 80+ 门课反复解析 XML。 */
    private final List<View> gradeRowPool = new ArrayList<>();

    private static final class GradeRowHolder {
        final View divider, bar;
        final TextView tvName, tvMeta, tvScore;
        final LinearLayout tagRow;
        final TextView[] badgePool = new TextView[3];
        final GradientDrawable[] badgeBgs = new GradientDrawable[3];
        int bindToken;
        androidx.dynamicanimation.animation.SpringAnimation rotSpring, sxSpring, sySpring, barSpring;

        void cancelAnimations() {
            bindToken++;
            if (rotSpring != null) { rotSpring.cancel(); rotSpring = null; }
            if (sxSpring != null) { sxSpring.cancel(); sxSpring = null; }
            if (sySpring != null) { sySpring.cancel(); sySpring = null; }
            if (barSpring != null) { barSpring.cancel(); barSpring = null; }
            if (bar != null) {
                bar.setScaleX(1f);
                bar.setPivotX(0f);
            }
            View scoreBox = tvScore == null ? null : (View) tvScore.getParent();
            if (scoreBox != null) {
                scoreBox.animate().cancel();
                scoreBox.setRotationY(0f);
                scoreBox.setScaleX(1f);
                scoreBox.setScaleY(1f);
                scoreBox.setAlpha(1f);
            }
        }

        GradeRowHolder(View row, int dp7, int dp2, int dp4, int dp6) {
            divider = row.findViewById(R.id.grade_row_divider);
            bar = row.findViewById(R.id.grade_color_bar);
            tvName = row.findViewById(R.id.tv_grade_course_name);
            tvMeta = row.findViewById(R.id.tv_grade_course_meta);
            tvScore = row.findViewById(R.id.tv_grade_score_badge);
            tagRow = row.findViewById(R.id.grade_tag_row);
            if (tagRow != null) {
                for (int i = 0; i < badgePool.length; i++) {
                    TextView pill = new TextView(row.getContext());
                    pill.setTextSize(10.5f);
                    pill.setTypeface(Typeface.DEFAULT_BOLD);
                    pill.setSingleLine(true);
                    pill.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    pill.setPadding(dp7, dp2, dp7, dp2);
                    GradientDrawable pbg = new GradientDrawable();
                    pbg.setCornerRadius(dp4);
                    pill.setBackground(pbg);
                    LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    plp.setMarginEnd(dp6);
                    tagRow.addView(pill, plp);
                    badgePool[i] = pill;
                    badgeBgs[i] = pbg;
                }
            }
            row.setTag(this);
        }
    }

    private View acquireGradeRow(LayoutInflater inf, LinearLayout parent) {
        if (!gradeRowPool.isEmpty()) {
            return gradeRowPool.remove(gradeRowPool.size() - 1);
        }
        View row = inf.inflate(R.layout.item_grade_card, parent, false);
        new GradeRowHolder(row, dp(7), dp(2), dp(4), dp(6));
        return row;
    }

    /** 清理教务原始课程名里的多余空格（如「俄语等级课程（口语） （外） (4)」），避免括号被孤立挤到下一行。 */
    private static String displayCourseName(String raw) {
        if (raw == null) return "";
        String s = raw.trim().replaceAll("\\s+", " ");
        s = s.replaceAll("\\s+([（(])", "$1");
        s = s.replaceAll("([）)])\\s+", "$1");
        return s;
    }

    /** 本次打开时已经翻开的新成绩。 */
    private final java.util.Set<String> revealed = new java.util.HashSet<>();

    private void coverScore(TextView tv) {
        tv.setText("翻开");
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        tv.setTextColor(G.INK);
        // 纸张质感封签：暖纸底 + 发丝双线感描边，点击翻开
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(G.GLASS ? 10 : 3));
        bg.setColor(G.PAPER);
        bg.setStroke(Math.max(1, dp(1)), G.INK);
        tv.setBackground(bg);
        tv.setPadding(dp(11), dp(6), dp(11), dp(6));
    }

    /** 翻牌：纸片微抬 + 3D 透视翻转，转到一半换真实分数，再用统一弹簧回正并零重排展开刻度条。 */
    private void flipReveal(GradeRowHolder holder, View box, Runnable showScore, View bar, int barW) {
        if (!GaugeMotion.enabled()) {
            showScore.run();
            ViewGroup.LayoutParams l = bar.getLayoutParams();
            l.width = barW;
            bar.setLayoutParams(l);
            bar.setPivotX(0f);
            bar.setScaleX(1f);
            return;
        }
        final int token = holder.bindToken;
        box.setCameraDistance(9600 * getResources().getDisplayMetrics().density);
        box.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
        box.animate()
                .rotationY(90f)
                .scaleX(1.03f)
                .scaleY(1.03f)
                .alpha(0.86f)
                .setDuration(130L)
                .setInterpolator(new android.view.animation.AccelerateInterpolator(1.3f))
                .withEndAction(() -> {
                    if (holder.bindToken != token) return;
                    showScore.run();
                    box.setRotationY(-88f);
                    box.setAlpha(1f);

                    androidx.dynamicanimation.animation.SpringAnimation rotSpring =
                            new androidx.dynamicanimation.animation.SpringAnimation(
                                    box, androidx.dynamicanimation.animation.DynamicAnimation.ROTATION_Y, 0f);
                    rotSpring.setSpring(GaugeMotion.smooth(0f));
                    holder.rotSpring = rotSpring;
                    rotSpring.start();

                    androidx.dynamicanimation.animation.SpringAnimation sxSpring =
                            new androidx.dynamicanimation.animation.SpringAnimation(
                                    box, androidx.dynamicanimation.animation.DynamicAnimation.SCALE_X, 1f);
                    sxSpring.setSpring(GaugeMotion.snappy(1f));
                    holder.sxSpring = sxSpring;
                    sxSpring.start();

                    androidx.dynamicanimation.animation.SpringAnimation sySpring =
                            new androidx.dynamicanimation.animation.SpringAnimation(
                                    box, androidx.dynamicanimation.animation.DynamicAnimation.SCALE_Y, 1f);
                    sySpring.setSpring(GaugeMotion.snappy(1f));
                    holder.sySpring = sySpring;
                    sySpring.start();

                    // 零重排展开刻度条：宽度只设置一次，后续仅做 GPU scaleX 弹簧动画
                    ViewGroup.LayoutParams l = bar.getLayoutParams();
                    l.width = barW;
                    bar.setLayoutParams(l);
                    bar.setPivotX(0f);
                    bar.setScaleX(0f);
                    androidx.dynamicanimation.animation.SpringAnimation barSpring =
                            new androidx.dynamicanimation.animation.SpringAnimation(
                                    bar, androidx.dynamicanimation.animation.DynamicAnimation.SCALE_X, 1f);
                    barSpring.setSpring(GaugeMotion.gentle(1f));
                    holder.barSpring = barSpring;
                    barSpring.start();
                }).start();
    }

    /** 本次打开时的新成绩完整键（学期|课程标识|考试性质），避免跨学期与正考/补考互相误清。 */
    private final java.util.Set<String> newIds = new java.util.HashSet<>();

    @Override
    protected void onResume() {
        super.onResume();
        reloadNewIds();
        refresh();
    }

    private void reloadNewIds() {
        newIds.clear();
        newIds.addAll(Prefs.newGradeKeys(this));
    }

    private boolean isNewGradeKey(String fullKey, String legacySemKey, String legacyCid) {
        return newIds.contains(fullKey) || newIds.contains(legacySemKey) || newIds.contains(legacyCid);
    }

    /**
     * 只把翻开过的那一条（按 学期|课号|考试性质 精确匹配）从「新成绩」里去掉；全部看完才收掉通知。
     */
    private void markSeen(String fullKey, String legacySemKey, String legacyCid) {
        newIds.remove(fullKey);
        java.util.List<String> keep = new java.util.ArrayList<>();
        for (String k : Prefs.newGradeKeys(this)) {
            if (k.equals(fullKey)) continue;
            if (k.equals(legacySemKey)) {
                newIds.remove(legacySemKey);
                continue;
            }
            if (k.indexOf('|') < 0 && k.equals(legacyCid)) {
                newIds.remove(legacyCid);
                continue;
            }
            keep.add(k);
        }
        Prefs.setNewGradeKeys(this, keep);
        if (keep.isEmpty()) {
            Notify.cancelNewGrades(this);
        }
    }

    private void updateGradeSummary() {
        TextView gpa = findViewById(R.id.tv_gpa_value);
        TextView weighted = findViewById(R.id.tv_weighted_value);
        TextView credits = findViewById(R.id.tv_grades_credit_summary);
        Grades.SemesterGrades selected = null;
        for (Grades.SemesterGrades sem : currentGrades.semesters) {
            if (!"ALL".equals(selectedSemesterFilter)) {
                if (!selectedSemesterFilter.equals(sem.id)) continue;
                selected = sem;
            }
            for (Grades.CourseGrade cg : sem.courses) {
                String id = cg.code == null || cg.code.isEmpty() ? cg.name : cg.code;
                String key = com.ecut.campus.data.GradeDiff.key(sem.id, cg);
                if (!revealed.contains(key) && isNewGradeKey(key,
                        com.ecut.campus.data.GradeDiff.legacyKey(sem.id, cg), id)) {
                    GaugeMotion.resetNumber(gpa);
                    GaugeMotion.resetNumber(weighted);
                    gpa.setText("•••");
                    weighted.setText("•••");
                    credits.setText("翻开本范围内的新成绩后显示统计");
                    return;
                }
            }
        }
        Grades.Summary all = currentGrades.summary;
        GaugeMotion.animateNumber(gpa, selected == null ? all.gpa : selected.gpa, "%.2f");
        GaugeMotion.animateNumber(weighted, selected == null ? all.weightedScore : selected.weightedScore, "%.1f");
        credits.setText(selected == null
                ? String.format(Locale.US, "%.1f 学分 · %d 门通过", all.totalCredit, all.passedCount)
                : String.format(Locale.US, "%.1f 学分 · %d 门课程", selected.totalCredit, selected.courses.size()));
    }

    private void refresh() {
        updateBanner();
        reloadNewIds();
        currentGrades = GradesStore.load(this);
        currentGrades.recomputeAll();

        // 在渲染胶囊与筛选列表之前先校验当前选中学期是否仍然存在，避免消失后闪现空页面
        if (!"ALL".equals(selectedSemesterFilter)) {
            boolean found = false;
            for (Grades.SemesterGrades s : currentGrades.semesters) {
                if (selectedSemesterFilter.equals(s.id)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                selectedSemesterFilter = "ALL";
            }
        }

        LinearLayout pillBox = findViewById(R.id.semester_pill_container);
        if (pillBox != null) {
            List<String> semIds = new ArrayList<>();
            List<String> semLabels = new ArrayList<>();
            semIds.add("ALL");
            semLabels.add("全部学期");
            for (Grades.SemesterGrades sem : currentGrades.semesters) {
                semIds.add(sem.id);
                semLabels.add(formatShortSemester(sem.id));
            }
            com.ecut.campus.view.GaugeTabStrip strip;
            if (pillBox.getChildCount() == 1 && pillBox.getChildAt(0) instanceof com.ecut.campus.view.GaugeTabStrip) {
                strip = (com.ecut.campus.view.GaugeTabStrip) pillBox.getChildAt(0);
            } else {
                pillBox.removeAllViews();
                strip = new com.ecut.campus.view.GaugeTabStrip(this);
                pillBox.addView(strip, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            strip.bind(semIds, semLabels, selectedSemesterFilter, semId -> {
                selectedSemesterFilter = semId;
                refresh();
            });
        }

        TextView tvScopeTag = findViewById(R.id.tv_grades_scope_tag);
        TextView tvSubtitle = findViewById(R.id.tv_grades_subtitle);

        if (tvSubtitle != null) {
            if (Prefs.isGradesDemo(this)) {
                tvSubtitle.setText("演示数据 · 仅用于预览界面，不代表真实成绩");
            } else {
                long syncedAt = Prefs.gradesSyncedAt(this);
                if (syncedAt <= 0L) {
                    syncedAt = com.ecut.campus.data.SyncTimeFormat.parseIsoMillis(currentGrades.updatedAt);
                }
                String syncLabel = com.ecut.campus.data.SyncTimeFormat.formatLabel(
                        syncedAt, System.currentTimeMillis());
                String base = currentGrades.totalCourseCount() + " 门课程 · "
                        + currentGrades.semesters.size() + " 个学期 · " + syncLabel;
                if (!lastSyncError.isEmpty() && currentGrades.totalCourseCount() > 0) {
                    tvSubtitle.setText(tvSubtitle.getContext().getString(R.string.text_grades_activity_tv_subtitle, base));
                } else {
                    tvSubtitle.setText(base);
                }
            }
        }

        List<Grades.CourseGrade> displayCourses = new ArrayList<>();
        java.util.IdentityHashMap<Grades.CourseGrade, String> semOfCourse = new java.util.IdentityHashMap<>();
        if ("ALL".equals(selectedSemesterFilter)) {
            for (Grades.SemesterGrades s : currentGrades.semesters) {
                for (Grades.CourseGrade cg : s.courses) {
                    displayCourses.add(cg);
                    semOfCourse.put(cg, s.id);
                }
            }
            if (tvScopeTag != null) tvScopeTag.setText("全部学期");
        } else {
            Grades.SemesterGrades matched = null;
            for (Grades.SemesterGrades s : currentGrades.semesters) {
                if (selectedSemesterFilter.equals(s.id)) {
                    matched = s;
                    break;
                }
            }
            if (matched != null) {
                matched.recompute();
                for (Grades.CourseGrade cg : matched.courses) {
                    displayCourses.add(cg);
                    semOfCourse.put(cg, matched.id);
                }
                if (tvScopeTag != null) tvScopeTag.setText(formatShortSemester(matched.id));
            } else {
                selectedSemesterFilter = "ALL";
            }
        }

        updateGradeSummary();
        View emptyCard = findViewById(R.id.empty_grades_card);
        View skeleton = findViewById(R.id.grades_skeleton);
        boolean syncing = activeSync != null && activeSync.isRunning();
        boolean busy = syncing || awaitingLogin;
        View exportBtn = findViewById(R.id.btn_export_grades);
        if (exportBtn != null) {
            exportBtn.setVisibility(displayCourses.isEmpty() ? View.GONE : View.VISIBLE);
        }
        TextView syncBtn = findViewById(R.id.btn_sync_grades);
        if (syncBtn != null) {
            syncBtn.setEnabled(!busy);
            syncBtn.setText(syncing ? "同步中…" : "同步");
        }
        TextView emptySyncBtn = findViewById(R.id.btn_empty_sync_grades);
        if (emptySyncBtn != null) {
            emptySyncBtn.setEnabled(!busy);
            emptySyncBtn.setText(syncing ? "同步中…" : (lastSyncError.isEmpty() ? "同步成绩" : "重试同步"));
        }
        TextView emptyTitle = findViewById(R.id.tv_empty_grades_title);
        TextView emptySub = findViewById(R.id.tv_empty_grades_sub);
        if (emptyTitle != null && emptySub != null) {
            if (!lastSyncError.isEmpty()) {
                emptyTitle.setText("成绩同步失败");
                emptySub.setText(lastSyncError);
            } else {
                emptyTitle.setText("暂无本地成绩档案");
                emptySub.setText("点「同步」获取成绩。可在设置中保存统一门户账号，登录过期后自动重新登录。");
            }
        }
        if (skeleton != null) {
            GaugeMotion.fadeVisibility(skeleton, syncing && displayCourses.isEmpty());
        }
        if (emptyCard != null) {
            GaugeMotion.fadeVisibility(emptyCard, displayCourses.isEmpty() && !syncing);
        }
        com.ecut.campus.view.InkEmptyView emptyArt = findViewById(R.id.empty_grades_illustration);
        if (emptyArt != null) emptyArt.setKind(com.ecut.campus.view.InkEmptyView.KIND_GRADES);

        com.ecut.campus.view.GpaGaugeChartView chart = findViewById(R.id.gpa_gauge_chart);
        if (chart != null) {
            List<com.ecut.campus.view.GpaGaugeChartView.Point> pts = new ArrayList<>();
            // 学期列表是倒序的（新学期在前），趋势图按时间从左到右正序展示
            for (int i = currentGrades.semesters.size() - 1; i >= 0; i--) {
                Grades.SemesterGrades s = currentGrades.semesters.get(i);
                s.recompute();
                if (s.courses.isEmpty()) continue;
                pts.add(new com.ecut.campus.view.GpaGaugeChartView.Point(
                        s.id, formatShortSemester(s.id), s.gpa));
            }
            chart.setData(pts, selectedSemesterFilter);
            chart.setOnPointSelectListener(semId -> {
                selectedSemesterFilter = semId.equals(selectedSemesterFilter) ? "ALL" : semId;
                refresh();
            });
        }

        LinearLayout listBox = findViewById(R.id.grades_list_container);
        View sortHeader = findViewById(R.id.grades_sort_header);
        View listCard = findViewById(R.id.card_grades_list);
        if (sortHeader != null) sortHeader.setVisibility(displayCourses.isEmpty() ? View.GONE : View.VISIBLE);
        if (listCard != null) listCard.setVisibility(displayCourses.isEmpty() ? View.GONE : View.VISIBLE);
        renderSortBar();
        if (listBox == null) return;
        for (int i = 0; i < listBox.getChildCount(); i++) {
            View child = listBox.getChildAt(i);
            if (child.getTag() instanceof GradeRowHolder) {
                ((GradeRowHolder) child.getTag()).cancelAnimations();
                child.setOnClickListener(null);
                child.setClickable(false);
                gradeRowPool.add(child);
            }
        }
        listBox.removeAllViews();

        List<Grades.CourseGrade> sortedCourses = com.ecut.campus.data.GradeSort.sorted(displayCourses, sortMode);

        LayoutInflater inf = LayoutInflater.from(this);
        int idx = 0;
        int totalShown = sortedCourses.size();
        for (Grades.CourseGrade cg : sortedCourses) {
            idx++;
            View row = acquireGradeRow(inf, listBox);
            GradeRowHolder h = (GradeRowHolder) row.getTag();
            h.cancelAnimations();
            if (h.divider != null) h.divider.setVisibility(idx == totalShown ? View.GONE : View.VISIBLE);
            View bar = h.bar;
            TextView tvName = h.tvName;
            TextView tvMeta = h.tvMeta;
            TextView tvScore = h.tvScore;

            String cid = cg.code == null || cg.code.isEmpty() ? cg.name : cg.code;
            String semIdForKey = semOfCourse.get(cg);
            String fullKey = com.ecut.campus.data.GradeDiff.key(semIdForKey, cg);
            String legacySemKey = com.ecut.campus.data.GradeDiff.legacyKey(semIdForKey, cg);
            boolean isNew = isNewGradeKey(fullKey, legacySemKey, cid);
            String cleanName = displayCourseName(cg.name);
            if (isNew) {
                android.text.SpannableString sp = new android.text.SpannableString("● " + cleanName);
                sp.setSpan(new android.text.style.ForegroundColorSpan(G.alarm()), 0, 1, 0);
                tvName.setText(sp);
            } else {
                tvName.setText(cleanName);
            }

            // 次行紧凑等宽元数据：课号 · 学期（全部学期时） · 学分（与培养方案保持一致节奏）
            String creditText = com.ecut.campus.data.SdjtuStudyFormat.formatCredit(cg.credit);
            List<String> metaParts = new ArrayList<>(3);
            if (cg.code != null && !cg.code.trim().isEmpty()) metaParts.add(cg.code.trim());
            if ("ALL".equals(selectedSemesterFilter)) {
                String semId = semOfCourse.get(cg);
                if (semId != null && !semId.isEmpty()) metaParts.add(semId);
            }
            metaParts.add(creditText + " 学分");
            tvMeta.setText(android.text.TextUtils.join(" · ", metaParts));

            Grades.DisplayStatus dispStatus = Grades.classifyStatus(cg);
            boolean neutralStatus = dispStatus == Grades.DisplayStatus.DEFERRED
                    || dispStatus == Grades.DisplayStatus.PENDING;
            boolean failed = dispStatus == Grades.DisplayStatus.FAILED
                    || dispStatus == Grades.DisplayStatus.ABSENT;
            double v = cg.scoreValue != null ? cg.scoreValue
                    : (neutralStatus ? 0.0 : (cg.isPassed ? 85.0 : 50.0));
            int ink = neutralStatus ? G.SUB : (failed ? G.alarm() : G.INK);
            boolean covered = isNew && !revealed.contains(fullKey);

            String gpText = cg.gradePoint != null ? String.format(Locale.US, "%.2f", cg.gradePoint) : "";
            String nature = cg.nature == null ? "" : cg.nature.trim();
            final String extraTag;
            if (cg.examType != null && !cg.examType.trim().isEmpty() && !cg.examType.trim().equals(nature)) {
                extraTag = cg.examType.trim();
            } else if (cg.category != null && !cg.category.trim().isEmpty() && !cg.category.trim().equals(nature)) {
                extraTag = cg.category.trim();
            } else {
                extraTag = "";
            }

            // 胶囊行绑定（未翻开的新成绩先遮蔽绩点/通过态；缓考与待公布采用中性状态标签，不误标未通过）
            java.util.function.Consumer<Boolean> bindTags = isCovered -> {
                if (h.tagRow == null) return;
                List<String> texts = new ArrayList<>(3);
                List<Integer> bgs = new ArrayList<>(3);
                List<Integer> fgs = new ArrayList<>(3);
                List<Boolean> monos = new ArrayList<>(3);

                if (isCovered) {
                    texts.add("新成绩 · 待翻开");
                    bgs.add(G.CHIP);
                    fgs.add(G.SUB);
                    monos.add(false);
                } else if (neutralStatus) {
                    texts.add(Grades.statusLabel(cg));
                    bgs.add(G.CHIP);
                    fgs.add(G.SUB);
                    monos.add(false);
                } else if (failed) {
                    String stLbl = Grades.statusLabel(cg);
                    texts.add(gpText.isEmpty() ? stLbl : stLbl + " · 绩点 " + gpText);
                    bgs.add(SdjtuStudyRoomsRenderer.warnChipBg());
                    fgs.add(SdjtuStudyRoomsRenderer.warnChipFg());
                    monos.add(!gpText.isEmpty());
                } else {
                    String passLbl = dispStatus == Grades.DisplayStatus.EXEMPT ? "免修" : "已通过";
                    texts.add(gpText.isEmpty() ? passLbl : "绩点 " + gpText);
                    bgs.add(SdjtuStudyRoomsRenderer.freeChipBg());
                    fgs.add(SdjtuStudyRoomsRenderer.freeChipFg());
                    monos.add(!gpText.isEmpty());
                }

                if (!nature.isEmpty() && texts.size() < h.badgePool.length) {
                    texts.add(nature);
                    bgs.add(G.CHIP);
                    fgs.add(G.SUB);
                    monos.add(false);
                }
                if (!extraTag.isEmpty() && texts.size() < h.badgePool.length) {
                    texts.add(extraTag);
                    bgs.add(G.CHIP);
                    fgs.add(G.SUB);
                    monos.add(false);
                }

                h.tagRow.setVisibility(texts.isEmpty() ? View.GONE : View.VISIBLE);
                for (int i = 0; i < h.badgePool.length; i++) {
                    if (i < texts.size()) {
                        h.badgePool[i].setVisibility(View.VISIBLE);
                        h.badgePool[i].setText(texts.get(i));
                        h.badgePool[i].setTextColor(fgs.get(i));
                        h.badgePool[i].setTypeface(monos.get(i)
                                ? Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                                : Typeface.DEFAULT_BOLD);
                        h.badgeBgs[i].setColor(bgs.get(i));
                    } else {
                        h.badgePool[i].setVisibility(View.GONE);
                    }
                }
            };

            // 数字分数用 22sp 等宽粗体，文字成绩（优秀/合格/不及格）用 15sp 等宽粗体，右侧严格对齐
            boolean numeric = cg.score != null && cg.score.matches("[0-9.]+");
            int barW = Math.round(dp(56) * (float) Math.max(0.0, Math.min(100.0, v)) / 100f);
            Runnable showScore = () -> {
                tvScore.setText(cg.score);
                tvScore.setTextColor(ink);
                tvScore.setTextSize(numeric ? 22f : 15f);
                tvScore.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
                tvScore.setBackground(null);
                tvScore.setPadding(0, 0, 0, 0);
                bar.setBackgroundColor(ink);
                bindTags.accept(false);
            };
            ViewGroup.LayoutParams lp = bar.getLayoutParams();
            if (covered) {
                // 新成绩先盖着：点一下直接翻开分数
                coverScore(tvScore);
                bindTags.accept(true);
                lp.width = 0;
                bar.setLayoutParams(lp);
                row.setOnClickListener(rv -> {
                    if (revealed.contains(fullKey)) return;
                    revealed.add(fullKey);
                    markSeen(fullKey, legacySemKey, cid);
                    flipReveal(h, (View) tvScore.getParent(), () -> {
                        showScore.run();
                        updateGradeSummary();
                    }, bar, barW);
                });
            } else {
                row.setOnClickListener(null);
                row.setClickable(false);
                showScore.run();
                lp.width = barW;
                bar.setLayoutParams(lp);
            }

            listBox.addView(row);
        }
    }

    /** 分数排序栏：默认 / 分数↓ / 分数↑（弹性滑块无缝切换）。 */
    private void renderSortBar() {
        LinearLayout bar = findViewById(R.id.grades_sort_bar);
        if (bar == null) return;
        String[] labels = {"默认", "分数 ↓", "分数 ↑"};
        int[] modes = {
                com.ecut.campus.data.GradeSort.DEFAULT,
                com.ecut.campus.data.GradeSort.SCORE_DESC,
                com.ecut.campus.data.GradeSort.SCORE_ASC
        };
        int selectedIdx = 0;
        for (int i = 0; i < modes.length; i++) {
            if (modes[i] == sortMode) { selectedIdx = i; break; }
        }
        com.ecut.campus.view.GaugeSegmentBar seg;
        if (bar.getChildCount() == 1 && bar.getChildAt(0) instanceof com.ecut.campus.view.GaugeSegmentBar) {
            seg = (com.ecut.campus.view.GaugeSegmentBar) bar.getChildAt(0);
        } else {
            bar.removeAllViews();
            bar.setBackground(null);
            bar.setPadding(0, 0, 0, 0);
            seg = new com.ecut.campus.view.GaugeSegmentBar(this);
            seg.setStyle(11.5f, false, false, 9);
            bar.addView(seg, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        seg.setItems(labels, selectedIdx, (v, idx) -> {
            if (sortMode == modes[idx]) return;
            sortMode = modes[idx];
            refresh();
        });
    }

    private String formatShortSemester(String id) {
        if (id == null || id.isEmpty()) return "未知学期";
        String[] p = id.split("-");
        if (p.length >= 3 && p[0].length() == 4 && p[1].length() == 4) {
            return p[0].substring(2) + "-" + p[1].substring(2) + "(" + p[2] + ")";
        }
        return id;
    }

    private void showExportMenu() {
        if (currentGrades == null || currentGrades.totalCourseCount() == 0) {
            GaugeNotice.show(this, "暂无成绩可导出");
            return;
        }
        String scope = com.ecut.campus.data.GradesExporter.scopeLabel(currentGrades, selectedSemesterFilter);
        double shownGpa = currentGrades.summary.gpa;
        if (!"ALL".equals(selectedSemesterFilter)) {
            for (Grades.SemesterGrades s : currentGrades.semesters) {
                if (selectedSemesterFilter.equals(s.id)) {
                    s.recompute();
                    shownGpa = s.gpa;
                    break;
                }
            }
        }
        String nowText = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
                .format(new java.util.Date());
        String dateStamp = new java.text.SimpleDateFormat("yyyyMMdd", Locale.US)
                .format(new java.util.Date());
        String subject = "学业成绩单 · " + scope + "（GPA " + String.format(Locale.US, "%.2f", shownGpa) + "）";
        byte[] xlsx = com.ecut.campus.data.GradesExporter.toXlsx(
                currentGrades, selectedSemesterFilter, sortMode, nowText);
        if (xlsx.length == 0) {
            GaugeNotice.show(this, "当前范围内暂无成绩可导出");
            return;
        }
        try {
            String fileName = com.ecut.campus.data.GradesExporter.suggestedFileName(
                    selectedSemesterFilter, "xlsx", dateStamp);
            java.io.File out = ShareFiles.exportFile(this, fileName);
            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) {
                fos.write(xlsx);
            }
            ShareFiles.send(this, out, com.ecut.campus.data.GradesExporter.MIME_XLSX, subject, "分享学业成绩（Excel）");
        } catch (Exception e) {
            GaugeNotice.showLong(this, "导出失败：" + e.getMessage());
        }
    }

    private void syncGrades() {
        syncGrades(true);
    }

    private void syncGrades(boolean allowLoginRedirect) {
        if ((activeSync != null && activeSync.isRunning()) || awaitingLogin) {
            GaugeNotice.show(this, "正在同步，请稍候");
            return;
        }
        if (allowLoginRedirect && WebShellActivity.needsManualLoginFirst(this)) {
            awaitingLogin = true;
            refresh();
            WebShellActivity.startManualLoginForSync(this, WebShellActivity.REQ_SDJTU_GRADES, "成绩", null);
            return;
        }
        lastSyncError = "";
        boolean autoLogin = !Prefs.hasPortalSession(this) || Prefs.sessionExpired(this);
        GaugeNotice.show(this, autoLogin ? "正在自动登录并同步成绩…" : "正在同步成绩…");
        activeSync = CampusSyncClient.startLazy(this, this::newWebViewForSync, CampusSyncClient.Kind.GRADES,
                new CampusSyncClient.Callback() {
                    @Override
                    public void onSuccess(int count) {
                        activeSync = null;
                        lastSyncError = "";
                        // 同步带来的全新或变更未读键应重新保持遮挡待翻开（保留本次未变且已手动翻开的记录）
                        for (String freshKey : Prefs.newGradeKeys(GradesActivity.this)) {
                            revealed.remove(freshKey);
                        }
                        reloadNewIds();
                        refresh();
                        GaugeNotice.show(GradesActivity.this, "成绩已更新：" + count + " 门");
                    }

                    @Override
                    public void onLoginRequired(String message) {
                        activeSync = null;
                        lastSyncError = message == null ? "教务登录已失效，请重新登录" : message;
                        if (allowLoginRedirect) {
                            awaitingLogin = true;
                            refresh();
                            WebShellActivity.startManualLoginForSync(GradesActivity.this,
                                    WebShellActivity.REQ_SDJTU_GRADES, "成绩", message);
                        } else {
                            refresh();
                            WebShellActivity.offerSdjtuLogin(GradesActivity.this, CampusSyncClient.Kind.GRADES, message);
                        }
                    }

                    @Override
                    public void onFailure(String message) {
                        activeSync = null;
                        lastSyncError = message == null || message.isEmpty() ? "请稍后重试" : message;
                        refresh();
                        DiagLog.failDialog(GradesActivity.this, "成绩没同步成功", message);
                    }

                    @Override
                    public void onSuperseded() {
                        activeSync = null;
                        lastSyncError = "";
                        reloadNewIds();
                        refresh();
                    }
                });
        refresh();
    }

    @Nullable
    private WebView newWebViewForSync() {
        if (isFinishing() || isDestroyed()) return null;
        ViewGroup host = findViewById(R.id.grades_sync_host);
        if (host == null) return null;
        WebView view = new WebView(this);
        view.setLayoutParams(new ViewGroup.LayoutParams(1, 1));
        view.setAlpha(0f);
        host.addView(view);
        return view;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == WebShellActivity.REQ_SDJTU_GRADES) {
            awaitingLogin = false;
            if (resultCode == RESULT_OK) {
                syncGrades(false);
            } else {
                refresh();
                GaugeNotice.show(this, "登录已取消，可重新点击同步");
            }
        }
    }

    @Override
    protected void onDestroy() {
        if (activeSync != null) {
            activeSync.cancel();
            activeSync = null;
        }
        super.onDestroy();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
