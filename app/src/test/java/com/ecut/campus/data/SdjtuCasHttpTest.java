package com.ecut.campus.data;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SdjtuCasHttpTest {

    private static final String VALID_CAS_HTML = "<!doctype html><html><body>"
            + "<form id=\"normalLoginForm\" action=\"login\" method=\"POST\">"
            + "<input id=\"nameInput\" name=\"username\" autocomplete=\"username\">"
            + "<input type=\"password\" autocomplete=\"new-password\">"
            + "<input type=\"hidden\" name=\"type\" value=\"UsernamePassword\">"
            + "<input type=\"hidden\" name=\"_eventId\" value=\"submit\">"
            + "<input type=\"hidden\" name=\"execution\" value=\"e1s1_demo_token&amp;v=1\">"
            + "<input type=\"hidden\" name=\"captcha_code\" value=\"\">"
            + "<button id=\"submitBtn\">登录</button>"
            + "</form></body></html>";

    @Test
    public void parsesStandardCasFormAndBuildsEncodedPostBody() {
        SdjtuCasHttp.FormInfo info = SdjtuCasHttp.parseLoginForm(VALID_CAS_HTML);
        assertTrue(info.hasNormalForm);
        assertFalse(info.hasChallenge);
        assertFalse(info.hasEncryptHint);
        assertTrue(info.isDirectlySubmittable());
        assertEquals("e1s1_demo_token&v=1", info.hiddenFields.get("execution"));

        String body = SdjtuCasHttp.buildPostBody(info, "2024000000", "p@ss+word&1");
        assertTrue(body.contains("username=2024000000"));
        assertTrue(body.contains("password=p%40ss%2Bword%261"));
        assertTrue(body.contains("type=UsernamePassword"));
        assertTrue(body.contains("_eventId=submit"));
        assertTrue(body.contains("execution=e1s1_demo_token%26v%3D1"));
        assertTrue(body.contains("captcha_code="));

        // 脱敏诊断摘要不含任何 token 或凭据值
        String diag = info.diagSummary(VALID_CAS_HTML.length());
        assertFalse(diag.contains("e1s1_demo_token"));
        assertTrue(diag.contains("form=true"));
        assertTrue(diag.contains("exec=true"));
    }

    @Test
    public void rejectsClientRenderedSpaShellChallengeAndEncryptedLogin() {
        String spaShell = "<html><body><app-root ng-version=\"12.0.0\"></app-root><script src=\"main.js\"></script></body></html>";
        SdjtuCasHttp.FormInfo spa = SdjtuCasHttp.parseLoginForm(spaShell);
        assertFalse(spa.hasNormalForm);
        assertTrue(spa.hasAppRoot);
        assertFalse(spa.isDirectlySubmittable());

        String withCaptchaImg = VALID_CAS_HTML.replace("</form>", "<img src=\"/cas/captcha.jpg\"></form>");
        assertFalse(SdjtuCasHttp.parseLoginForm(withCaptchaImg).isDirectlySubmittable());

        String withVisibleCaptchaInput = VALID_CAS_HTML.replace(
                "type=\"hidden\" name=\"captcha_code\"", "type=\"text\" name=\"captcha_code\"");
        assertFalse(SdjtuCasHttp.parseLoginForm(withVisibleCaptchaInput).isDirectlySubmittable());

        String withEncrypt = VALID_CAS_HTML + "<script>var x = encryptPassword(pwd);</script>";
        SdjtuCasHttp.FormInfo enc = SdjtuCasHttp.parseLoginForm(withEncrypt);
        assertTrue(enc.hasEncryptHint);
        assertFalse(enc.isDirectlySubmittable());
    }

    @Test
    public void classifiesPostFailuresSafely() {
        assertEquals(SdjtuCasHttp.PostFailure.LOCKED,
                SdjtuCasHttp.classifyPostFailure("<div>账号已锁定，请15分钟后再试</div>"));
        assertEquals(SdjtuCasHttp.PostFailure.CAPTCHA,
                SdjtuCasHttp.classifyPostFailure("<div>请输入验证码</div>"));
        assertEquals(SdjtuCasHttp.PostFailure.WRONG_CREDENTIALS,
                SdjtuCasHttp.classifyPostFailure("<p role=\"alert\">用户名或密码错误</p>"));
        assertEquals(SdjtuCasHttp.PostFailure.UNKNOWN,
                SdjtuCasHttp.classifyPostFailure("<html><body>ok</body></html>"));
    }

    @Test
    public void cookieJarScopesDomainPathSecureAndPreservesReceivedHeaders() {
        SdjtuCasHttp.CookieJar jar = new SdjtuCasHttp.CookieJar();
        jar.seed("https://wwebvpn.sdjtu.edu.cn/", "wengine_vpn_ticket=old1");
        jar.addSetCookie("https://wwebvpn.sdjtu.edu.cn/login",
                "wengine_vpn_ticket=fresh2; Path=/; Secure; HttpOnly");
        jar.addSetCookie("https://wwebvpn.sdjtu.edu.cn/https/abc/jsxsd/framework/xsMain.jsp",
                "JSESSIONID=demo123; Path=/https/abc/jsxsd");

        String vpnHeader = jar.headerFor("https://wwebvpn.sdjtu.edu.cn/portal/");
        assertTrue(vpnHeader.contains("wengine_vpn_ticket=fresh2"));
        assertFalse(vpnHeader.contains("JSESSIONID="));

        String acadHeader = jar.headerFor("https://wwebvpn.sdjtu.edu.cn/https/abc/jsxsd/kscj/cjcx_list");
        assertTrue(acadHeader.contains("wengine_vpn_ticket=fresh2"));
        assertTrue(acadHeader.contains("JSESSIONID=demo123"));

        // Secure cookie 不发往明文 HTTP
        assertFalse(jar.headerFor("http://wwebvpn.sdjtu.edu.cn/").contains("wengine_vpn_ticket"));
        // 非同域名不发送
        assertEquals("", jar.headerFor("https://other.example.com/"));
        assertEquals(2, jar.receivedCookies().size());
        assertEquals("https://wwebvpn.sdjtu.edu.cn/https/abc/jsxsd/framework/",
                jar.receivedCookies().get(1).originUrl);
    }

    @Test
    public void perPathSeedingSeparatesSubsystemCookiesAndExtractsHtmlRedirects() {
        SdjtuCasHttp.CookieJar jar = new SdjtuCasHttp.CookieJar();
        jar.seed("https://wwebvpn.sdjtu.edu.cn/", "wengine_vpn_ticket=vpn1");
        jar.seed("https://wwebvpn.sdjtu.edu.cn/https/cas/cas/login", "TGC=tgc_demo; JSESSIONID=cas_sid");
        jar.seed("https://wwebvpn.sdjtu.edu.cn/https/jw/jsxsd/framework/xsMain.jsp", "JSESSIONID=jw_sid");

        String casHeader = jar.headerFor("https://wwebvpn.sdjtu.edu.cn/https/cas/cas/login?service=x");
        assertTrue(casHeader.contains("wengine_vpn_ticket=vpn1"));
        assertTrue(casHeader.contains("TGC=tgc_demo"));
        assertTrue(casHeader.contains("JSESSIONID=cas_sid"));
        assertFalse(casHeader.contains("JSESSIONID=jw_sid"));

        String jwHeader = jar.headerFor("https://wwebvpn.sdjtu.edu.cn/https/jw/jsxsd/framework/xsMain.jsp");
        assertTrue(jwHeader.contains("JSESSIONID=jw_sid"));
        assertFalse(jwHeader.contains("TGC=tgc_demo"));

        assertEquals("/https/jw/jsxsd/framework/xsMain.jsp?a=1&b=2",
                SdjtuCasHttp.extractHtmlRedirect("<meta http-equiv=\"refresh\" content=\"0;url=/https/jw/jsxsd/framework/xsMain.jsp?a=1&amp;b=2\">"));
        assertEquals("https://wwebvpn.sdjtu.edu.cn/https/jw/jsxsd/framework/xsMain.jsp",
                SdjtuCasHttp.extractHtmlRedirect("<script>window.location.href='https://wwebvpn.sdjtu.edu.cn/https/jw/jsxsd/framework/xsMain.jsp';</script>"));
        assertEquals("", SdjtuCasHttp.extractHtmlRedirect("<script>location.href='javascript:void(0)';</script>"));
    }
}
