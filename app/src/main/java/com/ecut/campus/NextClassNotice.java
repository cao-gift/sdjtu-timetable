package com.ecut.campus;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import com.ecut.campus.data.DayPlan;
import com.ecut.campus.data.Dates;
import com.ecut.campus.data.NextClassText;
import com.ecut.campus.data.WidgetDay;

import java.util.List;

/**
 * 通知栏常驻「下一节课」（默认关）：一条低优先级、静音、不能滑掉的通知，写着正在上 / 下一节 / 明天第一节的课名、时间、教室。
 * 不用前台服务：只在上课、下课、上课前 60 分钟、零点这些时刻用不精确闹钟（RTC，不唤醒）刷新一次，
 * 另外开机、改时间、升级、课表/作息变了（ClassWidget.updateAll 会顺手调这里）也刷新。倒计时由系统 Chronometer 自己走。
 */
public final class NextClassNotice {
    private NextClassNotice() {}

    static final String CH = "next_class";
    static final int NOTIF_ID = 2102;
    private static final int REQ_TICK = 62, REQ_OPEN = 10;
    static final String ACTION_TICK = "com.ecut.campus.NEXT_CLASS_TICK";

    /** 算一遍要显示什么、发/撤通知、排下一次刷新。任何一步出错都不往外抛。 */
    public static void update(Context c) {
        try {
            if (!Prefs.nextClassNotice(c)) {
                cancel(c);
                return;
            }
            long now = System.currentTimeMillis();
            if (!ClassReminder.canNotify(c)) {
                cancel(c);
                return;
            }
            NextClassText.Notice n = notice(c, now);
            if (n.kind == NextClassText.NONE) {
                NotificationManagerCompat.from(c).cancel(NOTIF_ID);
            } else {
                post(c, n, now);
            }
            schedule(c, now);
        } catch (Throwable ignored) {
        }
    }

    /** 关掉开关：撤通知、取消闹钟。 */
    static void cancel(Context c) {
        try {
            NotificationManagerCompat.from(c).cancel(NOTIF_ID);
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am != null) am.cancel(tick(c));
        } catch (Throwable ignored) {
        }
    }

    static NextClassText.Notice notice(Context c, long now) {
        ClassPlans.Ctx x = ClassPlans.load(c);
        String ymd = ClassPlans.ymd(now);
        if (!semesterOk(x, ymd)) return new NextClassText.Notice();
        List<DayPlan.Item> today = ClassPlans.day(x, ymd);
        String tmr = Dates.addDays(ymd, 1);
        List<DayPlan.Item> tomorrow = semesterOk(x, tmr) ? ClassPlans.day(x, tmr) : null;
        return NextClassText.build(today, tomorrow, ClassPlans.nowMinutes(now));
    }

    private static boolean semesterOk(ClassPlans.Ctx x, String ymd) {
        if (x.t == null || x.t.courses.isEmpty() || !Dates.valid(x.start)) return false;
        int week = Dates.weekOf(x.start, ymd);
        return week >= 1 && (x.totalWeeks <= 0 || week <= x.totalWeeks);
    }

    private static void post(Context c, NextClassText.Notice n, long now) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(CH, "下一节课", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("通知栏常驻显示下一节课（静音，不弹出）");
            ch.setSound(null, null);
            ch.enableVibration(false);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_ACTION, "open")
                .putExtra(MainActivity.EXTRA_VALUE, "timetable");
        PendingIntent pi = PendingIntent.getActivity(c, REQ_OPEN, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String bodyText = n.text;
        String todoNote = CourseTodoStore.load(c).reminderSummary(n.courseName);
        if (!todoNote.isEmpty()) bodyText = bodyText + "\n" + todoNote;

        NotificationCompat.Builder b = new NotificationCompat.Builder(c, CH)
                .setSmallIcon(R.drawable.ic_nav_timetable)
                .setContentTitle(n.title)
                .setContentText(bodyText.replace('\n', ' '))
                .setStyle(new NotificationCompat.BigTextStyle().bigText(bodyText))
                .setColor(androidx.core.content.ContextCompat.getColor(c, R.color.g_accent))
                .setColorized(n.kind == NextClassText.CURRENT)
                .setPriority(n.kind == NextClassText.CURRENT
                        ? NotificationCompat.PRIORITY_DEFAULT : NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setLocalOnly(true)
                .setContentIntent(pi);

        int nowMin = ClassPlans.nowMinutes(now);
        if (n.kind == NextClassText.CURRENT && n.endMin > n.startMin && n.startMin >= 0) {
            int total = Math.max(1, n.endMin - n.startMin);
            int elapsed = Math.max(0, Math.min(total, nowMin - n.startMin));
            b.setProgress(total, elapsed, false);
        }
        if (n.countdownMin >= 0) {
            long target = ClassPlans.at(ClassPlans.midnight(now), n.countdownMin);
            if (target > now) {
                // 仅保留系统动态倒计时控件，副行改用绝对时刻避免静态分钟数与动态秒表矛盾
                b.setWhen(target).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true);
                String targetHm = com.ecut.campus.data.Timetable.Session.formatHm(n.countdownMin);
                String sub = n.kind == NextClassText.CURRENT
                        ? "正在上课 · " + targetHm + " 下课" : targetHm + " 上课";
                b.setSubText(sub);
                // Android 14+ 实况通知 / 灵动岛状态胶囊元数据（不依赖 compileSdk 34+ API）
                if (Build.VERSION.SDK_INT >= 34) {
                    android.os.Bundle liveExtras = new android.os.Bundle();
                    liveExtras.putBoolean("android.requestPromotedOngoing", true);
                    liveExtras.putString("android.shortCriticalText",
                            n.kind == NextClassText.CURRENT ? targetHm + "下课" : targetHm + "上课");
                    b.addExtras(liveExtras);
                }
            } else {
                b.setShowWhen(false);
            }
        } else {
            b.setShowWhen(false);
        }
        try {
            NotificationManagerCompat.from(c).notify(NOTIF_ID, b.build());
        } catch (SecurityException ignored) {
        }
    }

    /** 下一次刷新：今天最近的上课 / 下课 / 上课前 60 分钟，没有就明早 0:01。窗口 1 分钟（不精确就够）。 */
    private static void schedule(Context c, long now) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        long today = ClassPlans.midnight(now);
        long next = ClassPlans.addDays(today, 1) + 60_000L;
        try {
            ClassPlans.Ctx x = ClassPlans.load(c);
            int b = WidgetDay.nextRefreshMin(ClassPlans.day(x, ClassPlans.ymd(now)), ClassPlans.nowMinutes(now));
            if (b >= 0) next = Math.min(next, ClassPlans.at(today, b));
        } catch (Exception ignored) {
        }
        long fire = next > now ? (next + 2_000L) : (now + 30_000L);
        Wake.at(c, fire, tick(c));
    }

    private static PendingIntent tick(Context c) {
        Intent i = new Intent(c, Receiver.class).setAction(ACTION_TICK);
        return PendingIntent.getBroadcast(c, REQ_TICK, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 自己的刷新闹钟 + 开机 / 改时间 / 换时区 / 跨天 / 升级 / 精确闹钟权限变更。开关关着时只是空跑一下。 */
    static boolean isSystemRefresh(String action) {
        return Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action);
    }

    public static final class Receiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent intent) {
            String act = intent == null ? null : intent.getAction();
            if (act == null) return;
            boolean exactPermChanged = Build.VERSION.SDK_INT >= 31
                    && AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED.equals(act);
            boolean known = ACTION_TICK.equals(act)
                    || isSystemRefresh(act) || Intent.ACTION_DATE_CHANGED.equals(act)
                    || exactPermChanged;
            if (!known) return;
            Context app = c.getApplicationContext();
            if (!Prefs.isPrivacyAccepted(app)) return;
            if (exactPermChanged || Intent.ACTION_DATE_CHANGED.equals(act)) {
                ClassReminder.reschedule(app);
                ExamReminder.reschedule(app);
                TodoReminder.reschedule(app);
            }
            Wake.receive(this, app, () -> {
                boolean placed = ClassWidget.placedCount(app) > 0;
                if (placed) Prefs.markWidgetBgRefresh(app);
                ClassWidget.updateAll(app);
                if (placed) WidgetRefreshWorker.schedule(app);
            });
        }
    }
}
