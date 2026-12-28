package top.saymzx.floatnavball;

import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.SurfaceControl;

import java.lang.reflect.Method;
import java.util.concurrent.Executor;

/**
 * 虚拟显示器工作台的「有界任务显示区域」：移植 PaperFly LiveCanvasArea 的机制。
 *
 * 一个容器虚拟显示器里建若干 TaskDisplayArea（左/右/上/下半区），应用用
 * ActivityOptions.setLaunchTaskDisplayArea 直接拉进区域；分隔条拖拽 = 对区域 token
 * 发 WindowContainerTransaction.setBounds，应用在原窗口里重排——不拆显示、不重拉、
 * 不丢状态；区域上 setIgnoreOrientationRequest(true) 让锁朝向应用也肯跟随区域尺寸，
 * 消掉长宽比 letterbox 黑边。
 *
 * 全是隐藏 API 反射；PaperFly 先例：同一组调用在 targetSdk 34 上可用。
 */
final class WorkbenchArea {

    private static final String TAG = "WbArea";

    private final Object organizer;
    private final Class<?> orgType;
    private final Class<?> wctType;
    private final Class<?> tokenType;
    private final Object token;
    private final int displayId;
    private final String name;

    private WorkbenchArea(Object organizer, Class<?> orgType, Class<?> wctType,
                          Class<?> tokenType, Object token, int displayId, String name) {
        this.organizer = organizer;
        this.orgType = orgType;
        this.wctType = wctType;
        this.tokenType = tokenType;
        this.token = token;
        this.displayId = displayId;
        this.name = name;
    }

    static WorkbenchArea create(int displayId, String name) throws Exception {
        Class<?> orgType = Class.forName("android.window.DisplayAreaOrganizer");
        Class<?> wctType = Class.forName("android.window.WindowContainerTransaction");
        Class<?> tokenType = Class.forName("android.window.WindowContainerToken");
        Object organizer;
        try {
            organizer = orgType.getConstructor(Executor.class)
                    .newInstance((Executor) cmd -> new Handler(Looper.getMainLooper()).post(cmd));
        } catch (NoSuchMethodException e) {
            // 老系统（Android 14 等）没有 Executor 构造，退到无参
            try {
                organizer = orgType.getConstructor().newInstance();
            } catch (NoSuchMethodException e2) {
                StringBuilder ctors = new StringBuilder();
                for (java.lang.reflect.Constructor<?> c : orgType.getDeclaredConstructors()) {
                    ctors.append(c).append("; ");
                }
                StringBuilder methods = new StringBuilder();
                for (Method m : orgType.getDeclaredMethods()) methods.append(m.getName()).append(" ");
                Log.w(TAG, "DisplayAreaOrganizer api: ctors=" + ctors + " methods=" + methods);
                throw e2;
            }
        }
        Object appeared = orgType.getMethod("createTaskDisplayArea",
                        int.class, int.class, String.class)
                .invoke(organizer, displayId, 0, name);
        Object info = appeared.getClass().getMethod("getDisplayAreaInfo").invoke(appeared);
        Object token = info.getClass().getField("token").get(info);
        // WM 持有区域 surface，我们不动画不截图不替换
        Object leash = appeared.getClass().getMethod("getLeash").invoke(appeared);
        if (leash instanceof SurfaceControl) ((SurfaceControl) leash).release();
        return new WorkbenchArea(organizer, orgType, wctType, tokenType, token, displayId, name);
    }

    /** 区域边界 + 密度/尺寸配置；应用收到配置变化在原窗口重排。 */
    void resize(int width, int height, int density) throws Exception {
        if (width < 100 || height < 100 || density < 100 || density > 640) {
            throw new IllegalArgumentException("area size invalid: " + width + "x" + height);
        }
        Object wct = wctType.getConstructor().newInstance();
        wctType.getMethod("setBounds", tokenType, Rect.class)
                .invoke(wct, token, new Rect(0, 0, width, height));
        wctType.getMethod("setDensityDpi", tokenType, int.class).invoke(wct, token, density);
        int wd = width * 160 / density;
        int hd = height * 160 / density;
        wctType.getMethod("setScreenSizeDp", tokenType, int.class, int.class)
                .invoke(wct, token, wd, hd);
        wctType.getMethod("setSmallestScreenWidthDp", tokenType, int.class)
                .invoke(wct, token, Math.min(wd, hd));
        // 锁朝向的应用也跟随区域尺寸，不做 letterbox（黑边的根子之一）
        wctType.getMethod("setIgnoreOrientationRequest", tokenType, boolean.class)
                .invoke(wct, token, true);
        wctType.getMethod("applyTransaction", wctType).invoke(organizer, wct);
        Log.i(TAG, "area resized display=" + displayId + " " + name + " " + width + "x" + height);
    }

    Object token() {
        return token;
    }

    int displayId() {
        return displayId;
    }

    void close() {
        try {
            orgType.getMethod("unregisterOrganizer").invoke(organizer);
        } catch (Throwable t) {
            Log.d(TAG, "organizer already gone display=" + displayId);
        }
    }
}