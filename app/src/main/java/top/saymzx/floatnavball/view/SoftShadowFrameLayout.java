package top.saymzx.floatnavball.view;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;

import top.saymzx.floatnavball.R;

/**
 * 卡片均匀淡阴影容器：
 * 在子 View 背后画一个模糊圆角矩形，光晕向四周均匀扩散、无方向性。
 * 容器自带 padding 给光晕留空间，避免被 View 边界裁切。
 *
 * shadowCircular="true"：圆形光晕模式，供圆形按钮用——阴影跟随子 View 的圆，
 * 沿圆周均匀扩散；容器自动加 padding 给光晕留空间（按钮间距需相应补偿）。
 *
 * 阴影按 1/4 尺寸预渲染成小位图再拉伸绘制，不给整张卡设 LAYER_TYPE_SOFTWARE：
 * 横屏时展开的「悬浮球设置」卡走软件层需要 ~14.5MB，超过系统绘制缓存上限
 * （logcat: SoftShadowFrameLayout not displayed because it is too large to fit into a
 * software layer），整张卡会消失。小位图只做一次模糊、之后普通硬件加速绘制，不受该上限影响。
 */
public class SoftShadowFrameLayout extends FrameLayout {

    /** 阴影位图相对视图尺寸的缩放：1/4 足够柔和，位图也很小。 */
    private static final float SCALE = 0.25f;

    /** 圆形模式光晕留边：给模糊光晕留出扩散空间，不被容器边界裁切。 */
    private static final float HALO_DP = 16f;

    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF shadowRect = new RectF();
    private final RectF dstRect = new RectF();
    private float density = 1f;
    private Bitmap shadowBitmap;
    private int builtW = -1;
    private int builtH = -1;
    private boolean circular = false;
    private int shadowAlpha = -1;

    public SoftShadowFrameLayout(Context context) { super(context); init(); }
    public SoftShadowFrameLayout(Context context, AttributeSet attrs) { super(context, attrs); init(context, attrs); }

    private void init(Context context, AttributeSet attrs) {
        setWillNotDraw(false);
        density = getResources().getDisplayMetrics().density;
        shadowPaint.setColor(0x08000000); // 约 3% 黑
        // 模糊半径按 SCALE 缩小，渲染后再放大回原尺寸
        shadowPaint.setMaskFilter(new BlurMaskFilter(14 * density * SCALE, BlurMaskFilter.Blur.NORMAL));
        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.SoftShadowFrameLayout);
            circular = a.getBoolean(R.styleable.SoftShadowFrameLayout_shadowCircular, false);
            shadowAlpha = a.getInt(R.styleable.SoftShadowFrameLayout_shadowAlpha, -1);
            a.recycle();
        }
        if (circular) {
            // 圆按钮在浅色页面上：四周留光晕边距。白底按钮默认淡档（约 10% 黑）；
            // 深色圆边对比低、光晕会被深边「吃掉」，要用 shadowAlpha 单独加浓才看得见。
            if (shadowAlpha < 0) shadowAlpha = 0x1A; // 默认约 10% 黑
            shadowPaint.setColor(shadowAlpha << 24);
            float halo = HALO_DP * density;
            int pad = Math.round(halo);
            setPadding(pad, pad, pad, pad);
        }
    }

    private void init() {
        init(null, null);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        rebuildShadow(getWidth(), getHeight());
    }

    /** 按视图尺寸预渲染阴影小位图（尺寸不变就复用，不重建）。 */
    private void rebuildShadow(int w, int h) {
        if (w <= 0 || h <= 0) return;
        if (shadowBitmap != null && builtW == w && builtH == h) return;
        int bw = Math.max(1, Math.round(w * SCALE));
        int bh = Math.max(1, Math.round(h * SCALE));
        Bitmap bmp;
        try {
            bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        } catch (Throwable t) {
            return; // 内存不够就不画阴影，不影响卡片本身
        }
        Canvas c = new Canvas(bmp);
        View child = getChildAt(0);
        if (circular && child != null) {
            // 圆形光晕：跟随子 View 的圆（圆按钮），沿圆周均匀扩散
            float cx = (child.getLeft() + child.getRight()) * 0.5f * SCALE;
            float cy = (child.getTop() + child.getBottom()) * 0.5f * SCALE;
            float r = Math.min(child.getRight() - child.getLeft(), child.getBottom() - child.getTop()) * 0.5f * SCALE;
            c.drawCircle(cx, cy, r, shadowPaint);
        } else if (child != null) {
            // 阴影矩形直接取子卡片的真实边界，不依赖 margin/padding 算术
            shadowRect.set(child.getLeft() * SCALE, child.getTop() * SCALE,
                    child.getRight() * SCALE, child.getBottom() * SCALE);
            float radius = 18 * density * SCALE;
            c.drawRoundRect(shadowRect, radius, radius, shadowPaint);
        } else {
            shadowRect.set(getPaddingLeft() * SCALE, getPaddingTop() * SCALE,
                    (w - getPaddingRight()) * SCALE, (h - getPaddingBottom()) * SCALE);
            float radius = 18 * density * SCALE;
            c.drawRoundRect(shadowRect, radius, radius, shadowPaint);
        }
        if (shadowBitmap != null) shadowBitmap.recycle();
        shadowBitmap = bmp;
        builtW = w;
        builtH = h;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (shadowBitmap != null) {
            dstRect.set(0, 0, getWidth(), getHeight());
            canvas.drawBitmap(shadowBitmap, null, dstRect, bitmapPaint);
        }
        super.onDraw(canvas);
    }
}
