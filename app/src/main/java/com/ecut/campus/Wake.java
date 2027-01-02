package com.ecut.campus;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.os.Build;

/**
 * 小组件 / 通知栏「下一节课」的上下课闹钟。
 * 以前用 setWindow：手机放着不动进入省电休眠（Doze）后，这种闹钟会被系统一直往后压，
 * 直到亮屏甚至打开 App 才响，表现就是「课上完了小组件还停在那节，点进去才刷新」。
 * 现在用 AllowWhileIdle：休眠中也照样叫醒；系统允许精确闹钟时按点叫，不允许就尽量准时。
 */
final class Wake {
    private Wake() {
    }

    // 同一队列串行更新三类闹钟，避免一个旧任务在新任务之后取消或覆盖新计划。
    private static final java.util.concurrent.Executor QUEUE =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final java.util.Set<Class<?>> WAITING = new java.util.HashSet<>();

    static void enqueue(Context c, Class<?> kind, Runnable task) {
        synchronized (WAITING) {
            if (!WAITING.add(kind)) return;
        }
        QUEUE.execute(() -> {
            synchronized (WAITING) { WAITING.remove(kind); }
            safely(c, task);
        });
    }

    static void receive(android.content.BroadcastReceiver receiver, Context c, Runnable task) {
        android.content.BroadcastReceiver.PendingResult pending = receiver.goAsync();
        QUEUE.execute(() -> {
            try {
                safely(c, task);
            } finally {
                if (pending != null) pending.finish();
            }
        });
    }

    static void safely(Context c, Runnable task) {
        try {
            task.run();
        } catch (RuntimeException | OutOfMemoryError failure) {
            DiagLog.error(c, "alarm", "提醒或组件任务失败", failure);
        }
    }

    static boolean canScheduleExact(Context c) {
        if (c == null) return false;
        if (Build.VERSION.SDK_INT < 31) return true;
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            return am != null && am.canScheduleExactAlarms();
        } catch (Throwable ignored) {
            return false;
        }
    }

    static void at(Context c, long when, PendingIntent pi) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        if (canScheduleExact(c)) {
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
                return;
            } catch (RuntimeException denied) {
                // 权限可能在检查后撤销，继续尝试普通闹钟。
            }
        }
        safely(c, () -> am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi));
    }
}
