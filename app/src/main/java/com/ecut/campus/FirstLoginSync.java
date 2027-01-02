package com.ecut.campus;

import android.app.Activity;
import android.content.Context;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebView;

import androidx.annotation.Nullable;

import com.ecut.campus.data.GradesStore;
import com.ecut.campus.data.TimetableStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 首次登录后自动后台一次性全量同步（课表 / 学业成绩 / 考试安排 / 培养方案）：
 * - 仅在软件本地上述四项均为空且尚未执行过首次同步时触发一次；
 * - 触发后即刻持久化标记，后续均需用户主动点击同步（清空本地数据后重置）；
 * - 考试安排与培养方案优先直连 HTTP，遇动态表单或回退时复用宿主隐藏 WebView 通道（与手动同步完全一致）；
 * - 严格绑定 DATA_EPOCH 与凭据代次，清空数据或切换账号时立即丢弃在途结果。
 */
final class FirstLoginSync {

    interface UiListener {
        void onFirstSyncProgress();
    }

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static volatile WeakReference<Activity> hostActivityRef = new WeakReference<>(null);
    private static volatile WeakReference<ViewGroup> hostSyncContainerRef = new WeakReference<>(null);
    private static volatile WeakReference<UiListener> uiListener = new WeakReference<>(null);
    private static volatile WeakReference<java.util.function.Supplier<WebView>> webViewFactoryRef =
            new WeakReference<>(null);
    private static volatile SdjtuExamQuery activeExamQuery;
    private static volatile SdjtuStudySync activePlanSync;

    private FirstLoginSync() {}

    /** 纯判定逻辑（便于 JVM 单测）：仅当未同步过且四类核心本地数据全部为空时允许触发。 */
    static boolean shouldRun(boolean alreadyDone, boolean hasSession, boolean sessionExpired,
                             boolean hasTimetable, boolean hasGrades, boolean hasExams, boolean hasPlan) {
        if (alreadyDone || !hasSession || sessionExpired) return false;
        return !hasTimetable && !hasGrades && !hasExams && !hasPlan;
    }

    static boolean isRunning() {
        return RUNNING.get();
    }

    static void attachHost(@Nullable Activity hostActivity,
                           @Nullable ViewGroup hostSyncContainer,
                           @Nullable UiListener listener,
                           @Nullable java.util.function.Supplier<WebView> webViewFactory) {
        hostActivityRef = new WeakReference<>(hostActivity);
        hostSyncContainerRef = new WeakReference<>(hostSyncContainer);
        uiListener = new WeakReference<>(listener);
        webViewFactoryRef = new WeakReference<>(webViewFactory);
    }

    static void detachHost(@Nullable UiListener listener) {
        if (uiListener.get() == listener) {
            if (activeExamQuery != null) {
                activeExamQuery.cancel();
                activeExamQuery = null;
            }
            if (activePlanSync != null) {
                activePlanSync.cancel();
                activePlanSync = null;
            }
            hostActivityRef = new WeakReference<>(null);
            hostSyncContainerRef = new WeakReference<>(null);
            uiListener = new WeakReference<>(null);
            webViewFactoryRef = new WeakReference<>(null);
        }
    }

    /** 检查是否满足首次登录自动同步条件；满足则立即在后台顺序同步四类数据。 */
    static boolean triggerIfEligible(Context ctx) {
        return triggerIfEligible(ctx, null);
    }

    /**
     * 检查是否满足首次登录自动同步条件：
     * - 满足时标记已执行并在后台顺序同步课表、成绩、考试安排与培养方案；
     * - 不满足时（已执行过或本地已有任一数据）在主线程回调 {@code onNotEligible}。
     */
    static boolean triggerIfEligible(Context ctx, @Nullable Runnable onNotEligible) {
        if (ctx == null) {
            runOnMain(onNotEligible);
            return false;
        }
        Context app = ctx.getApplicationContext();
        if (!Prefs.isPrivacyAccepted(app)
                || Prefs.initialSyncDone(app)
                || !Prefs.hasPortalSession(app)
                || Prefs.sessionExpired(app)
                || !SdjtuSessionProbe.hasSchoolCookie(app)
                || RUNNING.get()) {
            runOnMain(onNotEligible);
            return false;
        }

        Bg.io(() -> {
            boolean hasTt = !TimetableStore.load(app).courses.isEmpty();
            boolean hasGr = GradesStore.load(app).totalCourseCount() > 0;
            boolean hasEx = SdjtuStudyStore.load(app, SdjtuAcademicPages.Feature.EXAMS) != null;
            boolean hasPl = SdjtuStudyStore.load(app, SdjtuAcademicPages.Feature.PLAN) != null;
            return shouldRun(Prefs.initialSyncDone(app), Prefs.hasPortalSession(app),
                    Prefs.sessionExpired(app), hasTt, hasGr, hasEx, hasPl);
        }, eligible -> {
            if (!Boolean.TRUE.equals(eligible) || !RUNNING.compareAndSet(false, true)) {
                runOnMain(onNotEligible);
                return;
            }
            Prefs.setInitialSyncDone(app, true);
            CookieManager.getInstance().flush();
            long epoch = CampusSyncClient.dataEpoch();
            long credGen = SdjtuCredentials.generation(app);
            DiagLog.log(app, "sync", "首次登录触发一次性后台同步（课表/成绩/考试/培养方案）");
            GaugeNotice.show(app, "首次登录成功，正在后台同步课表、成绩、考试与培养方案…");
            runSequence(app, epoch, credGen);
        });
        return true;
    }

    private static void runOnMain(@Nullable Runnable action) {
        if (action == null) return;
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) action.run();
        else Bg.main(action);
    }

    private static boolean stillValid(Context app, long epoch, long credGen) {
        return CampusSyncClient.dataEpoch() == epoch
                && SdjtuCredentials.generation(app) == credGen
                && Prefs.isPrivacyAccepted(app);
    }

    private static void notifyUi() {
        UiListener l = uiListener.get();
        if (l != null) Bg.main(l::onFirstSyncProgress);
    }

    private static java.util.function.Supplier<WebView> hostWebViewFactory() {
        java.util.function.Supplier<WebView> f = webViewFactoryRef.get();
        return f != null ? f : () -> null;
    }

    @Nullable
    private static Activity activeHostActivity() {
        Activity a = hostActivityRef.get();
        return (a != null && !a.isFinishing() && !a.isDestroyed()) ? a : null;
    }

    private static void runSequence(Context app, long epoch, long credGen) {
        List<String> okLabels = new ArrayList<>();
        // 1. 课表
        CampusSyncClient.startLazy(app, hostWebViewFactory(), CampusSyncClient.Kind.TIMETABLE,
                new CampusSyncClient.Callback() {
                    @Override public void onSuccess(int count) {
                        if (!stillValid(app, epoch, credGen)) { finish(app, okLabels, false); return; }
                        okLabels.add("课表");
                        CalendarSyncManager.syncIfEnabledAsync(app);
                        notifyUi();
                        syncGrades(app, epoch, credGen, okLabels);
                    }

                    @Override public void onFailure(String message) {
                        if (!stillValid(app, epoch, credGen)) { finish(app, okLabels, false); return; }
                        syncGrades(app, epoch, credGen, okLabels);
                    }

                    @Override public void onSuperseded() {
                        finish(app, okLabels, false);
                    }
                });
    }

    private static void syncGrades(Context app, long epoch, long credGen, List<String> okLabels) {
        CampusSyncClient.startLazy(app, hostWebViewFactory(), CampusSyncClient.Kind.GRADES,
                new CampusSyncClient.Callback() {
                    @Override public void onSuccess(int count) {
                        if (!stillValid(app, epoch, credGen)) { finish(app, okLabels, false); return; }
                        okLabels.add("成绩");
                        notifyUi();
                        syncExams(app, epoch, credGen, okLabels);
                    }

                    @Override public void onFailure(String message) {
                        if (!stillValid(app, epoch, credGen)) { finish(app, okLabels, false); return; }
                        syncExams(app, epoch, credGen, okLabels);
                    }

                    @Override public void onSuperseded() {
                        finish(app, okLabels, false);
                    }
                });
    }

    private static void syncExams(Context app, long epoch, long credGen, List<String> okLabels) {
        if (!stillValid(app, epoch, credGen)) { finish(app, okLabels, false); return; }
        Activity hostAct = activeHostActivity();
        ViewGroup hostContainer = hostSyncContainerRef.get();
        if (hostAct != null && hostContainer != null) {
            // 与考试安排页手动同步完全一致：先 HTTP 直连，遇回退自动切隐藏 WebView 跑完「期末 + 提前期末」双表合并
            activeExamQuery = SdjtuExamQuery.start(hostAct, hostContainer, new SdjtuExamQuery.Callback() {
                @Override public void onSuccess(JSONObject data) {
                    activeExamQuery = null;
                    if (!stillValid(app, epoch, credGen)) { finish(app, okLabels, false); return; }
                    saveExamResult(app, data, okLabels);
                    syncPlan(app, epoch, credGen, okLabels);
                }

                @Override public void onPartial(JSONObject data, String message, boolean loginRequired) {
                    activeExamQuery = null;
                    if (!stillValid(app, epoch, credGen)) { finish(app, okLabels, false); return; }
                    JSONArray arr = data == null ? null : data.optJSONArray("exams");
                    if (arr != null && arr.length() > 0 && SdjtuExamSchedule.valid(data)) {
                        saveExamResult(app, data, okLabels);
                    }
                    syncPlan(app, epoch, credGen, okLabels);
                }

                @Override public void onFailure(String message, boolean loginRequired) {
                    activeExamQuery = null;
                    if (!stillValid(app, epoch, credGen)) { finish(app, okLabels, false); return; }
                    DiagLog.log(app, "sync", "首次同步考试安排未完成：" + message);
                    syncPlan(app, epoch, credGen, okLabels);
                }
            });
            return;
        }
        SdjtuStudyStore.Query guard = new SdjtuStudyStore.Query(app, SdjtuAcademicPages.Feature.EXAMS);
        AtomicBoolean cancelled = new AtomicBoolean(false);
        SdjtuDirectStudy.fetchExamsAsync(app, cancelled, out -> {
            if (!stillValid(app, epoch, credGen) || !guard.current(app)) {
                finish(app, okLabels, false);
                return;
            }
            if (out.status == SdjtuDirectStudy.Status.SUCCESS && out.data != null) {
                saveExamResult(app, out.data, okLabels);
            }
            syncPlan(app, epoch, credGen, okLabels);
        });
    }

    private static void saveExamResult(Context app, JSONObject data, List<String> okLabels) {
        if (data == null) return;
        if (SdjtuStudyStore.save(app, SdjtuAcademicPages.Feature.EXAMS, data, System.currentTimeMillis())) {
            okLabels.add("考试安排");
            ExamReminder.reschedule(app);
            CalendarSyncManager.syncExamsIfEnabledAsync(app);
            notifyUi();
        }
    }

    private static void syncPlan(Context app, long epoch, long credGen, List<String> okLabels) {
        if (!stillValid(app, epoch, credGen)) { finish(app, okLabels, false); return; }
        Activity hostAct = activeHostActivity();
        ViewGroup hostContainer = hostSyncContainerRef.get();
        if (hostAct != null && hostContainer != null) {
            activePlanSync = SdjtuStudySync.start(hostAct, hostContainer,
                    SdjtuAcademicPages.Feature.PLAN, new JSONObject(), new SdjtuStudySync.Callback() {
                        @Override public void onSuccess(JSONObject data) {
                            activePlanSync = null;
                            if (!stillValid(app, epoch, credGen)) { finish(app, okLabels, false); return; }
                            if (data != null && SdjtuStudyStore.save(
                                    app, SdjtuAcademicPages.Feature.PLAN, data, System.currentTimeMillis())) {
                                okLabels.add("培养方案");
                                notifyUi();
                            }
                            finish(app, okLabels, true);
                        }

                        @Override public void onFailure(String message, boolean loginRequired) {
                            activePlanSync = null;
                            if (!stillValid(app, epoch, credGen)) { finish(app, okLabels, false); return; }
                            finish(app, okLabels, true);
                        }

                        @Override public void onChoose(String message, JSONObject data) {
                            activePlanSync = null;
                            if (!stillValid(app, epoch, credGen)) { finish(app, okLabels, false); return; }
                            finish(app, okLabels, true);
                        }
                    });
            return;
        }
        SdjtuStudyStore.Query guard = new SdjtuStudyStore.Query(app, SdjtuAcademicPages.Feature.PLAN);
        AtomicBoolean cancelled = new AtomicBoolean(false);
        SdjtuDirectStudy.fetchStudyAsync(app, SdjtuAcademicPages.Feature.PLAN, new JSONObject(), cancelled, out -> {
            if (!stillValid(app, epoch, credGen) || !guard.current(app)) {
                finish(app, okLabels, false);
                return;
            }
            if (out.status == SdjtuDirectStudy.Status.SUCCESS && out.data != null) {
                if (SdjtuStudyStore.save(app, SdjtuAcademicPages.Feature.PLAN, out.data, System.currentTimeMillis())) {
                    okLabels.add("培养方案");
                    notifyUi();
                }
            }
            finish(app, okLabels, true);
        });
    }

    private static void finish(Context app, List<String> okLabels, boolean announce) {
        activeExamQuery = null;
        activePlanSync = null;
        RUNNING.set(false);
        if (!announce) return;
        if (!okLabels.isEmpty()) {
            ClassReminder.reschedule(app);
            NextClassNotice.update(app);
            Bg.runDelayed(200L, () -> ClassWidget.updateAll(app));
            notifyUi();
            String joined = android.text.TextUtils.join("、", okLabels);
            DiagLog.log(app, "sync", "首次登录自动同步完成：" + joined);
            GaugeNotice.showLong(app, "首次同步完成：" + joined + " 已就绪");
        } else {
            DiagLog.log(app, "sync", "首次登录自动同步未取得数据，可稍后手动点击同步");
        }
    }
}
