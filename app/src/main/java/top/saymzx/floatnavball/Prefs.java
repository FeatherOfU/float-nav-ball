package top.saymzx.floatnavball;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Collections;
import java.util.HashSet;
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
    public static final float DEFAULT_ALPHA = 0.55f;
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
    public static final float DEFAULT_RECALL_ALPHA = 0.30f;
    public static final float MIN_RECALL_ALPHA = 0.10f;
    public static final float MAX_RECALL_ALPHA = 1.0f;

    public static final int COLOR_GRAY = 0;
    public static final int COLOR_BLACK = 1;
    public static final int COLOR_WHITE = 2;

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
        return clampInt(get(ctx).getInt(KEY_RECALL_COLOR, COLOR_GRAY), 0, 2);
    }

    public static void setRecallColorIndex(Context ctx, int index) {
        get(ctx).edit().putInt(KEY_RECALL_COLOR, clampInt(index, 0, 2)).apply();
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

    public static Set<String> getPanelApps(Context ctx) {
        return new HashSet<>(get(ctx).getStringSet(KEY_PANEL_APPS, Collections.emptySet()));
    }

    public static void setPanelApps(Context ctx, Set<String> set) {
        get(ctx).edit().putStringSet(KEY_PANEL_APPS, set).apply();
    }

    public static final String KEY_PANEL_COLOR = "panel_color";
    public static final String KEY_PANEL_ALPHA = "panel_alpha";

    public static final float DEFAULT_PANEL_ALPHA = 0.92f;
    public static final float MIN_PANEL_ALPHA = 0.30f;
    public static final float MAX_PANEL_ALPHA = 1.0f;

    public static int getPanelColorIndex(Context ctx) {
        return clampInt(get(ctx).getInt(KEY_PANEL_COLOR, COLOR_BLACK), 0, 2);
    }

    public static void setPanelColorIndex(Context ctx, int index) {
        get(ctx).edit().putInt(KEY_PANEL_COLOR, clampInt(index, 0, 2)).apply();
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

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    public static void setAlpha(Context ctx, float alpha) {
        get(ctx).edit().putFloat(KEY_ALPHA, clamp(alpha, MIN_ALPHA, MAX_ALPHA)).apply();
    }

    public static float[] getLastPosition(Context ctx, float defX, float defY) {
        float x = get(ctx).getFloat(KEY_POS_X, -1f);
        float y = get(ctx).getFloat(KEY_POS_Y, -1f);
        if (x < 0 || y < 0) return new float[]{defX, defY};
        return new float[]{x, y};
    }

    public static void savePosition(Context ctx, float x, float y) {
        get(ctx).edit().putFloat(KEY_POS_X, x).putFloat(KEY_POS_Y, y).apply();
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
