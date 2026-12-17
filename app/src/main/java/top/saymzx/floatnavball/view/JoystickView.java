package top.saymzx.floatnavball.view;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;

import top.saymzx.floatnavball.ImageLoader;
import top.saymzx.floatnavball.Prefs;

/**
 * 手势摇杆层：全屏透明 View，只在球中心位置画一个"底盘 + 可偏移小球"。
 * 全屏窗口意味着绘制坐标就是屏幕坐标，不涉及窗口尺寸变化，
 * 从根本上避免"扩大球窗口导致摇杆从右下角弹出"的问题。
 * 触摸事件由球本体窗口接收，这里只负责绘制（set 数据 → invalidate）。
 */
public class JoystickView extends View {

    private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint imagePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int fillColor = 0xFF4B4F56;
    private int iconColor = 0xFFE8EAED;

    // 摇杆头外观：与球本体保持一致（纯色 / 自定义背景图）
    private int mode = Prefs.MODE_SOLID;
    private String imagePath;
    private int maskPercent = 0;      // 遮罩深浅 0-70
    private boolean maskBlack = false; // false=白，true=黑

    // 底盘中心（屏幕坐标，相对本全屏 View 左上）
    private float cx, cy;
    // 底盘半径 + 摇杆头半径
    private float baseR, knobR;
    // 摇杆头偏移
    private float knobDx, knobDy;
    // 出现动画进度 0..1（淡入 + 底盘从小到大）
    private float appear = 0f;

    public JoystickView(Context context) {
        super(context);
        basePaint.setStyle(Paint.Style.STROKE);
        knobPaint.setStyle(Paint.Style.FILL);
        iconPaint.setStyle(Paint.Style.FILL);
        basePaint.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setColors(int fill, int icon) {
        this.fillColor = fill;
        this.iconColor = icon;
    }

    /** 与球本体同一套外观参数：纯色 / 自定义背景图 + 遮罩。 */
    public void setAppearance(int mode, String imagePath, int maskPercent, boolean maskBlack) {
        this.mode = mode;
        this.imagePath = imagePath;
        this.maskPercent = Math.max(0, Math.min(70, maskPercent));
        this.maskBlack = maskBlack;
        invalidate();
    }

    /**
     * @param cx 底盘中心 x（屏幕坐标）
     * @param cy 底盘中心 y（屏幕坐标）
     * @param baseR 底盘半径
     */
    public void setBase(float cx, float cy, float baseR) {
        this.cx = cx;
        this.cy = cy;
        this.baseR = baseR;
        this.knobR = baseR * 0.62f;
        invalidate();
    }

    public void setKnob(float dx, float dy) {
        this.knobDx = dx;
        this.knobDy = dy;
        invalidate();
    }

    public void setAppear(float p) {
        this.appear = Math.max(0f, Math.min(1f, p));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (baseR <= 0 || appear <= 0f) return;
        int alpha = (int) (255 * appear);

        // 底盘：半透明细环，固定在球原位，随出现动画放大
        basePaint.setColor(0x55FFFFFF & 0x00FFFFFF | (alpha * 0x55 / 255) << 24);
        basePaint.setStrokeWidth(dp(1.5f));
        canvas.drawCircle(cx, cy, baseR * (0.8f + 0.2f * appear), basePaint);

        // 摇杆头：跟随手指偏移
        float kx = cx + knobDx;
        float ky = cy + knobDy;
        boolean imageOk = false;
        if (mode == Prefs.MODE_IMAGE && imagePath != null) {
            Bitmap bmp = ImageLoader.get(imagePath);
            if (bmp != null) {
                imagePaint.setShader(CropShader.forCircle(bmp, kx, ky, knobR));
                imagePaint.setAlpha(alpha);
                canvas.drawCircle(kx, ky, knobR, imagePaint);
                if (maskPercent > 0) {
                    maskPaint.setColor(maskBlack ? Color.BLACK : Color.WHITE);
                    maskPaint.setAlpha((int) (alpha * (maskPercent / 100f)));
                    canvas.drawCircle(kx, ky, knobR, maskPaint);
                }
                imageOk = true;
            }
        }
        if (!imageOk) {
            knobPaint.setColor((alpha << 24) | (fillColor & 0x00FFFFFF));
            canvas.drawCircle(kx, ky, knobR, knobPaint);
        }

        // 图标
        iconPaint.setColor((alpha << 24) | (currentIconColor() & 0x00FFFFFF));
        drawIcon(canvas, kx, ky, knobR);
    }

    /** 图片模式按遮罩颜色反色（黑遮罩→浅图标，白遮罩→深图标），纯色模式沿用配色图标色。 */
    private int currentIconColor() {
        if (mode == Prefs.MODE_IMAGE) {
            return maskBlack ? 0xFFF2F3F5 : 0xFF202225;
        }
        return iconColor;
    }

    private void drawIcon(Canvas canvas, float cx, float cy, float r) {
        float lineW = r * 0.78f;
        float lineH = Math.max(dp(1.6f), r * 0.10f);
        float gap = r * 0.26f;
        float radius = lineH / 2f;
        float left = cx - lineW / 2f;
        float right = left + lineW;
        float t0 = cy - gap - lineH / 2f;
        canvas.drawRoundRect(left, t0, right, t0 + lineH, radius, radius, iconPaint);
        float t1 = cy - lineH / 2f;
        canvas.drawRoundRect(left, t1, right, t1 + lineH, radius, radius, iconPaint);
        float t2 = cy + gap - lineH / 2f;
        canvas.drawRoundRect(left, t2, right, t2 + lineH, radius, radius, iconPaint);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}
