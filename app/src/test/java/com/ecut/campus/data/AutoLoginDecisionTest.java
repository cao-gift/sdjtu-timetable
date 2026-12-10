package com.ecut.campus.data;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** 自动登录失败决策单元测试：密码错误/锁号立即弹窗，其余手动验证首错轻提示、连错两次弹前往验证框。 */
public class AutoLoginDecisionTest {

    @Test
    public void wrongCredentialsShowsDialogImmediatelyWithoutRetry() {
        AutoLoginDecision.Outcome out = AutoLoginDecision.decide(
                "统一门户提示账号或密码错误，已暂停自动登录，请重新核对并保存账号密码", 0);
        assertEquals(AutoLoginDecision.Reason.WRONG_CREDENTIALS, out.reason);
        assertEquals(AutoLoginDecision.Action.SHOW_WRONG_CREDENTIALS_DIALOG, out.action);
        assertEquals(0, out.nextConsecutiveManualFailures);
    }

    @Test
    public void lockedShowsDialogImmediatelyWithoutRetry() {
        AutoLoginDecision.Outcome out = AutoLoginDecision.decide(
                "学校统一门户提示账号受限或密码尝试次数过多，已暂停自动登录，请稍后或打开统一门户核对", 0);
        assertEquals(AutoLoginDecision.Reason.LOCKED, out.reason);
        assertEquals(AutoLoginDecision.Action.SHOW_LOCKED_DIALOG, out.action);
        assertEquals(0, out.nextConsecutiveManualFailures);
    }

    @Test
    public void manualVerificationPromptsRetryOnFirstFailureAndDialogOnSecond() {
        AutoLoginDecision.Outcome first = AutoLoginDecision.decide(
                "学校要求手动验证或核对账号密码，请打开统一门户继续", 0);
        assertEquals(AutoLoginDecision.Reason.MANUAL, first.reason);
        assertEquals(AutoLoginDecision.Action.TOAST_RETRY_ONCE, first.action);
        assertEquals(1, first.nextConsecutiveManualFailures);
        assertTrue(AutoLoginDecision.firstFailureToast(first.reason).contains("再点一次"));

        AutoLoginDecision.Outcome second = AutoLoginDecision.decide(
                "学校要求手动验证或核对账号密码，请打开统一门户继续", first.nextConsecutiveManualFailures);
        assertEquals(AutoLoginDecision.Reason.MANUAL, second.reason);
        assertEquals(AutoLoginDecision.Action.SHOW_VERIFY_DIALOG, second.action);
        assertEquals(2, second.nextConsecutiveManualFailures);
    }

    @Test
    public void captchaPromptsRetryOnFirstFailureAndVerifyDialogOnSecond() {
        AutoLoginDecision.Outcome first = AutoLoginDecision.decide(
                "学校统一门户出现图形验证码，暂时无法自动登录，请打开统一门户手动登录完成一次验证", 0);
        assertEquals(AutoLoginDecision.Reason.CAPTCHA, first.reason);
        assertEquals(AutoLoginDecision.Action.TOAST_RETRY_ONCE, first.action);
        assertEquals(1, first.nextConsecutiveManualFailures);
        assertTrue(AutoLoginDecision.firstFailureToast(first.reason).contains("验证码"));

        AutoLoginDecision.Outcome second = AutoLoginDecision.decide(
                "学校统一门户出现图形验证码，暂时无法自动登录，请打开统一门户手动登录完成一次验证",
                first.nextConsecutiveManualFailures);
        assertEquals(AutoLoginDecision.Reason.CAPTCHA, second.reason);
        assertEquals(AutoLoginDecision.Action.SHOW_VERIFY_DIALOG, second.action);
        assertEquals(2, second.nextConsecutiveManualFailures);
    }
}
