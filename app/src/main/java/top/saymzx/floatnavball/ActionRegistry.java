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
    public static final String A_WORKBENCH = "workbench";
    public static final String A_WORKBENCH_PRESET = "workbench_preset";
    public static final String A_FORCE_ROTATE = "force_rotate";
    public static final String A_MACRO = "macro_play";
    public static final String A_MACRO_REC = "macro_record";
    public static final String A_MACRO_PAGE = "macro_page";
    public static final String A_MACRO_FAV = "macro_fav";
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
            new Action(A_WORKBENCH, R.string.act_workbench, R.drawable.ic_recents, "recents", 0, false),
            new Action(A_WORKBENCH_PRESET, R.string.act_workbench_preset, R.drawable.ic_recents, "recents", 0, false),
            new Action(A_FORCE_ROTATE, R.string.act_force_rotate, R.drawable.ic_recents, "recents", 0, false),
        new Action(A_MACRO, R.string.act_macro, R.drawable.ic_recents, "recents", 0, false),
        new Action(A_MACRO_REC, R.string.act_macro_record, R.drawable.ic_recents, "recents", 0, false),
        new Action(A_MACRO_PAGE, R.string.act_macro_page, R.drawable.ic_recents, "recents", 0, false),
        new Action(A_MACRO_FAV, R.string.act_macro_fav, R.drawable.ic_fav, "fav", 0, false),
            new Action(A_TORCH, R.string.act_torch, R.drawable.ic_torch, "torch", 0, false),
            new Action(A_VOLUME, R.string.act_volume, R.drawable.ic_volume, "volume", 0, false),
            new Action(A_CLIPBOARD, R.string.act_clipboard, R.drawable.ic_settings, "settings", 0, false)
    );

    /** 当前图标风格下该动作的图标资源。 */
    public static int iconRes(Context ctx, Action action) {
        if (action == null) return R.drawable.ic_settings;
        return IconSet.resolve(ctx, action.iconKey);
    }

    /** 是否显示真实应用图标的带参数动作（启动应用 / 小窗打开应用 / 分屏类动作）。 */
    public static boolean usesAppIcon(String id) {
        return A_LAUNCH_APP.equals(id) || A_FLOAT_APP.equals(id);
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

    /** 当前可用的动作列表：录屏动作要在实验室选了路线才出现；工作台/强制旋转动作要在实验室开了开关才出现。 */
    public static List<Action> availableActions(Context ctx) {
        boolean record = Prefs.isRecordEnabled(ctx);
        boolean workbench = Prefs.isWorkbenchEntryEnabled(ctx);
        boolean forceRotate = Prefs.isForceRotateEntryEnabled(ctx);
        List<Action> list = new ArrayList<>();
        for (Action a : ALL) {
            if (!record && A_SCREEN_RECORD.equals(a.id)) continue;
            if (!workbench && (A_WORKBENCH.equals(a.id) || A_WORKBENCH_PRESET.equals(a.id))) continue;
            if (!forceRotate && A_FORCE_ROTATE.equals(a.id)) continue;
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
                case A_WORKBENCH:
                    // 有 Service 在就走两段式选应用；否则（理论上到不了）直接进页面手动选
                    if (ctx instanceof FloatBallService) ((FloatBallService) ctx).showWorkbenchPicker();
                    else openWorkbench(ctx);
                    break;
                case A_WORKBENCH_PRESET:
                    // v139：先弹预设列表选预设，选中才带组合打开工作台；无预设 toast 提示
                    openWorkbenchPreset(ctx);
                    break;
                case A_FORCE_ROTATE:
                    // 抓前台应用 → 弹 90°/270° → 进旋转容器；非 Service 上下文到不了这里
                    if (ctx instanceof FloatBallService) ((FloatBallService) ctx).showForceRotateFlow();
                    else Toast.makeText(ctx, R.string.nav_fail, Toast.LENGTH_SHORT).show();
                    break;
                case A_MACRO:
                    if (param == null || param.isEmpty()) {
                        Toast.makeText(ctx, R.string.macro_not_found, Toast.LENGTH_SHORT).show();
                    } else if (ctx instanceof FloatBallService) {
                        // v161/v162：回放不直接跑（单宏、组合都一样），先弹运行确认浮窗，点窗里绿三角才开始
                        ((FloatBallService) ctx).showMacroRunConfirm(param);
                    } else if (param.startsWith("g:")) {
                        MacroPlayer.toggleGroup(ctx, param.substring(2));
                    } else {
                        MacroPlayer.toggle(ctx, param);
                    }
                    break;
                case A_MACRO_REC:
                    startMacroRecordControl(ctx);
                    break;
                case A_MACRO_PAGE:
                    // v199：直达操作录制页（宏/组合列表页）；SINGLE_TOP 防重复点堆叠
                    ctx.startActivity(new Intent(ctx, MacroActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                    break;
                case A_MACRO_FAV:
                    // v201：有 Service 走悬浮收藏夹浮层；否则开收藏夹页面
                    if (ctx instanceof FloatBallService) {
                        ((FloatBallService) ctx).showFavoritesDialog();
                    } else {
                        ctx.startActivity(new Intent(ctx, MacroFavoritesActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    }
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

    /** 虚拟显示器工作台（实验）：Shizuku 未授权先提示（工作台页里有授权按钮），再进页面。 */
    private static void openWorkbench(Context ctx) {
        if (!ShizukuShell.available()) {
            Toast.makeText(ctx, R.string.workbench_need_shizuku, Toast.LENGTH_LONG).show();
            return; // v150：Shizuku 不可用不开工作台（主人裁），提示保留
        }
        try {
            Intent i = new Intent(ctx, VDisplaySpikeActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(ctx, R.string.nav_fail, Toast.LENGTH_SHORT).show();
        }
    }

    /** v139 动作「打开分屏工作台预设」：弹预设列表（名字 + 图标行）选一个，选中走统一打开链路。 */
    private static void openWorkbenchPreset(Context ctx) {
        if (Prefs.getWorkbenchPresets(ctx).isEmpty()) {
            Toast.makeText(ctx, R.string.wb_preset_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        WorkbenchPresetEditDialog.showPresetPicker(ctx, p ->
                WorkbenchPresetEditDialog.openWbPreset(ctx, p.pkgs));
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

    /** #39：先写系统剪贴板，再把剪贴板插到当前聚焦的可编辑输入框。返回是否已自动粘贴（不弹 toast，由调用方决定提示时机）。 */
    public static boolean pastePhrase(Context ctx, String phraseId) {
        org.json.JSONObject p = ClipboardPhrases.get(ctx, phraseId);
        if (p == null) {
            Toast.makeText(ctx, R.string.clipboard_phrase_gone, Toast.LENGTH_SHORT).show();
            return false;
        }
        String text = p.optString("text");
        if (text.isEmpty()) {
            Toast.makeText(ctx, R.string.clipboard_phrase_gone, Toast.LENGTH_SHORT).show();
            return false;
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
        return pasted;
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

    /** 解析应用的启动组件类名；失败返回 null。 */

    // 手电筒：camera2 torch，需 CAMERA 权限（在 manifest 声明）
    private static String torchCameraId;
    private static CameraManager torchManager;

    @SuppressLint("MissingPermission")
    private static void toggleTorch(Context ctx) {
        // v216 修「显示成功实则没亮」：方向改读设备真实状态（API 28+ getTorchState），
        // 不再依赖本地缓存 torchOn——缓存会跟实际脱节（上轮开过没关/手动关掉），反着拨就空成功。
        // 失败一律抛异常：宏日志记 ✗ 带原因，球菜单走 run() 的兜底 toast。
        if (torchManager == null) torchManager = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
        if (torchManager == null) throw new RuntimeException("相机服务不可用");
        if (torchCameraId == null) {
            try {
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
            } catch (CameraAccessException e) {
                throw new RuntimeException("获取相机列表失败：" + e.getMessage());
            }
        }
        if (torchCameraId == null) throw new RuntimeException("没有带闪光灯的摄像头");
        // 常驻 TorchCallback 把缓存跟设备真实状态同步（含外部改动），方向才可靠
        ensureTorchStateSync();
        boolean on = !torchOn;
        try {
            torchManager.setTorchMode(torchCameraId, on);
        } catch (CameraAccessException | SecurityException | IllegalArgumentException e) {
            throw new RuntimeException("setTorchMode 失败：" + e.getMessage());
        }
        torchOn = on; // 乐观置位；设备真实回调随后校正
    }

    /** v216：手电筒状态常驻回调（独立 HandlerThread，不占主线程），设备一变缓存跟一变。 */
    private static boolean torchCbRegistered = false;

    @SuppressLint("MissingPermission")
    private static void ensureTorchStateSync() {
        if (torchCbRegistered || torchManager == null || torchCameraId == null) return;
        torchCbRegistered = true;
        android.os.HandlerThread ht = new android.os.HandlerThread("torch-state");
        ht.start();
        try {
            torchManager.registerTorchCallback(new CameraManager.TorchCallback() {
                @Override public void onTorchModeChanged(String cameraId, boolean enabled) {
                    if (cameraId != null && cameraId.equals(torchCameraId)) torchOn = enabled;
                }
            }, new android.os.Handler(ht.getLooper()));
        } catch (Throwable ignored) {}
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
