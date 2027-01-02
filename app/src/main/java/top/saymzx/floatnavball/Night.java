package top.saymzx.floatnavball;

import android.content.Context;

/** v244 跟随系统深色模式：代码建页用的语义色板。
 *  浅色值与 values/colors.xml 对齐，夜间值与 values-night/colors.xml 对齐；
 *  调用处把硬编码整数换成 Night.xxx(ctx)，不再散着写死。 */
public final class Night {

    private Night() {}

    public static boolean on(Context c) {
        return (c.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    /** 页面底 */
    public static int bg(Context c) { return on(c) ? 0xFF14171C : 0xFFF5F6F8; }
    /** 卡片底 */
    public static int card(Context c) { return on(c) ? 0xFF1E2126 : 0xFFFFFFFF; }
    /** 选中底（选中卡/点亮胶囊） */
    public static int sel(Context c) { return on(c) ? 0xFF2A3038 : 0xFFE3E7EC; }
    /** 按压高亮底 */
    public static int press(Context c) { return on(c) ? 0xFF2A2F36 : 0xFFEDEFF2; }
    /** 主标题字 */
    public static int ink(Context c) { return on(c) ? 0xFFE8EAED : 0xFF1C1E23; }
    /** 次级字 */
    public static int sub(Context c) { return on(c) ? 0xFFA8AEB8 : 0xFF676D77; }
    /** 三级字（提示） */
    public static int ter(Context c) { return on(c) ? 0xFF7E858F : 0xFF9AA0A8; }
    /** 卡片描边/分隔线 */
    public static int line(Context c) { return on(c) ? 0xFF2E333A : 0xFFECEEF1; }
    /** 控件描边（胶囊/图标钮边） */
    public static int edge(Context c) { return on(c) ? 0xFF3A414A : 0xFFCFD4DA; }
    /** 深灰主色块（胶囊/圆钮底），深浅两用 */
    public static int slate(Context c) { return 0xFF56606E; }
    /** 石板色文字（多选条动作字等）：浅=深石板 / 夜=亮石板灰 */
    public static int slateText(Context c) { return on(c) ? 0xFF9AA6B5 : 0xFF56606E; }
    /** 选中胶囊底：浅=石板灰照旧 / 夜=深石板灰（浅色底+白字在深色模式太晃） */
    public static int selFill(Context c) { return on(c) ? 0xFF39414D : 0xFF56606E; }
    /** 选中胶囊字：浅=白 / 夜=灰白 */
    public static int selFillText(Context c) { return on(c) ? 0xFFE8EAED : 0xFFFFFFFF; }
}
