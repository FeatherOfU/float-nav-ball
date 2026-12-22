package top.saymzx.floatnavball;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** #24 操作录制：宏的存取（SharedPreferences 里一段 JSON 数组）。 */
public final class MacroStore {

    private static final String KEY = "touch_macros";
    private static final String GROUP_KEY = "macro_groups";

    private MacroStore() {}

    public static JSONArray load(Context ctx) {
        SharedPreferences sp = Prefs.get(ctx);
        String s = sp.getString(KEY, "[]");
        try {
            return new JSONArray(s);
        } catch (Throwable t) {
            return new JSONArray();
        }
    }

    public static void save(Context ctx, JSONArray arr) {
        Prefs.get(ctx).edit().putString(KEY, arr.toString()).apply();
    }

    public static void add(Context ctx, JSONObject macro) {
        JSONArray arr = load(ctx);
        arr.put(macro);
        save(ctx, arr);
    }

    public static void remove(Context ctx, String id) {
        JSONArray arr = load(ctx);
        JSONArray out = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && !id.equals(o.optString("id"))) out.put(o);
        }
        save(ctx, out);
    }

    public static JSONObject get(Context ctx, String id) {
        JSONArray arr = load(ctx);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) return o;
        }
        return null;
    }

    public static List<JSONObject> list(Context ctx) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray arr = load(ctx);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) out.add(o);
        }
        return out;
    }

    public static void update(Context ctx, JSONObject macro) {
        String id = macro.optString("id");
        JSONArray arr = load(ctx);
        try {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && id.equals(o.optString("id"))) {
                    arr.put(i, macro);
                    break;
                }
            }
        } catch (Throwable ignored) {}
        save(ctx, arr);
    }

    /** 名字，没名字时用「宏」兜底。 */
    public static String name(JSONObject m) {
        String n = m.optString("name", "");
        return n.isEmpty() ? "宏" : n;
    }

    /** 回放次数：1=单次，0=无限循环。 */
    public static int repeat(JSONObject m) {
        int r = m.optInt("repeat", 1);
        return Math.max(0, r);
    }

    /** 循环间隔（毫秒）。 */
    public static long interval(JSONObject m) {
        long v = m.optLong("interval", 300);
        return Math.max(0, v);
    }

    // ---------------- 组合（Group）：有序步骤 = 宏 或 系统动作 ----------------

    public static JSONArray loadGroups(Context ctx) {
        String s = Prefs.get(ctx).getString(GROUP_KEY, "[]");
        try { return new JSONArray(s); } catch (Throwable t) { return new JSONArray(); }
    }

    public static void saveGroups(Context ctx, JSONArray arr) {
        Prefs.get(ctx).edit().putString(GROUP_KEY, arr.toString()).apply();
    }

    public static void addGroup(Context ctx, JSONObject g) {
        JSONArray arr = loadGroups(ctx);
        arr.put(g);
        saveGroups(ctx, arr);
    }

    public static void updateGroup(Context ctx, JSONObject g) {
        String id = g.optString("id");
        JSONArray arr = loadGroups(ctx);
        try {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && id.equals(o.optString("id"))) { arr.put(i, g); break; }
            }
        } catch (Throwable ignored) {}
        saveGroups(ctx, arr);
    }

    public static void removeGroup(Context ctx, String id) {
        JSONArray arr = loadGroups(ctx);
        JSONArray out = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && !id.equals(o.optString("id"))) out.put(o);
        }
        saveGroups(ctx, out);
    }

    public static JSONObject getGroup(Context ctx, String id) {
        JSONArray arr = loadGroups(ctx);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) return o;
        }
        return null;
    }

    public static List<JSONObject> listGroups(Context ctx) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray arr = loadGroups(ctx);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) out.add(o);
        }
        return out;
    }
}
