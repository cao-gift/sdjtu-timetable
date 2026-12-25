package com.ecut.campus;

import android.content.Context;
import android.content.SharedPreferences;

import com.ecut.campus.data.WidgetStyle;

/**
 * 桌面小组件统一外观配置（全局默认 + 按 appWidgetId 独立覆盖）与轻量交互状态存储。
 */
final class WidgetPrefs {

    private static final String FILE = "widget_style_prefs";

    private WidgetPrefs() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** 是否已有过显式小组件风格设置（未设置时自动继承原有壁纸/磨砂玻璃/纸墨状态）。 */
    static boolean hasExplicitStyle(Context c) {
        return sp(c).contains("g_style");
    }

    static WidgetStyle.Config loadGlobal(Context c) {
        SharedPreferences p = sp(c);
        WidgetStyle.Config cfg = new WidgetStyle.Config();
        if (p.contains("g_style")) {
            cfg.style = WidgetStyle.clampStyle(p.getInt("g_style", WidgetStyle.STYLE_PAPER_LIGHT));
        } else if (WidgetBg.active(c)) {
            cfg.style = WidgetStyle.STYLE_PHOTO;
        } else if (Prefs.theme(c) == G.THEME_GLASS) {
            cfg.style = WidgetStyle.STYLE_GLASS;
        } else {
            cfg.style = WidgetStyle.STYLE_PAPER_LIGHT;
        }
        cfg.followSystem = p.getBoolean("g_follow_sys", true);
        cfg.bgOpacity = WidgetStyle.clampOpacity(p.getInt("g_opacity", WidgetStyle.OPACITY_DEFAULT));
        cfg.cornerDp = WidgetStyle.clampCorner(p.getInt("g_corner", WidgetStyle.CORNER_DEFAULT));
        cfg.transparentTextTone = p.getInt("g_trans_tone", WidgetStyle.TEXT_TONE_AUTO);
        cfg.density = p.getInt("g_density", WidgetStyle.DENSITY_NORMAL);
        cfg.showRoom = p.getBoolean("g_show_room", true);
        cfg.showTeacher = p.getBoolean("g_show_teacher", false);
        cfg.showCourseCode = p.getBoolean("g_show_code", false);
        cfg.showExams = p.getBoolean("g_show_exams", true);
        cfg.showTodos = p.getBoolean("g_show_todos", true);
        cfg.hideFinished = p.getBoolean("g_hide_finished", true);
        cfg.hideSeat = p.getBoolean("g_hide_seat", false);
        cfg.autoTomorrowEvening = p.getBoolean("g_auto_tomorrow", true);
        cfg.smartPriority = WidgetStyle.clampSmartPriority(p.getInt("g_smart_prio", WidgetStyle.SMART_PRIO_AUTO));
        cfg.todoCourseFilter = p.getString("g_todo_course", "");
        cfg.toolboxActions = p.getString("g_toolbox_acts", com.ecut.campus.data.WidgetToolbox.DEFAULT_CSV);
        cfg.freeRoomTarget = p.getInt("g_room_target", com.ecut.campus.data.WidgetFreeRoom.TARGET_NOW);
        cfg.graduationDate = p.getString("g_grad_date", "");
        return cfg;
    }

    static void saveGlobal(Context c, WidgetStyle.Config cfg) {
        if (cfg == null) return;
        sp(c).edit()
                .putInt("g_style", WidgetStyle.clampStyle(cfg.style))
                .putBoolean("g_follow_sys", cfg.followSystem)
                .putInt("g_opacity", WidgetStyle.clampOpacity(cfg.bgOpacity))
                .putInt("g_corner", WidgetStyle.clampCorner(cfg.cornerDp))
                .putInt("g_trans_tone", cfg.transparentTextTone)
                .putInt("g_density", cfg.density)
                .putBoolean("g_show_room", cfg.showRoom)
                .putBoolean("g_show_teacher", cfg.showTeacher)
                .putBoolean("g_show_code", cfg.showCourseCode)
                .putBoolean("g_show_exams", cfg.showExams)
                .putBoolean("g_show_todos", cfg.showTodos)
                .putBoolean("g_hide_finished", cfg.hideFinished)
                .putBoolean("g_hide_seat", cfg.hideSeat)
                .putBoolean("g_auto_tomorrow", cfg.autoTomorrowEvening)
                .putInt("g_smart_prio", WidgetStyle.clampSmartPriority(cfg.smartPriority))
                .putString("g_todo_course", cfg.todoCourseFilter == null ? "" : cfg.todoCourseFilter.trim())
                .putString("g_toolbox_acts", cfg.toolboxActions == null ? com.ecut.campus.data.WidgetToolbox.DEFAULT_CSV : cfg.toolboxActions.trim())
                .putInt("g_room_target", cfg.freeRoomTarget)
                .putString("g_grad_date", cfg.graduationDate == null ? "" : cfg.graduationDate.trim())
                .putLong("ver", System.currentTimeMillis())
                .apply();
    }

    static long version(Context c) {
        return sp(c).getLong("ver", 0L);
    }

    static boolean hasInstanceOverride(Context c, int appWidgetId) {
        return appWidgetId > 0 && sp(c).getBoolean("w_" + appWidgetId + "_ov", false);
    }

    /** 读取指定实例的有效配置：有独立覆盖则合并覆盖项，否则返回全局配置。 */
    static WidgetStyle.Config loadFor(Context c, int appWidgetId) {
        WidgetStyle.Config cfg = loadGlobal(c);
        if (appWidgetId <= 0 || !hasInstanceOverride(c, appWidgetId)) return cfg;
        SharedPreferences p = sp(c);
        String k = "w_" + appWidgetId + "_";
        if (p.contains(k + "style")) cfg.style = WidgetStyle.clampStyle(p.getInt(k + "style", cfg.style));
        if (p.contains(k + "follow_sys")) cfg.followSystem = p.getBoolean(k + "follow_sys", cfg.followSystem);
        if (p.contains(k + "opacity")) cfg.bgOpacity = WidgetStyle.clampOpacity(p.getInt(k + "opacity", cfg.bgOpacity));
        if (p.contains(k + "corner")) cfg.cornerDp = WidgetStyle.clampCorner(p.getInt(k + "corner", cfg.cornerDp));
        if (p.contains(k + "trans_tone")) cfg.transparentTextTone = p.getInt(k + "trans_tone", cfg.transparentTextTone);
        if (p.contains(k + "density")) cfg.density = p.getInt(k + "density", cfg.density);
        if (p.contains(k + "show_room")) cfg.showRoom = p.getBoolean(k + "show_room", cfg.showRoom);
        if (p.contains(k + "show_teacher")) cfg.showTeacher = p.getBoolean(k + "show_teacher", cfg.showTeacher);
        if (p.contains(k + "show_code")) cfg.showCourseCode = p.getBoolean(k + "show_code", cfg.showCourseCode);
        if (p.contains(k + "show_exams")) cfg.showExams = p.getBoolean(k + "show_exams", cfg.showExams);
        if (p.contains(k + "show_todos")) cfg.showTodos = p.getBoolean(k + "show_todos", cfg.showTodos);
        if (p.contains(k + "hide_finished")) cfg.hideFinished = p.getBoolean(k + "hide_finished", cfg.hideFinished);
        if (p.contains(k + "hide_seat")) cfg.hideSeat = p.getBoolean(k + "hide_seat", cfg.hideSeat);
        if (p.contains(k + "auto_tomorrow")) cfg.autoTomorrowEvening = p.getBoolean(k + "auto_tomorrow", cfg.autoTomorrowEvening);
        if (p.contains(k + "smart_prio")) cfg.smartPriority = WidgetStyle.clampSmartPriority(p.getInt(k + "smart_prio", cfg.smartPriority));
        if (p.contains(k + "todo_course")) cfg.todoCourseFilter = p.getString(k + "todo_course", cfg.todoCourseFilter);
        if (p.contains(k + "toolbox_acts")) cfg.toolboxActions = p.getString(k + "toolbox_acts", cfg.toolboxActions);
        if (p.contains(k + "room_target")) cfg.freeRoomTarget = p.getInt(k + "room_target", cfg.freeRoomTarget);
        if (p.contains(k + "grad_date")) cfg.graduationDate = p.getString(k + "grad_date", cfg.graduationDate);
        return cfg;
    }

    static void saveForInstance(Context c, int appWidgetId, WidgetStyle.Config cfg) {
        if (appWidgetId <= 0 || cfg == null) return;
        String k = "w_" + appWidgetId + "_";
        sp(c).edit()
                .putBoolean(k + "ov", true)
                .putInt(k + "style", WidgetStyle.clampStyle(cfg.style))
                .putBoolean(k + "follow_sys", cfg.followSystem)
                .putInt(k + "opacity", WidgetStyle.clampOpacity(cfg.bgOpacity))
                .putInt(k + "corner", WidgetStyle.clampCorner(cfg.cornerDp))
                .putInt(k + "trans_tone", cfg.transparentTextTone)
                .putInt(k + "density", cfg.density)
                .putBoolean(k + "show_room", cfg.showRoom)
                .putBoolean(k + "show_teacher", cfg.showTeacher)
                .putBoolean(k + "show_code", cfg.showCourseCode)
                .putBoolean(k + "show_exams", cfg.showExams)
                .putBoolean(k + "show_todos", cfg.showTodos)
                .putBoolean(k + "hide_finished", cfg.hideFinished)
                .putBoolean(k + "hide_seat", cfg.hideSeat)
                .putBoolean(k + "auto_tomorrow", cfg.autoTomorrowEvening)
                .putInt(k + "smart_prio", WidgetStyle.clampSmartPriority(cfg.smartPriority))
                .putString(k + "todo_course", cfg.todoCourseFilter == null ? "" : cfg.todoCourseFilter.trim())
                .putString(k + "toolbox_acts", cfg.toolboxActions == null ? com.ecut.campus.data.WidgetToolbox.DEFAULT_CSV : cfg.toolboxActions.trim())
                .putInt(k + "room_target", cfg.freeRoomTarget)
                .putString(k + "grad_date", cfg.graduationDate == null ? "" : cfg.graduationDate.trim())
                .putLong("ver", System.currentTimeMillis())
                .commit();
    }

    static void clearInstanceOverride(Context c, int appWidgetId) {
        if (appWidgetId <= 0) return;
        String prefix = "w_" + appWidgetId + "_";
        SharedPreferences p = sp(c);
        SharedPreferences.Editor ed = p.edit();
        for (String key : p.getAll().keySet()) {
            if (key.startsWith(prefix)) ed.remove(key);
        }
        ed.putLong("ver", System.currentTimeMillis()).apply();
    }

    /** 删除桌面组件时一并清理独立配置与交互状态。 */
    static void clearInstances(Context c, int[] appWidgetIds) {
        if (appWidgetIds == null || appWidgetIds.length == 0) return;
        SharedPreferences p = sp(c);
        SharedPreferences.Editor ed = p.edit();
        for (int id : appWidgetIds) {
            String p1 = "w_" + id + "_";
            String p2 = "st_" + id + "_";
            for (String key : p.getAll().keySet()) {
                if (key.startsWith(p1) || key.startsWith(p2)) ed.remove(key);
            }
        }
        ed.apply();
    }

    // ===== 交互状态：今日课程今天/明天切换 =====
    static int classDayOffset(Context c, int appWidgetId, String todayYmd) {
        if (appWidgetId <= 0) return 0;
        SharedPreferences p = sp(c);
        String savedDay = p.getString("st_" + appWidgetId + "_day_ymd", "");
        if (!savedDay.equals(todayYmd)) return 0;
        return p.getInt("st_" + appWidgetId + "_day_off", 0) == 1 ? 1 : 0;
    }

    static int toggleClassDayOffset(Context c, int appWidgetId, String todayYmd) {
        int next = classDayOffset(c, appWidgetId, todayYmd) == 0 ? 1 : 0;
        sp(c).edit()
                .putString("st_" + appWidgetId + "_day_ymd", todayYmd == null ? "" : todayYmd)
                .putInt("st_" + appWidgetId + "_day_off", next)
                .commit();
        return next;
    }

    // ===== 交互状态：本周课表网格周次切换 =====
    static int weekOffset(Context c, int appWidgetId) {
        return appWidgetId <= 0 ? 0 : sp(c).getInt("st_" + appWidgetId + "_wk_off", 0);
    }

    static void setWeekOffset(Context c, int appWidgetId, int offset) {
        if (appWidgetId <= 0) return;
        int clamped = Math.max(-30, Math.min(30, offset));
        sp(c).edit().putInt("st_" + appWidgetId + "_wk_off", clamped).commit();
    }

    // ===== 交互状态：考试倒计时多场切换 =====
    static int examIndex(Context c, int appWidgetId) {
        return appWidgetId <= 0 ? 0 : sp(c).getInt("st_" + appWidgetId + "_ex_idx", 0);
    }

    static void setExamIndex(Context c, int appWidgetId, int idx) {
        if (appWidgetId <= 0) return;
        sp(c).edit().putInt("st_" + appWidgetId + "_ex_idx", idx).commit();
    }

    // ===== 交互状态：作业待办清单短时间撤销（按 appWidgetId 实例隔离，#138） =====
    static String todoUndoId(Context c, int appWidgetId) {
        return appWidgetId <= 0 ? "" : sp(c).getString("st_" + appWidgetId + "_undo_id", "");
    }

    static long todoUndoAt(Context c, int appWidgetId) {
        return appWidgetId <= 0 ? 0L : sp(c).getLong("st_" + appWidgetId + "_undo_at", 0L);
    }

    static long todoUndoExpireAt(Context c, int appWidgetId) {
        return appWidgetId <= 0 ? 0L : sp(c).getLong("st_" + appWidgetId + "_undo_exp", 0L);
    }

    static void recordTodoUndo(Context c, int appWidgetId, String todoId, long nowMs) {
        if (appWidgetId <= 0) return;
        sp(c).edit()
                .putString("st_" + appWidgetId + "_undo_id", todoId == null ? "" : todoId)
                .putLong("st_" + appWidgetId + "_undo_at", nowMs)
                .putLong("st_" + appWidgetId + "_undo_exp", nowMs + com.ecut.campus.data.WidgetTodo.UNDO_WINDOW_MS)
                .commit();
    }

    static void clearTodoUndo(Context c, int appWidgetId) {
        if (appWidgetId <= 0) return;
        sp(c).edit()
                .remove("st_" + appWidgetId + "_undo_id")
                .remove("st_" + appWidgetId + "_undo_at")
                .remove("st_" + appWidgetId + "_undo_exp")
                .commit();
    }

    // ===== 交互状态：#07 学期进度统计模式切换 =====
    static int termMode(Context c, int appWidgetId) {
        if (appWidgetId <= 0) return com.ecut.campus.data.WidgetTermProgress.MODE_TERM;
        return com.ecut.campus.data.WidgetTermProgress.clampMode(
                sp(c).getInt("st_" + appWidgetId + "_term_mode", com.ecut.campus.data.WidgetTermProgress.MODE_TERM));
    }

    static int cycleTermMode(Context c, int appWidgetId) {
        int next = com.ecut.campus.data.WidgetTermProgress.clampMode(termMode(c, appWidgetId) + 1);
        if (appWidgetId > 0) {
            sp(c).edit().putInt("st_" + appWidgetId + "_term_mode", next).commit();
        }
        return next;
    }

    // ===== #03 空闲教室常用收藏教室 =====
    static java.util.Set<String> favoriteRooms(Context c) {
        java.util.Set<String> raw = sp(c).getStringSet("fav_rooms", null);
        return raw == null ? new java.util.LinkedHashSet<>() : new java.util.LinkedHashSet<>(raw);
    }

    static void setFavoriteRooms(Context c, java.util.Set<String> rooms) {
        java.util.Set<String> clean = new java.util.LinkedHashSet<>();
        if (rooms != null) {
            for (String r : rooms) {
                if (r != null && !r.trim().isEmpty()) clean.add(r.trim());
            }
        }
        sp(c).edit().putStringSet("fav_rooms", clean).putLong("ver", System.currentTimeMillis()).apply();
    }

    /** 导出全局小组件样式配置与收藏教室（不含本机实例 ID 与临时交互态），供全量备份使用。 */
    static org.json.JSONObject exportGlobalJson(Context c) throws org.json.JSONException {
        WidgetStyle.Config cfg = loadGlobal(c);
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("hasExplicitStyle", hasExplicitStyle(c));
        o.put("style", cfg.style);
        o.put("followSystem", cfg.followSystem);
        o.put("bgOpacity", cfg.bgOpacity);
        o.put("cornerDp", cfg.cornerDp);
        o.put("transparentTextTone", cfg.transparentTextTone);
        o.put("density", cfg.density);
        o.put("showRoom", cfg.showRoom);
        o.put("showTeacher", cfg.showTeacher);
        o.put("showCourseCode", cfg.showCourseCode);
        o.put("showExams", cfg.showExams);
        o.put("showTodos", cfg.showTodos);
        o.put("hideFinished", cfg.hideFinished);
        o.put("hideSeat", cfg.hideSeat);
        o.put("autoTomorrowEvening", cfg.autoTomorrowEvening);
        o.put("smartPriority", cfg.smartPriority);
        o.put("todoCourseFilter", cfg.todoCourseFilter);
        o.put("toolboxActions", cfg.toolboxActions);
        o.put("freeRoomTarget", cfg.freeRoomTarget);
        o.put("graduationDate", cfg.graduationDate);
        org.json.JSONArray favs = new org.json.JSONArray();
        for (String r : favoriteRooms(c)) favs.put(r);
        o.put("favoriteRooms", favs);
        return o;
    }

    /** 原子恢复全局小组件样式配置与收藏教室（同步 commit，便于恢复失败时一致回滚）。 */
    static boolean restoreGlobalJson(Context c, org.json.JSONObject o) {
        if (c == null || o == null) return true;
        SharedPreferences.Editor ed = sp(c).edit();
        if (o.optBoolean("hasExplicitStyle", true) && o.has("style")) {
            ed.putInt("g_style", WidgetStyle.clampStyle(o.optInt("style", WidgetStyle.STYLE_PAPER_LIGHT)));
        } else if (o.has("hasExplicitStyle") && !o.optBoolean("hasExplicitStyle", true)) {
            ed.remove("g_style");
        }
        if (o.has("followSystem")) ed.putBoolean("g_follow_sys", o.optBoolean("followSystem", true));
        if (o.has("bgOpacity")) ed.putInt("g_opacity", WidgetStyle.clampOpacity(o.optInt("bgOpacity", WidgetStyle.OPACITY_DEFAULT)));
        if (o.has("cornerDp")) ed.putInt("g_corner", WidgetStyle.clampCorner(o.optInt("cornerDp", WidgetStyle.CORNER_DEFAULT)));
        if (o.has("transparentTextTone")) ed.putInt("g_trans_tone", o.optInt("transparentTextTone", WidgetStyle.TEXT_TONE_AUTO));
        if (o.has("density")) ed.putInt("g_density", o.optInt("density", WidgetStyle.DENSITY_NORMAL));
        if (o.has("showRoom")) ed.putBoolean("g_show_room", o.optBoolean("showRoom", true));
        if (o.has("showTeacher")) ed.putBoolean("g_show_teacher", o.optBoolean("showTeacher", false));
        if (o.has("showCourseCode")) ed.putBoolean("g_show_code", o.optBoolean("showCourseCode", false));
        if (o.has("showExams")) ed.putBoolean("g_show_exams", o.optBoolean("showExams", true));
        if (o.has("showTodos")) ed.putBoolean("g_show_todos", o.optBoolean("showTodos", true));
        if (o.has("hideFinished")) ed.putBoolean("g_hide_finished", o.optBoolean("hideFinished", true));
        if (o.has("hideSeat")) ed.putBoolean("g_hide_seat", o.optBoolean("hideSeat", false));
        if (o.has("autoTomorrowEvening")) ed.putBoolean("g_auto_tomorrow", o.optBoolean("autoTomorrowEvening", true));
        if (o.has("smartPriority")) ed.putInt("g_smart_prio", WidgetStyle.clampSmartPriority(o.optInt("smartPriority", WidgetStyle.SMART_PRIO_AUTO)));
        if (o.has("todoCourseFilter")) ed.putString("g_todo_course", o.optString("todoCourseFilter", "").trim());
        if (o.has("toolboxActions")) ed.putString("g_toolbox_acts", o.optString("toolboxActions", com.ecut.campus.data.WidgetToolbox.DEFAULT_CSV).trim());
        if (o.has("freeRoomTarget")) ed.putInt("g_room_target", o.optInt("freeRoomTarget", com.ecut.campus.data.WidgetFreeRoom.TARGET_NOW));
        if (o.has("graduationDate")) ed.putString("g_grad_date", o.optString("graduationDate", "").trim());
        if (o.has("favoriteRooms")) {
            org.json.JSONArray arr = o.optJSONArray("favoriteRooms");
            java.util.Set<String> clean = new java.util.LinkedHashSet<>();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    String r = arr.optString(i, "").trim();
                    if (!r.isEmpty()) clean.add(r);
                }
            }
            ed.putStringSet("fav_rooms", clean);
        }
        ed.putLong("ver", System.currentTimeMillis());
        return ed.commit();
    }

    /** 仅清理各桌面实例的临时交互态（如待办撤销窗口、周偏移、今明偏移），保留用户外观配置。 */
    static void clearTransientStates(Context c) {
        SharedPreferences p = sp(c);
        SharedPreferences.Editor ed = p.edit();
        for (String key : p.getAll().keySet()) {
            if (key != null && key.startsWith("st_")) ed.remove(key);
        }
        ed.putLong("ver", System.currentTimeMillis()).apply();
    }

    /** 清空全部桌面小组件配置、收藏教室与实例状态（供「清空本地数据」调用）。 */
    static void clearAll(Context c) {
        sp(c).edit().clear().apply();
    }
}
