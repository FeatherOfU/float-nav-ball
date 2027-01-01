package top.saymzx.floatnavball;

import android.graphics.Bitmap;
import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;

/**
 * v175 图像模板匹配条件：零依赖纯 Java。
 * 截图走 Shizuku 一次性命令（screencap -p | base64，不弹框）；
 * 匹配 = 屏幕与模板同比例降采样到灰度图后滑窗绝对差，相似度 = 1 - 平均差。
 */
final class TemplateMatcher {

    private TemplateMatcher() {}

    /** Shizuku 一次性截屏；不可用或失败返回 null。调用方须在后台线程。 */
    static Bitmap captureScreen() {
        try {
            if (!ShizukuShell.available()) return null;
            String b64 = ShizukuShell.exec("screencap -p | base64", 8000);
            if (b64 == null) return null;
            byte[] png = Base64.decode(b64.replaceAll("\\s", ""), Base64.DEFAULT);
            if (png.length < 100) return null;
            return android.graphics.BitmapFactory.decodeByteArray(png, 0, png.length);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 把裁切区域存进条件：降采样到长边 ≤96 后 base64，原尺寸记下来供匹配算比例。 */
    static void storeTemplate(JSONObject cond, Bitmap crop) {
        int w = crop.getWidth(), h = crop.getHeight();
        int longest = Math.max(w, h);
        float scale = longest > 96 ? 96f / longest : 1f;
        Bitmap small = Bitmap.createScaledBitmap(crop,
                Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)), true);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        small.compress(Bitmap.CompressFormat.PNG, 80, bos);
        try {
            cond.put("tpl", Base64.encodeToString(bos.toByteArray(), Base64.DEFAULT));
            cond.put("tw", w);
            cond.put("th", h);
            if (!cond.has("thr")) cond.put("thr", 80);
        } catch (Throwable ignored) {}
        if (small != crop) small.recycle();
    }

    static boolean hasTemplate(JSONObject cond) {
        return cond != null && !cond.optString("tpl", "").isEmpty();
    }

    /** 截屏 + 匹配，返回相似度 0-100；-1 = 截屏拿不到；-2 = 匹配过程异常（调用方按条件不成立并记原因）。 */
    static int matchScreen(JSONObject cond) {
        Bitmap screen = captureScreen();
        if (screen == null) {
            // v188：截图通道偶发拿不到，隔 150ms 重试一次再判失败
            try { Thread.sleep(150); } catch (Throwable ignored) {}
            screen = captureScreen();
        }
        if (screen == null) return -1;
        try {
            return similarity(screen, cond);
        } finally {
            screen.recycle();
        }
    }

    /**
     * 相似度 0-100。两级搜索：粗（低分辨率灰度滑窗，带模糊容忍错位）定位最佳块，
     * 精（全分辨率最佳位置 ±3px，裁块重采样回模板尺寸比对）出分。
     * v182 修比例 bug：旧版把存储模板（≤96）按屏幕除数再缩，模板在屏幕上比实际图标小一截，
     * 同界面匹配也上不去分。现在粗搜索模板长边统一缩到 24，精搜索用原尺寸重采样。
     */
    static int similarity(Bitmap screen, JSONObject cond) {
        Bitmap t = null, s = null, ts = null;
        try {
            byte[] tpl = Base64.decode(cond.optString("tpl", ""), Base64.DEFAULT);
            t = android.graphics.BitmapFactory.decodeByteArray(tpl, 0, tpl.length);
            if (t == null) return -2;
            int L0 = Math.max(1, Math.max(cond.optInt("tw", t.getWidth()), cond.optInt("th", t.getHeight())));

            // 粗搜索：模板长边缩到约 24px，屏幕同比例缩，滑窗取最小平均差
            int d = Math.max(2, Math.round((float) L0 / 24f));
            int sw0 = screen.getWidth() / d, sh0 = screen.getHeight() / d;
            if ((long) sw0 * sh0 > 300000) {
                d = Math.max(d, (int) Math.ceil(d * Math.sqrt(sw0 * (double) sh0 / 300000)));
            }
            int sw = Math.max(2, screen.getWidth() / d);
            int sh = Math.max(2, screen.getHeight() / d);
            float tf = 24f / Math.max(t.getWidth(), t.getHeight());
            int tw = Math.max(2, Math.round(t.getWidth() * tf));
            int th = Math.max(2, Math.round(t.getHeight() * tf));
            s = Bitmap.createScaledBitmap(screen, sw, sh, true);
            ts = Bitmap.createScaledBitmap(t, tw, th, true);
            int[] sg = blur(gray(s), sw, sh);
            int[] tg = blur(gray(ts), tw, th);
            long best = Long.MAX_VALUE;
            int bx = 0, by = 0;
            for (int y = 0; y + th <= sh; y++) {
                for (int x = 0; x + tw <= sw; x++) {
                    long sum = 0;
                    for (int j = 0; j < th; j++) {
                        int rowOff = (y + j) * sw + x;
                        int tOff = j * tw;
                        for (int i = 0; i < tw; i++) {
                            int v = sg[rowOff + i] - tg[tOff + i];
                            sum += v < 0 ? -v : v;
                        }
                    }
                    if (sum < best) { best = sum; bx = x; by = y; }
                }
            }

            // 精搜索：粗最佳位置全分辨率 ±3px，裁块重采样到模板尺寸比对，取最优
            // 还原系数 = 原尺寸 / 存储模板长边（v183 修：之前误用 L0/原宽，裁块尺寸不对）
            float back = (float) L0 / Math.max(t.getWidth(), t.getHeight());
            int fw = clamp(Math.round(t.getWidth() * back), 1, screen.getWidth());
            int fh = clamp(Math.round(t.getHeight() * back), 1, screen.getHeight());
            int cx = bx * d, cy = by * d;
            long minFull = Long.MAX_VALUE;
            for (int dy = -3; dy <= 3; dy++) {
                for (int dx = -3; dx <= 3; dx++) {
                    int x0 = clamp(cx + dx, 0, screen.getWidth() - fw);
                    int y0 = clamp(cy + dy, 0, screen.getHeight() - fh);
                    Bitmap crop = Bitmap.createBitmap(screen, x0, y0, fw, fh);
                    Bitmap rc = Bitmap.createScaledBitmap(crop, t.getWidth(), t.getHeight(), true);
                    crop.recycle();
                    long sum = mad(rc, t);
                    rc.recycle();
                    if (sum < minFull) minFull = sum;
                }
            }
            long n = (long) t.getWidth() * t.getHeight() * 255;
            return (int) Math.round((1.0 - (minFull / (double) n)) * 100);
        } catch (Throwable e) {
            return -2;
        } finally {
            if (t != null) t.recycle();
            if (s != null) s.recycle();
            if (ts != null) ts.recycle();
        }
    }

    /** 两灰度图的平均绝对差和。 */
    private static long mad(Bitmap a, Bitmap b) {
        int w = a.getWidth(), h = a.getHeight();
        int[] pa = new int[w * h], pb = new int[w * h];
        a.getPixels(pa, 0, w, 0, 0, w, h);
        b.getPixels(pb, 0, w, 0, 0, w, h);
        long sum = 0;
        for (int i = 0; i < pa.length; i++) {
            int ca = pa[i], cb = pb[i];
            int ga = (77 * ((ca >> 16) & 255) + 150 * ((ca >> 8) & 255) + 29 * (ca & 255)) >> 8;
            int gb = (77 * ((cb >> 16) & 255) + 150 * ((cb >> 8) & 255) + 29 * (cb & 255)) >> 8;
            int v = ga - gb;
            sum += v < 0 ? -v : v;
        }
        return sum;
    }

    /** 3×3 盒模糊：让滑窗对一像素级错位不敏感。 */
    private static int[] blur(int[] g, int w, int h) {
        int[] o = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int sum = 0, cnt = 0;
                for (int j = -1; j <= 1; j++) {
                    for (int i = -1; i <= 1; i++) {
                        int yy = y + j, xx = x + i;
                        if (yy < 0 || yy >= h || xx < 0 || xx >= w) continue;
                        sum += g[yy * w + xx];
                        cnt++;
                    }
                }
                o[y * w + x] = sum / cnt;
            }
        }
        return o;
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    private static int[] gray(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        int[] g = new int[w * h];
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            g[i] = (77 * ((c >> 16) & 255) + 150 * ((c >> 8) & 255) + 29 * (c & 255)) >> 8;
        }
        return g;
    }
}
