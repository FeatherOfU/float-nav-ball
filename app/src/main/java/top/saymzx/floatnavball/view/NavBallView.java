package top.saymzx.floatnavball.view;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.View;

import androidx.core.content.ContextCompat;

import top.saymzx.floatnavball.IconSet;
import top.saymzx.floatnavball.ImageLoader;
import top.saymzx.floatnavball.Prefs;

/**
 * 悬浮球本体：纯色 或 自定义背景图（中心裁切）。
 * 手势模式额外支持：长按进度弧、虚拟摇杆底盘（固定）+ 摇杆头（随手指偏移）。
 */
public class NavBallView extends View {

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint imagePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private boolean shadowRing = false; // 主页预览专用：柔和模糊投影，真实悬浮球不画

    private int fillColor = 0xFF4B4F56;
    private int iconColor = 0xFFE8EAED;
    private int mode = Prefs.MODE_SOLID;
    private String imagePath;
    private int maskPercent = 0;      // 遮罩深浅 0-70
    private boolean maskBlack = false; // 遮罩颜色：false=白，true=黑

    private float holdProgress = 0f;
    private int dbgLastR = -1;
    private float dbgLastW = -1f;
    private float dbgLastH = -1f;
    private boolean dbgLastRing = false;
    private boolean gestureArmed = false;
    private float knobDx = 0f, knobDy = 0f;
    private float baseRadiusRatio = 1f / 3f;

    // 单击/双击触发动作后短暂显示的图标（到点恢复三横）
    private Bitmap tempIconBitmap;
    private final Handler tempIconHandler = new Handler(Looper.getMainLooper());
    private final Runnable tempIconClear = () -> {
        tempIconBitmap = null;
        invalidate();
    };

    public NavBallView(Context context) { super(context); init(); }
    public NavBallView(Context context, AttributeSet attrs) { super(context, attrs); init(); }



    private void init() {
        fillPaint.setStyle(Paint.Style.FILL);
        iconPaint.setStyle(Paint.Style.FILL);
        borderPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setColor(0xFFE8EAED);
    }

    /** 主页预览专用：球边缘画柔和模糊投影（真实悬浮球窗口不画）。 */
    public void setShadowRing(boolean v) {
        shadowRing = v;
        android.util.Log.i("FNBDBG", "setShadowRing=" + v + " view=" + getWidth() + "x" + getHeight());
        invalidate();
    }

    public void setBallColors(int fill, int icon) {
        this.fillColor = fill;
        this.iconColor = icon;
        invalidate();
    }

    /** 外观模式：纯色 / 自定义图片。 */
    public void setMode(int mode) {
        this.mode = mode;
        invalidate();
    }

    public void setImagePath(String path) {
        this.imagePath = path;
        invalidate();
    }

    /** 背景图遮罩：深浅 0-90 + 颜色（黑/白）。 */
    public void setImageMask(int mask, boolean black) {
        this.maskPercent = Math.max(0, Math.min(70, mask));
        this.maskBlack = black;
        invalidate();
    }

    public void setHoldProgress(float p) {
        float v = Math.max(0f, Math.min(1f, p));
        if (v == holdProgress) return;
        holdProgress = v;
        invalidate();
    }

    /** 短暂显示某逻辑图标（当前图标风格），durationMs 后恢复三横。 */
    public void showTempIcon(String iconKey, int durationMs) {
        tempIconHandler.removeCallbacks(tempIconClear);
        if (iconKey == null || iconKey.isEmpty()) {
            tempIconBitmap = null;
            invalidate();
            return;
        }
        try {
            int resId = IconSet.resolve(getContext(), iconKey);
            Drawable d = ContextCompat.getDrawable(getContext(), resId);
            if (d != null) {
                int size = (int) dp(48);
                Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(bmp);
                d.setBounds(0, 0, size, size);
                d.draw(c);
                tempIconBitmap = bmp;
                invalidate();
            }
        } catch (Throwable ignored) {
            tempIconBitmap = null;
        }
        tempIconHandler.postDelayed(tempIconClear, durationMs);
    }

    public void setGestureState(boolean armed, float dx, float dy, float maxKnob) {
        if (armed) {
            float len = (float) Math.hypot(dx, dy);
            if (len > maxKnob && len > 0f) {
                dx = dx / len * maxKnob;
                dy = dy / len * maxKnob;
            }
        }
        this.gestureArmed = armed;
        this.knobDx = armed ? dx : 0f;
        this.knobDy = armed ? dy : 0f;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cx = w / 2f, cy = h / 2f;

        // v152：阴影层挂帧顶（摇杆态也带阴影不闪）；窗已留 7dp 边距容纳扩散，不被裁
        if (shadowRing) {
            // v286：阴影加重一档（浓度 12%→25%、模糊 7dp、下移 1.5dp），主人嫌太淡
            // v292：imagePaint 不能再挂投影层——shader+shadowLayer 组合在部分 OEM 管线上
            // 会把 shader 内容（手/发梢等浅色像素）溢到裁切圆外（主人实机抓：手出球、
            // 关阴影即消失）。图像模式投影裙改由下面 fillPaint 底圆独担，观感不变。
            fillPaint.setShadowLayer(dp(7f), 0f, dp(1.5f), 0x40000000);
        } else {
            // v153：关阴影必须清残留投影层（v152 删了清除逻辑致关了阴影还在，主人实机抓）
            fillPaint.setShadowLayer(0f, 0f, 0f, 0);
        }
        if (gestureArmed) {
            drawJoystick(canvas, cx, cy);
            return;
        }

        float baseR = Math.min(w, h) / 2f;
        // v153 半径统一：基线 0.94 窗径（v151 视觉基线）上再减阴影边距，
        // 开关两态球视觉直径一致（v152 两态公式不一致致关阴影球变小，主人实机抓）
        float r = baseR - baseR * 0.06f - (shadowRing ? dp(7f) : 0f);
        // v154-dbg：尺寸/态变化时打一行，定位 view 实测与窗 frame 不符问题
        int rw = (int) r;
        if (rw != dbgLastR || w != dbgLastW || h != dbgLastH || shadowRing != dbgLastRing) {
            android.util.Log.i("FNBDBG", "onDraw w=" + w + " h=" + h + " r=" + rw + " ring=" + shadowRing
                    + " mode=" + mode);
            dbgLastR = rw; dbgLastW = w; dbgLastH = h; dbgLastRing = shadowRing;
        }
        if (r <= 0) return;

        boolean imageOk = false;
        if (mode == Prefs.MODE_IMAGE) {
            Bitmap bmp = ImageLoader.get(imagePath);
            if (bmp != null) {
                // 阴影环修复（v146）：imagePaint 挂 shader 后 setShadowLayer 被渲染管线忽略，
                // 图片模式投影画不出来。先用 fillPaint（无 shader、带投影层）画同半径底圆投下阴影，
                // 再叠图片圆盖住底圆填充，圈外只留投影。
                if (shadowRing) {
                    // 投影底圆缩 1dp 藏进图像里：半径同 r 时它的填充色会从图像圆裁的
                    // AA 半透明边缘透出来，球缘成一圈细白边（自定义背景+开阴影实机抓）
                    fillPaint.setColor(fillColor);
                    canvas.drawCircle(cx, cy, r - dp(1f), fillPaint);
                }
                imageOk = drawImage(canvas, bmp, cx, cy, r);
            }
        }
        if (!imageOk) {
            fillPaint.setColor(fillColor);
            canvas.drawCircle(cx, cy, r, fillPaint);
        }

        // 进度弧
        if (holdProgress > 0f) {
            float arcR = r - dp(0.5f);
            arcPaint.setStrokeWidth(dp(3f));
            arcPaint.setColor(currentIconColor());
            android.graphics.RectF oval = new android.graphics.RectF(
                    cx - arcR, cy - arcR, cx + arcR, cy + arcR);
            canvas.drawArc(oval, -90f, 360f * holdProgress, false, arcPaint);
        }
        drawIcon(canvas, cx, cy, r);
    }

    private void drawJoystick(Canvas canvas, float cx, float cy) {
        float viewHalf = Math.min(getWidth(), getHeight()) / 2f;
        float baseR = viewHalf * baseRadiusRatio;
        float knobR = baseR * 0.62f;

        borderPaint.setColor(0x55FFFFFF);
        borderPaint.setStrokeWidth(dp(1.5f));
        canvas.drawCircle(cx, cy, baseR, borderPaint);

        float kx = cx + knobDx, ky = cy + knobDy;
        boolean imageOk = false;
        if (mode == Prefs.MODE_IMAGE) {
            Bitmap bmp = ImageLoader.get(imagePath);
            if (bmp != null) {
                imageOk = drawImage(canvas, bmp, kx, ky, knobR);
            }
        }
        if (!imageOk) {
            fillPaint.setColor(fillColor);
            canvas.drawCircle(kx, ky, knobR, fillPaint);
        }
        arcPaint.setStrokeWidth(dp(1f));
        arcPaint.setColor(0x55FFFFFF);
        canvas.drawCircle(kx, ky, knobR, arcPaint);
        drawIcon(canvas, kx, ky, knobR);
    }

    /** 画中心裁切的背景图 + 遮罩；返回是否成功绘制。 */
    private boolean drawImage(Canvas canvas, Bitmap bmp, float cx, float cy, float r) {
        imagePaint.setShader(CropShader.forCircle(bmp, cx, cy, r));
        canvas.drawCircle(cx, cy, r, imagePaint);
        if (maskPercent > 0) {
            canvas.save();
            Path clip = new Path();
            clip.addCircle(cx, cy, r, Path.Direction.CW);
            canvas.clipPath(clip);
            maskPaint.setColor(maskBlack ? Color.BLACK : Color.WHITE);
            maskPaint.setAlpha((int) (maskPercent * 2.55f));
            canvas.drawCircle(cx, cy, r, maskPaint);
            canvas.restore();
        }
        return true;
    }

    private void drawIcon(Canvas canvas, float cx, float cy, float r) {
        if (tempIconBitmap != null) {
            float size = r * 1.0f;
            android.graphics.RectF dst = new android.graphics.RectF(
                    cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f);
            iconPaint.setColorFilter(new PorterDuffColorFilter(
                    currentIconColor(), PorterDuff.Mode.SRC_IN));
            canvas.drawBitmap(tempIconBitmap, null, dst, iconPaint);
            iconPaint.setColorFilter(null);
            return;
        }
        float lineW = r * 0.78f;
        float lineH = Math.max(dp(1.6f), r * 0.10f);
        float gap = r * 0.26f;
        float radius = lineH / 2f;
        float left = cx - lineW / 2f;
        float right = left + lineW;

        iconPaint.setColor(currentIconColor());
        float t0 = cy - gap - lineH / 2f;
        canvas.drawRoundRect(left, t0, right, t0 + lineH, radius, radius, iconPaint);
        float t1 = cy - lineH / 2f;
        canvas.drawRoundRect(left, t1, right, t1 + lineH, radius, radius, iconPaint);
        float t2 = cy + gap - lineH / 2f;
        canvas.drawRoundRect(left, t2, right, t2 + lineH, radius, radius, iconPaint);
    }

    /** 图片模式下按遮罩颜色选图标色（黑遮罩→浅图标，白遮罩→深图标）；纯色模式沿用黑白灰对比色。 */
    private int currentIconColor() {
        if (mode == Prefs.MODE_IMAGE) {
            return maskBlack ? 0xFFF2F3F5 : 0xFF202225;
        }
        return iconColor;
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}
