package top.saymzx.floatnavball;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

/**
 * #24 宏 / 组合 的导入导出数据组装：
 * - 导出组合时把它步骤里引用到的宏、组合（含重复段/条件分支内的递归引用）一起带上
 * - 导入时宏/组合 id 冲突 → 新 id，并递归改所有步骤里的引用
 */
public final class MacroTransfer {

    private MacroTransfer() {}

    /** 收集一个步骤块里所有子步骤数组（steps / then / else）。 */
    private static void collectSubArrays(JSONObject st, ArrayList<JSONArray> out) {
        if (st == null) return;
        String[] keys = {"steps", "then", "else"};
        for (String k : keys) {
            JSONArray a = st.optJSONArray(k);
            if (a != null) out.add(a);
        }
    }

    /** 组装导出 JSON：选中的宏 + 选中的组合（含它们递归引用到的宏和组合）。 */
    public static String buildExport(Context ctx, List<JSONObject> macros, List<JSONObject> groups) {
        try {
            JSONArray marr = new JSONArray();
            HashSet<String> seenMacros = new HashSet<>();
            ArrayList<JSONObject> allGroups = new ArrayList<>();
            HashSet<String> seenGroups = new HashSet<>();
            ArrayDeque<JSONObject> queue = new ArrayDeque<>();
            if (groups != null) {
                for (JSONObject g : groups) {
                    if (g != null && seenGroups.add(g.optString("id"))) {
                        allGroups.add(g);
                        queue.add(g);
                    }
                }
            }
            while (!queue.isEmpty()) {
                JSONArray steps = queue.poll().optJSONArray("steps");
                if (steps == null) continue;
                ArrayDeque<JSONArray> sq = new ArrayDeque<>();
                sq.add(steps);
                while (!sq.isEmpty()) {
                    JSONArray arr = sq.poll();
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject st = arr.optJSONObject(i);
                        if (st == null) continue;
                        ArrayList<JSONArray> subs = new ArrayList<>();
                        collectSubArrays(st, subs);
                        for (JSONArray sub : subs) sq.add(sub);
                        String type = st.optString("type", "macro");
                        if ("group".equals(type)) {
                            JSONObject sub = MacroStore.getGroup(ctx, st.optString("group", ""));
                            if (sub != null && seenGroups.add(sub.optString("id"))) {
                                allGroups.add(sub);
                                queue.add(sub);
                            }
                        } else if ("macro".equals(type)) {
                            String mid = st.optString("macro", "");
                            if (mid.isEmpty() || seenMacros.contains(mid)) continue;
                            JSONObject m = MacroStore.get(ctx, mid);
                            if (m != null) { marr.put(m); seenMacros.add(mid); }
                        }
                    }
                }
            }
            if (macros != null) {
                for (JSONObject m : macros) {
                    String id = m.optString("id");
                    if (seenMacros.add(id)) marr.put(m);
                }
            }
            JSONObject root = new JSONObject();
            root.put("app", "float-nav-ball");
            root.put("type", "macro_export");
            root.put("version", 1);
            root.put("macros", marr);
            if (!allGroups.isEmpty()) {
                JSONArray garr = new JSONArray();
                for (JSONObject g : allGroups) garr.put(g);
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

    private static void remapDeep(JSONObject st, HashMap<String, String> mmap,
                                  HashMap<String, String> gmap) {
        try {
            String mid = st.optString("macro", "");
            if (mmap.containsKey(mid)) st.put("macro", mmap.get(mid));
            if ("group".equals(st.optString("type", "macro"))) {
                String ref = st.optString("group", "");
                if (gmap.containsKey(ref)) st.put("group", gmap.get(ref));
            }
            ArrayList<JSONArray> subs = new ArrayList<>();
            collectSubArrays(st, subs);
            for (JSONArray sub : subs) {
                for (int i = 0; i < sub.length(); i++) {
                    JSONObject c = sub.optJSONObject(i);
                    if (c != null) remapDeep(c, mmap, gmap);
                }
            }
        } catch (Throwable ignored) {}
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
            HashMap<String, String> gmap = new HashMap<>();
            for (int i = 0; i < inGroups.length(); i++) {
                JSONObject g = inGroups.optJSONObject(i);
                if (g == null) continue;
                String oldGid = g.optString("id", "");
                String newGid = oldGid;
                if (newGid.isEmpty() || gids.contains(newGid)) {
                    newGid = "g" + System.currentTimeMillis() + "_" + i;
                    g.put("id", newGid);
                    g.put("name", MacroStore.name(g) + "（导入）");
                }
                if (!oldGid.isEmpty()) gmap.put(oldGid, newGid);
                gids.add(newGid);
                gex.put(g);
                addedG++;
            }
            for (int i = 0; i < inGroups.length(); i++) {
                JSONObject g = inGroups.optJSONObject(i);
                if (g == null) continue;
                JSONArray steps = g.optJSONArray("steps");
                if (steps == null) continue;
                for (int k = 0; k < steps.length(); k++) {
                    JSONObject st = steps.optJSONObject(k);
                    if (st != null) remapDeep(st, map, gmap);
                }
                MacroFormat.ensureSids(steps); // v184：导入的组合补隐藏稳定 ID
            }
            if (addedG > 0) MacroStore.saveGroups(ctx, gex);
        } catch (Throwable ignored) {}
        return new int[]{addedM, addedG};
    }
}
