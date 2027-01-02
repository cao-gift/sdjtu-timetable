package com.ecut.campus;

import android.content.Context;
import android.os.SystemClock;
import android.webkit.CookieManager;

import com.ecut.campus.data.PortalError;
import com.ecut.campus.data.SdjtuDirectStudyParser;
import com.ecut.campus.data.SdjtuPortal;
import com.ecut.campus.data.SdjtuSessionCheck;
import com.ecut.campus.data.SyncTiming;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * 复用 WebView Cookie 直接通过 HTTP 拉取交院「查空教室 / 培养方案 / 考试安排」，
 * 会话有效时跳过隐藏 WebView 渲染与菜单点击，实现亚秒级直出；
 * 遇到过期、动态脚本联动或结构不匹配时无缝回退至现有 WebView 通道。
 */
final class SdjtuDirectStudy {

    enum Status {
        SUCCESS,
        CHOOSE,
        EXPIRED,
        IP_BLOCKED,
        FALLBACK
    }

    static final class Outcome {
        final Status status;
        final JSONObject data;
        final String message;
        final String detail;

        Outcome(Status status, JSONObject data, String message, String detail) {
            this.status = status;
            this.data = data;
            this.message = message == null ? "" : message;
            this.detail = detail == null ? "" : detail;
        }
    }

    private static final int CONNECT_TIMEOUT_MS = 7_000;
    private static final int READ_TIMEOUT_MS = 10_000;
    private static final int MAX_REDIRECTS = 3;
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int MAX_EXAM_PAGES = 20;

    private SdjtuDirectStudy() {}

    static void fetchStudyAsync(Context ctx, SdjtuAcademicPages.Feature feature, JSONObject request,
                                AtomicBoolean cancelled, Consumer<Outcome> onResult) {
        Context app = ctx.getApplicationContext();
        SyncTiming timing = new SyncTiming(SystemClock.elapsedRealtime());
        Bg.network(() -> {
            Outcome out;
            try {
                out = feature == SdjtuAcademicPages.Feature.ROOMS
                        ? fetchRoomsBlocking(app, request, cancelled)
                        : fetchPlanBlocking(app, request, cancelled);
            } catch (Throwable t) {
                out = new Outcome(Status.FALLBACK, null, "", "exc:" + t.getClass().getSimpleName());
            }
            if (cancelled.get()) return;
            long now = SystemClock.elapsedRealtime();
            timing.mark("direct", now);
            DiagLog.log(app, "study", "DIRECT_" + feature.name() + ": " + out.status
                    + " " + out.detail + " · " + timing.formatSummary(now));
            Outcome finalOut = out;
            Bg.main(() -> {
                if (!cancelled.get()) onResult.accept(finalOut);
            });
        });
    }

    static void fetchExamsAsync(Context ctx, AtomicBoolean cancelled, Consumer<Outcome> onResult) {
        Context app = ctx.getApplicationContext();
        SyncTiming timing = new SyncTiming(SystemClock.elapsedRealtime());
        Bg.network(() -> {
            Outcome out;
            try {
                out = fetchExamsBlocking(app, cancelled);
            } catch (Throwable t) {
                out = new Outcome(Status.FALLBACK, null, "", "exc:" + t.getClass().getSimpleName());
            }
            if (cancelled.get()) return;
            long now = SystemClock.elapsedRealtime();
            timing.mark("direct", now);
            DiagLog.log(app, "study", "DIRECT_EXAMS: " + out.status
                    + " " + out.detail + " · " + timing.formatSummary(now));
            Outcome finalOut = out;
            Bg.main(() -> {
                if (!cancelled.get()) onResult.accept(finalOut);
            });
        });
    }

    // ========================== 培养方案 ==========================

    private static Outcome fetchPlanBlocking(Context ctx, JSONObject request, AtomicBoolean cancelled) {
        String validBase = resolveAcademicBase(ctx);
        if (validBase.isEmpty()) return new Outcome(Status.FALLBACK, null, "", "invalid_base");
        String referer = validBase + "framework/xsMain.jsp";
        String wantedChoice = request != null ? request.optString("planChoice", "") : "";

        List<String> candidates = new ArrayList<>();
        addUnique(candidates, SdjtuStudyRoute.load(ctx, SdjtuAcademicPages.Feature.PLAN));
        addUnique(candidates, validBase + "pyfa/pyfa_query");
        addUnique(candidates, validBase + "pyfa/pyfa_query.do");
        addUnique(candidates, validBase + "pyfa/topyfamx");

        // 若未命中候选，再从 xsMain.jsp 菜单中探测一次真实入口
        PageResp matched = null;
        SdjtuDirectStudyParser.PlanPage parsed = null;
        for (int pass = 0; pass < 2 && matched == null; pass++) {
            if (pass == 1) {
                String discovered = discoverMenuLinks(ctx, validBase, cancelled).planUrl;
                if (discovered.isEmpty() || candidates.contains(discovered)) break;
                candidates.clear();
                candidates.add(discovered);
            }
            for (String url : candidates) {
                if (cancelled.get()) return new Outcome(Status.FALLBACK, null, "", "cancelled");
                PageResp r = httpRequest(url, referer, null, cancelled);
                if (r.ipBlocked) return new Outcome(Status.IP_BLOCKED, null, PortalError.IP_BLOCKED_MESSAGE, "http_403");
                if (r.expired) return new Outcome(Status.EXPIRED, null, "", r.reason);
                if (r.body == null) continue;
                if (SdjtuSessionCheck.isLoginBody(r.body)) {
                    return new Outcome(Status.EXPIRED, null, "", "login_body");
                }
                SdjtuDirectStudyParser.PlanPage pp = SdjtuDirectStudyParser.parsePlanPage(r.body, r.finalUrl, wantedChoice);
                if (pp.hasData() || pp.hasForm()) {
                    matched = r;
                    parsed = pp;
                    SdjtuStudyRoute.remember(ctx, SdjtuAcademicPages.Feature.PLAN, r.finalUrl);
                    break;
                }
            }
        }
        if (matched == null || parsed == null) {
            return new Outcome(Status.FALLBACK, null, "", "plan_entry_not_matched");
        }
        if (parsed.hasData()) {
            if (!SdjtuStudyStore.valid(SdjtuAcademicPages.Feature.PLAN, parsed.data)) {
                return new Outcome(Status.FALLBACK, null, "", "plan_data_invalid");
            }
            int count = parsed.data.optJSONArray("courses") == null ? 0 : parsed.data.optJSONArray("courses").length();
            return new Outcome(Status.SUCCESS, parsed.data, "", "plan_get_ok courses=" + count);
        }

        // 旧版查询表单：发一次 POST 拉课程表
        byte[] payload = SdjtuDirectStudyParser.encodeFormBody(parsed.postParams).getBytes(StandardCharsets.UTF_8);
        PageResp postResp = httpRequest(parsed.postUrl, matched.finalUrl, payload, cancelled);
        if (cancelled.get()) return new Outcome(Status.FALLBACK, null, "", "cancelled");
        if (postResp.ipBlocked) return new Outcome(Status.IP_BLOCKED, null, PortalError.IP_BLOCKED_MESSAGE, "post_403");
        if (postResp.expired) return new Outcome(Status.EXPIRED, null, "", postResp.reason);
        if (postResp.body == null) return new Outcome(Status.FALLBACK, null, "", "post_" + postResp.reason);
        if (SdjtuSessionCheck.isLoginBody(postResp.body)) {
            return new Outcome(Status.EXPIRED, null, "", "post_login_body");
        }
        JSONArray courses = SdjtuDirectStudyParser.parsePlanCourses(postResp.body);
        if (courses.length() == 0) {
            return new Outcome(Status.FALLBACK, null, "", "plan_post_empty");
        }
        try {
            JSONObject data = new JSONObject()
                    .put("courses", courses)
                    .put("planChoice", parsed.planChoice)
                    .put("planChoices", parsed.planChoices);
            if (!SdjtuStudyStore.valid(SdjtuAcademicPages.Feature.PLAN, data)) {
                return new Outcome(Status.FALLBACK, null, "", "plan_post_invalid");
            }
            return new Outcome(Status.SUCCESS, data, "", "plan_post_ok courses=" + courses.length());
        } catch (JSONException e) {
            return new Outcome(Status.FALLBACK, null, "", "plan_json_err");
        }
    }

    // ========================== 查空教室 ==========================

    private static Outcome fetchRoomsBlocking(Context ctx, JSONObject request, AtomicBoolean cancelled) {
        String validBase = resolveAcademicBase(ctx);
        if (validBase.isEmpty()) return new Outcome(Status.FALLBACK, null, "", "invalid_base");
        String referer = validBase + "framework/xsMain.jsp";

        List<String> candidates = new ArrayList<>();
        addUnique(candidates, SdjtuStudyRoute.load(ctx, SdjtuAcademicPages.Feature.ROOMS));
        addUnique(candidates, validBase + "kbcx/kbxx_classroom");
        addUnique(candidates, validBase + "kbxx/jsjy_query");

        PageResp formResp = null;
        SdjtuDirectStudyParser.RoomFormPlan plan = null;
        for (int pass = 0; pass < 2 && formResp == null; pass++) {
            if (pass == 1) {
                String discovered = discoverMenuLinks(ctx, validBase, cancelled).roomsUrl;
                if (discovered.isEmpty() || candidates.contains(discovered)) break;
                candidates.clear();
                candidates.add(discovered);
            }
            for (String url : candidates) {
                if (cancelled.get()) return new Outcome(Status.FALLBACK, null, "", "cancelled");
                PageResp r = httpRequest(url, referer, null, cancelled);
                if (r.ipBlocked) return new Outcome(Status.IP_BLOCKED, null, PortalError.IP_BLOCKED_MESSAGE, "http_403");
                if (r.expired) return new Outcome(Status.EXPIRED, null, "", r.reason);
                if (r.body == null) continue;
                if (SdjtuSessionCheck.isLoginBody(r.body)) {
                    return new Outcome(Status.EXPIRED, null, "", "login_body");
                }
                SdjtuDirectStudyParser.RoomFormPlan p = SdjtuDirectStudyParser.parseRoomForm(r.body, r.finalUrl, request);
                if (p.recognized) {
                    formResp = r;
                    plan = p;
                    SdjtuStudyRoute.remember(ctx, SdjtuAcademicPages.Feature.ROOMS, r.finalUrl);
                    break;
                }
            }
        }
        if (formResp == null || plan == null) {
            return new Outcome(Status.FALLBACK, null, "", "room_form_not_found");
        }
        if (plan.needsWebViewCascade) {
            return new Outcome(Status.FALLBACK, null, "", "room_campus_cascade");
        }
        if (!plan.readyToPost) {
            try {
                JSONObject optData = new JSONObject()
                        .put("roomConditions", plan.roomConditions != null ? plan.roomConditions : new JSONObject())
                        .put("fields", plan.fields)
                        .put("choices", new JSONObject())
                        .put("query", new JSONObject());
                return new Outcome(Status.CHOOSE, optData, plan.chooseMessage, "room_options_ok");
            } catch (JSONException e) {
                return new Outcome(Status.FALLBACK, null, "", "room_opt_json_err");
            }
        }

        byte[] payload = SdjtuDirectStudyParser.encodeFormBody(plan.postParams).getBytes(StandardCharsets.UTF_8);
        PageResp postResp = httpRequest(plan.postUrl, formResp.finalUrl, payload, cancelled);
        if (cancelled.get()) return new Outcome(Status.FALLBACK, null, "", "cancelled");
        if (postResp.ipBlocked) return new Outcome(Status.IP_BLOCKED, null, PortalError.IP_BLOCKED_MESSAGE, "post_403");
        if (postResp.expired) return new Outcome(Status.EXPIRED, null, "", postResp.reason);
        if (postResp.body == null) return new Outcome(Status.FALLBACK, null, "", "post_" + postResp.reason);
        if (SdjtuSessionCheck.isLoginBody(postResp.body)) {
            return new Outcome(Status.EXPIRED, null, "", "post_login_body");
        }
        JSONObject result = SdjtuDirectStudyParser.parseRoomResult(postResp.body, plan);
        if (result == null || !SdjtuStudyStore.valid(SdjtuAcademicPages.Feature.ROOMS, result)) {
            return new Outcome(Status.FALLBACK, null, "", "room_parse_fallback");
        }
        int count = result.optJSONArray("rooms") == null ? 0 : result.optJSONArray("rooms").length();
        return new Outcome(Status.SUCCESS, result, "", "rooms_ok count=" + count);
    }

    // ========================== 考试安排（双路并发） ==========================

    private static Outcome fetchExamsBlocking(Context ctx, AtomicBoolean cancelled) {
        String validBase = resolveAcademicBase(ctx);
        if (validBase.isEmpty()) return new Outcome(Status.FALLBACK, null, "", "invalid_base");
        String referer = validBase + "framework/xsMain.jsp";

        String finalUrl = SdjtuStudyRoute.loadExam(ctx, false);
        String earlyUrl = SdjtuStudyRoute.loadExam(ctx, true);
        if (finalUrl.isEmpty() || earlyUrl.isEmpty()) {
            SdjtuDirectStudyParser.MenuLinks links = discoverMenuLinks(ctx, validBase, cancelled);
            if (finalUrl.isEmpty() && !links.examFinalUrl.isEmpty()) finalUrl = links.examFinalUrl;
            if (earlyUrl.isEmpty() && !links.examEarlyUrl.isEmpty()) earlyUrl = links.examEarlyUrl;
        }
        List<String> finalCands = new ArrayList<>();
        addUnique(finalCands, finalUrl);
        addUnique(finalCands, validBase + "xsks/xsksap_list");
        addUnique(finalCands, validBase + "xsks/xsksap_query");
        List<String> earlyCands = new ArrayList<>();
        addUnique(earlyCands, earlyUrl);
        addUnique(earlyCands, validBase + "xsks/stks_list");
        addUnique(earlyCands, validBase + "xsks/stks_query");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ExamBranch> fFinal = pool.submit(() -> fetchExamBranch(ctx, finalCands, referer, false, "", cancelled));
            Future<ExamBranch> fEarly = pool.submit(() -> fetchExamBranch(ctx, earlyCands, referer, true, "", cancelled));
            ExamBranch bFinal = fFinal.get();
            ExamBranch bEarly = fEarly.get();
            if (cancelled.get()) return new Outcome(Status.FALLBACK, null, "", "cancelled");
            if (bFinal.ipBlocked || bEarly.ipBlocked) {
                return new Outcome(Status.IP_BLOCKED, null, PortalError.IP_BLOCKED_MESSAGE, "http_403");
            }
            if (bFinal.expired || bEarly.expired) {
                return new Outcome(Status.EXPIRED, null, "", "exam_expired");
            }
            // 若「提前期末」默认选中的学期与「期末」不一致，按期末的当前学期重拉一次提前期末
            if (bFinal.data != null && bEarly.data != null) {
                String finalTerm = bFinal.data.optString("term");
                String earlyTerm = bEarly.data.optString("term");
                if (!finalTerm.isEmpty() && !finalTerm.equals(earlyTerm)) {
                    bEarly = fetchExamBranch(ctx, earlyCands, referer, true, finalTerm, cancelled);
                    if (cancelled.get()) return new Outcome(Status.FALLBACK, null, "", "cancelled");
                    if (bEarly.ipBlocked) {
                        return new Outcome(Status.IP_BLOCKED, null, PortalError.IP_BLOCKED_MESSAGE, "early_retry_403");
                    }
                    if (bEarly.expired) {
                        return new Outcome(Status.EXPIRED, null, "", "early_retry_expired");
                    }
                }
            }
            if (bFinal.data == null || bEarly.data == null) {
                return new Outcome(Status.FALLBACK, null, "",
                        "exam_branch_fallback(final=" + bFinal.reason + ", early=" + bEarly.reason + ")");
            }
            JSONObject merged = SdjtuExamSchedule.merge(bFinal.data, bEarly.data);
            int total = merged.optJSONArray("exams") == null ? 0 : merged.optJSONArray("exams").length();
            return new Outcome(Status.SUCCESS, merged, "",
                    "exams_ok term=" + merged.optString("term") + " count=" + total);
        } catch (Throwable t) {
            return new Outcome(Status.FALLBACK, null, "", "exam_exc:" + t.getClass().getSimpleName());
        } finally {
            pool.shutdownNow();
        }
    }

    private static final class ExamBranch {
        final JSONObject data;
        final boolean expired;
        final boolean ipBlocked;
        final String reason;

        ExamBranch(JSONObject data, boolean expired, boolean ipBlocked, String reason) {
            this.data = data;
            this.expired = expired;
            this.ipBlocked = ipBlocked;
            this.reason = reason == null ? "" : reason;
        }
    }

    private static ExamBranch fetchExamBranch(Context ctx, List<String> candidates, String referer,
                                              boolean isEarly, String wantedTerm, AtomicBoolean cancelled) {
        PageResp formResp = null;
        SdjtuDirectStudyParser.ExamFormRequest formReq = null;
        for (String url : candidates) {
            if (cancelled.get()) return new ExamBranch(null, false, false, "cancelled");
            PageResp r = httpRequest(url, referer, null, cancelled);
            if (r.ipBlocked) return new ExamBranch(null, false, true, "http_403");
            if (r.expired) return new ExamBranch(null, true, false, r.reason);
            if (r.body == null) continue;
            if (SdjtuSessionCheck.isLoginBody(r.body)) return new ExamBranch(null, true, false, "login_body");
            SdjtuDirectStudyParser.ExamFormRequest req =
                    SdjtuDirectStudyParser.parseExamForm(r.body, r.finalUrl, isEarly, wantedTerm);
            if (req != null) {
                formResp = r;
                formReq = req;
                SdjtuStudyRoute.rememberExam(ctx, isEarly, r.finalUrl);
                break;
            }
        }
        if (formResp == null || formReq == null) {
            return new ExamBranch(null, false, false, "no_form");
        }
        byte[] payload = SdjtuDirectStudyParser.encodeFormBody(formReq.params).getBytes(StandardCharsets.UTF_8);
        PageResp res = httpRequest(formReq.postUrl, formResp.finalUrl, payload, cancelled);
        if (res.ipBlocked) return new ExamBranch(null, false, true, "post_403");
        if (res.expired) return new ExamBranch(null, true, false, res.reason);
        if (res.body == null) return new ExamBranch(null, false, false, "post_" + res.reason);
        if (SdjtuSessionCheck.isLoginBody(res.body)) return new ExamBranch(null, true, false, "post_login");

        JSONArray allExams = new JSONArray();
        Set<String> seenPages = new LinkedHashSet<>();
        String currentUrl = res.finalUrl;
        String currentBody = res.body;
        for (int pg = 0; pg < MAX_EXAM_PAGES; pg++) {
            SdjtuDirectStudyParser.ExamPageResult parsed =
                    SdjtuDirectStudyParser.parseExamResult(currentBody, currentUrl);
            if (!parsed.valid) {
                return new ExamBranch(null, false, false, "unrecognized_table");
            }
            for (int i = 0; i < parsed.exams.length(); i++) {
                allExams.put(parsed.exams.opt(i));
            }
            if (parsed.requiresBrowser) return new ExamBranch(null, false, false, "incomplete_page");
            if (parsed.nextPageUrl.isEmpty()) break;
            if (pg + 1 >= MAX_EXAM_PAGES || parsed.nextPageUrl.equals(currentUrl)
                    || !seenPages.add(parsed.nextPageUrl)) {
                return new ExamBranch(null, false, false, "incomplete_pagination");
            }
            PageResp nextResp = httpRequest(parsed.nextPageUrl, currentUrl, null, cancelled);
            if (nextResp.expired) return new ExamBranch(null, true, false, "next_expired");
            if (nextResp.body == null) return new ExamBranch(null, false, false, "next_err");
            currentUrl = nextResp.finalUrl;
            currentBody = nextResp.body;
        }
        try {
            JSONObject obj = new JSONObject()
                    .put("term", formReq.term)
                    .put("exams", allExams);
            if (!SdjtuExamSchedule.valid(obj)) return new ExamBranch(null, false, false, "invalid_obj");
            return new ExamBranch(obj, false, false, "ok");
        } catch (JSONException e) {
            return new ExamBranch(null, false, false, "json_err");
        }
    }

    // ========================== 菜单发现 & 公共 HTTP ==========================

    private static SdjtuDirectStudyParser.MenuLinks discoverMenuLinks(Context ctx, String validBase,
                                                                      AtomicBoolean cancelled) {
        String homeUrl = validBase + "framework/xsMain.jsp";
        PageResp home = httpRequest(homeUrl, SdjtuPortal.LOGIN, null, cancelled);
        if (home.body == null || home.body.isEmpty()) return new SdjtuDirectStudyParser.MenuLinks();
        SdjtuDirectStudyParser.MenuLinks links = SdjtuDirectStudyParser.extractMenuLinks(home.body, home.finalUrl);
        if (!links.examFinalUrl.isEmpty() && !links.examEarlyUrl.isEmpty()) return links;
        int probed = 0;
        for (String frameUrl : links.frameUrls) {
            if (cancelled.get() || probed >= 3) break;
            probed++;
            PageResp fr = httpRequest(frameUrl, home.finalUrl, null, cancelled);
            if (fr.body == null || fr.body.isEmpty()) continue;
            SdjtuDirectStudyParser.MenuLinks sub = SdjtuDirectStudyParser.extractMenuLinks(fr.body, fr.finalUrl);
            if (links.examFinalUrl.isEmpty()) links.examFinalUrl = sub.examFinalUrl;
            if (links.examEarlyUrl.isEmpty()) links.examEarlyUrl = sub.examEarlyUrl;
            if (links.planUrl.isEmpty()) links.planUrl = sub.planUrl;
            if (links.roomsUrl.isEmpty()) links.roomsUrl = sub.roomsUrl;
        }
        return links;
    }

    private static String resolveAcademicBase(Context ctx) {
        String validBase = SdjtuPortal.academicBase(Prefs.sdjtuAcademicBase(ctx));
        if (validBase.isEmpty()) {
            String home = SdjtuPortal.studentHome("");
            validBase = SdjtuPortal.academicBase(home);
        }
        return validBase;
    }

    private static void addUnique(List<String> list, String url) {
        if (url != null && !url.isEmpty() && SdjtuPortal.isSchoolUrl(url) && !list.contains(url)) {
            list.add(url);
        }
    }

    private static final class PageResp {
        final String body;
        final String finalUrl;
        final boolean expired;
        final boolean ipBlocked;
        final String reason;

        PageResp(String body, String finalUrl, boolean expired, boolean ipBlocked, String reason) {
            this.body = body;
            this.finalUrl = finalUrl == null ? "" : finalUrl;
            this.expired = expired;
            this.ipBlocked = ipBlocked;
            this.reason = reason == null ? "" : reason;
        }
    }

    private static PageResp httpRequest(String startUrl, String referer, byte[] postBody, AtomicBoolean cancelled) {
        if (cancelled.get()) return new PageResp(null, startUrl, false, false, "cancelled");
        if (!SdjtuPortal.isSchoolUrl(startUrl)) return new PageResp(null, startUrl, false, false, "untrusted");
        try {
            Http.Options opts = new Http.Options();
            opts.cancelled = cancelled;
            opts.connectTimeoutMs = CONNECT_TIMEOUT_MS;
            opts.readTimeoutMs = READ_TIMEOUT_MS;
            opts.maxRedirects = MAX_REDIRECTS;
            opts.maxBytes = MAX_BYTES;
            opts.userAgent = Http.MOBILE_UA;
            opts.headers.put("Referer", referer);
            opts.headers.put("Origin", "https://wwebvpn.sdjtu.edu.cn");
            opts.headers.put("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8");
            opts.cookieProvider = u -> CookieManager.getInstance().getCookie(u);
            opts.redirectValidator = next -> SdjtuPortal.isSchoolUrl(next)
                    && !SdjtuSessionCheck.isLoginLocation(next)
                    && next.contains("/jsxsd/");

            Http.Response resp = postBody != null
                    ? Http.postForm(startUrl, postBody, opts)
                    : Http.get(startUrl, opts);
            if (resp.missingCookie) return new PageResp(null, resp.finalUrl, true, false, "no_cookie");
            if (resp.redirectBlocked) return new PageResp(null, resp.finalUrl, true, false, "redirect_login");
            if (resp.tooManyRedirects) return new PageResp(null, resp.finalUrl, true, false, "too_many_redirects");
            if (resp.code == 403) {
                if (PortalError.isIpBlocked(resp.body)) {
                    return new PageResp(null, resp.finalUrl, false, true, "http_403_ip");
                }
                return new PageResp(null, resp.finalUrl, true, false, "http_403_expired");
            }
            if (resp.code == 401) return new PageResp(null, resp.finalUrl, true, false, "http_401");
            if (resp.code != 200) return new PageResp(null, resp.finalUrl, false, false, "http_" + resp.code);
            return new PageResp(resp.body, resp.finalUrl, false, false, "ok");
        } catch (IOException e) {
            return new PageResp(null, startUrl, false, false, "io:" + e.getClass().getSimpleName());
        } catch (Throwable t) {
            return new PageResp(null, startUrl, false, false, t.getClass().getSimpleName());
        }
    }
}
