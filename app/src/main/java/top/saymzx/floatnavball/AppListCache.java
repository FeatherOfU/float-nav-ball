package top.saymzx.floatnavball;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/**
 * 可启动应用列表缓存（内存 + 磁盘两级）。
 *
 * 背景：PackageManager.queryIntentActivities 会跨进程枚举设备上全部应用，
 * 手机上几百个应用时耗时明显（侧面板每次打开都扫描会卡 1~2 秒）。
 * 而且进程被 ROM 回收重建后，纯内存缓存会丢失、又变卡。
 *
 * 这里把扫描 + 名称 + 排序结果缓存到 SharedPreferences：
 *  - 内存命中最快；
 *  - 进程重建后从磁盘秒读，不再全量扫描；
 *  - 只有真正安装/卸载应用时才失效重扫。
 */
public final class AppListCache {

    /** 轻量应用条目（不持有 ResolveInfo，便于序列化与进程重建后复用）。 */
    public static final class Entry {
        public final String pkg;
        public final String cls;   // 启动 Activity 类名
        public final String label; // 应用名（扫描时读一次）

        Entry(String pkg, String cls, String label) {
            this.pkg = pkg;
            this.cls = cls;
            this.label = label;
        }
    }

    private static final String PREF_NAME = "app_list_cache";
    private static final String KEY_APPS = "apps_v2"; // v196：v1 缓存把本软件自己滤掉了，换键强制重扫
    private static volatile List<Entry> cached = null;

    private AppListCache() {}

    /** 取应用列表：内存 → 磁盘 → 全量扫描（并回写磁盘）。 */
    public static List<Entry> get(Context ctx) {
        List<Entry> result = cached;
        if (result == null) {
            synchronized (AppListCache.class) {
                result = cached;
                if (result == null) {
                    result = loadFromDisk(ctx);
                    if (result == null) {
                        result = scan(ctx.getApplicationContext());
                        saveToDisk(ctx, result);
                    }
                    cached = result;
                }
            }
        }
        return result;
    }

    /** 使缓存失效（真正安装/卸载应用后调用）：清内存 + 清磁盘。 */
    public static void invalidate(Context ctx) {
        cached = null;
        try {
            sp(ctx).edit().remove(KEY_APPS).apply();
        } catch (Throwable ignored) {
        }
    }

    private static SharedPreferences sp(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    private static List<Entry> loadFromDisk(Context ctx) {
        try {
            String json = sp(ctx).getString(KEY_APPS, null);
            if (json == null || json.isEmpty()) return null;
            JSONArray arr = new JSONArray(json);
            List<Entry> out = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new Entry(o.getString("p"), o.getString("c"), o.getString("l")));
            }
            return out.isEmpty() ? null : out;
        } catch (Throwable t) {
            return null; // 缓存损坏则回退到全量扫描
        }
    }

    private static void saveToDisk(Context ctx, List<Entry> list) {
        try {
            JSONArray arr = new JSONArray();
            for (Entry e : list) {
                JSONObject o = new JSONObject();
                o.put("p", e.pkg);
                o.put("c", e.cls);
                o.put("l", e.label);
                arr.put(o);
            }
            sp(ctx).edit().putString(KEY_APPS, arr.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    private static List<Entry> scan(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> all = pm.queryIntentActivities(intent, 0);
        List<Entry> out = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        for (ResolveInfo ri : all) {
            String pkg = ri.activityInfo.packageName;
            // v196：不再屏蔽本软件自己——主人要能在启动指定应用里选它
            if (pkg == null) continue;
            if (!seen.add(pkg)) continue;
            String label = ri.loadLabel(pm).toString();
            out.add(new Entry(pkg, ri.activityInfo.name, label));
        }
        final java.text.Collator coll = java.text.Collator.getInstance(Locale.getDefault());
        Collections.sort(out, (a, b) -> coll.compare(a.label, b.label));
        return out;
    }
}
