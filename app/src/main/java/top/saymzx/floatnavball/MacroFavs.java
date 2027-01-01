package top.saymzx.floatnavball;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** v201 操作收藏夹：宏和组合都能收藏；独立存储，不碰宏/组合数据本身（旧数据兼容不受影响）。 */
public final class MacroFavs {

    public static final String KIND_MACRO = "m";
    public static final String KIND_GROUP = "g";

    public static final class Fav {
        public final String kind;
        public final String id;
        public final String name;
        public final JSONObject src; // 来源对象；已删除为 null
        public final long t; // 添加时间戳（毫秒）；旧数据无 t=0

        Fav(String kind, String id, String name, JSONObject src, long t) {
            this.kind = kind;
            this.id = id;
            this.name = name;
            this.src = src;
            this.t = t;
        }
    }

    private static final String PREFS = "macro_favs";
    private static final String KEY = "favs_v1";

    private MacroFavs() {}

    public static List<Fav> list(Context ctx) {
        List<Fav> out = new ArrayList<>();
        try {
            JSONArray arr = raw(ctx);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String kind = o.optString("k", KIND_MACRO);
                String id = o.optString("id", "");
                if (id.isEmpty()) continue;
                JSONObject src = KIND_GROUP.equals(kind)
                        ? MacroStore.getGroup(ctx, id) : MacroStore.get(ctx, id);
                String name = src != null ? MacroStore.name(src)
                        : ctx.getString(KIND_GROUP.equals(kind)
                                ? R.string.macro_group_deleted_group : R.string.macro_group_deleted_macro);
                out.add(new Fav(kind, id, name, src, o.optLong("t", 0L)));
            }
        } catch (Throwable ignored) {}
        // v213：组合在前、宏在后；各自按添加时间旧→新（新加的沉底）；同时间戳保持存储序（稳定排序）
        java.util.Collections.sort(out, (a, b) -> {
            if (a.kind.equals(b.kind)) return Long.compare(a.t, b.t);
            return KIND_GROUP.equals(a.kind) ? -1 : 1;
        });
        return out;
    }

    public static boolean isFav(Context ctx, String kind, String id) {
        for (Fav f : list(ctx)) if (f.kind.equals(kind) && f.id.equals(id)) return true;
        return false;
    }

    /** 加收藏；已存在不重复加。返回 true=新加了。 */
    public static boolean add(Context ctx, String kind, String id) {
        try {
            JSONArray arr = raw(ctx);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && kind.equals(o.optString("k")) && id.equals(o.optString("id"))) return false;
            }
            JSONObject o = new JSONObject();
            o.put("k", kind);
            o.put("id", id);
            o.put("t", System.currentTimeMillis());
            arr.put(o);
            save(ctx, arr);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void remove(Context ctx, String kind, String id) {
        try {
            JSONArray arr = raw(ctx);
            JSONArray out = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && kind.equals(o.optString("k")) && id.equals(o.optString("id"))) continue;
                out.put(o);
            }
            save(ctx, out);
        } catch (Throwable ignored) {}
    }

    private static JSONArray raw(Context ctx) {
        try {
            String s = sp(ctx).getString(KEY, null);
            if (s != null) return new JSONArray(s);
        } catch (Throwable ignored) {}
        return new JSONArray();
    }

    private static void save(Context ctx, JSONArray arr) {
        sp(ctx).edit().putString(KEY, arr.toString()).apply();
    }

    private static SharedPreferences sp(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}