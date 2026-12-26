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
        // 划掉任务卡片后进程被杀，系统会重新绑定无障碍服务（它由系统托管、会被拉起来）。
        // 这时如果悬浮球还开着但 FloatBallService 没在跑，就把球补拉回来（自动恢复的一条兜底路径）。
        try {
            if (Prefs.isEnabled(this) && !FloatBallService.isRunning()
                    && android.provider.Settings.canDrawOverlays(this)) {
                androidx.core.content.ContextCompat.startForegroundService(this,
                        new android.content.Intent(this, FloatBallService.class));
            }
        } catch (Throwable ignored) {
        }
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
        hideMacroStopBubble();
        hideMacroTouch();
        instance = null;
        super.onDestroy();
    }

    /** #39：把当前剪贴板插到当前聚焦的可编辑节点（ACTION_PASTE，插到光标处）。无聚焦可编辑节点则返回 false。 */
    public boolean tryPasteFocused() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return false;
            AccessibilityNodeInfo target = findFocusedEditable(root);
            if (target == null) return false;
            return target.performAction(AccessibilityNodeInfo.ACTION_PASTE);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static AccessibilityNodeInfo findFocusedEditable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isFocused() && node.isEditable()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo found = findFocusedEditable(node.getChild(i));
            if (found != null) return found;
        }
        return null;
    }

    // ---------------- #24 操作录制：回放时的「停止回放」小气泡 ----------------

    private android.view.View macroStopView;
    private android.widget.TextView macroStopProgress;
    private android.view.WindowManager macroStopWm;
    private android.view.WindowManager.LayoutParams macroStopLp;
    private int macroStopScreenW;

    /**
     * 回放宏时显示一个可点的「停止回放」小气泡（无障碍悬浮窗）。
     * 固定在屏幕顶部中间（录屏一般很少点到那儿），按钮做小一点。
     * #47：气泡右侧带一行进度文字（第 N/M 步 · 步骤名），由 setMacroProgress 更新。
     */
    public void showMacroStopBubble(final Runnable onClick) {
        hideMacroStopBubble();
        try {
            android.view.WindowManager wm = (android.view.WindowManager) getSystemService(WINDOW_SERVICE);
            if (wm == null) return;
            float d = getResources().getDisplayMetrics().density;

            android.widget.LinearLayout box = new android.widget.LinearLayout(this);
            box.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            box.setGravity(android.view.Gravity.CENTER_VERTICAL);

            android.widget.TextView stop = new android.widget.TextView(this);
            stop.setText("■ 停止回放");
            stop.setTextColor(0xFFFFFFFF);
            stop.setTextSize(11f);
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor(0xCC8B0000);
            bg.setCornerRadius(12 * d);
            stop.setBackground(bg);
            stop.setPadding((int) (8 * d), (int) (3 * d), (int) (8 * d), (int) (3 * d));
            box.addView(stop);

            android.widget.TextView prog = new android.widget.TextView(this);
            prog.setTextColor(0xFFFFFFFF);
            prog.setTextSize(11f);
            prog.setMaxLines(1);
            prog.setEllipsize(android.text.TextUtils.TruncateAt.END);
            prog.setMaxWidth((int) (320 * d));
            android.graphics.drawable.GradientDrawable pbg = new android.graphics.drawable.GradientDrawable();
            pbg.setColor(0xCC2B2F36);
            pbg.setCornerRadius(12 * d);
            prog.setBackground(pbg);
            prog.setPadding((int) (8 * d), (int) (3 * d), (int) (8 * d), (int) (3 * d));
            prog.setVisibility(android.view.View.GONE);
            android.widget.LinearLayout.LayoutParams plp = new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
            plp.leftMargin = (int) (6 * d);
            box.addView(prog, plp);

            box.setOnClickListener(v -> {
                if (onClick != null) onClick.run();
            });
            box.measure(android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED),
                    android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED));
            final int bw = box.getMeasuredWidth(), bh = box.getMeasuredHeight();
            android.graphics.Point sz = new android.graphics.Point();
            wm.getDefaultDisplay().getRealSize(sz);
            final int W = sz.x, H = sz.y;
            final int guard = stopBubbleTopGuardPx();
            final android.view.WindowManager.LayoutParams lp = new android.view.WindowManager.LayoutParams(
                    android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                    android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                    android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    android.graphics.PixelFormat.TRANSLUCENT);
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
            lp.x = Math.max(0, (W - bw) / 2); // 默认屏幕顶部中间
            lp.y = guard;                      // 避开状态栏触摸热区（和悬浮球一样留 guard）
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                lp.layoutInDisplayCutoutMode =
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            }
            if (android.os.Build.VERSION.SDK_INT >= 30) lp.setFitInsetsTypes(0);
            // 可以按住拖动（松手不动 = 点击停止）
            box.setOnTouchListener(new android.view.View.OnTouchListener() {
                float downX, downY;
                int startX, startY;
                boolean moved;
                @Override public boolean onTouch(android.view.View view, android.view.MotionEvent e) {
                    switch (e.getActionMasked()) {
                        case android.view.MotionEvent.ACTION_DOWN:
                            downX = e.getRawX(); downY = e.getRawY();
                            startX = lp.x; startY = lp.y; moved = false;
                            return true;
                        case android.view.MotionEvent.ACTION_MOVE: {
                            float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                            if (!moved && (Math.abs(dx) > 6 * d || Math.abs(dy) > 6 * d)) moved = true;
                            if (moved) {
                                lp.x = Math.max(0, Math.min(startX + (int) dx, W - bw));
                                lp.y = Math.max(guard, Math.min(startY + (int) dy, H - bh));
                                try { wm.updateViewLayout(view, lp); } catch (Throwable ignored) {}
                            }
                            return true;
                        }
                        case android.view.MotionEvent.ACTION_UP:
                            if (!moved) view.performClick();
                            return true;
                        case android.view.MotionEvent.ACTION_CANCEL:
                            return true;
                    }
                    return false;
                }
            });
            wm.addView(box, lp);
            macroStopView = box;
            macroStopProgress = prog;
            macroStopWm = wm;
            macroStopLp = lp;
            macroStopScreenW = W;
        } catch (Throwable ignored) {}
    }

    /** #47：更新回放气泡上的进度文字（空字符串则隐藏进度）。 */
    public void setMacroProgress(String text) {
        try {
            if (macroStopProgress == null || macroStopView == null) return;
            if (text == null) text = "";
            if (text.contentEquals(macroStopProgress.getText())) return;
            macroStopProgress.setText(text);
            macroStopProgress.setVisibility(text.isEmpty() ? android.view.View.GONE : android.view.View.VISIBLE);
            if (macroStopLp != null && macroStopWm != null) {
                macroStopView.measure(
                        android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED),
                        android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED));
                int bw = macroStopView.getMeasuredWidth();
                macroStopLp.x = Math.max(0, (macroStopScreenW - bw) / 2);
                macroStopWm.updateViewLayout(macroStopView, macroStopLp);
            }
        } catch (Throwable ignored) {}
    }

    /** 「停止回放」气泡的顶部安全高度：避开状态栏触摸热区（和悬浮球的 topGuard 一样）。 */
    private int stopBubbleTopGuardPx() {
        float d = getResources().getDisplayMetrics().density;
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        int sb = id > 0 ? getResources().getDimensionPixelSize(id) : 0;
        return Math.max(sb + (int) (8 * d), (int) (70 * d));
    }

    /** 在「停止回放」气泡上派一个点按手势：新 gesture 会把正在回放的旧手势取消掉（系统规定）。 */
    public boolean cancelMacroGestureByBubbleTap() {
        try {
            if (macroStopView == null) return false;
            int[] loc = new int[2];
            macroStopView.getLocationOnScreen(loc);
            float cx = loc[0] + macroStopView.getWidth() / 2f;
            float cy = loc[1] + macroStopView.getHeight() / 2f;
            android.graphics.Path p = new android.graphics.Path();
            p.moveTo(cx, cy);
            android.accessibilityservice.GestureDescription gd =
                    new android.accessibilityservice.GestureDescription.Builder()
                            .addStroke(new android.accessibilityservice.GestureDescription.StrokeDescription(p, 0, 20))
                            .build();
            return dispatchGesture(gd, null, null);
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------------- #24 回放时的触点圆点浮层（全屏、不可触摸，只负责画） ----------------

    private MacroTouchView macroTouchView;

    public void showMacroTouch() {
        if (macroTouchView != null) return;
        try {
            android.view.WindowManager wm = (android.view.WindowManager) getSystemService(WINDOW_SERVICE);
            if (wm == null) return;
            MacroTouchView v = new MacroTouchView(this);
            android.view.WindowManager.LayoutParams lp = new android.view.WindowManager.LayoutParams(
                    android.view.WindowManager.LayoutParams.MATCH_PARENT,
                    android.view.WindowManager.LayoutParams.MATCH_PARENT,
                    android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                            | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    android.graphics.PixelFormat.TRANSLUCENT);
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                lp.layoutInDisplayCutoutMode =
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            }
            if (android.os.Build.VERSION.SDK_INT >= 30) lp.setFitInsetsTypes(0);
            wm.addView(v, lp);
            macroTouchView = v;
        } catch (Throwable ignored) {}
    }

    public void setMacroTouchMacro(org.json.JSONObject m, long startUptime) {
        try { if (macroTouchView != null) macroTouchView.setMacro(m, startUptime); } catch (Throwable ignored) {}
    }

    public void clearMacroTouch() {
        try { if (macroTouchView != null) macroTouchView.clear(); } catch (Throwable ignored) {}
    }

    public void hideMacroTouch() {
        try {
            if (macroTouchView != null) {
                android.view.WindowManager wm = (android.view.WindowManager) getSystemService(WINDOW_SERVICE);
                if (wm != null) wm.removeViewImmediate(macroTouchView);
            }
        } catch (Throwable ignored) {}
        macroTouchView = null;
    }

    public void hideMacroStopBubble() {
        try {
            if (macroStopView != null) {
                android.view.WindowManager wm = (android.view.WindowManager) getSystemService(WINDOW_SERVICE);
                if (wm != null) wm.removeView(macroStopView);
            }
        } catch (Throwable ignored) {}
        macroStopView = null;
        macroStopProgress = null;
        macroStopWm = null;
        macroStopLp = null;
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

    /** 当前前台应用的包名（跳过自身无障碍窗），用于 #44 条件判断。 */
    public String currentForegroundPackage() {
        try {
            List<AccessibilityWindowInfo> wins = getWindows();
            if (wins == null) return "";
            String self = getPackageName();
            for (AccessibilityWindowInfo w : wins) {
                if (w == null || !w.isActive()) continue;
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) continue;
                CharSequence pn = root.getPackageName();
                if (pn != null && !self.equals(pn.toString())) return pn.toString();
            }
        } catch (Throwable ignored) {}
        return "";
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
