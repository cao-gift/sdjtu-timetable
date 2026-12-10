package com.ecut.campus.data;

/**
 * 自动登录触发「需要登录 / 验证」时的纯 Java 决策模型（无 Android 依赖，便于 JVM 单测）。
 *
 * 规则：
 * 1. 明确检测到「账号或密码错误」→ 立即弹「账号或密码错误」修改密码弹框（不再提示重按，防锁号/防触发验证码）。
 * 2. 明确检测到「账号受限 / 锁定」→ 立即弹「账号已受限」弹框。
 * 3. 需要手动验证（含图形验证码或其它门户验证）：
 *    - 第 1 次失败 → 轻提示「请再点一次自动登录」；
 *    - 连续第 2 次及以上失败 → 弹出「前往验证」弹框。
 */
public final class AutoLoginDecision {

    public enum Reason {
        WRONG_CREDENTIALS,
        LOCKED,
        CAPTCHA,
        MANUAL
    }

    public enum Action {
        SHOW_WRONG_CREDENTIALS_DIALOG,
        SHOW_LOCKED_DIALOG,
        TOAST_RETRY_ONCE,
        SHOW_VERIFY_DIALOG
    }

    public static final class Outcome {
        public final Reason reason;
        public final Action action;
        public final int nextConsecutiveManualFailures;

        Outcome(Reason reason, Action action, int nextConsecutiveManualFailures) {
            this.reason = reason;
            this.action = action;
            this.nextConsecutiveManualFailures = nextConsecutiveManualFailures;
        }
    }

    private AutoLoginDecision() {}

    public static Reason classify(String message) {
        if (message == null || message.isEmpty()) return Reason.MANUAL;
        if (message.contains("账号受限") || message.contains("已锁定") || message.contains("尝试次数过多")) {
            return Reason.LOCKED;
        }
        if (message.contains("账号或密码错误")) {
            return Reason.WRONG_CREDENTIALS;
        }
        if (message.contains("验证码") || message.contains("校验码")) {
            return Reason.CAPTCHA;
        }
        return Reason.MANUAL;
    }

    public static Outcome decide(String message, int previousConsecutiveManualFailures) {
        Reason reason = classify(message);
        if (reason == Reason.WRONG_CREDENTIALS) {
            return new Outcome(reason, Action.SHOW_WRONG_CREDENTIALS_DIALOG, 0);
        }
        if (reason == Reason.LOCKED) {
            return new Outcome(reason, Action.SHOW_LOCKED_DIALOG, 0);
        }
        int next = Math.max(0, previousConsecutiveManualFailures) + 1;
        if (next >= 2) {
            return new Outcome(reason, Action.SHOW_VERIFY_DIALOG, next);
        }
        return new Outcome(reason, Action.TOAST_RETRY_ONCE, next);
    }

    public static String firstFailureToast(Reason reason) {
        if (reason == Reason.CAPTCHA) {
            return "统一门户出现验证码，请再点一次「自动登录」";
        }
        return "自动登录未成功，请再点一次「自动登录」";
    }
}
