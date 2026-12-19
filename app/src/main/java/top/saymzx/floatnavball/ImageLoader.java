package top.saymzx.floatnavball;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/** 自定义背景图加载 + 缓存（路径 → Bitmap）。图片在选图时已复制到私有目录。 */
public final class ImageLoader {

    /**
     * 解码后的最长边上限。原图可能几千万像素（例如 8000×5258 ≈ 1.68 亿字节），
     * 直接 decode 出来再交给硬件 Canvas 画会抛
     * "Canvas: trying to draw too large(168253920bytes) bitmap" 崩溃（外观页缩略图就是 ImageView 直接画的）。
     * 自定义背景只用来画球/菜单/面板的小区域，2048 足够清晰。
     */
    private static final int MAX_SIDE = 2048;

    private static final Map<String, Bitmap> CACHE = new HashMap<>();

    private ImageLoader() {}

    public static synchronized Bitmap get(String path) {
        if (path == null || path.isEmpty()) return null;
        Bitmap cached = CACHE.get(path);
        if (cached != null && !cached.isRecycled()) return cached;
        File f = new File(path);
        if (!f.exists()) return null;
        try {
            Bitmap bmp = decodeDownsampled(path);
            if (bmp != null) {
                CACHE.put(path, bmp);
                return bmp;
            }
        } catch (Throwable t) {
            Log.w("ImageLoader", "decode fail: " + t.getMessage());
        }
        return null;
    }

    /** 先读尺寸算 inSampleSize，把最长边降到 MAX_SIDE 以内再解码。 */
    private static Bitmap decodeDownsampled(String path) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, bounds);
        int w = bounds.outWidth, h = bounds.outHeight;
        if (w <= 0 || h <= 0) return null;
        int sample = 1;
        while (w / sample > MAX_SIDE || h / sample > MAX_SIDE) sample *= 2;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeFile(path, opts);
    }

    /** 图片变化后清缓存，确保下次读到新图。 */
    public static synchronized void clear(String path) {
        Bitmap b = CACHE.remove(path);
        if (b != null && !b.isRecycled()) b.recycle();
    }

    public static synchronized void clearAll() {
        for (Bitmap b : CACHE.values()) {
            if (b != null && !b.isRecycled()) b.recycle();
        }
        CACHE.clear();
    }
}
