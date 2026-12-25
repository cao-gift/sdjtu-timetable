package com.ecut.campus;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;

import androidx.annotation.Nullable;

import com.ecut.campus.data.ClassroomLabel;
import com.ecut.campus.data.Timetable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 纸墨风格高清课表图片渲染器（纯本地 Canvas）：
 * 暖白纸底（#F5F4F0）+ 发丝网格 + 等宽节次 + 24 色暖低饱和颜料课块 + 可选底部小二维码，
 * 可直接保存到手机相册作为锁屏/壁纸或分享给同学家人。
 */
final class TimetablePoster {

    private static final String[] DAY_HEADS = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};
    private static final int LIGHT_PAPER = 0xFFF5F4F0;
    private static final int LIGHT_CARD = 0xFFFBFAF7;
    private static final int LIGHT_INK = 0xFF111111;
    private static final int LIGHT_SUB = 0xFF55554F;
    private static final int LIGHT_MUTE = 0xFF9A9993;
    private static final int LIGHT_LINE = 0xFFE9E7E1;
    private static final int LIGHT_ACCENT = 0xFFFF4A1C;

    private static final int DARK_PAPER = 0xFF0E0E0D;
    private static final int DARK_CARD = 0xFF171715;
    private static final int DARK_INK = 0xFFECEAE4;
    private static final int DARK_SUB = 0xFFB0AFA8;
    private static final int DARK_MUTE = 0xFF706F6A;
    private static final int DARK_LINE = 0xFF232320;
    private static final int DARK_ACCENT = 0xFFFF5C33;

    private TimetablePoster() {}

    static final class Block {
        final Timetable.Course course;
        final int day, start, end;
        final int clippedSections;
        final boolean customTime;
        final String location, teacher, tag, customTimeLabel;

        Block(Timetable.Course course, int day, int start, int end, String location, String teacher) {
            this(course, day, start, end, 0, false, location, teacher, "", "");
        }

        Block(Timetable.Course course, int day, int start, int end, String location, String teacher, String tag) {
            this(course, day, start, end, 0, false, location, teacher, tag, "");
        }

        Block(Timetable.Course course, int day, int start, int end, int clippedSections,
              boolean customTime, String location, String teacher, String tag) {
            this(course, day, start, end, clippedSections, customTime, location, teacher, tag, "");
        }

        Block(Timetable.Course course, int day, int start, int end, int clippedSections,
              boolean customTime, String location, String teacher, String tag, String customTimeLabel) {
            this.course = course;
            this.day = day;
            this.start = start;
            this.end = end;
            this.clippedSections = Math.max(0, clippedSections);
            this.customTime = customTime;
            this.location = location;
            this.teacher = teacher;
            this.tag = tag == null ? "" : tag;
            this.customTimeLabel = customTimeLabel == null ? "" : customTimeLabel;
        }
    }

    /** 合并同天同课同教室相邻连堂时段（默认叠加停调课，不把超出 maxSections 的晚课压进末节）。 */
    static List<Block> collectBlocks(Timetable t, int week, int displayDays, int maxSections,
                                     List<String> hiddenPhrases) {
        return collectBlocks(t, "", week, displayDays, maxSections, null, hiddenPhrases, null);
    }

    static List<Block> collectBlocks(Timetable t, String semesterStart, int week, int displayDays,
                                     int maxSections, List<String> hiddenPhrases, int[] outOverflow) {
        return collectBlocks(t, semesterStart, week, displayDays, maxSections, null, hiddenPhrases, outOverflow);
    }

    /**
     * 收集指定周的有效展示课块：
     * - week > 0 时应用 WeekOverlay（剔除已停课/放假/已调走，加入补课/调入）；
     * - 自定义时间课程按真实起止时间映射，超出作息表的非标准时段不沿用失效原节次，计入 outOverflow[0]；
     * - 仅课程编号、课名、颜色、教师、教室、调课标签全部一致的普通相邻节次才允许连堂合并。
     */
    static List<Block> collectBlocks(Timetable t, String semesterStart, int week, int displayDays,
                                     int maxSections, @Nullable ScheduleSettings schedule,
                                     List<String> hiddenPhrases, int[] outOverflow) {
        List<Block> raw = new ArrayList<>();
        int overflow = 0;
        if (t == null || t.courses == null) {
            if (outOverflow != null && outOverflow.length > 0) outOverflow[0] = 0;
            return raw;
        }
        ScheduleSettings sched = schedule != null ? schedule : ScheduleSettings.createDefault();
        com.ecut.campus.data.WeekOverlay ov = week > 0
                ? com.ecut.campus.data.WeekOverlay.build(t, semesterStart == null ? "" : semesterStart, week)
                : com.ecut.campus.data.WeekOverlay.empty(0);

        for (Timetable.Course c : t.courses) {
            if (c == null || c.sessions == null) continue;
            for (Timetable.Session s : c.sessions) {
                if (s.dayOfWeek < 1 || s.dayOfWeek > displayDays) continue;
                if (week > 0 && (!s.isActive(week) || ov.cancelled.containsKey(s))) continue;
                overflow += addSessionBlock(raw, c, s, week, maxSections, sched, hiddenPhrases, "");
            }
        }
        if (week > 0) {
            for (com.ecut.campus.data.WeekOverlay.Extra ex : ov.extras) {
                Timetable.Session s = ex.session;
                if (s.dayOfWeek < 1 || s.dayOfWeek > displayDays) continue;
                overflow += addSessionBlock(raw, ex.course, s, week, maxSections, sched, hiddenPhrases, ex.label);
            }
        }
        if (outOverflow != null && outOverflow.length > 0) outOverflow[0] = overflow;

        Collections.sort(raw, Comparator.comparingInt((Block b) -> b.day)
                .thenComparingInt(b -> b.start)
                .thenComparing(b -> b.course.name == null ? "" : b.course.name));

        List<Block> merged = new ArrayList<>();
        for (Block cur : raw) {
            boolean combined = false;
            if (!cur.customTime) {
                for (int i = merged.size() - 1; i >= 0; i--) {
                    Block prev = merged.get(i);
                    if (!prev.customTime
                            && prev.day == cur.day
                            && prev.end + 1 == cur.start
                            && prev.end != 4 && prev.end != 8
                            && sameCourseForMerge(prev.course, cur.course)
                            && TextUtils.equals(prev.teacher, cur.teacher)
                            && TextUtils.equals(prev.tag, cur.tag)
                            && TextUtils.equals(prev.location, cur.location)) {
                        merged.set(i, new Block(prev.course, prev.day, prev.start, cur.end,
                                Math.max(prev.clippedSections, cur.clippedSections),
                                false, prev.location, prev.teacher, prev.tag));
                        combined = true;
                        break;
                    }
                }
            }
            if (!combined) merged.add(cur);
        }
        return merged;
    }

    private static int addSessionBlock(List<Block> raw, Timetable.Course c, Timetable.Session s,
                                       int week, int maxSections, ScheduleSettings sched,
                                       List<String> hiddenPhrases, String tag) {
        int rawStart;
        int rawEnd;
        if (s.hasCustomTime()) {
            if (com.ecut.campus.data.TimetableLayout.isCustomOutsideSchedule(s, sched)) {
                return 1; // 完全超出标准作息的非标准时段课，不错误绘入原选节次
            }
            int a = Timetable.Session.minutesOf(s.timeStart);
            int b = Timetable.Session.minutesOf(s.timeEnd);
            int first = Integer.MAX_VALUE, last = -1;
            int total = sched.sectionCount();
            for (int sec = 1; sec <= total; sec++) {
                if (sched.endMinutes(sec) > a && sched.startMinutes(sec) < b) {
                    first = Math.min(first, sec);
                    last = Math.max(last, sec);
                }
            }
            if (first > last) return 1;
            rawStart = first;
            rawEnd = last;
        } else {
            rawStart = s.startSection;
            rawEnd = s.endSection;
        }
        if (rawStart > maxSections) {
            return 1;
        }
        int st = Math.max(1, rawStart);
        int clipped = Math.max(0, rawEnd - maxSections);
        int ed = Math.max(st, Math.min(maxSections, rawEnd));
        String loc = ClassroomLabel.compact(s.location, hiddenPhrases);
        String teacher = week > 0 ? s.teacherFor(week, c.teacher).trim() : (c.teacher == null ? "" : c.teacher.trim());
        String customLabel = s.hasCustomTime() ? (s.timeStart + "–" + s.timeEnd) : "";
        raw.add(new Block(c, s.dayOfWeek, st, ed, clipped, s.hasCustomTime(), loc, teacher, tag, customLabel));
        return clipped > 0 ? 1 : 0;
    }

    private static boolean sameCourseForMerge(Timetable.Course a, Timetable.Course b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        String na = a.name == null ? "" : a.name.trim();
        String nb = b.name == null ? "" : b.name.trim();
        if (na.isEmpty() || !na.equals(nb)) return false;
        if (a.colorIndex != b.colorIndex) return false;
        String ca = a.code == null ? "" : a.code.trim();
        String cb = b.code == null ? "" : b.code.trim();
        if (!ca.equals(cb)) return false;
        String ka = a.key == null ? "" : a.key.trim();
        String kb = b.key == null ? "" : b.key.trim();
        return ka.isEmpty() || kb.isEmpty() || ka.equals(kb);
    }

    /** 渲染 1080px 宽的纸墨高清课表长图（默认浅色纸墨；week > 0 为指定周，week <= 0 为全学期概览）。 */
    static Bitmap render(Context c, Timetable timetable, ScheduleSettings sched, int week,
                         int displayDays, boolean includeQr, @Nullable String shareCode) {
        return render(c, timetable, sched, week, displayDays, includeQr, shareCode, false);
    }

    /** 渲染 1080px 宽的纸墨高清课表长图（支持浅纸墨 / 深墨底双主题、冲突并排与溢出提示）。 */
    static Bitmap render(Context c, Timetable timetable, ScheduleSettings sched, int week,
                         int displayDays, boolean includeQr, @Nullable String shareCode, boolean darkMode) {
        final int paper = darkMode ? DARK_PAPER : LIGHT_PAPER;
        final int card = darkMode ? DARK_CARD : LIGHT_CARD;
        final int ink = darkMode ? DARK_INK : LIGHT_INK;
        final int subCol = darkMode ? DARK_SUB : LIGHT_SUB;
        final int mute = darkMode ? DARK_MUTE : LIGHT_MUTE;
        final int line = darkMode ? DARK_LINE : LIGHT_LINE;
        final int accent = darkMode ? DARK_ACCENT : LIGHT_ACCENT;

        int days = displayDays == 5 ? 5 : 7;
        int sections = Math.max(8, sched.sectionCount());
        List<String> hidden = ClassroomLabel.parsePhrases(Prefs.hiddenLocationPhrases(c));
        int[] overflow = new int[1];
        List<Block> blocks = collectBlocks(timetable, Prefs.semesterStartDate(c), week, days, sections, sched, hidden, overflow);

        final int W = 1080;
        final int padX = 48;
        final int headerH = 190;
        final int dayHeadH = 56;
        final int rowH = 126;
        final int gridH = dayHeadH + sections * rowH;
        final int footerH = includeQr && shareCode != null && !shareCode.isEmpty() ? 200 : 114;
        final int H = headerH + gridH + footerH;

        Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        canvas.drawColor(paper);

        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);

        // ===== 顶部标题区 =====
        String semName = timetable != null && timetable.semester != null && !timetable.semester.name.isEmpty()
                ? timetable.semester.name : "山东交通学院";
        tp.setTypeface(Typeface.MONOSPACE);
        tp.setTextSize(22f);
        tp.setColor(mute);
        canvas.drawText("TIMETABLE · " + semName, padX, 74f, tp);

        tp.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        tp.setTextSize(62f);
        tp.setColor(ink);
        String title = week > 0 ? String.format(Locale.US, "第 %02d 周", week) : "本学期课表";
        canvas.drawText(title, padX, 144f, tp);

        String startDate = WeekMath.normalizeToMonday(Prefs.semesterStartDate(c));
        String sub = week > 0 && !startDate.isEmpty()
                ? WeekMath.weekRangeLabel(startDate, week) + "  ·  " + blocks.size() + " 节排课"
                : (timetable == null ? "0 门课程" : timetable.courses.size() + " 门课程");
        tp.setTypeface(Typeface.MONOSPACE);
        tp.setTextSize(23f);
        tp.setColor(subCol);
        float subW = tp.measureText(sub);
        canvas.drawText(sub, W - padX - subW, 140f, tp);

        // ===== 网格外框卡片 =====
        RectF gridCard = new RectF(padX, headerH, W - padX, headerH + gridH);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(card);
        canvas.drawRoundRect(gridCard, 18f, 18f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2f);
        paint.setColor(line);
        canvas.drawRoundRect(gridCard, 18f, 18f, paint);

        float railW = 92f;
        float gridLeft = gridCard.left + railW;
        float colW = (gridCard.right - gridLeft) / days;
        float bodyTop = gridCard.top + dayHeadH;

        // 星期表头
        int todayDow = WeekMath.todayDayOfWeek();
        int actualWeek = startDate.isEmpty() ? -1 : WeekMath.currentWeek(startDate, Prefs.totalWeeks(c));
        boolean isActualWeek = week > 0 && week == actualWeek;
        tp.setTextAlign(Paint.Align.CENTER);
        for (int d = 0; d < days; d++) {
            float cx = gridLeft + d * colW + colW / 2f;
            boolean isToday = isActualWeek && (d + 1) == todayDow;
            tp.setTypeface(isToday ? Typeface.DEFAULT_BOLD : Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tp.setTextSize(24f);
            tp.setColor(isToday ? accent : ink);
            canvas.drawText(DAY_HEADS[d], cx, gridCard.top + 38f, tp);
        }

        // 发丝网格线 + 左侧等宽节次轨
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.5f);
        paint.setColor(line);
        canvas.drawLine(gridCard.left, bodyTop, gridCard.right, bodyTop, paint);
        canvas.drawLine(gridLeft, gridCard.top, gridLeft, gridCard.bottom, paint);
        for (int d = 1; d < days; d++) {
            float x = gridLeft + d * colW;
            canvas.drawLine(x, bodyTop, x, gridCard.bottom, paint);
        }
        for (int s = 0; s < sections; s++) {
            float y = bodyTop + s * rowH;
            if (s > 0) canvas.drawLine(gridCard.left, y, gridCard.right, y, paint);
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            tp.setTextSize(24f);
            tp.setColor(ink);
            canvas.drawText(String.format(Locale.US, "%02d", s + 1),
                    gridCard.left + railW / 2f, y + rowH * 0.46f, tp);

            tp.setTypeface(Typeface.MONOSPACE);
            tp.setTextSize(17f);
            tp.setColor(mute);
            canvas.drawText(sched.startTime(s + 1),
                    gridCard.left + railW / 2f, y + rowH * 0.72f, tp);
        }

        // 为同一天重叠课块分配并排分栏，避免后画课块静默覆盖前画课块
        int n = blocks.size();
        int[] colIdx = new int[n];
        int[] colCnt = new int[n];
        for (int i = 0; i < n; i++) colCnt[i] = 1;
        for (int day = 1; day <= days; day++) {
            List<Integer> idxs = new ArrayList<>();
            for (int i = 0; i < n; i++) if (blocks.get(i).day == day) idxs.add(i);
            int p = 0;
            while (p < idxs.size()) {
                int clusterEnd = blocks.get(idxs.get(p)).end;
                int q = p + 1;
                while (q < idxs.size() && blocks.get(idxs.get(q)).start <= clusterEnd) {
                    clusterEnd = Math.max(clusterEnd, blocks.get(idxs.get(q)).end);
                    q++;
                }
                int clusterSize = q - p;
                if (clusterSize > 1) {
                    List<Integer> laneEnds = new ArrayList<>();
                    for (int k = p; k < q; k++) {
                        Block bk = blocks.get(idxs.get(k));
                        int lane = -1;
                        for (int l = 0; l < laneEnds.size(); l++) {
                            if (laneEnds.get(l) < bk.start) {
                                lane = l;
                                laneEnds.set(l, bk.end);
                                break;
                            }
                        }
                        if (lane < 0) {
                            lane = laneEnds.size();
                            laneEnds.add(bk.end);
                        }
                        colIdx[idxs.get(k)] = lane;
                    }
                    int totalLanes = Math.max(1, laneEnds.size());
                    for (int k = p; k < q; k++) colCnt[idxs.get(k)] = totalLanes;
                }
                p = q;
            }
        }

        // 绘制课程块（24 色直接与 TimetableView 同源，保证 App 内外零色差）
        TextPaint titlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        titlePaint.setTypeface(Typeface.DEFAULT_BOLD);
        TextPaint subPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);

        for (int i = 0; i < n; i++) {
            Block b = blocks.get(i);
            int bgCol = TimetableView.paletteBg(b.course.colorIndex, darkMode);
            int fgCol = TimetableView.paletteFg(b.course.colorIndex, darkMode);
            int lanes = Math.max(1, colCnt[i]);
            float dayLeft = gridLeft + (b.day - 1) * colW + 4f;
            float dayWidth = colW - 8f;
            float laneW = (dayWidth - (lanes - 1) * 3f) / lanes;
            float left = dayLeft + colIdx[i] * (laneW + 3f);
            float right = left + laneW;
            float top = bodyTop + (b.start - 1) * rowH + 4f;
            float bottom = bodyTop + b.end * rowH - 4f;
            RectF r = new RectF(left, top, right, bottom);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(bgCol);
            canvas.drawRoundRect(r, 8f, 8f, paint);

            paint.setColor(fgCol);
            canvas.drawRect(r.left, r.top + 6f, r.left + (lanes > 1 ? 3.5f : 5f), r.bottom - 6f, paint);

            float scale = lanes > 1 ? 0.84f : 1f;
            titlePaint.setTextSize((days == 5 ? 24f : 20f) * scale);
            subPaint.setTextSize((days == 5 ? 18.5f : 16f) * scale);

            int textW = Math.max(18, Math.round(r.width() - (lanes > 1 ? 14f : 22f)));
            float availH = r.height() - 16f;
            titlePaint.setColor(fgCol);
            subPaint.setColor(fgCol);
            subPaint.setAlpha(215);

            String baseName = b.course.name == null ? "" : b.course.name;
            String displayName = b.tag.isEmpty() ? baseName : ("[" + b.tag + "] " + baseName);
            StaticLayout nameL = StaticLayout.Builder.obtain(displayName, 0, displayName.length(), titlePaint, textW)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setMaxLines(4)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .build();

            canvas.save();
            canvas.clipRect(r.left + (lanes > 1 ? 7f : 12f), r.top + 8f, r.right - 6f, r.bottom - 8f);
            canvas.translate(r.left + (lanes > 1 ? 8f : 13f), r.top + 10f);
            nameL.draw(canvas);
            float cy = nameL.getHeight() + 5f;
            if (b.customTime && !b.customTimeLabel.isEmpty() && cy < availH - 14f) {
                StaticLayout timeL = StaticLayout.Builder.obtain(b.customTimeLabel, 0, b.customTimeLabel.length(), subPaint, textW)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setMaxLines(1)
                        .setEllipsize(TextUtils.TruncateAt.END)
                        .build();
                canvas.save();
                canvas.translate(0f, cy);
                timeL.draw(canvas);
                canvas.restore();
                cy += timeL.getHeight() + 3f;
            }
            if (!b.location.isEmpty() && cy < availH - 14f) {
                StaticLayout locL = StaticLayout.Builder.obtain(b.location, 0, b.location.length(), subPaint, textW)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setMaxLines(3)
                        .setEllipsize(TextUtils.TruncateAt.END)
                        .build();
                canvas.save();
                canvas.translate(0f, cy);
                locL.draw(canvas);
                canvas.restore();
                cy += locL.getHeight() + 3f;
            }
            if (!b.teacher.isEmpty() && cy < availH - 14f) {
                StaticLayout teaL = StaticLayout.Builder.obtain(b.teacher, 0, b.teacher.length(), subPaint, textW)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setMaxLines(1)
                        .setEllipsize(TextUtils.TruncateAt.END)
                        .build();
                canvas.save();
                canvas.translate(0f, cy);
                teaL.draw(canvas);
                canvas.restore();
            }
            canvas.restore();
        }

        // ===== 底部印记与可选二维码 =====
        float footTop = gridCard.bottom + 24f;
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.DEFAULT_BOLD);
        tp.setTextSize(26f);
        tp.setColor(ink);
        canvas.drawText("驴驴课表", padX, footTop + 44f, tp);

        tp.setTypeface(Typeface.MONOSPACE);
        tp.setTextSize(19f);
        tp.setColor(mute);
        String footSub = includeQr && shareCode != null && !shareCode.isEmpty()
                ? "纸墨课表 · 扫码可直接导入同学共同空闲"
                : "纸墨课表 · 离线本地渲染";
        if (overflow[0] > 0) {
            footSub += "  ·  另有 " + overflow[0] + " 节超出标准时段";
        }
        canvas.drawText(footSub, padX, footTop + 76f, tp);

        if (includeQr && shareCode != null && !shareCode.isEmpty()) {
            // 二维码始终深墨前景 + 浅纸静区，深色海报同样确保高对比扫码率
            Bitmap qr = QrBitmap.make(shareCode, 280, LIGHT_INK, LIGHT_CARD);
            if (qr != null) {
                int qrSize = 144;
                RectF qrBox = new RectF(W - padX - qrSize - 12f, footTop + 6f, W - padX, footTop + 6f + qrSize + 12f);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(LIGHT_CARD);
                canvas.drawRoundRect(qrBox, 10f, 10f, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.5f);
                paint.setColor(line);
                canvas.drawRoundRect(qrBox, 10f, 10f, paint);
                canvas.drawBitmap(qr, null,
                        new RectF(qrBox.left + 6f, qrBox.top + 6f, qrBox.right - 6f, qrBox.bottom - 6f), null);
                qr.recycle();
            }
        }
        return bmp;
    }

    /** 异步保存到手机相册 Pictures/驴驴课表（MediaStore 写入，无需存储权限，避免主线程 PNG 编码卡顿）。 */
    static void saveToGallery(Activity a, Bitmap bmp, String filename) {
        if (bmp == null || bmp.isRecycled()) return;
        final Bitmap snap = bmp.copy(bmp.getConfig() != null ? bmp.getConfig() : Bitmap.Config.ARGB_8888, false);
        if (snap == null) return;
        Context app = a.getApplicationContext();
        Bg.io(() -> {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Images.Media.DISPLAY_NAME, filename);
            v.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            v.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/驴驴课表");
            v.put(MediaStore.Images.Media.IS_PENDING, 1);
            ContentResolver cr = app.getContentResolver();
            Uri uri = null;
            try {
                uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                if (uri == null) throw new IllegalStateException("相册不可用");
                try (OutputStream os = cr.openOutputStream(uri)) {
                    if (os == null || !snap.compress(Bitmap.CompressFormat.PNG, 100, os)) {
                        throw new IllegalStateException("写入失败");
                    }
                }
                v.clear();
                v.put(MediaStore.Images.Media.IS_PENDING, 0);
                cr.update(uri, v, null, null);
                return "";
            } catch (Exception e) {
                if (uri != null) cr.delete(uri, null, null);
                return e.getMessage() == null ? "写入失败" : e.getMessage();
            } finally {
                snap.recycle();
            }
        }, err -> {
            if (a.isFinishing() || a.isDestroyed()) return;
            if (err == null || err.isEmpty()) {
                GaugeNotice.showLong(a, "课表图片已保存到相册 · Pictures/驴驴课表");
            } else {
                GaugeNotice.showLong(a, "保存失败：" + err);
            }
        });
    }

    /** 异步写入缓存并通过系统分享面板发送 PNG 图片。 */
    static void share(Activity a, Bitmap bmp, String filename) {
        if (bmp == null || bmp.isRecycled()) return;
        final Bitmap snap = bmp.copy(bmp.getConfig() != null ? bmp.getConfig() : Bitmap.Config.ARGB_8888, false);
        if (snap == null) return;
        Context app = a.getApplicationContext();
        Bg.io(() -> {
            try {
                File out = ShareFiles.exportFile(app, filename);
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    if (!snap.compress(Bitmap.CompressFormat.PNG, 100, fos)) {
                        throw new IllegalStateException("写入失败");
                    }
                }
                return out;
            } catch (Exception e) {
                return null;
            } finally {
                snap.recycle();
            }
        }, out -> {
            if (a.isFinishing() || a.isDestroyed()) return;
            if (out == null) {
                GaugeNotice.showLong(a, "分享图片生成失败");
            } else {
                ShareFiles.send(a, out, "image/png", null, "分享纸墨课表图片");
            }
        });
    }
}
