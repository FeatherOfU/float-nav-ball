package top.saymzx.floatnavball.view;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;

import top.saymzx.floatnavball.ImageLoader;

/**
 * 菜单 / 面板背景：自定义背景图（中心裁切填满 + 圆角 + 可调半透明遮罩）。
 * 未设图时退化成普通 GradientDrawable 色块。
 * 按压高亮由子 View 各自背景负责，不影响这里。
 */
public class ImageBackgroundDrawable extends GradientDrawable {

    private final Paint imgPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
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

        // 不用 clipPath（不抗锯齿，圆角会露锯齿白边），直接用带抗锯齿的圆角矩形绘制
        // 1) 不透明底色：取图片代表色，避免用固定白色导致圆角边缘透出一圈白边
        int baseColor = fallbackArgb;
        try {
            int cx = bmp.getWidth() / 2, cy = bmp.getHeight() / 2;
            int px = bmp.getPixel(cx, cy);
            if ((px >>> 24) > 0) {
                baseColor = (0xFF000000) | (px & 0x00FFFFFF);
            }
        } catch (Throwable ignored) { }
        basePaint.setColor(baseColor);
        canvas.drawRoundRect(b, radiusPx, radiusPx, basePaint);

        // 2) 背景图：中心裁切，做成 BitmapShader 后用抗锯齿圆角矩形绘制
        float scale = Math.max(b.width() / bmp.getWidth(), b.height() / bmp.getHeight());
        float dw = bmp.getWidth() * scale, dh = bmp.getHeight() * scale;
        float offsetX = b.left + (b.width() - dw) / 2f;
        float offsetY = b.top + (b.height() - dh) / 2f;
        BitmapShader shader = new BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        Matrix m = new Matrix();
        m.setScale(scale, scale);
        m.postTranslate(offsetX, offsetY);
        shader.setLocalMatrix(m);
        imgPaint.setShader(shader);
        imgPaint.setAlpha(255);
        canvas.drawRoundRect(b, radiusPx, radiusPx, imgPaint);
        imgPaint.setShader(null);

        // 3) 半透明遮罩：同一圆角矩形，保证文字/图标可读
        if (maskPercent > 0) {
            maskPaint.setColor(darkMask ? Color.BLACK : Color.WHITE);
            maskPaint.setAlpha((int) (maskPercent * 2.55f));
            canvas.drawRoundRect(b, radiusPx, radiusPx, maskPaint);
        }
    }
}
