package top.saymzx.floatnavball;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** 更新下载源探测链（v302）：关于页跳浏览器前决定交给浏览器哪个地址。
 *  候选序：自定义镜像前缀 &gt; 内置镜像 &gt; 直连；并发探测（各 3s 超时），全部结束后
 *  按候选序取第一个通的；全不通=直连（宁可慢不可断）。并发保证最坏延迟=单次超时，
 *  不随候选数累加。v299 起下载交浏览器自带下载器，本类只负责选地址。 */
public final class DownloadHelper {

    /** 内置候选镜像前缀（按序探测）；公共镜像可用性会变，以设备侧探测结果为准。 */
    private static final String[] MIRROR_PREFIXES = {
            "https://gh-proxy.com/",
            "https://mirror.ghproxy.com/",
            "https://github.moeyy.xyz/",
    };

    public interface PickedCallback {
        void onPicked(String url);
    }

    private DownloadHelper() {}

    /** 并发探测候选链，回主线程回调选中的地址。 */
    public static void probeAndPick(final Context ctx, final String url,
                                    final PickedCallback cb) {
        final Context app = ctx.getApplicationContext();
        Executors.newSingleThreadExecutor().execute(() -> {
            List<String> candidates = new ArrayList<>();
            String prefix = Prefs.getDlMirrorPrefix(app);
            if (!prefix.isEmpty()) candidates.add(withSlash(prefix) + url);
            for (String m : MIRROR_PREFIXES) candidates.add(m + url);
            candidates.add(url);
            final boolean[] ok = new boolean[candidates.size()];
            ExecutorService pool = Executors.newFixedThreadPool(candidates.size());
            List<Future<?>> fs = new ArrayList<>();
            for (int i = 0; i < candidates.size(); i++) {
                final int idx = i;
                final String c = candidates.get(i);
                fs.add(pool.submit(() -> ok[idx] = probe(c)));
            }
            for (Future<?> f : fs) {
                try {
                    f.get();
                } catch (Throwable ignored) {
                }
            }
            pool.shutdown();
            String chosen = url;
            for (int i = 0; i < candidates.size(); i++) {
                if (ok[i]) {
                    chosen = candidates.get(i);
                    break;
                }
            }
            final String finalChosen = chosen;
            android.util.Log.i("FNBDBG", "dl probe chosen=" + finalChosen);
            new Handler(Looper.getMainLooper()).post(() -> cb.onPicked(finalChosen));
        });
    }

    private static boolean probe(String u) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(u).openConnection();
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(3000);
            conn.setRequestProperty("Range", "bytes=0-1023");
            conn.setRequestProperty("User-Agent", "float-nav-ball");
            int code = conn.getResponseCode();
            conn.disconnect();
            return code >= 200 && code < 400;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String withSlash(String prefix) {
        return prefix.endsWith("/") ? prefix : prefix + "/";
    }
}