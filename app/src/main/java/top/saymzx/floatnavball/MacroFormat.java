package top.saymzx.floatnavball;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

/** 组合步骤的文字描述：编辑页和回放反馈共用同一套文案。 */
public final class MacroFormat {

    private MacroFormat() {}

    /** v184：给缺隐藏稳定 ID 的步骤补上（跳转步骤目标记 ID，排序插删不错位）。 */
    public static void ensureSids(JSONArray arr) {
        if (arr == null) return;
        try {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject st = arr.optJSONObject(i);
                if (st == null) continue;
                if (st.optString("sid", "").isEmpty()) {
                    st.put("sid", "s" + java.util.UUID.randomUUID().toString().substring(0, 8));
                }
                for (String k : new String[]{"steps", "then", "else"}) ensureSids(st.optJSONArray(k));
            }
        } catch (Throwable ignored) {}
    }

    /** 条件描述：判断 · 前台应用 = 微信 / 判断 · 屏幕方向 = 横屏 ……；空条件返回「未设置」。 */
    public static String cond(Context ctx, JSONObject c) {
        if (c == null) return ctx.getString(R.string.macro_group_cond_unset);
        try {
            String kind = c.optString("kind", "foreground");
            if ("orientation".equals(kind)) {
                String v = "landscape".equals(c.optString("value", ""))
                        ? ctx.getString(R.string.macro_group_cond_landscape)
                        : ctx.getString(R.string.macro_group_cond_portrait);
                return ctx.getString(R.string.macro_group_cond_desc_orient, v);
            }
            if ("time".equals(kind)) {
                return ctx.getString(R.string.macro_group_cond_desc_time,
                        c.optString("from", "08:00"), c.optString("to", "22:00"));
            }
            if ("charging".equals(kind)) {
                return ctx.getString(R.string.macro_group_cond_desc_charging,
                        ctx.getString(c.optBoolean("value", true)
                                ? R.string.macro_group_cond_charging_now
                                : R.string.macro_group_cond_charging_no));
            }
            if ("battery".equals(kind)) {
                return ctx.getString(R.string.macro_group_cond_desc_battery,
                        ctx.getString("lt".equals(c.optString("cmp", "lt"))
                                ? R.string.macro_group_cond_battery_lt
                                : R.string.macro_group_cond_battery_gt),
                        c.optInt("value", 20));
            }
            if ("wifi".equals(kind)) {
                return ctx.getString(R.string.macro_group_cond_desc_wifi,
                        ctx.getString(c.optBoolean("value", true)
                                ? R.string.macro_group_cond_wifi_on
                                : R.string.macro_group_cond_wifi_off));
            }
            if ("count".equals(kind)) {
                return ctx.getString(R.string.macro_group_cond_desc_count, c.optInt("value", 3));
            }
            if ("image".equals(kind)) {
                return ctx.getString(R.string.macro_group_cond_desc_image, c.optInt("thr", 80));
            }
            if ("text".equals(kind)) {
                String t = c.optString("text", "");
                if (t.isEmpty()) return ctx.getString(R.string.macro_group_cond_text_unset);
                return ctx.getString(R.string.macro_group_cond_desc_text, t);
            }
            String pkg = c.optString("pkg", "");
            String label = pkg;
            if (!pkg.isEmpty()) {
                try {
                    label = String.valueOf(ctx.getPackageManager().getApplicationLabel(
                            ctx.getPackageManager().getApplicationInfo(pkg, 0)));
                } catch (Throwable ignored) {}
            }
            return ctx.getString(R.string.macro_group_cond_desc_fg,
                    label.isEmpty() ? ctx.getString(R.string.macro_group_cond_unset) : label);
        } catch (Throwable t) {
            return ctx.getString(R.string.macro_group_cond_title);
        }
    }

    /** 步骤名（回放气泡 / 运行日志用）：宏：xxx / 动作：xxx / 组合：xxx / 重复执行 ×3 / 判断 · … */
    /** 秒数显示：整数值显整数，带小数显一位小数（0.5 显「0.5」）。 */
    public static String secsNum(double d) {
        if (d == Math.floor(d)) return String.valueOf((long) d);
        return String.format(java.util.Locale.getDefault(), "%.1f", d);
    }

    /** 时长显示：省略零值高单位，如 3661 → 「1小时1分1秒」、61 → 「1分1秒」、0.5 → 「0.5秒」。 */
    public static String fmtDur(double t) {
        long h = (long) (t / 3600);
        long m = (long) ((t % 3600) / 60);
        double s = t - h * 3600 - m * 60;
        StringBuilder sb = new StringBuilder();
        if (h > 0) sb.append(h).append("小时");
        if (m > 0) sb.append(m).append("分");
        if (s > 0 || sb.length() == 0) sb.append(secsNum(s)).append("秒");
        return sb.toString();
    }

    public static String stepLabel(Context ctx, JSONObject st) {
        String type = st.optString("type", "macro");
        try {
            // v195：自定义名字优先（回放气泡/运行日志显示人话名）
            String custom = st.optString("name", "").trim();
            if (!custom.isEmpty()) return custom;
            if ("action".equals(type)) {
                return ctx.getString(R.string.macro_group_step_action,
                        ActionRegistry.name(ctx, st.optString("binding", "")));
            }
            if ("group".equals(type)) {
                JSONObject g = MacroStore.getGroup(ctx, st.optString("group", ""));
                return ctx.getString(R.string.macro_group_step_group,
                        g == null ? ctx.getString(R.string.macro_group_deleted_group) : MacroStore.name(g));
            }
            if ("repeat".equals(type)) {
                int t = st.optInt("times", 3);
                return ctx.getString(R.string.macro_group_repeat_title) + " × " + (t == 0 ? "∞" : t);
            }
            if ("counter".equals(type)) {
                return ctx.getString("reset".equals(st.optString("op", "inc"))
                        ? R.string.macro_group_count_reset : R.string.macro_group_count_inc);
            }
            if ("cond".equals(type)) {
                return cond(ctx, st.optJSONObject("cond"));
            }
            if ("choose".equals(type)) {
                JSONArray sub = st.optJSONArray("steps");
                int active = st.optInt("active", -1);
                if (sub != null && active >= 0 && active < sub.length()) {
                    JSONObject one = sub.optJSONObject(active);
                    if (one != null) {
                        return ctx.getString(R.string.macro_group_choose_title) + " · "
                                + stepLabel(ctx, one);
                    }
                }
                return ctx.getString(R.string.macro_group_choose_title);
            }
            if ("runctl".equals(type) || "jump".equals(type)) {
                String mode = "runctl".equals(type) ? st.optString("mode", "jump") : "jump";
                if ("stop".equals(mode)) return ctx.getString(R.string.macro_group_runctl_title)
                        + " · " + ctx.getString(R.string.macro_group_runctl_stop);
                if ("stoplayer".equals(mode)) return ctx.getString(R.string.macro_group_runctl_title)
                        + " · " + ctx.getString(R.string.macro_group_runctl_stop_layer);
                if ("restart".equals(mode)) return ctx.getString(R.string.macro_group_runctl_title)
                        + " · " + ctx.getString(R.string.macro_group_runctl_restart);
                return ctx.getString(R.string.macro_group_jump_title)
                        + " · 等 " + st.optInt("gap", 300) + "ms";
            }
            if ("notify".equals(type)) {
                String t = st.optString("title", "").trim();
                String b = st.optString("body", "").trim();
                return ctx.getString(R.string.macro_group_notify_title)
                        + " · " + (t.isEmpty() ? "组合名" : t) + " · " + b;
            }
            if ("switch".equals(type)) {
                JSONArray sub = st.optJSONArray("steps");
                return ctx.getString(R.string.macro_group_switch_title)
                        + (st.optBoolean("on", true) ? " · 开" : " · 关")
                        + " · " + (sub == null ? 0 : sub.length()) + " 个子步骤";
            }
            if ("wait".equals(type)) {
                int r = st.optInt("retries", 20);
                return ctx.getString(R.string.macro_group_wait_title) + " · "
                        + cond(ctx, st.optJSONObject("cond"))
                        + " · 轮询" + st.optInt("gap", 500) + "ms · 重试" + (r <= 0 ? "无限" : r + "次");
            }
            if ("countdown".equals(type)) {
                return ctx.getString(R.string.macro_group_countdown_title)
                        + " · " + fmtDur(st.optDouble("secs", 3));
            }
            JSONObject m = MacroStore.get(ctx, st.optString("macro", ""));
            return ctx.getString(R.string.macro_group_step_macro,
                    m == null ? ctx.getString(R.string.macro_group_deleted_macro) : MacroStore.name(m));
        } catch (Throwable t) {
            return type;
        }
    }
}
