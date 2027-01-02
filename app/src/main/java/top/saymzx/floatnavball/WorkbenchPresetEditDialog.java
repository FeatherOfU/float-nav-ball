package top.saymzx.floatnavball;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 工作台预设编辑弹窗（v139 起，v142 重做）：
 * 行列表 RecyclerView——长按行上下拖动排序（列表顺序 = 槽位顺序），
 * 行尾 swap/delete 图标更换或移除该槽，列表下方圆形 + 按钮追加应用（上限 4）；
 * 确认回调新包名列表。弹窗统一圆角窗（roundWindow）。
 * 另附共用命名弹窗 showNameDialog、预设选择弹窗 showPresetPicker、统一打开链路 openWbPreset。
 */
public final class WorkbenchPresetEditDialog {

    private WorkbenchPresetEditDialog() {}

    public static void show(Context ctxIn, String presetName, List<String> pkgsIn,
                            Consumer<List<String>> onOk) {
        final Context ctx = VisualContext.wrap(ctxIn);
        final List<String> work = new ArrayList<>(pkgsIn);

        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dpOf(ctx, 16);
        box.setPadding(pad, pad, pad, 0);

        TextView hint = new TextView(ctx);
        hint.setText(R.string.wb_preset_edit_hint);
        hint.setAlpha(0.7f);
        hint.setTextSize(13f);
        box.addView(hint, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final RowAdapter adapter = new RowAdapter(ctx, work);
        RecyclerView rv = new RecyclerView(ctx);
        rv.setLayoutManager(new LinearLayoutManager(ctx));
        rv.setAdapter(adapter);
        box.addView(rv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 圆形添加按钮（主人裁：宽条按钮改圆钮）
        FrameLayout fab = new FrameLayout(ctx);
        GradientDrawable cg = new GradientDrawable();
        cg.setShape(GradientDrawable.OVAL);
        cg.setColor(0xFFE8EAED);
        fab.setBackground(cg);
        int fs = dpOf(ctx, 44);
        ImageView addIc = new ImageView(ctx);
        int isz = dpOf(ctx, 22);
        addIc.setLayoutParams(new FrameLayout.LayoutParams(isz, isz, Gravity.CENTER));
        addIc.setImageResource(IconSet.resolve(ctx, "add"));
        addIc.setColorFilter(0xFF5F6368);
        fab.addView(addIc);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(fs, fs);
        flp.gravity = Gravity.CENTER_HORIZONTAL;
        flp.topMargin = dpOf(ctx, 12);
        flp.bottomMargin = dpOf(ctx, 8);
        box.addView(fab, flp);

        final List<AppListCache.Entry> apps = FloatBallService.loadLaunchableApps(ctx);
        final Runnable[] refreshHolder = new Runnable[1];
        refreshHolder[0] = () -> fab.setVisibility(work.size() >= 4 ? View.GONE : View.VISIBLE);
        refreshHolder[0].run();
        adapter.refreshFab = refreshHolder[0];

        fab.setOnClickListener(v -> {
            int cap = 4 - work.size();
            WorkbenchPickDialog.show(ctx, ctx.getString(R.string.wb_pick_title), apps,
                    java.util.Collections.emptyList(), cap,
                    ctx.getString(R.string.wb_cap_full, cap),
                    pkgs -> {
                        for (String p : pkgs) {
                            if (work.size() < 4 && !work.contains(p)) work.add(p);
                        }
                        adapter.notifyDataSetChanged();
                        refreshHolder[0].run();
                    });
        });

        // 长按行上下拖动排序
        ItemTouchHelper touch = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) {
            @Override
            public boolean onMove(RecyclerView parent, RecyclerView.ViewHolder v1,
                                  RecyclerView.ViewHolder v2) {
                int from = v1.getAdapterPosition();
                int to = v2.getAdapterPosition();
                if (from < 0 || to < 0) return false;
                java.util.Collections.swap(work, from, to);
                // 必须 notify：RecyclerView 才知道顺序变了，其他行视图才会让位滑动
                // （v143 漏了这步 = 拖拽视图独飞、行不让位叠在一起，主人实机抓）
                adapter.notifyItemMoved(from, to);
                return true;
            }

            @Override public void onSwiped(RecyclerView.ViewHolder v, int dir) { }
        });
        touch.attachToRecyclerView(rv);
        // 直接拖：按下移动超过 touch slop 即起拖，不必等长按（主人裁：拖不动 bug 顺手感修正）
        final int slop = android.view.ViewConfiguration.get(ctx).getScaledTouchSlop();
        rv.addOnItemTouchListener(new RecyclerView.SimpleOnItemTouchListener() {
            float sx, sy;
            int downPos = -1;
            boolean dragging;

            @Override
            public boolean onInterceptTouchEvent(RecyclerView rv2, android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        sx = e.getX();
                        sy = e.getY();
                        android.view.View child = rv2.findChildViewUnder(e.getX(), e.getY());
                        downPos = child == null ? -1 : rv2.getChildAdapterPosition(child);
                        dragging = false;
                        break;
                    case android.view.MotionEvent.ACTION_MOVE:
                        if (!dragging && downPos >= 0
                                && Math.hypot(e.getX() - sx, e.getY() - sy) > slop) {
                            RecyclerView.ViewHolder h = rv2.findViewHolderForAdapterPosition(downPos);
                            if (h != null) {
                                touch.startDrag(h);
                                dragging = true;
                            }
                            downPos = -1;
                        }
                        break;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        downPos = -1;
                        dragging = false;
                        break;
                    default:
                        break;
                }
                return false; // 不拦截子 view 点击，只观察
            }
        });

        AlertDialog dlg = new CenteredDialogs.Builder(ctx)
                .setTitle(ctx.getString(R.string.wb_preset_edit_title, presetName))
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.wb_confirm, null)
                .create();
        roundWindow(dlg);
        tryOverlay(dlg);
        dlg.show();
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (work.isEmpty()) {
                Toast.makeText(ctx, R.string.wb_pick_none, Toast.LENGTH_SHORT).show();
                return;
            }
            dlg.dismiss();
            onOk.accept(new ArrayList<>(work));
        });
    }

    /** 行 = 拖拽柄提示 + 应用图标 + 名字 + 更换(swap) + 移除(delete) 图标。 */
    private static final class RowAdapter extends RecyclerView.Adapter<RowAdapter.Holder> {
        final Context ctx;
        final List<String> work;
        Runnable refreshFab = () -> {};

        RowAdapter(Context ctxIn, List<String> workIn) {
            ctx = ctxIn;
            work = workIn;
        }

        static final class Holder extends RecyclerView.ViewHolder {
            final ImageView icon;
            final TextView name;
            final ImageView replace;
            final ImageView remove;
            Holder(View v) {
                super(v);
                icon = v.findViewById(android.R.id.icon);
                name = v.findViewById(android.R.id.title);
                replace = (ImageView) v.findViewById(android.R.id.button1);
                remove = (ImageView) v.findViewById(android.R.id.button2);
            }
        }

        @Override public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dpOf(ctx, 46));
            row.setPadding(0, dpOf(ctx, 8), 0, dpOf(ctx, 8));
            // 行宽撑满列表宽：name 的 weight 才有空间拉，swap/delete 才靠最右（主人裁美观修正）
            row.setLayoutParams(new RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT));

            ImageView handle = new ImageView(ctx);
            int hs = dpOf(ctx, 20);
            handle.setLayoutParams(new LinearLayout.LayoutParams(hs, hs));
            LinearLayout.LayoutParams hlp = (LinearLayout.LayoutParams) handle.getLayoutParams();
            hlp.setMargins(0, 0, dpOf(ctx, 10), 0);
            handle.setImageResource(IconSet.resolve(ctx, "drag"));
            handle.setColorFilter(0xFFBDC1C6);
            row.addView(handle);

            ImageView iv = new ImageView(ctx);
            int isz = dpOf(ctx, 28);
            iv.setLayoutParams(new LinearLayout.LayoutParams(isz, isz));
            iv.setId(android.R.id.icon);
            row.addView(iv);

            TextView tv = new TextView(ctx);
            tv.setId(android.R.id.title);
            tv.setTextSize(14f);
            tv.setSingleLine(true);
            tv.setPadding(dpOf(ctx, 10), 0, dpOf(ctx, 4), 0);
            row.addView(tv, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            ImageView rp = mkIcon(ctx, "swap", 0xFF5F6368, android.R.id.button1);
            row.addView(rp);
            ImageView rm = mkIcon(ctx, "delete", 0xFF5F6368, android.R.id.button2);
            LinearLayout.LayoutParams rlp = (LinearLayout.LayoutParams) rm.getLayoutParams();
            rlp.setMargins(dpOf(ctx, 14), 0, 0, 0);
            row.addView(rm);
            return new Holder(row);
        }

        private static ImageView mkIcon(Context ctx, String key, int tint, int id) {
            ImageView iv = new ImageView(ctx);
            int s = dpOf(ctx, 22);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
            lp.setMargins(dpOf(ctx, 14), 0, 0, 0);
            iv.setLayoutParams(lp);
            iv.setId(id);
            iv.setImageResource(IconSet.resolve(ctx, key));
            iv.setColorFilter(tint);
            return iv;
        }

        @Override public void onBindViewHolder(Holder h, int position) {
            final int pos = position;
            String pkg = work.get(pos);
            try {
                h.icon.setImageDrawable(ctx.getPackageManager().getApplicationIcon(pkg));
            } catch (Throwable t) {
                h.icon.setImageResource(R.drawable.ic_launcher);
            }
            String label = pkg;
            try {
                android.content.pm.PackageInfo pi =
                        ctx.getPackageManager().getPackageInfo(pkg, 0);
                if (pi.applicationInfo != null) {
                    label = ctx.getPackageManager()
                            .getApplicationLabel(pi.applicationInfo).toString();
                }
            } catch (Throwable ignored) {
            }
            h.name.setText(label);
            h.replace.setOnClickListener(v ->
                    WorkbenchPickDialog.show(ctx, ctx.getString(R.string.wb_preset_replace_title),
                            FloatBallService.loadLaunchableApps(ctx),
                            java.util.Collections.emptyList(), 1,
                            ctx.getString(R.string.wb_cap_full, 1),
                            pkgs -> {
                                if (!pkgs.isEmpty() && pos < work.size()) {
                                    work.set(pos, pkgs.get(0));
                                    notifyItemChanged(pos);
                                }
                            }));
            h.remove.setOnClickListener(v -> {
                if (pos < work.size()) {
                    work.remove(pos);
                    notifyItemRemoved(pos);
                    notifyItemRangeChanged(pos, work.size() - pos);
                    refreshFab.run();
                }
            });
        }

        @Override public int getItemCount() {
            return work.size();
        }
    }

    /** 预设选择弹窗：行 = 图标行 + 名字，点行选中即关并回调；动作库等入口复用。 */
    public static void showPresetPicker(Context ctxIn, Consumer<Prefs.WbPreset> onPick) {
        final Context ctx = VisualContext.wrap(ctxIn);
        final List<Prefs.WbPreset> presets = Prefs.getWorkbenchPresets(ctxIn);
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dpOf(ctx, 8);
        box.setPadding(pad, pad, pad, pad);
        final AlertDialog[] dlgHolder = new AlertDialog[1];
        for (final Prefs.WbPreset p : presets) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(pad, dpOf(ctx, 10), pad, dpOf(ctx, 10));
            TextView name = new TextView(ctx);
            name.setText(p.name);
            name.setTextSize(15f);
            name.setSingleLine(true);
            name.setPadding(dpOf(ctx, 4), 0, dpOf(ctx, 10), 0);
            row.addView(name, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            LinearLayout icons = new LinearLayout(ctx);
            icons.setOrientation(LinearLayout.HORIZONTAL);
            icons.setGravity(Gravity.CENTER_VERTICAL);
            for (String pkg : p.pkgs) {
                ImageView iv = new ImageView(ctx);
                int s = dpOf(ctx, 26);
                iv.setLayoutParams(new LinearLayout.LayoutParams(s, s));
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) iv.getLayoutParams();
                lp.setMargins(dpOf(ctx, 3), 0, 0, 0);
                try {
                    iv.setImageDrawable(ctx.getPackageManager().getApplicationIcon(pkg));
                } catch (Throwable t) {
                    iv.setImageResource(R.drawable.ic_launcher);
                    iv.setAlpha(0.35f);
                }
                icons.addView(iv);
            }
            row.addView(icons);
            row.setOnClickListener(v -> {
                if (dlgHolder[0] != null) dlgHolder[0].dismiss();
                onPick.accept(p);
            });
            box.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        AlertDialog dlg = new CenteredDialogs.Builder(ctx)
                .setTitle(R.string.wb_pick_preset_title)
                .setView(box)
                .create();
        roundWindow(dlg);
        tryOverlay(dlg);
        dlg.show();
        dlgHolder[0] = dlg;
    }

    /** 统一打开链路：Shizuku 检查 + 卸载应用跳过 + 带组合进工作台。 */
    public static void openWbPreset(Context ctxIn, List<String> pkgs) {
        Context ctx = VisualContext.wrap(ctxIn);
        if (!ShizukuShell.available()) {
            Toast.makeText(ctx, R.string.workbench_need_shizuku, Toast.LENGTH_LONG).show();
            return; // v150：Shizuku 不可用不开工作台（主人裁），提示保留
        }
        List<String> live = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (String pkg : pkgs) {
            try {
                if (ctx.getPackageManager().getLaunchIntentForPackage(pkg) != null) live.add(pkg);
                else missing.add(pkg);
            } catch (Throwable t) {
                missing.add(pkg);
            }
        }
        if (!missing.isEmpty()) {
            Toast.makeText(ctx,
                    ctx.getString(R.string.wb_preset_missing, labelOf(ctx, missing.get(0))),
                    Toast.LENGTH_SHORT).show();
        }
        if (live.isEmpty()) return;
        try {
            Intent i = new Intent(ctx, VDisplaySpikeActivity.class);
            i.putExtra(VDisplaySpikeActivity.EXTRA_PKGS, live.toArray(new String[0]));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(ctx, R.string.launch_fail, Toast.LENGTH_SHORT).show();
        }
    }

    /** 共用命名弹窗：预填 defaultName，确定回调非空 trim 后的名字。 */
    public static void showNameDialog(Context ctxIn, String title, String defaultName,
                                      Consumer<String> onOk) {
        final Context ctx = VisualContext.wrap(ctxIn);
        EditText et = new EditText(ctx);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setText(defaultName);
        et.setSelection(defaultName.length());
        et.setSingleLine(true);
        et.setHint(R.string.wb_preset_name_hint);
        int pad = dpOf(ctx, 20);
        et.setPadding(pad, dpOf(ctx, 8), pad, dpOf(ctx, 8));
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(et, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog dlg = new CenteredDialogs.Builder(ctx)
                .setTitle(title)
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.wb_confirm, null)
                .create();
        roundWindow(dlg);
        tryOverlay(dlg);
        dlg.show();
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String s = et.getText().toString().trim();
            if (s.isEmpty()) {
                Toast.makeText(ctx, R.string.wb_preset_name_hint, Toast.LENGTH_SHORT).show();
                return;
            }
            dlg.dismiss();
            onOk.accept(s);
        });
    }

    /** 弹窗圆角窗（跟设置页卡片 18dp 圆角同档）；WorkbenchPickDialog 等共用。 */
    public static void roundWindow(android.app.Dialog dlg) {
        try {
            android.view.Window w = dlg.getWindow();
            if (w != null) {
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(0xFFFFFFFF);
                bg.setCornerRadius(dpOf(dlg.getContext(), 18));
                w.setBackgroundDrawable(bg);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void tryOverlay(AlertDialog dlg) {
        try {
            android.view.Window w = dlg.getWindow();
            if (w != null) {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    w.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
                } else {
                    w.setType(WindowManager.LayoutParams.TYPE_PHONE);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static String labelOf(Context ctx, String pkg) {
        try {
            android.content.pm.PackageInfo pi = ctx.getPackageManager().getPackageInfo(pkg, 0);
            return pi.applicationInfo != null
                    ? ctx.getPackageManager().getApplicationLabel(pi.applicationInfo).toString()
                    : pkg;
        } catch (Throwable t) {
            return pkg;
        }
    }

    private static int dpOf(Context ctx, int dp) {
        return Math.round(dp * ctx.getResources().getDisplayMetrics().density);
    }
}
