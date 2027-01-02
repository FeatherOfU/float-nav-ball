package top.saymzx.floatnavball;

import android.app.AlertDialog;
import android.content.Context;
import android.view.Gravity;

/**
 * 重力钉死居中的平台 AlertDialog Builder：部分 OEM 的 DeviceDefault 弹窗主题自带
 * 内部 windowGravity=bottom（盒子 Z Flip5 改实锤：弹窗窗 gr=BOTTOM 贴屏幕底；
 * 该 attr 非公开，主题盖不到），只能在代码里钉。create() 里钉好再 show()，
 * 无论调用方走 .show() 链式还是 .create() 后再 .show() 都不闪跳。
 */
public final class CenteredDialogs {
    private CenteredDialogs() {}

    public static class Builder extends AlertDialog.Builder {
        public Builder(Context context) {
            super(context);
        }

        public Builder(Context context, int themeResId) {
            super(context, themeResId);
        }

        @Override
        public AlertDialog create() {
            AlertDialog d = super.create();
            d.getWindow().setGravity(Gravity.CENTER);
            return d;
        }

        @Override
        public AlertDialog show() {
            AlertDialog d = create();
            d.show();
            return d;
        }
    }
}