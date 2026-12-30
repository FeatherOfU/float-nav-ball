package top.saymzx.floatnavball;

import top.saymzx.floatnavball.view.SoftShadowFrameLayout;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/** #24 操作录制：宏列表（录制 / 回放 / 设置 / 删除 / 导入导出）。 */
public class MacroActivity extends AppCompatActivity {

    private static final int REQ_MACRO_EXPORT = 300;
    private static final int REQ_MACRO_IMPORT = 301;
    private static final int MENU_IMPORT = 1;
    private static final int MENU_EXPORT = 2;

    private LinearLayout listBox;
    private android.widget.TextView tabMacro;
    private android.widget.TextView tabGroup;
    private boolean groupMode = false;
    private boolean gSelecting = false;
    private final java.util.LinkedHashSet<String> gSelected = new java.util.LinkedHashSet<>();
    private String pendingExportJson = null;
    private boolean selecting = false;
    private final java.util.LinkedHashSet<String> selected = new java.util.LinkedHashSet<>();
    private final android.content.BroadcastReceiver macroChanged = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, android.content.Intent i) { refresh(); }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_macro);
        androidx.appcompat.app.ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.setTitle(R.string.macro_title);
            ab.setDisplayHomeAsUpEnabled(true);
        }
        listBox = findViewById(R.id.macroList);
        // v170：顶部标签 宏/组合 + 左下创建 FAB（宏标签=去录制，组合标签=新建组合）
        android.widget.LinearLayout tabsBox = findViewById(R.id.macroTabs);
        // v173：一体分段控件——外框白底+灰描边，选中半边是内嵌深色胶囊
        tabsBox.setBackground(roundBg(0xFFFFFFFF, 16, 0xFFCFD4DA));
        tabsBox.setPadding(dp(3), dp(3), dp(3), dp(3));
        tabMacro = findViewById(R.id.macroTabMacro);
        tabGroup = findViewById(R.id.macroTabGroup);
        tabMacro.setOnClickListener(v -> setMode(false));
        tabGroup.setOnClickListener(v -> setMode(true));
        android.widget.ImageView plus = findViewById(R.id.btnMacroPlus);
        plus.setImageDrawable(androidx.core.content.ContextCompat.getDrawable(this, IconSet.resolve(this, "add")));
        plus.setColorFilter(0xFFFFFFFF);
        plus.setBackground(roundBg(0xFF56606E, 28, 0));
        plus.setOnClickListener(v -> {
            if (groupMode) startActivity(new Intent(this, MacroGroupEditActivity.class));
            else startRecord();
        });
        // v169：备份全部（一键导出/导入全部宏+组合）
        findViewById(R.id.macroBackupAll).setOnClickListener(v -> showBackupSheet());
        findViewById(R.id.macroHelp).setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle(R.string.macro_help_title)
                .setMessage(R.string.macro_help_text)
                .setPositiveButton(R.string.macro_ok, null)
                .show());
        // 导入：右下角圆形按钮（图标包里补的「箭头向下」图标）
        android.widget.ImageView fab = findViewById(R.id.btnMacroImportFab);
        fab.setImageDrawable(androidx.core.content.ContextCompat.getDrawable(this, IconSet.resolve(this, "import")));
        fab.setColorFilter(0xFFFFFFFF);
        fab.setBackground(roundBg(0xFF56606E, 28, 0));
        fab.setOnClickListener(v -> startImport());
    }

    @Override
    protected void onResume() {
        super.onResume();
        try {
            registerReceiver(macroChanged, new android.content.IntentFilter(MacroRecorder.ACTION_CHANGED));
        } catch (Throwable ignored) {}
        refresh();
    }

    @Override
    protected void onPause() {
        try { unregisterReceiver(macroChanged); } catch (Throwable ignored) {}
        super.onPause();
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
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

    private void startRecord() {
        if (MacroRecorder.isRecording()) {
            // 录制已被启动了（比如回到这一页再点）：别静默无反应，提示去哪停
            Toast.makeText(this, R.string.macro_recording_hint, Toast.LENGTH_LONG).show();
            return;
        }
        // 不直接开录：先弹「开始 / 结束录制」控制悬浮窗，用户切到目标 app 后再点「开始录制」
        try {
            android.content.Intent i = new android.content.Intent(this, FloatBallService.class);
            i.setAction(FloatBallService.ACTION_MACRO_CTL);
            startService(i);
            Toast.makeText(this, R.string.macro_ctl_hint, Toast.LENGTH_LONG).show();
            finish();
        } catch (Throwable t) {
            Toast.makeText(this, getString(R.string.macro_record_fail, String.valueOf(t.getMessage())),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void refresh() {
        applyTabs();
        listBox.removeAllViews();
        if (groupMode) { refreshGroups(); return; }
        List<JSONObject> list = MacroStore.list(this);
        if (selecting) {
            java.util.HashSet<String> alive = new java.util.HashSet<>();
            for (JSONObject m : list) alive.add(m.optString("id"));
            selected.retainAll(alive);
            if (selected.isEmpty()) selecting = false;
        }
        if (selecting) listBox.addView(buildSelectBar(list));
        if (list.isEmpty()) {
            listBox.addView(buildEmptyState());
            return;
        }
        for (JSONObject m : list) listBox.addView(buildRow(m));
    }

    // ---------------- 多选：长按卡片进入，可批量导出 / 删除 ----------------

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

        TextView all = barBtn(getString(R.string.macro_select_all), 0xFF56606E);
        all.setOnClickListener(v -> {
            for (JSONObject m : list) selected.add(m.optString("id"));
            refresh();
        });
        bar.addView(all);

        TextView exp = barBtn(getString(R.string.macro_export), 0xFF56606E);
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

    private void exitSelecting() {
        selecting = false;
        selected.clear();
        refresh();
    }

    private List<JSONObject> selectedMacros() {
        List<JSONObject> out = new ArrayList<>();
        for (JSONObject m : MacroStore.list(this)) if (selected.contains(m.optString("id"))) out.add(m);
        return out;
    }

    private void exportSelected() {
        List<JSONObject> sel = selectedMacros();
        if (sel.isEmpty()) {
            Toast.makeText(this, R.string.macro_export_none, Toast.LENGTH_SHORT).show();
            return;
        }
        doExport(sel);
    }

    private void deleteSelected() {
        final List<JSONObject> sel = selectedMacros();
        if (sel.isEmpty()) return;
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.macro_batch_delete_confirm, sel.size()))
                .setPositiveButton(R.string.macro_delete, (d, w) -> {
                    for (JSONObject m : sel) MacroStore.remove(this, m.optString("id"));
                    exitSelecting();
                })
                .setNegativeButton(R.string.macro_cancel, null)
                .show();
    }

    @Override
    public void onBackPressed() {
        if (selecting) { exitSelecting(); return; }
        if (gSelecting) { exitGroupSelecting(); return; }
        super.onBackPressed();
    }

    /** 空状态：还没有宏。 */
    private View buildEmptyState() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(20), dp(34), dp(20), dp(34));
        box.setBackground(roundBg(0xFFFFFFFF, 20, 0xFFE9EBEF));

        TextView circle = new TextView(this);
        circle.setText("◎");
        circle.setTextSize(26f);
        circle.setTextColor(0xFF56606E);
        circle.setGravity(Gravity.CENTER);
        GradientDrawable cb = new GradientDrawable();
        cb.setShape(GradientDrawable.OVAL);
        cb.setColor(0xFFE3E7EC);
        circle.setBackground(cb);
        box.addView(circle, new LinearLayout.LayoutParams(dp(64), dp(64)));

        TextView t = new TextView(this);
        t.setText(R.string.macro_empty_title);
        t.setTextSize(16f);
        t.setTextColor(0xFF1C1E23);
        t.setPadding(0, dp(14), 0, 0);
        box.addView(t);

        TextView d = new TextView(this);
        d.setText(R.string.macro_empty_desc);
        d.setTextSize(13f);
        d.setTextColor(0xFF676D77);
        d.setGravity(Gravity.CENTER);
        d.setPadding(0, dp(6), 0, dp(6));
        box.addView(d);

        Button b = new Button(this);
        b.setText(R.string.macro_record);
        b.setOnClickListener(v -> startRecord());
        box.addView(b, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return shadowWrap(box);
    }

    private View buildRow(final JSONObject m) {
        final String id = m.optString("id");
        final boolean sel = selecting && selected.contains(id);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(14), dp(10), dp(14));
        box.setBackground(roundBg(sel ? 0xFFE3E7EC : 0xFFFFFFFF, 18, sel ? 0xFF56606E : 0xFFE9EBEF));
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
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        top.addView(left, leftLp);

        TextView name = new TextView(this);
        name.setText(MacroStore.name(m));
        name.setTextSize(16f);
        name.setTextColor(0xFF1C1E23);
        left.addView(name);

        int n = 0;
        JSONArray strokes = m.optJSONArray("strokes");
        if (strokes != null) n = strokes.length();
        int repeat = MacroStore.repeat(m);
        String rep = repeat == 0 ? getString(R.string.macro_row_infinite) : (repeat + " 次");
        TextView info = new TextView(this);
        info.setText(getString(R.string.macro_row_info, n, Math.round(m.optLong("dur", 0) / 1000f),
                rep, MacroStore.interval(m)));
        info.setTextSize(12f);
        info.setTextColor(0xFF676D77);
        info.setPadding(0, dp(4), 0, 0);
        left.addView(info);

        // v161：右边四个图标：运行（绿三角，先弹运行确认浮窗）/ 设置 / 导出（箭头向上）/ 删除
        if (selecting) {
            TextView chk = new TextView(this);
            chk.setText(sel ? "✓" : "○");
            chk.setTextSize(18f);
            chk.setTextColor(0xFF56606E);
            chk.setPadding(dp(10), dp(4), dp(10), dp(4));
            top.addView(chk);
        } else {
            top.addView(iconBtn("play", 0xFF43A047, v -> requestRunConfirm(id)));
            top.addView(iconBtn("settings", 0xFF676D77, v -> openSettings(m)));
            top.addView(iconBtn("export", 0xFF676D77, v -> {
                List<JSONObject> one = new ArrayList<>();
                one.add(m);
                doExport(one);
            }));
            top.addView(iconBtn("delete", 0xFFC8473B, v -> confirmDelete(m)));
        }

        box.addView(top);

        // 长按 = 进入多选 / 切换选中；多选模式下点卡片 = 切换选中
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

    /** 卡片右侧的小图标按钮（图标走图标包 → 跟外观设置的图标风格走）。 */
    private android.widget.ImageView iconBtn(String key, int color, View.OnClickListener click) {
        android.widget.ImageView iv = new android.widget.ImageView(this);
        iv.setImageDrawable(androidx.core.content.ContextCompat.getDrawable(this, IconSet.resolve(this, key)));
        iv.setColorFilter(color);
        iv.setPadding(dp(8), dp(8), dp(8), dp(8));
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        iv.setOnClickListener(click);
        return iv;
    }

    private void rename(final JSONObject m) {
        final EditText et = new EditText(this);
        et.setText(MacroStore.name(m));
        new AlertDialog.Builder(this)
                .setTitle(R.string.macro_rename)
                .setView(et)
                .setPositiveButton(R.string.macro_ok, (d, w) -> {
                    try {
                        String nm = et.getText().toString().trim();
                        if (!nm.isEmpty()) {
                            m.put("name", nm);
                            MacroStore.update(this, m);
                            refresh();
                        }
                    } catch (Throwable ignored) {}
                })
                .setNegativeButton(R.string.macro_cancel, null)
                .show();
    }

    /** v169：备份全部入口：弹导出/导入两项。导出=全部宏+全部组合一个 JSON；导入走现有链路（增量追加）。 */
    private void showBackupSheet() {
        final String[] items = {
                getString(R.string.macro_export_all),
                getString(R.string.macro_import_all)
        };
        new AlertDialog.Builder(this).setTitle(R.string.macro_backup_all)
                .setItems(items, (d, w) -> {
                    if (w == 0) exportAll();
                    else startImport();
                })
                .setNegativeButton(R.string.macro_cancel, null)
                .show();
    }

    private void exportAll() {
        List<JSONObject> macros = MacroStore.list(this);
        List<JSONObject> groups = MacroStore.listGroups(this);
        if (macros.isEmpty() && groups.isEmpty()) {
            Toast.makeText(this, R.string.macro_none, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            pendingExportJson = MacroTransfer.buildExport(this, macros, groups);
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/json");
            i.putExtra(Intent.EXTRA_TITLE, "navball_macros_all_" +
                    new SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(new Date()) + ".json");
            startActivityForResult(i, REQ_MACRO_EXPORT);
        } catch (Throwable t) {
            Toast.makeText(this, getString(R.string.macro_export_fail, String.valueOf(t.getMessage())),
                    Toast.LENGTH_LONG).show();
        }
    }

    /** v161：运行不直接跑，经 Service 弹运行确认浮窗（可拖动，点绿三角才开始回放）。 */
    private void requestRunConfirm(String macroId) {
        try {
            Intent i = new Intent(this, FloatBallService.class);
            i.setAction(FloatBallService.ACTION_MACRO_RUN_CONFIRM);
            i.putExtra(FloatBallService.EXTRA_MACRO_ID, macroId);
            startService(i);
        } catch (Throwable ignored) {}
    }

    private void confirmDelete(final JSONObject m) {
        final String id = m.optString("id");
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.macro_confirm_delete, MacroStore.name(m)))
                .setPositiveButton(R.string.macro_delete, (d, w) -> {
                    MacroStore.remove(this, id);
                    refresh();
                })
                .setNegativeButton(R.string.macro_cancel, null)
                .show();
    }

    private void openSettings(final JSONObject m) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);

        final EditText nameEt = new EditText(this);
        nameEt.setHint(R.string.macro_title);
        nameEt.setText(MacroStore.name(m));
        box.addView(nameEt);

        final EditText repeatEt = new EditText(this);
        repeatEt.setInputType(InputType.TYPE_CLASS_NUMBER);
        repeatEt.setHint(R.string.macro_play_count);
        repeatEt.setText(String.valueOf(MacroStore.repeat(m)));
        box.addView(repeatEt);

        final EditText intervalEt = new EditText(this);
        intervalEt.setInputType(InputType.TYPE_CLASS_NUMBER);
        intervalEt.setHint(R.string.macro_interval_ms);
        intervalEt.setText(String.valueOf(MacroStore.interval(m)));
        box.addView(intervalEt);

        new AlertDialog.Builder(this)
                .setTitle(R.string.macro_settings)
                .setView(box)
                .setPositiveButton(R.string.macro_ok, (d, w) -> {
                    try {
                        String nm = nameEt.getText().toString().trim();
                        if (!nm.isEmpty()) m.put("name", nm);
                        m.put("repeat", Math.max(0, Integer.parseInt(repeatEt.getText().toString().trim())));
                        m.put("interval", Math.max(0, Long.parseLong(intervalEt.getText().toString().trim())));
                        MacroStore.update(this, m);
                        refresh();
                    } catch (Throwable ignored) {}
                })
                .setNegativeButton(R.string.macro_cancel, null)
                .show();
    }

    // ---------------- 宏的导入 / 导出（JSON 文件，走系统文件选择器） ----------------

    private void showExportPicker() {
        final List<JSONObject> list = MacroStore.list(this);
        if (list.isEmpty()) {
            Toast.makeText(this, R.string.macro_none, Toast.LENGTH_SHORT).show();
            return;
        }
        final boolean[] checked = new boolean[list.size()];
        final String[] names = new String[list.size()];
        for (int i = 0; i < list.size(); i++) names[i] = MacroStore.name(list.get(i));
        new AlertDialog.Builder(this)
                .setTitle(R.string.macro_export_title)
                .setMultiChoiceItems(names, checked, (d, w, isChecked) -> checked[w] = isChecked)
                .setPositiveButton(R.string.macro_export_ok, (d, w) -> {
                    List<JSONObject> sel = new ArrayList<>();
                    for (int i = 0; i < list.size(); i++) if (checked[i]) sel.add(list.get(i));
                    if (sel.isEmpty()) {
                        Toast.makeText(this, R.string.macro_export_none, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    doExport(sel);
                })
                .setNegativeButton(R.string.macro_cancel, null)
                .show();
    }

    private void doExport(List<JSONObject> sel) {
        try {
            pendingExportJson = MacroTransfer.buildExport(this, sel, null);
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/json");
            i.putExtra(Intent.EXTRA_TITLE, "navball_macros_" +
                    new SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(new Date()) + ".json");
            startActivityForResult(i, REQ_MACRO_EXPORT);
        } catch (Throwable t) {
            Toast.makeText(this, getString(R.string.macro_export_fail, String.valueOf(t.getMessage())),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void startImport() {
        try {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("*/*");
            i.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(Intent.createChooser(i, getString(R.string.macro_import_pick)),
                    REQ_MACRO_IMPORT);
        } catch (Throwable t) {
            Toast.makeText(this, getString(R.string.macro_import_fail, String.valueOf(t.getMessage())),
                    Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQ_MACRO_EXPORT) {
            try {
                OutputStream out = getContentResolver().openOutputStream(uri);
                out.write(pendingExportJson.getBytes("UTF-8"));
                out.flush();
                out.close();
                Toast.makeText(this, R.string.macro_export_done, Toast.LENGTH_SHORT).show();
            } catch (Throwable t) {
                Toast.makeText(this, getString(R.string.macro_export_fail, String.valueOf(t.getMessage())),
                        Toast.LENGTH_LONG).show();
            }
            pendingExportJson = null;
        } else if (requestCode == REQ_MACRO_IMPORT) {
            try {
                InputStream in = getContentResolver().openInputStream(uri);
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                in.close();
                String text = new String(bos.toByteArray(), "UTF-8");
                JSONArray[] parsed = MacroTransfer.parse(text);
                JSONArray arr = parsed[0], grps = parsed[1];
                if (arr.length() == 0 && grps.length() == 0) {
                    Toast.makeText(this, R.string.macro_import_empty, Toast.LENGTH_SHORT).show();
                    return;
                }
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    if (sb.length() > 0) sb.append("、");
                    sb.append(MacroStore.name(o));
                }
                for (int i = 0; i < grps.length(); i++) {
                    JSONObject o = grps.optJSONObject(i);
                    if (o == null) continue;
                    if (sb.length() > 0) sb.append("、");
                    sb.append("组合 ").append(MacroStore.name(o));
                }
                final JSONArray arrToImport = arr;
                final JSONArray grpsToImport = grps;
                new AlertDialog.Builder(this)
                        .setTitle(getString(R.string.macro_import_confirm2, arr.length(), grps.length()))
                        .setMessage(sb.toString())
                        .setPositiveButton(R.string.macro_ok, (d, w) -> doImport(arrToImport, grpsToImport))
                        .setNegativeButton(R.string.macro_cancel, null)
                        .show();
            } catch (Throwable t) {
                Toast.makeText(this, getString(R.string.macro_import_fail, String.valueOf(t.getMessage())),
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private void doImport(JSONArray arr, JSONArray grps) {
        try {
            int[] r = MacroTransfer.importInto(this, arr, grps);
            refresh();
            Toast.makeText(this, getString(R.string.macro_import_done2, r[0], r[1]), Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, getString(R.string.macro_import_fail, String.valueOf(t.getMessage())),
                    Toast.LENGTH_LONG).show();
        }
    }

    // ---------------- v170 组合标签：列表逻辑从旧组合页搬来 ----------------

    private void setMode(boolean group) {
        if (groupMode == group) return;
        groupMode = group;
        gSelecting = false;
        gSelected.clear();
        refresh();
    }

    private void applyTabs() {
        if (tabMacro == null) return;
        styleTab(tabMacro, !groupMode);
        styleTab(tabGroup, groupMode);
    }

    private void styleTab(android.widget.TextView t, boolean active) {
        t.setTextColor(active ? 0xFFFFFFFF : 0xFF676D77);
        t.setTextSize(15f);
        t.setGravity(Gravity.CENTER);
        // v173：选中半边内嵌深色胶囊，未选中透明（外框由容器出，一体感）
        t.setBackground(roundBg(active ? 0xFF56606E : 0x00000000, 13, 0));
    }

    private void exitGroupSelecting() {
        gSelecting = false;
        gSelected.clear();
        refresh();
    }

    private void refreshGroups() {
        List<JSONObject> list = MacroStore.listGroups(this);
        if (gSelecting) {
            java.util.HashSet<String> alive = new java.util.HashSet<>();
            for (JSONObject g : list) alive.add(g.optString("id"));
            gSelected.retainAll(alive);
            if (gSelected.isEmpty()) gSelecting = false;
        }
        if (gSelecting) listBox.addView(gBuildSelectBar(list));
        if (list.isEmpty()) {
            listBox.addView(gBuildEmptyState());
            return;
        }
        for (JSONObject g : list) listBox.addView(gBuildRow(g));
    }

    private View gBuildSelectBar(final List<JSONObject> list) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(4), 0, dp(0), dp(10));

        TextView cnt = new TextView(this);
        cnt.setText(getString(R.string.macro_selected_count, gSelected.size()));
        cnt.setTextSize(14f);
        cnt.setTextColor(0xFF1C1E23);
        bar.addView(cnt, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView all = barBtn(getString(R.string.macro_select_all), 0xFF56606E);
        all.setOnClickListener(v -> {
            for (JSONObject g : list) gSelected.add(g.optString("id"));
            refresh();
        });
        bar.addView(all);

        TextView exp = barBtn(getString(R.string.macro_export), 0xFF56606E);
        exp.setOnClickListener(v -> gExportSelected());
        bar.addView(exp);

        TextView del = barBtn(getString(R.string.macro_delete), 0xFFC8473B);
        del.setOnClickListener(v -> gDeleteSelected());
        bar.addView(del);

        TextView cancel = barBtn(getString(R.string.macro_cancel), 0xFF676D77);
        cancel.setOnClickListener(v -> exitGroupSelecting());
        bar.addView(cancel);
        return bar;
    }

    private void gExportSelected() {
        List<JSONObject> sel = new ArrayList<>();
        for (JSONObject g : MacroStore.listGroups(this)) {
            if (gSelected.contains(g.optString("id"))) sel.add(g);
        }
        if (sel.isEmpty()) {
            Toast.makeText(this, R.string.macro_export_none, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            pendingExportJson = MacroTransfer.buildExport(this, new ArrayList<>(), sel);
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/json");
            i.putExtra(Intent.EXTRA_TITLE, "navball_macros_" +
                    new SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(new Date()) + ".json");
            startActivityForResult(i, REQ_MACRO_EXPORT);
        } catch (Throwable t) {
            Toast.makeText(this, getString(R.string.macro_export_fail, String.valueOf(t.getMessage())),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void gDeleteSelected() {
        final List<JSONObject> sel = new ArrayList<>();
        for (JSONObject g : MacroStore.listGroups(this)) {
            if (gSelected.contains(g.optString("id"))) sel.add(g);
        }
        if (sel.isEmpty()) return;
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.macro_group_batch_delete_confirm, sel.size()))
                .setPositiveButton(R.string.macro_delete, (d, w) -> {
                    for (JSONObject g : sel) MacroStore.removeGroup(this, g.optString("id"));
                    exitGroupSelecting();
                })
                .setNegativeButton(R.string.macro_cancel, null)
                .show();
    }

    private View gBuildEmptyState() {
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

    private View gBuildRow(final JSONObject g) {
        final String id = g.optString("id");
        final boolean sel = gSelecting && gSelected.contains(id);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(14), dp(10), dp(14));
        box.setBackground(roundBg(sel ? 0xFFE3E7EC : 0xFFFFFFFF, 18, sel ? 0xFF56606E : 0xFFE9EBEF));
        SoftShadowFrameLayout wrap = shadowWrap(box);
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

        if (gSelecting) {
            TextView chk = new TextView(this);
            chk.setText(sel ? "✓" : "○");
            chk.setTextSize(18f);
            chk.setTextColor(0xFF56606E);
            chk.setPadding(dp(10), dp(4), dp(10), dp(4));
            top.addView(chk);
        } else {
            top.addView(iconBtn("play", 0xFF43A047, v -> requestRunConfirm("g:" + id)));
            top.addView(iconBtn("edit", 0xFF676D77, v -> {
                Intent i = new Intent(this, MacroGroupEditActivity.class);
                i.putExtra("groupId", id);
                startActivity(i);
            }));
            top.addView(iconBtn("export", 0xFF676D77, v -> gDoExportOne(g)));
            top.addView(iconBtn("delete", 0xFFC8473B, v -> new AlertDialog.Builder(this)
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
            if (!gSelecting) { gSelecting = true; gSelected.clear(); }
            if (!gSelected.remove(id)) gSelected.add(id);
            refresh();
            return true;
        });
        box.setOnClickListener(v -> {
            if (gSelecting) {
                if (!gSelected.remove(id)) gSelected.add(id);
                refresh();
            }
        });
        return wrap;
    }

    private void gDoExportOne(JSONObject g) {
        List<JSONObject> one = new ArrayList<>();
        one.add(g);
        try {
            pendingExportJson = MacroTransfer.buildExport(this, new ArrayList<>(), one);
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/json");
            i.putExtra(Intent.EXTRA_TITLE, "navball_macros_" +
                    new SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(new Date()) + ".json");
            startActivityForResult(i, REQ_MACRO_EXPORT);
        } catch (Throwable t) {
            Toast.makeText(this, getString(R.string.macro_export_fail, String.valueOf(t.getMessage())),
                    Toast.LENGTH_LONG).show();
        }
    }
}
