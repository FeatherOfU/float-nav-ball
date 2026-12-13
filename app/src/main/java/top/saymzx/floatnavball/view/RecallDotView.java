package top.saymzx.floatnavball.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/**
 * 召回点：幽灵级存在感。
 * 悬浮球彻底隐藏后只留一个极淡的小点（无呼吸、无外圈、低透明度），
 * 既是视觉锚点也是触摸目标；View 本身是较大的隐形触摸区域，
 * 在区域内点按或上滑即可唤回悬浮球。
 */
public class RecallDotView extends View {

    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int dotColor = 0xFFB0B4BA;   // 中性浅灰，深浅背景上都不刺眼
    private float dotAlpha = 0.30f;      // 很淡，仅作锚点
    private float sizeDp = 12f;          // 视觉直径

    public RecallDotView(Context context) {
        super(context);
        init();
    }

    public RecallDotView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        dotPaint.setStyle(Paint.Style.FILL);
    }

    /** 外观：颜色 / 透明度 / 视觉直径(dp)。 */
    public void setDotStyle(int color, float alpha, float sizeDp) {
        this.dotColor = color;
        this.dotAlpha = alpha;
        this.sizeDp = sizeDp;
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
        float r = Math.max(dp(2f), dp(sizeDp / 2f));
        dotPaint.setColor(dotColor);
        dotPaint.setAlpha(Math.max(0, Math.min(255, (int) (dotAlpha * 255))));
        canvas.drawCircle(cx, cy, r, dotPaint);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}
