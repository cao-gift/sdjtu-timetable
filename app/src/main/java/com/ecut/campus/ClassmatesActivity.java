package com.ecut.campus;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import java.io.File;
import java.util.List;

/** 二级页：同学。分享我的课表、添加同学、同学列表 → 共同空闲（三级）。 */
public class ClassmatesActivity extends AppCompatActivity {

    private static final int REQ_PICK_QR = 501;
    private static final int REQ_CAPTURE_QR = 502;
    private static final String STATE_PENDING_QR = "pending_qr_capture";
    private File pendingQrCapture;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        G.init(this);
        if (savedInstanceState != null) {
            String path = savedInstanceState.getString(STATE_PENDING_QR, "");
            if (path != null && !path.isEmpty()) pendingQrCapture = new File(path);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (pendingQrCapture != null) {
            outState.putString(STATE_PENDING_QR, pendingQrCapture.getAbsolutePath());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        LinearLayout col = Ui.page(this, "设置", "同学", "导入课表，查看共同空闲");

        Ui.label(this, col, "ME · 我的课表");
        LinearLayout me = Ui.card(this, col);
        String name = Prefs.shareName(this);
        Ui.row(this, me, "01", "分享我的课表", "生成二维码或分享码", "›",
                v -> startActivity(new Intent(this, ShareActivity.class)));
        Ui.row(this, me, "02", "分享时显示的名字", name.isEmpty() ? "未设置（默认显示「同学」）" : name, "改",
                v -> editName());

        Ui.label(this, col, "ADD · 添加同学");
        LinearLayout add = Ui.card(this, col);
        Ui.row(this, add, "01", "识别同学二维码", "拍照或从相册识别课表二维码", "QR", v -> scan());
        Ui.row(this, add, "02", "粘贴分享码", "粘贴整段消息自动识别", "PASTE", v -> paste());

        List<FriendStore.Friend> friends = FriendStore.load(this);
        Ui.label(this, col, "FRIENDS · 同学 " + friends.size());
        LinearLayout list = Ui.card(this, col);
        if (friends.isEmpty()) {
            Ui.row(this, list, "--", "还没有同学", "添加后可查看共同空闲", "", null);
        } else {
            if (friends.size() >= 2) {
                Ui.row(this, list, "ALL", "大家的共同空闲", (friends.size() + 1) + " 人共同空闲时段", "›",
                        v -> startActivity(new Intent(this, FreeTimeActivity.class)
                                .putExtra(FreeTimeActivity.EXTRA_ALL, true)));
            }
            int i = 1;
            for (FriendStore.Friend f : friends) {
                int n = f.shared.timetable.courses.size();
                android.view.View r = Ui.row(this, list, String.format(java.util.Locale.US, "%02d", i++), f.name,
                        n + " 门课 · 点查空闲 · 长按管理", "›",
                        v -> startActivity(new Intent(this, FreeTimeActivity.class)
                                .putExtra(FreeTimeActivity.EXTRA_FRIEND, f.id)));
                r.setOnLongClickListener(v -> {
                    manage(f, v);
                    return true;
                });
            }
        }
    }

    private void editName() {
        EditText et = new EditText(this);
        et.setText(Prefs.shareName(this));
        et.setSingleLine(true);
        et.setHint("例如：小董");
        et.setBackgroundResource(R.drawable.bg_gauge_input);
        LinearLayout box = Ui.dialogBox(this, et, Ui.dp(this, 46));
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 4), Ui.dp(this, 20), Ui.dp(this, 14));
        GaugeDialog.sheet(this, "PROFILE · 昵称", "分享时显示的名字", null, box,
                "保存", () -> {
                    Prefs.setShareName(this, et.getText().toString().trim());
                    render();
                }, "取消", null, null);
    }

    private void scan() {
        GaugeDialog.pickList(this, "QR · 识别二维码", "识别同学二维码",
                new String[]{"拍照识别（调用系统相机）", "从相册选择二维码图片"},
                -1, which -> {
                    if (which == 0) captureQrPhoto();
                    else pickQrPhoto();
                });
    }

    private void pickQrPhoto() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("image/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        ShareFiles.launch(this, Intent.createChooser(i, "选择课表二维码图片"), REQ_PICK_QR);
    }

    private void captureQrPhoto() {
        try {
            File dir = new File(getCacheDir(), "qr_scan");
            if (!dir.exists()) dir.mkdirs();
            pendingQrCapture = new File(dir, "qr_" + System.currentTimeMillis() + ".jpg");
            Uri uri = androidx.core.content.FileProvider.getUriForFile(
                    this, getPackageName() + ".fileprovider", pendingQrCapture);
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT, uri);
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(i, REQ_CAPTURE_QR);
        } catch (Throwable e) {
            GaugeNotice.showLong(this, "无法打开相机，可改从相册选择二维码图片");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK) {
            if (requestCode == REQ_CAPTURE_QR && pendingQrCapture != null) {
                pendingQrCapture.delete();
                pendingQrCapture = null;
            }
            return;
        }
        Uri target = null;
        File toClean = null;
        if (requestCode == REQ_PICK_QR && data != null) {
            target = data.getData();
        } else if (requestCode == REQ_CAPTURE_QR && pendingQrCapture != null) {
            toClean = pendingQrCapture;
            pendingQrCapture = null;
            target = Uri.fromFile(toClean);
        }
        if (target == null) return;
        final Uri uri = target;
        final File cleanup = toClean;
        GaugeNotice.show(this, "正在识别二维码…");
        Bg.io(() -> {
            try {
                return QrBitmap.decodeUri(getApplicationContext(), uri);
            } finally {
                if (cleanup != null) cleanup.delete();
            }
        }, decoded -> {
            if (isFinishing() || isDestroyed()) return;
            if (decoded == null || decoded.trim().isEmpty()) {
                GaugeNotice.showLong(this, "未识别出二维码，请确保画面清晰或直接粘贴分享码");
            } else {
                importText(decoded);
            }
        });
    }

    private void paste() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData clip = cm == null ? null : cm.getPrimaryClip();
        String text = clip != null && clip.getItemCount() > 0 && clip.getItemAt(0).getText() != null
                ? clip.getItemAt(0).getText().toString() : "";
        if (text.contains(com.ecut.campus.data.TimetableShare.PREFIX)) {
            importText(text);
            return;
        }
        EditText et = new EditText(this);
        et.setHint("把同学发来的整段消息粘贴到这里");
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        et.setMinLines(3);
        et.setBackgroundResource(R.drawable.bg_gauge_input);
        LinearLayout box = Ui.dialogBox(this, et, -2);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 4), Ui.dp(this, 20), Ui.dp(this, 14));
        GaugeDialog.sheet(this, "SHARE CODE · 粘贴导入", "粘贴分享码", null, box,
                "导入", () -> importText(et.getText().toString()), "取消", null, null);
    }

    private void importText(String text) {
        FriendStore.Friend f = FriendStore.add(this, text, null);
        if (f == null) {
            GaugeNotice.showLong(this, "未添加，分享码无效、同名记录重复或本地列表不可读");
            return;
        }
        GaugeNotice.show(this, "已添加「" + f.name + "」的课表 · " + f.shared.timetable.courses.size() + " 门");
        render();
        offerSchedule(f);
    }

    /** 同学的分享码带了作息、而且和我的不一样：问一句要不要直接用（外校同学一人配好、全班沿用）。 */
    private void offerSchedule(FriendStore.Friend f) {
        ScheduleSettings theirs = ScheduleSettings.fromShare(f.shared.schedule);
        if (theirs == null) return;
        ScheduleSettings mine = ScheduleSettingsStore.load(this);
        if (mine.sameTimesAs(theirs)) return;
        StringBuilder sb = new StringBuilder();
        int n = theirs.sectionCount();
        for (int i = 1; i <= n; i++) {
            sb.append("第").append(i).append("节  ").append(theirs.rangeLabel(i));
            if (i < n) sb.append('\n');
        }
        GaugeDialog.confirm(this, "SCHEDULE · 上课时间",
                "「" + f.name + "」的上课时间和你的不一样",
                "要换成 TA 的吗？同校同学一般一样，换了以后课表、提醒都按这个时间。\n\n" + sb,
                "用 TA 的", false, () -> {
                    // 我的课表用到的节次比 TA 多时，补够节数，免得课被藏起来
                    theirs.ensureCovers(ScheduleSettings.maxSectionUsed(
                            com.ecut.campus.data.TimetableStore.load(this)));
                    if (ScheduleSettingsStore.save(this, theirs)) {
                        GaugeNotice.show(this, "已换成「" + f.name + "」的上课时间");
                        ClassReminder.reschedule(this);
                        ClassWidget.updateAll(this);
                    }
                });
    }

    private void manage(FriendStore.Friend f, android.view.View anchor) {
        new GaugeMenu(this).add("改名").divider().add("删除")
                .show(anchor, t -> {
                    if ("删除".equals(t)) {
                        GaugeDialog.confirm(this, "DELETE · 删除同学", "删除「" + f.name + "」？",
                                "只会删掉你手机上的这份课表。", "删除", true, () -> {
                                    if (!FriendStore.remove(this, f.id)) GaugeNotice.showLong(this, "删除失败，原记录已保留");
                                    render();
                                });
                    } else {
                        EditText et = new EditText(this);
                        et.setText(f.name);
                        et.setSingleLine(true);
                        et.setBackgroundResource(R.drawable.bg_gauge_input);
                        LinearLayout box = Ui.dialogBox(this, et, Ui.dp(this, 46));
                        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 4), Ui.dp(this, 20), Ui.dp(this, 14));
                        GaugeDialog.sheet(this, "RENAME · 备注名", "改名", null, box,
                                "保存", () -> {
                                    String n = et.getText().toString().trim();
                                    if (!n.isEmpty() && !FriendStore.rename(this, f.id, n)) {
                                        GaugeNotice.showLong(this, "改名失败，原记录已保留");
                                    }
                                    render();
                                }, "取消", null, null);
                    }
                });
    }
}
