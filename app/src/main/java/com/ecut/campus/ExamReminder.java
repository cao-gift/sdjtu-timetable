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
    private static final String EX_IDS = "exam_ids";
    private static final String EX_TRIGGER_KEYS = "exam_trigger_keys";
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
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        am.cancel(pending(c, null));
        // 未开启考前提醒、缺少通知权限或考试提醒渠道被用户关闭时，不排闹钟，避免宽限期内反复唤醒系统
        if (!Prefs.examRemind(c) || !Notify.canNotifyChannel(c, CH)) return;

        long now = System.currentTimeMillis();
        List<ExamCountdown.Entry> all = loadEntries(c);
        Set<String> delivered = loadDelivered(c);
        List<ExamCountdown.ReminderTrigger> batch =
                ExamCountdown.pendingRemindersInWindow(all, now - LATE_GRACE_MS, now, delivered);
        if (batch.isEmpty()) return;

        String[] ids = new String[batch.size()];
        String[] keys = new String[batch.size()];
        long earliestFire = Long.MAX_VALUE;
        for (int idx = 0; idx < batch.size(); idx++) {
            ExamCountdown.ReminderTrigger t = batch.get(idx);
            ids[idx] = t.entry.stableId();
            keys[idx] = ExamCountdown.triggerKey(t);
            if (t.fireAtMillis < earliestFire) earliestFire = t.fireAtMillis;
        }
        Intent i = new Intent(c, Receiver.class);
        i.putExtra(EX_IDS, ids);
        i.putExtra(EX_TRIGGER_KEYS, keys);

        long fire = Math.max(now + 1_500L, earliestFire);
        PendingIntent pi = pending(c, i);
        Wake.at(c, fire, pi);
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

        String[] rawIds = data.getStringArrayExtra(EX_IDS);
        String[] rawKeys = data.getStringArrayExtra(EX_TRIGGER_KEYS);
        if (rawIds == null || rawIds.length == 0) return;

        Set<String> delivered = loadDelivered(c);
        Set<String> targetIds = new HashSet<>();
        List<String> keysToMark = new ArrayList<>();
        for (int idx = 0; idx < rawIds.length; idx++) {
            String key = (rawKeys != null && idx < rawKeys.length) ? rawKeys[idx] : null;
            if (key != null && !key.isEmpty()) {
                if (delivered.contains(key)) continue;
                keysToMark.add(key);
            }
            targetIds.add(rawIds[idx]);
        }
        if (targetIds.isEmpty()) return;

        long now = System.currentTimeMillis();
        List<ExamCountdown.Entry> matched = new ArrayList<>();
        for (ExamCountdown.Entry e : loadEntries(c)) {
            if (e == null || !e.hasExactStart()) continue;
            if (!targetIds.contains(e.stableId())) continue;
            if (now >= e.endMillis) continue;
            matched.add(e);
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
            if (intent == null) return;
            if (intent.getAction() == null) {
                post(c, intent);
            } else if (!NextClassNotice.isSystemRefresh(intent.getAction())) {
                return;
            }
            reschedule(c);
        }
    }
}
