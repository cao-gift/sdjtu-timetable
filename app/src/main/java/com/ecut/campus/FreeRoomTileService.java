package com.ecut.campus;

import android.app.PendingIntent;
import android.content.Intent;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import androidx.core.service.quicksettings.PendingIntentActivityWrapper;
import androidx.core.service.quicksettings.TileServiceCompat;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 下拉快捷设置磁贴「今日空教室」：
 * 显示上次同步的空闲教室数，点击直达交院查空教室页面。
 */
public final class FreeRoomTileService extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        Tile tile = getQsTile();
        if (tile == null) return;
        try {
            tile.setLabel("今日空教室");
            int freeCount = countCachedFreeRooms();
            tile.setSubtitle(freeCount > 0 ? "缓存 " + freeCount + " 间空闲" : "点击查询空教室");
            tile.setState(freeCount > 0 ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
            tile.updateTile();
        } catch (Throwable ignored) {
        }
    }

    private int countCachedFreeRooms() {
        JSONObject snap = SdjtuStudyStore.load(this, SdjtuAcademicPages.Feature.ROOMS);
        if (snap == null) return 0;
        JSONObject data = snap.optJSONObject("data");
        JSONArray rooms = data == null ? null : data.optJSONArray("rooms");
        if (rooms == null) return 0;
        int n = 0;
        for (int i = 0; i < rooms.length(); i++) {
            JSONObject r = rooms.optJSONObject(i);
            if (r != null && "free".equals(r.optString("state"))) n++;
        }
        return n;
    }

    @Override
    public void onClick() {
        super.onClick();
        Intent i = new Intent(this, SdjtuStudyActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(WebShellActivity.EXTRA_TARGET_KEY, SdjtuAcademicPages.Feature.ROOMS.target);
        TileServiceCompat.startActivityAndCollapse(this,
                new PendingIntentActivityWrapper(this, 81, i, PendingIntent.FLAG_UPDATE_CURRENT, false));
    }
}
