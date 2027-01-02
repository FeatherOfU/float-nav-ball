package top.saymzx.floatnavball;

import top.saymzx.floatnavball.view.SoftShadowFrameLayout;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;

/** #24 组合：组合列表（新建 / 编辑 / 删除，长按多选）。样式同操作录制页。 */
public class MacroGroupActivity extends AppCompatActivity {

    private static final int REQ_GROUP_EXPORT = 310;
    private static final int REQ_GROUP_IMPORT = 311;

    private LinearLayout listBox;
    private boolean selecting = false;
    private final LinkedHashSet<String> selected = new LinkedHashSet<>();
    private String pendingExportJson = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_macro_group);
        androidx.appcompat.app.ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.setTitle(R.string.macro_group_title);
            ab.setDisplayHomeAsUpEnabled(true);
        }
        listBox = findViewById(R.id.groupList);
        findViewById(R.id.btnGroupNew).setOnClickListener(v ->
                startActivity(new Intent(this, MacroGroupEditActivity.class)));
        android.widget.ImageView fab = findViewById(R.id.btnGroupImportFab);
        fab.setImageDrawable(androidx.core.content.ContextCompat.getDrawable(this, IconSet.resolve(this, "import")));
        fab.setColorFilter(0xFFFFFFFF);
        fab.setBackground(roundBg(Night.selFill(this), 28, 0));
        fab.setOnClickListener(v -> startImport());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }

    @Override
    public void onBackPressed() {
        if (selecting) { exitSelecting(); return; }
        super.onBackPressed();
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private GradientDrawable roundBg(int color, float radiusDp, int strokeColor) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(1) * radiusDp);
        if (strokeColor != 0) bg.setStroke(Math.max(1, dp(1)), strokeColor);
        return bg;
    }

    /** 给卡片套均匀淡阴影容器：padding 10dp 给光晕留空间，负 margin 抵消保持原宽原间距。 */
    private top.saymzx.floatnavball.view.SoftShadowFrameLayout shadowWrap(View v) {
        top.saymzx.floatnavball.view.SoftShadowFrameLayout w =
                new top.saymzx.floatnavball.view.SoftShadowFrameLayout(this);
        w.setPadding(dp(10), dp(10), dp(10), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(-dp(10), -dp(10), -dp(10), -dp(10));
        w.setLayoutParams(lp);
        w.addView(v, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT));
        return w;
    }

    private void exitSelecting() {
        selecting = false;
        selected.clear();
        refresh();
    }

    private void refresh() {
        listBox.removeAllViews();
        List<JSONObject> list = MacroStore.listGroups(this);
        if (selecting) {
            HashSet<String> alive = new HashSet<>();
            for (JSONObject g : list) alive.add(g.optString("id"));
            selected.retainAll(alive);
            if (selected.isEmpty()) selecting = false;
        }
        if (selecting) listBox.addView(buildSelectBar(list));
        if (list.isEmpty()) {
            listBox.addView(buildEmptyState());
            return;
        }
        for (JSONObject g : list) listBox.addView(buildRow(g));
    }

    private TextView barBtn(String text, int color) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(14f);
        tv.setTextColor(color);
        tv.setPadding(dp(10), dp(8), dp(10), dp(8));
        return tv;
    }

    private View buildSelectBar(final List<JSONObject> list) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(4), 0, dp(0), dp(10));

        TextView cnt = new TextView(this);
        cnt.setText(getString(R.string.macro_selected_count, selected.size()));
        cnt.setTextSize(14f);
        cnt.setTextColor(0xFF1C1E23);
        bar.addView(cnt, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView all = barBtn(getString(R.string.macro_select_all), Night.slateText(this));
        all.setOnClickListener(v -> {
            for (JSONObject g : list) selected.add(g.optString("id"));
            refresh();
        });
        bar.addView(all);

        TextView exp = barBtn(getString(R.string.macro_export), Night.slateText(this));
        exp.setOnClickListener(v -> exportSelected());
        bar.addView(exp);

        TextView del = barBtn(getString(R.string.macro_delete), 0xFFC8473B);
        del.setOnClickListener(v -> deleteSelected());
        bar.addView(del);

        TextView cancel = barBtn(getString(R.string.macro_cancel), 0xFF676D77);
        cancel.setOnClickListener(v -> exitSelecting());
        bar.addView(cancel);
        return bar;
    }

    private void deleteSelected() {
        final List<JSONObject> sel = new ArrayList<>();
        for (JSONObject g : MacroStore.listGroups(this)) {
            if (selected.contains(g.optString("id"))) sel.add(g);
        }
        if (sel.isEmpty()) return;
        new CenteredDialogs.Builder(this)
                .setTitle(getString(R.string.macro_group_batch_delete_confirm, sel.size()))
                .setPositiveButton(R.string.macro_delete, (d, w) -> {
                    for (JSONObject g : sel) MacroStore.removeGroup(this, g.optString("id"));
                    exitSelecting();
                })
                .setNegativeButton(R.string.macro_cancel, null)
                .show();
    }

    private View buildEmptyState() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(20), dp(30), dp(20), dp(30));
        box.setBackground(roundBg(0xFFFFFFFF, 20, 0xFFE9EBEF));

        TextView t = new TextView(this);
        t.setText(R.string.macro_group_none);
        t.setTextSize(15f);
        t.setTextColor(0xFF676D77);
        box.addView(t);
        return shadowWrap(box);
    }

    private View buildRow(final JSONObject g) {
        final String id = g.optString("id");
        final boolean sel = selecting && selected.contains(id);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(14), dp(10), dp(14));
        box.setBackground(roundBg(sel ? Night.sel(this) : Night.card(this), 18,
                sel ? Night.slateText(this) : Night.line(this)));
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        SoftShadowFrameLayout wrap = shadowWrap(box);
        // 间距保持原 12dp：padB+mB+mT+padT = 10+2-10+10 = 12；首行对齐：marginT -10
        ((LinearLayout.LayoutParams) wrap.getLayoutParams())
                .setMargins(-dp(10), -dp(10), -dp(10), dp(2));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        top.addView(left, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView name = new TextView(this);
        name.setText(MacroStore.name(g));
        name.setTextSize(16f);
        name.setTextColor(0xFF1C1E23);
        left.addView(name);

        JSONArray steps = g.optJSONArray("steps");
        int n = steps == null ? 0 : steps.length();
        int repeat = MacroStore.repeat(g);
        String rep = repeat == 0 ? getString(R.string.macro_row_infinite) : (repeat + " 次");
        TextView info = new TextView(this);
        info.setText(getString(R.string.macro_group_info, n, rep, MacroStore.interval(g)));
        info.setTextSize(12f);
        info.setTextColor(0xFF676D77);
        info.setPadding(0, dp(4), 0, 0);
        left.addView(info);

        if (selecting) {
            TextView chk = new TextView(this);
            chk.setText(sel ? "✓" : "○");
            chk.setTextSize(18f);
            chk.setTextColor(Night.slateText(this));
            chk.setPadding(dp(10), dp(4), dp(10), dp(4));
            top.addView(chk);
        } else {
            // v162：组合卡片也加绿色运行图标，先弹运行确认浮窗
            top.addView(iconBtn("play", 0xFF43A047, v -> requestRunConfirm(id)));
            top.addView(iconBtn("edit", 0xFF676D77, v -> {
                Intent i = new Intent(this, MacroGroupEditActivity.class);
                i.putExtra("groupId", id);
                startActivity(i);
            }));
            top.addView(iconBtn("export", 0xFF676D77, v -> {
                List<JSONObject> one = new ArrayList<>();
                one.add(g);
                doExport(one);
            }));
            top.addView(iconBtn("delete", 0xFFC8473B, v -> new CenteredDialogs.Builder(this)
                    .setTitle(getString(R.string.macro_confirm_delete, MacroStore.name(g)))
                    .setPositiveButton(R.string.macro_delete, (dd, ww) -> {
                        MacroStore.removeGroup(this, id);
                        refresh();
                    })
                    .setNegativeButton(R.string.macro_cancel, null)
                    .show()));
        }

        box.addView(top);

        box.setOnLongClickListener(v -> {
            if (!selecting) { selecting = true; selected.clear(); }
            if (!selected.remove(id)) selected.add(id);
            refresh();
            return true;
        });
        box.setOnClickListener(v -> {
            if (selecting) {
                if (!selected.remove(id)) selected.add(id);
                refresh();
            }
        });
        return wrap;
    }

    private android.widget.ImageView iconBtn(String key, int color, View.OnClickListener click) {
        android.widget.ImageView iv = new android.widget.ImageView(this);
        iv.setImageDrawable(androidx.core.content.ContextCompat.getDrawable(this, IconSet.resolve(this, key)));
        iv.setColorFilter(color);
        iv.setPadding(dp(8), dp(8), dp(8), dp(8));
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        iv.setOnClickListener(click);
        return iv;
    }

    /** v162：组合运行不直接跑，经 Service 弹运行确认浮窗（g: 参数）。 */
    private void requestRunConfirm(String groupId) {
        try {
            Intent i = new Intent(this, FloatBallService.class);
            i.setAction(FloatBallService.ACTION_MACRO_RUN_CONFIRM);
            i.putExtra(FloatBallService.EXTRA_MACRO_ID, "g:" + groupId);
            startService(i);
        } catch (Throwable ignored) {}
    }

    // ---------------- 组合导出（连带引用的宏）/ 导入 ----------------

    private void exportSelected() {
        List<JSONObject> sel = new ArrayList<>();
        for (JSONObject g : MacroStore.listGroups(this)) {
            if (selected.contains(g.optString("id"))) sel.add(g);
        }
        if (sel.isEmpty()) return;
        doExport(sel);
    }

    private void doExport(List<JSONObject> sel) {
        try {
            pendingExportJson = MacroTransfer.buildExport(this, new ArrayList<>(), sel);
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/json");
            i.putExtra(Intent.EXTRA_TITLE, "navball_groups_" +
                    new java.text.SimpleDateFormat("yyyyMMdd_HHmm", java.util.Locale.getDefault())
                            .format(new java.util.Date()) + ".json");
            startActivityForResult(i, REQ_GROUP_EXPORT);
        } catch (Throwable t) {
            Toast.makeText(this, getString(R.string.macro_group_export_fail, String.valueOf(t.getMessage())),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void startImport() {
        try {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("*/*");
            i.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(Intent.createChooser(i, getString(R.string.macro_import_pick)),
                    REQ_GROUP_IMPORT);
        } catch (Throwable t) {
            Toast.makeText(this, getString(R.string.macro_import_fail, String.valueOf(t.getMessage())),
                    Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        android.net.Uri uri = data.getData();
        if (requestCode == REQ_GROUP_EXPORT) {
            try {
                java.io.OutputStream out = getContentResolver().openOutputStream(uri);
                out.write(pendingExportJson.getBytes("UTF-8"));
                out.flush();
                out.close();
                Toast.makeText(this, R.string.macro_group_export_done, Toast.LENGTH_SHORT).show();
            } catch (Throwable t) {
                Toast.makeText(this, getString(R.string.macro_group_export_fail, String.valueOf(t.getMessage())),
                        Toast.LENGTH_LONG).show();
            }
            pendingExportJson = null;
        } else if (requestCode == REQ_GROUP_IMPORT) {
            try {
                java.io.InputStream in = getContentResolver().openInputStream(uri);
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                in.close();
                JSONArray[] parsed = MacroTransfer.parse(new String(bos.toByteArray(), "UTF-8"));
                final JSONArray arr = parsed[0], grps = parsed[1];
                if (arr.length() == 0 && grps.length() == 0) {
                    Toast.makeText(this, R.string.macro_import_empty, Toast.LENGTH_SHORT).show();
                    return;
                }
                new CenteredDialogs.Builder(this)
                        .setTitle(getString(R.string.macro_import_confirm2, arr.length(), grps.length()))
                        .setPositiveButton(R.string.macro_ok, (d, w) -> {
                            int[] r = MacroTransfer.importInto(this, arr, grps);
                            refresh();
                            Toast.makeText(this, getString(R.string.macro_import_done2, r[0], r[1]),
                                    Toast.LENGTH_SHORT).show();
                        })
                        .setNegativeButton(R.string.macro_cancel, null)
                        .show();
            } catch (Throwable t) {
                Toast.makeText(this, getString(R.string.macro_import_fail, String.valueOf(t.getMessage())),
                        Toast.LENGTH_LONG).show();
            }
        }
    }
}
