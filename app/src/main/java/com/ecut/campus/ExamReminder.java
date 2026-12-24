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
    private static final String EX_BATCH_KEY = "batch_key";

    private ExamReminder() {}

    public static List<ExamCountdown.Entry> loadEntries(Context c) {
        if (c == null) return Collections.emptyList();
        JSONObject snap = SdjtuStudyStore.load(c, SdjtuAcademicPages.Feature.EXAMS);
        if (snap == null) return Collections.emptyList();
        return ExamCountdown.parseAll(snap.optJSONObject("data"));
    }

    public static String upcomingBanner(Context c, long now) {
        return ExamCountdown.upcomingBanner(loadEntries(c), now, 7);
    }

    private static SharedPreferences state(Context c) {
        return c.getApplicationContext().getSharedPreferences("reminder_state", Context.MODE_PRIVATE);
    }

    public static void reschedule(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        am.cancel(pending(c, null));
        if (!Prefs.examRemind(c)) return;

        long now = System.currentTimeMillis();
        List<ExamCountdown.Entry> all = loadEntries(c);
        List<ExamCountdown.ReminderTrigger> batch = ExamCountdown.nextReminders(all, now - LATE_GRACE_MS);
        if (batch.isEmpty()) return;

        String delivered = state(c).getString("exam_delivered_key", "");
        String batchKey = buildBatchKey(batch);
        if (batch.get(0).fireAtMillis <= now && batchKey.equals(delivered)) {
            batch = ExamCountdown.nextReminders(all, now);
            if (batch.isEmpty()) return;
            batchKey = buildBatchKey(batch);
        }

        String[] ids = new String[batch.size()];
        for (int idx = 0; idx < batch.size(); idx++) {
            ids[idx] = batch.get(idx).entry.stableId();
        }
        Intent i = new Intent(c, Receiver.class);
        i.putExtra(EX_IDS, ids);
        i.putExtra(EX_BATCH_KEY, batchKey);

        long fire = Math.max(now + 1_500L, batch.get(0).fireAtMillis);
        PendingIntent pi = pending(c, i);
        Wake.at(c, fire, pi);
    }

    private static String buildBatchKey(List<ExamCountdown.ReminderTrigger> batch) {
        StringBuilder sb = new StringBuilder();
        sb.append(batch.get(0).fireAtMillis);
        for (ExamCountdown.ReminderTrigger t : batch) {
            sb.append('|').append(t.entry.stableId());
        }
        return sb.toString();
    }

    private static PendingIntent pending(Context c, Intent extras) {
        Intent i = extras != null ? extras : new Intent(c, Receiver.class);
        return PendingIntent.getBroadcast(c, REQ, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void post(Context c, Intent data) {
        if (!Prefs.examRemind(c) || !ClassReminder.canNotify(c)) return;
        String batchKey = data.getStringExtra(EX_BATCH_KEY);
        if (batchKey != null && !batchKey.isEmpty()) {
            if (batchKey.equals(state(c).getString("exam_delivered_key", ""))) return;
            state(c).edit().putString("exam_delivered_key", batchKey).apply();
        }
        String[] rawIds = data.getStringArrayExtra(EX_IDS);
        if (rawIds == null || rawIds.length == 0) return;

        Set<String> targetIds = new HashSet<>(Arrays.asList(rawIds));
        long now = System.currentTimeMillis();
        List<ExamCountdown.Entry> matched = new ArrayList<>();
        for (ExamCountdown.Entry e : loadEntries(c)) {
            if (e == null || !e.hasExactStart()) continue;
            if (!targetIds.contains(e.stableId())) continue;
            if (now >= e.endMillis) continue;
            matched.add(e);
        }
        if (matched.isEmpty()) return;

        String title;
        StringBuilder body = new StringBuilder();
        if (matched.size() == 1) {
            ExamCountdown.Entry e = matched.get(0);
            String startHm = Timetable.Session.formatHm(e.startMin);
            String cd = ExamCountdown.countdownLabel(e, now);
            title = startHm + " 开考（" + cd + "）：" + e.name;
            if (!e.timeRaw.isEmpty()) body.append(e.timeRaw);
            if (!e.room.isEmpty()) {
                if (body.length() > 0) body.append(" · ");
                body.append("考场 ").append(e.room);
            }
            if (!e.seat.isEmpty()) {
                if (body.length() > 0) body.append(" · ");
                body.append("座位号 ").append(e.seat);
            }
            if (!e.invigilator.isEmpty()) {
                if (body.length() > 0) body.append(" · ");
                body.append("监考 ").append(e.invigilator);
            }
        } else {
            ExamCountdown.Entry first = matched.get(0);
            String startHm = Timetable.Session.formatHm(first.startMin);
            String cd = ExamCountdown.countdownLabel(first, now);
            title = startHm + " 共 " + matched.size() + " 场考试（" + cd + "）";
            for (int k = 0; k < matched.size(); k++) {
                ExamCountdown.Entry e = matched.get(k);
                if (body.length() > 0) body.append('\n');
                body.append("· ").append(e.name);
                if (!e.room.isEmpty()) body.append(" · 考场 ").append(e.room);
                if (!e.seat.isEmpty()) body.append(" · 座").append(e.seat);
            }
        }

        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(CH, "考试提醒", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("考前一天与考前一小时提醒考试时间与考场");
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(c, SdjtuExamActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(c, 11, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String text = body.toString();
        NotificationCompat.Builder b = new NotificationCompat.Builder(c, CH)
                .setSmallIcon(R.drawable.ic_nav_timetable)
                .setContentTitle(title)
                .setContentText(text.isEmpty() ? "请提前核对准考证与考场" : text.replace('\n', ' '))
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setColor(androidx.core.content.ContextCompat.getColor(c, R.color.g_accent))
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setContentIntent(pi);
        try {
            NotificationManagerCompat.from(c).notify(NOTIF_ID, b.build());
        } catch (SecurityException ignored) {
        }
    }

    public static final class Receiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent intent) {
            if (intent.getAction() == null) post(c, intent);
            reschedule(c);
        }
    }
}
