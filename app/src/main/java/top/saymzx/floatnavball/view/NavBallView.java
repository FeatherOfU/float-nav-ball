package top.saymzx.floatnavball.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/**
 * 悬浮球本体：极简扁平风格。
 * 单一纯色扁平圆 + 细描边 + 简洁图标，无渐变 / 无高光 / 无阴影。
 * 手势模式额外支持：长按进度弧、虚拟摇杆底盘（固定）+ 摇杆头（随手指偏移）。
 */
public class NavBallView extends View {

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    // 扁平低存在感配色：中性石墨灰
    private int fillColor = 0xFF4B4F56;
    private int iconColor = 0xFFE8EAED;
    private int borderColor = 0x30FFFFFF;

    // 长按蓄力进度 0..1（>0 时画进度弧）
    private float holdProgress = 0f;
    // 摇杆态：底盘半径占比（相对视图半宽）；摇杆头偏移（px）
    private boolean gestureArmed = false;
    private float knobDx = 0f, knobDy = 0f;
    // 底盘半径占视图半宽的比例。窗口扩大 3× 后，底盘应恢复成原球大小 → 半径占 1/3
    private float baseRadiusRatio = 1f / 3f;

    public NavBallView(Context context) {
        super(context);
        init();
    }

    public NavBallView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        fillPaint.setStyle(Paint.Style.FILL);
        iconPaint.setStyle(Paint.Style.FILL);
        borderPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setColor(0xFFE8EAED);
    }

    /** 自定义球体配色（扁平纯色）。 */
    public void setBallColors(int fill, int icon) {
        this.fillColor = fill;
        this.iconColor = icon;
        invalidate();
    }

    /** 长按蓄力进度 0..1。 */
    public void setHoldProgress(float p) {
        float v = Math.max(0f, Math.min(1f, p));
        if (v == holdProgress) return;
        holdProgress = v;
        invalidate();
    }

    /**
     * 设置摇杆态。
     * @param armed 是否进入手势摇杆态
     * @param dx 摇杆头相对中心的 x 偏移(px)
     * @param dy 摇杆头相对中心的 y 偏移(px)
     * @param maxKnob 摇杆头最大偏移半径(px)，用于限制
     */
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
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float cx = w / 2f;
        float cy = h / 2f;

        if (gestureArmed) {
            drawJoystick(canvas, cx, cy);
            return;
        }

        float baseR = Math.min(w, h) / 2f;
        float margin = baseR * 0.06f;
        float r = baseR - margin;
        if (r <= 0) return;

        fillPaint.setColor(fillColor);
        canvas.drawCircle(cx, cy, r, fillPaint);

        borderPaint.setColor(borderColor);
        borderPaint.setStrokeWidth(dp(1f));
        canvas.drawCircle(cx, cy, r - dp(0.5f), borderPaint);

        // 长按进度弧：沿球边缘顺时针增长
        if (holdProgress > 0f) {
            float arcR = r - dp(0.5f);
            arcPaint.setStrokeWidth(dp(3f));
            arcPaint.setColor(iconColor);
            float sweep = 360f * holdProgress;
            android.graphics.RectF oval = new android.graphics.RectF(
                    cx - arcR, cy - arcR, cx + arcR, cy + arcR);
            canvas.drawArc(oval, -90f, sweep, false, arcPaint);
        }

        drawIcon(canvas, cx, cy, r);
    }

    /** 摇杆：底盘固定在中点（原球位置），摇杆头随手指偏移。 */
    private void drawJoystick(Canvas canvas, float cx, float cy) {
        float viewHalf = Math.min(getWidth(), getHeight()) / 2f;
        float baseR = viewHalf * baseRadiusRatio;   // 底盘 = 原球大小
        float knobR = baseR * 0.62f;                // 摇杆头略小于底盘

        // 底盘：半透明细环，标示"可滑动范围"，原地不动
        borderPaint.setColor(0x55FFFFFF);
        borderPaint.setStrokeWidth(dp(1.5f));
        canvas.drawCircle(cx, cy, baseR, borderPaint);

        // 摇杆头：跟随手指偏移
        float kx = cx + knobDx;
        float ky = cy + knobDy;
        fillPaint.setColor(fillColor);
        canvas.drawCircle(kx, ky, knobR, fillPaint);

        arcPaint.setStrokeWidth(dp(1f));
        arcPaint.setColor(0x55FFFFFF);
        canvas.drawCircle(kx, ky, knobR, arcPaint);

        drawIcon(canvas, kx, ky, knobR);
    }

    private void drawIcon(Canvas canvas, float cx, float cy, float r) {
        float lineW = r * 0.78f;
        float lineH = Math.max(dp(1.6f), r * 0.10f);
        float gap = r * 0.26f;
        float radius = lineH / 2f;
        float left = cx - lineW / 2f;
        float right = left + lineW;

        iconPaint.setColor(iconColor);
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
