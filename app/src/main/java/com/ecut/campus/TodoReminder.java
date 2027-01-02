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
    private static final String EX_FIRE_AT = "fire_at";
    private static final String KEY_DELIVERED_SET = "todo_delivered_keys";

    private TodoReminder() {}

    public static String upcomingWidgetHint(Context c, long now) {
        if (c == null) return "";
        return CourseTodoStore.load(c).urgentWidgetHint(now, 2);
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
        long cutoff = now - 7L * CourseTodo.ONE_DAY_MS;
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
        if (!Prefs.isPrivacyAccepted(c) || !Notify.canNotifyChannel(c, CH)) {
            am.cancel(pending(c, null));
            return;
        }
        long now = System.currentTimeMillis();
        CourseTodoStore.LoadResult result = CourseTodoStore.loadDetailed(c);
        if (result.corrupted) return; // 短暂读失败不能取消原有计划。
        CourseTodo book = result.book;
        Set<String> delivered = loadDelivered(c);
        List<CourseTodo.DeadlineTrigger> batch =
                book.pendingRemindersInWindow(now - LATE_GRACE_MS, now, delivered);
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
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(CH, "作业截止提醒", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("作业截止前一天晚上与当天早晨提醒");
            nm.createNotificationChannel(ch);
        }
        if (!Notify.canNotifyChannel(c, CH)) return;

        long now = System.currentTimeMillis();
        long fire = data.getLongExtra(EX_FIRE_AT, now);
        if (fire > now) return;
        // 重查当前数据。延迟到达时只允许补发当前时点，不沿用旧广播的项目或去重键。
        long since = Math.max(now - 12L * 60 * 60_000, Math.min(fire - 1, now - LATE_GRACE_MS));
        List<String> keysToMark = new ArrayList<>();
        List<CourseTodo.Item> active = new ArrayList<>();
        CourseTodo book = CourseTodoStore.load(c);
        for (var t : book.pendingRemindersInWindow(since, now, loadDelivered(c))) {
            if (t.fireAtMillis > now || !CourseTodo.isDueForReminderAt(t.item, now)) continue;
            active.add(t.item);
            keysToMark.add(CourseTodo.triggerKey(t));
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
                if (alarm && Prefs.isPrivacyAccepted(app)) ClassWidget.updateAll(app);
            });
        }
    }
}
