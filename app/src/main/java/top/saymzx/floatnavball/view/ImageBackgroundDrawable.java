package top.saymzx.floatnavball.view;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;

import top.saymzx.floatnavball.ImageLoader;

/**
 * 菜单 / 面板背景：自定义背景图（中心裁切填满 + 圆角 + 可调半透明遮罩）。
 * 未设图时退化成普通 GradientDrawable 色块。
 * 按压高亮由子 View 各自背景负责，不影响这里。
 */
public class ImageBackgroundDrawable extends GradientDrawable {

    private final Paint imgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String path;
    private int maskPercent;      // 0-70
    private boolean darkMask;     // true=黑遮罩，false=白遮罩
    private float radiusPx;
    private int fallbackArgb;

    public ImageBackgroundDrawable(int fallbackArgb, float radiusPx) {
        this.fallbackArgb = fallbackArgb;
        this.radiusPx = radiusPx;
        setColor(fallbackArgb);
        setCornerRadius(radiusPx);
    }

    /** @param path 图片路径；@param mask 遮罩不透明度 0-70%；@param dark 是否用黑遮罩 */
    public void configure(String path, int mask, boolean dark, int fallbackArgb, float radiusPx) {
        this.path = path;
        this.maskPercent = mask;
        this.darkMask = dark;
        this.fallbackArgb = fallbackArgb;
        this.radiusPx = radiusPx;
        setColor(fallbackArgb);
        setCornerRadius(radiusPx);
        invalidateSelf();
    }

    @Override
    public void draw(Canvas canvas) {
        Bitmap bmp = (path == null || path.isEmpty()) ? null : ImageLoader.get(path);
        if (bmp == null) {
            super.draw(canvas); // 无图：纯色底
            return;
        }

        android.graphics.Rect rb = getBounds();
        RectF b = new RectF(rb.left, rb.top, rb.right, rb.bottom);
        if (b.width() <= 0 || b.height() <= 0) return;

        canvas.save();
        Path clip = new Path();
        clip.addRoundRect(b, radiusPx, radiusPx, Path.Direction.CW);
        canvas.clipPath(clip);

        // 先铺一层不透明底色，避免自带透明像素的 PNG 让组件透出背后内容
        Paint base = new Paint(Paint.ANTI_ALIAS_FLAG);
        base.setColor(fallbackArgb);
        canvas.drawRect(b, base);

        // 中心裁切填满
        float scale = Math.max(b.width() / bmp.getWidth(), b.height() / bmp.getHeight());
        float dw = bmp.getWidth() * scale, dh = bmp.getHeight() * scale;
        float left = b.left + (b.width() - dw) / 2f;
        float top = b.top + (b.height() - dh) / 2f;
        RectF dst = new RectF(left, top, left + dw, top + dh);
        imgPaint.setAlpha(255);
        canvas.drawBitmap(bmp, null, dst, imgPaint);

        // 半透明遮罩：保证文字/图标可读
        if (maskPercent > 0) {
            maskPaint.setColor(darkMask ? Color.BLACK : Color.WHITE);
            maskPaint.setAlpha((int) (maskPercent * 2.55f));
            canvas.drawRect(b, maskPaint);
        }
        canvas.restore();
    }
}
