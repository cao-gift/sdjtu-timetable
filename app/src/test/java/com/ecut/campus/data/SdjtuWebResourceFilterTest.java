package com.ecut.campus.data;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SdjtuWebResourceFilterTest {

    @Test
    public void blocksDecorativeImagesFontsAndMediaInHiddenSync() {
        String[] blocked = {
                "https://wwebvpn.sdjtu.edu.cn/static/bg-campus.jpg",
                "https://wwebvpn.sdjtu.edu.cn/img/logo.PNG?v=2",
                "https://wwebvpn.sdjtu.edu.cn/favicon.ico",
                "https://wwebvpn.sdjtu.edu.cn/assets/icon.svg",
                "https://wwebvpn.sdjtu.edu.cn/assets/hero.webp",
                "https://wwebvpn.sdjtu.edu.cn/fonts/iconfont.woff2?t=123",
                "https://wwebvpn.sdjtu.edu.cn/fonts/element-icons.ttf",
                "https://wwebvpn.sdjtu.edu.cn/media/intro.mp4",
                "https://wwebvpn.sdjtu.edu.cn/static/banner.png;jsessionid=demo"
        };
        for (String url : blocked) {
            assertTrue("expected blocked: " + url,
                    SdjtuWebResourceFilter.shouldBlockInHiddenSync(url, false));
        }
    }

    @Test
    public void preservesMainFrameScriptsStylesAndSecurityChallenges() {
        String[] allowed = {
                null,
                "",
                "data:image/png;base64,abc",
                "blob:https://wwebvpn.sdjtu.edu.cn/1234",
                "https://wwebvpn.sdjtu.edu.cn/cas/login",
                "https://wwebvpn.sdjtu.edu.cn/static/app.js",
                "https://wwebvpn.sdjtu.edu.cn/static/app.css",
                "https://wwebvpn.sdjtu.edu.cn/jsxsd/framework/xsMain.jsp",
                "https://wwebvpn.sdjtu.edu.cn/jsxsd/xskb/xskb_list.do",
                "https://wwebvpn.sdjtu.edu.cn/cas/captcha.jpg",
                "https://wwebvpn.sdjtu.edu.cn/cas/kaptcha.png?t=1",
                "https://wwebvpn.sdjtu.edu.cn/cas/verify/slider.png",
                "https://wwebvpn.sdjtu.edu.cn/cas/img?type=vcode&ext=.png",
                "https://wwebvpn.sdjtu.edu.cn/cas/qrcode.png",
                "https://wwebvpn.sdjtu.edu.cn/cas/getCode",
                "https://wwebvpn.sdjtu.edu.cn/fingerprint.png"
        };
        for (String url : allowed) {
            assertFalse("expected allowed: " + url,
                    SdjtuWebResourceFilter.shouldBlockInHiddenSync(url, false));
        }
        // 主文档导航即便以图片扩展名结尾也绝不拦截
        assertFalse(SdjtuWebResourceFilter.shouldBlockInHiddenSync(
                "https://wwebvpn.sdjtu.edu.cn/static/bg.jpg", true));
    }
}
