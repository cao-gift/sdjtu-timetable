package com.ecut.campus;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.ecut.campus.data.FreeTime;
import com.ecut.campus.data.Timetable;
import com.ecut.campus.data.TimetableStore;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 三级页：共同空闲。
 * 支持顶部自由勾选任意同学组合实时重算、网格左右滑动切周、点击任意节次弹窗查看「谁空闲 / 谁在上什么课」。
 */
public class FreeTimeActivity extends AppCompatActivity {
    public static final String EXTRA_FRIEND = "friend";
    public static final String EXTRA_ALL = "all";

    private static final String[] DAYS = {"一", "二", "三", "四", "五", "六", "日"};

    private int week;
    private Timetable myTimetable;
    private final List<FriendStore.Friend> allFriends = new ArrayList<>();
    private final Set<String> selectedIds = new LinkedHashSet<>();
    private ScheduleSettings schedule;
    private String myStart;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        G.init(this);
        schedule = ScheduleSettingsStore.load(this);
        myTimetable = TimetableStore.load(this);
        myStart = WeekMath.normalizeToMonday(Prefs.semesterStartDate(this));
        week = Prefs.hasCurrentWeek(this) ? Prefs.currentWeek(this)
                : WeekMath.currentWeek(myStart, WeekMath.openWeekSpan(myStart));

        allFriends.addAll(FriendStore.load(this));
        String fid = getIntent().getStringExtra(EXTRA_FRIEND);
        boolean all = getIntent().getBooleanExtra(EXTRA_ALL, false);
        for (FriendStore.Friend f : allFriends) {
            if (all || f.id.equals(fid)) {
                selectedIds.add(f.id);
            }
        }
        if (selectedIds.isEmpty() && !allFriends.isEmpty()) {
            selectedIds.add(allFriends.get(0).id);
        }
        render();
    }

    /** 对方开学日期不同的话，按同一个自然周对齐；对方尚未开学时返回 0，绝不套用自己的周次。 */
    private int weekFor(Timetable t) {
        String start = WeekMath.normalizeToMonday(t.semester.startDate);
        return FreeTime.alignWeek(myStart, week, start);
    }

    private int lastWeekShiftDir;

    private void render() {
        int savedScrollY = 0;
        View contentRoot = findViewById(android.R.id.content);
        if (contentRoot instanceof android.view.ViewGroup && ((android.view.ViewGroup) contentRoot).getChildCount() > 0) {
            View first = ((android.view.ViewGroup) contentRoot).getChildAt(0);
            if (first instanceof android.widget.ScrollView) savedScrollY = first.getScrollY();
        }
        final int restoreY = savedScrollY;
        final int shiftDir = lastWeekShiftDir;
        lastWeekShiftDir = 0;
        List<String> names = new ArrayList<>();
        List<Timetable> tables = new ArrayList<>();
        List<ScheduleSettings> personSchedules = new ArrayList<>();
        names.add("我");
        tables.add(myTimetable);
        personSchedules.add(schedule);
        boolean hasStaleFriend = false;
        long staleCutoff = System.currentTimeMillis() - 14L * 24 * 3600_000L;
        for (FriendStore.Friend f : allFriends) {
            if (selectedIds.contains(f.id)) {
                names.add(f.name);
                tables.add(f.shared.timetable);
                ScheduleSettings fs = ScheduleSettings.fromShare(f.shared.schedule);
                personSchedules.add(fs != null ? fs : schedule);
                long stamp = f.shared.generatedAt > 0 ? f.shared.generatedAt : f.addedAt;
                if (stamp > 0 && stamp < staleCutoff) hasStaleFriend = true;
            }
        }
        int[] weeks = new int[tables.size()];
        for (int i = 0; i < tables.size(); i++) weeks[i] = weekFor(tables.get(i));

        String who = names.size() == 1 ? "仅自己"
                : (names.size() == 2 ? "我和" + names.get(1) : names.size() + " 人");
        LinearLayout col = Ui.page(this, "同学", "共同空闲", who + " · 点击格子看详情 · 左右滑动切周");

        // 自由勾选参与比对的同学胶囊条
        if (!allFriends.isEmpty()) {
            HorizontalScrollView hsv = new HorizontalScrollView(this);
            hsv.setHorizontalScrollBarEnabled(false);
            hsv.setOverScrollMode(View.OVER_SCROLL_NEVER);
            LinearLayout chips = new LinearLayout(this);
            chips.setOrientation(LinearLayout.HORIZONTAL);
            chips.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 2));

            TextView meChip = makeFilterChip("我", true);
            meChip.setAlpha(0.85f);
            chips.addView(meChip);

            for (FriendStore.Friend f : allFriends) {
                boolean on = selectedIds.contains(f.id);
                TextView chip = makeFilterChip(f.name, on);
                chip.setOnClickListener(v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    if (selectedIds.contains(f.id)) {
                        if (selectedIds.size() > 1) selectedIds.remove(f.id);
                    } else {
                        selectedIds.add(f.id);
                    }
                    render();
                });
                chips.addView(chip);
            }
            if (allFriends.size() >= 2) {
                boolean allOn = selectedIds.size() == allFriends.size();
                TextView allChip = makeFilterChip(allOn ? "已全选" : "全选", allOn);
                allChip.setOnClickListener(v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    if (allOn) {
                        selectedIds.clear();
                        selectedIds.add(allFriends.get(0).id);
                    } else {
                        for (FriendStore.Friend f : allFriends) selectedIds.add(f.id);
                    }
                    render();
                });
                chips.addView(allChip);
            }
            hsv.addView(chips);
            col.addView(hsv, new LinearLayout.LayoutParams(-1, -2));
        }

        // 周切换
        LinearLayout nav = new LinearLayout(this);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        TextView prev = navBtn("‹", v -> shiftWeek(-1));
        TextView title = new TextView(this);
        title.setText(title.getContext().getString(R.string.text_week_padded, week));
        title.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        title.setTextSize(20f);
        title.setTextColor(G.INK);
        title.setGravity(Gravity.CENTER);
        TextView next = navBtn("›", v -> shiftWeek(1));
        nav.addView(prev, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        nav.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        nav.addView(next, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-1, -2);
        nl.topMargin = Ui.dp(this, 10);
        col.addView(nav, nl);

        int sections = schedule.sectionCount();
        int days = Prefs.displayDays(this) == 5 ? 5 : 7;
        String[] starts = new String[tables.size()];
        starts[0] = myStart == null ? "" : myStart;
        for (int i = 1; i < tables.size(); i++) {
            String s = WeekMath.normalizeToMonday(tables.get(i).semester.startDate);
            starts[i] = s == null ? "" : s;
        }
        int[][] busyCount = new int[7][sections];
        for (int i = 0; i < tables.size(); i++) {
            boolean[][] b = FreeTime.busyOnBaseSchedule(
                    tables.get(i), starts[i], weeks[i], personSchedules.get(i), schedule);
            for (int d = 0; d < 7; d++) for (int s = 0; s < sections; s++) if (b[d][s]) busyCount[d][s]++;
        }

        Grid grid = new Grid(this, busyCount, days, sections, tables.size(),
                (dayIdx, secIdx) -> showSlotDetail(names, tables, starts, personSchedules, weeks, dayIdx + 1, secIdx + 1),
                this::shiftWeek);
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-1, Ui.dp(this, 34 + sections * 44));
        gl.topMargin = Ui.dp(this, 8);
        col.addView(grid, gl);
        if (shiftDir != 0 && GaugeMotion.enabled()) {
            float travel = shiftDir * Ui.dp(this, 22);
            grid.setTranslationX(travel);
            grid.setAlpha(0.68f);
            grid.animate().translationX(0f).alpha(1f)
                    .setDuration(GaugeMotion.DUR_STANDARD)
                    .setInterpolator(GaugeMotion.EASE_OUT)
                    .start();
            GaugeMotion.rollText(title, title.getText(), shiftDir);
        }

        // 文字汇总：每天连续的共同空闲
        Ui.label(this, col, "FREE · 都有空");
        LinearLayout card = Ui.card(this, col);
        int idx = 1;
        for (int d = 0; d < days; d++) {
            StringBuilder sb = new StringBuilder();
            int s = 0;
            while (s < sections) {
                if (busyCount[d][s] == 0) {
                    int e = s;
                    while (e + 1 < sections && busyCount[d][e + 1] == 0) e++;
                    if (sb.length() > 0) sb.append("\n");
                    sb.append(s + 1).append("–").append(e + 1).append(" 节  ")
                            .append(schedule.startTime(s + 1)).append("–").append(schedule.endTime(e + 1));
                    s = e + 1;
                } else s++;
            }
            if (sb.length() == 0) continue;
            Ui.row(this, card, String.format(java.util.Locale.US, "%02d", idx++), "周" + DAYS[d], sb.toString(), "", null);
        }
        if (idx == 1) Ui.row(this, card, "--", "这周没有大家都空的时段", "换一周或调整上方勾选的同学试试", "", null);

        TextView legend = new TextView(this);
        String baseLegend = tables.size() > 2
                ? "深色格子 = 所有人都有空；数字 = 有课人数；轻点任意格子查看谁有空"
                : "深色格子 = 你们都有空；轻点任意格子查看该节课程详情";
        if (hasStaleFriend) baseLegend += "\n提示：部分同学的分享课表已超过 14 天，调课记录可能已过期";
        legend.setText(baseLegend);
        legend.setTextSize(11.5f);
        legend.setTextColor(G.MUTE);
        legend.setPadding(0, Ui.dp(this, 12), 0, 0);
        col.addView(legend);
        if (restoreY > 0 && col.getParent() instanceof android.widget.ScrollView) {
            android.widget.ScrollView sv = (android.widget.ScrollView) col.getParent();
            sv.post(() -> sv.scrollTo(0, restoreY));
        }
    }

    private void shiftWeek(int delta) {
        int maxWeek = Math.max(25, Prefs.totalWeeks(this));
        int next = Math.max(1, Math.min(maxWeek, week + delta));
        if (next == week) return;
        lastWeekShiftDir = delta > 0 ? 1 : -1;
        week = next;
        render();
    }

    private void showSlotDetail(List<String> names, List<Timetable> tables, String[] starts,
                                List<ScheduleSettings> personSchedules, int[] weeks,
                                int dayOfWeek, int section) {
        FreeTime.SlotDetail detail = FreeTime.inspectSlot(
                names, tables, starts, personSchedules, schedule, weeks, dayOfWeek, section);
        String timeRange = schedule.startTime(section) + "–" + schedule.endTime(section);
        StringBuilder msg = new StringBuilder();
        if (!detail.freeNames.isEmpty()) {
            msg.append("有空（").append(detail.freeNames.size()).append(" 人）：")
                    .append(android.text.TextUtils.join("、", detail.freeNames));
        } else {
            msg.append("该时段全员有课");
        }
        if (!detail.busyDetails.isEmpty()) {
            msg.append("\n\n正在上课：\n");
            for (int i = 0; i < detail.busyDetails.size(); i++) {
                if (i > 0) msg.append('\n');
                msg.append("· ").append(detail.busyDetails.get(i));
            }
        }
        GaugeDialog.info(this,
                "WEEK " + (week < 10 ? "0" + week : week) + " · " + timeRange,
                "周" + DAYS[dayOfWeek - 1] + " 第 " + section + " 节",
                msg.toString(), "知道了", null, null);
    }

    private TextView makeFilterChip(String label, boolean selected) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(12.5f);
        tv.setPadding(Ui.dp(this, 12), Ui.dp(this, 7), Ui.dp(this, 12), Ui.dp(this, 7));
        Ui.choice(tv, selected, false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMarginEnd(Ui.dp(this, 8));
        tv.setLayoutParams(lp);
        return tv;
    }

    private TextView navBtn(String s, View.OnClickListener l) {
        TextView b = new TextView(this);
        b.setText(s);
        b.setTextSize(22f);
        b.setTextColor(G.INK);
        b.setGravity(Gravity.CENTER);
        b.setContentDescription("‹".equals(s) ? "上一周" : "下一周");
        b.setBackgroundResource(Ui.selectable(this, true));
        GaugeMotion.attachPress(b, GaugeMotion.PRESS_ICON);
        b.setOnClickListener(l);
        return b;
    }

    /** 刻度风格网格：发丝线 + 等宽节次；支持轻点任意格子查详情与左右滑动切换周次。 */
    static final class Grid extends View {
        interface OnCellTap { void onTap(int dayIdx, int sectionIdx); }
        interface OnWeekSwipe { void onSwipe(int delta); }

        private final int[][] busy;
        private final int days, sections, people;
        private final Paint line = new Paint(), fill = new Paint(), bar = new Paint(), text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF cellRect = new RectF();
        private final float d;
        private final GestureDetector detector;

        private final OnCellTap cellTap;
        private int clickDay, clickSection;
        private boolean tapped;

        public Grid(Context c) {
            this(c, new int[7][10], 7, 10, 0, null, null);
        }

        Grid(Context c, int[][] busy, int days, int sections, int people,
             OnCellTap onCellTap, OnWeekSwipe onWeekSwipe) {
            super(c);
            cellTap = onCellTap;
            setClickable(cellTap != null);
            this.busy = busy; this.days = days; this.sections = sections; this.people = people;
            int freeCells = 0;
            for (int x = 0; x < days; x++) {
                for (int y = 0; y < sections; y++) {
                    if (busy[x][y] == 0) freeCells++;
                }
            }
            setContentDescription("共同空闲网格，" + people + " 人比对，本周共有 " + freeCells + " 个全员空闲节次");
            d = c.getResources().getDisplayMetrics().density;
            line.setColor(G.LINE);
            line.setStrokeWidth(Math.max(1f, d * 0.6f));
            fill.setColor(G.alpha(G.INK, G.NIGHT ? 0x2E : 0x1A));
            bar.setColor(G.INK);
            text.setTypeface(Typeface.MONOSPACE);

            detector = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }

                @Override public boolean onSingleTapUp(MotionEvent e) {
                    float left = 26 * d, top = 26 * d;
                    if (e.getX() < left || e.getY() < top) return false;
                    float cw = (getWidth() - left) / days;
                    float ch = (getHeight() - top) / sections;
                    int x = (int) ((e.getX() - left) / cw);
                    int y = (int) ((e.getY() - top) / ch);
                    if (x >= 0 && x < days && y >= 0 && y < sections && onCellTap != null) {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        clickDay = x;
                        clickSection = y;
                        tapped = true;
                        return true;
                    }
                    return false;
                }

                @Override public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                    if (e1 == null || e2 == null) return false;
                    float dx = e2.getX() - e1.getX();
                    float dy = e2.getY() - e1.getY();
                    if (Math.abs(dx) > 48 * d && Math.abs(dx) > Math.abs(dy) * 1.4f && Math.abs(vx) > 300) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                        if (onWeekSwipe != null) onWeekSwipe.onSwipe(dx < 0 ? 1 : -1);
                        return true;
                    }
                    return false;
                }
            });
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            tapped = false;
            boolean handled = detector.onTouchEvent(event);
            if (tapped) return performClick();
            return handled || super.onTouchEvent(event);
        }

        @Override public boolean performClick() {
            boolean handled = super.performClick();
            if (cellTap == null) return handled;
            cellTap.onTap(clickDay, clickSection);
            return true;
        }

        @Override
        protected void onDraw(Canvas c) {
            float left = 26 * d, top = 26 * d;
            float cw = (getWidth() - left) / days;
            float ch = (getHeight() - top) / sections;
            text.setTextSize(11 * d);
            text.setTextAlign(Paint.Align.CENTER);
            text.setColor(G.MUTE);
            for (int x = 0; x < days; x++) {
                c.drawText(DAYS[x], left + cw * x + cw / 2, top - 9 * d, text);
            }
            for (int y = 0; y < sections; y++) {
                text.setColor(G.MUTE);
                c.drawText(String.format(java.util.Locale.US, "%02d", y + 1), left / 2, top + ch * y + ch / 2 + 4 * d, text);
                c.drawLine(left, top + ch * y, getWidth(), top + ch * y, line);
                for (int x = 0; x < days; x++) {
                    cellRect.set(left + cw * x + 2 * d, top + ch * y + 2 * d,
                            left + cw * (x + 1) - 2 * d, top + ch * (y + 1) - 2 * d);
                    int b = busy[x][y];
                    if (b == 0) {
                        c.drawRoundRect(cellRect, 3 * d, 3 * d, fill);
                        c.drawRect(cellRect.left, cellRect.top, cellRect.left + 2 * d, cellRect.bottom, bar);
                        text.setColor(G.INK);
                        c.drawText("空", cellRect.centerX(), cellRect.centerY() + 4 * d, text);
                    } else if (people > 2) {
                        text.setColor(G.MUTE);
                        c.drawText(b + "/" + people, cellRect.centerX(), cellRect.centerY() + 4 * d, text);
                    }
                }
            }
            c.drawLine(left, top + ch * sections, getWidth(), top + ch * sections, line);
        }
    }
}
