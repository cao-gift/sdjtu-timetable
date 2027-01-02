package com.ecut.campus;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.util.concurrent.TimeUnit;

/**
 * 小组件兜底刷新：约每 15 分钟一次（系统允许的最短间隔），按开关与缓存时效更新天气并重画。
 * 有的手机（vivo / OPPO / 小米等）会把烫梨的上下课闹钟压住或丢掉，
 * 这时课上完了卡片还停在那节；有这个兜底，最多十几分钟就会自己翻过去。
 * 桌面上没放小组件时自己取消。
 */
public class WidgetRefreshWorker extends Worker {
    private static final String NAME = "widget_refresh";

    public WidgetRefreshWorker(@NonNull Context c, @NonNull WorkerParameters p) {
        super(c, p);
    }

    static void schedule(Context c) {
        try {
            PeriodicWorkRequest req = new PeriodicWorkRequest.Builder(
                    WidgetRefreshWorker.class, 15, TimeUnit.MINUTES).build();
            WorkManager.getInstance(c).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req);
        } catch (Throwable ignored) {
        }
    }

    static void cancel(Context c) {
        try {
            WorkManager.getInstance(c).cancelUniqueWork(NAME);
        } catch (Throwable ignored) {
        }
    }

    @NonNull
    @Override
    public Result doWork() {
        Context c = getApplicationContext();
        if (isStopped() || !Prefs.isPrivacyAccepted(c)) return Result.success();
        if (ClassWidget.placedCount(c) == 0) {
            cancel(c);
            return Result.success();
        }
        try {
            RainWeather.refreshInWorkerIfNeeded(c);
            if (isStopped() || !Prefs.isPrivacyAccepted(c)) return Result.success();
            ClassWidget.updateAll(c);
            Prefs.markWidgetBgRefresh(c);
        } catch (RuntimeException | OutOfMemoryError failure) {
            DiagLog.error(c, "widget", "后台刷新失败", failure);
            if (!isStopped() && getRunAttemptCount() == 0) return Result.retry();
        }
        return Result.success();
    }
}
