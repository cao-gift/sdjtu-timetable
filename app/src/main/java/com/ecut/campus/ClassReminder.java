package com.ecut.campus;

import android.Manifest;
import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.ecut.campus.data.CourseTodo;
import com.ecut.campus.data.DayPlan;

import java.util.ArrayList;
import java.util.List;

/**
 * 课前提醒（默认关）：每次排最近一次上课的闹钟，响了发通知再排下一个。
 * - 向后扫描最多 35 天，跨长假/双周课不漏排；
 * - 同一时刻多门冲突课程聚合在一条提醒中展示；
 * - 刚到点退后台重排时对 3 分钟内未送达的课前提醒做防撤销补发。
 */
public final class ClassReminder {
    private ClassReminder() {}

    static final String CH = "class_remind";
    private static final int NOTIF_ID = 2101;
    private static final int REQ = 61;
    private static final int SCAN_DAYS = 35;
    private static final long LATE_GRACE_MS = 3 * 60_000L;
    private static final String EX_START = "start";
    private static final String EX_END = "end";
    private static final String EX_TITLE = "title";
    private static final String EX_TEXT = "text";
    private static final String EX_KEY = "remind_key";

    private static SharedPreferences state(Context c) {
        return c.getApplicationContext().getSharedPreferences("reminder_state", Context.MODE_PRIVATE);
    }

    /** 打开/关闭、改提前分钟、课表或作息变了、开机、改时间后都调一次。 */
    public static void reschedule(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent old = pending(c, null);
        am.cancel(old);
        if (!Prefs.classRemind(c)) return;
        long now = System.currentTimeMillis();
        Intent next = findNext(c, now);
        if (next == null) return;
        long fire = next.getLongExtra(EX_START, 0) - Prefs.classRemindLead(c) * 60_000L;
        fire = Math.max(fire, now + 1_000L);
        PendingIntent pi = pending(c, next);
        Wake.at(c, fire, pi);
    }

    /** 供设置页「课前提醒」行直接展示下一次实际提醒时间、无课或权限/降级状态。 */
    static String nextScheduleSummary(Context c, long now) {
        int lead = Prefs.classRemindLead(c);
        boolean enabled = Prefs.classRemind(c);
        boolean notifyOk = canNotify(c);
        boolean exactOk = Wake.canScheduleExact(c);
        com.ecut.campus.data.ReminderPreview.NextEvent nextEv = null;
        if (enabled && notifyOk) {
            ClassPlans.Ctx x = ClassPlans.load(c);
            long leadMs = lead * 60_000L;
            long today = ClassPlans.midnight(now);
            outer:
            for (int d = 0; d < SCAN_DAYS; d++) {
                long mid = ClassPlans.addDays(today, d);
                String ymd = ClassPlans.ymd(mid);
                List<DayPlan.Item> items = ClassPlans.day(x, ymd);
                for (DayPlan.Item it : items) {
                    long start = ClassPlans.at(mid, it.startMin);
                    if (start - leadMs <= now) continue;
                    int fireMin = it.startMin - lead;
                    String fireDate = ymd;
                    if (fireMin < 0) {
                        fireMin += 1440;
                        fireDate = com.ecut.campus.data.Dates.addDays(ymd, -1);
                    }
                    nextEv = new com.ecut.campus.data.ReminderPreview.NextEvent(
                            fireDate, fireMin, it.startMin, it.name);
                    break outer;
                }
            }
        }
        return com.ecut.campus.data.ReminderPreview.describe(
                enabled, notifyOk, exactOk, lead, nextEv, ClassPlans.ymd(now));
    }

    /** 往后 35 天里最近一时刻的课程提醒（聚合同时刻多门课，兼容 3 分钟内未送达补发）。 */
    static Intent findNext(Context c, long now) {
        ClassPlans.Ctx x = ClassPlans.load(c);
        int leadMin = Prefs.classRemindLead(c);
        long lead = leadMin * 60_000L;
        long today = ClassPlans.midnight(now);
        String delivered = state(c).getString("class_delivered_key", "");

        long bestStart = Long.MAX_VALUE;
        long bestEnd = 0L;
        int bestStartMin = 0;
        List<DayPlan.Item> matched = new ArrayList<>();

        for (int d = 0; d < SCAN_DAYS; d++) {
            long mid = ClassPlans.addDays(today, d);
            String ymd = ClassPlans.ymd(mid);
            List<DayPlan.Item> items = ClassPlans.day(x, ymd);
            for (DayPlan.Item it : items) {
                long start = ClassPlans.at(mid, it.startMin);
                long fireAt = start - lead;
                // 正常未来提醒，或在 3 分钟宽限内尚未开课且未送达的临近提醒
                boolean future = fireAt > now;
                boolean latePending = !future && (now - fireAt) <= LATE_GRACE_MS && now < start;
                if (!future && !latePending) continue;
                String candidateKey = start + "|" + leadMin;
                if (latePending && candidateKey.equals(delivered)) continue;

                if (start < bestStart) {
                    bestStart = start;
                    bestEnd = ClassPlans.at(mid, it.endMin);
                    bestStartMin = it.startMin;
                    matched.clear();
                    matched.add(it);
                } else if (start == bestStart) {
                    bestEnd = Math.max(bestEnd, ClassPlans.at(mid, it.endMin));
                    matched.add(it);
                }
            }
            if (!matched.isEmpty()) break;
        }
        if (matched.isEmpty()) return null;

        CourseTodo todoBook = CourseTodoStore.load(c);
        String time = com.ecut.campus.data.Timetable.Session.formatHm(bestStartMin);
        String title;
        StringBuilder sb = new StringBuilder();
        if (matched.size() == 1) {
            DayPlan.Item it = matched.get(0);
            title = time + "  " + it.name;
            if (!it.location.isEmpty()) sb.append(it.location);
            if (!it.sections.isEmpty()) sb.append(sb.length() > 0 ? " · " : "").append(it.sections);
            if (!it.tag.isEmpty()) sb.append(sb.length() > 0 ? " · " : "").append(it.tag);
            String todoNote = todoBook.reminderSummary(it.name);
            if (!todoNote.isEmpty()) sb.append(sb.length() > 0 ? "\n" : "").append(todoNote);
        } else {
            title = time + "  " + matched.get(0).name + " 等 " + matched.size() + " 门课";
            for (DayPlan.Item it : matched) {
                if (sb.length() > 0) sb.append('\n');
                sb.append("· ").append(it.name);
                if (!it.location.isEmpty()) sb.append(" · ").append(it.location);
                if (!it.sections.isEmpty()) sb.append("（").append(it.sections).append("）");
            }
        }

        Intent i = new Intent(c, Receiver.class);
        i.putExtra(EX_START, bestStart);
        i.putExtra(EX_END, bestEnd);
        i.putExtra(EX_TITLE, title);
        i.putExtra(EX_TEXT, sb.toString());
        i.putExtra(EX_KEY, bestStart + "|" + leadMin);
        return i;
    }

    private static PendingIntent pending(Context c, Intent extras) {
        Intent i = extras != null ? extras : new Intent(c, Receiver.class);
        return PendingIntent.getBroadcast(c, REQ, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static boolean canNotify(Context c) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(c,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false;
        return NotificationManagerCompat.from(c).areNotificationsEnabled();
    }

    static void post(Context c, Intent data) {
        if (!Prefs.classRemind(c) || !canNotify(c)) return;
        long start = data.getLongExtra(EX_START, 0), end = data.getLongExtra(EX_END, 0);
        long now = System.currentTimeMillis();
        if (start <= 0 || now > end) return;
        String key = data.getStringExtra(EX_KEY);
        if (key != null && !key.isEmpty()) {
            if (key.equals(state(c).getString("class_delivered_key", ""))) return;
            state(c).edit().putString("class_delivered_key", key).apply();
        }
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(CH, "上课提醒", NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription("上课前提醒课程和教室");
            ch.setSound(null, null);
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, 9, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String text = data.getStringExtra(EX_TEXT);
        String safeText = text == null || text.isEmpty() ? "快上课了" : text;
        NotificationCompat.Builder b = new NotificationCompat.Builder(c, CH)
                .setSmallIcon(R.drawable.ic_nav_timetable)
                .setContentTitle(data.getStringExtra(EX_TITLE))
                .setContentText(safeText.replace('\n', ' '))
                .setStyle(new NotificationCompat.BigTextStyle().bigText(safeText))
                .setColor(ContextCompat.getColor(c, R.color.g_accent))
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setSilent(true)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .setTimeoutAfter(Math.max(60_000L, end - now));
        if (start > now) {
            // 通知里显示「还有 xx:xx」实时倒计时，到点后自动变成正计时
            b.setWhen(start).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true);
        }
        try {
            NotificationManagerCompat.from(c).notify(NOTIF_ID, b.build());
        } catch (SecurityException ignored) {
        }
    }

    public static final class Receiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent intent) {
            String a = intent.getAction();
            if (a == null) post(c, intent); // 自己排的闹钟
            reschedule(c);
            ClassWidget.updateAll(c);
        }
    }
}
