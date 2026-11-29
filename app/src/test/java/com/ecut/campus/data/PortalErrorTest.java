package com.ecut.campus.data;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PortalErrorTest {

    @Test
    public void detectsSdjtuWebVpnIpBlockedNotice() {
        assertTrue(PortalError.isIpBlocked("对不起，当前IP被禁止访问"));
        assertTrue(PortalError.isIpBlocked("  对不起，当前 IP 被禁止访问  \n"));
        assertTrue(PortalError.isIpBlocked("提示：您的IP地址被禁止访问本系统"));
        assertTrue(PortalError.isIpBlocked("Error: IP被禁止"));
    }

    @Test
    public void ignoresNormalPortalAndLongPages() {
        assertFalse(PortalError.isIpBlocked(null));
        assertFalse(PortalError.isIpBlocked(""));
        assertFalse(PortalError.isIpBlocked("山东交通学院统一身份认证 用户名 密码 登录"));
        StringBuilder longPage = new StringBuilder();
        for (int i = 0; i < 60; i++) longPage.append("常规教务页面课程表内容");
        longPage.append("当前IP被禁止访问");
        assertFalse(PortalError.isIpBlocked(longPage.toString()));
    }
}
