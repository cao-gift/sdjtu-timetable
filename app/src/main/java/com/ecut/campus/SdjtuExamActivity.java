package com.ecut.campus;

import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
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

import org.json.JSONObject;

import java.text.DateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;

/** 山东交通学院考试安排：按时间轴排序，最近一场标朱砂（整屏朱砂 ≤ 2 处）。 */
public final class SdjtuExamActivity extends AppCompatActivity {
    private static final int LOGIN = 1;
    private static final SdjtuAcademicPages.Feature EXAMS = SdjtuAcademicPages.Feature.EXAMS;
    private final Exams adapter = new Exams();
    private Button syncButton;
    private TextView status, scope, exportBtn, remindBtn;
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
        findViewById(R.id.study_back).setOnClickListener(v -> finish());
        syncButton = findViewById(R.id.study_sync);
        syncButton.setOnClickListener(v -> sync());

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

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(-1, -2);
        actLp.topMargin = dp(10);
        exportBtn = Ui.button(this, "导出到日历", false, v -> exportExamsIcs());
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(0, -2, 1f);
        actionRow.addView(exportBtn, btnLp);
        remindBtn = Ui.button(this, "", false, v -> toggleExamRemind());
        LinearLayout.LayoutParams btn2Lp = new LinearLayout.LayoutParams(0, -2, 1f);
        btn2Lp.setMarginStart(dp(8));
        actionRow.addView(remindBtn, btn2Lp);
        header.addView(actionRow, actLp);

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

        String summary = shown == null ? "" : shown.optString("term") + " 学期";
        if (shown != null && shown == cached) {
            summary += "  ·  " + com.ecut.campus.data.SyncTimeFormat.formatLabel(syncedAt, now);
        }
        scope.setText(summary);
        scope.setVisibility(summary.isEmpty() ? View.GONE : View.VISIBLE);

        // 有列表或加载中时，在头部展示状态行；空态时统一收进 emptyBox，不重复显示两份文案。
        String inlineNotice = (busy || hasExams) ? message : "";
        status.setText(inlineNotice);
        status.setVisibility(inlineNotice.isEmpty() ? View.GONE : View.VISIBLE);

        if (exportBtn != null) exportBtn.setVisibility(hasExams ? View.VISIBLE : View.GONE);
        if (remindBtn != null) {
            remindBtn.setVisibility(hasExams ? View.VISIBLE : View.GONE);
            remindBtn.setText(Prefs.examRemind(this) ? "考前提醒：开" : "考前提醒：关");
        }
        if (skeleton != null) skeleton.setVisibility(busy && !hasExams ? View.VISIBLE : View.GONE);
        if (emptyBox != null) {
            boolean showEmpty = !busy && !hasExams;
            emptyBox.setVisibility(showEmpty ? View.VISIBLE : View.GONE);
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
        }
        adapter.now = now;
        adapter.entries = entries;
        adapter.nearestIdx = ExamCountdown.nearestUpcomingIndex(entries, now);
        adapter.notifyDataSetChanged();
    }

    private void toggleExamRemind() {
        boolean next = !Prefs.examRemind(this);
        Prefs.setExamRemind(this, next);
        if (next) Notify.requestPermissionIfNeeded(this);
        ExamReminder.reschedule(this);
        render();
        GaugeNotice.show(this, next ? "已开启考前一天与考前一小时提醒" : "已关闭考试提醒");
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

    /** 左侧发丝时间轴轨：首项无上轨、末项无下轨；仅最近一场实心朱砂点。 */
    private static final class TimelineRail extends View {
        boolean first, last, nearest, muted;
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotStroke = new Paint(Paint.ANTI_ALIAS_FLAG);

        TimelineRail(Context c) {
            super(c);
            line.setStyle(Paint.Style.STROKE);
            dotFill.setStyle(Paint.Style.FILL);
            dotStroke.setStyle(Paint.Style.STROKE);
        }

        @Override protected void onDraw(Canvas canvas) {
            float d = getResources().getDisplayMetrics().density;
            float cx = getWidth() / 2f;
            float cy = 22f * d;
            float r = (nearest ? 4.5f : 3.5f) * d;
            line.setColor(G.LINE);
            line.setStrokeWidth(Math.max(1f, d));
            if (!first) canvas.drawLine(cx, 0, cx, Math.max(0, cy - r - 2 * d), line);
            if (!last) canvas.drawLine(cx, cy + r + 2 * d, cx, getHeight(), line);

            if (nearest) {
                dotFill.setColor(G.alarm());
                canvas.drawCircle(cx, cy, r, dotFill);
            } else if (muted) {
                dotFill.setColor(G.MUTE);
                canvas.drawCircle(cx, cy, r * 0.75f, dotFill);
            } else {
                dotFill.setColor(G.PAPER);
                dotStroke.setColor(G.INK);
                dotStroke.setStrokeWidth(1.5f * d);
                canvas.drawCircle(cx, cy, r, dotFill);
                canvas.drawCircle(cx, cy, r, dotStroke);
            }
        }
    }

    private static final class ExamRowHolder {
        final TimelineRail rail;
        final TextView nameTv, cdTv, timeTv, locationTv, invigilatorTv;

        ExamRowHolder(TimelineRail rail, TextView nameTv, TextView cdTv,
                      TextView timeTv, TextView locationTv, TextView invigilatorTv) {
            this.rail = rail;
            this.nameTv = nameTv;
            this.cdTv = cdTv;
            this.timeTv = timeTv;
            this.locationTv = locationTv;
            this.invigilatorTv = invigilatorTv;
        }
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
                row.setBackgroundResource(Ui.selectable(SdjtuExamActivity.this, false));

                TimelineRail rail = new TimelineRail(SdjtuExamActivity.this);
                row.addView(rail, new LinearLayout.LayoutParams(dp(22), ViewGroup.LayoutParams.MATCH_PARENT));

                LinearLayout body = new LinearLayout(SdjtuExamActivity.this);
                body.setOrientation(LinearLayout.VERTICAL);
                body.setPadding(dp(8), dp(12), 0, 0);

                LinearLayout top = new LinearLayout(SdjtuExamActivity.this);
                top.setOrientation(LinearLayout.HORIZONTAL);
                top.setGravity(Gravity.CENTER_VERTICAL);
                TextView nameTv = new TextView(SdjtuExamActivity.this);
                nameTv.setTextSize(15.5f);
                nameTv.setTextColor(G.INK);
                nameTv.setTypeface(Typeface.DEFAULT_BOLD);
                top.addView(nameTv, new LinearLayout.LayoutParams(0, -2, 1f));
                TextView cdTv = new TextView(SdjtuExamActivity.this);
                cdTv.setTextSize(12f);
                cdTv.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
                cdTv.setPadding(dp(8), 0, 0, 0);
                top.addView(cdTv);
                body.addView(top);

                TextView time = Ui.text(SdjtuExamActivity.this, body, "", 13.5f, G.INK);
                time.setTypeface(Typeface.MONOSPACE);
                time.setPadding(0, dp(4), 0, 0);

                TextView location = Ui.text(SdjtuExamActivity.this, body, "", 13f, G.SUB);
                location.setPadding(0, dp(2), 0, 0);

                TextView invigilator = Ui.text(SdjtuExamActivity.this, body, "", 12.5f, G.SUB);
                invigilator.setPadding(0, dp(2), 0, 0);
                invigilator.setLineSpacing(0f, 1.25f);

                View line = new View(SdjtuExamActivity.this);
                line.setBackgroundColor(G.LINE);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 1);
                lp.topMargin = dp(12);
                body.addView(line, lp);

                row.addView(body, new LinearLayout.LayoutParams(0, -2, 1f));
                h = new ExamRowHolder(rail, nameTv, cdTv, time, location, invigilator);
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

            h.nameTv.setText(entry.name);
            h.nameTv.setTextColor(muted ? G.MUTE : G.INK);

            h.cdTv.setText(cd);
            // 仅最近一场未考使用朱砂色（确保整屏朱砂 ≤ 2 处）
            h.cdTv.setTextColor(muted ? G.MUTE : (nearest ? G.alarm() : G.INK));

            h.timeTv.setText(entry.timeRaw.isEmpty() ? "考试时间待公布" : entry.timeRaw);
            h.timeTv.setTextColor(muted ? G.MUTE : G.INK);

            String detail = entry.room.isEmpty() ? "" : "考场 " + entry.room;
            if (!entry.seat.isEmpty()) detail += (detail.isEmpty() ? "" : "  ·  ") + "座位号 " + entry.seat;
            h.locationTv.setText(detail);
            h.locationTv.setTextColor(muted ? G.MUTE : G.SUB);
            h.locationTv.setVisibility(detail.isEmpty() ? View.GONE : View.VISIBLE);

            if (!entry.invigilator.isEmpty()) {
                h.invigilatorTv.setText(h.invigilatorTv.getContext().getString(R.string.text_sdjtu_exam_activity_h_invigilator_tv, entry.invigilator));
                h.invigilatorTv.setTextColor(muted ? G.MUTE : G.SUB);
                h.invigilatorTv.setVisibility(View.VISIBLE);
            } else {
                h.invigilatorTv.setText("");
                h.invigilatorTv.setVisibility(View.GONE);
            }
            row.setOnClickListener(v -> copyExamInfo(entry));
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
