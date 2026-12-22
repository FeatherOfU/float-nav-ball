package top.saymzx.floatnavball;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * #24 回放时的触点圆点：手指按下时显示、跟着走，松开就没了（不画轨迹线）。
 * 由无障碍服务作为全屏、不可触摸的浮层加在最上面；按宏的时间轴插值当前位置。
 */
public class MacroTouchView extends View {

    private static class StrokeData {
        long[] t;
        float[] x;
        float[] y;
    }

    private final List<StrokeData> strokes = new ArrayList<>();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private long t0;
    private boolean active = false;
    private boolean ticking = false;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!active) { ticking = false; return; }
            invalidate();
            postOnAnimation(this);
        }
    };

    public MacroTouchView(Context c) {
        super(c);
        fill.setColor(0xB3FF3B30); // 半透明红
        fill.setStyle(Paint.Style.FILL);
        ring.setColor(0xFFFFFFFF);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(dp(2f));
        setBackgroundColor(0x00000000);
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    /** 设置当前正在放的宏（归一化坐标 + 相对毫秒时间轴），startUptime 为这一轮开始的时刻。 */
    public void setMacro(JSONObject m, long startUptime) {
        strokes.clear();
        try {
            JSONArray arr = m.optJSONArray("strokes");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject so = arr.optJSONObject(i);
                    if (so == null) continue;
                    JSONArray pts = so.optJSONArray("pts");
                    if (pts == null || pts.length() == 0) continue;
                    StrokeData s = new StrokeData();
                    s.t = new long[pts.length()];
                    s.x = new float[pts.length()];
                    s.y = new float[pts.length()];
                    for (int k = 0; k < pts.length(); k++) {
                        JSONArray q = pts.optJSONArray(k);
                        if (q == null) continue;
                        s.t[k] = q.optLong(0);
                        s.x[k] = (float) q.optDouble(1, 0);
                        s.y[k] = (float) q.optDouble(2, 0);
                    }
                    strokes.add(s);
                }
            }
        } catch (Throwable ignored) {}
        t0 = startUptime;
        active = true;
        if (!ticking) { ticking = true; postOnAnimation(tick); }
        invalidate();
    }

    /** 这一条宏放完了 / 没在放：不画点。 */
    public void clear() {
        active = false;
        strokes.clear();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!active || strokes.isEmpty()) return;
        long now = SystemClock.uptimeMillis() - t0;
        float r = dp(9);
        int w = getWidth(), h = getHeight();
        for (StrokeData s : strokes) {
            int n = s.t.length;
            if (n == 0) continue;
            if (now < s.t[0] || now > s.t[n - 1]) continue; // 按下前 / 松开后 → 不显示
            int i = 0;
            while (i < n - 2 && s.t[i + 1] <= now) i++;
            float x = s.x[i] * w, y = s.y[i] * h;
            if (i < n - 1 && s.t[i + 1] > s.t[i]) {
                float f = (now - s.t[i]) / (float) (s.t[i + 1] - s.t[i]);
                if (f < 0) f = 0;
                if (f > 1) f = 1;
                x += (s.x[i + 1] * w - x) * f;
                y += (s.y[i + 1] * h - y) * f;
            }
            canvas.drawCircle(x, y, r, fill);
            canvas.drawCircle(x, y, r, ring);
        }
    }
}
