package com.ecut.campus;

import android.app.Activity;
import android.view.ViewGroup;

import org.json.JSONException;
import org.json.JSONObject;

/** 复用本人统一门户会话，顺序查询同一学期的两份学校表单，一次回调交付合并结果。 */
final class SdjtuExamQuery {
    interface Callback {
        void onSuccess(JSONObject data);
        void onPartial(JSONObject data, String message, boolean loginRequired);
        void onFailure(String message, boolean loginRequired);
    }

    private final Activity activity;
    private final ViewGroup host;
    private final Callback callback;
    private final java.util.concurrent.atomic.AtomicBoolean directCancelled =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private boolean directLoginAttempted;
    private SdjtuStudySync running;
    private JSONObject first;
    private String term = "";
    private String firstFailure;
    private boolean finished;

    private SdjtuExamQuery(Activity activity, ViewGroup host, Callback callback) {
        this.activity = activity;
        this.host = host;
        this.callback = callback;
    }

    static SdjtuExamQuery start(Activity activity, ViewGroup host, Callback callback) {
        SdjtuExamQuery query = new SdjtuExamQuery(activity, host, callback);
        query.startDirectOrWebView();
        return query;
    }

    private void startDirectOrWebView() {
        boolean hasSession = Prefs.hasPortalSession(activity)
                && !Prefs.sessionExpired(activity)
                && SdjtuSessionProbe.hasSchoolCookie(activity);
        if (hasSession) {
            tryDirectExams(true);
            return;
        }
        if (SdjtuAutoLogin.canAttempt(activity) && !SdjtuDirectLogin.shouldSkipForCooldown(activity)) {
            tryDirectLoginThenExams();
            return;
        }
        read(false);
    }

    private void tryDirectExams(boolean allowDirectRelogin) {
        if (finished) return;
        SdjtuDirectStudy.fetchExamsAsync(activity, directCancelled, out -> {
            if (finished) return;
            switch (out.status) {
                case SUCCESS:
                    finished = true;
                    Prefs.setPortalSession(activity, true);
                    Prefs.setSessionExpired(activity, false);
                    callback.onSuccess(out.data);
                    return;
                case IP_BLOCKED:
                    finished = true;
                    callback.onFailure(out.message, false);
                    return;
                case EXPIRED:
                    Prefs.setPortalSession(activity, false);
                    Prefs.setSessionExpired(activity, true);
                    if (allowDirectRelogin && !directLoginAttempted
                            && SdjtuAutoLogin.canAttempt(activity)
                            && !SdjtuDirectLogin.shouldSkipForCooldown(activity)) {
                        tryDirectLoginThenExams();
                    } else {
                        read(false);
                    }
                    return;
                default:
                    read(false);
            }
        });
    }

    private void tryDirectLoginThenExams() {
        if (finished || directLoginAttempted) {
            read(false);
            return;
        }
        directLoginAttempted = true;
        SdjtuDirectLogin.loginAsync(activity, null, directCancelled, out -> {
            if (finished) return;
            DiagLog.log(activity, "study", "DIRECT_LOGIN(EXAMS): " + out.status + " " + out.detail);
            switch (out.status) {
                case SUCCESS:
                    tryDirectExams(false);
                    return;
                case IP_BLOCKED:
                    finished = true;
                    callback.onFailure(out.message, false);
                    return;
                case MANUAL:
                    finished = true;
                    callback.onFailure(out.message, true);
                    return;
                default:
                    read(false);
            }
        });
    }

    private void read(boolean early) {
        JSONObject request = new JSONObject();
        try {
            request.put("examKind", early ? "early" : "final");
            if (!term.isEmpty()) request.put("term", term);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        running = SdjtuStudySync.start(activity, host, SdjtuAcademicPages.Feature.EXAMS, request,
                new SdjtuStudySync.Callback() {
            @Override public void onSuccess(JSONObject data) {
                if (finished) return;
                if (!early) {
                    first = data;
                    term = data.optString("term");
                    read(true);
                    return;
                }
                complete(data, firstFailure, false);
            }

            @Override public void onChoose(String reason, JSONObject options) {
                onFailure(reason, false);
            }

            @Override public void onFailure(String message, boolean loginRequired) {
                if (finished) return;
                if (!early && !loginRequired) {
                    firstFailure = message;
                    term = running.submittedTerm();
                    read(true);
                } else {
                    complete(null, message, loginRequired);
                }
            }
        });
    }

    private void complete(JSONObject second, String reason, boolean loginRequired) {
        finished = true;
        running = null;
        // A returned row set for a different semester cannot complete this refresh.
        if (second != null && !term.isEmpty() && !term.equals(second.optString("term"))) {
            DiagLog.saveParseFailureSnapshot(activity, "STUDY_EXAMS", "教务返回的学期与本次查询不一致",
                    "", "expected=" + term + " actual=" + second.optString("term"));
            second = null;
            reason = "教务返回的学期与本次查询不一致。";
        }
        if (first == null && second == null) {
            callback.onFailure(reason == null ? "未能取得考试安排，请重试。" : reason, loginRequired);
            return;
        }
        JSONObject merged;
        try {
            merged = SdjtuExamSchedule.merge(first, second);
        } catch (IllegalArgumentException e) {
            DiagLog.saveParseFailureSnapshot(activity, "STUDY_EXAMS", "教务返回的考试安排无法识别",
                    "", e.getMessage());
            callback.onFailure("教务返回的考试安排无法识别，请重试。", loginRequired);
            return;
        }
        if (first != null && second != null) callback.onSuccess(merged);
        else callback.onPartial(merged, "考试安排未全部取得。" + (reason == null ? "" : reason), loginRequired);
    }

    void cancel() {
        finished = true;
        directCancelled.set(true);
        if (running != null) running.cancel();
        running = null;
    }
}
