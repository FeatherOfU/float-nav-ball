package top.saymzx.floatnavball;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

/**
 * #24 宏 / 组合 的导入导出数据组装：
 * - 导出组合时把它步骤里引用到的宏一起带上（macros + groups 同一文件）
 * - 导入时宏 id 冲突 → 新 id，并改组合里对应的引用；组合 id 冲突 → 新 id + 名字加（导入）
 */
public final class MacroTransfer {

    private MacroTransfer() {}

    /** 组装导出 JSON：选中的宏 + 选中的组合（含它们引用的宏）。 */
    public static String buildExport(Context ctx, List<JSONObject> macros, List<JSONObject> groups) {
        try {
            JSONArray marr = new JSONArray();
            HashSet<String> seen = new HashSet<>();
            if (macros != null) {
                for (JSONObject m : macros) {
                    String id = m.optString("id");
                    if (seen.add(id)) marr.put(m);
                }
            }
            if (groups != null) {
                for (JSONObject g : groups) {
                    JSONArray steps = g.optJSONArray("steps");
                    if (steps == null) continue;
                    for (int i = 0; i < steps.length(); i++) {
                        JSONObject st = steps.optJSONObject(i);
                        if (st == null || !"macro".equals(st.optString("type", "macro"))) continue;
                        String mid = st.optString("macro", "");
                        if (mid.isEmpty() || seen.contains(mid)) continue;
                        JSONObject m = MacroStore.get(ctx, mid);
                        if (m != null) { marr.put(m); seen.add(mid); }
                    }
                }
            }
            JSONObject root = new JSONObject();
            root.put("app", "float-nav-ball");
            root.put("type", "macro_export");
            root.put("version", 1);
            root.put("macros", marr);
            if (groups != null && groups.size() > 0) {
                JSONArray garr = new JSONArray();
                for (JSONObject g : groups) garr.put(g);
                root.put("groups", garr);
            }
            return root.toString(1);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 解析导入文件，返回 {macros, groups} 两个数组（没有就是空数组）。 */
    public static JSONArray[] parse(String text) throws Exception {
        text = text.trim();
        if (text.startsWith("\uFEFF")) text = text.substring(1).trim();
        JSONArray macros = null, groups = null;
        if (text.startsWith("[")) {
            macros = new JSONArray(text);
        } else {
            JSONObject root = new JSONObject(text);
            macros = root.optJSONArray("macros");
            groups = root.optJSONArray("groups");
        }
        return new JSONArray[]{macros == null ? new JSONArray() : macros,
                groups == null ? new JSONArray() : groups};
    }

    /** 导入：返回 {新增宏数, 新增组合数}。 */
    public static int[] importInto(Context ctx, JSONArray inMacros, JSONArray inGroups) {
        int addedM = 0, addedG = 0;
        try {
            JSONArray existing = MacroStore.load(ctx);
            HashSet<String> ids = new HashSet<>();
            for (int i = 0; i < existing.length(); i++) {
                JSONObject o = existing.optJSONObject(i);
                if (o != null) ids.add(o.optString("id"));
            }
            HashMap<String, String> map = new HashMap<>();
            for (int i = 0; i < inMacros.length(); i++) {
                JSONObject m = inMacros.optJSONObject(i);
                if (m == null) continue;
                String oldId = m.optString("id", "");
                String newId = oldId;
                if (newId.isEmpty() || ids.contains(newId)) {
                    newId = "m" + System.currentTimeMillis() + "_" + i;
                    m.put("id", newId);
                    m.put("name", MacroStore.name(m) + "（导入）");
                }
                if (!oldId.isEmpty()) map.put(oldId, newId);
                ids.add(newId);
                if (!m.has("repeat")) m.put("repeat", 1);
                if (!m.has("interval")) m.put("interval", 300);
                existing.put(m);
                addedM++;
            }
            if (addedM > 0) MacroStore.save(ctx, existing);

            JSONArray gex = MacroStore.loadGroups(ctx);
            HashSet<String> gids = new HashSet<>();
            for (int i = 0; i < gex.length(); i++) {
                JSONObject o = gex.optJSONObject(i);
                if (o != null) gids.add(o.optString("id"));
            }
            for (int i = 0; i < inGroups.length(); i++) {
                JSONObject g = inGroups.optJSONObject(i);
                if (g == null) continue;
                JSONArray steps = g.optJSONArray("steps");
                if (steps != null) {
                    for (int k = 0; k < steps.length(); k++) {
                        JSONObject st = steps.optJSONObject(k);
                        if (st == null) continue;
                        String mid = st.optString("macro", "");
                        if (map.containsKey(mid)) st.put("macro", map.get(mid));
                    }
                }
                String gid = g.optString("id", "");
                if (gid.isEmpty() || gids.contains(gid)) {
                    gid = "g" + System.currentTimeMillis() + "_" + i;
                    g.put("id", gid);
                    g.put("name", MacroStore.name(g) + "（导入）");
                }
                gids.add(gid);
                gex.put(g);
                addedG++;
            }
            if (addedG > 0) MacroStore.saveGroups(ctx, gex);
        } catch (Throwable ignored) {}
        return new int[]{addedM, addedG};
    }
}
