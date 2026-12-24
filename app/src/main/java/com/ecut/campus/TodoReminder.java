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

import com.ecut.campus.data.CourseTodo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 作业截止提醒（截止前一天 20:00 与截止当天 08:30）：
 * - 同一触发时刻聚合所有未完成作业，不再漏掉第 2 条以后；
 * - 刚到点退后台重排时对 3 分钟内未送达批次做防撤销补发；
 * - 广播送达时按最新本地待办重查完成态与相对截止天数，不发陈旧或已完成内容。
 */
public final class TodoReminder {

    static final String CH = "todo_remind";
    static final int NOTIF_ID = 2104;
    private static final int REQ = 64;
    private static final long LATE_GRACE_MS = 3 * 60_000L;
    private static final String EX_IDS = "todo_ids";
    private static final String EX_FIRE_AT = "fire_at";
    private static final String EX_BATCH_KEY = "batch_key";

    private TodoReminder() {}

    public static String upcomingWidgetHint(Context c, long now) {
        if (c == null) return "";
        return CourseTodoStore.load(c).urgentWidgetHint(now, 2);
    }

    private static SharedPreferences state(Context c) {
        return c.getApplicationContext().getSharedPreferences("reminder_state", Context.MODE_PRIVATE);
    }

    public static void reschedule(Context c) {
        if (c == null) return;
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        am.cancel(pending(c, null));

        long now = System.currentTimeMillis();
        CourseTodo book = CourseTodoStore.load(c);
        // 向前留出 3 分钟宽限，避免刚好在到点瞬间重排（如 onStop）把尚未送达的闹钟撤掉
        List<CourseTodo.DeadlineTrigger> batch = book.nextDeadlineReminders(now - LATE_GRACE_MS);
        if (batch.isEmpty()) return;

        String delivered = state(c).getString("todo_delivered_key", "");
        String batchKey = buildBatchKey(batch);
        if (batch.get(0).fireAtMillis <= now && batchKey.equals(delivered)) {
            batch = book.nextDeadlineReminders(now);
            if (batch.isEmpty()) return;
            batchKey = buildBatchKey(batch);
        }

        String[] ids = new String[batch.size()];
        for (int idx = 0; idx < batch.size(); idx++) {
            ids[idx] = batch.get(idx).item.id;
        }
        Intent i = new Intent(c, Receiver.class);
        i.putExtra(EX_IDS, ids);
        i.putExtra(EX_FIRE_AT, batch.get(0).fireAtMillis);
        i.putExtra(EX_BATCH_KEY, batchKey);

        long fire = Math.max(now + 1_500L, batch.get(0).fireAtMillis);
        PendingIntent pi = pending(c, i);
        Wake.at(c, fire, pi);
    }

    private static String buildBatchKey(List<CourseTodo.DeadlineTrigger> batch) {
        StringBuilder sb = new StringBuilder();
        sb.append(batch.get(0).fireAtMillis);
        for (CourseTodo.DeadlineTrigger t : batch) {
            sb.append('|').append(t.item.id);
        }
        return sb.toString();
    }

    private static PendingIntent pending(Context c, Intent extras) {
        Intent i = extras != null ? extras : new Intent(c, Receiver.class);
        return PendingIntent.getBroadcast(c, REQ, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void post(Context c, Intent data) {
        if (!ClassReminder.canNotify(c)) return;
        String batchKey = data.getStringExtra(EX_BATCH_KEY);
        if (batchKey != null && !batchKey.isEmpty()) {
            if (batchKey.equals(state(c).getString("todo_delivered_key", ""))) return;
            state(c).edit().putString("todo_delivered_key", batchKey).apply();
        }
        String[] rawIds = data.getStringArrayExtra(EX_IDS);
        if (rawIds == null || rawIds.length == 0) return;

        Set<String> targetIds = new HashSet<>(Arrays.asList(rawIds));
        CourseTodo book = CourseTodoStore.load(c);
        long now = System.currentTimeMillis();
        List<CourseTodo.Item> active = new ArrayList<>();
        for (CourseTodo.Item it : book.items) {
            if (it == null || it.done || !targetIds.contains(it.id)) continue;
            // 超过截止日 2 天以上不再补发过旧提醒
            int days = CourseTodo.daysUntilDue(it, now);
            if (days < -2) continue;
            active.add(it);
        }
        if (active.isEmpty()) return;

        String title;
        StringBuilder body = new StringBuilder();
        String openCourse = "";
        if (active.size() == 1) {
            CourseTodo.Item it = active.get(0);
            openCourse = it.courseName;
            String label = CourseTodo.dueLabel(it, now);
            title = (label.isEmpty() ? "作业提醒" : label) + "：" + it.title;
            if (!it.courseName.isEmpty()) body.append(it.courseName);
            if (!it.dueDate.isEmpty()) {
                if (body.length() > 0) body.append(" · ");
                body.append("截止 ").append(it.dueDate);
            }
            if (!it.note.isEmpty()) {
                if (body.length() > 0) body.append("\n");
                body.append(it.note);
            }
        } else {
            String firstLabel = CourseTodo.dueLabel(active.get(0), now);
            title = (firstLabel.isEmpty() ? "作业提醒" : firstLabel) + "：共 " + active.size() + " 项作业";
            for (int k = 0; k < active.size() && k < 5; k++) {
                CourseTodo.Item it = active.get(k);
                if (body.length() > 0) body.append('\n');
                body.append("· ").append(it.title);
                if (!it.courseName.isEmpty()) body.append("（").append(it.courseName).append("）");
            }
            if (active.size() > 5) {
                body.append("\n…还有 ").append(active.size() - 5).append(" 项");
            }
        }

        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(CH, "作业截止提醒", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("作业截止前一天晚上与当天早晨提醒");
            nm.createNotificationChannel(ch);
        }
        Intent open = CourseTodoActivity.intent(c, openCourse).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(c, 12, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String safe = body.length() == 0 ? "请及时完成作业" : body.toString();
        NotificationCompat.Builder b = new NotificationCompat.Builder(c, CH)
                .setSmallIcon(R.drawable.ic_nav_timetable)
                .setContentTitle(title)
                .setContentText(safe.replace('\n', ' '))
                .setStyle(new NotificationCompat.BigTextStyle().bigText(safe))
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
            ClassWidget.updateAll(c);
        }
    }
}
