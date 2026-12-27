package com.ecut.campus;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.ecut.campus.data.GradesStore;
import com.ecut.campus.data.PlanProgress;
import com.ecut.campus.data.SdjtuStudyFormat;
import com.ecut.campus.data.TimetableStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 培养方案页面的统计卡（含毕业学分进度条）、学期刻度条、修读状态筛选条与可复用分类课程卡片渲染。
 */
final class SdjtuStudyPlanRenderer {

    static final int STATUS_ALL = 0, STATUS_UNTAKEN = 1, STATUS_IN_PROGRESS = 2, STATUS_PASSED = 3;

    static final class CourseEntry {
        final String name, code, term, credit, hours, nature, kind, status;
        final PlanProgress.Status progressStatus;
        final String scoreLabel;
        final PlanProgress.CourseMatch match;

        CourseEntry(String name, String code, String term, String credit,
                    String hours, String nature, String kind, String status,
                    PlanProgress.CourseMatch match) {
            this.name = name;
            this.code = code;
            this.term = term;
            this.credit = credit;
            this.hours = hours;
            this.nature = nature;
            this.kind = kind;
            this.status = status;
            this.match = match == null ? new PlanProgress.CourseMatch(PlanProgress.Status.UNTAKEN, "") : match;
            this.progressStatus = this.match.status;
            this.scoreLabel = this.match.scoreLabel;
        }
    }

    static final class RowsResult {
        final List<SdjtuStudyActivity.Item> items;
        final String tallyText;

        RowsResult(List<SdjtuStudyActivity.Item> items, String tallyText) {
            this.items = items;
            this.tallyText = tallyText;
        }
    }

    private final Activity a;
    private PlanProgress progressIndex;

    SdjtuStudyPlanRenderer(Activity a) {
        this.a = a;
    }

    void refreshLocalIndex() {
        progressIndex = PlanProgress.index(GradesStore.load(a), TimetableStore.load(a));
    }

    private PlanProgress progress() {
        if (progressIndex == null) refreshLocalIndex();
        return progressIndex;
    }

    void renderHeroCard(LinearLayout heroCard, @Nullable JSONObject data, @Nullable JSONObject choiceData,
                        long syncedAt, Runnable onSwitchPlan) {
        heroCard.removeAllViews();
        if (data == null) {
            heroCard.setVisibility(View.GONE);
            return;
        }
        heroCard.setVisibility(View.VISIBLE);
        heroCard.setClickable(false);
        heroCard.setOnClickListener(null);

        JSONArray allCourses = data.optJSONArray("courses");
        PlanProgress.Summary summary = progress().summarize(allCourses);

        LinearLayout top = new LinearLayout(a);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView cap = text(11, G.MUTE);
        cap.setTypeface(Typeface.MONOSPACE);
        String syncLabel = com.ecut.campus.data.SyncTimeFormat.formatLabel(syncedAt, System.currentTimeMillis());
        cap.setText(cap.getContext().getString(R.string.text_sdjtu_study_plan_renderer_cap, syncLabel));
        top.addView(cap, new LinearLayout.LayoutParams(0, -2, 1f));

        JSONObject options = choiceData != null ? choiceData : data;
        JSONArray plans = options == null ? null : options.optJSONArray("planChoices");
        if (plans != null && plans.length() > 1) {
            TextView switchPlan = text(12, G.INK);
            switchPlan.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            switchPlan.setText("切换方案 ›");
            switchPlan.setOnClickListener(v -> onSwitchPlan.run());
            top.addView(switchPlan);
        }
        heroCard.addView(top);

        String planName = data.optString("planChoice").trim();
        if (!planName.isEmpty()) {
            TextView pn = text(13.5f, G.SUB);
            pn.setPadding(0, dp(4), 0, dp(2));
            pn.setText(planName);
            heroCard.addView(pn);
        }

        LinearLayout metrics = new LinearLayout(a);
        metrics.setOrientation(LinearLayout.HORIZONTAL);
        metrics.setPadding(0, dp(10), 0, dp(2));
        if (summary.earnedCredits > 0 || summary.linkedLocalData) {
            metrics.addView(metricCol(SdjtuStudyFormat.formatCredit(summary.earnedCredits), "已获学分"),
                    new LinearLayout.LayoutParams(0, -2, 1f));
            metrics.addView(metricCol(SdjtuStudyFormat.formatCredit(summary.totalCredits), "方案总学分"),
                    new LinearLayout.LayoutParams(0, -2, 1f));
            metrics.addView(metricCol(String.valueOf(summary.requiredCount), "必修课（门）"),
                    new LinearLayout.LayoutParams(0, -2, 1f));
        } else {
            metrics.addView(metricCol(String.valueOf(summary.totalCourses), "总课程（门）"),
                    new LinearLayout.LayoutParams(0, -2, 1f));
            metrics.addView(metricCol(SdjtuStudyFormat.formatCredit(summary.totalCredits), "总学分"),
                    new LinearLayout.LayoutParams(0, -2, 1f));
            metrics.addView(metricCol(String.valueOf(summary.requiredCount), "必修课（门）"),
                    new LinearLayout.LayoutParams(0, -2, 1f));
        }
        heroCard.addView(metrics);

        if (summary.totalCredits > 0 && (summary.earnedCredits > 0 || summary.inProgressCredits > 0)) {
            FrameLayout track = new FrameLayout(a);
            track.setBackgroundColor(G.HAIR);
            View fill = new View(a);
            fill.setBackgroundColor(G.OK);
            track.addView(fill, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, dp(3));
            tlp.topMargin = dp(10);
            heroCard.addView(track, tlp);
            final double ratio = summary.completionRatio();
            track.post(() -> {
                ViewGroup.LayoutParams flp = fill.getLayoutParams();
                flp.width = Math.round(track.getWidth() * (float) ratio);
                fill.setLayoutParams(flp);
            });

            int pct = (int) Math.round(ratio * 100.0);
            StringBuilder progText = new StringBuilder();
            progText.append("毕业学分进度 ").append(pct).append("%  ·  已通过 ").append(summary.passedCount).append(" 门");
            if (summary.inProgressCount > 0) {
                progText.append("  ·  修读中 ").append(summary.inProgressCount).append(" 门（")
                        .append(SdjtuStudyFormat.formatCredit(summary.inProgressCredits)).append(" 学分）");
            }
            TextView progTv = text(11f, G.SUB);
            progTv.setTypeface(Typeface.MONOSPACE);
            progTv.setPadding(0, dp(6), 0, 0);
            progTv.setText(progText.toString());
            heroCard.addView(progTv);
        }
    }

    private LinearLayout metricCol(String value, String caption) {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView num = text(26, G.INK);
        num.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        num.setText(value);
        col.addView(num);
        TextView cap = text(11, G.MUTE);
        cap.setPadding(0, dp(2), 0, 0);
        cap.setText(caption);
        col.addView(cap);
        return col;
    }

    /** 渲染培养方案修读状态筛选胶囊（全部 / 未修 / 修读中 / 已通过）。 */
    void renderStatusFilterBar(LinearLayout bar, @Nullable JSONObject data, int selectedStatus,
                               java.util.function.IntConsumer onSelect) {
        bar.removeAllViews();
        if (data == null) {
            bar.setVisibility(View.GONE);
            return;
        }
        PlanProgress.Summary s = progress().summarize(data.optJSONArray("courses"));
        bar.setVisibility(View.VISIBLE);
        String[] labels = {
                "全部 (" + s.totalCourses + ")",
                "未修 (" + s.untakenCount + ")",
                "修读中 (" + s.inProgressCount + ")",
                "已通过 (" + s.passedCount + ")"
        };
        int[] modes = {STATUS_ALL, STATUS_UNTAKEN, STATUS_IN_PROGRESS, STATUS_PASSED};
        for (int i = 0; i < labels.length; i++) {
            final int mode = modes[i];
            boolean on = selectedStatus == mode;
            TextView tv = new TextView(a);
            tv.setText(labels[i]);
            tv.setTextSize(12f);
            tv.setTypeface(on ? Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) : Typeface.MONOSPACE);
            tv.setTextColor(on ? G.ON_INK : G.SUB);
            tv.setPadding(dp(11), dp(6), dp(11), dp(6));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(G.GLASS ? 16 : 5));
            if (on) {
                bg.setColor(G.INK);
            } else {
                bg.setColor(G.CARD);
                bg.setStroke(Math.max(1, dp(1)), G.CARD_STROKE);
            }
            tv.setBackground(bg);
            tv.setOnClickListener(v -> onSelect.accept(mode));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMarginEnd(dp(8));
            bar.addView(tv, lp);
        }
    }

    /** 渲染学期横向刻度条，返回校正后的 term。 */
    String renderTermBar(LinearLayout termBarBox, @Nullable JSONObject data, String currentTerm,
                         java.util.function.Consumer<String> onSelect) {
        termBarBox.removeAllViews();
        if (data == null) {
            termBarBox.setVisibility(View.GONE);
            return currentTerm;
        }
        JSONArray courses = data.optJSONArray("courses");
        LinkedHashSet<String> terms = new LinkedHashSet<>();
        for (int i = 0; courses != null && i < courses.length(); i++) {
            JSONObject c = courses.optJSONObject(i);
            if (c != null && !c.optString("term").trim().isEmpty()) {
                terms.add(c.optString("term").trim());
            }
        }
        if (terms.isEmpty()) {
            termBarBox.setVisibility(View.GONE);
            return "";
        }
        String effective = (!currentTerm.isEmpty() && !terms.contains(currentTerm)) ? "" : currentTerm;
        termBarBox.setVisibility(View.VISIBLE);
        addTermTab(termBarBox, "", "全部学期", effective, onSelect);
        for (String t : terms) {
            addTermTab(termBarBox, t, termLabel(t), effective, onSelect);
        }
        return effective;
    }

    private void addTermTab(LinearLayout termBarBox, String termId, String label, String selectedTerm,
                            java.util.function.Consumer<String> onSelect) {
        boolean selected = termId.equals(selectedTerm);
        LinearLayout tab = new LinearLayout(a);
        tab.setOrientation(LinearLayout.VERTICAL);
        tab.setPadding(0, 0, dp(18), 0);

        TextView tv = new TextView(a);
        tv.setText(label);
        tv.setTextSize(13f);
        tv.setTypeface(selected ? Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) : Typeface.MONOSPACE);
        tv.setTextColor(selected ? G.INK : G.MUTE);
        tv.setPadding(0, dp(4), 0, dp(8));
        tv.setSingleLine(true);
        tab.addView(tv);

        View line = new View(a);
        line.setBackgroundColor(selected ? G.INK : 0x00000000);
        tab.addView(line, new LinearLayout.LayoutParams(-1, dp(2)));

        tab.setOnClickListener(v -> onSelect.accept(termId));
        termBarBox.addView(tab);
    }

    static String termLabel(String value) {
        return value.matches("[0-9]{1,2}") ? "第" + value + "学期" : value;
    }

    RowsResult buildRows(@Nullable JSONObject data, String needle, String term, int statusFilter) {
        List<SdjtuStudyActivity.Item> items = new ArrayList<>();
        JSONArray records = data == null ? null : data.optJSONArray("courses");
        PlanProgress idxProgress = progress();
        Map<String, List<CourseEntry>> groups = new LinkedHashMap<>();
        Map<String, Double> groupCredits = new LinkedHashMap<>();
        int count = 0;
        double filteredCredit = 0.0;

        for (int i = 0; records != null && i < records.length(); i++) {
            JSONObject c = records.optJSONObject(i);
            if (c == null) continue;
            String name = c.optString("name").trim();
            String code = c.optString("code").trim();
            if (!needle.isEmpty() && !(name + " " + code).toLowerCase(Locale.ROOT).contains(needle)) continue;
            String sem = c.optString("term").trim();
            if (!term.isEmpty() && !term.equals(sem)) continue;

            String rawStatus = c.optString("status").trim();
            PlanProgress.CourseMatch match = idxProgress.match(code, name, rawStatus);
            if (statusFilter == STATUS_PASSED && match.status != PlanProgress.Status.PASSED) continue;
            if (statusFilter == STATUS_IN_PROGRESS && match.status != PlanProgress.Status.IN_PROGRESS) continue;
            if (statusFilter == STATUS_UNTAKEN && (match.status == PlanProgress.Status.PASSED
                    || match.status == PlanProgress.Status.IN_PROGRESS)) continue;

            String section = c.optString("system").trim();
            if (section.isEmpty()) section = c.optString("nature").trim();
            if (section.isEmpty()) section = "培养方案课程";

            double cr = SdjtuStudyFormat.parseCredit(c.optString("credit"));
            filteredCredit += cr;
            count++;

            CourseEntry ce = new CourseEntry(
                    name, code, sem.isEmpty() ? "" : termLabel(sem),
                    c.optString("credit").trim(),
                    c.optString("hours").trim(),
                    c.optString("nature").trim(),
                    c.optString("kind").trim(),
                    rawStatus,
                    match);
            groups.computeIfAbsent(section, k -> new ArrayList<>()).add(ce);
            groupCredits.put(section, groupCredits.getOrDefault(section, 0.0) + cr);
        }

        for (Map.Entry<String, List<CourseEntry>> g : groups.entrySet()) {
            double gCredit = groupCredits.getOrDefault(g.getKey(), 0.0);
            items.add(SdjtuStudyActivity.Item.group(g.getKey(),
                    g.getValue().size() + " 门 · " + SdjtuStudyFormat.formatCredit(gCredit) + " 学分"));
            List<CourseEntry> list = g.getValue();
            for (int idx = 0; idx < list.size(); idx++) {
                items.add(SdjtuStudyActivity.Item.course(list.get(idx), idx == 0, idx == list.size() - 1));
            }
        }

        String countText;
        if (data == null) {
            countText = "";
        } else if (count == 0) {
            boolean any = records != null && records.length() > 0;
            countText = any ? "没有符合筛选条件的课程" : "此方案未列出计划课程";
        } else {
            countText = count + " 门课程 · 共 " + SdjtuStudyFormat.formatCredit(filteredCredit) + " 学分";
        }
        return new RowsResult(items, countText);
    }

    View bindGroupRow(SdjtuStudyActivity.Item item, @Nullable View recycled) {
        LinearLayout row = (LinearLayout) recycled;
        if (row == null) {
            row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(2), dp(16), dp(2), dp(8));
            TextView left = text(13.5f, G.INK);
            left.setTypeface(Typeface.DEFAULT_BOLD);
            row.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView right = text(11.5f, G.MUTE);
            right.setTypeface(Typeface.MONOSPACE);
            row.addView(right);
        }
        ((TextView) row.getChildAt(0)).setText(item.title);
        ((TextView) row.getChildAt(1)).setText(item.subtitle);
        return row;
    }

    /** 轻量 ViewHolder：复用培养方案课程卡片视图树，避免高年级 80+ 门课滚动时频繁 new View。 */
    private static final class CourseHolder {
        final LinearLayout wrap, box, rightBox;
        final com.ecut.campus.view.FlowLayout tagRow;
        final GradientDrawable boxBg;
        final android.graphics.drawable.LayerDrawable boxLayer;
        final int strokePx;
        final View hair;
        final TextView titleTv, metaTv, creditNumTv;
        final TextView[] badgePool = new TextView[4];
        final GradientDrawable[] badgeBgs = new GradientDrawable[4];

        CourseHolder(Activity a, int dp16, int dp13, int dp12, int dp6, int dp4, int dp3, int dp7, int dp2) {
            wrap = new LinearLayout(a);
            wrap.setOrientation(LinearLayout.VERTICAL);

            box = new LinearLayout(a);
            box.setOrientation(LinearLayout.VERTICAL);
            strokePx = Math.max(1, dp2 / 2);
            boxBg = new GradientDrawable();
            boxBg.setColor(G.CARD);
            boxBg.setStroke(strokePx, G.CARD_STROKE);
            boxLayer = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{boxBg});
            box.setBackground(boxLayer);

            hair = new View(a);
            hair.setBackgroundColor(G.LINE);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, 1);
            hlp.setMargins(dp16, 0, dp16, 0);
            box.addView(hair, hlp);

            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp16, dp13, dp16, dp13);

            LinearLayout left = new LinearLayout(a);
            left.setOrientation(LinearLayout.VERTICAL);

            titleTv = new TextView(a);
            titleTv.setTextSize(15f);
            titleTv.setTextColor(G.INK);
            titleTv.setTypeface(Typeface.DEFAULT_BOLD);
            left.addView(titleTv);

            metaTv = new TextView(a);
            metaTv.setTextSize(12f);
            metaTv.setTextColor(G.SUB);
            metaTv.setTypeface(Typeface.MONOSPACE);
            metaTv.setPadding(0, dp3, 0, 0);
            left.addView(metaTv);

            tagRow = new com.ecut.campus.view.FlowLayout(a);
            tagRow.setPadding(0, dp6, 0, 0);
            for (int i = 0; i < badgePool.length; i++) {
                TextView pill = new TextView(a);
                pill.setTextSize(10.5f);
                pill.setTypeface(Typeface.DEFAULT_BOLD);
                pill.setPadding(dp7, dp2, dp7, dp2);
                GradientDrawable pbg = new GradientDrawable();
                pbg.setCornerRadius(dp4);
                pill.setBackground(pbg);
                tagRow.addView(pill, new ViewGroup.LayoutParams(-2, -2));
                badgePool[i] = pill;
                badgeBgs[i] = pbg;
            }
            left.addView(tagRow, new LinearLayout.LayoutParams(-1, -2));

            row.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));

            rightBox = new LinearLayout(a);
            rightBox.setOrientation(LinearLayout.VERTICAL);
            rightBox.setGravity(Gravity.END);
            rightBox.setPadding(dp12, 0, 0, 0);
            creditNumTv = new TextView(a);
            creditNumTv.setTextSize(18f);
            creditNumTv.setTextColor(G.INK);
            creditNumTv.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            rightBox.addView(creditNumTv);
            TextView crCap = new TextView(a);
            crCap.setTextSize(10.5f);
            crCap.setTextColor(G.MUTE);
            crCap.setText("学分");
            rightBox.addView(crCap);
            row.addView(rightBox);

            box.addView(row);
            wrap.addView(box);
            wrap.setTag(this);
        }
    }

    View bindCourseCard(SdjtuStudyActivity.Item item, @Nullable View recycled) {
        CourseHolder h;
        if (recycled != null && recycled.getTag() instanceof CourseHolder) {
            h = (CourseHolder) recycled.getTag();
        } else {
            h = new CourseHolder(a, dp(16), dp(13), dp(12), dp(6), dp(4), dp(3), dp(7), dp(2));
        }

        CourseEntry c = item.course;
        h.wrap.setPadding(0, 0, 0, item.lastInCard ? dp(6) : 0);

        float rad = dp(G.CARD_RADIUS);
        float topR = item.firstInCard ? rad : 0f;
        float botR = item.lastInCard ? rad : 0f;
        h.boxBg.setColor(G.CARD);
        h.boxBg.setStroke(h.strokePx, G.CARD_STROKE);
        h.boxBg.setCornerRadii(new float[]{topR, topR, topR, topR, botR, botR, botR, botR});
        h.boxLayer.setLayerInset(0, 0, item.firstInCard ? 0 : -h.strokePx, 0, item.lastInCard ? 0 : -h.strokePx);
        h.box.setBackground(h.boxLayer);
        h.hair.setVisibility(item.firstInCard ? View.GONE : View.VISIBLE);

        h.titleTv.setText(c.name);

        List<String> metaParts = new ArrayList<>();
        if (!c.code.isEmpty()) metaParts.add(c.code);
        if (!c.term.isEmpty()) metaParts.add(c.term);
        if (!c.hours.isEmpty()) metaParts.add(c.hours + " 学时");
        if (metaParts.isEmpty()) {
            h.metaTv.setVisibility(View.GONE);
        } else {
            h.metaTv.setVisibility(View.VISIBLE);
            h.metaTv.setText(android.text.TextUtils.join(" · ", metaParts));
        }

        // 组装标签：修读状态（联动成绩与课表）优先放首位，再跟课程性质与类别
        List<String> badgeTexts = new ArrayList<>(4);
        List<Integer> badgeBgColors = new ArrayList<>(4);
        List<Integer> badgeFgColors = new ArrayList<>(4);

        boolean hasTrace = c.progressStatus != PlanProgress.Status.UNTAKEN;
        if (c.progressStatus == PlanProgress.Status.PASSED) {
            String lbl = c.scoreLabel.isEmpty() || "已通过".equals(c.scoreLabel)
                    ? "已通过 ›" : "已通过 · " + c.scoreLabel + " ›";
            badgeTexts.add(lbl);
            badgeBgColors.add(SdjtuStudyRoomsRenderer.freeChipBg());
            badgeFgColors.add(SdjtuStudyRoomsRenderer.freeChipFg());
        } else if (c.progressStatus == PlanProgress.Status.IN_PROGRESS) {
            badgeTexts.add("修读中 ›");
            badgeBgColors.add(G.INK);
            badgeFgColors.add(G.ON_INK);
        } else if (c.progressStatus == PlanProgress.Status.FAILED) {
            badgeTexts.add((c.scoreLabel.isEmpty() ? "未通过" : "未通过 · " + c.scoreLabel) + " ›");
            badgeBgColors.add(SdjtuStudyRoomsRenderer.warnChipBg());
            badgeFgColors.add(SdjtuStudyRoomsRenderer.warnChipFg());
        } else if (!c.status.isEmpty()) {
            badgeTexts.add(c.status);
            badgeBgColors.add(G.CHIP);
            badgeFgColors.add(G.SUB);
        }

        if (!c.nature.isEmpty() && badgeTexts.size() < h.badgePool.length) {
            badgeTexts.add(c.nature);
            badgeBgColors.add(G.CHIP);
            badgeFgColors.add(G.SUB);
        }
        if (!c.kind.isEmpty() && !c.kind.equals(c.nature) && badgeTexts.size() < h.badgePool.length) {
            badgeTexts.add(c.kind);
            badgeBgColors.add(G.CHIP);
            badgeFgColors.add(G.SUB);
        }

        if (badgeTexts.isEmpty()) {
            h.tagRow.setVisibility(View.GONE);
        } else {
            h.tagRow.setVisibility(View.VISIBLE);
            for (int i = 0; i < h.badgePool.length; i++) {
                if (i < badgeTexts.size()) {
                    h.badgePool[i].setVisibility(View.VISIBLE);
                    h.badgePool[i].setText(badgeTexts.get(i));
                    h.badgePool[i].setTextColor(badgeFgColors.get(i));
                    h.badgeBgs[i].setColor(badgeBgColors.get(i));
                } else {
                    h.badgePool[i].setVisibility(View.GONE);
                }
            }
        }

        if (c.credit.isEmpty()) {
            h.rightBox.setVisibility(View.GONE);
        } else {
            h.rightBox.setVisibility(View.VISIBLE);
            h.creditNumTv.setText(c.credit);
        }
        if (hasTrace) {
            h.box.setClickable(true);
            h.box.setOnClickListener(v -> showTraceDialog(c));
        } else {
            h.box.setClickable(false);
            h.box.setOnClickListener(null);
        }
        return h.wrap;
    }

    /** 展示单门培养方案课程的修读状态匹配溯源（命中学期、课程号、课程名、成绩来源与同名候选）。 */
    private void showTraceDialog(CourseEntry c) {
        PlanProgress.CourseMatch m = c.match;
        StringBuilder msg = new StringBuilder();
        msg.append("方案课程：").append(c.name);
        if (!c.code.isEmpty()) msg.append("（").append(c.code).append("）");
        if (!c.term.isEmpty()) msg.append("\n计划学期：").append(c.term);
        msg.append("\n\n判定依据：").append(m.explanation());

        if (m.matchedRecord != null) {
            PlanProgress.TraceRecord r = m.matchedRecord;
            msg.append("\n\n命中记录：");
            msg.append("\n· 数据来源：").append(r.origin);
            msg.append("\n· 所在学期：").append(r.termDisplay());
            msg.append("\n· 课程名称：").append(r.name);
            msg.append("\n· 课程编号：").append(r.code.isEmpty() ? "无（旧记录缺少课程号）" : r.code);
            if (!r.score.isEmpty()) {
                msg.append("\n· 成绩状态：").append(r.score);
            }
        } else if (m.source == PlanProgress.MatchSource.PLAN_RAW_STATUS && !c.status.isEmpty()) {
            msg.append("\n\n教务原状态：").append(c.status);
        }

        if (m.candidates.size() > 1) {
            msg.append("\n\n同名候选记录（共 ").append(m.candidates.size()).append(" 条）：");
            int shown = Math.min(5, m.candidates.size());
            for (int i = 0; i < shown; i++) {
                PlanProgress.TraceRecord cand = m.candidates.get(i);
                msg.append("\n").append(i + 1).append(". [").append(cand.origin).append("] ")
                        .append(cand.termId.isEmpty() ? "未标学期" : cand.termId)
                        .append(" · ").append(cand.name)
                        .append(cand.code.isEmpty() ? "（无课号）" : "（" + cand.code + "）");
                if (!cand.score.isEmpty()) msg.append(" · ").append(cand.score);
            }
        }

        String statusTitle = c.progressStatus == PlanProgress.Status.PASSED ? "已通过"
                : c.progressStatus == PlanProgress.Status.IN_PROGRESS ? "修读中" : "未通过";
        GaugeDialog.info(a, "TRACE · 修读状态溯源",
                c.name + " · " + statusTitle,
                msg.toString(), "知道了", null, null);
    }

    private TextView text(float sp, int color) {
        TextView t = new TextView(a);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private int dp(float n) { return Math.round(n * a.getResources().getDisplayMetrics().density); }
}
