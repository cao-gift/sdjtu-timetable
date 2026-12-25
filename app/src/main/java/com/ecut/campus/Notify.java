package com.ecut.campus;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.ecut.campus.data.Grades;

import java.util.List;

/** 新成绩与课表变动通知。 */
public final class Notify {
    public static final int ID_NEW_GRADES = 2001;
    public static final int ID_SCHEDULE_CHANGE = 2002;

    private Notify() {}

    private static final String CH_GRADES = "grades";
    private static final String CH_SCHEDULE_CHANGE = "schedule_change";

    public static void cancelNewGrades(Context ctx) {
        try {
            NotificationManagerCompat.from(ctx).cancel(ID_NEW_GRADES);
        } catch (Throwable ignored) {
        }
    }

    /** 清空本地数据或切换账号时，统一撤销所有业务通知（保留无关的系统更新提示）。 */
    public static void cancelAllBusiness(Context ctx) {
        if (ctx == null) return;
        try {
            NotificationManagerCompat nm = NotificationManagerCompat.from(ctx);
            nm.cancel(ID_NEW_GRADES);
            nm.cancel(ID_SCHEDULE_CHANGE);
            nm.cancel(2101); // ClassReminder
            nm.cancel(NextClassNotice.NOTIF_ID);
            nm.cancel(ExamReminder.NOTIF_ID);
            nm.cancel(TodoReminder.NOTIF_ID);
        } catch (Throwable ignored) {
        }
    }

    /** 通知总权限是否已开启（含 Android 13+ 运行时权限与系统总开关）。 */
    public static boolean canNotify(Context c) {
        if (c == null) return false;
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(c,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false;
        return NotificationManagerCompat.from(c).areNotificationsEnabled();
    }

    /** 检查应用总通知权限及指定通知渠道是否均处于可用状态（单独关闭某通知渠道时返回 false）。 */
    public static boolean canNotifyChannel(Context c, String channelId) {
        if (!canNotify(c)) return false;
        if (channelId == null || channelId.isEmpty()) return true;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return false;
        NotificationChannel ch = nm.getNotificationChannel(channelId);
        if (ch != null && ch.getImportance() == NotificationManager.IMPORTANCE_NONE) {
            return false;
        }
        if (ch != null && ch.getGroup() != null && Build.VERSION.SDK_INT >= 28) {
            android.app.NotificationChannelGroup grp = nm.getNotificationChannelGroup(ch.getGroup());
            if (grp != null && grp.isBlocked()) return false;
        }
        return true;
    }

    public static void requestPermissionIfNeeded(Activity a) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(a,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 41);
        }
    }

    public static void newGrades(Context ctx, List<Grades.CourseGrade> fresh) {
        postNewGrades(ctx, fresh, false);
    }

    /** 教务撤回部分成绩但仍有其他未读成绩时，静默刷新通知内容与数量，不再次响铃打扰用户（#148）。 */
    public static void updateUnreadGradesSilently(Context ctx, List<Grades.CourseGrade> remainingUnread) {
        if (remainingUnread == null || remainingUnread.isEmpty()) {
            cancelNewGrades(ctx);
            return;
        }
        postNewGrades(ctx, remainingUnread, true);
    }

    private static void postNewGrades(Context ctx, List<Grades.CourseGrade> fresh, boolean silentUpdate) {
        if (!Prefs.gradeNotify(ctx) || fresh == null || fresh.isEmpty()) return;
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.createNotificationChannel(new NotificationChannel(CH_GRADES, "新成绩",
                    NotificationManager.IMPORTANCE_DEFAULT));
        }
        if (!canNotifyChannel(ctx, CH_GRADES)) return;
        int privacy = Prefs.gradeNotifyPrivacy(ctx);
        String title;
        String summary;
        StringBuilder body = new StringBuilder();
        if (privacy == Prefs.GRADE_NOTIFY_PRIVATE) {
            title = "你有新的教务消息";
            summary = "点击打开查看详情";
            body.append(summary);
        } else if (privacy == Prefs.GRADE_NOTIFY_HIDE_COURSE) {
            title = "有 " + fresh.size() + " 门新成绩已公布";
            summary = "点击进入成绩页翻牌查看";
            body.append(summary);
        } else if (privacy == Prefs.GRADE_NOTIFY_HIDE_SCORE) {
            // 默认隐藏分数，避免在成绩翻牌前从通知栏剧透具体分数
            title = fresh.size() == 1
                    ? "出成绩了：" + fresh.get(0).name
                    : "出了 " + fresh.size() + " 门新成绩";
            for (int i = 0; i < fresh.size() && i < 5; i++) {
                if (body.length() > 0) body.append("\n");
                body.append(fresh.get(i).name).append(" · 成绩已公布");
            }
            if (fresh.size() > 5) body.append("\n…还有 ").append(fresh.size() - 5).append(" 门");
            summary = fresh.size() == 1 ? "成绩已公布，点击翻牌查看" : body.toString().replace("\n", " · ");
        } else {
            title = fresh.size() == 1 ? "出成绩了：" + fresh.get(0).name : "出了 " + fresh.size() + " 门新成绩";
            for (int i = 0; i < fresh.size() && i < 5; i++) {
                Grades.CourseGrade g = fresh.get(i);
                if (body.length() > 0) body.append("\n");
                body.append(g.name).append("  ").append(g.score);
            }
            if (fresh.size() > 5) body.append("\n…还有 ").append(fresh.size() - 5).append(" 门");
            summary = fresh.size() == 1 ? fresh.get(0).score : body.toString().replace("\n", " · ");
        }
        Intent open = new Intent(ctx, GradesActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(ctx, 7, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CH_GRADES)
                .setSmallIcon(R.drawable.ic_nav_grades)
                .setContentTitle(title)
                .setContentText(summary)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setColor(ContextCompat.getColor(ctx, R.color.g_accent))
                .setAutoCancel(true)
                .setContentIntent(pi);
        if (silentUpdate) {
            b.setSilent(true).setOnlyAlertOnce(true);
        }
        try {
            NotificationManagerCompat.from(ctx).notify(ID_NEW_GRADES, b.build());
        } catch (SecurityException ignored) {
        }
    }

    /** 后台同步发现调课、教室变动或新增/取消课程时发出通知。 */
    public static void scheduleChanged(Context ctx, String diffSummary) {
        if (ctx == null || !Prefs.scheduleChangeNotify(ctx)) return;
        int count = com.ecut.campus.data.SyncDiff.changeCount(diffSummary);
        if (count <= 0) return;
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.createNotificationChannel(new NotificationChannel(CH_SCHEDULE_CHANGE, "课表变动提醒",
                    NotificationManager.IMPORTANCE_DEFAULT));
        }
        if (!canNotifyChannel(ctx, CH_SCHEDULE_CHANGE)) return;
        Intent open = new Intent(ctx, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_ACTION, "open")
                .putExtra(MainActivity.EXTRA_VALUE, "today");
        PendingIntent pi = PendingIntent.getActivity(ctx, 18, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String title = count == 1 ? "课表有变动" : "课表有 " + count + " 项变动";
        String first = com.ecut.campus.data.SyncDiff.firstLine(diffSummary);
        NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CH_SCHEDULE_CHANGE)
                .setSmallIcon(R.drawable.ic_nav_timetable)
                .setContentTitle(title)
                .setContentText(first)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(diffSummary))
                .setColor(ContextCompat.getColor(ctx, R.color.g_accent))
                .setAutoCancel(true)
                .setContentIntent(pi);
        try {
            NotificationManagerCompat.from(ctx).notify(ID_SCHEDULE_CHANGE, b.build());
        } catch (SecurityException ignored) {
        }
    }
}
