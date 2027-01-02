package top.saymzx.floatnavball;

import android.app.AlertDialog;
import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Consumer;

/**
 * 分屏工作台多选选应用弹窗（v93，主人 2026-12-29 拍板）：
 * 跟面板单选弹窗同构（搜索框 + 列表 + 悬浮窗类型，服务/Activity 都能弹）；
 * 行复用 item_panel_app_multi（CheckBox）；选择顺序 = 槽位顺序；
 * cap 满时未选行置灰（alpha 0.4）＋点击 toast 提示；prechecked = 预勾选并计入 cap
 * （长按入口长按应用计入总数）；确定回调包名列表。
 */
public final class WorkbenchPickDialog {

    public static void show(Context ctxIn, String title, List<AppListCache.Entry> candidates,
                            List<String> prechecked, int cap, String fullHint,
                            Consumer<List<String>> onOk) {
        final Context ctx = VisualContext.wrap(ctxIn); // v99：服务 context 弹窗时 ColorOS 浮动工具栏 getDisplay 崩（见 VisualContext）
        final List<AppListCache.Entry> list0 = candidates == null ? new ArrayList<>() : candidates;
        if (list0.isEmpty()) {
            Toast.makeText(ctx, R.string.panel_no_apps, Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dpOf(ctx, 16);
        box.setPadding(pad, pad, pad, 0);

        EditText search = new EditText(ctx);
        search.setHint(R.string.panel_add_app_search);
        search.setSingleLine(true);
        search.setBackgroundResource(R.drawable.search_box_bg);
        search.setPadding(dpOf(ctx, 40), dpOf(ctx, 12), dpOf(ctx, 12), dpOf(ctx, 12));
        search.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0);
        box.addView(search, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final TextView count = new TextView(ctx);
        count.setPadding(pad, dpOf(ctx, 8), pad, 0);
        count.setText(ctx.getString(R.string.wb_pick_count, 0, cap));
        box.addView(count, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final LinkedHashSet<String> sel = new LinkedHashSet<>();
        if (prechecked != null) {
            for (String p : prechecked) {
                if (p != null && !p.isEmpty()) sel.add(p);
            }
        }
        final List<AppListCache.Entry> shown = new ArrayList<>(list0);
        final ArrayAdapter<AppListCache.Entry> adapter =
                new ArrayAdapter<AppListCache.Entry>(ctx, 0, shown) {
                    @Override public View getView(int position, View convertView, ViewGroup parent) {
                        View v = convertView;
                        if (v == null) v = LayoutInflater.from(getContext())
                                .inflate(R.layout.item_panel_app_multi, parent, false);
                        AppListCache.Entry e = shown.get(position);
                        ImageView icon = v.findViewById(R.id.appIcon);
                        TextView label = v.findViewById(R.id.appLabel);
                        CheckBox check = v.findViewById(R.id.appCheck);
                        try {
                            icon.setImageDrawable(ctx.getPackageManager().getApplicationIcon(e.pkg));
                        } catch (Throwable t) {
                            icon.setImageResource(R.drawable.ic_launcher);
                        }
                        label.setText(e.label);
                        boolean on = sel.contains(e.pkg);
                        check.setChecked(on);
                        // 置灰：cap 满且本行未选 → 不可选观感
                        v.setAlpha((!on && sel.size() >= cap) ? 0.4f : 1f);
                        return v;
                    }
                };
        ListView listView = new ListView(ctx);
        listView.setAdapter(adapter);
        listView.setDividerHeight(0);
        box.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dpOf(ctx, 280)));

        final Runnable refresh = () -> {
            count.setText(ctx.getString(R.string.wb_pick_count, sel.size(), cap));
            adapter.notifyDataSetChanged();
        };
        listView.setOnItemClickListener((parent, view, which, id) -> {
            String pkg = shown.get(which).pkg;
            if (sel.contains(pkg)) {
                sel.remove(pkg);
            } else if (sel.size() >= cap) {
                Toast.makeText(ctx, fullHint, Toast.LENGTH_SHORT).show();
                return;
            } else {
                sel.add(pkg);
            }
            refresh.run();
        });
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {
                String q = s.toString().trim().toLowerCase();
                shown.clear();
                for (AppListCache.Entry e : list0) {
                    if (q.isEmpty() || e.label.toLowerCase().contains(q)
                            || e.pkg.toLowerCase().contains(q)) shown.add(e);
                }
                adapter.notifyDataSetChanged();
            }
        });

        AlertDialog picker = new CenteredDialogs.Builder(ctx)
                .setTitle(title)
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.wb_confirm, null)
                .create();
        WorkbenchPresetEditDialog.roundWindow(picker); // v145：弹窗家族统一圆角（主人裁）
        try {
            android.view.Window w = picker.getWindow();
            if (w != null) {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    w.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
                } else {
                    w.setType(WindowManager.LayoutParams.TYPE_PHONE);
                }
            }
        } catch (Throwable ignored) { }
        picker.show();
        picker.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (sel.isEmpty()) {
                Toast.makeText(ctx, R.string.wb_pick_none, Toast.LENGTH_SHORT).show();
                return;
            }
            picker.dismiss();
            onOk.accept(new ArrayList<>(sel));
        });
    }

    private static int dpOf(Context ctx, int dp) {
        return Math.round(dp * ctx.getResources().getDisplayMetrics().density);
    }
}
