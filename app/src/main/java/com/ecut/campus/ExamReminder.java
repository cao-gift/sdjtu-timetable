package com.ecut.campus;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import com.ecut.campus.data.ExamCountdown;
import com.ecut.campus.data.Timetable;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 考前提醒（考前一天 + 考前一小时各提醒一次）：
 * - 同一触发时刻聚合所有同刻考试，不漏掉第二场；
 * - 刚到点退后台重排时对 5 分钟内未送达批次做防撤销保护；
 * - 广播送达时按最新本地考试快照重查改期/取消，并动态计算绝对时间 + 实时剩余时间。
 */
public final class ExamReminder {

    static final String CH = "exam_remind";
    static final int NOTIF_ID = 2103;
    private static final int REQ = 63;
    private static final long LATE_GRACE_MS = 5 * 60_000L;
    private static final String EX_FIRE_AT = "fire_at";
    private static final String KEY_DELIVERED_SET = "exam_delivered_keys";

    private ExamReminder() {}

    public static List<ExamCountdown.Entry> loadEntries(Context c) {
        if (c == null) return Collections.emptyList();
        JSONObject snap = SdjtuStudyStore.load(c, SdjtuAcademicPages.Feature.EXAMS);
        if (snap == null) return Collections.emptyList();
        return ExamCountdown.parseAll(snap.optJSONObject("data"));
    }

    static List<ExamCountdown.Entry> entriesForTerm(Context c, com.ecut.campus.data.Timetable table) {
        JSONObject snap = SdjtuStudyStore.load(c, SdjtuAcademicPages.Feature.EXAMS);
        JSONObject data = snap == null ? null : snap.optJSONObject("data");
        if (data == null || !CalendarSyncManager.shouldIncludeExamsForTimetable(table, data.optString("term", ""))) {
            return Collections.emptyList();
        }
        return ExamCountdown.parseAll(data);
    }

    public static String upcomingBanner(Context c, long now) {
        return ExamCountdown.upcomingBanner(loadEntries(c), now, 7);
    }

    private static SharedPreferences state(Context c) {
        return c.getApplicationContext().getSharedPreferences("reminder_state", Context.MODE_PRIVATE);
    }

    private static Set<String> loadDelivered(Context c) {
        Set<String> raw = state(c).getStringSet(KEY_DELIVERED_SET, null);
        return raw == null ? new HashSet<>() : new HashSet<>(raw);
    }

    private static void recordDelivered(Context c, List<String> newKeys, long now) {
        if (newKeys == null || newKeys.isEmpty()) return;
        Set<String> set = loadDelivered(c);
        set.addAll(newKeys);
        // 清理 7 天前的旧记录，避免长期累积
        long cutoff = now - 7L * ExamCountdown.ONE_DAY_MS;
        set.removeIf(k -> {
            int p = k.indexOf('|');
            if (p <= 0) return false;
            try { return Long.parseLong(k.substring(0, p)) < cutoff; }
            catch (NumberFormatException ignored) { return false; }
        });
        state(c).edit().putStringSet(KEY_DELIVERED_SET, set).apply();
    }

    public static void reschedule(Context c) {
        if (c == null) return;
        Context app = c.getApplicationContext();
        Wake.enqueue(app, Receiver.class, () -> scheduleNow(app, false));
    }

    private static void scheduleNow(Context c, boolean afterAlarm) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        if (!Prefs.isPrivacyAccepted(c) || !Prefs.examRemind(c) || !Notify.canNotifyChannel(c, CH)) {
            am.cancel(pending(c, null));
            return;
        }
        long now = System.currentTimeMillis();
        JSONObject snapshot = SdjtuStudyStore.load(c, SdjtuAcademicPages.Feature.EXAMS);
        if (snapshot == null && SdjtuStudyStore.hasSnapshotFile(c, SdjtuAcademicPages.Feature.EXAMS))
            return; // 读取失败时保留之前的闹钟，明确空表才取消。
        List<ExamCountdown.Entry> all = snapshot == null ? Collections.emptyList()
                : ExamCountdown.parseAll(snapshot.optJSONObject("data"));
        Set<String> delivered = loadDelivered(c);
        List<ExamCountdown.ReminderTrigger> batch =
                ExamCountdown.pendingRemindersInWindow(all, now - LATE_GRACE_MS, now, delivered);
        if (batch.isEmpty()) {
            am.cancel(pending(c, null));
            return;
        }
        long earliest = Long.MAX_VALUE;
        for (var trigger : batch) earliest = Math.min(earliest, trigger.fireAtMillis);
        // 仅传触发时间，避免大批待办或考试的 ID 和文本超出 Binder 容量。
        Intent alarm = new Intent(c, Receiver.class).putExtra(EX_FIRE_AT, earliest);
        long delay = afterAlarm && earliest <= now ? 30_000L : 1_500L;
        Wake.at(c, Math.max(now + delay, earliest), pending(c, alarm));
    }

    private static PendingIntent pending(Context c, Intent extras) {
        Intent i = extras != null ? extras : new Intent(c, Receiver.class);
        return PendingIntent.getBroadcast(c, REQ, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void post(Context c, Intent data) {
        if (!Prefs.examRemind(c)) return;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(CH, "考试提醒", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("考前一天与考前一小时提醒考试时间与考场");
            nm.createNotificationChannel(ch);
        }
        // 必须在写入已送达记录之前检查总权限与考试通知渠道开关
        if (!Notify.canNotifyChannel(c, CH)) return;

        long now = System.currentTimeMillis();
        long fire = data.getLongExtra(EX_FIRE_AT, now);
        if (fire > now) return;
        // 重查当前数据。延迟到达时只允许补发当前时点，不沿用旧广播的项目或去重键。
        long since = Math.max(now - 12L * 60 * 60_000, Math.min(fire - 1, now - LATE_GRACE_MS));
        List<String> keysToMark = new ArrayList<>();
        List<ExamCountdown.Entry> matched = new ArrayList<>();
        for (var t : ExamCountdown.pendingRemindersInWindow(loadEntries(c), since, now, loadDelivered(c))) {
            if (t.fireAtMillis > now || t.entry.startMillis <= now) continue;
            matched.add(t.entry);
            keysToMark.add(ExamCountdown.triggerKey(t));
        }
        if (matched.isEmpty()) return;

        ExamCountdown.NotificationText nt = ExamCountdown.formatReminderNotification(matched, now);
        Intent open = new Intent(c, SdjtuExamActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(c, 11, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String text = nt.body;
        NotificationCompat.Builder b = new NotificationCompat.Builder(c, CH)
                .setSmallIcon(R.drawable.ic_nav_timetable)
                .setContentTitle(nt.title)
                .setContentText(text.isEmpty() ? "请提前核对准考证与考场" : text.replace('\n', ' '))
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setColor(androidx.core.content.ContextCompat.getColor(c, R.color.g_accent))
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setContentIntent(pi);
        try {
            NotificationManagerCompat.from(c).notify(NOTIF_ID, b.build());
            // 仅在真正提交通知成功后记录已送达
            recordDelivered(c, keysToMark, now);
        } catch (SecurityException ignored) {
        }
    }

    public static final class Receiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent intent) {
            if (intent == null || c == null) return;
            boolean alarm = intent.getAction() == null;
            if (!alarm && !NextClassNotice.isSystemRefresh(intent.getAction())) return;
            Context app = c.getApplicationContext();
            Wake.receive(this, app, () -> {
                if (alarm && Prefs.isPrivacyAccepted(app)) Wake.safely(app, () -> post(app, intent));
                Wake.safely(app, () -> scheduleNow(app, alarm));
            });
        }
    }
}
