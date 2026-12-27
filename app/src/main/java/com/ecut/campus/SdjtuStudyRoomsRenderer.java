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

import com.ecut.campus.data.SdjtuStudyFormat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * 查空教室页面的条件构造、顶部条件卡、目标时段/节次筛选条与极简节次矩阵卡片渲染。
 * - 首行：「1号楼 305　可用至 16:20」（等宽时间直达决策）
 * - 第二行：极简节次矩阵（留白=空闲、填充=占用、短横线=未知、细竖线=当前节次）
 * - 支持「按目标起止节次找自习室」与「从现在起连空推荐」互补。
 */
final class SdjtuStudyRoomsRenderer {

    static final class RoomEntry {
        final String building, room, state, badge, untilPhrase;
        final List<SdjtuStudyFormat.PeriodSlot> periods;
        final int freeCount;
        final SdjtuStudyFormat.StudyRecommendation rec;

        RoomEntry(String building, String room, String state, String badge, String untilPhrase,
                  List<SdjtuStudyFormat.PeriodSlot> periods, int freeCount,
                  SdjtuStudyFormat.StudyRecommendation rec) {
            this.building = building;
            this.room = room;
            this.state = state;
            this.badge = badge;
            this.untilPhrase = untilPhrase == null ? "" : untilPhrase;
            this.periods = periods;
            this.freeCount = freeCount;
            this.rec = rec == null ? SdjtuStudyFormat.StudyRecommendation.EMPTY : rec;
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

    SdjtuStudyRoomsRenderer(Activity a) {
        this.a = a;
    }

    JSONObject defaultQueryRequest(int curWeek, int curDay) {
        return buildDefaultQueryRequest(a, curWeek, curDay);
    }

    /** 与桌面空闲教室组件共用的标准嵌套 roomConditions 请求构造器（#132）。 */
    static JSONObject buildDefaultQueryRequest(android.content.Context ctx, int curWeek, int curDay) {
        String campusVal = Prefs.studyRoomCampusValue(ctx);
        String campusHint = Prefs.effectiveStudyRoomCampusHint(ctx);
        String buildingVal = Prefs.studyRoomBuildingValue(ctx);
        String buildingHint = Prefs.effectiveStudyRoomBuildingHint(ctx);

        JSONObject cond = new JSONObject();
        if (!campusVal.isEmpty()) SdjtuStudyActivity.put(cond, "campus", campusVal);
        if (!buildingVal.isEmpty()) SdjtuStudyActivity.put(cond, "building", buildingVal);
        SdjtuStudyActivity.put(cond, "campusHint", campusHint);
        SdjtuStudyActivity.put(cond, "buildingHint", buildingHint);
        SdjtuStudyActivity.put(cond, "fallbackFirstBuilding", buildingVal.isEmpty());
        SdjtuStudyActivity.put(cond, "week", String.valueOf(curWeek));
        SdjtuStudyActivity.put(cond, "day", String.valueOf(curDay));
        SdjtuStudyActivity.put(cond, "period", "");
        SdjtuStudyActivity.put(cond, "room", "");
        SdjtuStudyActivity.put(cond, "requireBuilding", true);
        SdjtuStudyActivity.put(cond, "campusLabel", campusHint);
        SdjtuStudyActivity.put(cond, "buildingLabel", buildingHint.isEmpty() ? "默认教学楼" : buildingHint);
        SdjtuStudyActivity.put(cond, "weekLabel", "第" + curWeek + "周");
        SdjtuStudyActivity.put(cond, "dayLabel", SdjtuStudyFormat.weekdayLabel(curDay));

        JSONObject query = new JSONObject();
        SdjtuStudyActivity.put(query, "day", curDay);
        SdjtuStudyActivity.put(query, "period", "all");

        JSONObject req = new JSONObject();
        SdjtuStudyActivity.put(req, "roomAction", "query");
        SdjtuStudyActivity.put(req, "roomConditions", cond);
        SdjtuStudyActivity.put(req, "query", query);
        return req;
    }

    void renderHeroCard(LinearLayout heroCard, @Nullable JSONObject data, JSONObject request,
                        long syncedAt, int defaultWeek, int targetStartSec, int targetEndSec,
                        boolean busy, boolean awaitingLogin,
                        Runnable onQuery, Runnable onPick) {
        heroCard.removeAllViews();
        heroCard.setVisibility(View.VISIBLE);
        JSONObject cond = (data != null && data.optJSONObject("roomConditions") != null)
                ? data.optJSONObject("roomConditions")
                : request.optJSONObject("roomConditions");
        String campusFallback = Prefs.effectiveStudyRoomCampusHint(a);
        String buildingFallback = Prefs.effectiveStudyRoomBuildingHint(a);
        String campusLabel = labelOfOption(cond, "campuses", cond == null ? "" : cond.optString("campus"),
                cond == null ? campusFallback : cond.optString("campusLabel", campusFallback));
        String buildingLabel = labelOfOption(cond, "buildings", cond == null ? "" : cond.optString("building"),
                cond == null ? buildingFallback : cond.optString("buildingLabel", buildingFallback));
        String weekNum = cond == null ? "" : cond.optString("week");
        if (weekNum.isEmpty()) weekNum = String.valueOf(defaultWeek);
        int weekInt = parseIntSafe(weekNum, defaultWeek);
        int dayNum = data != null && data.optJSONObject("query") != null && data.optJSONObject("query").optInt("day") > 0
                ? data.optJSONObject("query").optInt("day")
                : (cond != null && !cond.optString("day").isEmpty()
                        ? parseIntSafe(cond.optString("day"), WeekMath.todayDayOfWeek())
                        : WeekMath.todayDayOfWeek());
        String periodLbl = cond == null ? "" : labelOfOption(cond, "periods", cond.optString("period"), cond.optString("periodLabel"));
        String roomFilter = cond == null ? "" : cond.optString("room").trim();

        TextView cap = text(11, G.MUTE);
        cap.setTypeface(Typeface.MONOSPACE);
        cap.setText(syncedAt > 0
                ? "QUERY · 实时查询 " + new SimpleDateFormat("HH:mm", Locale.US).format(new Date(syncedAt)) + "（不缓存）"
                : "QUERY · 实时查询（不缓存）");
        heroCard.addView(cap);

        TextView place = text(16, G.INK);
        place.setTypeface(Typeface.DEFAULT_BOLD);
        place.setPadding(0, dp(6), 0, dp(2));
        place.setText(place.getContext().getString(R.string.text_course_block_actions_name_tv,
                campusLabel,
                (buildingLabel.isEmpty() ? "" : "  ·  " + buildingLabel)));
        heroCard.addView(place);

        String dateLabel = SdjtuStudyFormat.formatQueryDate(
                WeekMath.normalizeToMonday(Prefs.semesterStartDate(a)), weekInt, dayNum);
        StringBuilder meta = new StringBuilder();
        meta.append("第 ").append(weekNum).append(" 周  ·  ").append(dateLabel);
        if (targetStartSec > 0 && targetEndSec >= targetStartSec) {
            meta.append("  ·  目标第 ").append(targetStartSec).append("–").append(targetEndSec).append(" 节连空");
        } else {
            meta.append("  ·  ").append(periodLbl.isEmpty() ? "全部节次" : periodLbl);
        }
        if (!roomFilter.isEmpty()) meta.append("  ·  教室 ").append(roomFilter);
        TextView sub = text(12.5f, G.SUB);
        sub.setTypeface(Typeface.MONOSPACE);
        sub.setPadding(0, dp(2), 0, 0);
        sub.setText(meta.toString());
        heroCard.addView(sub);

        LinearLayout actions = new LinearLayout(a);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(14), 0, 0);

        TextView queryBtn = Ui.button(a, busy ? "查询中…" : "查询", true, v -> onQuery.run());
        queryBtn.setEnabled(!busy && !awaitingLogin);
        actions.addView(queryBtn, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView pickBtn = Ui.button(a, "修改条件", false, v -> onPick.run());
        pickBtn.setEnabled(!busy && !awaitingLogin);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, -2, 1f);
        plp.setMarginStart(dp(10));
        actions.addView(pickBtn, plp);
        heroCard.addView(actions);

        heroCard.setClickable(false);
        heroCard.setOnClickListener(null);
    }

    /** 渲染节次筛选与「按目标时段找自习室」胶囊条；返回校正后的 selectedPeriodFilter。 */
    String renderPeriodBar(LinearLayout periodBarBox, @Nullable JSONObject data,
                           String selectedPeriodFilter, int targetStartSec, int targetEndSec,
                           java.util.function.Consumer<String> onSelectPeriod,
                           Runnable onPickTargetRange) {
        periodBarBox.removeAllViews();
        if (data == null) {
            periodBarBox.setVisibility(View.GONE);
            return selectedPeriodFilter;
        }
        JSONObject choices = data.optJSONObject("choices");
        JSONArray periods = choices == null ? null : choices.optJSONArray("periods");
        boolean rangeActive = targetStartSec > 0 && targetEndSec >= targetStartSec;
        if (!rangeActive && (periods == null || periods.length() <= 1)) {
            periodBarBox.setVisibility(View.GONE);
            return "";
        }
        periodBarBox.setVisibility(View.VISIBLE);

        addChip(periodBarBox, "全部时段", !rangeActive && selectedPeriodFilter.isEmpty(),
                v -> onSelectPeriod.accept(""));

        String rangeLabel = rangeActive
                ? "第 " + targetStartSec + "–" + targetEndSec + " 节连空 ×"
                : "按时段找自习室 ▾";
        addChip(periodBarBox, rangeLabel, rangeActive, v -> {
            if (rangeActive) onSelectPeriod.accept("");
            else onPickTargetRange.run();
        });

        if (periods != null && periods.length() > 1) {
            for (int i = 0; i < periods.length(); i++) {
                String p = periods.optString(i).trim();
                if (p.isEmpty()) continue;
                addChip(periodBarBox, SdjtuStudyFormat.shortPeriodLabel(p),
                        !rangeActive && p.equals(selectedPeriodFilter),
                        v -> onSelectPeriod.accept(p));
            }
        }
        return selectedPeriodFilter;
    }

    private void addChip(LinearLayout periodBarBox, String label, boolean selected, View.OnClickListener onClick) {
        TextView tv = new TextView(a);
        tv.setText(label);
        tv.setTextSize(12.5f);
        tv.setTypeface(selected ? Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) : Typeface.MONOSPACE);
        tv.setTextColor(selected ? G.ON_INK : G.SUB);
        tv.setPadding(dp(12), dp(7), dp(12), dp(7));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(G.GLASS ? 18 : 6));
        if (selected) {
            bg.setColor(G.INK);
        } else {
            bg.setColor(G.CARD);
            bg.setStroke(Math.max(1, dp(1)), G.CARD_STROKE);
        }
        tv.setBackground(bg);
        tv.setOnClickListener(onClick);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMarginEnd(dp(8));
        periodBarBox.addView(tv, lp);
    }

    void styleFreeOnlyButton(@Nullable TextView btn, boolean freeOnly) {
        if (btn == null) return;
        btn.setText(freeOnly ? "仅看空闲" : "全部教室");
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(G.GLASS ? 12 : 6));
        if (freeOnly) {
            bg.setColor(freeChipBg());
            btn.setTextColor(freeChipFg());
        } else {
            bg.setColor(G.CARD);
            bg.setStroke(Math.max(1, dp(1)), G.CARD_STROKE);
            btn.setTextColor(G.SUB);
        }
        btn.setBackground(bg);
    }

    RowsResult buildRows(@Nullable JSONObject data, String needle, String selectedPeriodFilter,
                         int targetStartSec, int targetEndSec,
                         boolean freeOnly, int actualCurrentWeek, int todayDayOfWeek,
                         int nowMinutes, ScheduleSettings schedule) {
        List<SdjtuStudyActivity.Item> items = new ArrayList<>();
        JSONArray records = data == null ? null : data.optJSONArray("rooms");
        JSONObject cond = data == null ? null : data.optJSONObject("roomConditions");
        String buildingHint = labelOfOption(cond, "buildings",
                cond == null ? "" : cond.optString("building"),
                cond == null ? "" : cond.optString("buildingLabel"));

        int queriedWeek = parseIntSafe(cond == null ? "" : cond.optString("week"), 0);
        if (queriedWeek <= 0 && data != null && data.optJSONObject("query") != null) {
            queriedWeek = data.optJSONObject("query").optInt("week", 0);
        }
        int queriedDay = data != null && data.optJSONObject("query") != null
                ? data.optJSONObject("query").optInt("day", 0) : 0;
        if (queriedDay <= 0 && cond != null) {
            queriedDay = parseIntSafe(cond.optString("day"), 0);
        }
        boolean isQueryingToday = (queriedWeek <= 0 || queriedWeek == actualCurrentWeek)
                && (queriedDay <= 0 || queriedDay == todayDayOfWeek);
        boolean rangeActive = targetStartSec > 0 && targetEndSec >= targetStartSec;

        List<RoomEntry> matched = new ArrayList<>();
        int totalRecords = records == null ? 0 : records.length();
        int totalFree = 0;
        int nowFreeCount = 0;
        int untilEndCount = 0;
        String untilEndTime = "";
        boolean fromNowActive = false;
        LinkedHashSet<String> distinctBuildings = new LinkedHashSet<>();
        int hiddenByFilterMatchCount = 0;
        String firstHiddenMatchName = "";

        for (int i = 0; i < totalRecords; i++) {
            JSONObject r = records.optJSONObject(i);
            if (r == null) continue;
            String rawName = r.optString("name");
            SdjtuStudyFormat.RoomLabel split = SdjtuStudyFormat.splitRoomLabel(rawName, buildingHint);
            boolean keywordMatched = needle.isEmpty()
                    || (rawName + " " + split.room + " " + split.building).toLowerCase(Locale.ROOT).contains(needle);
            String state;
            SdjtuStudyFormat.StudyRecommendation rec;

            if (rangeActive) {
                boolean rangeFree = SdjtuStudyFormat.isFreeForSectionRange(r, targetStartSec, targetEndSec);
                state = rangeFree ? "free" : "busy";
                if (rangeFree) totalFree++;
                if (!rangeFree) {
                    if (!needle.isEmpty() && keywordMatched) {
                        hiddenByFilterMatchCount++;
                        if (firstHiddenMatchName.isEmpty()) firstHiddenMatchName = split.room;
                    }
                    continue; // 目标时段模式只列全段连续空闲的房间
                }
                rec = SdjtuStudyFormat.evaluateTargetRange(r, targetStartSec, targetEndSec, schedule);
            } else {
                state = SdjtuStudyFormat.effectiveState(r, selectedPeriodFilter);
                if ("free".equals(state)) totalFree++;
                rec = SdjtuStudyFormat.evaluateStudy(
                        r, selectedPeriodFilter, isQueryingToday, nowMinutes, schedule);
                if (rec.fromNowMode) {
                    fromNowActive = true;
                    if (rec.streakSections > 0) {
                        nowFreeCount++;
                        if (rec.untilDayEnd) {
                            untilEndCount++;
                            if (untilEndTime.isEmpty()) untilEndTime = rec.untilTime;
                        }
                    }
                }
                if (freeOnly && !"free".equals(state)) {
                    if (!needle.isEmpty() && keywordMatched) {
                        hiddenByFilterMatchCount++;
                        if (firstHiddenMatchName.isEmpty()) firstHiddenMatchName = split.room;
                    }
                    continue;
                }
            }

            if (!keywordMatched) continue;
            if (!split.building.isEmpty()) distinctBuildings.add(split.building);

            String badge = rec.badgeOverride.isEmpty()
                    ? SdjtuStudyFormat.roomBadge(r, rangeActive ? "" : selectedPeriodFilter)
                    : rec.badgeOverride;
            String untilPhrase = SdjtuStudyFormat.availableUntilPhrase(rec, state);
            matched.add(new RoomEntry(split.building, split.room, state, badge, untilPhrase,
                    SdjtuStudyFormat.roomPeriods(r),
                    SdjtuStudyFormat.freePeriodCount(r), rec));
        }

        matched.sort((x, y) -> {
            boolean af = "free".equals(x.state), bf = "free".equals(y.state);
            if (af != bf) return af ? -1 : 1;
            if (x.rec.streakSections != y.rec.streakSections) {
                return Integer.compare(y.rec.streakSections, x.rec.streakSections);
            }
            if (x.rec.untilDayEnd != y.rec.untilDayEnd) {
                return x.rec.untilDayEnd ? -1 : 1;
            }
            if (!rangeActive && selectedPeriodFilter.isEmpty() && x.rec.maxAnyStreakSections != y.rec.maxAnyStreakSections) {
                return Integer.compare(y.rec.maxAnyStreakSections, x.rec.maxAnyStreakSections);
            }
            if (!rangeActive && selectedPeriodFilter.isEmpty() && x.freeCount != y.freeCount) {
                return Integer.compare(y.freeCount, x.freeCount);
            }
            return x.room.compareToIgnoreCase(y.room);
        });

        boolean showBuildingOnCard = distinctBuildings.size() > 1 || !buildingHint.isEmpty();
        for (RoomEntry e : matched) {
            items.add(SdjtuStudyActivity.Item.room(e, showBuildingOnCard));
        }

        String legend = "\n浅绿 空闲 · 浅灰 占用 · — 未知 · 竖线 当前节次";
        String countText;
        if (data == null) {
            countText = "";
        } else if (totalRecords == 0) {
            countText = "本次教务查询返回 0 间教室";
        } else if (matched.isEmpty()) {
            if (!needle.isEmpty() && hiddenByFilterMatchCount > 0) {
                String label = firstHiddenMatchName.isEmpty() ? needle : firstHiddenMatchName;
                countText = rangeActive
                        ? label + " 在第 " + targetStartSec + "–" + targetEndSec + " 节非全段空闲（可清除目标时段查看占用详情）"
                        : label + " 当前筛选时段无空闲（共 " + hiddenByFilterMatchCount + " 间匹配，点右侧切「全部教室」可查看占用）";
            } else {
                countText = rangeActive
                        ? "第 " + targetStartSec + "–" + targetEndSec + " 节暂无全段连续空闲教室（共查 " + totalRecords + " 间）"
                        : (freeOnly
                                ? "当前筛选时段暂无空闲教室（共 " + totalRecords + " 间，可切「全部教室」查看）"
                                : "本次结果未包含「" + needle + "」教室");
            }
        } else if (rangeActive) {
            countText = "第 " + targetStartSec + "–" + targetEndSec + " 节全段连空 "
                    + matched.size() + "/" + totalRecords + " 间" + legend;
        } else if (fromNowActive && selectedPeriodFilter.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            sb.append("显示 ").append(matched.size()).append(" 间 · 此刻起空闲 ")
                    .append(nowFreeCount).append("/").append(totalRecords).append(" 间");
            if (untilEndCount > 0 && !untilEndTime.isEmpty()) {
                sb.append("（").append(untilEndCount).append(" 间可连坐至 ").append(untilEndTime).append("）");
            }
            countText = sb.append(legend).toString();
        } else {
            String scopeLbl = selectedPeriodFilter.isEmpty()
                    ? "当天有空闲" : SdjtuStudyFormat.shortPeriodLabel(selectedPeriodFilter) + "空闲";
            countText = "显示 " + matched.size() + " 间 · " + scopeLbl + " "
                    + totalFree + "/" + totalRecords + " 间" + legend;
        }
        return new RowsResult(items, countText);
    }

    private static final int MAX_PERIOD_CELLS = 10;

    private static final class RoomHolder {
        final TextView roomTv;
        final TextView untilTv;
        final LinearLayout strip;
        final FrameLayout[] cellWraps = new FrameLayout[MAX_PERIOD_CELLS];
        final LinearLayout[] cells = new LinearLayout[MAX_PERIOD_CELLS];
        final GradientDrawable[] cellBgs = new GradientDrawable[MAX_PERIOD_CELLS];
        final TextView[] pLabels = new TextView[MAX_PERIOD_CELLS];
        final TextView[] stateTvs = new TextView[MAX_PERIOD_CELLS];
        final View[] cursors = new View[MAX_PERIOD_CELLS];
        final TextView hintTv;

        RoomHolder(TextView roomTv, TextView untilTv, LinearLayout strip, TextView hintTv) {
            this.roomTv = roomTv;
            this.untilTv = untilTv;
            this.strip = strip;
            this.hintTv = hintTv;
        }
    }

    View bindRoomCard(SdjtuStudyActivity.Item item, @Nullable View recycled,
                      String selectedPeriodFilter, int targetStartSec, int targetEndSec) {
        RoomEntry r = item.room;
        View root = recycled;
        RoomHolder h = root != null && root.getTag() instanceof RoomHolder ? (RoomHolder) root.getTag() : null;
        if (h == null) {
            LinearLayout outer = new LinearLayout(a);
            outer.setOrientation(LinearLayout.VERTICAL);
            outer.setPadding(0, 0, 0, dp(10));

            LinearLayout card = SdjtuStudyActivity.makeCard(a);
            LinearLayout top = new LinearLayout(a);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);

            TextView roomTv = text(16.5f, G.INK);
            roomTv.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            roomTv.setSingleLine(true);
            roomTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            top.addView(roomTv, new LinearLayout.LayoutParams(0, -2, 1f));

            TextView untilTv = text(13.5f, G.INK);
            untilTv.setPadding(dp(10), 0, 0, 0);
            untilTv.setSingleLine(true);
            top.addView(untilTv);
            card.addView(top);

            LinearLayout strip = new LinearLayout(a);
            strip.setOrientation(LinearLayout.HORIZONTAL);
            strip.setPadding(0, dp(10), 0, 0);
            card.addView(strip);

            TextView hintTv = text(11.5f, G.SUB);
            hintTv.setTypeface(Typeface.MONOSPACE);
            hintTv.setPadding(0, dp(6), 0, 0);
            card.addView(hintTv);

            h = new RoomHolder(roomTv, untilTv, strip, hintTv);
            int corner = dp(G.GLASS ? 8 : 5);
            for (int i = 0; i < MAX_PERIOD_CELLS; i++) {
                FrameLayout cellWrap = new FrameLayout(a);
                LinearLayout cell = new LinearLayout(a);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER);
                cell.setPadding(dp(3), dp(5), dp(3), dp(5));

                GradientDrawable cbg = new GradientDrawable();
                cbg.setCornerRadius(corner);
                cell.setBackground(cbg);

                TextView pLabel = text(10f, G.MUTE);
                pLabel.setTypeface(Typeface.MONOSPACE);
                pLabel.setSingleLine(true);
                cell.addView(pLabel);

                TextView stateTv = text(11f, G.MUTE);
                stateTv.setSingleLine(true);
                stateTv.setPadding(0, dp(1), 0, 0);
                cell.addView(stateTv);

                cellWrap.addView(cell, new FrameLayout.LayoutParams(-1, -2));

                View cursor = new View(a);
                GradientDrawable curBg = new GradientDrawable();
                curBg.setCornerRadius(dp(1));
                curBg.setColor(G.alarm());
                cursor.setBackground(curBg);
                FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                        Math.max(2, dp(2)), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START);
                clp.setMargins(dp(2), dp(5), 0, dp(5));
                cellWrap.addView(cursor, clp);

                LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(0, -2, 1f);
                if (i > 0) wlp.setMarginStart(dp(5));
                strip.addView(cellWrap, wlp);

                h.cellWraps[i] = cellWrap;
                h.cells[i] = cell;
                h.cellBgs[i] = cbg;
                h.pLabels[i] = pLabel;
                h.stateTvs[i] = stateTv;
                h.cursors[i] = cursor;
            }

            outer.addView(card);
            outer.setTag(h);
            root = outer;
        }

        String titleText = item.showBuilding
                ? SdjtuStudyFormat.formatCompactRoomTitle(r.building, r.room)
                : r.room;
        h.roomTv.setText(titleText);

        boolean busyNow = r.rec.fromNowMode && r.rec.streakSections == 0 && "free".equals(r.state);
        boolean hasUntil = r.untilPhrase.startsWith("可用至");
        int untilColor = hasUntil
                ? (r.rec.recommended ? freeChipFg() : G.INK)
                : (busyNow ? G.SUB : ("unknown".equals(r.state) ? warnChipFg() : G.MUTE));
        h.untilTv.setTextColor(untilColor);
        h.untilTv.setTypeface(Typeface.create(Typeface.MONOSPACE, hasUntil ? Typeface.BOLD : Typeface.NORMAL));
        h.untilTv.setText(r.untilPhrase);

        boolean rangeActive = targetStartSec > 0 && targetEndSec >= targetStartSec;
        int periodCount = Math.min(MAX_PERIOD_CELLS, r.periods.size());
        h.strip.setVisibility(periodCount > 0 ? View.VISIBLE : View.GONE);
        for (int i = 0; i < MAX_PERIOD_CELLS; i++) {
            if (i >= periodCount) {
                h.cellWraps[i].setVisibility(View.GONE);
                continue;
            }
            h.cellWraps[i].setVisibility(View.VISIBLE);
            SdjtuStudyFormat.PeriodSlot slot = r.periods.get(i);
            boolean isFree = "free".equals(slot.state);
            boolean isUnknown = "unknown".equals(slot.state);
            boolean focused = !rangeActive && !selectedPeriodFilter.isEmpty()
                    && selectedPeriodFilter.equals(slot.period);
            boolean inTargetRange = false;
            if (rangeActive) {
                int[] pr = SdjtuStudyFormat.parsePeriodRange(slot.period);
                if (pr != null && pr[1] >= targetStartSec && pr[0] <= targetEndSec) {
                    inTargetRange = true;
                }
            }
            boolean isCurrentSlot = !rangeActive && selectedPeriodFilter.isEmpty()
                    && r.rec.fromNowMode && i == r.rec.anchorSlotIndex;

            GradientDrawable cbg = h.cellBgs[i];
            if (isFree) {
                cbg.setColor(freeChipBg());
                if (inTargetRange) {
                    cbg.setStroke(Math.max(1, dp(1.4f)), G.INK);
                } else if (focused || isCurrentSlot) {
                    cbg.setStroke(Math.max(1, dp(1.4f)), freeChipFg());
                } else {
                    cbg.setStroke(0, 0);
                }
            } else if (isUnknown) {
                cbg.setColor(warnChipBg());
                if (focused || isCurrentSlot) {
                    cbg.setStroke(Math.max(1, dp(1.4f)), warnChipFg());
                } else {
                    cbg.setStroke(0, 0);
                }
            } else {
                cbg.setColor(G.CHIP);
                if (focused || isCurrentSlot) {
                    cbg.setStroke(Math.max(1, dp(1.4f)), focused ? G.INK : G.STROKE);
                } else {
                    cbg.setStroke(0, 0);
                }
            }

            int slotFg = isFree ? freeChipFg() : (isUnknown ? warnChipFg() : G.MUTE);
            h.pLabels[i].setTextColor(slotFg);
            h.pLabels[i].setText(slot.shortLabel.replace("节", ""));

            h.stateTvs[i].setTextColor(slotFg);
            h.stateTvs[i].setTypeface(isFree ? Typeface.DEFAULT_BOLD : Typeface.MONOSPACE);
            h.stateTvs[i].setText(isFree ? "空" : (isUnknown ? "—" : "占"));

            h.cursors[i].setVisibility(isCurrentSlot ? View.VISIBLE : View.GONE);
            h.cellWraps[i].setContentDescription(slot.shortLabel
                    + (isFree ? " 空闲" : isUnknown ? " 未知" : " 占用")
                    + (isCurrentSlot ? "，当前节次" : ""));
        }

        boolean showHint = !r.rec.hintText.isEmpty() && (rangeActive || busyNow || !hasUntil);
        h.hintTv.setVisibility(showHint ? View.VISIBLE : View.GONE);
        if (showHint) {
            h.hintTv.setTextColor(busyNow ? G.MUTE : G.SUB);
            h.hintTv.setText(r.rec.hintText);
        }
        return root;
    }

    static int freeChipBg() { return G.mix(G.OK, G.CARD, G.NIGHT ? 0.78f : 0.86f); }
    static int freeChipFg() { return G.OK; }
    static int warnChipBg() { return G.mix(G.WARN, G.CARD, G.NIGHT ? 0.78f : 0.86f); }
    static int warnChipFg() { return G.WARN; }

    static String labelOfOption(@Nullable JSONObject cond, String arrayKey, String value, String fallback) {
        if (cond != null && value != null && !value.isEmpty()) {
            JSONArray arr = cond.optJSONArray(arrayKey);
            for (int i = 0; arr != null && i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && value.equals(o.optString("value"))) {
                    String lbl = o.optString("label").trim();
                    if (!lbl.isEmpty()) return lbl;
                }
            }
        }
        return fallback == null ? "" : fallback;
    }

    private static int parseIntSafe(String s, int fallback) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return fallback; }
    }

    private TextView text(float sp, int color) {
        TextView t = new TextView(a);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private int dp(float n) { return Math.round(n * a.getResources().getDisplayMetrics().density); }
}
