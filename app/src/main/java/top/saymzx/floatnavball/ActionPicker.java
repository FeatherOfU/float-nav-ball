package top.saymzx.floatnavball;

import android.app.Activity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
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
        final List<Row> rows = new ArrayList<>();
        final String currentActionId = ActionRegistry.actionIdOf(currentBinding);

        rows.add(new Row(null, ctx.getString(R.string.act_group_system), false));
        for (ActionRegistry.Action a : ActionRegistry.all()) {
            if (!a.system) continue;
            String label = ctx.getString(a.nameRes)
                    + (a.available() ? "" : "（" + ctx.getString(R.string.act_requires_api, a.minApi) + "）");
            rows.add(new Row(a.id, label, a.available()));
        }
        rows.add(new Row(null, ctx.getString(R.string.act_group_app), false));
        for (ActionRegistry.Action a : ActionRegistry.all()) {
            if (a.system) continue;
            if (excludeOpenMenu && ActionRegistry.A_OPEN_MENU.equals(a.id)) continue;
            rows.add(new Row(a.id, ctx.getString(a.nameRes), true));
        }
        rows.add(new Row(ActionRegistry.A_NONE, ctx.getString(R.string.act_none), true));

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
                .setTitle(ctx.getString(R.string.action_picker_title))
                .setView(box)
                .setNegativeButton(R.string.cancel, null));
        list.setOnItemClickListener((parent, view, which, id) -> {
                    Row r = rows.get(which);
                    if (r.id == null || !r.enabled) return;
                    dialog.dismiss();
                    if (ActionRegistry.A_LAUNCH_APP.equals(r.id)) {
                        pickLaunchApp(ctx, currentBinding, callback);
                    } else if (ActionRegistry.A_VOLUME.equals(r.id)) {
                        pickVolume(ctx, currentBinding, callback);
                    } else {
                        callback.onPicked(r.id);
                    }
        });
        dialog.show();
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

    private static void pickLaunchApp(final Activity ctx, String currentBinding, final OnPicked callback) {
        List<AppListCache.Entry> apps = FloatBallService.loadLaunchableApps(ctx);
        if (apps.isEmpty()) {
            Toast.makeText(ctx, R.string.panel_no_apps, Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[apps.size()];
        for (int i = 0; i < apps.size(); i++) labels[i] = apps.get(i).label;
        String curParam = ActionRegistry.paramOf(currentBinding);
        int checked = -1;
        for (int i = 0; i < apps.size(); i++) if (apps.get(i).pkg.equals(curParam)) checked = i;
        // 固定高度可滚动，避免应用多时撑满屏幕、底部看不全
        ListView list = new ListView(ctx);
        list.setAdapter(new android.widget.ArrayAdapter<String>(
                ctx, android.R.layout.simple_list_item_single_choice, labels));
        list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        if (checked >= 0) list.setItemChecked(checked, true);
        list.setDividerHeight(0);
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dialogListHeight(ctx)));
        final AlertDialog dialog = rounded(new AlertDialog.Builder(ctx)
                .setTitle(R.string.act_launch_app)
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
        );
        list.setOnItemClickListener((parent, view, w, id) -> {
            callback.onPicked(ActionRegistry.makeBinding(ActionRegistry.A_LAUNCH_APP, apps.get(w).pkg));
            dialog.dismiss();
        });
        dialog.show();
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
