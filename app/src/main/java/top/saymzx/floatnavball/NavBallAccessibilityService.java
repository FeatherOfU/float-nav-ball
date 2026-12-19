package top.saymzx.floatnavball;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;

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

    /**
     * 用真实触摸手势点节点的中心（dispatchGesture）。
     * ACTION_CLICK 对一加最近任务的「更多」按钮没效果（点了反而退出了最近任务），
     * 改用坐标点按，和手指点一样。
     */
    public boolean tapNodeCenter(AccessibilityNodeInfo node) {
        try {
            if (node == null) return false;
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            if (r.width() <= 0 || r.height() <= 0) return false;
            return tapPoint(r.left + r.width() / 2f, r.top + r.height() / 2f);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 节点所在窗口根节点的 bounds（决定了这批无障碍坐标用的是哪个空间）。找不到返回 null。 */
    public int[] windowBoundsOf(AccessibilityNodeInfo node) {
        try {
            if (node == null) return null;
            AccessibilityNodeInfo p = node;
            int guard = 0;
            while (guard++ < 60) {
                AccessibilityNodeInfo par = p.getParent();
                if (par == null) break;
                p = par;
            }
            Rect r = new Rect();
            p.getBoundsInScreen(r);
            if (r.width() > 0 && r.height() > 0) return new int[]{r.left, r.top, r.right, r.bottom};
        } catch (Throwable ignored) {}
        return null;
    }

    /** 在指定屏幕坐标打一个真实触摸点。 */
    public boolean tapPoint(float x, float y) {
        try {
            android.graphics.Path path = new android.graphics.Path();
            path.moveTo(x, y);
            android.accessibilityservice.GestureDescription.Builder gb =
                    new android.accessibilityservice.GestureDescription.Builder();
            gb.addStroke(new android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 60));
            return dispatchGesture(gb.build(), null, null);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 屏幕上做一次滑动手势（dispatchGesture）。 */
    public boolean swipe(float x1, float y1, float x2, float y2, long durationMs) {
        try {
            android.graphics.Path path = new android.graphics.Path();
            path.moveTo(x1, y1);
            path.lineTo(x2, y2);
            android.accessibilityservice.GestureDescription.Builder gb =
                    new android.accessibilityservice.GestureDescription.Builder();
            gb.addStroke(new android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, durationMs));
            return dispatchGesture(gb.build(), null, null);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 所有 desc="更多" 的可点击节点（最近任务卡片上的 ⋮ 按钮）。 */
    public java.util.ArrayList<AccessibilityNodeInfo> findAllMoreButtons() {
        java.util.ArrayList<AccessibilityNodeInfo> out = new java.util.ArrayList<>();
        try {
            List<AccessibilityWindowInfo> wins = getWindows();
            if (wins == null) return out;
            for (AccessibilityWindowInfo w : wins) {
                if (w == null) continue;
                collectClickableByDesc(w.getRoot(), "更多", out);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private void collectClickableByDesc(AccessibilityNodeInfo n, String desc,
                                        java.util.ArrayList<AccessibilityNodeInfo> out) {
        if (n == null) return;
        CharSequence d = n.getContentDescription();
        if (d != null && desc.contentEquals(d) && n.isClickable()) out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) collectClickableByDesc(n.getChild(i), desc, out);
    }

    /** 当前活动（active）窗口是否属于 pkg —— 用于判断目标应用已到前台。 */
    public boolean isPackageActive(String pkg) {
        try {
            List<AccessibilityWindowInfo> wins = getWindows();
            if (wins == null) return false;
            for (AccessibilityWindowInfo w : wins) {
                if (w == null || !w.isActive()) continue;
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) continue;
                CharSequence pn = root.getPackageName();
                if (pn != null && pn.toString().equals(pkg)) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    /** 粗略判断最近任务界面是否在屏（卡片上都有 desc="更多" 的 ImageButton）。 */
    public boolean hasRecentsCards() {
        try {
            List<AccessibilityWindowInfo> wins = getWindows();
            if (wins == null) return false;
            for (AccessibilityWindowInfo w : wins) {
                if (w == null) continue;
                AccessibilityNodeInfo n = findInTree(w.getRoot(), "更多", false);
                if (n != null && n.isClickable()) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    // ---------------- 分屏实验：在无障碍节点树里查找/点击 ----------------

    /** 在所有窗口里找 contentDescription 等于 desc 的节点。 */
    public AccessibilityNodeInfo findNodeByDesc(String desc) {
        try {
            List<AccessibilityWindowInfo> wins = getWindows();
            if (wins == null) return null;
            for (AccessibilityWindowInfo w : wins) {
                if (w == null) continue;
                AccessibilityNodeInfo r = findInTree(w.getRoot(), desc, false);
                if (r != null) return r;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /** 最近任务卡片（desc=应用名）里的「更多」按钮。先忽略大小写精确匹配，再退到包含匹配。 */
    public AccessibilityNodeInfo findCardMoreButton(String label) {
        try {
            List<AccessibilityWindowInfo> wins = getWindows();
            if (wins == null) return null;
            String want = label == null ? "" : label.trim();
            if (want.isEmpty()) return null;
            for (int pass = 0; pass < 2; pass++) {
                for (AccessibilityWindowInfo w : wins) {
                    if (w == null) continue;
                    AccessibilityNodeInfo root = w.getRoot();
                    if (root == null) continue;
                    java.util.ArrayList<AccessibilityNodeInfo> cards = new java.util.ArrayList<>();
                    collectByDesc(root, want, cards, pass == 1);
                    for (AccessibilityNodeInfo card : cards) {
                        AccessibilityNodeInfo more = findInTree(card, "更多", false);
                        if (more != null && more.isClickable()) return more;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /** 找 text/desc 含 needle 的节点，并向上找可点击祖先（菜单项的文字通常不可点，外层可点）。 */
    public AccessibilityNodeInfo findClickableByText(String needle) {
        try {
            List<AccessibilityWindowInfo> wins = getWindows();
            if (wins == null) return null;
            for (AccessibilityWindowInfo w : wins) {
                if (w == null) continue;
                AccessibilityNodeInfo node = findInTree(w.getRoot(), needle, true);
                if (node != null) {
                    AccessibilityNodeInfo cur = node;
                    int guard = 0;
                    while (cur != null && !cur.isClickable() && guard++ < 10) cur = cur.getParent();
                    return (cur != null && cur.isClickable()) ? cur : node;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private AccessibilityNodeInfo findInTree(AccessibilityNodeInfo n, String needle, boolean contains) {
        if (n == null) return null;
        CharSequence t = n.getText();
        CharSequence d = n.getContentDescription();
        boolean hit;
        if (contains) {
            hit = (t != null && t.toString().contains(needle))
                    || (d != null && d.toString().contains(needle));
        } else {
            hit = (d != null && d.toString().equals(needle))
                    || (t != null && t.toString().equals(needle));
        }
        if (hit) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo r = findInTree(n.getChild(i), needle, contains);
            if (r != null) return r;
        }
        return null;
    }

    private void collectByDesc(AccessibilityNodeInfo n, String desc,
                               java.util.ArrayList<AccessibilityNodeInfo> out, boolean contains) {
        if (n == null) return;
        CharSequence d = n.getContentDescription();
        if (d != null) {
            String ds = d.toString().trim();
            String want = desc.toLowerCase(java.util.Locale.ROOT);
            if (contains ? ds.toLowerCase(java.util.Locale.ROOT).contains(want)
                    : ds.equalsIgnoreCase(desc)) out.add(n);
        }
        for (int i = 0; i < n.getChildCount(); i++) collectByDesc(n.getChild(i), desc, out, contains);
    }

    /** 分屏实验：把当前所有无障碍窗口的节点摘要成文本，用于查看最近任务界面的结构。 */
    public String dumpWindows() {
        StringBuilder sb = new StringBuilder();
        try {
            List<AccessibilityWindowInfo> wins = getWindows();
            if (wins == null || wins.isEmpty()) {
                sb.append("(no windows)\n");
            } else {
                for (AccessibilityWindowInfo w : wins) {
                    if (w == null) continue;
                    sb.append("== window id=").append(w.getId())
                            .append(" type=").append(w.getType())
                            .append(w.isActive() ? " active" : "")
                            .append(w.isFocused() ? " focused" : "")
                            .append(" title=").append(w.getTitle()).append("\n");
                    AccessibilityNodeInfo root = w.getRoot();
                    if (root != null) dumpNode(root, sb, 1);
                }
            }
        } catch (Throwable t) {
            sb.append("err: ").append(t).append("\n");
        }
        if (sb.length() > 20000) {
            return sb.substring(0, 20000) + "\n...(已截断)";
        }
        return sb.toString();
    }

    private void dumpNode(AccessibilityNodeInfo n, StringBuilder sb, int depth) {
        if (n == null || depth > 40) return;
        CharSequence txt = n.getText();
        CharSequence desc = n.getContentDescription();
        String cls = String.valueOf(n.getClassName());
        int dot = cls.lastIndexOf('.');
        if (dot >= 0) cls = cls.substring(dot + 1);
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        for (int i = 0; i < depth; i++) sb.append(' ');
        sb.append(cls);
        if (txt != null && txt.length() > 0) sb.append(" text=\"").append(txt).append('"');
        if (desc != null && desc.length() > 0) sb.append(" desc=\"").append(desc).append('"');
        if (n.isClickable()) sb.append(" click");
        if (n.isLongClickable()) sb.append(" long");
        if (n.isScrollable()) sb.append(" scroll");
        String id = n.getViewIdResourceName();
        if (id != null) sb.append(" id=").append(id);
        sb.append(" [").append(r.left).append(',').append(r.top).append("][")
                .append(r.right).append(',').append(r.bottom).append("]\n");
        for (int i = 0; i < n.getChildCount(); i++) {
            dumpNode(n.getChild(i), sb, depth + 1);
        }
    }
}
