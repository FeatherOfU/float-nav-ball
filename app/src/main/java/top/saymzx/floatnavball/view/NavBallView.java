package top.saymzx.floatnavball.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/**
 * 悬浮球本体：极简扁平风格。
 * 单一纯色扁平圆 + 细描边 + 简洁图标，无渐变 / 无高光 / 无阴影，
 * 目标是游戏中存在感最低。纯绘制 View，不含触摸逻辑（可复用作预览）。
 */
public class NavBallView extends View {

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    // 扁平低存在感配色：中性石墨灰
    private int fillColor = 0xFF4B4F56;
    private int iconColor = 0xFFE8EAED;
    private int borderColor = 0x30FFFFFF;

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
        borderPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStyle(Paint.Style.FILL);
    }

    /** 自定义球体配色（扁平纯色）。 */
    public void setBallColors(int fill, int icon) {
        this.fillColor = fill;
        this.iconColor = icon;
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
        float baseR = Math.min(w, h) / 2f;
        float margin = baseR * 0.06f; // 留给描边
        float r = baseR - margin;
        if (r <= 0) return;

        // 1) 扁平纯色圆（无渐变 / 无阴影 / 无高光）
        fillPaint.setColor(fillColor);
        canvas.drawCircle(cx, cy, r, fillPaint);

        // 2) 极细扁平描边（帮助在各种背景上被找到，但不刺眼）
        borderPaint.setColor(borderColor);
        borderPaint.setStrokeWidth(dp(1f));
        canvas.drawCircle(cx, cy, r - dp(0.5f), borderPaint);

        // 3) 中央简洁图标
        drawIcon(canvas, cx, cy, r);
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
