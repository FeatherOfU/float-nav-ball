package top.saymzx.floatnavball.view;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Matrix;
import android.graphics.Shader;

/** 把一张图按「中心裁切填满」做成圆形/任意形状可用的 Shader。 */
public final class CropShader {

    private CropShader() {}

    /**
     * @param bmp 源图
     * @param cx,cy,r 目标圆的中心与半径
     * @return 配好局部矩阵的 BitmapShader（中心裁切，保持比例不变形）
     */
    public static BitmapShader forCircle(Bitmap bmp, float cx, float cy, float r) {
        BitmapShader shader = new BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        int bw = bmp.getWidth(), bh = bmp.getHeight();
        float targetD = 2f * r;
        // 中心裁切：取最短边把它放大到目标直径，长边多余部分落在圆外
        float scale = Math.max(targetD / bw, targetD / bh);
        float drawnW = bw * scale, drawnH = bh * scale;
        Matrix m = new Matrix();
        m.setScale(scale, scale);
        // 居中平移：让图的中心对准圆中心
        float tx = cx - drawnW / 2f;
        float ty = cy - drawnH / 2f;
        m.postTranslate(tx, ty);
        shader.setLocalMatrix(m);
        return shader;
    }
}
