package top.saymzx.floatnavball;

import android.accessibilityservice.AccessibilityService;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 动作库：把导航动作抽象成稳定 ID，供菜单项与手势自由绑定。
 * 执行统一走 run(ctx, id)：系统动作 -> 无障碍全局动作；应用内动作 -> 对应实现。
 */
public final class ActionRegistry {

    // ---- 稳定 ID ----
    public static final String A_BACK = "back";
    public static final String A_HOME = "home";
    public static final String A_RECENTS = "recents";
    public static final String A_NOTIFICATIONS = "notifications";
    public static final String A_QUICK_SETTINGS = "quick_settings";
    public static final String A_LOCK_SCREEN = "lock_screen";
    public static final String A_POWER_DIALOG = "power_dialog";
    public static final String A_SCREENSHOT = "screenshot";
    public static final String A_SCREEN_RECORD = "screen_record";
    public static final String A_A11Y_SETTINGS = "a11y_settings";
    public static final String A_A11Y_BUTTON_SETTINGS = "a11y_button_settings";
    public static final String A_SIDE_PANEL = "side_panel";
    public static final String A_OPEN_MENU = "open_menu";
    public static final String A_APP_SETTINGS = "app_settings";
    public static final String A_SYSTEM_SETTINGS = "system_settings";
    public static final String A_LAUNCH_APP = "launch_app";
    public static final String A_FLOAT_APP = "float_app";
    public static final String A_SPLIT_APP = "split_app";
    public static final String A_MACRO = "macro_play";
    public static final String A_MACRO_REC = "macro_record";
    public static final String A_TORCH = "torch";
    public static final String A_VOLUME = "volume";
    public static final String A_CLIPBOARD = "clipboard";
    public static final String A_NONE = ""; // 不绑定

    public static final class Action {
        public final String id;
        public final int nameRes;
        public final int iconRes;
        public final String iconKey;   // 逻辑图标名，供图标风格切换时按当前套解析
        public final int minApi;      // 0 = 无门槛
        public final boolean system;  // true=系统全局动作, false=应用内动作

        Action(String id, int nameRes, int iconRes, String iconKey, int minApi, boolean system) {
            this.id = id;
            this.nameRes = nameRes;
            this.iconRes = iconRes;
            this.iconKey = iconKey;
            this.minApi = minApi;
            this.system = system;
        }

        public boolean available() {
            return Build.VERSION.SDK_INT >= minApi;
        }
    }

    private static final List<Action> ALL = Arrays.asList(
            new Action(A_BACK, R.string.action_back, R.drawable.ic_back, "back", 18, true),
            new Action(A_HOME, R.string.action_home, R.drawable.ic_home, "home", 18, true),
            new Action(A_RECENTS, R.string.action_recents, R.drawable.ic_recents, "recents", 18, true),
            new Action(A_NOTIFICATIONS, R.string.action_notifications, R.drawable.ic_shade, "shade", 18, true),
            new Action(A_QUICK_SETTINGS, R.string.act_quick_settings, R.drawable.ic_shade, "shade", 18, true),
            new Action(A_LOCK_SCREEN, R.string.act_lock_screen, R.drawable.ic_lock, "lock", 28, true),
            new Action(A_POWER_DIALOG, R.string.act_power_dialog, R.drawable.ic_power, "power", 28, true),
            new Action(A_SCREENSHOT, R.string.act_screenshot, R.drawable.ic_screenshot, "screenshot", 34, true),
            new Action(A_SCREEN_RECORD, R.string.act_screen_record, R.drawable.ic_screenshot, "screenshot", 21, false),
            new Action(A_A11Y_SETTINGS, R.string.act_a11y_settings, R.drawable.ic_settings, "settings", 0, false),
            new Action(A_A11Y_BUTTON_SETTINGS, R.string.act_a11y_button_settings, R.drawable.ic_settings, "settings", 0, false),
            new Action(A_SIDE_PANEL, R.string.action_side_panel, R.drawable.ic_panel, "panel", 0, false),
            new Action(A_OPEN_MENU, R.string.act_open_menu, R.drawable.ic_menu_lines, "menu_lines", 0, false),
            new Action(A_APP_SETTINGS, R.string.act_app_settings, R.drawable.ic_settings, "settings", 0, false),
            new Action(A_SYSTEM_SETTINGS, R.string.act_system_settings, R.drawable.ic_settings, "settings", 0, false),
            new Action(A_LAUNCH_APP, R.string.act_launch_app, R.drawable.ic_home, "home", 0, false),
            new Action(A_FLOAT_APP, R.string.act_float_app, R.drawable.ic_recents, "recents", 0, false),
            new Action(A_SPLIT_APP, R.string.act_split_app, R.drawable.ic_recents, "recents", 0, false),
        new Action(A_MACRO, R.string.act_macro, R.drawable.ic_recents, "recents", 0, false),
        new Action(A_MACRO_REC, R.string.act_macro_record, R.drawable.ic_recents, "recents", 0, false),
            new Action(A_TORCH, R.string.act_torch, R.drawable.ic_torch, "torch", 0, false),
            new Action(A_VOLUME, R.string.act_volume, R.drawable.ic_volume, "volume", 0, false),
            new Action(A_CLIPBOARD, R.string.act_clipboard, R.drawable.ic_settings, "settings", 0, false)
    );

    /** 当前图标风格下该动作的图标资源。 */
    public static int iconRes(Context ctx, Action action) {
        if (action == null) return R.drawable.ic_settings;
        return IconSet.resolve(ctx, action.iconKey);
    }

    /** 是否显示真实应用图标的带参数动作（启动应用 / 小窗打开应用）。 */
    public static boolean usesAppIcon(String id) {
        return A_LAUNCH_APP.equals(id) || A_FLOAT_APP.equals(id) || A_SPLIT_APP.equals(id);
    }

    /** 绑定串对应的图标 Drawable：启动应用动作显示真实应用图标，其余按图标风格。 */
    public static android.graphics.drawable.Drawable iconDrawable(Context ctx, String binding) {
        String id = actionIdOf(binding);
        if (usesAppIcon(id)) {
            String pkg = paramOf(binding);
            if (pkg != null && !pkg.isEmpty()) {
                try {
                    android.graphics.drawable.Drawable d = ctx.getPackageManager().getApplicationIcon(pkg);
                    if (d != null) return d;
                } catch (Throwable ignored) { }
            }
        }
        return androidx.core.content.ContextCompat.getDrawable(ctx, iconRes(ctx, find(id)));
    }

    private ActionRegistry() {}

    public static List<Action> all() {
        return ALL;
    }

    /** 当前可用的动作列表：录屏动作只有在实验室选了路线后才出现；分屏动作只在实验室开关打开后出现。 */
    public static List<Action> availableActions(Context ctx) {
        boolean record = Prefs.isRecordEnabled(ctx);
        boolean split = Prefs.isPanelSplitEnabled(ctx);
        if (record && split) return ALL;
        List<Action> list = new ArrayList<>();
        for (Action a : ALL) {
            if (!record && A_SCREEN_RECORD.equals(a.id)) continue;
            if (!split && A_SPLIT_APP.equals(a.id)) continue;
            list.add(a);
        }
        return list;
    }

    public static Action find(String id) {
        if (id == null) return null;
        for (Action a : ALL) if (a.id.equals(id)) return a;
        return null;
    }

    /** 绑定串格式：动作ID 或 动作ID|参数。参数随绑定走，多个手势可绑不同应用/音量流。 */
    public static String actionIdOf(String binding) {
        if (binding == null) return A_NONE;
        int p = binding.indexOf('|');
        return p < 0 ? binding : binding.substring(0, p);
    }

    public static String paramOf(String binding) {
        if (binding == null) return "";
        int p = binding.indexOf('|');
        return p < 0 ? "" : binding.substring(p + 1);
    }

    public static String makeBinding(String actionId, String param) {
        if (param == null || param.isEmpty()) return actionId;
        return actionId + "|" + param;
    }

    /** 显示名：带参数时附上应用名 / 音量流名。 */
    public static String name(Context ctx, String binding) {
        String id = actionIdOf(binding);
        Action a = find(id);
        if (a == null) return ctx.getString(R.string.act_none);
        String base = ctx.getString(a.nameRes);
        String param = paramOf(binding);
        if (usesAppIcon(id) && !param.isEmpty()) {
            String label = appLabel(ctx, param);
            return base + (label.isEmpty() ? "" : "：" + label);
        }
        if (A_VOLUME.equals(id) && !param.isEmpty()) {
            return base + "：" + volumeStreamName(ctx, param);
        }
        if (A_CLIPBOARD.equals(id) && !param.isEmpty()) {
            org.json.JSONObject p = ClipboardPhrases.get(ctx, param);
            return base + (p == null ? "：" + ctx.getString(R.string.clipboard_phrase_gone)
                    : "：" + p.optString("name"));
        }
        if (A_MACRO.equals(id) && !param.isEmpty()) {
            if (param.startsWith("g:")) {
                org.json.JSONObject g = MacroStore.getGroup(ctx, param.substring(2));
                return base + "：" + (g == null ? ctx.getString(R.string.macro_not_found) : MacroStore.name(g))
                        + ctx.getString(R.string.macro_group_suffix);
            }
            org.json.JSONObject m = MacroStore.get(ctx, param);
            return base + "：" + (m == null ? ctx.getString(R.string.macro_not_found) : MacroStore.name(m));
        }
        return base;
    }

    private static String appLabel(Context ctx, String pkg) {
        try {
            android.content.pm.ApplicationInfo ai = ctx.getPackageManager()
                    .getApplicationInfo(pkg, 0);
            return String.valueOf(ctx.getPackageManager().getApplicationLabel(ai));
        } catch (Throwable t) {
            return "";
        }
    }

    private static String volumeStreamName(Context ctx, String param) {
        try {
            int s = Integer.parseInt(param);
            switch (s) {
                case android.media.AudioManager.STREAM_MUSIC: return ctx.getString(R.string.vol_music);
                case android.media.AudioManager.STREAM_RING: return ctx.getString(R.string.vol_ring);
                case android.media.AudioManager.STREAM_ALARM: return ctx.getString(R.string.vol_alarm);
                case android.media.AudioManager.STREAM_NOTIFICATION: return ctx.getString(R.string.vol_notification);
                default: return ctx.getString(R.string.vol_music);
            }
        } catch (Throwable t) {
            return ctx.getString(R.string.vol_music);
        }
    }

    /** 执行一个动作。systemAction 回调用于把 int 交给无障碍服务。 */
    public static void run(Context ctx, String binding, SystemActionRunner runner) {
        String id = actionIdOf(binding);
        String param = paramOf(binding);
        if (id == null || id.isEmpty()) return;
        try {
            switch (id) {
                case A_BACK:       runner.run(AccessibilityService.GLOBAL_ACTION_BACK); break;
                case A_HOME:       runner.run(AccessibilityService.GLOBAL_ACTION_HOME); break;
                case A_RECENTS:    runner.run(AccessibilityService.GLOBAL_ACTION_RECENTS); break;
                case A_NOTIFICATIONS: runner.run(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS); break;
                case A_QUICK_SETTINGS: runner.run(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS); break;
                case A_LOCK_SCREEN:
                    if (Build.VERSION.SDK_INT >= 28) runner.run(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN);
                    break;
                case A_POWER_DIALOG:
                    if (Build.VERSION.SDK_INT >= 28) runner.run(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG);
                    break;
                case A_SCREENSHOT:
                    if (Build.VERSION.SDK_INT >= 34) runner.run(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT);
                    break;
                case A_SCREEN_RECORD:
                    toggleScreenRecord(ctx);
                    break;
                case A_A11Y_SETTINGS:
                    ctx.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    break;
                case A_A11Y_BUTTON_SETTINGS:
                    // 无障碍按钮设置无标准公开 Intent，退化为打开无障碍设置页
                    ctx.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    break;
                case A_SIDE_PANEL:
                    if (ctx instanceof SidePanelHost) ((SidePanelHost) ctx).openSidePanel();
                    break;
                case A_OPEN_MENU:
                    if (ctx instanceof OpenMenuHost) ((OpenMenuHost) ctx).openBallMenu();
                    break;
                case A_APP_SETTINGS:
                    if (ctx instanceof AppSettingsHost) ((AppSettingsHost) ctx).openAppSettings();
                    break;
                case A_SYSTEM_SETTINGS:
                    if (ctx instanceof SystemSettingsHost) ((SystemSettingsHost) ctx).openSystemSettings();
                    break;
                case A_LAUNCH_APP:
                    launchApp(ctx, param);
                    break;
                case A_FLOAT_APP:
                    openInFloatWindow(ctx, param, null);
                    break;
                case A_SPLIT_APP:
                    trySplitByForeground(ctx, param);
                    break;
                case A_MACRO:
                    if (param == null || param.isEmpty()) {
                        Toast.makeText(ctx, R.string.macro_not_found, Toast.LENGTH_SHORT).show();
                    } else if (param.startsWith("g:")) {
                        MacroPlayer.toggleGroup(ctx, param.substring(2));
                    } else {
                        MacroPlayer.toggle(ctx, param);
                    }
                    break;
                case A_MACRO_REC:
                    startMacroRecordControl(ctx);
                    break;
                case A_TORCH:
                    toggleTorch(ctx);
                    break;
                case A_VOLUME:
                    adjustVolume(ctx, param);
                    break;
                case A_CLIPBOARD:
                    ClipboardPhraseMenu.show(ctx);
                    break;
                default: break;
            }
        } catch (Throwable t) {
            Toast.makeText(ctx, R.string.nav_fail, Toast.LENGTH_SHORT).show();
        }
    }

    /** #24 动作库里的「录制操作」：直接弹录制控制悬浮窗（和操作录制页的「去录制」一样）。 */
    private static void startMacroRecordControl(Context ctx) {
        if (MacroRecorder.isRecording()) {
            Toast.makeText(ctx, R.string.macro_recording_hint, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Intent i = new Intent(ctx, FloatBallService.class);
            i.setAction(FloatBallService.ACTION_MACRO_CTL);
            ctx.startService(i);
            Toast.makeText(ctx, R.string.macro_ctl_hint, Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(ctx, ctx.getString(R.string.macro_record_fail, String.valueOf(t.getMessage())),
                    Toast.LENGTH_LONG).show();
        }
    }

    /** #39：先写系统剪贴板，再优先把剪贴板插到当前聚焦的可编辑输入框；不支持粘贴时只提示手动粘贴。 */
    public static void pastePhrase(Context ctx, String phraseId) {
        org.json.JSONObject p = ClipboardPhrases.get(ctx, phraseId);
        if (p == null) {
            Toast.makeText(ctx, R.string.clipboard_phrase_gone, Toast.LENGTH_SHORT).show();
            return;
        }
        String text = p.optString("text");
        if (text.isEmpty()) {
            Toast.makeText(ctx, R.string.clipboard_phrase_gone, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(android.content.ClipData.newPlainText(
                        p.optString("name"), text));
            }
        } catch (Throwable ignored) {}
        boolean pasted = false;
        try {
            NavBallAccessibilityService svc = NavBallAccessibilityService.getInstance();
            if (svc != null) pasted = svc.tryPasteFocused();
        } catch (Throwable ignored) {}
        if (!pasted) {
            Toast.makeText(ctx, R.string.clipboard_copied, Toast.LENGTH_SHORT).show();
        }
    }

    /** 系统全局动作的执行通道，由 FloatBallService 实现。 */
    public interface SystemActionRunner {
        void run(int globalAction);
    }

    /** 应用内动作的宿主接口，避免 ActionRegistry 直接依赖 Service 的私有方法。 */
    public interface SidePanelHost { void openSidePanel(); }
    public interface AppSettingsHost { void openAppSettings(); }
    public interface SystemSettingsHost { void openSystemSettings(); }
    public interface OpenMenuHost { void openBallMenu(); }

    private static void launchApp(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) {
            Toast.makeText(ctx, R.string.launch_fail, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Intent i = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
            } else {
                Toast.makeText(ctx, R.string.launch_fail, Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable t) {
            Toast.makeText(ctx, R.string.launch_fail, Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * #3 小窗打开：第三方 App 没有公开 API 能把别的应用放进系统自由窗口，
     * 只能借 Shizuku shell 执行 `am start --windowingMode 5`（freeform）。
     * 设备是否支持取决于 ROM（三星 One UI 实测可行，其它机型待验证）。
     */
    public static void openInFloatWindow(Context ctx, String pkg, String cls) {
        if (pkg == null || pkg.isEmpty()) {
            Toast.makeText(ctx, R.string.launch_fail, Toast.LENGTH_SHORT).show();
            return;
        }
        if (cls == null || cls.isEmpty()) {
            try {
                Intent i = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
                if (i != null && i.getComponent() != null) cls = i.getComponent().getClassName();
            } catch (Throwable ignored) {}
        }
        if (cls == null || cls.isEmpty()) {
            Toast.makeText(ctx, R.string.launch_fail, Toast.LENGTH_SHORT).show();
            return;
        }
        if (!ShizukuShell.available()) {
            Toast.makeText(ctx, R.string.float_window_need_shizuku, Toast.LENGTH_LONG).show();
            return;
        }
        final String command = "am start --windowingMode 5 -n '" + pkg + "/" + cls + "' 2>&1";
        final Context app = ctx.getApplicationContext();
        Thread t = new Thread(() -> {
            String out = null;
            Throwable err = null;
            try {
                out = ShizukuShell.exec(command, 4000);
            } catch (Throwable e) {
                err = e;
            }
            final String o = out;
            final Throwable e2 = err;
            new Handler(Looper.getMainLooper()).post(() -> {
                String msg = e2 != null ? String.valueOf(e2.getMessage()) : null;
                if (msg == null && o != null) {
                    String trimmed = o.trim();
                    String lower = trimmed.toLowerCase(java.util.Locale.ROOT);
                    if (trimmed.contains("Error") || trimmed.contains("Exception")
                            || lower.contains("unsupported") || trimmed.contains("not allowed")) {
                        msg = trimmed.split("\n")[0];
                    }
                }
                if (msg != null) {
                    Toast.makeText(app, app.getString(R.string.float_window_fail, msg), Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(app, R.string.float_window_opening, Toast.LENGTH_SHORT).show();
                }
            });
        }, "float-window-open");
        t.start();
    }

    /**
     * #3 分屏实验（第三次）：无障碍模拟系统界面 —— 打开最近任务 → 找到目标应用卡片的「更多」按钮
     * 点开 → 点菜单里的「分屏」。节点结构来自手机实测的 dump：
     * 卡片节点 desc=应用名，里面有 desc="更多" 的 ImageButton；菜单项文字是「分屏」。
     *
     * 实验一（Shizuku am start --windowingMode 3）在一加上只是全屏打开；
     * 实验二 dump 到了上面的节点结构。
     */
    // ---- 分屏实验流程日志（调试用：弹窗里会把它拼在节点树前面） ----
    private static final java.util.ArrayList<String> splitTrace = new java.util.ArrayList<>();

    private static void splitTraceAdd(String s) {
        try {
            synchronized (splitTrace) {
                splitTrace.add(s);
                if (splitTrace.size() > 80) splitTrace.remove(0);
            }
        } catch (Throwable ignored) {}
    }

    /** 「更多」按钮所属的卡片节点（向上找第一个带 contentDescription 的祖先）。 */
    private static android.view.accessibility.AccessibilityNodeInfo cardNodeOf(
            android.view.accessibility.AccessibilityNodeInfo moreBtn) {
        try {
            android.view.accessibility.AccessibilityNodeInfo p = moreBtn.getParent();
            for (int i = 0; i < 6 && p != null; i++) {
                CharSequence d = p.getContentDescription();
                if (d != null && d.length() > 0) return p;
                p = p.getParent();
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /**
     * 卡片（含上方应用名）是否完整、清晰、居中显示：没贴边、没被裁、宽度正常。
     * 只有满足这个条件才允许点「更多」——半露的卡片点了没反应。
     */
    private static boolean isCardFullyCentered(android.view.accessibility.AccessibilityNodeInfo moreBtn,
                                               int screenW, int screenH, float screenCx) {
        try {
            android.graphics.Rect mr = new android.graphics.Rect();
            moreBtn.getBoundsInScreen(mr);
            if (mr.width() <= 0 || mr.height() <= 0) return false;
            if (mr.left < 0 || mr.top < 0 || mr.right > screenW || mr.bottom > screenH) return false;
            if (Math.abs((mr.left + mr.right) / 2f - screenCx) > 120f) return false;
            android.view.accessibility.AccessibilityNodeInfo card = cardNodeOf(moreBtn);
            if (card == null) return false;
            android.graphics.Rect cr = new android.graphics.Rect();
            card.getBoundsInScreen(cr);
            if (cr.left < 0 || cr.top < 0 || cr.right > screenW || cr.bottom > screenH) return false;
            if (cr.width() < screenW * 0.5f) return false;
            if (Math.abs((cr.left + cr.right) / 2f - screenCx) > 120f) return false;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 最近任务卡片上「更多」按钮所属卡片的标题（向上找第一个带 contentDescription 的祖先）。 */
    private static String cardLabelOf(android.view.accessibility.AccessibilityNodeInfo moreBtn) {
        try {
            android.view.accessibility.AccessibilityNodeInfo p = moreBtn.getParent();
            for (int i = 0; i < 6 && p != null; i++) {
                CharSequence d = p.getContentDescription();
                if (d != null && d.length() > 0) return d.toString();
                p = p.getParent();
            }
        } catch (Throwable ignored) {}
        return "?";
    }

    public static void trySplitViaRecents(Context ctx, String pkg) {
        final NavBallAccessibilityService svc = NavBallAccessibilityService.getInstance();
        if (svc == null) {
            Toast.makeText(ctx, R.string.recents_dump_need_a11y, Toast.LENGTH_LONG).show();
            return;
        }
        String lbl = appLabel(ctx, pkg);
        final String label = lbl.isEmpty() ? pkg : lbl;
        final Context uiCtx = ctx;
        final Context app = ctx.getApplicationContext();
        final android.os.Handler h = new Handler(Looper.getMainLooper());
        synchronized (splitTrace) { splitTrace.clear(); }
        splitTraceAdd("start pkg=" + pkg + " label=" + label);

        // 主人给的一加手动分屏流程（实测可行）：
        //   长按面板应用 → 分屏 → 最近任务 → 往左滑到最右卡片 → 点 ⋮ → 点分屏 → 启动面板里选的应用
        // 不预先启动目标应用。
        if (!svc.performNav(AccessibilityService.GLOBAL_ACTION_RECENTS)) {
            splitTraceAdd("RECENTS failed");
            Toast.makeText(app, R.string.nav_fail, Toast.LENGTH_LONG).show();
            return;
        }
        splitTraceAdd("RECENTS called");
        final android.util.DisplayMetrics dm = app.getResources().getDisplayMetrics();
        final int screenW = dm.widthPixels;
        final int screenH = dm.heightPixels;
        final float screenCx = screenW / 2f;
        final int[] swipeCount = {0};
        final String[] prevLabel = {null};
        final long[] phaseDeadline = {android.os.SystemClock.uptimeMillis() + 4500L};

        final Runnable[] poll = new Runnable[1];
        poll[0] = new Runnable() {
            @Override public void run() {
                java.util.ArrayList<android.view.accessibility.AccessibilityNodeInfo> btns =
                        svc.findAllMoreButtons();
                long now = android.os.SystemClock.uptimeMillis();
                android.view.accessibility.AccessibilityNodeInfo centered = null;
                android.view.accessibility.AccessibilityNodeInfo rightmost = null;
                float ccx = 0f, rcx = -1f;
                String centeredLabel = null, rightmostLabel = null;
                StringBuilder cen = new StringBuilder();
                for (android.view.accessibility.AccessibilityNodeInfo b : btns) {
                    android.graphics.Rect r = new android.graphics.Rect();
                    b.getBoundsInScreen(r);
                    if (r.width() <= 0) continue;
                    float cx = (r.left + r.right) / 2f;
                    String lb = cardLabelOf(b);
                    if (cen.length() > 0) cen.append(" | ");
                    cen.append(lb).append('@').append((int) cx);
                    // 只有真正停在屏幕中心的卡片才算「稳定」；偏在旁边的半露卡片不算
                    if (Math.abs(cx - screenCx) <= 120f
                            && (centered == null || Math.abs(cx - screenCx) < Math.abs(ccx - screenCx))) {
                        centered = b;
                        ccx = cx;
                        centeredLabel = lb;
                    }
                    if (cx > rcx) { rightmost = b; rcx = cx; rightmostLabel = lb; }
                }
                if (centered == null) {
                    if (now > phaseDeadline[0]) {
                        splitTraceAdd("timeout: no centered card; cards=[" + cen + "]");
                        Toast.makeText(app, "最近任务没稳定下来（没找到居中卡片）", Toast.LENGTH_LONG).show();
                        showRecentsDump(uiCtx, svc.dumpWindows());
                        return;
                    }
                    h.postDelayed(poll[0], 200L);
                    return;
                }
                // 槽位坐标是固定的（338/371/423/620/1209），靠坐标判不出滑到哪了；
                // 改看标题：居中的那张 == 列表最右那张（或滑完标题没变）= 到最右卡片了。
                boolean atEnd = centeredLabel != null && centeredLabel.equals(rightmostLabel);
                if (!atEnd && centeredLabel != null && centeredLabel.equals(prevLabel[0])) atEnd = true;
                if (atEnd) {
                    // 已经滑到最右边那张卡片：点它的 ⋮
                    android.graphics.Rect mr = new android.graphics.Rect();
                    centered.getBoundsInScreen(mr);
                    splitTraceAdd("at rightmost card label=" + centeredLabel + " cx=" + ccx
                            + " moreRect=" + mr.toShortString() + " cards=[" + cen + "] -> tap more");
                    boolean ok = svc.tapNodeCenter(centered);
                    splitTraceAdd("tap more dispatched=" + ok);
                    final long menuDeadline = android.os.SystemClock.uptimeMillis() + 2500L;
                    final Runnable[] pollMenu = new Runnable[1];
                    pollMenu[0] = new Runnable() {
                        @Override public void run() {
                            android.view.accessibility.AccessibilityNodeInfo split =
                                    svc.findClickableByText("分屏");
                            if (split == null) {
                                if (android.os.SystemClock.uptimeMillis() > menuDeadline) {
                                    splitTraceAdd("timeout: no 分屏 item");
                                    Toast.makeText(app, "没找到「分屏」菜单项", Toast.LENGTH_LONG).show();
                                    showRecentsDump(uiCtx, svc.dumpWindows());
                                    return;
                                }
                                h.postDelayed(pollMenu[0], 200L);
                                return;
                            }
                            boolean ok2 = svc.tapNodeCenter(split);
                            splitTraceAdd("tap 分屏 dispatched=" + ok2);
                            h.postDelayed(new Runnable() {
                                @Override public void run() {
                                    splitTraceAdd("launch target app");
                                    launchApp(uiCtx, pkg);
                                    Toast.makeText(app, "已点分屏并启动「" + label + "」",
                                            Toast.LENGTH_SHORT).show();
                                }
                            }, 1200L);
                        }
                    };
                    h.postDelayed(pollMenu[0], 300L);
                    return;
                }
                if (swipeCount[0] >= 8) {
                    splitTraceAdd("swipe limit reached; cards=[" + cen + "]");
                    Toast.makeText(app, "滑不到最右边卡片", Toast.LENGTH_LONG).show();
                    showRecentsDump(uiCtx, svc.dumpWindows());
                    return;
                }
                swipeCount[0]++;
                prevLabel[0] = centeredLabel;
                splitTraceAdd("swipe left #" + swipeCount[0] + " centered=" + centeredLabel
                        + " rightmost=" + rightmostLabel + " cards=[" + cen + "]");
                svc.swipe(screenW * 0.86f, screenH * 0.5f, screenW * 0.18f, screenH * 0.5f, 350L);
                phaseDeadline[0] = now + 3000L;
                h.postDelayed(poll[0], 300L);
            }
        };
        h.postDelayed(poll[0], 600L);
    }

    /** 当前「聚焦/居中」的那张卡片的判定：竖屏看 x 居中，横屏（竖排列表）看 y 居中。 */
    private static boolean isCardFocused(android.view.accessibility.AccessibilityNodeInfo moreBtn,
                                         int w, int h, boolean vertical) {
        try {
            android.graphics.Rect mr = new android.graphics.Rect();
            moreBtn.getBoundsInScreen(mr);
            if (mr.width() <= 0 || mr.height() <= 0) return false;
            if (mr.left < 0 || mr.top < 0 || mr.right > w || mr.bottom > h) return false;
            if (!vertical && Math.abs((mr.left + mr.right) / 2f - w / 2f) > 120f) return false;
            android.view.accessibility.AccessibilityNodeInfo card = cardNodeOf(moreBtn);
            if (card == null) return false;
            android.graphics.Rect cr = new android.graphics.Rect();
            card.getBoundsInScreen(cr);
            if (cr.left < 0 || cr.top < 0 || cr.right > w || cr.bottom > h) return false;
            if (cr.width() < w * 0.5f) return false;
            if (vertical) {
                return Math.abs((cr.top + cr.bottom) / 2f - h / 2f) <= 200f;
            }
            return Math.abs((cr.left + cr.right) / 2f - w / 2f) <= 120f;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 当前聚焦卡片的「更多」中心点（甩完点这个位置）；找不到就退回按 x 最近居中槽位。 */
    private static float[] focusedSlotPoint(NavBallAccessibilityService svc, int w, int h,
                                            boolean vertical, android.graphics.Rect fallback) {
        try {
            for (android.view.accessibility.AccessibilityNodeInfo b : svc.findAllMoreButtons()) {
                android.graphics.Rect r = new android.graphics.Rect();
                b.getBoundsInScreen(r);
                if (r.width() <= 0) continue;
                if (isCardFocused(b, w, h, vertical)) {
                    return new float[]{(r.left + r.right) / 2f, (r.top + r.bottom) / 2f};
                }
            }
        } catch (Throwable ignored) {}
        return centerSlotPoint(svc, w / 2f, fallback);
    }

    /** 当前所有「更多」按钮的 标题@x,y（诊断用）。 */
    private static String cardsBrief(NavBallAccessibilityService svc) {
        try {
            StringBuilder sb = new StringBuilder();
            for (android.view.accessibility.AccessibilityNodeInfo b : svc.findAllMoreButtons()) {
                android.graphics.Rect r = new android.graphics.Rect();
                b.getBoundsInScreen(r);
                if (r.width() <= 0) continue;
                if (sb.length() > 0) sb.append(" | ");
                sb.append(cardLabelOf(b)).append('@').append((r.left + r.right) / 2)
                        .append(',').append((r.top + r.bottom) / 2);
            }
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    /** 屏幕正中那个「更多」按钮的中心点（甩动后无障碍坐标可能不刷新，用它直接点）。 */
    private static float[] centerSlotPoint(NavBallAccessibilityService svc, float screenCx,
                                           android.graphics.Rect fallback) {
        try {
            java.util.ArrayList<android.view.accessibility.AccessibilityNodeInfo> bs =
                    svc.findAllMoreButtons();
            android.view.accessibility.AccessibilityNodeInfo best = null;
            float bcx = 0f;
            for (android.view.accessibility.AccessibilityNodeInfo b : bs) {
                android.graphics.Rect r = new android.graphics.Rect();
                b.getBoundsInScreen(r);
                if (r.width() <= 0) continue;
                float cx = (r.left + r.right) / 2f;
                if (best == null || Math.abs(cx - screenCx) < Math.abs(bcx - screenCx)) {
                    best = b;
                    bcx = cx;
                }
            }
            if (best != null && Math.abs(bcx - screenCx) <= 120f) {
                android.graphics.Rect r = new android.graphics.Rect();
                best.getBoundsInScreen(r);
                return new float[]{(r.left + r.right) / 2f, (r.top + r.bottom) / 2f};
            }
        } catch (Throwable ignored) {}
        if (fallback != null) return new float[]{screenCx, (fallback.top + fallback.bottom) / 2f};
        return null;
    }

    /**
     * 分屏实验（第 4 次尝试，按主人思路）：先取当前前台应用的名称，打开最近任务后
     * 直接按名字找到它的卡片 → 点 ⋮ → 点分屏 → 再启动面板里选的应用。不再靠滑动找「最右卡片」。
     */
    public static void trySplitByForeground(Context ctx, String pkg) {
        final NavBallAccessibilityService svc = NavBallAccessibilityService.getInstance();
        if (svc == null) {
            Toast.makeText(ctx, R.string.recents_dump_need_a11y, Toast.LENGTH_LONG).show();
            return;
        }
        String lbl = appLabel(ctx, pkg);
        final String label = lbl.isEmpty() ? pkg : lbl;
        final Context uiCtx = ctx;
        final Context app = ctx.getApplicationContext();
        final android.os.Handler h = new Handler(Looper.getMainLooper());
        synchronized (splitTrace) { splitTrace.clear(); }
        splitTraceAdd("start pkg=" + pkg + " label=" + label);
        // 等面板菜单的 dialog 关掉、焦点回到下面的应用后再取前台包名
        h.postDelayed(new Runnable() {
            @Override public void run() {
                String fgPkg = null;
                try {
                    android.view.accessibility.AccessibilityNodeInfo r = svc.getRootInActiveWindow();
                    if (r != null) fgPkg = String.valueOf(r.getPackageName());
                } catch (Throwable ignored) {}
                String fgl = "";
                if (fgPkg != null) fgl = appLabel(uiCtx, fgPkg);
                final String fgLabel = fgl;
                splitTraceAdd("foreground pkg=" + fgPkg + " label=" + fgLabel);
                if (!svc.performNav(AccessibilityService.GLOBAL_ACTION_RECENTS)) {
                    splitTraceAdd("RECENTS failed");
                    Toast.makeText(app, R.string.nav_fail, Toast.LENGTH_LONG).show();
                    return;
                }
                splitTraceAdd("RECENTS called");
                // 用 Display.getRealSize 取当前方向下的真实屏幕尺寸：
                // 旋转后 Resources 的 displayMetrics 可能还是旧方向（竖屏）的，横屏下算出来的滑动坐标
                // 会被当成向上滑（把最近任务卡片全划掉）。
                int sw = app.getResources().getDisplayMetrics().widthPixels;
                int sh = app.getResources().getDisplayMetrics().heightPixels;
                try {
                    android.view.WindowManager wm = (android.view.WindowManager)
                            app.getSystemService(Context.WINDOW_SERVICE);
                    if (wm != null) {
                        android.graphics.Point pt = new android.graphics.Point();
                        wm.getDefaultDisplay().getRealSize(pt);
                        if (pt.x > 0 && pt.y > 0) { sw = pt.x; sh = pt.y; }
                    }
                } catch (Throwable ignored) {}
                final int screenW = sw;
                final int screenH = sh;
                final float screenCx = screenW / 2f;
                String rotStr = "?";
                try {
                    android.view.WindowManager wm2 = (android.view.WindowManager)
                            app.getSystemService(Context.WINDOW_SERVICE);
                    if (wm2 != null) rotStr = String.valueOf(wm2.getDefaultDisplay().getRotation());
                } catch (Throwable ignored) {}
                android.util.DisplayMetrics dmx = app.getResources().getDisplayMetrics();
                splitTraceAdd("screen " + screenW + "x" + screenH + " rot=" + rotStr
                        + " metrics=" + dmx.widthPixels + "x" + dmx.heightPixels);
                final long[] phaseDeadline = {android.os.SystemClock.uptimeMillis() + 3500L};
                final int[] swipes = {0};
                final Runnable[] poll = new Runnable[1];
                poll[0] = new Runnable() {
                    @Override public void run() {
                        android.view.accessibility.AccessibilityNodeInfo more = null;
                        if (!fgLabel.isEmpty()) more = svc.findCardMoreButton(fgLabel);
                        long now = android.os.SystemClock.uptimeMillis();
                        if (more == null) {
                            if (now > phaseDeadline[0]) {
                                splitTraceAdd("timeout: no card for foreground label=" + fgLabel);
                                Toast.makeText(app, "最近任务里没找到「" + fgLabel + "」的卡片",
                                        Toast.LENGTH_LONG).show();
                                showRecentsDump(uiCtx, svc.dumpWindows());
                                return;
                            }
                            h.postDelayed(poll[0], 200L);
                            return;
                        }
                        android.graphics.Rect mr = new android.graphics.Rect();
                        more.getBoundsInScreen(mr);
                        float cx = (mr.left + mr.right) / 2f;
                        float cy = (mr.top + mr.bottom) / 2f;
                        // 横屏时最近任务仍用竖屏那套坐标空间（1240x2772），卡片变成上下排的竖排列表。
                        // 坐标空间要以卡片所在窗口的 bounds 为准，不能用 getRealSize 的 2772x1240。
                        boolean vertical = screenW > screenH;
                        int spW = screenW, spH = screenH;
                        if (vertical) {
                            int[] wb = svc.windowBoundsOf(more);
                            if (wb != null && (wb[2] - wb[0]) < (wb[3] - wb[1])) {
                                spW = wb[2] - wb[0];
                                spH = wb[3] - wb[1];
                            } else {
                                spW = Math.min(screenW, screenH);
                                spH = Math.max(screenW, screenH);
                            }
                        }
                        splitTraceAdd("space " + spW + "x" + spH + (vertical ? " vertical" : " horizontal")
                                + " cards=[" + cardsBrief(svc) + "]");
                        if (!isCardFocused(more, spW, spH, vertical)) {
                            // 卡片（含上方应用名）没完整居中显示：先滑到中间再点
                            if (now > phaseDeadline[0] || swipes[0] >= 6) {
                                splitTraceAdd("timeout: card not focused more=" + mr.toShortString()
                                        + " swipes=" + swipes[0]);
                                Toast.makeText(app, "目标卡片没完整居中（cx=" + (int) cx + "）",
                                        Toast.LENGTH_LONG).show();
                                showRecentsDump(uiCtx, svc.dumpWindows());
                                return;
                            }
                            swipes[0]++;
                            // 竖屏：卡片在右 → 往左甩；横屏竖排：卡片在下 → 往上甩
                            boolean forward = vertical ? (cy > spH / 2f) : (cx > spW / 2f);
                            splitTraceAdd("card not focused more=" + mr.toShortString()
                                    + " -> fast fling "
                                    + (vertical ? (forward ? "up" : "down") : (forward ? "left" : "right"))
                                    + " #" + swipes[0]);
                            // 要够快、够长，才能触发卡片轮播的惯性，让目标卡片停到中间
                            if (vertical) {
                                if (forward) {
                                    svc.swipe(spW * 0.5f, spH * 0.75f, spW * 0.5f, spH * 0.25f, 120L);
                                } else {
                                    svc.swipe(spW * 0.5f, spH * 0.25f, spW * 0.5f, spH * 0.75f, 120L);
                                }
                            } else if (forward) {
                                svc.swipe(spW * 0.90f, spH * 0.5f, spW * 0.06f, spH * 0.5f, 120L);
                            } else {
                                svc.swipe(spW * 0.06f, spH * 0.5f, spW * 0.90f, spH * 0.5f, 120L);
                            }
                            phaseDeadline[0] = now + 4000L;
                            // 关键：甩动后无障碍节点的坐标不会刷新（还是甩之前的位置），
                            // 不能靠它判断是否到位。改为：甩完 ≈700ms 直接点「居中槽位」的 ⋮，
                            // 看有没有弹出带「分屏」的菜单——有就说明卡片已经到位。
                            final float[] centerPt = focusedSlotPoint(svc, spW, spH, vertical, mr);
                            h.postDelayed(new Runnable() {
                                @Override public void run() {
                                    if (centerPt == null) {
                                        splitTraceAdd("no center slot point -> poll again");
                                        h.postDelayed(poll[0], 200L);
                                        return;
                                    }
                                    boolean tapped = svc.tapPoint(centerPt[0], centerPt[1]);
                                    splitTraceAdd("after fling tap center slot "
                                            + (int) centerPt[0] + "," + (int) centerPt[1]
                                            + " dispatched=" + tapped);
                                    final long menuDeadline =
                                            android.os.SystemClock.uptimeMillis() + 1500L;
                                    final Runnable[] pollMenu = new Runnable[1];
                                    pollMenu[0] = new Runnable() {
                                        @Override public void run() {
                                            android.view.accessibility.AccessibilityNodeInfo split =
                                                    svc.findClickableByText("分屏");
                                            if (split == null) {
                                                if (android.os.SystemClock.uptimeMillis() > menuDeadline) {
                                                    splitTraceAdd("after fling tap: no menu -> continue");
                                                    h.postDelayed(poll[0], 200L);
                                                    return;
                                                }
                                                h.postDelayed(pollMenu[0], 200L);
                                                return;
                                            }
                                            boolean ok2 = svc.tapNodeCenter(split);
                                            splitTraceAdd("tap 分屏 dispatched=" + ok2);
                                            h.postDelayed(new Runnable() {
                                                @Override public void run() {
                                                    splitTraceAdd("launch target app");
                                                    launchApp(uiCtx, pkg);
                                                    Toast.makeText(app, "已点分屏并启动「" + label + "」",
                                                            Toast.LENGTH_SHORT).show();
                                                }
                                            }, 1200L);
                                        }
                                    };
                                    h.postDelayed(pollMenu[0], 350L);
                                }
                            }, 700L);
                            return;
                        }
                        splitTraceAdd("foreground card centered cx=" + (int) cx
                                + " -> tap more at " + mr.toShortString());
                        boolean ok = svc.tapNodeCenter(more);
                        splitTraceAdd("tap more dispatched=" + ok);
                        final long menuDeadline = android.os.SystemClock.uptimeMillis() + 2500L;
                        final Runnable[] pollMenu = new Runnable[1];
                        pollMenu[0] = new Runnable() {
                            @Override public void run() {
                                android.view.accessibility.AccessibilityNodeInfo split =
                                        svc.findClickableByText("分屏");
                                if (split == null) {
                                    if (android.os.SystemClock.uptimeMillis() > menuDeadline) {
                                        splitTraceAdd("timeout: no 分屏 item");
                                        Toast.makeText(app, "没找到「分屏」菜单项", Toast.LENGTH_LONG).show();
                                        showRecentsDump(uiCtx, svc.dumpWindows());
                                        return;
                                    }
                                    h.postDelayed(pollMenu[0], 200L);
                                    return;
                                }
                                boolean ok2 = svc.tapNodeCenter(split);
                                splitTraceAdd("tap 分屏 dispatched=" + ok2);
                                h.postDelayed(new Runnable() {
                                    @Override public void run() {
                                        splitTraceAdd("launch target app");
                                        launchApp(uiCtx, pkg);
                                        Toast.makeText(app, "已点分屏并启动「" + label + "」",
                                                Toast.LENGTH_SHORT).show();
                                    }
                                }, 1200L);
                            }
                        };
                        h.postDelayed(pollMenu[0], 300L);
                    }
                };
                h.postDelayed(poll[0], 500L);
            }
        }, 350L);
    }

    /** 弹窗显示节点树（可滚动、可复制）。从 Service 弹窗需悬浮窗类型。 */
    private static void showRecentsDump(Context ctx, String rawDump) {
        StringBuilder head = new StringBuilder("【流程】\n");
        synchronized (splitTrace) {
            for (String s : splitTrace) head.append(s).append('\n');
        }
        head.append("----\n").append(rawDump);
        final String dump = head.toString();
        android.widget.TextView tv = new android.widget.TextView(ctx);
        tv.setText(dump);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 9f);
        tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        // 不能设 setTextIsSelectable(true)：选字会触发系统浮动工具栏，它要求可视化 Context
        // （Activity / WindowContext），Service 的悬浮窗 Context 会抛
        // UnsupportedOperationException: Tried to obtain display from a Context not associated with one。
        // 复制统一走弹窗的「复制」按钮。
        int pad = (int) (8 * ctx.getResources().getDisplayMetrics().density);
        tv.setPadding(pad, pad, pad, pad);
        android.widget.ScrollView sc = new android.widget.ScrollView(ctx);
        sc.addView(tv);
        sc.setLayoutParams(new android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                (int) (ctx.getResources().getDisplayMetrics().heightPixels * 0.55f)));
        android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(ctx)
                .setTitle(ctx.getString(R.string.recents_dump_title, dump.length()))
                .setView(sc)
                .setPositiveButton(R.string.recents_dump_copy, (d, w) -> {
                    try {
                        android.content.ClipboardManager cm = (android.content.ClipboardManager)
                                ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("recents_dump", dump));
                        }
                        Toast.makeText(ctx, R.string.recents_dump_copied, Toast.LENGTH_SHORT).show();
                    } catch (Throwable ignored) {}
                })
                .setNegativeButton(R.string.cancel, null)
                .create();
        try {
            android.view.Window w = dlg.getWindow();
            if (w != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    w.setType(android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
                } else {
                    w.setType(android.view.WindowManager.LayoutParams.TYPE_PHONE);
                }
            }
        } catch (Throwable ignored) {}
        dlg.show();
    }

    // 手电筒：camera2 torch，需 CAMERA 权限（在 manifest 声明）
    private static String torchCameraId;
    private static CameraManager torchManager;

    @SuppressLint("MissingPermission")
    private static void toggleTorch(Context ctx) {
        try {
            if (torchManager == null) torchManager = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
            if (torchManager == null) return;
            if (torchCameraId == null) {
                String[] ids = torchManager.getCameraIdList();
                for (String id : ids) {
                    CameraCharacteristics c = torchManager.getCameraCharacteristics(id);
                    Boolean has = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                    if (Boolean.TRUE.equals(has)) {
                        Integer facing = c.get(CameraCharacteristics.LENS_FACING);
                        if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                            torchCameraId = id;
                            break;
                        }
                    }
                }
            }
            if (torchCameraId == null) {
                Toast.makeText(ctx, R.string.torch_unavailable, Toast.LENGTH_SHORT).show();
                return;
            }
            boolean on = !torchOn;
            torchManager.setTorchMode(torchCameraId, on);
            torchOn = on;
        } catch (CameraAccessException | SecurityException e) {
            Toast.makeText(ctx, R.string.torch_unavailable, Toast.LENGTH_SHORT).show();
        }
    }

    private static boolean torchOn = false;

    public static boolean isTorchOn() { return torchOn; }

    /** 录屏 toggle：按实验室选的路线派发；正在录则发对应停止广播。 */
    private static void toggleScreenRecord(Context ctx) {
        int route = Prefs.getRecordRoute(ctx);
        if (route == Prefs.RECORD_ROUTE_SHIZUKU) {
            // Shizuku 路线保持纯无感：不弹授权框、不录声音（内录只有常规路线有）
            if (ShizukuRecordService.isRecording()) {
                ctx.sendBroadcast(new Intent(ShizukuRecordService.ACTION_STOP)
                        .setPackage(ctx.getPackageName()));
            } else {
                startSvcSafely(ctx, new Intent(ctx, ShizukuRecordService.class));
            }
            return;
        }
        // 常规 MediaProjection 路线
        if (ScreenRecordService.isRecording()) {
            ctx.sendBroadcast(new Intent(ScreenRecordService.ACTION_STOP)
                    .setPackage(ctx.getPackageName()));
            return;
        }
        try {
            Intent i = new Intent(ctx, ScreenRecordAuthActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(ctx, ctx.getString(R.string.screen_record_fail, String.valueOf(t.getMessage())),
                    Toast.LENGTH_LONG).show();
        }
    }

    private static void startSvcSafely(Context ctx, Intent i) {
        // Shizuku 录屏服务刻意不做前台服务（无通知卖点），用普通 startService。
        // 调用方是前台的 FloatBallService，不受后台启动限制；也不用 startForegroundService
        // 那条「5 秒内必须 startForeground」的规则。
        try {
            ctx.startService(i);
        } catch (Throwable t) {
            Toast.makeText(ctx, ctx.getString(R.string.screen_record_fail, String.valueOf(t.getMessage())),
                    Toast.LENGTH_LONG).show();
        }
    }

    private static void adjustVolume(Context ctx, String param) {
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            int stream = android.media.AudioManager.STREAM_MUSIC;
            try {
                int p = Integer.parseInt(param);
                stream = p;
            } catch (Throwable ignored) {
            }
            am.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
        } catch (Throwable ignored) {
        }
    }
}
