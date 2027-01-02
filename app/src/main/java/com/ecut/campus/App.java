package com.ecut.campus;

import android.app.Application;

import androidx.appcompat.app.AppCompatDelegate;

public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        DiagLog.installCrashHandler(this);
        BackupRecovery.recoverInterrupted(this);
        AppBackupManager.cleanupInterrupted(this);
        Prefs.migrateSchoolSettings(this);
        applyNightMode(Prefs.nightMode(this));
        G.init(this);
        purgeDemoGrades();
        // 严格遵守「先同意隐私政策、再启动后台联网任务」原则。
        if (Prefs.isPrivacyAccepted(this)) {
            scheduleBackgroundWorkers(this);
        }
    }

    static void scheduleBackgroundWorkers(android.content.Context ctx) {
        android.content.Context app = ctx.getApplicationContext();
        Bg.runDelayed(1200L, () -> {
            try {
                if (!Prefs.isPrivacyAccepted(app)) return;
                GradeCheckWorker.schedule(app);
                TimetableCheckWorker.schedule(app);
                if (ClassWidget.placedCount(app) > 0) WidgetRefreshWorker.schedule(app);
            } catch (Throwable ignored) {
            }
        });
    }

    /** 1.2.2：演示成绩入口已移除，清除旧版遗留演示标记。 */
    private void purgeDemoGrades() {
        try {
            if (Prefs.isGradesDemo(this)) Prefs.setGradesDemo(this, false);
        } catch (Throwable ignored) {
        }
    }

    /** 0 跟随系统，1 浅色，2 深色。 */
    public static void applyNightMode(int mode) {
        AppCompatDelegate.setDefaultNightMode(mode == 1 ? AppCompatDelegate.MODE_NIGHT_NO
                : mode == 2 ? AppCompatDelegate.MODE_NIGHT_YES
                : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }
}
