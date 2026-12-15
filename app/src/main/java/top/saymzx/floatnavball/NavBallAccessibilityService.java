package top.saymzx.floatnavball;

import android.accessibilityservice.AccessibilityService;
import android.view.accessibility.AccessibilityEvent;

/**
 * 无障碍服务：悬浮球的 返回 / 主页 / 多任务 / 通知栏 四个动作依赖它来执行全局操作。
 * 普通前台服务无法调用 performGlobalAction，因此单独拆出这个服务。
 * 用户在「设置 → 无障碍」中启用后，系统会自动维持其运行。
 */
public class NavBallAccessibilityService extends AccessibilityService {

    private static volatile NavBallAccessibilityService instance;

    public static NavBallAccessibilityService getInstance() {
        return instance;
    }

    public static boolean isAvailable() {
        return instance != null;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // 悬浮球不需要监听窗口事件，保持空实现。
    }

    @Override
    public void onInterrupt() {
        // 无需处理。
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }

    /**
     * 执行全局导航动作。
     * @param action {@link AccessibilityService#GLOBAL_ACTION_BACK} /
     *               {@link AccessibilityService#GLOBAL_ACTION_HOME} /
     *               {@link AccessibilityService#GLOBAL_ACTION_RECENTS} /
     *               {@link AccessibilityService#GLOBAL_ACTION_NOTIFICATIONS}
     * @return 是否成功派发
     */
    public boolean performNav(int action) {
        NavBallAccessibilityService svc = instance;
        if (svc == null) return false;
        return svc.performGlobalAction(action);
    }
}
