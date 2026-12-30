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

    /** v156 阴影：outline 圆 = 点圆 + 系统 elevation 投影。窗本是大隐形触摸区，
     *  画布富余、零新增死区（背景 oval 会跟窗走不对，故用 outline provider）。 */
    public void setShadowElevation(boolean on) {
        if (on) {
            setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View v, Outline out) {
                    float w = v.getWidth(), h = v.getHeight();
                    float r = Math.max(dp(2f), dp(sizeDp / 2f));
                    out.setOval((int) (w / 2f - r), (int) (h / 2f - r),
                            (int) (w / 2f + r), (int) (h / 2f + r));
                }
            });
            setClipToOutline(false);
            setElevation(dp(4));
        } else {
            setOutlineProvider(ViewOutlineProvider.BACKGROUND);
            setElevation(0f);
        }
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
