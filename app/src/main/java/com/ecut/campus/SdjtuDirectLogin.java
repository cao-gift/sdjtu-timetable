package com.ecut.campus;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.webkit.CookieManager;

import com.ecut.campus.data.PortalError;
import com.ecut.campus.data.SdjtuCasHttp;
import com.ecut.campus.data.SdjtuPortal;
import com.ecut.campus.data.SdjtuSessionCheck;
import com.ecut.campus.data.SyncTiming;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * 纯 HTTP 试探通道：尝试直接完成交院 WebVPN + CAS 登录 + 强智 SSO，
 * 成功后将响应头下发的全部 Set-Cookie 同步回 WebView CookieManager，跳过沉重的 Angular 前端渲染。
 *
 * 安全与防锁号约束：
 * 1. 每一跳严格校验 SdjtuPortal.isSchoolUrl，凭据仅发送到 SdjtuLoginForm.isLoginPage 校验通过的地址。
 * 2. 若页面为客户端 SPA 空壳（无 SSR 表单）、缺少 execution、命中验证码/指纹页或存在前端加密痕迹，
 *    在不发送密码的前提下直接回退隐藏 WebView，并记录完全脱敏的诊断原因。
 * 3. 若发送 POST 后未发生 302 签发 ticket（例如后端要求前端加密），记录本次凭据世代冷却，
 *    避免后续重复尝试消耗密码错误次数；若明确提示账号锁定则立即暂停自动登录。
 */
final class SdjtuDirectLogin {

    enum Status {
        SUCCESS,
        MANUAL,
        IP_BLOCKED,
        FALLBACK
    }

    static final class Outcome {
        final Status status;
        final String academicBase;
        final String message;
        final String detail;

        Outcome(Status status, String academicBase, String message, String detail) {
            this.status = status;
            this.academicBase = academicBase == null ? "" : academicBase;
            this.message = message == null ? "" : message;
            this.detail = detail == null ? "" : detail;
        }
    }

    private static final String PREFS_NAME = "sdjtu_direct_login_state";
    private static final String KEY_COOLDOWN_GEN = "cooldown_gen";
    private static final String KEY_COOLDOWN_UNTIL = "cooldown_until";
    private static final long POST_FAIL_COOLDOWN_MS = 24L * 60L * 60L * 1000L;

    private static final int CONNECT_TIMEOUT_MS = 6_000;
    private static final int READ_TIMEOUT_MS = 8_000;
    private static final int MAX_HOPS = 8;
    private static final int MAX_BYTES = 512 * 1024;

    private SdjtuDirectLogin() {}

    static boolean shouldSkipForCooldown(Context ctx) {
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        long gen = SdjtuCredentials.generation(ctx);
        long cooledGen = sp.getLong(KEY_COOLDOWN_GEN, -1L);
        long until = sp.getLong(KEY_COOLDOWN_UNTIL, 0L);
        return cooledGen == gen && System.currentTimeMillis() < until;
    }

    private static void markPostCooldown(Context ctx) {
        long gen = SdjtuCredentials.generation(ctx);
        ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_COOLDOWN_GEN, gen)
                .putLong(KEY_COOLDOWN_UNTIL, System.currentTimeMillis() + POST_FAIL_COOLDOWN_MS)
                .apply();
    }

    static void clearCooldown(Context ctx) {
        ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().clear().apply();
    }

    static void loginAsync(Context ctx, SyncTiming timing, AtomicBoolean cancelled, Consumer<Outcome> onResult) {
        Context app = ctx.getApplicationContext();
        Bg.run(() -> {
            Outcome out;
            try {
                out = loginBlocking(app, timing, cancelled);
            } catch (Throwable t) {
                out = new Outcome(Status.FALLBACK, "", "", "exc:" + t.getClass().getSimpleName());
            }
            if (cancelled.get()) return;
            Outcome finalOut = out;
            Bg.main(() -> {
                if (!cancelled.get()) onResult.accept(finalOut);
            });
        });
    }

    private static Outcome loginBlocking(Context ctx, SyncTiming timing, AtomicBoolean cancelled) {
        if (!SdjtuAutoLogin.canAttempt(ctx)) {
            return new Outcome(Status.FALLBACK, "", "", "cannot_attempt");
        }
        if (shouldSkipForCooldown(ctx)) {
            return new Outcome(Status.FALLBACK, "", "", "cooldown_skip");
        }
        SdjtuCredentials.Account account = SdjtuCredentials.load(ctx);
        if (account == null) {
            return new Outcome(Status.FALLBACK, "", "", "no_creds");
        }
        if (cancelled.get()) return new Outcome(Status.FALLBACK, "", "", "cancelled");

        SdjtuCasHttp.CookieJar jar = new SdjtuCasHttp.CookieJar();
        seedFromCookieManager(ctx, jar);

        // 1. 打开统一门户，跟随 302 到达 CAS 登录页（或若 WebVPN Cookie 仍有效则直达主页）
        ChainResult entry = follow("GET", SdjtuPortal.LOGIN, null, SdjtuPortal.LOGIN, jar, false, cancelled);
        if (cancelled.get()) return new Outcome(Status.FALLBACK, "", "", "cancelled");
        if (entry.ipBlocked) {
            return new Outcome(Status.IP_BLOCKED, "", PortalError.IP_BLOCKED_MESSAGE, "entry_http_403");
        }
        if (entry.fingerprintHit) {
            return new Outcome(Status.FALLBACK, "", "", "entry_fingerprint_gate");
        }
        if (entry.code != 200) {
            return new Outcome(Status.FALLBACK, "", "", "entry_" + entry.reason);
        }

        boolean reusedWebVpn = false;
        // 若未跳登录页、直接处于 WebVPN 主页，说明 WebVPN 会话仍存活，跳过 CAS 直接验教务或走 SSO
        if (!SdjtuPortal.isDashboard(entry.finalUrl)) {
            if (!SdjtuLoginForm.isLoginPage(entry.finalUrl)) {
                return new Outcome(Status.FALLBACK, "", "", "unexpected_entry(" + urlKind(entry.finalUrl) + ")");
            }
            if (timing != null) timing.mark("cas", SystemClock.elapsedRealtime());

            SdjtuCasHttp.FormInfo form = SdjtuCasHttp.parseLoginForm(entry.body);
            if (!form.isDirectlySubmittable()) {
                return new Outcome(Status.FALLBACK, "", "",
                        "form_not_direct(" + form.diagSummary(entry.body.length()) + ")");
            }

            // 2. 再次校验目标地址在白名单内，提交 CAS 表单
            String casUrl = entry.finalUrl;
            if (!SdjtuLoginForm.isLoginPage(casUrl)) {
                return new Outcome(Status.FALLBACK, "", "", "cas_url_unverified");
            }
            byte[] postBytes = SdjtuCasHttp.buildPostBody(form, account.username, account.password)
                    .getBytes(StandardCharsets.UTF_8);
            if (timing != null) timing.mark("submit", SystemClock.elapsedRealtime());

            ChainResult auth = follow("POST", casUrl, postBytes, casUrl, jar, false, cancelled);
            if (cancelled.get()) return new Outcome(Status.FALLBACK, "", "", "cancelled");
            if (auth.ipBlocked) {
                return new Outcome(Status.IP_BLOCKED, "", PortalError.IP_BLOCKED_MESSAGE, "post_http_403");
            }
            if (auth.fingerprintHit) {
                flushCookiesToWebView(jar);
                return new Outcome(Status.FALLBACK, "", "", "post_fingerprint_gate");
            }
            if (auth.code != 200) {
                return new Outcome(Status.FALLBACK, "", "", "post_" + auth.reason);
            }
            if (SdjtuLoginForm.isLoginPage(auth.finalUrl) || SdjtuSessionCheck.isLoginBody(auth.body)) {
                SdjtuCasHttp.PostFailure failure = SdjtuCasHttp.classifyPostFailure(auth.body);
                SdjtuCasHttp.FormInfo respForm = SdjtuCasHttp.parseLoginForm(auth.body);
                String diag = "post_stayed(" + failure + ", " + respForm.diagSummary(auth.body.length()) + ")";
                if (failure == SdjtuCasHttp.PostFailure.LOCKED) {
                    new SdjtuAutoLogin(ctx).pause();
                    return new Outcome(Status.MANUAL, "", SdjtuAutoLogin.LOCKED_MESSAGE, diag);
                }
                if (failure == SdjtuCasHttp.PostFailure.WRONG_CREDENTIALS) {
                    new SdjtuAutoLogin(ctx).pause();
                    return new Outcome(Status.MANUAL, "", SdjtuAutoLogin.WRONG_CREDENTIALS_MESSAGE, diag);
                }
                markPostCooldown(ctx);
                return new Outcome(Status.FALLBACK, "", "", diag);
            }
            if (timing != null) timing.mark("dash", SystemClock.elapsedRealtime());
        } else {
            reusedWebVpn = true;
            if (timing != null) timing.mark("dash", SystemClock.elapsedRealtime());
        }

        // 若 WebVPN 会话仍存活，先轻量确认已知教务主页是否也仍有效，命中则省去 SSO 跳转链
        if (reusedWebVpn) {
            String studentHome = SdjtuPortal.studentHome(Prefs.sdjtuAcademicBase(ctx));
            if (SdjtuPortal.isSchoolUrl(studentHome)) {
                ChainResult homeCheck = follow("GET", studentHome, null, SdjtuPortal.LOGIN, jar, false, cancelled);
                if (cancelled.get()) return new Outcome(Status.FALLBACK, "", "", "cancelled");
                String homeBase = SdjtuPortal.academicBase(homeCheck.finalUrl);
                if (!homeBase.isEmpty()
                        && SdjtuSessionCheck.classifyStudentHome(homeCheck.code, null, homeCheck.body)
                        == SdjtuSessionCheck.State.ACTIVE) {
                    return finishDirectSuccess(ctx, jar, homeBase, timing, "direct_reuse_ok");
                }
            }
        }

        // 3. 携带 WebVPN 与 CAS TGC 会话访问教务 SSO（支持 302 与轻量 HTML/JS 跳转），建立强智 JSESSIONID
        ChainResult sso = follow("GET", SdjtuPortal.ACADEMIC_SSO, null, SdjtuPortal.LOGIN, jar, true, cancelled);
        if (cancelled.get()) return new Outcome(Status.FALLBACK, "", "", "cancelled");
        if (sso.ipBlocked) {
            return new Outcome(Status.IP_BLOCKED, "", PortalError.IP_BLOCKED_MESSAGE, "sso_http_403");
        }
        if (sso.fingerprintHit) {
            flushCookiesToWebView(jar);
            return new Outcome(Status.FALLBACK, "", "", "sso_fingerprint_gate");
        }
        String academicBase = SdjtuPortal.academicBase(sso.finalUrl);
        SdjtuSessionCheck.State state = SdjtuSessionCheck.classifyStudentHome(sso.code, null, sso.body);
        if (academicBase.isEmpty() || state != SdjtuSessionCheck.State.ACTIVE) {
            flushCookiesToWebView(jar);
            return new Outcome(Status.FALLBACK, "", "",
                    "sso_incomplete(code=" + sso.code + ", url=" + urlKind(sso.finalUrl)
                            + ", base=" + !academicBase.isEmpty() + ", state=" + state + ")");
        }

        return finishDirectSuccess(ctx, jar, academicBase, timing, "direct_login_ok");
    }

    private static Outcome finishDirectSuccess(Context ctx, SdjtuCasHttp.CookieJar jar,
                                               String academicBase, SyncTiming timing, String tag) {
        flushCookiesToWebView(jar);
        if (!academicBase.equals(Prefs.sdjtuAcademicBase(ctx))) {
            Prefs.setSdjtuAcademicBase(ctx, academicBase);
        }
        Prefs.setPortalSession(ctx, true);
        Prefs.setSessionExpired(ctx, false);
        SdjtuAutoLogin.clearPause(ctx);
        clearCooldown(ctx);
        if (timing != null) timing.mark("acad", SystemClock.elapsedRealtime());
        return new Outcome(Status.SUCCESS, academicBase, "",
                tag + " cookies=" + jar.receivedCookies().size());
    }

    private static void seedFromCookieManager(Context ctx, SdjtuCasHttp.CookieJar jar) {
        seedUrlFromCookieManager(SdjtuPortal.LOGIN, jar);
        String home = SdjtuPortal.studentHome(Prefs.sdjtuAcademicBase(ctx));
        if (SdjtuPortal.isSchoolUrl(home)) {
            seedUrlFromCookieManager(home, jar);
        }
    }

    private static void seedUrlFromCookieManager(String url, SdjtuCasHttp.CookieJar jar) {
        if (url == null || url.isEmpty()) return;
        try {
            String existing = CookieManager.getInstance().getCookie(url);
            if (existing != null && !existing.isEmpty()) {
                jar.seed(url, existing);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void flushCookiesToWebView(SdjtuCasHttp.CookieJar jar) {
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.setAcceptCookie(true);
            for (SdjtuCasHttp.CookieJar.Entry e : jar.receivedCookies()) {
                if (e.rawSetCookie != null && !e.rawSetCookie.isEmpty()) {
                    cm.setCookie(e.originUrl, e.rawSetCookie);
                }
            }
            cm.flush();
        } catch (Throwable ignored) {
        }
    }

    private static String urlKind(String url) {
        if (url == null || url.isEmpty()) return "empty";
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.contains("fingerprint")) return "fingerprint";
        if (lower.contains("/cas/login")) return "cas_other";
        if (lower.contains("/login")) return "webvpn_login";
        if (lower.contains("/jsxsd/")) return "jsxsd";
        if (SdjtuPortal.isDashboard(url)) return "dashboard";
        return "other";
    }

    private static boolean isFingerprintUrl(String url) {
        return url != null && url.toLowerCase(Locale.ROOT).contains("fingerprint");
    }

    private static final class ChainResult {
        final int code;
        final String finalUrl;
        final String body;
        final boolean fingerprintHit;
        final boolean ipBlocked;
        final String reason;

        ChainResult(int code, String finalUrl, String body, boolean fingerprintHit, boolean ipBlocked, String reason) {
            this.code = code;
            this.finalUrl = finalUrl == null ? "" : finalUrl;
            this.body = body == null ? "" : body;
            this.fingerprintHit = fingerprintHit;
            this.ipBlocked = ipBlocked;
            this.reason = reason == null ? "" : reason;
        }
    }

    private static ChainResult follow(String initialMethod, String startUrl, byte[] postBody,
                                      String referer, SdjtuCasHttp.CookieJar jar,
                                      boolean allowHtmlRedirect, AtomicBoolean cancelled) {
        String currentUrl = startUrl;
        String method = initialMethod;
        byte[] payload = postBody;
        String currentReferer = referer;

        for (int hop = 0; hop <= MAX_HOPS; hop++) {
            if (cancelled.get()) return new ChainResult(-1, currentUrl, "", false, false, "cancelled");
            if (!SdjtuPortal.isSchoolUrl(currentUrl)) {
                return new ChainResult(-1, currentUrl, "", false, false, "untrusted_url");
            }
            if (isFingerprintUrl(currentUrl)) {
                return new ChainResult(-1, currentUrl, "", true, false, "fingerprint");
            }
            // 按当前跳的精确路径补齐 WebView 既有 Cookie（如 /https/.../cas/ 下的 TGC）
            seedUrlFromCookieManager(currentUrl, jar);
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(currentUrl).openConnection();
                conn.setRequestMethod(method);
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                conn.setRequestProperty("User-Agent", Http.MOBILE_UA);
                conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
                conn.setRequestProperty("Accept-Encoding", "gzip");
                conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
                if (currentReferer != null && !currentReferer.isEmpty()) {
                    conn.setRequestProperty("Referer", currentReferer);
                }
                if ("POST".equals(method)) {
                    conn.setRequestProperty("Origin", "https://wwebvpn.sdjtu.edu.cn");
                }
                String cookieHeader = jar.headerFor(currentUrl);
                if (!cookieHeader.isEmpty()) {
                    conn.setRequestProperty("Cookie", cookieHeader);
                }
                if ("POST".equals(method) && payload != null) {
                    conn.setDoOutput(true);
                    conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                    conn.setFixedLengthStreamingMode(payload.length);
                    try (OutputStream os = conn.getOutputStream()) {
                        os.write(payload);
                    }
                }
                int code = conn.getResponseCode();
                captureSetCookies(currentUrl, conn.getHeaderFields(), jar);

                if (code == 403) {
                    String errBody = "";
                    try {
                        errBody = Http.readBody(conn, 4096);
                    } catch (IOException ignored) {
                    }
                    boolean ipBlocked = PortalError.isIpBlocked(errBody);
                    return new ChainResult(code, currentUrl, errBody, false, ipBlocked,
                            ipBlocked ? "http_403_ip" : "http_403");
                }
                if (code >= 300 && code < 400) {
                    String loc = conn.getHeaderField("Location");
                    String next = Http.resolveUrl(currentUrl, loc);
                    if (next == null || !SdjtuPortal.isSchoolUrl(next)) {
                        return new ChainResult(code, currentUrl, "", false, false, "redirect_blocked");
                    }
                    if (isFingerprintUrl(next)) {
                        return new ChainResult(code, next, "", true, false, "redirect_fingerprint");
                    }
                    currentReferer = currentUrl;
                    currentUrl = next;
                    if (code != 307 && code != 308) {
                        method = "GET";
                        payload = null;
                    }
                    continue;
                }
                String body = (code >= 200 && code < 300) ? Http.readBody(conn, MAX_BYTES) : "";
                if (code == 200 && body.length() < 4000
                        && body.toLowerCase(Locale.ROOT).contains("fingerprint")
                        && !SdjtuLoginForm.isLoginPage(currentUrl)) {
                    return new ChainResult(code, currentUrl, body, true, false, "body_fingerprint");
                }
                if (allowHtmlRedirect && code == 200 && !SdjtuLoginForm.isLoginPage(currentUrl)
                        && SdjtuPortal.academicBase(currentUrl).isEmpty()) {
                    String rawTarget = SdjtuCasHttp.extractHtmlRedirect(body);
                    String next = Http.resolveUrl(currentUrl, rawTarget);
                    if (next != null && !next.equals(currentUrl) && SdjtuPortal.isSchoolUrl(next)) {
                        if (isFingerprintUrl(next)) {
                            return new ChainResult(code, next, "", true, false, "html_fingerprint");
                        }
                        currentReferer = currentUrl;
                        currentUrl = next;
                        method = "GET";
                        payload = null;
                        continue;
                    }
                }
                return new ChainResult(code, currentUrl, body, false, false, code == 200 ? "ok" : "http_" + code);
            } catch (IOException e) {
                return new ChainResult(-1, currentUrl, "", false, false, "io:" + e.getClass().getSimpleName());
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return new ChainResult(-1, currentUrl, "", false, false, "too_many_hops");
    }

    private static void captureSetCookies(String url, Map<String, List<String>> headers, SdjtuCasHttp.CookieJar jar) {
        if (headers == null) return;
        for (Map.Entry<String, List<String>> e : headers.entrySet()) {
            if (e.getKey() == null || !"set-cookie".equalsIgnoreCase(e.getKey())) continue;
            List<String> values = e.getValue();
            if (values == null) continue;
            for (String v : values) {
                jar.addSetCookie(url, v);
            }
        }
    }
}
