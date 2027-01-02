package com.ecut.campus;

import android.content.Context;
import android.webkit.CookieManager;

import com.ecut.campus.data.QiangzhiSource;
import com.ecut.campus.data.SdjtuPortal;
import com.ecut.campus.data.SdjtuSessionCheck;
import com.ecut.campus.data.SemesterArchive;
import com.ecut.campus.data.SemesterMetaPolicy;
import com.ecut.campus.data.TermStartProbe;
import com.ecut.campus.data.Timetable;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * 复用 WebView Cookie 直接通过 HTTP 拉取强智课表，
 * 会话仍有效时完全省去隐藏 WebView 冷启动、框架页加载与渲染耗时；
 * 遇到过期或结构不匹配时返回 EXPIRED / FALLBACK，由调用方无缝回退隐藏 WebView。
 */
final class SdjtuDirectTimetable {

    enum Status {
        SUCCESS,
        EXPIRED,
        IP_BLOCKED,
        FALLBACK
    }

    static final class Outcome {
        final Status status;
        final QiangzhiSource.Result result;
        final String probedMonday;
        final String detail;

        Outcome(Status status, QiangzhiSource.Result result, String probedMonday, String detail) {
            this.status = status;
            this.result = result;
            this.probedMonday = probedMonday == null ? "" : probedMonday;
            this.detail = detail == null ? "" : detail;
        }
    }

    private static final int CONNECT_TIMEOUT_MS = 8_000;
    private static final int READ_TIMEOUT_MS = 12_000;
    private static final int MAX_REDIRECTS = 3;
    private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;

    private SdjtuDirectTimetable() {}

    static void fetchAsync(Context ctx, String academicBase, String targetXnm, String targetXqm,
                           boolean needStartProbe, AtomicBoolean cancelled, Consumer<Outcome> onResult) {
        Context app = ctx.getApplicationContext();
        Bg.network(() -> {
            Outcome out;
            try {
                out = fetchBlocking(app, academicBase, targetXnm, targetXqm, needStartProbe, cancelled);
            } catch (Throwable t) {
                out = new Outcome(Status.FALLBACK, null, "", t.getClass().getSimpleName());
            }
            if (cancelled.get()) return;
            Outcome finalOut = out;
            Bg.main(() -> {
                if (!cancelled.get()) onResult.accept(finalOut);
            });
        });
    }

    private static Outcome fetchBlocking(Context ctx, String academicBase, String targetXnm, String targetXqm,
                                         boolean needStartProbe, AtomicBoolean cancelled) {
        String validBase = SdjtuPortal.academicBase(academicBase);
        if (validBase.isEmpty()) {
            String home = SdjtuPortal.studentHome(Prefs.sdjtuAcademicBase(ctx));
            validBase = SdjtuPortal.academicBase(SdjtuPortal.isSchoolUrl(home) ? home : SdjtuPortal.STUDENT_HOME);
        }
        String baseUrl = validBase + QiangzhiSource.TIMETABLE_PATH;
        if (!SdjtuPortal.isSchoolUrl(baseUrl)) {
            return new Outcome(Status.FALLBACK, null, "", "invalid_base");
        }
        String referer = validBase + "framework/xsMain.jsp";
        String wantTerm = QiangzhiSource.termId(targetXnm, targetXqm);

        PageResponse resp;
        if (!wantTerm.isEmpty()) {
            String payload = "xnxq01id=" + urlEncode(wantTerm);
            resp = request(baseUrl, referer, payload.getBytes(StandardCharsets.UTF_8), cancelled);
            if (!cancelled.get() && !resp.ipBlocked && !resp.expired && (resp.body == null || !hasTable(resp.body))) {
                String getUrl = baseUrl + "?xnxq01id=" + urlEncode(wantTerm);
                resp = request(getUrl, referer, null, cancelled);
            }
        } else {
            resp = request(baseUrl + "?Ves632DSdyV=NEW_XSD_PYGL", referer, null, cancelled);
            if (!cancelled.get() && !resp.ipBlocked && !resp.expired && (resp.body == null || !hasTable(resp.body))) {
                resp = request(baseUrl, referer, null, cancelled);
            }
        }

        if (cancelled.get()) return new Outcome(Status.FALLBACK, null, "", "cancelled");
        if (resp.ipBlocked) return new Outcome(Status.IP_BLOCKED, null, "", resp.reason);
        if (resp.expired) return new Outcome(Status.EXPIRED, null, "", resp.reason);
        if (resp.body == null) return new Outcome(Status.FALLBACK, null, "", resp.reason);

        if (!hasTable(resp.body)) {
            if (SdjtuSessionCheck.isLoginBody(resp.body)) {
                return new Outcome(Status.EXPIRED, null, "", "login_body");
            }
            return new Outcome(Status.FALLBACK, null, "", "no_table");
        }

        QiangzhiSource.Result parsed = QiangzhiSource.parseHtml(resp.body);
        if (!parsed.ok()) {
            return new Outcome(Status.FALLBACK, null, "", "parse_empty");
        }

        String probedMonday = "";
        if (needStartProbe && !cancelled.get()) {
            boolean filled = SemesterMetaPolicy.fillSdjtuStartDate(parsed.timetable);
            String semId = parsed.timetable.semester.id;
            boolean localHasStart = false;
            if (!filled && semId != null && !semId.isEmpty()) {
                Timetable local = SemesterArchive.loadSemester(ctx, semId);
                localHasStart = local != null && local.semester != null
                        && semId.equals(local.semester.id)
                        && local.semester.startDate != null && !local.semester.startDate.isEmpty();
            }
            if (!filled && !localHasStart) {
                probedMonday = probeStartDate(validBase, referer, semId, cancelled);
            }
        }
        return new Outcome(Status.SUCCESS, parsed, probedMonday,
                "direct_ok courses=" + parsed.courseCount + " sem=" + parsed.timetable.semester.id);
    }

    private static boolean hasTable(String body) {
        return body != null && (body.contains("kbtable") || body.contains("kbcontent"));
    }

    private static String probeStartDate(String validBase, String referer, String termId, AtomicBoolean cancelled) {
        try {
            String term = termId != null && termId.matches("\\d{4}-\\d{4}-\\d") ? termId : "";
            String url = validBase + "jxzl/jxzl_query" + (term.isEmpty() ? "" : "?xnxq01id=" + term);
            PageResponse resp = request(url, referer, null, cancelled);
            if (resp.body == null || resp.body.isEmpty()) return "";
            return TermStartProbe.fromQiangzhiCalendar(resp.body, WeekMath.todayDateLabel());
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String urlEncode(String v) {
        try {
            return URLEncoder.encode(v, "UTF-8");
        } catch (Exception e) {
            return v;
        }
    }

    private static final class PageResponse {
        final String body;
        final boolean expired;
        final boolean ipBlocked;
        final String reason;

        PageResponse(String body, boolean expired, String reason) {
            this(body, expired, false, reason);
        }

        PageResponse(String body, boolean expired, boolean ipBlocked, String reason) {
            this.body = body;
            this.expired = expired;
            this.ipBlocked = ipBlocked;
            this.reason = reason;
        }
    }

    private static PageResponse request(String startUrl, String referer, byte[] postBody, AtomicBoolean cancelled) {
        if (cancelled.get()) return new PageResponse(null, false, "cancelled");
        try {
            Http.Options opts = new Http.Options();
            opts.cancelled = cancelled;
            opts.connectTimeoutMs = CONNECT_TIMEOUT_MS;
            opts.readTimeoutMs = READ_TIMEOUT_MS;
            opts.maxRedirects = MAX_REDIRECTS;
            opts.maxBytes = MAX_RESPONSE_BYTES;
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
            if (resp.missingCookie) return new PageResponse(null, true, "no_cookie");
            if (resp.redirectBlocked) return new PageResponse(null, true, "redirect_login");
            if (resp.tooManyRedirects) return new PageResponse(null, true, "too_many_redirects");
            if (resp.code == 403 && com.ecut.campus.data.PortalError.isIpBlocked(resp.body)) {
                return new PageResponse(null, false, true, "http_403_ip_blocked");
            }
            if (resp.code == 401 || resp.code == 403) {
                return new PageResponse(null, true, "http_" + resp.code);
            }
            if (resp.code != 200) {
                return new PageResponse(null, false, "http_" + resp.code);
            }
            return new PageResponse(resp.body, false, "ok");
        } catch (IOException e) {
            return new PageResponse(null, false, "io:" + e.getClass().getSimpleName());
        } catch (Throwable t) {
            return new PageResponse(null, false, t.getClass().getSimpleName());
        }
    }
}
