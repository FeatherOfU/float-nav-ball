package top.saymzx.floatnavball.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.util.DisplayMetrics;
import android.view.MotionEvent;
import android.view.View;

/** 召唤目标位置选择器：框按当前设备屏幕比例绘制，点击选点（相对百分比）。 */
public class TargetPickerView extends View {

    public interface Listener {
        void onTargetPicked(float rx, float ry);
    }

    private final Paint framePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float rx = 0.5f, ry = 0.35f;
    private Listener listener;
    private boolean pickEnabled = true;

    // 当前绘制的屏幕框矩形（按屏幕比例居中）
    private float boxL, boxT, boxR, boxB;

    public TargetPickerView(Context c) { super(c); init(); }
    public TargetPickerView(Context c, AttributeSet a) { super(c, a); init(); }

    private void init() {
        framePaint.setStyle(Paint.Style.STROKE);
        framePaint.setColor(Color.parseColor("#C9CED6"));
        framePaint.setStrokeWidth(dp(2));
        dotPaint.setStyle(Paint.Style.FILL);
        dotPaint.setColor(Color.parseColor("#56606E"));
        gridPaint.setStyle(Paint.Style.FILL);
        gridPaint.setColor(Color.parseColor("#E8EAEE"));
    }

    public void setTarget(float rx, float ry) {
        this.rx = rx; this.ry = ry;
        invalidate();
    }

    public void setListener(Listener l) { this.listener = l; }

    public void setPickEnabled(boolean enabled) {
        this.pickEnabled = enabled;
        framePaint.setAlpha(enabled ? 255 : 120);
        dotPaint.setAlpha(enabled ? 255 : 120);
        gridPaint.setAlpha(enabled ? 255 : 90);
        invalidate();
    }

    /** 按当前屏幕宽高比，在 View 内算出最大的居中矩形。 */
    private void computeBox() {
        float vw = getWidth(), vh = getHeight();
        float pad = dp(8);
        float availW = vw - 2 * pad, availH = vh - 2 * pad;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float ratio = (float) dm.widthPixels / Math.max(1f, dm.heightPixels); // 当前方向 宽/高
        if (ratio <= 0f) ratio = 0.5f;
        float w, h;
        if (availW / availH > ratio) {
            h = availH; w = h * ratio;
        } else {
            w = availW; h = w / ratio;
        }
        boxL = (vw - w) / 2f;
        boxT = (vh - h) / 2f;
        boxR = boxL + w;
        boxB = boxT + h;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        computeBox();
        float rad = dp(14);
        canvas.drawRoundRect(boxL, boxT, boxR, boxB, rad, rad, gridPaint);
        canvas.drawRoundRect(boxL, boxT, boxR, boxB, rad, rad, framePaint);
        float x = boxL + rx * (boxR - boxL);
        float y = boxT + ry * (boxB - boxT);
        canvas.drawCircle(x, y, dp(11), dotPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!pickEnabled) return false;
        computeBox();
        float x = e.getX(), y = e.getY();
        int action = e.getAction();
        if (action == MotionEvent.ACTION_DOWN) {
            // 只有落在灰框内才开始选点；框外白色区域完全忽略
            if (x < boxL || x > boxR || y < boxT || y > boxB) return false;
            rx = (x - boxL) / (boxR - boxL);
            ry = (y - boxT) / (boxB - boxT);
            invalidate();
            if (listener != null) listener.onTargetPicked(rx, ry);
            return true;
        } else if (action == MotionEvent.ACTION_MOVE) {
            // 拖动时限制在框内；移出框就贴边（但只在 DOWN 已命中框后才响应）
            rx = clamp01((x - boxL) / (boxR - boxL));
            ry = clamp01((y - boxT) / (boxB - boxT));
            invalidate();
            if (listener != null) listener.onTargetPicked(rx, ry);
            return true;
        }
        return super.onTouchEvent(e);
    }

    private static float clamp01(float v) { return Math.max(0f, Math.min(1f, v)); }
    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }
}
