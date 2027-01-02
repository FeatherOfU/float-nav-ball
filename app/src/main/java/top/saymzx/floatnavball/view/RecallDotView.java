package top.saymzx.floatnavball.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewOutlineProvider;

import top.saymzx.floatnavball.ImageLoader;
import top.saymzx.floatnavball.Prefs;

/**
 * 召回点：纯色 或 自定义背景图（中心裁切）。
 * 幽灵级存在感，View 本身是较大隐形触摸区，点按/上滑唤回球。
 */
public class RecallDotView extends View {

    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint imagePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int dotColor = 0xFFB0B4BA;
    private float dotAlpha = 0.30f;
    private float sizeDp = 12f;
    private int mode = Prefs.MODE_SOLID;
    private String imagePath;
    private boolean shadowOn = false;

    public RecallDotView(Context context) { super(context); }
    public RecallDotView(Context context, AttributeSet attrs) { super(context, attrs); }

    public void setDotStyle(int color, float alpha, float sizeDp) {
        this.dotColor = color;
        this.dotAlpha = alpha;
        this.sizeDp = sizeDp;
        invalidate();
    }

    public void setMode(int mode) { this.mode = mode; invalidate(); }
    public void setImagePath(String path) { this.imagePath = path; invalidate(); }

    /** v156 阴影开关；v289 改手动 shadow layer：系统 elevation 投影不跟点透明度淡出，
     *  低透明时点几乎看不见只剩灰光圈；手动层浓度随 dotAlpha 缩放，点和阴影同进退。 */
    public void setShadowElevation(boolean on) {
        if (shadowOn == on) return;
        shadowOn = on;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cx = w / 2f, cy = h / 2f;
        float r = Math.max(dp(2f), dp(sizeDp / 2f));
        int alpha = Math.max(0, Math.min(255, (int) (dotAlpha * 255)));
        // 手动阴影层：浓度随点透明度缩放（点淡阴影也淡），严格点形
        if (shadowOn) {
            float f = Math.min(1f, dotAlpha / 0.6f);
            int sa = (int) (0x40 * f) << 24;
            dotPaint.setShadowLayer(dp(5f), 0f, dp(1f), sa);
            imagePaint.setShadowLayer(dp(5f), 0f, dp(1f), sa);
        } else {
            dotPaint.setShadowLayer(0f, 0f, 0f, 0);
            imagePaint.setShadowLayer(0f, 0f, 0f, 0);
        }

        boolean imageOk = false;
        if (mode == Prefs.MODE_IMAGE) {
            android.graphics.Bitmap bmp = ImageLoader.get(imagePath);
            if (bmp != null) {
                imagePaint.setShader(CropShader.forCircle(bmp, cx, cy, r));
                imagePaint.setAlpha(alpha);
                canvas.drawCircle(cx, cy, r, imagePaint);
                imageOk = true;
            }
        }
        if (!imageOk) {
            dotPaint.setColor(dotColor);
            dotPaint.setAlpha(alpha);
            canvas.drawCircle(cx, cy, r, dotPaint);
        }
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}
