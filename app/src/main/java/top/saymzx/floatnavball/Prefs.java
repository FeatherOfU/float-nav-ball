package top.saymzx.floatnavball;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 悬浮球配置的统一存取（SharedPreferences）。
 * 主界面与悬浮球服务共用同一份默认 SharedPreferences，
 * 服务通过 OnSharedPreferenceChangeListener 实时响应改动。
 */
public final class Prefs {

    public static final String KEY_ENABLED = "ball_enabled";
    public static final String KEY_SIZE_DP = "ball_size_dp";
    public static final String KEY_ALPHA = "ball_alpha";
    public static final String KEY_POS_X = "ball_x_px";
    public static final String KEY_POS_Y = "ball_y_px";
    /** 广播：通知悬浮球服务配置已变化（跨进程/静态注册场景备用）。 */
    public static final String ACTION_PREFS_CHANGED = "top.saymzx.floatnavball.PREFS_CHANGED";

    public static final float DEFAULT_SIZE_DP = 48f;
    public static final float DEFAULT_ALPHA = 0.85f;
    public static final float MIN_SIZE_DP = 36f;
    public static final float MAX_SIZE_DP = 90f;
    public static final float MIN_ALPHA = 0.15f;
    public static final float MAX_ALPHA = 1.0f;

    private Prefs() {}

    public static SharedPreferences get(Context ctx) {
        return ctx.getApplicationContext()
                .getSharedPreferences("float_nav_ball", Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context ctx) {
        return get(ctx).getBoolean(KEY_ENABLED, false);
    }

    public static void setEnabled(Context ctx, boolean enabled) {
        get(ctx).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    public static float getSizeDp(Context ctx) {
        return clamp(get(ctx).getFloat(KEY_SIZE_DP, DEFAULT_SIZE_DP), MIN_SIZE_DP, MAX_SIZE_DP);
    }

    public static void setSizeDp(Context ctx, float dp) {
        get(ctx).edit().putFloat(KEY_SIZE_DP, clamp(dp, MIN_SIZE_DP, MAX_SIZE_DP)).apply();
    }

    public static float getAlpha(Context ctx) {
        return clamp(get(ctx).getFloat(KEY_ALPHA, DEFAULT_ALPHA), MIN_ALPHA, MAX_ALPHA);
    }

    // ---- 召回点 ----
    public static final String KEY_RECALL_SIZE_DP = "recall_size_dp";
    public static final String KEY_RECALL_ALPHA = "recall_alpha";
    public static final String KEY_RECALL_COLOR = "recall_color";

    public static final float DEFAULT_RECALL_SIZE_DP = 12f;   // 直径 dp
    public static final float MIN_RECALL_SIZE_DP = 6f;
    public static final float MAX_RECALL_SIZE_DP = 28f;
    public static final float DEFAULT_RECALL_ALPHA = 0.90f;
    public static final float MIN_RECALL_ALPHA = 0.0f;   // 0 = 完全透明
    public static final float MAX_RECALL_ALPHA = 1.0f;

    public static final int COLOR_GRAY = 0;
    public static final int COLOR_BLACK = 1;
    public static final int COLOR_WHITE = 2;
    /** 跟随系统深浅色：纯色模式下只在黑/白之间切换，灰永不生效。 */
    public static final int COLOR_FOLLOW = 3;

    /**
     * 把存储的配色档位解析成实际生效档位。
     * 「跟随系统」按当前系统 UI 模式转成黑（深色）/白（浅色），其余档位原样返回。
     * 该方法只影响纯色取色；自定义背景模式在调用方另行跳过，不受影响。
     */
    public static int effectiveColorIndex(Context ctx, int stored) {
        if (stored == COLOR_FOLLOW) {
            int night = ctx.getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
            return night == android.content.res.Configuration.UI_MODE_NIGHT_YES
                    ? COLOR_BLACK : COLOR_WHITE;
        }
        return stored;
    }

    public static float getRecallSizeDp(Context ctx) {
        return clamp(get(ctx).getFloat(KEY_RECALL_SIZE_DP, DEFAULT_RECALL_SIZE_DP),
                MIN_RECALL_SIZE_DP, MAX_RECALL_SIZE_DP);
    }

    public static void setRecallSizeDp(Context ctx, float dp) {
        get(ctx).edit().putFloat(KEY_RECALL_SIZE_DP,
                clamp(dp, MIN_RECALL_SIZE_DP, MAX_RECALL_SIZE_DP)).apply();
    }

    public static float getRecallAlpha(Context ctx) {
        return clamp(get(ctx).getFloat(KEY_RECALL_ALPHA, DEFAULT_RECALL_ALPHA),
                MIN_RECALL_ALPHA, MAX_RECALL_ALPHA);
    }

    public static void setRecallAlpha(Context ctx, float alpha) {
        get(ctx).edit().putFloat(KEY_RECALL_ALPHA,
                clamp(alpha, MIN_RECALL_ALPHA, MAX_RECALL_ALPHA)).apply();
    }

    public static int getRecallColorIndex(Context ctx) {
        return clampInt(get(ctx).getInt(KEY_RECALL_COLOR, COLOR_GRAY), 0, 3);
    }

    public static void setRecallColorIndex(Context ctx, int index) {
        get(ctx).edit().putInt(KEY_RECALL_COLOR, clampInt(index, 0, 3)).apply();
    }

    public static int recallColor(int index) {
        switch (index) {
            case COLOR_BLACK:
                return 0xFF202225;
            case COLOR_WHITE:
                return 0xFFF2F3F5;
            default:
                return 0xFFB0B4BA;
        }
    }

    // ---- 侧面板 ----
    public static final String KEY_PANEL_APPS = "panel_apps";
    public static final String KEY_PANEL_APPS_ORDER = "panel_apps_order"; // 逗号分隔 pkg，决定面板顺序

    public static Set<String> getPanelApps(Context ctx) {
        return new HashSet<>(get(ctx).getStringSet(KEY_PANEL_APPS, Collections.emptySet()));
    }

    public static void setPanelApps(Context ctx, Set<String> set) {
        get(ctx).edit().putStringSet(KEY_PANEL_APPS, set).apply();
    }

    /** 面板应用顺序（pkg 列表）；保持已保存的顺序，新增的追加到末尾。 */
    public static List<String> getPanelAppsOrder(Context ctx) {
        String csv = get(ctx).getString(KEY_PANEL_APPS_ORDER, "");
        List<String> out = new ArrayList<>();
        if (csv != null && !csv.isEmpty()) {
            for (String s : csv.split(",")) {
                if (!s.trim().isEmpty() && !out.contains(s.trim())) out.add(s.trim());
            }
        }
        return out;
    }

    /** 保存面板应用顺序（同时同步 Set，保证两处一致）。 */
    public static void setPanelAppsOrder(Context ctx, List<String> order) {
        StringBuilder sb = new StringBuilder();
        for (String pkg : order) {
            if (sb.length() > 0) sb.append(',');
            sb.append(pkg);
        }
        get(ctx).edit()
                .putString(KEY_PANEL_APPS_ORDER, sb.toString())
                .putStringSet(KEY_PANEL_APPS, new HashSet<>(order))
                .apply();
    }

    public static final String KEY_PANEL_COLOR = "panel_color";
    public static final String KEY_PANEL_ALPHA = "panel_alpha";

    public static final float DEFAULT_PANEL_ALPHA = 0.85f;
    public static final float MIN_PANEL_ALPHA = 0.30f;
    public static final float MAX_PANEL_ALPHA = 1.0f;

    public static int getPanelColorIndex(Context ctx) {
        return clampInt(get(ctx).getInt(KEY_PANEL_COLOR, COLOR_WHITE), 0, 3);
    }

    public static void setPanelColorIndex(Context ctx, int index) {
        get(ctx).edit().putInt(KEY_PANEL_COLOR, clampInt(index, 0, 3)).apply();
    }

    public static float getPanelAlpha(Context ctx) {
        return clamp(get(ctx).getFloat(KEY_PANEL_ALPHA, DEFAULT_PANEL_ALPHA),
                MIN_PANEL_ALPHA, MAX_PANEL_ALPHA);
    }

    public static void setPanelAlpha(Context ctx, float alpha) {
        get(ctx).edit().putFloat(KEY_PANEL_ALPHA,
                clamp(alpha, MIN_PANEL_ALPHA, MAX_PANEL_ALPHA)).apply();
    }

    public static int panelColorArgb(int index) {
        switch (index) {
            case COLOR_BLACK:
                return 0xFF202225;
            case COLOR_WHITE:
                return 0xFFF2F3F5;
            default:
                return 0xFFB0B4BA;
        }
    }

    // ---- 球菜单 ----
    public static final String KEY_MENU_COLOR = "menu_color";
    public static final String KEY_MENU_ALPHA = "menu_alpha";

    public static final float DEFAULT_MENU_ALPHA = 0.85f;
    public static final float MIN_MENU_ALPHA = 0.30f;
    public static final float MAX_MENU_ALPHA = 1.0f;

    public static int getMenuColorIndex(Context ctx) {
        // 默认跟随侧面板配色，保持两者视觉语言一致
        return clampInt(get(ctx).getInt(KEY_MENU_COLOR, getPanelColorIndex(ctx)), 0, 3);
    }

    public static void setMenuColorIndex(Context ctx, int index) {
        get(ctx).edit().putInt(KEY_MENU_COLOR, clampInt(index, 0, 3)).apply();
    }

    public static float getMenuAlpha(Context ctx) {
        return clamp(get(ctx).getFloat(KEY_MENU_ALPHA, DEFAULT_MENU_ALPHA),
                MIN_MENU_ALPHA, MAX_MENU_ALPHA);
    }

    public static void setMenuAlpha(Context ctx, float alpha) {
        get(ctx).edit().putFloat(KEY_MENU_ALPHA,
                clamp(alpha, MIN_MENU_ALPHA, MAX_MENU_ALPHA)).apply();
    }

    /** 调色板统一取色：黑 / 白 / 灰。菜单与侧面板共用。 */
    public static int paletteColorArgb(int index) {
        return panelColorArgb(index);
    }

    /** 浅色底（白/灰）时用深色按压高亮，深色底（黑）时用浅色按压高亮。 */
    public static boolean isLightPalette(int index) {
        return index == COLOR_WHITE || index == COLOR_GRAY;
    }

    // ---- 悬浮球本体配色 ----
    public static final String KEY_BALL_COLOR = "ball_color";

    public static int getBallColorIndex(Context ctx) {
        // 默认白色（全新安装的统一视觉）
        return clampInt(get(ctx).getInt(KEY_BALL_COLOR, COLOR_WHITE), 0, 3);
    }

    public static void setBallColorIndex(Context ctx, int index) {
        get(ctx).edit().putInt(KEY_BALL_COLOR, clampInt(index, 0, 3)).apply();
    }

    /** 球体填充色 + 图标色：黑/白/灰三档，图标色与填充色对比反转。 */
    public static int[] ballColors(int index) {
        switch (index) {
            case COLOR_BLACK:
                return new int[]{0xFF202225, 0xFFF2F3F5};
            case COLOR_WHITE:
                return new int[]{0xFFF2F3F5, 0xFF202225};
            default:
                return new int[]{0xFF4B4F56, 0xFFE8EAED};
        }
    }

    // ---- 外观模式（#28）----
    // 每个组件两种外观：纯色（黑白灰）/ 自定义背景图。选了图片后黑白灰对该组件不生效。
    public static final int MODE_SOLID = 0;
    public static final int MODE_IMAGE = 1;

    // 外观页上次停留的页签：0=纯色 1=自定义背景
    public static final String KEY_APPEARANCE_TAB = "appearance_tab";
    public static int getAppearanceTab(Context ctx) {
        return clampInt(get(ctx).getInt(KEY_APPEARANCE_TAB, 0), 0, 1);
    }
    public static void setAppearanceTab(Context ctx, int tab) {
        get(ctx).edit().putInt(KEY_APPEARANCE_TAB, clampInt(tab, 0, 1)).apply();
    }

    // 用新键名，避免旧版材质值(1/2)被误读成图片模式
    public static final String KEY_MODE_BALL = "mode_ball";
    public static final String KEY_MODE_MENU = "mode_menu";
    public static final String KEY_MODE_PANEL = "mode_panel";
    public static final String KEY_MODE_RECALL = "mode_recall";
    public static final String KEY_MODE_CLIP = "mode_clip";

    public static final String KEY_IMG_BALL = "img_ball";
    public static final String KEY_IMG_MENU = "img_menu";
    public static final String KEY_IMG_PANEL = "img_panel";
    public static final String KEY_IMG_RECALL = "img_recall";
    public static final String KEY_IMG_CLIP = "img_clip";

    /** #39 剪贴板弹窗配色（纯色档位 0白/1灰/2黑/3跟随系统）与不透明度。 */
    public static final String KEY_CLIP_COLOR = "clip_color";
    public static final String KEY_CLIP_ALPHA = "clip_alpha";
    public static final float DEFAULT_CLIP_ALPHA = 0.85f;

    public static int getClipColorIndex(Context ctx) {
        return clampInt(get(ctx).getInt(KEY_CLIP_COLOR, COLOR_WHITE), 0, 3);
    }
    public static void setClipColorIndex(Context ctx, int index) {
        get(ctx).edit().putInt(KEY_CLIP_COLOR, clampInt(index, 0, 3)).apply();
    }
    public static float getClipAlpha(Context ctx) {
        return clamp(get(ctx).getFloat(KEY_CLIP_ALPHA, DEFAULT_CLIP_ALPHA), 0.30f, 1.0f);
    }
    public static int getClipMode(Context ctx) { return getMode(ctx, KEY_MODE_CLIP); }
    public static String getClipImage(Context ctx) { return getImagePath(ctx, KEY_IMG_CLIP); }

    // 球/菜单/面板图片遮罩：颜色（黑/白）与深浅（0-90%）独立可调
    public static final String KEY_MASK_BALL = "mask_ball";   // 深浅（旧数据沿用）
    public static final String KEY_MASK_MENU = "mask_menu";
    public static final String KEY_MASK_PANEL = "mask_panel";
    public static final String KEY_MASK_COLOR_BALL = "maskc_ball"; // 颜色 0白/1黑
    public static final String KEY_MASK_COLOR_MENU = "maskc_menu";
    public static final String KEY_MASK_COLOR_PANEL = "maskc_panel";
    public static final String KEY_MASK_CLIP = "mask_clip";
    public static final String KEY_MASK_COLOR_CLIP = "maskc_clip";
    public static final int DEFAULT_MASK = 25;
    public static final int MASK_WHITE = 0;
    public static final int MASK_BLACK = 1;

    public static int getMode(Context ctx, String key) {
        return clampInt(get(ctx).getInt(key, MODE_SOLID), MODE_SOLID, MODE_IMAGE);
    }
    public static void setMode(Context ctx, String key, int mode) {
        get(ctx).edit().putInt(key, clampInt(mode, MODE_SOLID, MODE_IMAGE)).apply();
    }
    public static int getBallMode(Context ctx)   { return getMode(ctx, KEY_MODE_BALL); }
    public static int getMenuMode(Context ctx)   { return getMode(ctx, KEY_MODE_MENU); }
    public static int getPanelMode(Context ctx)  { return getMode(ctx, KEY_MODE_PANEL); }
    public static int getRecallMode(Context ctx) { return getMode(ctx, KEY_MODE_RECALL); }

    public static String getImagePath(Context ctx, String key) {
        return get(ctx).getString(key, null);
    }
    public static void setImagePath(Context ctx, String key, String path) {
        get(ctx).edit().putString(key, path).apply();
    }
    public static String getBallImage(Context ctx)   { return getImagePath(ctx, KEY_IMG_BALL); }
    public static String getMenuImage(Context ctx)   { return getImagePath(ctx, KEY_IMG_MENU); }
    public static String getPanelImage(Context ctx)  { return getImagePath(ctx, KEY_IMG_PANEL); }
    public static String getRecallImage(Context ctx) { return getImagePath(ctx, KEY_IMG_RECALL); }

    /** 遮罩深浅 0-70（再高就不如纯色，故封顶 70）。 */
    public static int getMask(Context ctx, String key) {
        return clampInt(get(ctx).getInt(key, DEFAULT_MASK), 0, 70);
    }
    public static void setMask(Context ctx, String key, int v) {
        get(ctx).edit().putInt(key, clampInt(v, 0, 70)).apply();
    }

    /** 遮罩颜色：黑 / 白。默认白（旧数据无颜色键，迁移后观感不变）。 */
    public static int getMaskColor(Context ctx, String key) {
        return clampInt(get(ctx).getInt(key, MASK_WHITE), MASK_WHITE, MASK_BLACK);
    }
    public static void setMaskColor(Context ctx, String key, int color) {
        get(ctx).edit().putInt(key, clampInt(color, MASK_WHITE, MASK_BLACK)).apply();
    }

    /** 全局颜色预设：把黑白灰配色应用到四个组件，并把四者都切回纯色模式。 */
    public static void applyGlobalColor(Context ctx, int color) {
        int c = clampInt(color, 0, 3);
        get(ctx).edit()
                .putInt(KEY_BALL_COLOR, c)
                .putInt(KEY_MENU_COLOR, c)
                .putInt(KEY_PANEL_COLOR, c)
                .putInt(KEY_RECALL_COLOR, c)
                .putInt(KEY_MODE_BALL, MODE_SOLID)
                .putInt(KEY_MODE_MENU, MODE_SOLID)
                .putInt(KEY_MODE_PANEL, MODE_SOLID)
                .putInt(KEY_MODE_RECALL, MODE_SOLID)
                .apply();
    }

    /** 四个组件的颜色是否全部一致；一致返回该颜色值，否则返回 -1。 */
    public static int uniformColor(Context ctx) {
        int ball = getBallColorIndex(ctx);
        if (getMenuColorIndex(ctx) == ball && getPanelColorIndex(ctx) == ball
                && getRecallColorIndex(ctx) == ball) return ball;
        return -1;
    }

    // ---- 导航模式 ----
    public static final String KEY_NAV_MODE = "nav_mode";
    public static final int NAV_MODE_MENU = 0;    // 单点菜单模式（默认，现有交互）
    public static final int NAV_MODE_GESTURE = 1; // 手势模式

    // ---- 首次安装引导：是否已完成导航方式二选一 ----
    public static final String KEY_ONBOARDING_DONE = "onboarding_done";
    public static boolean isOnboardingDone(Context ctx) {
        return get(ctx).getBoolean(KEY_ONBOARDING_DONE, false);
    }
    public static void setOnboardingDone(Context ctx) {
        get(ctx).edit().putBoolean(KEY_ONBOARDING_DONE, true).apply();
    }

    public static int getNavMode(Context ctx) {
        return clampInt(get(ctx).getInt(KEY_NAV_MODE, NAV_MODE_MENU), 0, 1);
    }

    public static void setNavMode(Context ctx, int mode) {
        get(ctx).edit().putInt(KEY_NAV_MODE, clampInt(mode, 0, 1)).apply();
    }

    // ---- 边缘行为 ----
    public static final String KEY_LEFT_EDGE_BEHAVIOR = "left_edge_behavior";
    public static final String KEY_RIGHT_EDGE_BEHAVIOR = "right_edge_behavior";

    public static final int EDGE_HALF_HIDE = 0;  // 半隐藏（原行为）
    public static final int EDGE_RECALL = 1;     // 直接隐藏到召回点

    public static int getLeftEdgeBehavior(Context ctx) {
        return clampInt(get(ctx).getInt(KEY_LEFT_EDGE_BEHAVIOR, EDGE_HALF_HIDE), 0, 1);
    }

    public static void setLeftEdgeBehavior(Context ctx, int behavior) {
        get(ctx).edit().putInt(KEY_LEFT_EDGE_BEHAVIOR, clampInt(behavior, 0, 1)).apply();
    }

    public static int getRightEdgeBehavior(Context ctx) {
        return clampInt(get(ctx).getInt(KEY_RIGHT_EDGE_BEHAVIOR, EDGE_HALF_HIDE), 0, 1);
    }

    public static void setRightEdgeBehavior(Context ctx, int behavior) {
        get(ctx).edit().putInt(KEY_RIGHT_EDGE_BEHAVIOR, clampInt(behavior, 0, 1)).apply();
    }

    // ---- 球运行态（v292）：半隐藏/召回点状态落盘，进程被杀服务重建后恢复杀前姿态 ----
    public static final String KEY_BALL_STATE = "ball_runtime_state";
    public static final String KEY_EDGE_SIDE = "ball_edge_side";

    public static int getBallState(Context ctx) {
        return clampInt(get(ctx).getInt(KEY_BALL_STATE, 0), 0, 2);
    }

    public static void setBallState(Context ctx, int state) {
        get(ctx).edit().putInt(KEY_BALL_STATE, clampInt(state, 0, 2)).apply();
    }

    public static int getEdgeSide(Context ctx) {
        return get(ctx).getInt(KEY_EDGE_SIDE, 0);
    }

    public static void setEdgeSide(Context ctx, int side) {
        get(ctx).edit().putInt(KEY_EDGE_SIDE, side).apply();
    }

    // ---- 崩溃日志（诊断用）：闪退时存堆栈，下次打开弹窗显示 ----
    public static final String KEY_CRASH_LOG = "crash_log";
    public static void saveCrashLog(Context ctx, String log) {
        get(ctx).edit().putString(KEY_CRASH_LOG, log).commit(); // 同步写，崩溃时来得及
    }
    public static String getCrashLog(Context ctx) {
        return get(ctx).getString(KEY_CRASH_LOG, null);
    }
    public static void clearCrashLog(Context ctx) {
        get(ctx).edit().remove(KEY_CRASH_LOG).apply();
    }

    // ---- 侧面板尺寸 ----
    public static final String KEY_PANEL_WIDTH_DP = "panel_width_dp";
    public static final String KEY_PANEL_HEIGHT_PCT = "panel_height_pct";
    public static final float PANEL_SCALE_BASE_DP = 48f; // 图标/内边距缩放基准（固定，不随默认值变）

    // ---- 面板整体大小缩放（#26 重构）：驱动面板一切尺寸，宽/长条在其上做比例微调 ----
    // 单列 / 双列各自一套值与安全范围（主人 2026-12-18 实测定），切换模式时互不干扰。
    public static final String KEY_PANEL_SCALE = "panel_scale";
    public static final String KEY_PANEL_WIDTH_DUAL = "panel_width_dual";
    public static final String KEY_PANEL_HEIGHT_DUAL = "panel_height_dual";
    public static final String KEY_PANEL_SCALE_DUAL = "panel_scale_dual";

    // 单列：缩放 0.9–1.25 / 宽 60–75dp / 长 35–100%
    public static final float MIN_PANEL_SCALE = 0.9f, MAX_PANEL_SCALE = 1.25f;
    public static final float MIN_PANEL_WIDTH_DP = 60f, MAX_PANEL_WIDTH_DP = 75f;
    public static final float MIN_PANEL_HEIGHT_PCT = 0.35f, MAX_PANEL_HEIGHT_PCT = 1.0f;
    // 双列：缩放 0.9–1.3 / 宽 90–120dp / 长 35–100%
    public static final float MIN_PANEL_SCALE_DUAL = 0.9f, MAX_PANEL_SCALE_DUAL = 1.3f;
    public static final float MIN_PANEL_WIDTH_DUAL = 90f, MAX_PANEL_WIDTH_DUAL = 120f;
    public static final float MIN_PANEL_HEIGHT_DUAL = 0.35f, MAX_PANEL_HEIGHT_DUAL = 1.0f;

    // 默认值取各安全范围中值
    public static final float DEFAULT_PANEL_SCALE = 1.0f;
    public static final float DEFAULT_PANEL_WIDTH_DP = 68f;
    public static final float DEFAULT_PANEL_HEIGHT_PCT = 0.92f;
    public static final float DEFAULT_PANEL_SCALE_DUAL = 1.0f;
    public static final float DEFAULT_PANEL_WIDTH_DUAL = 105f;
    public static final float DEFAULT_PANEL_HEIGHT_DUAL = 0.82f;

    private static boolean panelDual(Context ctx) { return getPanelColumns(ctx) >= 2; }

    /** 缩放滑条 step=0.05、起点 0.9；把任意旧值规整到网格，避免 MaterialSlider 抛 IllegalStateException。 */
    private static float snapScale(float v) {
        final float step = 0.05f, from = 0.9f;
        float snapped = from + Math.round((v - from) / step) * step;
        return Math.round(snapped * 1000f) / 1000f; // 消浮点尾差
    }

    public static float getPanelScale(Context ctx) {
        if (panelDual(ctx))
            return snapScale(clamp(get(ctx).getFloat(KEY_PANEL_SCALE_DUAL, DEFAULT_PANEL_SCALE_DUAL),
                    MIN_PANEL_SCALE_DUAL, MAX_PANEL_SCALE_DUAL));
        return snapScale(clamp(get(ctx).getFloat(KEY_PANEL_SCALE, DEFAULT_PANEL_SCALE),
                MIN_PANEL_SCALE, MAX_PANEL_SCALE));
    }
    public static void setPanelScale(Context ctx, float scale) {
        if (panelDual(ctx))
            get(ctx).edit().putFloat(KEY_PANEL_SCALE_DUAL,
                    clamp(snapScale(scale), MIN_PANEL_SCALE_DUAL, MAX_PANEL_SCALE_DUAL)).apply();
        else
            get(ctx).edit().putFloat(KEY_PANEL_SCALE,
                    clamp(snapScale(scale), MIN_PANEL_SCALE, MAX_PANEL_SCALE)).apply();
    }

    public static float getPanelWidthDp(Context ctx) {
        if (panelDual(ctx))
            return clamp(get(ctx).getFloat(KEY_PANEL_WIDTH_DUAL, DEFAULT_PANEL_WIDTH_DUAL),
                    MIN_PANEL_WIDTH_DUAL, MAX_PANEL_WIDTH_DUAL);
        return clamp(get(ctx).getFloat(KEY_PANEL_WIDTH_DP, DEFAULT_PANEL_WIDTH_DP),
                MIN_PANEL_WIDTH_DP, MAX_PANEL_WIDTH_DP);
    }
    public static void setPanelWidthDp(Context ctx, float dp) {
        if (panelDual(ctx))
            get(ctx).edit().putFloat(KEY_PANEL_WIDTH_DUAL,
                    clamp(dp, MIN_PANEL_WIDTH_DUAL, MAX_PANEL_WIDTH_DUAL)).apply();
        else
            get(ctx).edit().putFloat(KEY_PANEL_WIDTH_DP,
                    clamp(dp, MIN_PANEL_WIDTH_DP, MAX_PANEL_WIDTH_DP)).apply();
    }

    public static float getPanelHeightPct(Context ctx) {
        if (panelDual(ctx))
            return clamp(get(ctx).getFloat(KEY_PANEL_HEIGHT_DUAL, DEFAULT_PANEL_HEIGHT_DUAL),
                    MIN_PANEL_HEIGHT_DUAL, MAX_PANEL_HEIGHT_DUAL);
        return clamp(get(ctx).getFloat(KEY_PANEL_HEIGHT_PCT, DEFAULT_PANEL_HEIGHT_PCT),
                MIN_PANEL_HEIGHT_PCT, MAX_PANEL_HEIGHT_PCT);
    }
    public static void setPanelHeightPct(Context ctx, float pct) {
        if (panelDual(ctx))
            get(ctx).edit().putFloat(KEY_PANEL_HEIGHT_DUAL,
                    clamp(pct, MIN_PANEL_HEIGHT_DUAL, MAX_PANEL_HEIGHT_DUAL)).apply();
        else
            get(ctx).edit().putFloat(KEY_PANEL_HEIGHT_PCT,
                    clamp(pct, MIN_PANEL_HEIGHT_PCT, MAX_PANEL_HEIGHT_PCT)).apply();
    }

    /** 当前列模式下三个滑条的范围，供主页设置滑条 valueFrom/valueTo。 */
    public static float[] panelScaleRange(Context ctx) {
        return panelDual(ctx)
                ? new float[]{MIN_PANEL_SCALE_DUAL, MAX_PANEL_SCALE_DUAL}
                : new float[]{MIN_PANEL_SCALE, MAX_PANEL_SCALE};
    }
    public static float[] panelWidthRange(Context ctx) {
        return panelDual(ctx)
                ? new float[]{MIN_PANEL_WIDTH_DUAL, MAX_PANEL_WIDTH_DUAL}
                : new float[]{MIN_PANEL_WIDTH_DP, MAX_PANEL_WIDTH_DP};
    }
    public static float[] panelHeightRange(Context ctx) {
        return panelDual(ctx)
                ? new float[]{MIN_PANEL_HEIGHT_DUAL, MAX_PANEL_HEIGHT_DUAL}
                : new float[]{MIN_PANEL_HEIGHT_PCT, MAX_PANEL_HEIGHT_PCT};
    }

    // ---- 动作绑定：手势 ----
    public static final String KEY_GESTURE_SINGLE = "gesture_single";
    public static final String KEY_GESTURE_DOUBLE = "gesture_double";
    public static final String KEY_GESTURE_UP = "gesture_up";
    public static final String KEY_GESTURE_DOWN = "gesture_down";
    public static final String KEY_GESTURE_LEFT = "gesture_left";
    public static final String KEY_GESTURE_RIGHT = "gesture_right";
    public static final String KEY_GESTURE_NO_MOVE = "gesture_no_move";

    // 默认值与现有固定映射一致；单击默认不绑定。
    public static String getGestureAction(Context ctx, String key) {
        String def;
        switch (key) {
            case KEY_GESTURE_SINGLE:   def = ActionRegistry.A_NONE; break;
            case KEY_GESTURE_DOUBLE:   def = ActionRegistry.A_BACK; break;
            case KEY_GESTURE_UP:       def = ActionRegistry.A_RECENTS; break;
            case KEY_GESTURE_DOWN:     def = ActionRegistry.A_NOTIFICATIONS; break;
            case KEY_GESTURE_LEFT:     def = ActionRegistry.A_SIDE_PANEL; break;
            case KEY_GESTURE_RIGHT:    def = ActionRegistry.A_APP_SETTINGS; break;
            case KEY_GESTURE_NO_MOVE:  def = ActionRegistry.A_HOME; break;
            default:                   def = ActionRegistry.A_NONE; break;
        }
        return get(ctx).getString(key, def);
    }

    public static void setGestureAction(Context ctx, String key, String actionId) {
        get(ctx).edit().putString(key, actionId == null ? ActionRegistry.A_NONE : actionId).apply();
    }

    public static void resetGestureActions(Context ctx) {
        get(ctx).edit()
                .remove(KEY_GESTURE_SINGLE).remove(KEY_GESTURE_DOUBLE)
                .remove(KEY_GESTURE_UP).remove(KEY_GESTURE_DOWN)
                .remove(KEY_GESTURE_LEFT).remove(KEY_GESTURE_RIGHT)
                .remove(KEY_GESTURE_NO_MOVE)
                .apply();
    }

    // ---- 动作绑定：菜单项（对应 #13）----
    public static final String KEY_MENU_ACTIONS = "menu_actions";
    public static final String DEFAULT_MENU_ACTIONS =
            ActionRegistry.A_BACK + "," + ActionRegistry.A_HOME + ","
                    + ActionRegistry.A_RECENTS + "," + ActionRegistry.A_NOTIFICATIONS + ","
                    + ActionRegistry.A_SIDE_PANEL;

    public static String getMenuActions(Context ctx) {
        return get(ctx).getString(KEY_MENU_ACTIONS, DEFAULT_MENU_ACTIONS);
    }

    public static void setMenuActions(Context ctx, String csv) {
        get(ctx).edit().putString(KEY_MENU_ACTIONS, csv).apply();
    }

    public static void resetMenuActions(Context ctx) {
        get(ctx).edit().remove(KEY_MENU_ACTIONS).apply();
    }

    // ---- 动作绑定：面板快键（对应 #25）----
    public static final String KEY_PANEL_QUICK = "panel_quick";
    public static final String DEFAULT_PANEL_QUICK =
            ActionRegistry.A_SCREENSHOT + "," + ActionRegistry.A_LOCK_SCREEN + ","
                    + ActionRegistry.A_POWER_DIALOG + "," + ActionRegistry.A_SYSTEM_SETTINGS;

    public static String getPanelQuick(Context ctx) {
        return get(ctx).getString(KEY_PANEL_QUICK, DEFAULT_PANEL_QUICK);
    }

    public static void setPanelQuick(Context ctx, String csv) {
        get(ctx).edit().putString(KEY_PANEL_QUICK, csv).apply();
    }

    public static void resetPanelQuick(Context ctx) {
        get(ctx).edit().remove(KEY_PANEL_QUICK).apply();
    }

    // ---- 面板应用列显示模式（对应 #26）----
    public static final String KEY_PANEL_COLUMNS = "panel_columns";
    public static int getPanelColumns(Context ctx) {
        return get(ctx).getInt(KEY_PANEL_COLUMNS, 1);
    }
    public static void setPanelColumns(Context ctx, int columns) {
        get(ctx).edit().putInt(KEY_PANEL_COLUMNS, columns).apply();
    }

    // ---- 蓄力时长 ----
    public static final String KEY_HOLD_DURATION_MS = "hold_duration_ms";
    public static final int DEFAULT_HOLD_MS = 280;
    public static final int MIN_HOLD_MS = 150;
    public static final int MAX_HOLD_MS = 800;

    public static int getHoldDurationMs(Context ctx) {
        return clampInt(get(ctx).getInt(KEY_HOLD_DURATION_MS, DEFAULT_HOLD_MS), MIN_HOLD_MS, MAX_HOLD_MS);
    }

    public static void setHoldDurationMs(Context ctx, int ms) {
        get(ctx).edit().putInt(KEY_HOLD_DURATION_MS, clampInt(ms, MIN_HOLD_MS, MAX_HOLD_MS)).apply();
    }

    // ---- #29 甩动召唤球 ----
    public static final String KEY_SHAKE_ENABLED = "shake_enabled";
    public static final String KEY_SHAKE_NORMAL = "shake_state_normal";
    public static final String KEY_SHAKE_EDGE = "shake_state_edge";
    public static final String KEY_SHAKE_RECALL = "shake_state_recall";
    public static final String KEY_SHAKE_MODE = "shake_mode";        // 0=召唤回固定位置 1=按甩动方向移动
    public static final String KEY_SHAKE_SENSITIVITY = "shake_sensitivity"; // 0-100
    public static final String KEY_SHAKE_ELASTICITY = "shake_elasticity";   // 0-100 → 弹性 0.3-0.9
    public static final String KEY_SHAKE_TARGET_X = "shake_target_rx";      // 目标位置百分比 0-1
    public static final String KEY_SHAKE_TARGET_Y = "shake_target_ry";
    public static final String KEY_SHAKE_FLIP_X = "shake_flip_x";           // 方向校准：左右反转
    public static final String KEY_SHAKE_FLIP_Y = "shake_flip_y";           // 方向校准：上下反转
    public static final String KEY_SHAKE_SETTLE_MS = "shake_settle_ms";     // 召回收敛前的乱弹时长
    public static final int DEFAULT_SHAKE_SETTLE_MS = 1500;
    public static final String KEY_DOUBLE_TAP_BACK = "double_tap_back";   // 双击背面换边
    public static final int SHAKE_MODE_SUMMON = 0;
    public static final int SHAKE_MODE_DIRECTION = 1;
    public static final int DEFAULT_SHAKE_SENSITIVITY = 50;
    public static final int DEFAULT_SHAKE_ELASTICITY = 70;

    public static boolean isShakeEnabled(Context ctx) {
        return get(ctx).getBoolean(KEY_SHAKE_ENABLED, false);
    }
    public static void setShakeEnabled(Context ctx, boolean v) {
        get(ctx).edit().putBoolean(KEY_SHAKE_ENABLED, v).apply();
    }
    public static boolean isShakeStateOn(Context ctx, String key) {
        return get(ctx).getBoolean(key, false);
    }
    public static void setShakeState(Context ctx, String key, boolean v) {
        get(ctx).edit().putBoolean(key, v).apply();
    }
    public static int getShakeMode(Context ctx) {
        return clampInt(get(ctx).getInt(KEY_SHAKE_MODE, SHAKE_MODE_SUMMON), 0, 1);
    }
    public static void setShakeMode(Context ctx, int mode) {
        get(ctx).edit().putInt(KEY_SHAKE_MODE, clampInt(mode, 0, 1)).apply();
    }
    public static int getShakeSensitivity(Context ctx) {
        return clampInt(get(ctx).getInt(KEY_SHAKE_SENSITIVITY, DEFAULT_SHAKE_SENSITIVITY), 0, 100);
    }
    public static void setShakeSensitivity(Context ctx, int v) {
        get(ctx).edit().putInt(KEY_SHAKE_SENSITIVITY, clampInt(v, 0, 100)).apply();
    }
    public static int getShakeElasticity(Context ctx) {
        return clampInt(get(ctx).getInt(KEY_SHAKE_ELASTICITY, DEFAULT_SHAKE_ELASTICITY), 0, 100);
    }
    public static void setShakeElasticity(Context ctx, int v) {
        get(ctx).edit().putInt(KEY_SHAKE_ELASTICITY, clampInt(v, 0, 100)).apply();
    }
    /** 弹性滑条 0-100 → 弹性系数 0.30-0.90。 */
    public static float shakeElasticityFactor(Context ctx) {
        return 0.30f + (getShakeElasticity(ctx) / 100f) * 0.60f;
    }
    /** 召唤目标位置（百分比），默认屏幕中上。 */
    public static float[] getShakeTarget(Context ctx) {
        return new float[]{
                clamp(get(ctx).getFloat(KEY_SHAKE_TARGET_X, 0.5f), 0f, 1f),
                clamp(get(ctx).getFloat(KEY_SHAKE_TARGET_Y, 0.35f), 0f, 1f)
        };
    }
    public static void setShakeTarget(Context ctx, float rx, float ry) {
        get(ctx).edit()
                .putFloat(KEY_SHAKE_TARGET_X, clamp(rx, 0f, 1f))
                .putFloat(KEY_SHAKE_TARGET_Y, clamp(ry, 0f, 1f)).apply();
    }
    public static boolean isShakeFlipX(Context ctx) { return get(ctx).getBoolean(KEY_SHAKE_FLIP_X, false); }
    public static boolean isShakeFlipY(Context ctx) { return get(ctx).getBoolean(KEY_SHAKE_FLIP_Y, false); }
    public static void setShakeFlipX(Context ctx, boolean v) { get(ctx).edit().putBoolean(KEY_SHAKE_FLIP_X, v).apply(); }
    public static void setShakeFlipY(Context ctx, boolean v) { get(ctx).edit().putBoolean(KEY_SHAKE_FLIP_Y, v).apply(); }
    public static int getShakeSettleMs(Context ctx) {
        return clampInt(get(ctx).getInt(KEY_SHAKE_SETTLE_MS, DEFAULT_SHAKE_SETTLE_MS), 500, 4000);
    }
    public static void setShakeSettleMs(Context ctx, int ms) {
        get(ctx).edit().putInt(KEY_SHAKE_SETTLE_MS, clampInt(ms, 500, 4000)).apply();
    }
    public static boolean isDoubleTapBackEnabled(Context ctx) {
        return get(ctx).getBoolean(KEY_DOUBLE_TAP_BACK, false);
    }
    public static void setDoubleTapBackEnabled(Context ctx, boolean v) {
        get(ctx).edit().putBoolean(KEY_DOUBLE_TAP_BACK, v).apply();
    }

    // ---------------------------------------------------------------- #35 体感移动（先拿平，再慢倾斜）
    public static final String KEY_TILT_ENABLED = "tilt_enabled";
    public static final String KEY_TILT_NORMAL = "tilt_state_normal";
    public static final String KEY_TILT_EDGE = "tilt_state_edge";
    public static final String KEY_TILT_RECALL = "tilt_state_recall";
    public static final String KEY_TILT_CALIBRATED = "tilt_calibrated";
    public static final String KEY_TILT_CAL_PITCH = "tilt_cal_pitch";
    public static final String KEY_TILT_CAL_ROLL = "tilt_cal_roll";
    public static final String KEY_TILT_FLIP_X = "tilt_flip_x";
    public static final String KEY_TILT_FLIP_Y = "tilt_flip_y";
    public static final String KEY_TILT_STRENGTH = "tilt_strength"; // 0-100

    public static boolean isTiltEnabled(Context ctx) {
        return get(ctx).getBoolean(KEY_TILT_ENABLED, false);
    }
    public static void setTiltEnabled(Context ctx, boolean v) {
        get(ctx).edit().putBoolean(KEY_TILT_ENABLED, v).apply();
    }
    public static boolean isTiltStateOn(Context ctx, String key) {
        return get(ctx).getBoolean(key, false);
    }
    public static void setTiltState(Context ctx, String key, boolean v) {
        get(ctx).edit().putBoolean(key, v).apply();
    }
    public static boolean isTiltCalibrated(Context ctx) {
        return get(ctx).getBoolean(KEY_TILT_CALIBRATED, false);
    }
    /** 校准基准：旋转矢量解出的 pitch/roll，单位度。 */
    public static void setTiltCalibration(Context ctx, float pitch, float roll) {
        get(ctx).edit().putBoolean(KEY_TILT_CALIBRATED, true)
                .putFloat(KEY_TILT_CAL_PITCH, pitch)
                .putFloat(KEY_TILT_CAL_ROLL, roll).apply();
    }
    public static void clearTiltCalibration(Context ctx) {
        get(ctx).edit().putBoolean(KEY_TILT_CALIBRATED, false).apply();
    }
    public static float[] getTiltCalibration(Context ctx) {
        return new float[]{
                get(ctx).getFloat(KEY_TILT_CAL_PITCH, 0f),
                get(ctx).getFloat(KEY_TILT_CAL_ROLL, 0f)
        };
    }
    public static boolean isTiltFlipX(Context ctx) { return get(ctx).getBoolean(KEY_TILT_FLIP_X, false); }
    public static boolean isTiltFlipY(Context ctx) { return get(ctx).getBoolean(KEY_TILT_FLIP_Y, false); }
    public static void setTiltFlipX(Context ctx, boolean v) { get(ctx).edit().putBoolean(KEY_TILT_FLIP_X, v).apply(); }
    public static void setTiltFlipY(Context ctx, boolean v) { get(ctx).edit().putBoolean(KEY_TILT_FLIP_Y, v).apply(); }
    public static int getTiltStrength(Context ctx) {
        return clampInt(get(ctx).getInt(KEY_TILT_STRENGTH, 50), 0, 100);
    }
    public static void setTiltStrength(Context ctx, int v) {
        get(ctx).edit().putInt(KEY_TILT_STRENGTH, clampInt(v, 0, 100)).apply();
    }

    // ---------------------------------------------------------------- 图标风格（全 App 统一）
    public static final String KEY_ICON_STYLE = "icon_style";
    public static int getIconStyle(Context ctx) {
        return clampInt(get(ctx).getInt(KEY_ICON_STYLE, 3), 0, 3); // 默认 Material（v1.8.3 起）：老用户升级后感知图标变化
    }
    public static void setIconStyle(Context ctx, int style) {
        get(ctx).edit().putInt(KEY_ICON_STYLE, clampInt(style, 0, 3)).apply();
    }

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    public static void setAlpha(Context ctx, float alpha) {
        get(ctx).edit().putFloat(KEY_ALPHA, clamp(alpha, MIN_ALPHA, MAX_ALPHA)).apply();
    }

    // ---- 半隐藏透明度（v292）：与球透明度解耦独立调节；老设备首读按球透明度×0.5 系数迁移 ----
    // 下限比球透明度更低（5%）：半隐藏态可以更淡
    public static final float MIN_EDGE_ALPHA = 0.05f;
    public static final String KEY_EDGE_ALPHA = "ball_edge_alpha";

    public static float getEdgeAlpha(Context ctx) {
        android.content.SharedPreferences sp = get(ctx);
        float v = sp.contains(KEY_EDGE_ALPHA)
                ? sp.getFloat(KEY_EDGE_ALPHA, MIN_EDGE_ALPHA)
                : getAlpha(ctx) * 0.5f;
        return clamp(v, MIN_EDGE_ALPHA, MAX_ALPHA);
    }

    public static void setEdgeAlpha(Context ctx, float alpha) {
        get(ctx).edit().putFloat(KEY_EDGE_ALPHA, clamp(alpha, MIN_EDGE_ALPHA, MAX_ALPHA)).apply();
    }

    // ---- 下载镜像前缀（v294）：更新包下载 URL 前拼此前缀；空 = 直连 GitHub ----
    public static final String KEY_DL_MIRROR_PREFIX = "dl_mirror_prefix";

    public static String getDlMirrorPrefix(Context ctx) {
        String p = get(ctx).getString(KEY_DL_MIRROR_PREFIX, "");
        return p == null ? "" : p.trim();
    }

    public static void setDlMirrorPrefix(Context ctx, String prefix) {
        get(ctx).edit().putString(KEY_DL_MIRROR_PREFIX, prefix == null ? "" : prefix.trim()).apply();
    }



    public static final String KEY_POS_RATIO_X = "ball_pos_rx";
    public static final String KEY_POS_RATIO_Y = "ball_pos_ry";
    public static final String KEY_POS_SCREEN_W = "ball_pos_screen_w";
    public static final String KEY_POS_SCREEN_H = "ball_pos_screen_h";

    /**
     * 取球位置：优先用相对比例 × 当前屏幕尺寸还原（分辨率变化后位置仍相对一致）。
     * curW/curH 是当前屏幕尺寸；defX/defY 是默认位置；ballSize 用于边界限制。
     * 兼容旧版绝对 px 数据：若无比例记录但有旧 px，则按当前屏幕 clamp 后使用一次。
     */
    public static float[] getLastPosition(Context ctx, float defX, float defY,
                                          float curW, float curH, float ballSize) {
        SharedPreferences sp = get(ctx);
        float rx = sp.getFloat(KEY_POS_RATIO_X, -1f);
        float ry = sp.getFloat(KEY_POS_RATIO_Y, -1f);
        float maxX = Math.max(1f, curW - ballSize);
        float maxY = Math.max(1f, curH - ballSize);
        if (rx >= 0f && ry >= 0f) {
            return new float[]{
                    clamp(rx * maxX, 0f, maxX),
                    clamp(ry * maxY, 0f, maxY)
            };
        }
        // 旧数据迁移：读取绝对 px 并 clamp 到当前屏幕
        float oldX = sp.getFloat(KEY_POS_X, -1f);
        float oldY = sp.getFloat(KEY_POS_Y, -1f);
        if (oldX >= 0f && oldY >= 0f) {
            return new float[]{clamp(oldX, 0f, maxX), clamp(oldY, 0f, maxY)};
        }
        return new float[]{defX, defY};
    }

    /** 读取已存的位置比例（无记录返回 null）。用于分辨率变化时按"干净比例"重定位。 */
    public static float[] getStoredRatio(Context ctx) {
        SharedPreferences sp = get(ctx);
        float rx = sp.getFloat(KEY_POS_RATIO_X, -1f);
        float ry = sp.getFloat(KEY_POS_RATIO_Y, -1f);
        if (rx < 0f || ry < 0f) return null;
        return new float[]{rx, ry};
    }

    /** 存球位置：按比例存（相对当前屏幕尺寸），分辨率变化后仍能还原相对位置。 */
    public static void savePosition(Context ctx, float x, float y, float curW, float curH, float ballSize) {
        float maxX = Math.max(1f, curW - ballSize);
        float maxY = Math.max(1f, curH - ballSize);
        float rx = clamp(x / maxX, 0f, 1f);
        float ry = clamp(y / maxY, 0f, 1f);
        get(ctx).edit()
                .putFloat(KEY_POS_RATIO_X, rx)
                .putFloat(KEY_POS_RATIO_Y, ry)
                .putFloat(KEY_POS_SCREEN_W, curW)
                .putFloat(KEY_POS_SCREEN_H, curH)
                .apply();
    }

    // ---- 录屏路线（实验室录屏设置）----
    public static final String KEY_RECORD_ROUTE = "record_route";
    public static final int RECORD_ROUTE_NONE = 0;     // 未选择：动作库无录屏动作
    public static final int RECORD_ROUTE_SHIZUKU = 1;  // Shizuku shell 无感录屏
    public static final int RECORD_ROUTE_NORMAL = 2;   // 常规 MediaProjection（弹授权框）

    public static int getRecordRoute(Context ctx) {
        return clampInt(get(ctx).getInt(KEY_RECORD_ROUTE, RECORD_ROUTE_NONE), 0, 2);
    }

    public static void setRecordRoute(Context ctx, int route) {
        get(ctx).edit().putInt(KEY_RECORD_ROUTE, clampInt(route, 0, 2)).apply();
    }

    /** 录屏动作是否启用（选了路线才进动作库）。 */
    public static boolean isRecordEnabled(Context ctx) {
        return getRecordRoute(ctx) != RECORD_ROUTE_NONE;
    }

    // ---- 分屏工作台入口（实验室开关，默认关）----
    public static final String KEY_WORKBENCH_ENTRY = "workbench_entry_enabled";

    public static boolean isWorkbenchEntryEnabled(Context ctx) {
        return get(ctx).getBoolean(KEY_WORKBENCH_ENTRY, false);
    }

    public static void setWorkbenchEntryEnabled(Context ctx, boolean v) {
        get(ctx).edit().putBoolean(KEY_WORKBENCH_ENTRY, v).apply();
    }

    // ---- 悬浮球阴影（v152：球周柔和投影，外观设置开关，默认开）----
    public static final String KEY_BALL_SHADOW = "ball_shadow_enabled";

    public static boolean getBallShadow(Context ctx) {
        return get(ctx).getBoolean(KEY_BALL_SHADOW, true);
    }

    public static void setBallShadow(Context ctx, boolean v) {
        get(ctx).edit().putBoolean(KEY_BALL_SHADOW, v).apply();
    }

    // ---- 组件阴影家族（v156：菜单/侧面板/召回点/短语弹窗，默认开）----
    public static final String KEY_MENU_SHADOW = "menu_shadow_enabled";
    public static final String KEY_PANEL_SHADOW = "panel_shadow_enabled";
    public static final String KEY_RECALL_SHADOW = "recall_shadow_enabled";
    public static final String KEY_CLIP_SHADOW = "clip_shadow_enabled";

    public static boolean getBoolPref(Context ctx, String key) {
        return get(ctx).getBoolean(key, true);
    }

    public static void setBoolPref(Context ctx, String key, boolean v) {
        get(ctx).edit().putBoolean(key, v).apply();
    }

    // ---- 分屏工作台槽位记忆（v93 多格：csv 包名，优雅退出保存、开场恢复）----
    public static final String KEY_WORKBENCH_SLOTS = "workbench_slots";

    public static java.util.List<String> getWorkbenchSlots(Context ctx) {
        java.util.List<String> out = new java.util.ArrayList<>();
        String s = get(ctx).getString(KEY_WORKBENCH_SLOTS, "");
        if (s != null && !s.isEmpty()) {
            for (String p : s.split(",")) {
                if (!p.isEmpty()) out.add(p);
            }
        }
        return out;
    }

    public static void setWorkbenchSlots(Context ctx, java.util.List<String> pkgs) {
        StringBuilder sb = new StringBuilder();
        for (String p : pkgs) {
            if (sb.length() > 0) sb.append(',');
            sb.append(p);
        }
        get(ctx).edit().putString(KEY_WORKBENCH_SLOTS, sb.toString()).apply();
    }

    // ---- 工作台预设（v139：名字 + 有序包名列表，上限 WB_PRESET_MAX；JSON 存）----
    public static final int WB_PRESET_MAX = 10;
    public static final String KEY_WORKBENCH_PRESETS = "workbench_presets";

    /** 单个预设：名字 + 有序包名（顺序 = 槽位顺序）。 */
    public static final class WbPreset {
        public String name;
        public final java.util.List<String> pkgs = new java.util.ArrayList<>();
        public WbPreset(String nameIn) { name = nameIn; }
    }

    public static java.util.List<WbPreset> getWorkbenchPresets(Context ctx) {
        java.util.List<WbPreset> out = new java.util.ArrayList<>();
        String s = get(ctx).getString(KEY_WORKBENCH_PRESETS, "");
        if (s == null || s.isEmpty()) return out;
        try {
            org.json.JSONArray arr = new org.json.JSONArray(s);
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject o = arr.getJSONObject(i);
                WbPreset p = new WbPreset(o.optString("name", ""));
                org.json.JSONArray pk = o.optJSONArray("pkgs");
                if (pk != null) {
                    for (int j = 0; j < pk.length(); j++) {
                        String q = pk.optString(j, "");
                        if (!q.isEmpty()) p.pkgs.add(q);
                    }
                }
                out.add(p);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    public static void setWorkbenchPresets(Context ctx, java.util.List<WbPreset> presets) {
        org.json.JSONArray arr = new org.json.JSONArray();
        try {
            for (WbPreset p : presets) {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("name", p.name);
                org.json.JSONArray pk = new org.json.JSONArray();
                for (String q : p.pkgs) pk.put(q);
                o.put("pkgs", pk);
                arr.put(o);
            }
            get(ctx).edit().putString(KEY_WORKBENCH_PRESETS, arr.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    // ---- 强制旋转入口（实验室开关，默认关）----
    public static final String KEY_FORCE_ROTATE_ENTRY = "force_rotate_entry_enabled";

    public static boolean isForceRotateEntryEnabled(Context ctx) {
        return get(ctx).getBoolean(KEY_FORCE_ROTATE_ENTRY, false);
    }

    public static void setForceRotateEntryEnabled(Context ctx, boolean v) {
        get(ctx).edit().putBoolean(KEY_FORCE_ROTATE_ENTRY, v).apply();
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
