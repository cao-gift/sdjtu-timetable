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
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 课前提醒（默认关）：每次排最近一次上课的闹钟，响了发通知再排下一个。
 * - 向后扫描最多 35 天，跨长假/双周课不漏排；
 * - 同一时刻或同一补发窗口内多门课程聚合在一条提醒中展示；
 * - 使用已送达集合 class_delivered_keys 记录多条已发送提醒，避免相近课程在补发窗口内循环交替重发（#145）。
 */
public final class ClassReminder {
    private ClassReminder() {}

    static final String CH = "class_remind";
    private static final int NOTIF_ID = 2101;
    private static final int REQ = 61;
    private static final int SCAN_DAYS = 35;
    static final long LATE_GRACE_MS = 3 * 60_000L;
    private static final long DELIVERED_TTL_MS = 2L * 24 * 60 * 60_000L;
    private static final String KEY_DELIVERED_SET = "class_delivered_keys";
    private static final String KEY_LEGACY_DELIVERED = "class_delivered_key";
    private static final String EX_START = "start";
    private static final String EX_END = "end";
    private static final String EX_TITLE = "title";
    private static final String EX_TEXT = "text";
    private static final String EX_KEY = "remind_key";
    private static final String EX_KEYS = "remind_keys";

    private static SharedPreferences state(Context c) {
        return c.getApplicationContext().getSharedPreferences("reminder_state", Context.MODE_PRIVATE);
    }

    /** 清空本地数据时统一清理所有课前/考试/作业提醒的已送达历史记录。 */
    public static void clearState(Context c) {
        if (c == null) return;
        state(c).edit().clear().apply();
    }

    static Set<String> loadDelivered(Context c) {
        SharedPreferences sp = state(c);
        Set<String> out = new HashSet<>();
        Set<String> raw = sp.getStringSet(KEY_DELIVERED_SET, null);
        if (raw != null) out.addAll(raw);
        String legacy = sp.getString(KEY_LEGACY_DELIVERED, "");
        if (legacy != null && !legacy.isEmpty()) out.add(legacy);
        return out;
    }

    static void recordDelivered(Context c, List<String> newKeys, long now) {
        if (newKeys == null || newKeys.isEmpty()) return;
        Set<String> set = loadDelivered(c);
        set.addAll(newKeys);
        pruneDeliveredKeys(set, now);
        state(c).edit()
                .putStringSet(KEY_DELIVERED_SET, set)
                .remove(KEY_LEGACY_DELIVERED)
                .apply();
    }

    static void pruneDeliveredKeys(Set<String> keys, long now) {
        if (keys == null || keys.isEmpty()) return;
        long cutoff = now - DELIVERED_TTL_MS;
        keys.removeIf(k -> {
            if (k == null || k.isEmpty()) return true;
            int p = k.indexOf('|');
            if (p <= 0) return false;
            try { return Long.parseLong(k.substring(0, p)) < cutoff; }
            catch (NumberFormatException ignored) { return false; }
        });
    }

    /** 打开/关闭、改提前分钟、课表或作息变了、开机、改时间后都调一次。 */
    public static void reschedule(Context c) {
        if (c == null) return;
        Context app = c.getApplicationContext();
        Wake.enqueue(app, Receiver.class, () -> scheduleNow(app, false));
    }

    private static void scheduleNow(Context c, boolean afterAlarm) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        if (!Prefs.isPrivacyAccepted(c) || !Prefs.classRemind(c) || !Notify.canNotifyChannel(c, CH)) {
            am.cancel(pending(c, null));
            return;
        }
        long now = System.currentTimeMillis();
        Candidate next = findNextCandidate(c, now);
        if (next == null) {
            // 长假可能超过 35 天。即使一直不打开应用，仍会重新检查下一段课表。
            Wake.at(c, ClassPlans.addDays(now, SCAN_DAYS - 1), pending(c, null));
            return;
        }
        long fire = next.start - Prefs.classRemindLead(c) * 60_000L;
        Intent alarm = new Intent(c, Receiver.class).putExtra(EX_START, next.start);
        Wake.at(c, Math.max(fire, now + (afterAlarm && fire <= now ? 30_000L : 1_000L)), pending(c, alarm));
    }

    static final class ScheduledItem {
        final long start;
        final long end;
        final int startMin;
        final String classDateYmd;
        final DayPlan.Item item;

        ScheduledItem(long start, long end, int startMin, String classDateYmd, DayPlan.Item item) {
            this.start = start;
            this.end = end;
            this.startMin = startMin;
            this.classDateYmd = classDateYmd;
            this.item = item;
        }
    }

    static final class Candidate {
        long start;
        long end;
        int startMin;
        String classDateYmd;
        boolean latePending;
        final List<DayPlan.Item> matched = new ArrayList<>();
        final LinkedHashSet<String> keys = new LinkedHashSet<>();
    }

    static String reminderKey(long startMillis, int leadMin) {
        return startMillis + "|" + leadMin;
    }

    /**
     * 纯 Java 候选挑选逻辑（便于单测验证相近两门课不循环触发 #145）：
     * 1. 过滤所有已在 deliveredKeys 中的提醒；
     * 2. 若开课前至开课后 3 分钟内存在多门未送达课程，一次性合并进同一批次，避免交替覆盖循环；
     * 3. 否则选取最近未来时刻的全部同刻课程。
     */
    static Candidate selectNextCandidate(List<ScheduledItem> items, int leadMin, long now,
                                         Set<String> deliveredKeys) {
        long lead = leadMin * 60_000L;
        Candidate lateBatch = null;
        Candidate futureBest = null;

        for (ScheduledItem s : items) {
            long fireAt = s.start - lead;
            boolean future = fireAt > now;
            // 延迟窗口以开课时间为准。提前 20 分钟的闹钟晚到 4 分钟时仍应发送。
            boolean latePending = !future && now <= s.start + LATE_GRACE_MS && now < s.end;
            if (!future && !latePending) continue;
            String key = reminderKey(s.start, leadMin);
            if (deliveredKeys != null && deliveredKeys.contains(key)) continue;

            if (latePending) {
                if (lateBatch == null) {
                    lateBatch = new Candidate();
                    lateBatch.start = s.start;
                    lateBatch.end = s.end;
                    lateBatch.startMin = s.startMin;
                    lateBatch.classDateYmd = s.classDateYmd;
                    lateBatch.latePending = true;
                } else {
                    if (s.start < lateBatch.start) {
                        lateBatch.start = s.start;
                        lateBatch.startMin = s.startMin;
                        lateBatch.classDateYmd = s.classDateYmd;
                    }
                    lateBatch.end = Math.max(lateBatch.end, s.end);
                }
                lateBatch.matched.add(s.item);
                lateBatch.keys.add(key);
            } else if (lateBatch == null) {
                if (futureBest == null || s.start < futureBest.start) {
                    futureBest = new Candidate();
                    futureBest.start = s.start;
                    futureBest.end = s.end;
                    futureBest.startMin = s.startMin;
                    futureBest.classDateYmd = s.classDateYmd;
                    futureBest.latePending = false;
                    futureBest.matched.add(s.item);
                    futureBest.keys.add(key);
                } else if (s.start == futureBest.start) {
                    futureBest.end = Math.max(futureBest.end, s.end);
                    futureBest.matched.add(s.item);
                    futureBest.keys.add(key);
                }
            }
        }
        return lateBatch != null ? lateBatch : futureBest;
    }

    /** 供设置页预览与实际闹钟调度共用的唯一查询逻辑，保证展示与触发完全一致。 */
    private static Candidate findNextCandidate(Context c, long now) {
        ClassPlans.Ctx x = ClassPlans.load(c);
        int leadMin = Prefs.classRemindLead(c);
        long today = ClassPlans.midnight(now);
        Set<String> delivered = loadDelivered(c);

        for (int d = 0; d < SCAN_DAYS; d++) {
            long mid = ClassPlans.addDays(today, d);
            String ymd = ClassPlans.ymd(mid);
            List<DayPlan.Item> dayItems = ClassPlans.day(x, ymd);
            if (dayItems.isEmpty()) continue;
            List<ScheduledItem> scheduled = new ArrayList<>(dayItems.size());
            for (DayPlan.Item it : dayItems) {
                scheduled.add(new ScheduledItem(
                        ClassPlans.at(mid, it.startMin),
                        ClassPlans.at(mid, it.endMin),
                        it.startMin, ymd, it));
            }
            Candidate cand = selectNextCandidate(scheduled, leadMin, now, delivered);
            if (cand != null) return cand;
        }
        return null;
    }

    /** 供设置页「课前提醒」行直接展示下一次实际提醒时间、补发中、无课或权限/渠道关闭状态。 */
    static String nextScheduleSummary(Context c, long now) {
        int lead = Prefs.classRemindLead(c);
        boolean enabled = Prefs.classRemind(c);
        boolean notifyOk = canNotify(c);
        if (enabled && notifyOk && !Notify.canNotifyChannel(c, CH)) {
            return "系统已关闭上课提醒通知类别 · 点击前往开启";
        }
        boolean exactOk = Wake.canScheduleExact(c);
        com.ecut.campus.data.ReminderPreview.NextEvent nextEv = null;
        if (enabled && notifyOk) {
            Candidate cand = findNextCandidate(c, now);
            if (cand != null && !cand.matched.isEmpty()) {
                if (cand.latePending) {
                    String name = cand.matched.get(0).name;
                    String extra = cand.matched.size() > 1 ? (" 等 " + cand.matched.size() + " 门课") : "";
                    return name + extra + " 提醒即将补发";
                }
                int fireMin = cand.startMin - lead;
                String fireDate = cand.classDateYmd;
                if (fireMin < 0) {
                    fireMin += 1440;
                    fireDate = com.ecut.campus.data.Dates.addDays(cand.classDateYmd, -1);
                }
                nextEv = new com.ecut.campus.data.ReminderPreview.NextEvent(
                        fireDate, fireMin, cand.startMin, cand.matched.get(0).name);
            }
        }
        return com.ecut.campus.data.ReminderPreview.describe(
                enabled, notifyOk, exactOk, lead, nextEv, ClassPlans.ymd(now));
    }

    /** 往后 35 天里最近一时刻的课程提醒（聚合同时刻/同补发窗口多门课）。 */
    static Intent findNext(Context c, long now) {
        Candidate cand = findNextCandidate(c, now);
        if (cand == null || cand.matched.isEmpty()) return null;
        int leadMin = Prefs.classRemindLead(c);
        List<DayPlan.Item> matched = cand.matched;

        CourseTodo todoBook = CourseTodoStore.load(c);
        String time = com.ecut.campus.data.Timetable.Session.formatHm(cand.startMin);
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
                sb.append("· ").append(com.ecut.campus.data.Timetable.Session.formatHm(it.startMin))
                        .append(" ").append(it.name);
                if (!it.location.isEmpty()) sb.append(" · ").append(it.location);
                if (!it.sections.isEmpty()) sb.append("（").append(it.sections).append("）");
            }
        }

        String[] keys = cand.keys.isEmpty()
                ? new String[]{reminderKey(cand.start, leadMin)}
                : cand.keys.toArray(new String[0]);
        Intent i = new Intent(c, Receiver.class);
        i.putExtra(EX_START, cand.start);
        i.putExtra(EX_END, cand.end);
        i.putExtra(EX_TITLE, title);
        i.putExtra(EX_TEXT, sb.toString());
        i.putExtra(EX_KEY, keys[0]);
        i.putExtra(EX_KEYS, keys);
        return i;
    }

    private static PendingIntent pending(Context c, Intent extras) {
        Intent i = extras != null ? extras : new Intent(c, Receiver.class);
        return PendingIntent.getBroadcast(c, REQ, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static boolean canNotify(Context c) {
        return Notify.canNotify(c);
    }

    static void post(Context c, Intent data) {
        if (!Prefs.classRemind(c)) return;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(CH, "上课提醒", NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription("上课前提醒课程和教室");
            ch.setSound(null, null);
            nm.createNotificationChannel(ch);
        }
        // 渠道被用户单独关闭时不记已送达，不静默吞掉
        if (!Notify.canNotifyChannel(c, CH)) return;
        long start = data.getLongExtra(EX_START, 0);
        long now = System.currentTimeMillis();
        // Doze 延迟超过开课后宽限窗口（3 分钟）时不再中途补发「快上课了」提醒
        if (start <= 0 || now < start - Prefs.classRemindLead(c) * 60_000L
                || now > start + LATE_GRACE_MS) return;

        // 已进入广播队列的旧闹钟无法靠 cancel 撤回，发送前以最新课表和考试重新生成内容。
        Intent current = findNext(c, now);
        if (current == null || current.getLongExtra(EX_START, 0) != start) return;
        long end = current.getLongExtra(EX_END, 0);
        data = current;
        List<String> incomingKeys = new ArrayList<>();
        String[] arr = data.getStringArrayExtra(EX_KEYS);
        if (arr != null && arr.length > 0) {
            for (String k : arr) if (k != null && !k.isEmpty()) incomingKeys.add(k);
        } else {
            String single = data.getStringExtra(EX_KEY);
            if (single != null && !single.isEmpty()) incomingKeys.add(single);
        }
        Set<String> delivered = loadDelivered(c);
        List<String> unsent = new ArrayList<>();
        for (String k : incomingKeys) {
            if (!delivered.contains(k)) unsent.add(k);
        }
        if (!incomingKeys.isEmpty() && unsent.isEmpty()) {
            return;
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
            if (!unsent.isEmpty()) {
                recordDelivered(c, unsent, now);
            }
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
