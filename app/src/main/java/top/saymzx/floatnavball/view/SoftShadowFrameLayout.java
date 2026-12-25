package top.saymzx.floatnavball.view;

import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;

/**
 * 卡片均匀淡阴影容器（试验方案，不用 elevation）：
 * 在子 View 背后画一个模糊圆角矩形，光晕向四周均匀扩散、无方向性。
 * 容器自带 padding 给光晕留空间，避免被 View 边界裁切。
 */
public class SoftShadowFrameLayout extends FrameLayout {

    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    public SoftShadowFrameLayout(Context context) { super(context); init(); }
    public SoftShadowFrameLayout(Context context, AttributeSet attrs) { super(context, attrs); init(); }

    private void init() {
        setWillNotDraw(false);
        float density = getResources().getDisplayMetrics().density;
        shadowPaint.setColor(0x08000000); // 约 3% 黑
        // 模糊半径 6dp：光晕柔和地向外扩散
        shadowPaint.setMaskFilter(new BlurMaskFilter(6 * density, BlurMaskFilter.Blur.NORMAL));
        // 老系统硬件画布不支持 BlurMaskFilter，强制软件层保证效果
        setLayerType(LAYER_TYPE_SOFTWARE, null);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        // 先画阴影（子 View 之前的绘制阶段），再调 super 画子 View。
        // 阴影矩形直接取子卡片的真实边界，不依赖 margin/padding 算术。
        float radius = 18 * getResources().getDisplayMetrics().density;
        View child = getChildAt(0);
        if (child != null) {
            rect.set(child.getLeft(), child.getTop(), child.getRight(), child.getBottom());
        } else {
            rect.set(getPaddingLeft(), getPaddingTop(),
                    getWidth() - getPaddingRight(), getHeight() - getPaddingBottom());
        }
        canvas.drawRoundRect(rect, radius, radius, shadowPaint);
        super.onDraw(canvas);
    }
}