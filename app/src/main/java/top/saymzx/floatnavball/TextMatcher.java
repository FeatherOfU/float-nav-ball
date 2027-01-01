package top.saymzx.floatnavball;

import android.graphics.Bitmap;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import org.json.JSONObject;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** v215 文字条件：截屏 → 裁条件指定区域（没裁=整屏）→ ML Kit 中文识别，返回识别文本，
 *  调用方判「包含目标文字」即命中。null = 截图通道不可用；抛异常 = 识别异常。
 *  须在后台线程调用（ML Kit 回调走单线程 executor，latch 同步等结果）。 */
final class TextMatcher {

    private static volatile TextRecognizer recognizer;

    private TextMatcher() {}

    /** 识别器进程内只建一次（建 client 较重）。 */
    private static TextRecognizer rec() {
        TextRecognizer r = recognizer;
        if (r == null) {
            synchronized (TextMatcher.class) {
                r = recognizer;
                if (r == null) {
                    r = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
                    recognizer = r;
                }
            }
        }
        return r;
    }

    static String recognizeScreen(JSONObject cond) throws Exception {
        Bitmap screen = TemplateMatcher.captureScreen();
        if (screen == null) {
            // 截图通道偶发拿不到，隔 150ms 重试一次再判失败（同图像条件口径）
            try { Thread.sleep(150); } catch (Throwable ignored) {}
            screen = TemplateMatcher.captureScreen();
        }
        if (screen == null) return null;
        Bitmap crop = null;
        try {
            int rx = cond.optInt("rx", 0), ry = cond.optInt("ry", 0);
            int rw = cond.optInt("rw", 0), rh = cond.optInt("rh", 0);
            if (rw > 8 && rh > 8) {
                int x0 = Math.max(0, Math.min(rx, screen.getWidth() - 1));
                int y0 = Math.max(0, Math.min(ry, screen.getHeight() - 1));
                int w = Math.min(rw, screen.getWidth() - x0);
                int h = Math.min(rh, screen.getHeight() - y0);
                crop = Bitmap.createBitmap(screen, x0, y0, w, h);
            }
            InputImage img = InputImage.fromBitmap(crop != null ? crop : screen, 0);
            final CountDownLatch latch = new CountDownLatch(1);
            final String[] out = new String[1];
            final Exception[] err = new Exception[1];
            ExecutorService one = Executors.newSingleThreadExecutor();
            try {
                rec().process(img)
                        .addOnSuccessListener(one, t -> { out[0] = t.getText(); latch.countDown(); })
                        .addOnFailureListener(one, e -> { err[0] = e; latch.countDown(); });
                if (!latch.await(8, TimeUnit.SECONDS)) throw new Exception("ocr timeout");
            } finally {
                one.shutdown();
            }
            if (err[0] != null) throw err[0];
            return out[0] == null ? "" : out[0];
        } finally {
            if (crop != null) crop.recycle();
            screen.recycle();
        }
    }
}