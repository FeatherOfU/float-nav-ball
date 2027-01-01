package top.saymzx.floatnavball;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

/** v175 图像条件裁切页：全屏展示截屏，手指框矩形选模板区域，确定后写缓存文件回传。 */
public class ImageCaptureActivity extends Activity {

    public static final String CROP_FILE = "fnb_tpl_crop.png";
    /** 裁切完成广播：编辑页收这个把模板写回条件。 */
    public static final String ACTION_CAPTURED = "top.saymzx.floatnavball.TEMPLATE_CAPTURED";
    /** 服务点剪刀时截好的屏幕图文件路径（裁切页读它显示，避免 race 拍到自己）。 */
    public static final String EXTRA_SCREEN_FILE = "screen_file";
    /** v215 文字条件用：回传框选区域坐标（屏幕像素）。 */
    public static final String EXTRA_RX = "rx";
    public static final String EXTRA_RY = "ry";
    public static final String EXTRA_RW = "rw";
    public static final String EXTRA_RH = "rh";

    private ImageView screenView;
    private CropView cropView;
    private Bitmap screen;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF101114);
        screenView = new ImageView(this);
        screenView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        root.addView(screenView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        cropView = new CropView(this);
        root.addView(cropView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        TextView hint = new TextView(this);
        hint.setText(R.string.macro_group_cond_image_crop_hint);
        hint.setTextColor(0xFFFFFFFF);
        hint.setTextSize(13f);
        hint.setBackgroundColor(0x99000000);
        hint.setPadding(dp(12), dp(6), dp(12), dp(6));
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        hlp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        hlp.topMargin = dp(60);
        root.addView(hint, hlp);

        Button cancel = new Button(this);
        cancel.setText(R.string.macro_cancel);
        cancel.setOnClickListener(v -> finish());
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        clp.gravity = Gravity.BOTTOM | Gravity.START;
        clp.setMargins(dp(16), 0, 0, dp(16));
        root.addView(cancel, clp);

        Button ok = new Button(this);
        ok.setText(R.string.macro_group_cond_image_ok);
        ok.setOnClickListener(v -> confirmCrop());
        FrameLayout.LayoutParams olp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        olp.gravity = Gravity.BOTTOM | Gravity.END;
        olp.setMargins(0, 0, dp(16), dp(16));
        root.addView(ok, olp);

        setContentView(root);

        final String screenFile = getIntent().getStringExtra(EXTRA_SCREEN_FILE);
        new Thread(() -> {
            Bitmap b = null;
            if (screenFile != null) {
                try {
                    b = android.graphics.BitmapFactory.decodeFile(screenFile);
                } catch (Throwable ignored) {}
            }
            if (b == null) b = TemplateMatcher.captureScreen(); // 兜底：没带文件就现场截
            if (b != null) {
                // v177：统一缩到屏幕尺寸，裁切映射按视口算不会出黑边错位
                try {
                    android.view.WindowManager wm = (android.view.WindowManager) getSystemService(WINDOW_SERVICE);
                    android.graphics.Point pt = new android.graphics.Point();
                    wm.getDefaultDisplay().getRealSize(pt);
                    if (b.getWidth() != pt.x || b.getHeight() != pt.y) {
                        Bitmap scaled = Bitmap.createScaledBitmap(b, pt.x, pt.y, true);
                        b.recycle();
                        b = scaled;
                    }
                } catch (Throwable ignored) {}
            }
            final Bitmap fb = b;
            runOnUiThread(() -> {
                if (fb == null) {
                    Toast.makeText(this, R.string.macro_group_cond_image_need_shizuku,
                            Toast.LENGTH_LONG).show();
                    finish();
                    return;
                }
                screen = fb;
                screenView.setImageBitmap(fb);
            });
        }).start();
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private void confirmCrop() {
        if (screen == null) return;
        Rect r = cropView.cropRectInBitmap(screen.getWidth(), screen.getHeight());
        if (r == null) {
            Toast.makeText(this, R.string.macro_group_cond_image_select, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Bitmap crop = Bitmap.createBitmap(screen, r.left, r.top, r.width(), r.height());
            java.io.File f = new java.io.File(getCacheDir(), CROP_FILE);
            java.io.FileOutputStream os = new java.io.FileOutputStream(f);
            crop.compress(Bitmap.CompressFormat.PNG, 100, os);
            os.flush();
            os.close();
            crop.recycle();
            android.content.Intent bi = new android.content.Intent(ACTION_CAPTURED);
            bi.setPackage(getPackageName());
            // v215：区域坐标一起回传，文字条件只取坐标不裁模板
            bi.putExtra(EXTRA_RX, r.left);
            bi.putExtra(EXTRA_RY, r.top);
            bi.putExtra(EXTRA_RW, r.width());
            bi.putExtra(EXTRA_RH, r.height());
            sendBroadcast(bi);
            setResult(RESULT_OK, new android.content.Intent());
        } catch (Throwable ignored) {}
        finish();
    }

    /** 框选覆盖层：view 坐标记矩形，按 fitCenter 映射换算回 bitmap 坐标。 */
    static class CropView extends View {
        private float sx = -1f, sy = -1f, ex = -1f, ey = -1f;
        private final Paint dim = new Paint();
        private final Paint border = new Paint();

        CropView(android.content.Context c) {
            super(c);
            dim.setColor(0x66000000);
            border.setColor(0xFFFFFFFF);
            border.setStyle(Paint.Style.STROKE);
            border.setStrokeWidth((int) (2 * c.getResources().getDisplayMetrics().density));
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    sx = e.getX(); sy = e.getY(); ex = sx; ey = sy;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    ex = e.getX(); ey = e.getY();
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                    ex = e.getX(); ey = e.getY();
                    invalidate();
                    return true;
            }
            return false;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (sx < 0) return;
            float l = Math.min(sx, ex), t = Math.min(sy, ey);
            float r = Math.max(sx, ex), b = Math.max(sy, ey);
            canvas.drawRect(0, 0, getWidth(), t, dim);
            canvas.drawRect(0, b, getWidth(), getHeight(), dim);
            canvas.drawRect(0, t, l, b, dim);
            canvas.drawRect(r, t, getWidth(), b, dim);
            canvas.drawRect(l, t, r, b, border);
        }

        Rect cropRectInBitmap(int bmpW, int bmpH) {
            if (sx < 0) return null;
            float vw = getWidth(), vh = getHeight();
            float scale = Math.min(vw / (float) bmpW, vh / (float) bmpH);
            float offX = (vw - bmpW * scale) / 2f;
            float offY = (vh - bmpH * scale) / 2f;
            int l = clamp((int) ((Math.min(sx, ex) - offX) / scale), 0, bmpW);
            int t = clamp((int) ((Math.min(sy, ey) - offY) / scale), 0, bmpH);
            int r = clamp((int) ((Math.max(sx, ex) - offX) / scale), 0, bmpW);
            int b = clamp((int) ((Math.max(sy, ey) - offY) / scale), 0, bmpH);
            if (r - l < 8 || b - t < 8) return null;
            return new Rect(l, t, r, b);
        }

        private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
    }
}
