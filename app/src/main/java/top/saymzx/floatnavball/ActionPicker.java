package top.saymzx.floatnavball;

import android.app.Activity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import java.util.ArrayList;
import java.util.List;

/** 共用的动作选择器：分组显示，带参数的动作二次选择参数，回调最终绑定串。 */
public final class ActionPicker {

    public interface OnPicked {
        void onPicked(String binding);
    }

    private static final class Row {
        final String id; final String label; final boolean enabled;
        Row(String id, String label, boolean enabled) {
            this.id = id; this.label = label; this.enabled = enabled;
        }
    }

    private ActionPicker() {}

    public static void show(final Activity ctx, String currentBinding, final OnPicked callback) {
        show(ctx, currentBinding, callback, false);
    }

    /** excludeOpenMenu：菜单项的选择器里排除「打开球菜单」，避免点了又弹菜单的递归。 */
    public static void show(final Activity ctx, String currentBinding, final OnPicked callback,
                            final boolean excludeOpenMenu) {
        show(ctx, currentBinding, callback, excludeOpenMenu, new String[0]);
    }

    /** excludeIds：额外排除的动作 ID（如组合步骤里排除「回放操作 / 录制操作」，避免与正在进行的回放冲突）。 */
    public static void show(final Activity ctx, String currentBinding, final OnPicked callback,
                            final boolean excludeOpenMenu, final String[] excludeIds) {
        show(ctx, currentBinding, callback, excludeOpenMenu, excludeIds, R.string.action_picker_title);
    }

    public static void show(final Activity ctx, String currentBinding, final OnPicked callback,
                            final boolean excludeOpenMenu, final String[] excludeIds,
                            final int titleRes) {
        final List<Row> rows = new ArrayList<>();
        final String currentActionId = ActionRegistry.actionIdOf(currentBinding);

        List<ActionRegistry.Action> available = ActionRegistry.availableActions(ctx);
        rows.add(new Row(null, ctx.getString(R.string.act_group_system), false));
        for (ActionRegistry.Action a : available) {
            if (!a.system) continue;
            if (excluded(a.id, excludeIds)) continue;
            String label = ctx.getString(a.nameRes)
                    + (a.available() ? "" : "（" + ctx.getString(R.string.act_requires_api, a.minApi) + "）");
            rows.add(new Row(a.id, label, a.available()));
        }
        rows.add(new Row(null, ctx.getString(R.string.act_group_app), false));
        for (ActionRegistry.Action a : available) {
            if (a.system) continue;
            if (excludeOpenMenu && ActionRegistry.A_OPEN_MENU.equals(a.id)) continue;
            if (excluded(a.id, excludeIds)) continue;
            rows.add(new Row(a.id, ctx.getString(a.nameRes), true));
        }
        if (!excluded(ActionRegistry.A_NONE, excludeIds)) {
            rows.add(new Row(ActionRegistry.A_NONE, ctx.getString(R.string.act_none), true));
        }

        ArrayAdapter<Row> adapter = new ArrayAdapter<Row>(ctx, android.R.layout.simple_list_item_1, rows) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView tv = (TextView) super.getView(position, convertView, parent);
                Row r = rows.get(position);
                boolean cur = r.id != null && r.id.equals(currentActionId) && r.enabled;
                tv.setText(cur ? r.label + "  ✓" : r.label);
                tv.setTextSize(15f);
                int pad = (int) (18 * ctx.getResources().getDisplayMetrics().density);
                tv.setPadding(pad, (int) (5 * ctx.getResources().getDisplayMetrics().density),
                        pad, (int) (5 * ctx.getResources().getDisplayMetrics().density));
                if (r.id == null) {
                    tv.setTextSize(13f);
                    tv.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.text_secondary));
                } else {
                    tv.setTextColor(androidx.core.content.ContextCompat.getColor(ctx,
                            r.enabled ? R.color.text_primary : R.color.text_secondary));
                    tv.setAlpha(r.enabled ? 1f : 0.4f);
                }
                return tv;
            }
            @Override public boolean areAllItemsEnabled() { return false; }
            @Override public boolean isEnabled(int position) {
                Row r = rows.get(position);
                return r.id != null && r.enabled;
            }
        };

        // 自定义固定高度列表：用 setAdapter 会让 ListView 按内容全高测量，项多时撑满屏幕、
        // 底部项显示不全且无法滚动。放进固定高度容器后列表在框内滚动，弹窗高度可控。
        ListView list = new ListView(ctx);
        list.setAdapter(adapter);
        list.setDividerHeight(0);
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dialogListHeight(ctx)));
        // 用 setView + 列表点击监听代替 setAdapter 的回调
        final AlertDialog dialog = rounded(new AlertDialog.Builder(ctx)
                .setTitle(ctx.getString(titleRes))
                .setView(box)
                .setNegativeButton(R.string.cancel, null));
        list.setOnItemClickListener((parent, view, which, id) -> {
                    Row r = rows.get(which);
                    if (r.id == null || !r.enabled) return;
                    dialog.dismiss();
                    if (ActionRegistry.A_LAUNCH_APP.equals(r.id)) {
                        pickLaunchApp(ctx, currentBinding, callback, ActionRegistry.A_LAUNCH_APP);
                    } else if (ActionRegistry.A_FLOAT_APP.equals(r.id)) {
                        pickLaunchApp(ctx, currentBinding, callback, ActionRegistry.A_FLOAT_APP);
                    } else if (ActionRegistry.A_SPLIT_APP.equals(r.id)) {
                        pickLaunchApp(ctx, currentBinding, callback, ActionRegistry.A_SPLIT_APP);
                    } else if (ActionRegistry.A_VOLUME.equals(r.id)) {
                        pickVolume(ctx, currentBinding, callback);
                    } else if (ActionRegistry.A_MACRO.equals(r.id)) {
                        pickMacroMode(ctx, callback);
                    } else {
                        callback.onPicked(r.id);
                    }
        });
        dialog.show();
    }

    private static boolean excluded(String id, String[] excludeIds) {
        if (excludeIds == null) return false;
        for (String x : excludeIds) if (x != null && x.equals(id)) return true;
        return false;
    }

    /** 弹窗列表高度：屏幕高度的 55%，上限 420dp，下限 240dp。 */
    private static int dialogListHeight(Activity ctx) {
        android.graphics.Point size = new android.graphics.Point();
        ctx.getWindowManager().getDefaultDisplay().getSize(size);
        float density = ctx.getResources().getDisplayMetrics().density;
        return (int) Math.max(240 * density,
                Math.min(420 * density, size.y * 0.55));
    }

    /** 统一圆角：替换 AlertDialog 默认方角背景，与主页卡片风格一致。 */
    private static AlertDialog rounded(AlertDialog.Builder builder) {
        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(d -> {
            android.view.Window w = dialog.getWindow();
            if (w != null) w.setBackgroundDrawableResource(R.drawable.dialog_round_bg);
        });
        return dialog;
    }

    /** #24：选「回放操作」→ 先选 单独运行（一条宏）还是 组合运行（一个组）。 */
    private static void pickMacroMode(final Activity ctx, final OnPicked callback) {
        final String[] opts = {ctx.getString(R.string.macro_run_single), ctx.getString(R.string.macro_run_group)};
        new AlertDialog.Builder(ctx)
                .setTitle(R.string.act_macro)
                .setItems(opts, (d, w) -> {
                    if (w == 0) pickMacro(ctx, callback);
                    else pickGroup(ctx, callback);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private static void pickGroup(final Activity ctx, final OnPicked callback) {
        final List<org.json.JSONObject> groups = MacroStore.listGroups(ctx);
        if (groups.isEmpty()) {
            Toast.makeText(ctx, R.string.macro_group_none, Toast.LENGTH_LONG).show();
            return;
        }
        final String[] labels = new String[groups.size()];
        for (int i = 0; i < groups.size(); i++) labels[i] = MacroStore.name(groups.get(i));
        new AlertDialog.Builder(ctx)
                .setTitle(R.string.macro_run_group)
                .setItems(labels, (d, w) -> callback.onPicked(ActionRegistry.makeBinding(
                        ActionRegistry.A_MACRO, "g:" + groups.get(w).optString("id"))))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** #24 操作录制：选一条宏来绑。 */
    private static void pickMacro(final Activity ctx, final OnPicked callback) {
        final List<org.json.JSONObject> macros = MacroStore.list(ctx);
        if (macros.isEmpty()) {
            Toast.makeText(ctx, R.string.macro_none, Toast.LENGTH_SHORT).show();
            return;
        }
        final String[] labels = new String[macros.size()];
        for (int i = 0; i < macros.size(); i++) labels[i] = MacroStore.name(macros.get(i));
        new AlertDialog.Builder(ctx)
                .setTitle(R.string.act_macro)
                .setItems(labels, (d, w) -> callback.onPicked(ActionRegistry.makeBinding(
                        ActionRegistry.A_MACRO, macros.get(w).optString("id"))))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private static void pickLaunchApp(final Activity ctx, String currentBinding, final OnPicked callback,
                                      final String actionId) {
        List<AppListCache.Entry> apps = FloatBallService.loadLaunchableApps(ctx);
        if (apps.isEmpty()) {
            Toast.makeText(ctx, R.string.panel_no_apps, Toast.LENGTH_SHORT).show();
            return;
        }
        String curParam = ActionRegistry.paramOf(currentBinding);
        ActionRegistry.Action action = ActionRegistry.find(actionId);

        // 搜索框（圆角浅灰底 + 搜索图标）
        int pad = (int) (16 * ctx.getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, 0);
        android.widget.EditText search = new android.widget.EditText(ctx);
        search.setHint(R.string.panel_add_app_search);
        search.setSingleLine(true);
        search.setBackgroundResource(R.drawable.search_box_bg);
        search.setPadding((int) (40 * ctx.getResources().getDisplayMetrics().density), pad, pad, pad);
        search.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0);
        search.setCompoundDrawablePadding((int) (10 * ctx.getResources().getDisplayMetrics().density));
        box.addView(search, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final List<AppListCache.Entry> shown = new ArrayList<>(apps);
        final AppSingleAdapter adapter = new AppSingleAdapter(ctx, shown, curParam);
        ListView list = new ListView(ctx);
        list.setAdapter(adapter);
        list.setDividerHeight(0);
        box.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dialogListHeight(ctx)));

        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                String q = s.toString().trim().toLowerCase();
                shown.clear();
                for (AppListCache.Entry e : apps) {
                    if (q.isEmpty() || e.label.toLowerCase().contains(q)
                            || e.pkg.toLowerCase().contains(q)) shown.add(e);
                }
                adapter.notifyDataSetChanged();
            }
            public void afterTextChanged(android.text.Editable s) {}
        });

        final AlertDialog dialog = rounded(new AlertDialog.Builder(ctx)
                .setTitle(action != null ? action.nameRes : R.string.act_launch_app)
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
        );
        list.setOnItemClickListener((parent, view, w, id) -> {
            callback.onPicked(ActionRegistry.makeBinding(actionId, shown.get(w).pkg));
            dialog.dismiss();
        });
        dialog.show();
    }

    /** 启动应用弹窗的应用行：真实图标 + 名字 + 单选圈。 */
    private static class AppSingleAdapter extends android.widget.ArrayAdapter<AppListCache.Entry> {
        private final android.content.Context ctx;
        private final List<AppListCache.Entry> items;
        private final String checkedPkg;
        AppSingleAdapter(android.content.Context ctx, List<AppListCache.Entry> items, String checkedPkg) {
            super(ctx, 0, items);
            this.ctx = ctx;
            this.items = items;
            this.checkedPkg = checkedPkg;
        }
        @Override public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView;
            if (v == null) v = LayoutInflater.from(ctx).inflate(R.layout.item_app_single, parent, false);
            AppListCache.Entry e = items.get(position);
            ImageView icon = v.findViewById(R.id.appIcon);
            TextView label = v.findViewById(R.id.appLabel);
            android.widget.RadioButton radio = v.findViewById(R.id.appRadio);
            try {
                icon.setImageDrawable(ctx.getPackageManager().getApplicationIcon(e.pkg));
            } catch (Throwable t) {
                icon.setImageResource(R.drawable.ic_launcher);
            }
            label.setText(e.label);
            radio.setVisibility(View.GONE); // 点击即选中，不显示单选圈，保持整洁
            return v;
        }
    }

    private static void pickVolume(final Activity ctx, String currentBinding, final OnPicked callback) {
        final int[] streams = {
                android.media.AudioManager.STREAM_MUSIC,
                android.media.AudioManager.STREAM_RING,
                android.media.AudioManager.STREAM_ALARM,
                android.media.AudioManager.STREAM_NOTIFICATION
        };
        String[] labels = {
                ctx.getString(R.string.vol_music), ctx.getString(R.string.vol_ring),
                ctx.getString(R.string.vol_alarm), ctx.getString(R.string.vol_notification)
        };
        String curParam = ActionRegistry.paramOf(currentBinding);
        int checked = 0;
        for (int i = 0; i < streams.length; i++) {
            if (String.valueOf(streams[i]).equals(curParam)) { checked = i; break; }
        }
        rounded(new AlertDialog.Builder(ctx)
                .setTitle(R.string.act_volume)
                .setSingleChoiceItems(labels, checked, (d, w) -> {
                    callback.onPicked(ActionRegistry.makeBinding(ActionRegistry.A_VOLUME,
                            String.valueOf(streams[w])));
                    d.dismiss();
                })
                .setNegativeButton(R.string.cancel, null)
                ).show();
    }
}
