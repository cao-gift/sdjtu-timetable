package com.ecut.campus;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.ecut.campus.data.ExamCountdown;
import com.google.android.material.button.MaterialButton;

import org.json.JSONObject;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** 山东交通学院考试安排：按时间轴排序，最近一场标朱砂（整屏朱砂 ≤ 2 处）。 */
public final class SdjtuExamActivity extends AppCompatActivity {
    private static final int LOGIN = 1;
    private static final SdjtuAcademicPages.Feature EXAMS = SdjtuAcademicPages.Feature.EXAMS;
    private final Exams adapter = new Exams();
    private Button syncButton;
    private MaterialButton exportBtn, remindBtn;
    private TextView status, scope;
    private LinearLayout summaryCard, nextExamRow;
    private TextView statUpcoming, statTbd, statFinished, nextExamTag, nextExamText, timelineCaption;
    private View nextExamDivider;
    private ExamCountdown.Entry currentNextExam;
    private LinearLayout emptyBox;
    private TextView emptyTitle, emptySub, emptyAction;
    private SessionBanner banner;
    private com.ecut.campus.view.GaugeSkeletonView skeleton;
    private SdjtuExamQuery query;
    private JSONObject cached, shown;
    private long syncedAt;
    private String message = "";
    private boolean partial, loginRequired, awaitingLogin, allowLoginPrompt = true, failed;

    @Override protected void onCreate(@Nullable Bundle saved) {
        super.onCreate(saved);
        G.init(this);
        setContentView(R.layout.activity_sdjtu_study);
        EdgeToEdge.applyContent(this, false);
        ((TextView) findViewById(R.id.study_title)).setText("考试安排");
        View backBtn = findViewById(R.id.study_back);
        backBtn.setOnClickListener(v -> finish());
        GaugeMotion.attachPress(backBtn, GaugeMotion.PRESS_ICON);
        syncButton = findViewById(R.id.study_sync);
        syncButton.setOnClickListener(v -> sync());
        GaugeMotion.attachPress(syncButton, GaugeMotion.PRESS_BUTTON);
        exportBtn = findViewById(R.id.study_export);
        if (exportBtn != null) {
            exportBtn.setOnClickListener(v -> showExportPicker());
            GaugeMotion.attachPress(exportBtn, GaugeMotion.PRESS_BUTTON);
        }
        remindBtn = findViewById(R.id.study_remind);
        if (remindBtn != null) {
            remindBtn.setVisibility(View.VISIBLE);
            remindBtn.setOnClickListener(v -> toggleExamRemind());
            GaugeMotion.attachPress(remindBtn, GaugeMotion.PRESS_BUTTON);
        }

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(0, dp(8), 0, dp(8));
        banner = new SessionBanner(this, () -> openLogin(null));
        LinearLayout.LayoutParams bannerLp = new LinearLayout.LayoutParams(-1, -2);
        bannerLp.bottomMargin = dp(10);
        header.addView(banner.view(), bannerLp);
        scope = Ui.text(this, header, "", 12, G.SUB);
        scope.setTypeface(Typeface.MONOSPACE);
        status = Ui.text(this, header, "", 13.5f, G.SUB);
        status.setPadding(0, dp(4), 0, 0);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        // 顶部统计汇总卡（待考场次 / 时间待定 / 已结束 + 下一场考试摘要）
        summaryCard = makeCard(false);
        summaryCard.setPadding(dp(14), dp(16), dp(14), dp(14));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
        cardLp.topMargin = dp(10);
        LinearLayout metricsRow = new LinearLayout(this);
        metricsRow.setOrientation(LinearLayout.HORIZONTAL);
        metricsRow.setGravity(Gravity.CENTER_VERTICAL);
        statUpcoming = addMetricColumn(metricsRow, "待考场次");
        addVerticalDivider(metricsRow);
        statTbd = addMetricColumn(metricsRow, "时间待定");
        addVerticalDivider(metricsRow);
        statFinished = addMetricColumn(metricsRow, "已结束");
        summaryCard.addView(metricsRow, new LinearLayout.LayoutParams(-1, -2));

        nextExamDivider = new View(this);
        nextExamDivider.setBackgroundColor(G.LINE);
        LinearLayout.LayoutParams ndLp = new LinearLayout.LayoutParams(-1, 1);
        ndLp.topMargin = dp(14);
        ndLp.bottomMargin = dp(12);
        summaryCard.addView(nextExamDivider, ndLp);

        nextExamRow = new LinearLayout(this);
        nextExamRow.setOrientation(LinearLayout.HORIZONTAL);
        nextExamRow.setGravity(Gravity.CENTER_VERTICAL);
        nextExamRow.setBackgroundResource(Ui.selectable(this, false));
        nextExamRow.setPadding(dp(2), dp(2), dp(2), dp(2));
        nextExamRow.setOnClickListener(v -> {
            if (currentNextExam != null) copyExamInfo(currentNextExam);
        });
        GaugeMotion.attachPress(nextExamRow, GaugeMotion.PRESS_CARD);
        nextExamTag = new TextView(this);
        nextExamTag.setText("下一场");
        nextExamTag.setTextSize(11.5f);
        nextExamTag.setTypeface(Typeface.DEFAULT_BOLD);
        nextExamTag.setTextColor(G.alarm());
        nextExamTag.setPadding(dp(8), dp(3), dp(8), dp(3));
        GradientDrawable nextTagBg = new GradientDrawable();
        nextTagBg.setCornerRadius(dp(G.GLASS ? 12 : 4));
        nextTagBg.setColor(G.alpha(G.alarm(), G.NIGHT ? 0x33 : 0x1A));
        nextExamTag.setBackground(nextTagBg);
        nextExamRow.addView(nextExamTag, new LinearLayout.LayoutParams(-2, -2));
        nextExamText = new TextView(this);
        nextExamText.setTextSize(13f);
        nextExamText.setTextColor(G.INK);
        nextExamText.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams ntLp = new LinearLayout.LayoutParams(0, -2, 1f);
        ntLp.setMarginStart(dp(8));
        nextExamRow.addView(nextExamText, ntLp);
        summaryCard.addView(nextExamRow, new LinearLayout.LayoutParams(-1, -2));
        summaryCard.setVisibility(View.GONE);
        header.addView(summaryCard, cardLp);

        timelineCaption = Ui.text(this, header, "TIMELINE · 考试日程", 11.5f, G.MUTE);
        timelineCaption.setTypeface(Typeface.MONOSPACE);
        timelineCaption.setLetterSpacing(0.04f);
        timelineCaption.setPadding(dp(2), dp(14), 0, dp(4));
        timelineCaption.setVisibility(View.GONE);

        // 统一空状态块（首次进入 / 同步失败一致排版）
        emptyBox = new LinearLayout(this);
        emptyBox.setOrientation(LinearLayout.VERTICAL);
        emptyBox.setGravity(Gravity.CENTER_HORIZONTAL);
        emptyBox.setPadding(dp(12), dp(28), dp(12), dp(24));
        com.ecut.campus.view.InkEmptyView emptyArt = new com.ecut.campus.view.InkEmptyView(this);
        emptyArt.setKind(com.ecut.campus.view.InkEmptyView.KIND_EXAMS);
        emptyBox.addView(emptyArt, new LinearLayout.LayoutParams(dp(72), dp(72)));
        emptyTitle = new TextView(this);
        emptyTitle.setTextSize(15f);
        emptyTitle.setTypeface(Typeface.DEFAULT_BOLD);
        emptyTitle.setTextColor(G.INK);
        emptyTitle.setPadding(0, dp(10), 0, 0);
        emptyBox.addView(emptyTitle);
        emptySub = new TextView(this);
        emptySub.setTextSize(13f);
        emptySub.setTextColor(G.SUB);
        emptySub.setGravity(Gravity.CENTER);
        emptySub.setPadding(0, dp(6), 0, 0);
        emptyBox.addView(emptySub);
        emptyAction = Ui.button(this, "同步考试安排", true, v -> sync());
        LinearLayout.LayoutParams eaLp = new LinearLayout.LayoutParams(-2, -2);
        eaLp.topMargin = dp(16);
        emptyBox.addView(emptyAction, eaLp);
        header.addView(emptyBox, new LinearLayout.LayoutParams(-1, -2));

        skeleton = new com.ecut.campus.view.GaugeSkeletonView(this);
        skeleton.setRows(4);
        skeleton.setVisibility(View.GONE);
        LinearLayout.LayoutParams skLp = new LinearLayout.LayoutParams(-1, -2);
        skLp.topMargin = dp(8);
        header.addView(skeleton, skLp);

        ListView list = findViewById(R.id.study_list);
        list.addHeaderView(header, null, false);
        list.setAdapter(adapter);

        JSONObject snapshot = SdjtuStudyStore.load(this, EXAMS);
        if (snapshot != null) {
            cached = snapshot.optJSONObject("data");
            syncedAt = snapshot.optLong("syncedAt");
        }
        shown = cached;
        if (saved != null) {
            awaitingLogin = saved.getBoolean("awaitingLogin");
            loginRequired = saved.getBoolean("loginRequired");
            allowLoginPrompt = saved.getBoolean("allowLoginPrompt", true);
            failed = saved.getBoolean("failed");
        }
        render();
        if (saved != null && saved.getBoolean("syncing")) sync(allowLoginPrompt);
    }

    private final Runnable minuteTick = new Runnable() {
        @Override public void run() {
            render();
            status.postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L);
        }
    };

    @Override protected void onPause() {
        status.removeCallbacks(minuteTick);
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        if (Prefs.hasPortalSession(this) && !Prefs.sessionExpired(this)) loginRequired = false;
        minuteTick.run();
    }

    private void sync() {
        sync(true);
    }

    private void sync(boolean promptForLogin) {
        if (query != null || awaitingLogin) return;
        allowLoginPrompt = promptForLogin;
        if (promptForLogin && WebShellActivity.needsManualLoginFirst(this)) {
            openLogin(null);
            return;
        }
        loginRequired = false;
        failed = false;
        boolean autoLogin = !Prefs.hasPortalSession(this) || Prefs.sessionExpired(this);
        message = autoLogin ? "正在自动登录并同步考试安排…" : "正在同步考试安排…";
        GaugeNotice.show(this, message);
        query = SdjtuExamQuery.start(this, findViewById(R.id.study_sync_host), new SdjtuExamQuery.Callback() {
            @Override public void onSuccess(JSONObject data) {
                query = null;
                partial = false;
                failed = false;
                shown = data;
                long now = System.currentTimeMillis();
                int count = data.optJSONArray("exams") == null ? 0 : data.optJSONArray("exams").length();
                if (SdjtuStudyStore.save(SdjtuExamActivity.this, EXAMS, data, now)) {
                    cached = data;
                    syncedAt = now;
                    message = "";
                    ExamReminder.reschedule(SdjtuExamActivity.this);
                    ClassReminder.reschedule(getApplicationContext());
                    NextClassNotice.update(getApplicationContext());
                    CalendarSyncManager.syncExamsIfEnabledAsync(getApplicationContext());
                    ClassWidget.updateAll(getApplicationContext());
                    GaugeNotice.show(SdjtuExamActivity.this, count > 0 ? "考试安排已更新：" + count + " 场" : "考试安排同步完毕：本学期暂无考试");
                } else message = "已取得本次考试安排，保存到手机失败。";
                render();
            }

            @Override public void onPartial(JSONObject data, String reason, boolean needsLogin) {
                query = null;
                loginRequired = needsLogin;
                partial = true;
                failed = true;
                shown = data;
                int count = data.optJSONArray("exams") == null ? 0 : data.optJSONArray("exams").length();
                if (count == 0 && cached != null) {
                    shown = cached;
                    message = reason + " 当前显示上次完整结果。";
                } else if (count > 0) {
                    message = reason + " 当前仅显示本次部分结果，考前提醒与日历仍依据上次完整同步。";
                    GaugeNotice.show(SdjtuExamActivity.this, "考试安排部分同步：" + count + " 场");
                } else {
                    message = reason;
                }
                render();
                if (needsLogin && allowLoginPrompt) openLogin(reason);
            }

            @Override public void onFailure(String reason, boolean needsLogin) {
                query = null;
                loginRequired = needsLogin;
                partial = false;
                failed = true;
                shown = cached;
                message = reason + (cached != null ? " 当前显示上次完整结果。" : "");
                render();
                if (needsLogin && allowLoginPrompt) openLogin(reason);
            }
        });
        render();
    }

    private void openLogin(@Nullable String reason) {
        if (awaitingLogin || query != null || isFinishing() || isDestroyed()) return;
        awaitingLogin = true;
        render();
        WebShellActivity.startManualLoginForSync(this, LOGIN, "考试安排", reason);
    }

    @Override protected void onActivityResult(int code, int result, @Nullable Intent data) {
        super.onActivityResult(code, result, data);
        if (code != LOGIN || !awaitingLogin) return;
        awaitingLogin = false;
        if (result == RESULT_OK) sync(false);
        else {
            failed = true;
            message = "登录已取消。可重新登录后同步。";
            if (shown != null && shown == cached) message += " 当前显示上次完整结果。";
            render();
        }
    }

    private void render() {
        boolean busy = query != null;
        syncButton.setEnabled(!busy && !awaitingLogin);
        syncButton.setText(busy ? "同步中…" : "同步");
        banner.update(loginRequired, busy, !awaitingLogin);

        long now = System.currentTimeMillis();
        List<ExamCountdown.Entry> entries = shown == null
                ? Collections.emptyList()
                : ExamCountdown.sortTimeline(ExamCountdown.parseAll(shown), now);
        boolean hasExams = !entries.isEmpty();

        String termStr = shown == null ? "" : shown.optString("term", "").trim();
        StringBuilder scopeSb = new StringBuilder();
        if (!termStr.isEmpty()) scopeSb.append(termStr);
        if (hasExams) {
            if (scopeSb.length() > 0) scopeSb.append("  ·  ");
            scopeSb.append("共 ").append(entries.size()).append(" 场");
        }
        if (shown != null && shown == cached) {
            String syncLbl = com.ecut.campus.data.SyncTimeFormat.formatLabel(syncedAt, now);
            if (!syncLbl.isEmpty()) {
                if (scopeSb.length() > 0) scopeSb.append("  ·  ");
                scopeSb.append(syncLbl);
            }
        }
        String scopeText = scopeSb.toString();
        scope.setText(scopeText);
        scope.setVisibility(scopeText.isEmpty() ? View.GONE : View.VISIBLE);

        // 顶部统计卡片 + 下一场考试摘要
        if (summaryCard != null) {
            if (hasExams) {
                ExamCountdown.Summary stats = ExamCountdown.summarize(entries, now);
                statUpcoming.setText(String.valueOf(stats.upcomingCount));
                statTbd.setText(String.valueOf(stats.tbdCount));
                statFinished.setText(String.valueOf(stats.finishedCount));
                currentNextExam = stats.nextExam;
                boolean hasNext = stats.nextExam != null;
                nextExamDivider.setVisibility(hasNext ? View.VISIBLE : View.GONE);
                nextExamRow.setVisibility(hasNext ? View.VISIBLE : View.GONE);
                if (hasNext) {
                    nextExamText.setText(ExamCountdown.formatNextExamSummary(stats.nextExam));
                }
                summaryCard.setVisibility(View.VISIBLE);
            } else {
                currentNextExam = null;
                summaryCard.setVisibility(View.GONE);
            }
        }
        if (timelineCaption != null) timelineCaption.setVisibility(hasExams ? View.VISIBLE : View.GONE);

        // 有列表或加载中时，在头部展示状态行；空态时统一收进 emptyBox，不重复显示两份文案。
        String inlineNotice = (busy || hasExams) ? message : "";
        status.setText(inlineNotice);
        status.setVisibility(inlineNotice.isEmpty() ? View.GONE : View.VISIBLE);

        if (exportBtn != null) {
            exportBtn.setVisibility(hasExams ? View.VISIBLE : View.GONE);
            exportBtn.setEnabled(!busy);
        }
        if (remindBtn != null) {
            styleRemindButton(Prefs.examRemind(this));
        }
        if (skeleton != null) GaugeMotion.fadeVisibility(skeleton, busy && !hasExams);
        if (emptyBox != null) {
            boolean showEmpty = !busy && !hasExams;
            if (showEmpty) {
                if (failed) {
                    emptyTitle.setText("考试安排同步失败");
                    emptySub.setText(message.isEmpty() ? "未能取得考试安排，请稍后重试。" : message);
                    emptyAction.setText("重试同步");
                } else if (shown != null && !partial) {
                    emptyTitle.setText("本学期暂无考试安排");
                    emptySub.setText("教务系统尚未公布考试时间，可稍后再同步。");
                    emptyAction.setText("重新同步");
                } else {
                    emptyTitle.setText("暂无本地考试安排");
                    emptySub.setText("点「同步」查看本学期考试时间、考场、座位号与监考老师。");
                    emptyAction.setText("同步考试安排");
                }
                emptyAction.setEnabled(!awaitingLogin);
            }
            GaugeMotion.fadeVisibility(emptyBox, showEmpty);
        }
        adapter.now = now;
        adapter.entries = entries;
        adapter.nearestIdx = ExamCountdown.nearestUpcomingIndex(entries, now);
        adapter.notifyDataSetChanged();
    }

    private void styleRemindButton(boolean on) {
        if (remindBtn == null) return;
        remindBtn.setText("提醒");
        remindBtn.setContentDescription(on ? "考前提醒已开启，点击关闭" : "考前提醒已关闭，点击开启");
        if (on) {
            remindBtn.setBackgroundTintList(ColorStateList.valueOf(G.INK));
            remindBtn.setTextColor(G.ON_INK);
            remindBtn.setIconTint(ColorStateList.valueOf(G.ON_INK));
            remindBtn.setStrokeWidth(0);
        } else {
            remindBtn.setBackgroundTintList(ColorStateList.valueOf(G.GLASS ? G.CHIP : 0x00000000));
            remindBtn.setTextColor(G.SUB);
            remindBtn.setIconTint(ColorStateList.valueOf(G.SUB));
            remindBtn.setStrokeWidth(Math.max(1, dp(1)));
            remindBtn.setStrokeColor(ColorStateList.valueOf(G.CARD_STROKE));
        }
    }

    private void toggleExamRemind() {
        boolean next = !Prefs.examRemind(this);
        Prefs.setExamRemind(this, next);
        if (next) Notify.requestPermissionIfNeeded(this);
        ExamReminder.reschedule(this);
        if (remindBtn != null) {
            remindBtn.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            GaugeMotion.pop(remindBtn, 0.90f);
        }
        render();
        GaugeNotice.show(this, next ? "已开启考前一天与考前一小时提醒" : "已关闭考试提醒");
    }

    private void showExportPicker() {
        List<ExamCountdown.Entry> list = ExamCountdown.parseAll(shown);
        if (list.isEmpty()) {
            GaugeNotice.show(this, "暂无考试安排可导出");
            return;
        }
        String[] items = {
                "导出 Excel 表格（.xlsx）",
                "导出到系统日历（.ics）"
        };
        GaugeDialog.pickList(this, "EXPORT · 考试安排", "导出考试安排", items, -1, which -> {
            if (which == 0) exportExamsXlsx();
            else exportExamsIcs();
        });
    }

    private void exportExamsXlsx() {
        List<ExamCountdown.Entry> list = ExamCountdown.parseAll(shown);
        if (list.isEmpty()) {
            GaugeNotice.show(this, "暂无考试安排可导出");
            return;
        }
        String term = shown == null ? "" : shown.optString("term", "").trim();
        long now = System.currentTimeMillis();
        String exportedAt = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
                .format(new java.util.Date(now));
        String dateStamp = new java.text.SimpleDateFormat("yyyyMMdd", Locale.US)
                .format(new java.util.Date(now));
        Context app = getApplicationContext();
        Bg.io(() -> {
            byte[] xlsx = com.ecut.campus.data.ExamExporter.toXlsx(list, term, now, exportedAt);
            if (xlsx.length == 0) return null;
            try {
                String fileName = com.ecut.campus.data.ExamExporter.suggestedFileName(term, dateStamp);
                java.io.File out = ShareFiles.exportFile(app, fileName);
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) {
                    fos.write(xlsx);
                }
                return out;
            } catch (Exception e) {
                return new java.io.File("");
            }
        }, out -> {
            if (isFinishing() || isDestroyed()) return;
            if (out == null) {
                GaugeNotice.show(this, "暂无考试安排可导出");
            } else if (out.getPath().isEmpty()) {
                GaugeNotice.showLong(this, "导出失败，请重试");
            } else {
                String subject = (term.isEmpty() ? "考试安排" : term + " 考试安排") + " · 驴驴课表";
                ShareFiles.send(this, out, com.ecut.campus.data.ExamExporter.MIME_XLSX,
                        subject, "导出考试安排（Excel）");
            }
        });
    }

    private void exportExamsIcs() {
        List<ExamCountdown.Entry> list = ExamCountdown.parseAll(shown);
        String term = shown == null ? "" : shown.optString("term", "");
        String calName = term.isEmpty() ? "考试安排 · 驴驴课表" : term + " 考试安排 · 驴驴课表";
        Context app = getApplicationContext();
        Bg.io(() -> {
            String ics = com.ecut.campus.data.IcsExporter.exportExams(list, calName);
            if (ics == null || ics.isEmpty()) return null;
            try {
                java.io.File out = ShareFiles.exportFile(app, "lvlv_exams.ics");
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) {
                    fos.write(ics.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                return out;
            } catch (Exception e) {
                return new java.io.File("");
            }
        }, out -> {
            if (isFinishing() || isDestroyed()) return;
            if (out == null) {
                GaugeNotice.show(this, "暂无明确日期的考试可导出");
            } else if (out.getPath().isEmpty()) {
                GaugeNotice.showLong(this, "导出失败，请重试");
            } else {
                ShareFiles.send(this, out, "text/calendar", null, "导出考试到系统日历");
            }
        });
    }

    private LinearLayout makeCard(boolean highlight) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        applyCardChrome(card, highlight);
        return card;
    }

    private void applyCardChrome(View card, boolean highlight) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(G.GLASS ? 18 : 8));
        bg.setColor(G.CARD);
        bg.setStroke(Math.max(1, dp(1)), highlight ? G.alpha(G.alarm(), G.NIGHT ? 0x80 : 0x55) : G.CARD_STROKE);
        card.setBackground(bg);
    }

    private TextView addMetricColumn(LinearLayout parent, String label) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView num = new TextView(this);
        num.setText("0");
        num.setTextSize(24f);
        num.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        num.setTextColor(G.INK);
        num.setGravity(Gravity.CENTER);
        col.addView(num);
        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextSize(12f);
        lbl.setTextColor(G.SUB);
        lbl.setGravity(Gravity.CENTER);
        lbl.setPadding(0, dp(3), 0, 0);
        col.addView(lbl);
        parent.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        return num;
    }

    private void addVerticalDivider(LinearLayout parent) {
        View div = new View(this);
        div.setBackgroundColor(G.LINE);
        parent.addView(div, new LinearLayout.LayoutParams(Math.max(1, dp(1)), dp(28)));
    }

    /** 左侧发丝时间轴轨：首项无上轨、末项无下轨；仅最近一场实心朱砂点。 */
    private static final class TimelineRail extends View {
        boolean first, last, nearest, muted;
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotFill = new Paint(Paint.ANTI_ALIAS_FLAG);

        TimelineRail(Context c) {
            super(c);
            line.setStyle(Paint.Style.STROKE);
            dotFill.setStyle(Paint.Style.FILL);
        }

        @Override protected void onDraw(Canvas canvas) {
            float d = getResources().getDisplayMetrics().density;
            float cx = getWidth() / 2f;
            float cy = 22f * d;
            float r = (nearest ? 4.2f : 3.4f) * d;
            line.setColor(G.LINE);
            line.setStrokeWidth(Math.max(1f, d));
            if (!first) canvas.drawLine(cx, 0, cx, Math.max(0, cy - r - 3 * d), line);
            if (!last) canvas.drawLine(cx, cy + r + 3 * d, cx, getHeight(), line);

            if (nearest) {
                dotFill.setColor(G.alpha(G.alarm(), G.NIGHT ? 0x38 : 0x26));
                canvas.drawCircle(cx, cy, r + 3.2f * d, dotFill);
                dotFill.setColor(G.alarm());
                canvas.drawCircle(cx, cy, r, dotFill);
            } else if (muted) {
                dotFill.setColor(G.MUTE);
                canvas.drawCircle(cx, cy, r * 0.85f, dotFill);
            } else {
                dotFill.setColor(G.INK);
                canvas.drawCircle(cx, cy, r, dotFill);
            }
        }
    }

    private static final class ExamRowHolder {
        final TimelineRail rail;
        final LinearLayout card;
        final TextView nameTv, codeTv, cdTv, timeTv, locationTv, invigilatorTv;
        final View locationRow, invigilatorRow;

        ExamRowHolder(TimelineRail rail, LinearLayout card, TextView nameTv, TextView codeTv, TextView cdTv,
                      TextView timeTv, View locationRow, TextView locationTv,
                      View invigilatorRow, TextView invigilatorTv) {
            this.rail = rail;
            this.card = card;
            this.nameTv = nameTv;
            this.codeTv = codeTv;
            this.cdTv = cdTv;
            this.timeTv = timeTv;
            this.locationRow = locationRow;
            this.locationTv = locationTv;
            this.invigilatorRow = invigilatorRow;
            this.invigilatorTv = invigilatorTv;
        }
    }

    private TextView addInfoRow(LinearLayout parent, String label, int topMarginDp, boolean mono) {
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.TOP);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(topMarginDp);
        TextView key = new TextView(this);
        key.setText(label);
        key.setTextSize(12.5f);
        key.setTextColor(G.MUTE);
        line.addView(key, new LinearLayout.LayoutParams(dp(40), -2));
        TextView val = new TextView(this);
        val.setTextSize(13f);
        val.setTextColor(G.INK);
        if (mono) val.setTypeface(Typeface.MONOSPACE);
        val.setLineSpacing(dp(1), 1.15f);
        line.addView(val, new LinearLayout.LayoutParams(0, -2, 1f));
        parent.addView(line, lp);
        return val;
    }

    private final class Exams extends BaseAdapter {
        List<ExamCountdown.Entry> entries = Collections.emptyList();
        long now;
        int nearestIdx = -1;

        @Override public int getCount() { return entries.size(); }
        @Override public ExamCountdown.Entry getItem(int i) { return entries.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public boolean isEnabled(int i) { return true; }

        @Override public View getView(int i, View recycled, ViewGroup parent) {
            LinearLayout row = (LinearLayout) recycled;
            ExamRowHolder h;
            if (row == null) {
                row = new LinearLayout(SdjtuExamActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setClipToPadding(false);

                TimelineRail rail = new TimelineRail(SdjtuExamActivity.this);
                row.addView(rail, new LinearLayout.LayoutParams(dp(22), ViewGroup.LayoutParams.MATCH_PARENT));

                LinearLayout card = makeCard(false);
                card.setPadding(dp(14), dp(13), dp(14), dp(13));
                LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(0, -2, 1f);
                cardLp.setMarginStart(dp(4));
                cardLp.bottomMargin = dp(10);

                LinearLayout top = new LinearLayout(SdjtuExamActivity.this);
                top.setOrientation(LinearLayout.HORIZONTAL);
                top.setGravity(Gravity.CENTER_VERTICAL);
                TextView nameTv = new TextView(SdjtuExamActivity.this);
                nameTv.setTextSize(15.5f);
                nameTv.setTextColor(G.INK);
                nameTv.setTypeface(Typeface.DEFAULT_BOLD);
                top.addView(nameTv, new LinearLayout.LayoutParams(0, -2, 1f));
                TextView cdTv = new TextView(SdjtuExamActivity.this);
                cdTv.setTextSize(11.5f);
                cdTv.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
                cdTv.setPadding(dp(10), dp(4), dp(10), dp(4));
                LinearLayout.LayoutParams cdLp = new LinearLayout.LayoutParams(-2, -2);
                cdLp.setMarginStart(dp(8));
                top.addView(cdTv, cdLp);
                card.addView(top);

                TextView codeTv = Ui.text(SdjtuExamActivity.this, card, "", 11.5f, G.MUTE);
                codeTv.setTypeface(Typeface.MONOSPACE);
                codeTv.setPadding(0, dp(2), 0, 0);

                TextView time = addInfoRow(card, "时间", 8, true);
                TextView location = addInfoRow(card, "考场", 5, false);
                View locationRow = (View) location.getParent();
                TextView invigilator = addInfoRow(card, "监考", 5, false);
                View invigilatorRow = (View) invigilator.getParent();

                row.addView(card, cardLp);
                GaugeMotion.attachPress(card, GaugeMotion.PRESS_CARD);
                h = new ExamRowHolder(rail, card, nameTv, codeTv, cdTv,
                        time, locationRow, location, invigilatorRow, invigilator);
                row.setTag(h);
            } else {
                h = (ExamRowHolder) row.getTag();
            }
            ExamCountdown.Entry entry = getItem(i);
            String cd = ExamCountdown.countdownLabel(entry, now);
            boolean muted = "已结束".equals(cd) || "待公布".equals(cd);
            boolean nearest = (i == nearestIdx);

            h.rail.first = (i == 0);
            h.rail.last = (i == entries.size() - 1);
            h.rail.nearest = nearest;
            h.rail.muted = muted;
            h.rail.invalidate();

            applyCardChrome(h.card, nearest);

            h.nameTv.setText(entry.name);
            h.nameTv.setTextColor(muted ? G.MUTE : G.INK);

            if (!entry.code.isEmpty()) {
                h.codeTv.setText(entry.code);
                h.codeTv.setVisibility(View.VISIBLE);
            } else {
                h.codeTv.setText("");
                h.codeTv.setVisibility(View.GONE);
            }

            h.cdTv.setText(cd);
            GradientDrawable pill = new GradientDrawable();
            pill.setCornerRadius(dp(G.GLASS ? 999 : 4));
            if (nearest) {
                pill.setColor(G.alarm());
                h.cdTv.setTextColor(G.ON_INK);
            } else {
                pill.setColor(G.CHIP);
                h.cdTv.setTextColor(muted ? G.MUTE : G.SUB);
            }
            h.cdTv.setBackground(pill);

            h.timeTv.setText(ExamCountdown.formatExamTime(entry));
            h.timeTv.setTextColor(muted ? G.MUTE : G.INK);

            String detail = entry.room;
            if (!entry.seat.isEmpty()) detail += (detail.isEmpty() ? "座位号 " : " · 座") + entry.seat;
            h.locationTv.setText(detail);
            h.locationTv.setTextColor(muted ? G.MUTE : G.INK);
            h.locationRow.setVisibility(detail.isEmpty() ? View.GONE : View.VISIBLE);

            if (!entry.invigilator.isEmpty()) {
                h.invigilatorTv.setText(entry.invigilator);
                h.invigilatorTv.setTextColor(muted ? G.MUTE : G.SUB);
                h.invigilatorRow.setVisibility(View.VISIBLE);
            } else {
                h.invigilatorTv.setText("");
                h.invigilatorRow.setVisibility(View.GONE);
            }
            View.OnClickListener copyClick = v -> copyExamInfo(entry);
            h.card.setOnClickListener(copyClick);
            row.setOnClickListener(copyClick);
            return row;
        }
    }

    private void copyExamInfo(ExamCountdown.Entry entry) {
        if (entry == null) return;
        StringBuilder sb = new StringBuilder(entry.name);
        if (!entry.timeRaw.isEmpty()) sb.append(" · ").append(entry.timeRaw);
        if (!entry.room.isEmpty()) sb.append(" · 考场 ").append(entry.room);
        if (!entry.seat.isEmpty()) sb.append(" · 座位号 ").append(entry.seat);
        android.content.ClipboardManager cm =
                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(android.content.ClipData.newPlainText("考试信息", sb.toString()));
        }
        GaugeNotice.show(this, "已复制考试信息：" + entry.name);
    }

    private int dp(int value) { return Ui.dp(this, value); }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("syncing", query != null);
        state.putBoolean("awaitingLogin", awaitingLogin);
        state.putBoolean("loginRequired", loginRequired);
        state.putBoolean("allowLoginPrompt", allowLoginPrompt);
        state.putBoolean("failed", failed);
    }

    @Override protected void onDestroy() {
        if (query != null) query.cancel();
        super.onDestroy();
    }
}
