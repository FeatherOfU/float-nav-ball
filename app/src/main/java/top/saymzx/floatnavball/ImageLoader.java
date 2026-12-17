package top.saymzx.floatnavball;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/** 自定义背景图加载 + 缓存（路径 → Bitmap）。图片在选图时已复制到私有目录。 */
public final class ImageLoader {

    private static final Map<String, Bitmap> CACHE = new HashMap<>();

    private ImageLoader() {}

    public static synchronized Bitmap get(String path) {
        if (path == null || path.isEmpty()) return null;
        Bitmap cached = CACHE.get(path);
        if (cached != null && !cached.isRecycled()) return cached;
        File f = new File(path);
        if (!f.exists()) return null;
        try {
            Bitmap bmp = BitmapFactory.decodeFile(path);
            if (bmp != null) {
                CACHE.put(path, bmp);
                return bmp;
            }
        } catch (Throwable t) {
            Log.w("ImageLoader", "decode fail: " + t.getMessage());
        }
        return null;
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
