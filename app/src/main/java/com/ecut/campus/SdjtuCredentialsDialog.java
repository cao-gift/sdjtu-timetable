package com.ecut.campus;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.method.LinkMovementMethod;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 明示同意后才保存本人交院门户凭据（纸墨 / 磨砂玻璃统一弹窗样式）。 */
final class SdjtuCredentialsDialog {
    private SdjtuCredentialsDialog() {}

    static void show(Activity activity, Runnable refresh) {
        if (SdjtuCredentials.isUpdating() || activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        G.init(activity);

        SdjtuCredentials.Account existing = SdjtuCredentials.load(activity);
        boolean hasRecord = SdjtuCredentials.hasRecord(activity);

        View form = activity.getLayoutInflater().inflate(R.layout.dialog_sdjtu_credentials,
                new android.widget.FrameLayout(activity), false);
        View userBox = form.findViewById(R.id.sdjtu_login_user_box);
        View passBox = form.findViewById(R.id.sdjtu_login_pass_box);
        EditText username = form.findViewById(R.id.sdjtu_login_username);
        EditText password = form.findViewById(R.id.sdjtu_login_password);
        TextView togglePass = form.findViewById(R.id.sdjtu_login_toggle_pass);
        TextView errorTv = form.findViewById(R.id.sdjtu_login_error);
        TextView privacyTv = form.findViewById(R.id.sdjtu_login_privacy_notice);

        styleFieldBox(activity, userBox, false);
        styleFieldBox(activity, passBox, false);
        username.setOnFocusChangeListener((v, hasFocus) -> styleFieldBox(activity, userBox, hasFocus));
        password.setOnFocusChangeListener((v, hasFocus) -> styleFieldBox(activity, passBox, hasFocus));

        if (existing != null) {
            username.setText(existing.username);
            username.setSelection(existing.username.length());
            password.setHint("重新输入门户密码");
        }

        if (errorTv != null) errorTv.setTextColor(G.alarm());
        TextWatcher clearError = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (errorTv != null && errorTv.getVisibility() == View.VISIBLE) {
                    GaugeMotion.fadeVisibility(errorTv, false);
                }
            }
            @Override public void afterTextChanged(Editable s) {}
        };
        username.addTextChangedListener(clearError);
        password.addTextChangedListener(clearError);

        final boolean[] passVisible = {false};
        if (togglePass != null) {
            togglePass.setBackgroundResource(Ui.selectable(activity, false));
            GaugeMotion.attachPress(togglePass, GaugeMotion.PRESS_CHIP);
            togglePass.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                passVisible[0] = !passVisible[0];
                int sel = password.getSelectionEnd();
                password.setInputType(InputType.TYPE_CLASS_TEXT
                        | (passVisible[0] ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                        : InputType.TYPE_TEXT_VARIATION_PASSWORD));
                if (sel >= 0) password.setSelection(Math.min(sel, password.length()));
                togglePass.setText(passVisible[0] ? "隐藏" : "显示");
                GaugeMotion.pop(togglePass, 0.92f);
            });
        }

        if (privacyTv != null) {
            String suffix = existing == null ? "；首次启用将重置当前网页登录。" : "。";
            privacyTv.setText(PrivacyConsent.clickableNotice(activity, "保存即同意", "《隐私政策》", suffix));
            privacyTv.setMovementMethod(LinkMovementMethod.getInstance());
            privacyTv.setHighlightColor(0x00000000);
        }

        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setCornerRadius(dp(activity, G.GLASS ? 22f : 8f));
        cardBg.setColor(G.dialogSurfaceColor(activity));
        cardBg.setStroke(Math.max(1, dp(activity, G.GLASS ? 1f : 0.8f)),
                G.GLASS ? activity.getColor(R.color.glass_dialog_stroke) : G.CARD_STROKE);
        card.setBackground(cardBg);
        card.setClipToOutline(true);

        // 顶部标题区：等宽英文小标 + 简洁主标题 + 一句话说明
        LinearLayout head = new LinearLayout(activity);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(activity, 20), dp(activity, 18), dp(activity, 20), dp(activity, 12));

        TextView cap = new TextView(activity);
        cap.setText(existing == null ? "AUTO LOGIN · 山东交通学院" : "AUTO LOGIN · 已启用");
        cap.setTypeface(Typeface.MONOSPACE);
        cap.setLetterSpacing(0.08f);
        cap.setTextSize(10.5f);
        cap.setTextColor(G.MUTE);
        head.addView(cap);

        TextView titleTv = new TextView(activity);
        titleTv.setText(existing == null ? "自动登录" : "管理自动登录");
        titleTv.setTextSize(18f);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setTextColor(G.INK);
        titleTv.setPadding(0, dp(activity, 4), 0, 0);
        head.addView(titleTv);

        TextView subTv = new TextView(activity);
        subTv.setText(existing == null
                ? "本机加密保存，过期后自动重登；遇验证码或刷脸仍需手动验证。"
                : "仅本机加密保存；更换账号将退出当前门户会话。");
        subTv.setTextSize(13f);
        subTv.setTextColor(G.SUB);
        subTv.setLineSpacing(dp(activity, 2.5f), 1f);
        subTv.setPadding(0, dp(activity, 6), 0, 0);
        head.addView(subTv);
        card.addView(head, new LinearLayout.LayoutParams(-1, -2));

        ScrollView scroll = new ScrollView(activity);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(form, new ViewGroup.LayoutParams(-1, -2));
        card.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        View hair = new View(activity);
        hair.setBackgroundColor(G.LINE);
        card.addView(hair, new LinearLayout.LayoutParams(-1, 1));

        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        bar.setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 12));

        TextView clearBtn = null;
        if (hasRecord) {
            clearBtn = actionTextBtn(activity, "清除", G.alarm());
            clearBtn.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                boolean removed = SdjtuCredentials.clear(activity);
                FreeRoomWidgetStore.clear(activity);
                SdjtuStudyStore.clearRooms(activity);
                ClassWidget.updateAll(activity.getApplicationContext());
                dialog.dismiss();
                if (refresh != null) refresh.run();
                GaugeNotice.show(activity, removed ? "已清除凭据，自动登录已关闭" : "已停用自动登录，请重试清除");
            });
            bar.addView(clearBtn, new LinearLayout.LayoutParams(-2, dp(activity, 42)));
            bar.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1f));
        }

        TextView cancelBtn = actionTextBtn(activity, "取消", G.SUB);
        cancelBtn.setOnClickListener(v -> dialog.dismiss());
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(-2, dp(activity, 42));
        cancelLp.rightMargin = dp(activity, 8);
        bar.addView(cancelBtn, cancelLp);

        TextView finalClearBtn = clearBtn;
        String saveLabel = existing == null ? "保存启用" : "保存";
        TextView saveBtn = Ui.button(activity, saveLabel, true, null);
        saveBtn.setMinHeight(dp(activity, 42));
        saveBtn.setPadding(dp(activity, 18), 0, dp(activity, 18), 0);
        Runnable submitAction = () -> {
            String name = username.getText().toString().trim();
            if (name.isEmpty()) {
                showError(errorTv, userBox, "请输入统一门户账号");
                username.requestFocus();
                return;
            }
            if (password.length() == 0) {
                showError(errorTv, passBox, "请输入门户密码");
                password.requestFocus();
                return;
            }
            saveBtn.setEnabled(false);
            saveBtn.setText("保存中…");
            dialog.setCancelable(false);
            dialog.setCanceledOnTouchOutside(false);
            cancelBtn.setEnabled(false);
            if (finalClearBtn != null) finalClearBtn.setEnabled(false);
            if (togglePass != null) togglePass.setEnabled(false);
            username.setEnabled(false);
            password.setEnabled(false);
            SdjtuCredentials.save(activity, name, password.getText().toString(), saved -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (saved && (existing == null || !name.equals(existing.username))) {
                    FreeRoomWidgetStore.clear(activity);
                    SdjtuStudyStore.clearRooms(activity);
                    ClassWidget.updateAll(activity.getApplicationContext());
                }
                dialog.dismiss();
                if (refresh != null) refresh.run();
                GaugeNotice.show(activity, saved ? "自动登录已启用" : "保存失败，请重试");
            });
        };
        saveBtn.setOnClickListener(v -> submitAction.run());
        password.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitAction.run();
                return true;
            }
            return false;
        });
        bar.addView(saveBtn, new LinearLayout.LayoutParams(-2, dp(activity, 42)));
        card.addView(bar, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout frame = new FrameLayout(activity);
        int screenW = activity.getResources().getDisplayMetrics().widthPixels;
        int cardW = Math.min(screenW - dp(activity, 40), dp(activity, 440));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                cardW, ViewGroup.LayoutParams.WRAP_CONTENT);
        int margin = dp(activity, 20);
        lp.setMargins(margin, margin, margin, margin);
        lp.gravity = Gravity.CENTER;
        frame.addView(card, lp);
        dialog.setContentView(frame);

        Window w = dialog.getWindow();
        if (w != null) {
            w.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            w.setBackgroundDrawable(new ColorDrawable(0));
            w.setWindowAnimations(0);
            w.setDimAmount(G.GLASS ? 0.24f : 0.30f);
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.CENTER);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.setOnDismissListener(d -> password.getText().clear());
        dialog.show();
        if (GaugeMotion.enabled()) {
            card.setAlpha(0f);
            card.setScaleX(0.94f);
            card.setScaleY(0.94f);
            card.animate().alpha(1f).setDuration(GaugeMotion.DUR_MICRO)
                    .setInterpolator(GaugeMotion.EASE_OUT).start();
            androidx.dynamicanimation.animation.SpringAnimation sx =
                    new androidx.dynamicanimation.animation.SpringAnimation(
                            card, androidx.dynamicanimation.animation.DynamicAnimation.SCALE_X, 1f);
            sx.setSpring(GaugeMotion.snappy(1f));
            sx.start();
            androidx.dynamicanimation.animation.SpringAnimation sy =
                    new androidx.dynamicanimation.animation.SpringAnimation(
                            card, androidx.dynamicanimation.animation.DynamicAnimation.SCALE_Y, 1f);
            sy.setSpring(GaugeMotion.snappy(1f));
            sy.start();
        }
    }

    private static void showError(TextView tv, View fieldBox, String msg) {
        if (tv != null) {
            tv.setText(msg);
            GaugeMotion.setVisible(tv, true, 0f, -4f, 1f);
        }
        if (fieldBox != null) {
            fieldBox.performHapticFeedback(HapticFeedbackConstants.REJECT);
            GaugeMotion.shake(fieldBox);
        }
    }

    private static void styleFieldBox(Activity a, View box, boolean focused) {
        if (box == null) return;
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(a, G.GLASS ? 12f : 6f));
        bg.setColor(G.GLASS ? (focused ? G.CARD : G.CHIP) : G.PAPER);
        bg.setStroke(Math.max(1, dp(a, focused ? 1.5f : 1f)), focused ? G.INK : G.LINE);
        box.setBackground(bg);
    }

    private static TextView actionTextBtn(Activity a, String label, int color) {
        TextView tv = new TextView(a);
        tv.setText(label);
        tv.setTextSize(14f);
        tv.setTextColor(color);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(a, 14), 0, dp(a, 14), 0);
        tv.setBackgroundResource(Ui.selectable(a, false));
        GaugeMotion.attachPress(tv, GaugeMotion.PRESS_CHIP);
        return tv;
    }

    private static int dp(Activity a, float v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }
}
