package top.saymzx.floatnavball;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/**
 * 可启动应用列表缓存。
 *
 * 背景：PackageManager.queryIntentActivities 会跨进程枚举设备上全部应用，
 * 手机上几百个应用时耗时明显（侧面板每次打开都扫描会卡 1~2 秒）。
 * 这里把扫描 + 读取名称 + 排序的结果缓存起来，进程内复用；
 * 系统安装/卸载应用时通过 invalidate() 使缓存失效，下次按需重扫。
 */
public final class AppListCache {

    /** 缓存条目：ResolveInfo + 预先加载好的应用名，避免排序时反复 loadLabel。 */
    public static final class Entry {
        public final ResolveInfo info;
        public final String label;

        Entry(ResolveInfo info, String label) {
            this.info = info;
            this.label = label;
        }
    }

    private static volatile List<Entry> cached = null;

    private AppListCache() {}

    /**
     * 取可启动应用列表（包名去重、排除自身、按名称排序）。
     * 命中缓存直接返回；否则扫描一次并缓存。
     */
    public static List<Entry> get(Context ctx) {
        List<Entry> result = cached;
        if (result == null) {
            synchronized (AppListCache.class) {
                result = cached;
                if (result == null) {
                    result = scan(ctx.getApplicationContext());
                    cached = result;
                }
            }
        }
        return result;
    }

    /** 使缓存失效（安装/卸载应用后调用）。 */
    public static void invalidate() {
        cached = null;
    }

    private static List<Entry> scan(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> all = pm.queryIntentActivities(intent, 0);
        List<Entry> out = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        for (ResolveInfo ri : all) {
            String pkg = ri.activityInfo.packageName;
            if (pkg == null || pkg.startsWith("top.saymzx.floatnavball")) continue;
            if (!seen.add(pkg)) continue;
            // 名称只加载一次并随条目缓存，避免每次排序都 loadLabel
            String label = ri.loadLabel(pm).toString();
            out.add(new Entry(ri, label));
        }
        final java.text.Collator coll = java.text.Collator.getInstance(Locale.getDefault());
        Collections.sort(out, (a, b) -> coll.compare(a.label, b.label));
        return out;
    }
}
