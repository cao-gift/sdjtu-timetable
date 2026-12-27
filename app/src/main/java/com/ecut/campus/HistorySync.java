package com.ecut.campus;

import android.app.Dialog;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.ecut.campus.data.Grades;
import com.ecut.campus.data.GradesStore;

import java.util.List;

/** 历史学期课表同步（从 MainActivity 拆出）：按成绩覆盖的学年逐个学期串行拉取写入归档，带实时进度卡与中途取消。 */
final class HistorySync {

    static final int MAX_TERM = 2;

    private final MainActivity a;

    HistorySync(MainActivity a) {
        this.a = a;
    }

    private int historyCursorYear;
    private int historyCursorTerm;
    private int historyEndYear;
    private int historyEndTerm;
    private int totalPlanned;
    private int completedCount;
    private int savedCount;
    private int skippedCount;
    private boolean cancelled;

    private Dialog progressDialog;
    private TextView progressStepTv, progressStatsTv;
    private View progressFill;
    private FrameLayout progressTrack;

    /**
     * 历史学期同步：按成绩页覆盖的学年范围，把该生所有学期课表拉到归档。
     * 当前学期保持 active 不变，历史学期只进归档。
     */
    void start() {
        if (a.activeSync != null && a.activeSync.isRunning()) {
            GaugeNotice.show(a, "正在同步，请稍候");
            return;
        }
        Grades grades = GradesStore.load(a);
        if (grades.semesters.isEmpty()) {
            GaugeNotice.show(a, "先同步一次成绩，才知道要拉取哪些学年");
            return;
        }
        int startYear = earliestGradeYear(grades);
        java.util.Calendar cal = java.util.Calendar.getInstance();
        int thisYear = cal.get(java.util.Calendar.YEAR);
        int month = cal.get(java.util.Calendar.MONTH) + 1;
        int endYear = currentFallYear(thisYear, month);
        int endTerm = currentEndTerm(month);
        if (startYear < 0 || startYear > endYear) {
            GaugeNotice.show(a, "无法识别学年范围");
            return;
        }
        List<String> plan = plannedTerms(startYear, thisYear, month);
        if (plan.isEmpty()) {
            GaugeNotice.show(a, "没有可同步的历史学期");
            return;
        }

        GaugeDialog.confirm(a, "ARCHIVE · 历史学期", "同步历史学期课表",
                "将按成绩记录从 " + startYear + " 级第一学期拉到 "
                        + endYear + "-" + (endYear + 1) + " 第" + endTerm + "学期（共 " + plan.size() + " 个学期），"
                        + "仅校验学期标识匹配后写入归档，当前激活学期不受影响。",
                "开始同步", false,
                () -> syncSemesterRange(startYear, endYear, endTerm, 1, plan.size()));
    }

    static int currentFallYear(int year, int month) {
        return month >= 7 ? year : year - 1;
    }

    /** 7–12 月及次年 1 月为第 1 学期，2–6 月为第 2 学期。 */
    static int currentEndTerm(int month) {
        return (month >= 2 && month <= 6) ? 2 : 1;
    }

    static String currentTermId(int year, int month) {
        int fall = currentFallYear(year, month);
        return fall + "-" + (fall + 1) + "-" + currentEndTerm(month);
    }

    static boolean hasMore(int cursorYear, int cursorTerm, int endYear, int endTerm) {
        return cursorYear < endYear || (cursorYear == endYear && cursorTerm <= endTerm);
    }

    static int[] nextCursor(int cursorYear, int cursorTerm) {
        if (cursorTerm >= MAX_TERM) return new int[]{cursorYear + 1, 1};
        return new int[]{cursorYear, cursorTerm + 1};
    }

    static java.util.List<String> plannedTerms(int startYear, int year, int month) {
        java.util.List<String> out = new java.util.ArrayList<>();
        int endYear = currentFallYear(year, month);
        int endTerm = currentEndTerm(month);
        if (startYear < 0 || startYear > endYear) return out;
        int curYear = startYear;
        int curTerm = 1;
        while (hasMore(curYear, curTerm, endYear, endTerm)) {
            out.add(curYear + "-" + (curYear + 1) + "-" + curTerm);
            int[] next = nextCursor(curYear, curTerm);
            curYear = next[0];
            curTerm = next[1];
        }
        return out;
    }

    /**
     * 成绩学期列表按 id 倒序排列（新学期在前），
     * 最早学年取列表末尾的学期 id 首段。
     */
    static int earliestGradeYear(Grades grades) {
        if (grades == null || grades.semesters.isEmpty()) return -1;
        Grades.SemesterGrades last = grades.semesters.get(grades.semesters.size() - 1);
        String[] parts = (last.id == null ? "" : last.id).split("-");
        if (parts.length < 1 || parts[0].isEmpty()) return -1;
        try {
            return Integer.parseInt(parts[0].trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private void syncSemesterRange(int fromYear, int toYear, int toTerm, int fromTerm, int plannedCount) {
        historyCursorYear = fromYear;
        historyCursorTerm = fromTerm;
        historyEndYear = toYear;
        historyEndTerm = toTerm;
        totalPlanned = Math.max(1, plannedCount);
        completedCount = 0;
        savedCount = 0;
        skippedCount = 0;
        cancelled = false;
        showProgressDialog();
        syncNextHistorySemester();
    }

    private void showProgressDialog() {
        dismissProgress();
        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(a, 20);
        body.setPadding(p, Ui.dp(a, 4), p, Ui.dp(a, 16));

        progressStepTv = new TextView(a);
        progressStepTv.setTextSize(14f);
        progressStepTv.setTypeface(Typeface.DEFAULT_BOLD);
        progressStepTv.setTextColor(G.INK);
        body.addView(progressStepTv);

        progressTrack = new FrameLayout(a);
        progressTrack.setBackgroundColor(G.HAIR);
        progressFill = new View(a);
        progressFill.setBackgroundColor(G.INK);
        progressTrack.addView(progressFill, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, Ui.dp(a, 3));
        tlp.topMargin = Ui.dp(a, 12);
        body.addView(progressTrack, tlp);

        progressStatsTv = new TextView(a);
        progressStatsTv.setTypeface(Typeface.MONOSPACE);
        progressStatsTv.setTextSize(11.5f);
        progressStatsTv.setTextColor(G.SUB);
        progressStatsTv.setPadding(0, Ui.dp(a, 8), 0, 0);
        body.addView(progressStatsTv);

        progressDialog = GaugeDialog.centerCustom(a, "ARCHIVE SYNC · 同步进度", "正在同步历史学期", null,
                body, null, null, "取消同步", this::cancelSync, false);
    }

    private void updateProgressUi(String termLabel) {
        if (progressStepTv == null) return;
        int idx = Math.min(totalPlanned, completedCount + 1);
        progressStepTv.setText(progressStepTv.getContext().getString(R.string.text_history_sync_progress_step_tv, idx, totalPlanned, termLabel));
        progressStatsTv.setText(progressStatsTv.getContext().getString(R.string.text_history_sync_progress_stats_tv, savedCount, skippedCount));
        if (progressTrack != null && progressFill != null) {
            float ratio = Math.min(1f, completedCount / (float) totalPlanned);
            progressTrack.post(() -> {
                if (progressFill == null || progressTrack == null) return;
                ViewGroup.LayoutParams lp = progressFill.getLayoutParams();
                lp.width = Math.round(progressTrack.getWidth() * ratio);
                progressFill.setLayoutParams(lp);
            });
        }
    }

    private void cancelSync() {
        cancelled = true;
        if (a.activeSync != null) {
            a.activeSync.cancel();
            a.activeSync = null;
        }
        dismissProgress();
        a.refreshTimetableTab();
        a.refreshSettingsTab();
        GaugeNotice.show(a, savedCount > 0 ? "已取消历史同步（已归档 " + savedCount + " 个学期）" : "已取消历史同步");
    }

    private void dismissProgress() {
        if (progressDialog != null) {
            try { progressDialog.dismiss(); } catch (Exception ignored) {}
            progressDialog = null;
        }
        progressStepTv = null;
        progressStatsTv = null;
        progressFill = null;
        progressTrack = null;
    }

    static String summaryMessage(int saved, int skipped) {
        if (saved == 0 && skipped == 0) return "历史学期同步完成";
        if (skipped == 0) return "历史学期同步完成：已归档 " + saved + " 个学期";
        if (saved == 0) return "历史学期同步完成：跳过 " + skipped + " 个未匹配学期";
        return "历史学期同步完成：已归档 " + saved + " 个，跳过 " + skipped + " 个";
    }

    private void syncNextHistorySemester() {
        if (cancelled || a.isFinishing() || a.isDestroyed()) {
            dismissProgress();
            return;
        }
        if (!hasMore(historyCursorYear, historyCursorTerm, historyEndYear, historyEndTerm)) {
            dismissProgress();
            GaugeNotice.showLong(a, summaryMessage(savedCount, skippedCount));
            a.refreshTimetableTab();
            a.refreshSettingsTab();
            return;
        }
        String xnm = String.valueOf(historyCursorYear);
        String xqm = historyCursorTerm == 1 ? "3" : (historyCursorTerm == 2 ? "12" : "16");
        String label = historyCursorYear + "-" + (historyCursorYear + 1) + " 第" + historyCursorTerm + "学期";
        updateProgressUi(label);
        a.activeSync = CampusSyncClient.startLazy(a,
                () -> (a.isFinishing() || a.isDestroyed()) ? null : a.newWebViewForSync(),
                CampusSyncClient.Kind.TIMETABLE, xnm, xqm,
                new CampusSyncClient.Callback() {
                    @Override
                    public void onSuccess(int count) {
                        a.activeSync = null;
                        if (cancelled) return;
                        savedCount++;
                        completedCount++;
                        advanceHistoryCursor();
                    }

                    @Override
                    public void onLoginRequired(String message) {
                        a.activeSync = null;
                        dismissProgress();
                        if (cancelled || a.isFinishing() || a.isDestroyed()) return;
                        historyCursorYear = historyEndYear + 1;
                        GaugeDialog.info(a, "SESSION · 登录过期", "请登录统一门户",
                                message + "\n\n请在登录后再次同步历史学期。",
                                "去登录", a::openPortal, "稍后");
                    }

                    @Override
                    public void onFailure(String message) {
                        a.activeSync = null;
                        if (cancelled) return;
                        skippedCount++;
                        completedCount++;
                        // 单个学期失败或教务忽略请求学期时不中断，跳过归档继续下一个
                        DiagLog.log(a, "history", historyCursorYear + "-" + (historyCursorYear + 1)
                                + "-" + historyCursorTerm + " 跳过: " + message);
                        advanceHistoryCursor();
                    }

                    @Override
                    public void onSuperseded() {
                        a.activeSync = null;
                        if (cancelled) return;
                        dismissProgress();
                    }
                });
    }

    private void advanceHistoryCursor() {
        int[] next = nextCursor(historyCursorYear, historyCursorTerm);
        historyCursorYear = next[0];
        historyCursorTerm = next[1];
        // 没开课的学期教务会返回空课表，失败时也照常推进，
        // 最终归档里只会留下有课的学期。
        syncNextHistorySemester();
    }
}
