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
         *  @param apkUrl 最新 release 的 APK 下载地址，找不到为 null。
         *  @param error 失败原因简述（成功为 null），供 UI 提示定位（v300）。 */
        void onResult(String latestTag, boolean hasUpdate, String apkUrl, String error);
    }

    public static void check(String currentVersion, Callback cb) {
        POOL.execute(() -> {
            String tag = null, apkUrl = null, error = null;
            // v300：重试一次 + 超时放宽到 10s：代理/弱网下单次请求易超时误报失败
            for (int attempt = 0; attempt < 2 && tag == null; attempt++) {
                try {
                    HttpURLConnection conn = (HttpURLConnection) new URL(API).openConnection();
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(10000);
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
                    } else {
                        error = "HTTP " + code;
                    }
                    conn.disconnect();
                } catch (Throwable t) {
                    tag = null; apkUrl = null; // 网络失败：按约定不兜底
                    error = t.getClass().getSimpleName();
                    android.util.Log.i("FNBDBG", "update check fail: " + error);
                }
            }
            // v301：API 被拒（代理出口 IP 403/限流/超时）时退 releases.atom 兜底通道
            if (tag == null) {
                String[] fb = atomFallback();
                if (fb != null) {
                    tag = fb[0];
                    apkUrl = fb[1];
                    error = null;
                    android.util.Log.i("FNBDBG", "update via atom fallback: " + tag);
                }
            }
            final String result = tag;
            final String url = apkUrl;
            final String err = error;
            boolean hasUpdate = result != null && !result.isEmpty()
                    && compare(result, currentVersion) > 0;
            final boolean finalHas = hasUpdate;
            new Handler(Looper.getMainLooper()).post(() -> cb.onResult(result, finalHas, url, err));
        });
    }

    private static final String ATOM =
            "https://github.com/FeatherOfU/float-nav-ball/releases.atom";
    private static final String DL_BASE =
            "https://github.com/FeatherOfU/float-nav-ball/releases/download/";

    /** releases.atom 兜底：取最新 entry 的 tag，包地址按命名约定拼 + HEAD 验 ABI 存在。
     *  atom 走 github.com 网页域，与 API 的限流/拦截待遇不同（代理下 API 403 时仍可能通）。 */
    private static String[] atomFallback() {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(ATOM).openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", "float-nav-ball");
            if (conn.getResponseCode() != 200) {
                conn.disconnect();
                return null;
            }
            BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            conn.disconnect();
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("releases/tag/([^\"]+)").matcher(sb.toString());
            String tag = m.find() ? m.group(1) : null;
            if (tag == null || tag.isEmpty()) return null;
            String url = null;
            for (String abi : android.os.Build.SUPPORTED_ABIS) {
                if (abi == null || abi.isEmpty()) continue;
                String u = DL_BASE + tag + "/float-nav-ball-" + tag + "-" + abi + ".apk";
                if (headOk(u)) {
                    url = u;
                    break;
                }
            }
            if (url == null) url = DL_BASE + tag + "/float-nav-ball-" + tag + "-arm64-v8a.apk";
            return new String[]{tag, url};
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean headOk(String u) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setRequestMethod("HEAD");
            c.setConnectTimeout(5000);
            c.setReadTimeout(5000);
            c.setRequestProperty("User-Agent", "float-nav-ball");
            int code = c.getResponseCode();
            c.disconnect();
            return code == 200;
        } catch (Throwable ignored) {
            return false;
        }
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
