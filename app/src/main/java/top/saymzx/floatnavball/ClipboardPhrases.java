package top.saymzx.floatnavball;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** #39 预设短语库：名称 + 文本存 SharedPreferences 的 JSON 数组，绑定只存短语 id。 */
public final class ClipboardPhrases {

    private static final String KEY = "clipboard_phrases";

    private ClipboardPhrases() {}

    public static JSONArray load(Context ctx) {
        SharedPreferences sp = Prefs.get(ctx);
        try {
            return new JSONArray(sp.getString(KEY, "[]"));
        } catch (Throwable t) {
            return new JSONArray();
        }
    }

    public static void save(Context ctx, JSONArray arr) {
        Prefs.get(ctx).edit().putString(KEY, arr.toString()).apply();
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

    public static JSONObject get(Context ctx, String id) {
        if (id == null || id.isEmpty()) return null;
        for (JSONObject o : list(ctx)) {
            if (id.equals(o.optString("id"))) return o;
        }
        return null;
    }

    /** 新增或更新一条短语；id 为空则新建。 */
    public static void savePhrase(Context ctx, String id, String name, String text) {
        try {
            JSONArray arr = load(ctx);
            String useId = (id == null || id.isEmpty()) ? UUID.randomUUID().toString() : id;
            JSONObject o = new JSONObject();
            o.put("id", useId);
            o.put("name", name == null ? "" : name);
            o.put("text", text == null ? "" : text);
            boolean replaced = false;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject old = arr.optJSONObject(i);
                if (old != null && useId.equals(old.optString("id"))) {
                    arr.put(i, o);
                    replaced = true;
                    break;
                }
            }
            if (!replaced) arr.put(o);
            save(ctx, arr);
        } catch (Throwable ignored) {}
    }

    public static void delete(Context ctx, String id) {
        JSONArray arr = load(ctx);
        JSONArray out = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && !id.equals(o.optString("id"))) out.put(o);
        }
        save(ctx, out);
    }
}
