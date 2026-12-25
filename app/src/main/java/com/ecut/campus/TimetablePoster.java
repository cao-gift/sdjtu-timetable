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
    private static final int PAPER = 0xFFF5F4F0;
    private static final int CARD = 0xFFFBFAF7;
    private static final int INK = 0xFF111111;
    private static final int SUB = 0xFF55554F;
    private static final int MUTE = 0xFF9A9993;
    private static final int LINE = 0xFFE9E7E1;
    private static final int ACCENT = 0xFFFF4A1C;

    private static final int[] LIGHT_BG = {
            0xFFEFE2CC, 0xFFDDE5D6, 0xFFDCE1E6, 0xFFEDE0DD, 0xFFE3DDE8, 0xFFDAE6E4,
            0xFFF0E6CC, 0xFFE5DFD5, 0xFFDFEAEE, 0xFFECE2EA, 0xFFE4E9D7, 0xFFEFDFD3,
            0xFFEAE3CB, 0xFFD9E6DC, 0xFFDEE2EC, 0xFFEFE0E4, 0xFFE1DEE9, 0xFFDCE5DF,
            0xFFF1E4D1, 0xFFE6E3DB, 0xFFDBE7EB, 0xFFE9DFDF, 0xFFE6EAD4, 0xFFECDCD0
    };
    private static final int[] LIGHT_FG = {
            0xFF6B4A1E, 0xFF3E5236, 0xFF384756, 0xFF6E3B35, 0xFF4F3E61, 0xFF2D5350,
            0xFF6B5319, 0xFF52493D, 0xFF2C5060, 0xFF633E5A, 0xFF49572B, 0xFF6F4229,
            0xFF635022, 0xFF2E543D, 0xFF394664, 0xFF6C394A, 0xFF474066, 0xFF335243,
            0xFF704A1F, 0xFF4E4B41, 0xFF2C4E5D, 0xFF633D3F, 0xFF4F5928, 0xFF6C3E2A
    };

    private TimetablePoster() {}

    static final class Block {
        final Timetable.Course course;
        final int day, start, end;
        final int clippedSections;
        final boolean customTime;
        final String location, teacher, tag;

        Block(Timetable.Course course, int day, int start, int end, String location, String teacher) {
            this(course, day, start, end, 0, false, location, teacher, "");
        }

        Block(Timetable.Course course, int day, int start, int end, String location, String teacher, String tag) {
            this(course, day, start, end, 0, false, location, teacher, tag);
        }

        Block(Timetable.Course course, int day, int start, int end, int clippedSections,
              boolean customTime, String location, String teacher, String tag) {
            this.course = course;
            this.day = day;
            this.start = start;
            this.end = end;
            this.clippedSections = Math.max(0, clippedSections);
            this.customTime = customTime;
            this.location = location;
            this.teacher = teacher;
            this.tag = tag == null ? "" : tag;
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
        raw.add(new Block(c, s.dayOfWeek, st, ed, clipped, s.hasCustomTime(), loc, teacher, tag));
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

    /** 渲染 1080px 宽的纸墨高清课表长图（week > 0 为指定周，week <= 0 为全学期概览）。 */
    static Bitmap render(Context c, Timetable timetable, ScheduleSettings sched, int week,
                         int displayDays, boolean includeQr, @Nullable String shareCode) {
        int days = displayDays == 5 ? 5 : 7;
        int sections = Math.max(8, sched.sectionCount());
        List<String> hidden = ClassroomLabel.parsePhrases(Prefs.hiddenLocationPhrases(c));
        List<Block> blocks = collectBlocks(timetable, Prefs.semesterStartDate(c), week, days, sections, sched, hidden, null);

        final int W = 1080;
        final int padX = 48;
        final int headerH = 190;
        final int dayHeadH = 56;
        final int rowH = 126;
        final int gridH = dayHeadH + sections * rowH;
        final int footerH = includeQr && shareCode != null && !shareCode.isEmpty() ? 200 : 108;
        final int H = headerH + gridH + footerH;

        Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        canvas.drawColor(PAPER);

        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);

        // ===== 顶部标题区 =====
        String semName = timetable != null && timetable.semester != null && !timetable.semester.name.isEmpty()
                ? timetable.semester.name : "山东交通学院";
        tp.setTypeface(Typeface.MONOSPACE);
        tp.setTextSize(22f);
        tp.setColor(MUTE);
        canvas.drawText("TIMETABLE · " + semName, padX, 74f, tp);

        tp.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        tp.setTextSize(62f);
        tp.setColor(INK);
        String title = week > 0 ? String.format(Locale.US, "第 %02d 周", week) : "本学期课表";
        canvas.drawText(title, padX, 144f, tp);

        String startDate = WeekMath.normalizeToMonday(Prefs.semesterStartDate(c));
        String sub = week > 0 && !startDate.isEmpty()
                ? WeekMath.weekRangeLabel(startDate, week) + "  ·  " + blocks.size() + " 节排课"
                : (timetable == null ? "0 门课程" : timetable.courses.size() + " 门课程");
        tp.setTypeface(Typeface.MONOSPACE);
        tp.setTextSize(23f);
        tp.setColor(SUB);
        float subW = tp.measureText(sub);
        canvas.drawText(sub, W - padX - subW, 140f, tp);

        // ===== 网格外框卡片 =====
        RectF gridCard = new RectF(padX, headerH, W - padX, headerH + gridH);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(CARD);
        canvas.drawRoundRect(gridCard, 18f, 18f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2f);
        paint.setColor(LINE);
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
            tp.setColor(isToday ? ACCENT : INK);
            canvas.drawText(DAY_HEADS[d], cx, gridCard.top + 38f, tp);
        }

        // 发丝网格线 + 左侧等宽节次轨
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.5f);
        paint.setColor(LINE);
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
            tp.setColor(INK);
            canvas.drawText(String.format(Locale.US, "%02d", s + 1),
                    gridCard.left + railW / 2f, y + rowH * 0.46f, tp);

            tp.setTypeface(Typeface.MONOSPACE);
            tp.setTextSize(17f);
            tp.setColor(MUTE);
            canvas.drawText(sched.startTime(s + 1),
                    gridCard.left + railW / 2f, y + rowH * 0.72f, tp);
        }

        // 绘制课程块
        TextPaint titlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        titlePaint.setTypeface(Typeface.DEFAULT_BOLD);
        titlePaint.setTextSize(days == 5 ? 24f : 20f);
        TextPaint subPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        subPaint.setTextSize(days == 5 ? 18.5f : 16f);

        for (Block b : blocks) {
            int cIdx = Math.abs(b.course.colorIndex) % LIGHT_BG.length;
            float left = gridLeft + (b.day - 1) * colW + 5f;
            float right = gridLeft + b.day * colW - 5f;
            float top = bodyTop + (b.start - 1) * rowH + 5f;
            float bottom = bodyTop + b.end * rowH - 5f;
            RectF r = new RectF(left, top, right, bottom);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(LIGHT_BG[cIdx]);
            canvas.drawRoundRect(r, 8f, 8f, paint);

            paint.setColor(LIGHT_FG[cIdx]);
            canvas.drawRect(r.left, r.top + 6f, r.left + 5f, r.bottom - 6f, paint);

            int textW = Math.max(20, Math.round(r.width() - 22f));
            float availH = r.height() - 18f;
            titlePaint.setColor(LIGHT_FG[cIdx]);
            subPaint.setColor(LIGHT_FG[cIdx]);
            subPaint.setAlpha(210);

            String name = b.course.name == null ? "" : b.course.name;
            StaticLayout nameL = StaticLayout.Builder.obtain(name, 0, name.length(), titlePaint, textW)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setMaxLines(4)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .build();

            canvas.save();
            canvas.clipRect(r.left + 12f, r.top + 8f, r.right - 8f, r.bottom - 8f);
            canvas.translate(r.left + 13f, r.top + 10f);
            nameL.draw(canvas);
            float cy = nameL.getHeight() + 6f;
            if (!b.location.isEmpty() && cy < availH - 16f) {
                StaticLayout locL = StaticLayout.Builder.obtain(b.location, 0, b.location.length(), subPaint, textW)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setMaxLines(3)
                        .setEllipsize(TextUtils.TruncateAt.END)
                        .build();
                canvas.translate(0f, cy);
                locL.draw(canvas);
                cy += locL.getHeight() + 4f;
                if (!b.teacher.isEmpty() && cy < availH - 16f) {
                    canvas.translate(0f, locL.getHeight() + 4f);
                    StaticLayout teaL = StaticLayout.Builder.obtain(b.teacher, 0, b.teacher.length(), subPaint, textW)
                            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                            .setMaxLines(1)
                            .setEllipsize(TextUtils.TruncateAt.END)
                            .build();
                    teaL.draw(canvas);
                }
            }
            canvas.restore();
        }

        // ===== 底部印记与可选二维码 =====
        float footTop = gridCard.bottom + 24f;
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.DEFAULT_BOLD);
        tp.setTextSize(26f);
        tp.setColor(INK);
        canvas.drawText("驴驴课表", padX, footTop + 44f, tp);

        tp.setTypeface(Typeface.MONOSPACE);
        tp.setTextSize(19f);
        tp.setColor(MUTE);
        String footSub = includeQr && shareCode != null && !shareCode.isEmpty()
                ? "纸墨课表 · 扫码可直接导入同学共同空闲"
                : "纸墨课表 · 离线本地渲染";
        canvas.drawText(footSub, padX, footTop + 76f, tp);

        if (includeQr && shareCode != null && !shareCode.isEmpty()) {
            Bitmap qr = QrBitmap.make(shareCode, 280, INK, CARD);
            if (qr != null) {
                int qrSize = 144;
                RectF qrBox = new RectF(W - padX - qrSize - 12f, footTop + 6f, W - padX, footTop + 6f + qrSize + 12f);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(CARD);
                canvas.drawRoundRect(qrBox, 10f, 10f, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.5f);
                paint.setColor(LINE);
                canvas.drawRoundRect(qrBox, 10f, 10f, paint);
                canvas.drawBitmap(qr, null,
                        new RectF(qrBox.left + 6f, qrBox.top + 6f, qrBox.right - 6f, qrBox.bottom - 6f), null);
                qr.recycle();
            }
        }
        return bmp;
    }

    /** 保存到手机相册 Pictures/驴驴课表（MediaStore 写入，无需存储权限）。 */
    static void saveToGallery(Activity a, Bitmap bmp, String filename) {
        if (bmp == null) return;
        ContentValues v = new ContentValues();
        v.put(MediaStore.Images.Media.DISPLAY_NAME, filename);
        v.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        v.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/驴驴课表");
        v.put(MediaStore.Images.Media.IS_PENDING, 1);
        ContentResolver cr = a.getContentResolver();
        Uri uri = null;
        try {
            uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IllegalStateException("相册不可用");
            try (OutputStream os = cr.openOutputStream(uri)) {
                if (os == null || !bmp.compress(Bitmap.CompressFormat.PNG, 100, os)) {
                    throw new IllegalStateException("写入失败");
                }
            }
            v.clear();
            v.put(MediaStore.Images.Media.IS_PENDING, 0);
            cr.update(uri, v, null, null);
            GaugeNotice.showLong(a, "课表图片已保存到相册 · Pictures/驴驴课表");
        } catch (Exception e) {
            if (uri != null) cr.delete(uri, null, null);
            GaugeNotice.showLong(a, "保存失败：" + e.getMessage());
        }
    }

    /** 写入缓存并通过系统分享面板发送 PNG 图片。 */
    static void share(Activity a, Bitmap bmp, String filename) {
        if (bmp == null) return;
        try {
            File out = ShareFiles.exportFile(a, filename);
            try (FileOutputStream fos = new FileOutputStream(out)) {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
            }
            ShareFiles.send(a, out, "image/png", null, "分享纸墨课表图片");
        } catch (Exception e) {
            GaugeNotice.showLong(a, "分享失败：" + e.getMessage());
        }
    }
}
