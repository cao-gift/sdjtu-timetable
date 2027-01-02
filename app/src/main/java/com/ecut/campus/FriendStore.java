package com.ecut.campus;

import android.content.Context;
import android.content.SharedPreferences;

import com.ecut.campus.data.TimetableShare;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 同学课表：只存对方的分享码（课程名/地点/时间），不存任何账号信息。 */
public final class FriendStore {
    private FriendStore() {}

    public static final class Friend {
        public String id;
        public String name;
        public String code;
        public long addedAt;
        public TimetableShare.Shared shared;
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("friends", Context.MODE_PRIVATE);
    }

    private static JSONArray readRows(Context c) throws JSONException {
        return new JSONArray(sp(c).getString("list", "[]"));
    }

    public static List<Friend> load(Context c) {
        List<Friend> out = new ArrayList<>();
        try {
            JSONArray arr = readRows(c);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null || !(o.opt("id") instanceof String) || !(o.opt("name") instanceof String)
                        || !(o.opt("code") instanceof String)) continue;
                Friend f = new Friend();
                f.id = o.optString("id");
                f.name = o.optString("name");
                f.code = o.optString("code");
                f.addedAt = o.optLong("at");
                f.shared = TimetableShare.decode(f.code);
                if (!f.id.trim().isEmpty() && !f.name.trim().isEmpty() && f.shared != null) out.add(f);
            }
        } catch (JSONException | ClassCastException invalid) {
            DiagLog.error(c, "friends", "同学课表列表不可读，已保留原数据", invalid);
        }
        return out;
    }

    // 写操作直接修改原数组，不从过滤后的显示列表重建，保留未知字段及暂时无法显示的行。
    public static Friend add(Context c, String text, String nameOverride) {
        TimetableShare.Shared sh = TimetableShare.decode(text);
        if (sh == null) return null;
        int i = text.indexOf(TimetableShare.PREFIX);
        int k = i + TimetableShare.PREFIX.length();
        while (k < text.length() && isB64(text.charAt(k))) k++;
        Friend target = new Friend();
        target.shared = sh;
        target.code = text.substring(i, k);
        target.name = nameOverride != null && !nameOverride.trim().isEmpty()
                ? nameOverride.trim() : sh.owner.trim();
        if (target.name.isEmpty()) target.name = "同学";
        synchronized (FriendStore.class) {
            try {
                JSONArray rows = readRows(c);
                JSONObject match = null;
                for (int j = 0; j < rows.length(); j++) {
                    JSONObject row = rows.optJSONObject(j);
                    if (row == null || !target.name.equals(row.opt("name"))) continue;
                    if (match != null || !(row.opt("id") instanceof String)
                            || row.optString("id").trim().isEmpty()) return null;
                    match = row;
                }
                if (match == null) {
                    match = new JSONObject().put("id", "f" + java.util.UUID.randomUUID());
                    rows.put(match);
                }
                target.id = match.getString("id");
                target.addedAt = System.currentTimeMillis();
                match.put("name", target.name).put("code", target.code).put("at", target.addedAt);
                sp(c).edit().putString("list", rows.toString()).apply();
                return target;
            } catch (JSONException | ClassCastException invalid) {
                return null;
            }
        }
    }

    public static boolean remove(Context c, String id) {
        return update(c, id, null);
    }

    public static boolean rename(Context c, String id, String name) {
        if (name == null || name.trim().isEmpty()) return false;
        return update(c, id, name.trim());
    }

    private static synchronized boolean update(Context c, String id, String name) {
        if (id == null || id.trim().isEmpty()) return false;
        try {
            JSONArray rows = readRows(c);
            int found = -1;
            for (int j = 0; j < rows.length(); j++) {
                JSONObject row = rows.optJSONObject(j);
                if (row == null || !id.equals(row.opt("id"))) continue;
                if (found >= 0) return false;
                found = j;
            }
            if (found < 0) return false;
            if (name == null) rows.remove(found);
            else rows.getJSONObject(found).put("name", name);
            sp(c).edit().putString("list", rows.toString()).apply();
            return true;
        } catch (JSONException | ClassCastException invalid) {
            return false;
        }
    }

    private static boolean isB64(char ch) {
        return (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')
                || ch == '-' || ch == '_';
    }
}
