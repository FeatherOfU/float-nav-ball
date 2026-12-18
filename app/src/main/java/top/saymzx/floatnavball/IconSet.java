package top.saymzx.floatnavball;

import android.content.Context;

/**
 * 图标风格：全 App 统一把"逻辑图标名"映射到当前风格的 drawable 资源。
 * 风格存 Prefs（0 自绘 / 1 Lucide / 2 Phosphor / 3 Material），切换后菜单/面板/选择器实时生效。
 */
public final class IconSet {

    public static final int STYLE_CLASSIC = 0;
    public static final int STYLE_LUCIDE = 1;
    public static final int STYLE_PHOSPHOR = 2;
    public static final int STYLE_MATERIAL = 3;

    private IconSet() {}

    /** 逻辑图标名 → 当前风格的 drawable 资源 ID。 */
    public static int resolve(Context ctx, String key) {
        return resolveForStyle(ctx, Prefs.getIconStyle(ctx), key);
    }

    /** 按指定风格解析（预览用，不受当前全局风格影响）。 */
    public static int resolveForStyle(Context ctx, int style, String key) {
        if (key == null || key.isEmpty()) key = "settings";
        String prefix;
        switch (style) {
            case STYLE_LUCIDE:   prefix = "ic_luc_"; break;
            case STYLE_PHOSPHOR: prefix = "ic_phos_"; break;
            case STYLE_MATERIAL: prefix = "ic_mat_"; break;
            default:             prefix = "ic_"; break;
        }
        String name = prefix + key;
        int id = ctx.getResources().getIdentifier(name, "drawable", ctx.getPackageName());
        // 缺图兜底：回退到自绘，再兜底到 settings
        if (id == 0) {
            id = ctx.getResources().getIdentifier("ic_" + key, "drawable", ctx.getPackageName());
        }
        if (id == 0) id = R.drawable.ic_settings;
        return id;
    }

    /** 风格显示名（外观设置按钮用）。 */
    public static int labelRes(int style) {
        switch (style) {
            case STYLE_LUCIDE:   return R.string.icon_style_lucide;
            case STYLE_PHOSPHOR: return R.string.icon_style_phosphor;
            case STYLE_MATERIAL: return R.string.icon_style_material;
            default:             return R.string.icon_style_classic;
        }
    }
}
