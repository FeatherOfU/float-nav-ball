package top.saymzx.floatnavball;

import android.content.Context;
import android.content.ContextWrapper;
import android.hardware.display.DisplayManager;
import android.view.Display;

/**
 * v99 悬浮窗弹窗 context 补丁（主人 2026-12-29 实机崩溃）：
 * ColorOS 浮动工具栏（FloatingToolbarPopup）在文本域 touch-up 时调 context.getDisplay()，
 * Service context 非 visual context，ContextImpl.getDisplay 直接抛
 * UnsupportedOperationException 整进程崩。这里包一层：base 能返回 display 就原样透传
 * （Activity / createDisplayContext 不受影响）；抛了才回退默认 display。
 * 其余一律委托 base（悬浮窗添加行为不变）。
 */
final class VisualContext {

    private VisualContext() {}

    static Context wrap(Context ctx) {
        if (ctx == null) return null;
        if (ctx instanceof Wrap) return ctx;
        return new Wrap(ctx);
    }

    private static final class Wrap extends ContextWrapper {
        Wrap(Context base) { super(base); }

        @Override public Display getDisplay() {
            try {
                return super.getDisplay();
            } catch (UnsupportedOperationException e) {
                DisplayManager dm = getSystemService(DisplayManager.class);
                Display d = dm != null ? dm.getDisplay(Display.DEFAULT_DISPLAY) : null;
                if (d == null) throw e;
                return d;
            }
        }
    }
}