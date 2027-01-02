package top.saymzx.floatnavball;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 查询 GitHub latest release，与当前版本比较。网络失败按约定不做兜底（回调 null）。 */
public final class UpdateChecker {

    private static final String API = "https://api.github.com/repos/FeatherOfU/float-nav-ball/releases/latest";
    private static final ExecutorService POOL = Executors.newSingleThreadExecutor();

    public interface Callback {
        /** @param latestTag 最新版本号（如 v1.9.0），无更新返回当前版本；失败返回 null。
         *  @param apkUrl 最新 release 的 APK 下载地址，找不到为 null。 */
        void onResult(String latestTag, boolean hasUpdate, String apkUrl);
    }

    public static void check(String currentVersion, Callback cb) {
        POOL.execute(() -> {
            String tag = null, apkUrl = null;
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(API).openConnection();
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("User-Agent", "float-nav-ball");
                int code = conn.getResponseCode();
                if (code == 200) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    br.close();
                    JSONObject obj = new JSONObject(sb.toString());
                    tag = obj.optString("tag_name", "");
                    // v245：按设备 ABI 选包（发布改成四架构分包后不能盲取第一个）；
                    // 匹配不上退 arm64，再退第一个 .apk（兼容旧版单包命名）
                    JSONArray assets = obj.optJSONArray("assets");
                    if (assets != null) {
                        for (String abi : android.os.Build.SUPPORTED_ABIS) {
                            if (abi == null || abi.isEmpty()) continue;
                            apkUrl = findAsset(assets, "-" + abi + ".apk");
                            if (apkUrl != null) break;
                        }
                        if (apkUrl == null) apkUrl = findAsset(assets, "-arm64-v8a.apk");
                        if (apkUrl == null) apkUrl = findAsset(assets, ".apk");
                    }
                }
                conn.disconnect();
            } catch (Throwable ignored) {
                tag = null; apkUrl = null; // 网络失败：按约定不兜底
            }
            final String result = tag;
            final String url = apkUrl;
            boolean hasUpdate = result != null && !result.isEmpty()
                    && compare(result, currentVersion) > 0;
            final boolean finalHas = hasUpdate;
            new Handler(Looper.getMainLooper()).post(() -> cb.onResult(result, finalHas, url));
        });
    }

    private static String findAsset(JSONArray assets, String suffix) {
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.optJSONObject(i);
            if (a == null) continue;
            String name = a.optString("name", "");
            if (name.toLowerCase().endsWith(suffix)) {
                String u = a.optString("browser_download_url", "");
                if (!u.isEmpty()) return u;
            }
        }
        return null;
    }

    /** 比较版本串（忽略前导 v，按 . 分段数值比较）。a>b 返回正数，a==b 返回 0。 */
    private static int compare(String a, String b) {
        int[] aa = parse(a), bb = parse(b);
        int n = Math.max(aa.length, bb.length);
        for (int i = 0; i < n; i++) {
            int x = i < aa.length ? aa[i] : 0;
            int y = i < bb.length ? bb[i] : 0;
            if (x != y) return x > y ? 1 : -1;
        }
        return 0;
    }

    private static int[] parse(String s) {
        if (s == null) return new int[0];
        String t = s.trim();
        if (t.startsWith("v") || t.startsWith("V")) t = t.substring(1);
        // 去掉可能的 pre-release 后缀（如 -beta）
        int dash = t.indexOf('-');
        if (dash > 0) t = t.substring(0, dash);
        String[] parts = t.split("\\.");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try { out[i] = Integer.parseInt(parts[i].trim()); }
            catch (Throwable e) { out[i] = 0; }
        }
        return out;
    }
}
