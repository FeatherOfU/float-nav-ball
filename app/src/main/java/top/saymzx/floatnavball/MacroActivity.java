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

    private LinearLayout pageMacro, pageGroup, pagerRow;
    private PagerScrollView pagerHost;
    private android.view.View tabPill;
    private float pagerW;
    // v204：scrollX 停靠位——宏页停内边距处，组合页停 页宽+2×内边距 处；
    // 页内左右 16dp 内边距让两页并排时卡片之间留出和单页两侧一样的呼吸感
    private float pagerScroll0, pagerScroll1;
    private android.animation.ValueAnimator pagerAnim;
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

        // v170：顶部标签 宏/组合 + 左下创建 FAB（宏标签=去录制，组合标签=新建组合）
        // v204：macroTabs 改 FrameLayout（内嵌滑动胶囊），类型跟着改
        android.widget.FrameLayout tabsBox = findViewById(R.id.macroTabs);
        // v173：一体分段控件——外框白底+灰描边，选中半边是内嵌深色胶囊
        tabsBox.setBackground(roundBg(Night.card(this), 16, Night.edge(this)));
        tabsBox.setPadding(dp(3), dp(3), dp(3), dp(3));
        tabMacro = findViewById(R.id.macroTabMacro);
        tabGroup = findViewById(R.id.macroTabGroup);
        tabMacro.setOnClickListener(v -> switchTo(false));
        tabGroup.setOnClickListener(v -> switchTo(true));
        // v204：页面跟手滑 + 胶囊高亮跟手连续滑
        pagerHost = findViewById(R.id.pagerHost);
        pagerRow = findViewById(R.id.pagerRow);
        pageMacro = findViewById(R.id.macroList);
        pageGroup = findViewById(R.id.macroListGroup);
        tabPill = findViewById(R.id.tabPill);
        tabPill.setBackground(roundBg(Night.selFill(this), 13, 0));
        // v204 修：post 会赶在首布局前跑、宽 0 直接放弃；改全局布局监听，拿到宽度才设页宽并摘监听
        pagerHost.getViewTreeObserver().addOnGlobalLayoutListener(
                new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override public void onGlobalLayout() {
                        if (pagerHost.getWidth() > 0) {
                            pagerHost.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                            layoutPager();
                        }
                    }
                });
        // v211：水平跟手切页检测在 PagerScrollView；垂直滚动两页各自独立
        pagerHost.swipeListener = (dx, up) -> onPagerSwipe(dx, up);
        // v204 P3：左深色圆＋主按钮（强调添加），右两白圆次按钮
        android.widget.ImageView plus = findViewById(R.id.btnMacroPlus);
        plus.setImageDrawable(androidx.core.content.ContextCompat.getDrawable(this, IconSet.resolve(this, "add")));
        plus.setColorFilter(0xFFFFFFFF);
        plus.setBackground(circleBg(Night.selFill(this), 64));
        plus.setOnClickListener(v -> {
            if (groupMode) startActivity(new Intent(this, MacroGroupEditActivity.class));
            else startRecord();
        });
        // v169：备份全部（一键导出/导入全部宏+组合）
        findViewById(R.id.macroBackupAll).setOnClickListener(v -> showBackupSheet());
        findViewById(R.id.macroHelp).setOnClickListener(v -> new CenteredDialogs.Builder(this)
                .setTitle(R.string.macro_help_title)
                .setMessage(R.string.macro_help_text)
                .setPositiveButton(R.string.macro_ok, null)
                .show());
        // 导入：右下角圆形按钮（图标包里补的「箭头向下」图标）；v204 改浅色次按钮
        android.widget.ImageView fab = findViewById(R.id.btnMacroImportFab);
        fab.setImageDrawable(androidx.core.content.ContextCompat.getDrawable(this, IconSet.resolve(this, "import")));
        fab.setColorFilter(Night.sub(this));
        fab.setBackground(circleBg(Night.card(this), 52)); // 纯圆无描边
        fab.setOnClickListener(v -> startImport());
        // v201：去录制和导入中间加操作收藏夹入口；v204 改浅色次按钮
        android.widget.ImageView favFab = findViewById(R.id.btnMacroFav);
        favFab.setImageDrawable(androidx.core.content.ContextCompat.getDrawable(this, IconSet.resolve(this, "fav")));
        favFab.setColorFilter(Night.sub(this));
        favFab.setBackground(circleBg(Night.card(this), 52)); // 纯圆无描边
        favFab.setOnClickListener(v -> startActivity(new Intent(this, MacroFavoritesActivity.class)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        try {
            // Android 14+ 运行时注册必须带 exported 标志，否则 SecurityException；老系统走兜底
            registerReceiver(macroChanged, new android.content.IntentFilter(MacroRecorder.ACTION_CHANGED),
                    android.content.Context.RECEIVER_NOT_EXPORTED);
        } catch (Throwable t) {
            try {
                registerReceiver(macroChanged, new android.content.IntentFilter(MacroRecorder.ACTION_CHANGED));
            } catch (Throwable ignored) {}
        }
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

    /** 纯圆背景：半径取真密度×直径一半。roundBg 的 dp(1) 会整数截断密度
     *  （3.5→3），圆角一律偏小，正圆在它下面会变成圆角矩形，故独立实现。 */
    private GradientDrawable circleBg(int color, float sizeDp) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(getResources().getDisplayMetrics().density * sizeDp / 2f);
        return bg;
    }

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
        buildMacroPage();
        buildGroupPage();
    }

    private void buildMacroPage() {
        List<JSONObject> list = MacroStore.list(this);
        if (selecting) {
            java.util.HashSet<String> alive = new java.util.HashSet<>();
            for (JSONObject m : list) alive.add(m.optString("id"));
            selected.retainAll(alive);
            if (selected.isEmpty()) selecting = false;
        }
        pageMacro.removeAllViews();
        if (selecting) pageMacro.addView(buildSelectBar(list));
        if (list.isEmpty()) {
            pageMacro.addView(buildEmptyState());
            return;
        }
        for (JSONObject m : list) pageMacro.addView(buildRow(m));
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
        cnt.setTextColor(Night.ink(this));
        bar.addView(cnt, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView all = barBtn(getString(R.string.macro_select_all), Night.slateText(this));
        all.setOnClickListener(v -> {
            for (JSONObject m : list) selected.add(m.optString("id"));
            refresh();
        });
        bar.addView(all);

        // v243：收藏换成复制（同组合页；加收藏去收藏夹页里加）
        TextView dup = barBtn(getString(R.string.macro_group_duplicate), Night.slateText(this));
        dup.setOnClickListener(v -> mDuplicateSelected());
        bar.addView(dup);

        TextView exp = barBtn(getString(R.string.macro_export), Night.slateText(this));
        exp.setOnClickListener(v -> exportSelected());
        bar.addView(exp);

        TextView del = barBtn(getString(R.string.macro_delete), 0xFFC8473B);
        del.setOnClickListener(v -> deleteSelected());
        bar.addView(del);

        TextView cancel = barBtn(getString(R.string.macro_cancel), Night.sub(this));
        cancel.setOnClickListener(v -> exitSelecting());
        bar.addView(cancel);
        return bar;
    }

    private void exitSelecting() {
        selecting = false;
        selected.clear();
        refresh();
    }

    /** v243：复制选中宏——新 id + 名字加（复制）+ 深拷贝，改副本不动原件。 */
    private void mDuplicateSelected() {
        final List<JSONObject> sel = selectedMacros();
        if (sel.isEmpty()) {
            Toast.makeText(this, R.string.macro_export_none, Toast.LENGTH_SHORT).show();
            return;
        }
        int n = 0;
        for (JSONObject m : sel) {
            try {
                JSONObject c = new JSONObject(m.toString()); // 深拷贝
                c.put("id", "m" + System.currentTimeMillis() + "_" + (n++));
                c.put("name", MacroStore.name(m) + "（复制）");
                MacroStore.add(this, c);
            } catch (Throwable ignored) {}
        }
        Toast.makeText(this, getString(R.string.macro_duplicated, n), Toast.LENGTH_SHORT).show();
        exitSelecting();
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
        new CenteredDialogs.Builder(this)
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
        box.setBackground(roundBg(Night.card(this), 20, Night.line(this)));

        TextView circle = new TextView(this);
        circle.setText("◎");
        circle.setTextSize(26f);
        circle.setTextColor(Night.slateText(this));
        circle.setGravity(Gravity.CENTER);
        GradientDrawable cb = new GradientDrawable();
        cb.setShape(GradientDrawable.OVAL);
        cb.setColor(Night.sel(this));
        circle.setBackground(cb);
        box.addView(circle, new LinearLayout.LayoutParams(dp(64), dp(64)));

        TextView t = new TextView(this);
        t.setText(R.string.macro_empty_title);
        t.setTextSize(16f);
        t.setTextColor(Night.ink(this));
        t.setPadding(0, dp(14), 0, 0);
        box.addView(t);

        TextView d = new TextView(this);
        d.setText(R.string.macro_empty_desc);
        d.setTextSize(13f);
        d.setTextColor(Night.sub(this));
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
        box.setBackground(roundBg(sel ? Night.sel(this) : Night.card(this), 18, sel ? Night.slateText(this) : Night.line(this)));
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
        name.setTextColor(Night.ink(this));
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
        info.setTextColor(Night.sub(this));
        info.setPadding(0, dp(4), 0, 0);
        left.addView(info);

        // v161：右边四个图标：运行（绿三角，先弹运行确认浮窗）/ 设置 / 导出（箭头向上）/ 删除
        if (selecting) {
            TextView chk = new TextView(this);
            chk.setText(sel ? "✓" : "○");
            chk.setTextSize(18f);
            chk.setTextColor(Night.slateText(this));
            chk.setPadding(dp(10), dp(4), dp(10), dp(4));
            top.addView(chk);
        } else {
            top.addView(iconBtn("play", 0xFF43A047, v -> requestRunConfirm(id)));
            top.addView(iconBtn("settings", Night.sub(this), v -> openSettings(m)));
            top.addView(iconBtn("export", Night.sub(this), v -> {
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
        new CenteredDialogs.Builder(this)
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
        new CenteredDialogs.Builder(this).setTitle(R.string.macro_backup_all)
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
        new CenteredDialogs.Builder(this)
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

        new CenteredDialogs.Builder(this)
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
                .setNeutralButton(R.string.macro_stroke_edit_title, (d, w) -> {
                    android.content.Intent i = new android.content.Intent(this, MacroStrokeEditActivity.class);
                    i.putExtra("macroId", m.optString("id"));
                    startActivity(i);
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
        new CenteredDialogs.Builder(this)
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
                new CenteredDialogs.Builder(this)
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

    // ---------------- v204 翻页：页面跟手、胶囊高亮跟手连续滑 ----------------

    /** 点顶部标签切换：滑到目标位。 */
    private void switchTo(boolean group) {
        if (pagerW <= 0) {
            if (groupMode != group) {
                groupMode = group;
                refresh();
            }
            return;
        }
        boolean same = groupMode == group;
        groupMode = group;
        gSelecting = false;
        gSelected.clear();
        if (!same) refresh();
        applyTabs();
        animatePagerTo(group ? pagerScroll1 : pagerScroll0);
    }

    /** 滑动回调：拖动中页面和胶囊跟手；松手按位移吸顶或弹回。 */
    private void onPagerSwipe(float dx, boolean up) {
        if (pagerW <= 0) return;
        if (!up && pagerAnim != null && pagerAnim.isRunning()) pagerAnim.cancel(); // 手指接管即停旧动画
        // scrollX 在 [pagerScroll0, pagerScroll1] 间跟手；左滑 dx 负 → s 增大
        float s = (groupMode ? pagerScroll1 : pagerScroll0) - dx;
        if (s < pagerScroll0) s = pagerScroll0 + (s - pagerScroll0) * 0.3f;
        else if (s > pagerScroll1) s = pagerScroll1 + (s - pagerScroll1) * 0.3f;
        pagerHost.scrollTo(Math.round(s), 0);
        applyTabs();
        if (!up) return;
        boolean target = groupMode;
        if (groupMode && dx > pagerW * 0.18f) target = false;
        else if (!groupMode && dx < -pagerW * 0.18f) target = true;
        if (target != groupMode) {
            groupMode = target;
            gSelecting = false;
            gSelected.clear();
            refresh();
        }
        animatePagerTo(target ? pagerScroll1 : pagerScroll0);
    }

    /** pagerRow 滑到目标位；每帧同步胶囊和字色。 */
    private void animatePagerTo(float targetX) {
        final float from = pagerHost.getScrollX();
        if (pagerAnim != null) pagerAnim.cancel(); // 旧吸附动画别跟新滑动打架
        android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(from, targetX);
        pagerAnim = a;
        a.setDuration(250);
        a.setInterpolator(new android.view.animation.DecelerateInterpolator());
        a.addUpdateListener(an -> {
            pagerHost.scrollTo(Math.round((float) an.getAnimatedValue()), 0);
            applyTabs();
        });
        a.start();
    }

    /** 当前滑动比例：0=宏端，1=组合端，拖动中是插值。 */
    private float pagerFraction() {
        if (pagerScroll1 <= pagerScroll0) return groupMode ? 1 : 0;
        return Math.max(0, Math.min(1,
                (pagerHost.getScrollX() - pagerScroll0) / (pagerScroll1 - pagerScroll0)));
    }

    /** 布局完后设两页宽（宿主宽+2×内边距）、页内左右内边距、胶囊定宽，并归位。 */
    private void layoutPager() {
        pagerW = pagerHost.getWidth();
        if (pagerW <= 0) return;
        int m = dp(16);
        int pw = Math.round(pagerW) + 2 * m;
        pagerScroll0 = m;
        pagerScroll1 = pw + m;
        // v211：页宽设在外层 ScrollView 上（垂直滚动在它里面），页内 LinearLayout 撑满
        android.view.View scroll0 = (android.view.View) pageMacro.getParent();
        android.view.View scroll1 = (android.view.View) pageGroup.getParent();
        LinearLayout.LayoutParams pm = (LinearLayout.LayoutParams) scroll0.getLayoutParams();
        pm.width = pw;
        scroll0.setLayoutParams(pm);
        LinearLayout.LayoutParams pg = (LinearLayout.LayoutParams) scroll1.getLayoutParams();
        pg.width = pw;
        scroll1.setLayoutParams(pg);
        // v219 修：setPadding 把底边归零，最后一张卡会被悬浮按钮排遮住；
        // 底部留 108dp（按钮区顶离屏底约 94dp + 呼吸感）
        pageMacro.setPadding(m, 0, m, dp(108));
        pageGroup.setPadding(m, 0, m, dp(108));
        if (tabPill != null && tabMacro.getWidth() > 0) {
            android.widget.FrameLayout.LayoutParams pl =
                    (android.widget.FrameLayout.LayoutParams) tabPill.getLayoutParams();
            pl.width = tabMacro.getWidth();
            tabPill.setLayoutParams(pl);
        }
        pagerHost.scrollTo(Math.round(groupMode ? pagerScroll1 : pagerScroll0), 0);
        applyTabs();
    }

    private void applyTabs() {
        if (tabMacro == null) return;
        float f = pagerFraction();
        tabMacro.setTextSize(15f);
        tabMacro.setGravity(Gravity.CENTER);
        tabGroup.setTextSize(15f);
        tabGroup.setGravity(Gravity.CENTER);
        // 字色按滑动比例插值，胶囊连续平移——不再硬切
        tabMacro.setTextColor(blend(0xFFFFFFFF, Night.sub(this), f));
        tabGroup.setTextColor(blend(Night.sub(this), 0xFFFFFFFF, f));
        if (tabPill != null && tabGroup.getWidth() > 0) {
            tabPill.setTranslationX(f * tabGroup.getWidth());
        }
    }

    private static int blend(int a, int b, float t) {
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return 0xFF000000
                | (((int) (ar + (br - ar) * t)) << 16)
                | (((int) (ag + (bg - ag) * t)) << 8)
                | (int) (ab + (bb - ab) * t);
    }

    private void exitGroupSelecting() {
        gSelecting = false;
        gSelected.clear();
        refresh();
    }

    private void buildGroupPage() {
        List<JSONObject> list = MacroStore.listGroups(this);
        if (gSelecting) {
            java.util.HashSet<String> alive = new java.util.HashSet<>();
            for (JSONObject g : list) alive.add(g.optString("id"));
            gSelected.retainAll(alive);
            if (gSelected.isEmpty()) gSelecting = false;
        }
        pageGroup.removeAllViews();
        if (gSelecting) pageGroup.addView(gBuildSelectBar(list));
        if (list.isEmpty()) {
            pageGroup.addView(gBuildEmptyState());
            return;
        }
        for (JSONObject g : list) pageGroup.addView(gBuildRow(g));
    }

    private View gBuildSelectBar(final List<JSONObject> list) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(4), 0, dp(0), dp(10));

        TextView cnt = new TextView(this);
        cnt.setText(getString(R.string.macro_selected_count, gSelected.size()));
        cnt.setTextSize(14f);
        cnt.setTextColor(Night.ink(this));
        bar.addView(cnt, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView all = barBtn(getString(R.string.macro_select_all), Night.slateText(this));
        all.setOnClickListener(v -> {
            for (JSONObject g : list) gSelected.add(g.optString("id"));
            refresh();
        });
        bar.addView(all);

        // v218：收藏换成复制（加收藏去收藏夹页里加，不占多选条位置）
        TextView dup = barBtn(getString(R.string.macro_group_duplicate), Night.slateText(this));
        dup.setOnClickListener(v -> gDuplicateSelected());
        bar.addView(dup);

        TextView exp = barBtn(getString(R.string.macro_export), Night.slateText(this));
        exp.setOnClickListener(v -> gExportSelected());
        bar.addView(exp);

        TextView del = barBtn(getString(R.string.macro_delete), 0xFFC8473B);
        del.setOnClickListener(v -> gDeleteSelected());
        bar.addView(del);

        TextView cancel = barBtn(getString(R.string.macro_cancel), Night.sub(this));
        cancel.setOnClickListener(v -> exitGroupSelecting());
        bar.addView(cancel);
        return bar;
    }

    /** v218：复制选中组合——新 id + 名字加（复制）+ 深拷贝，改副本不动原件。 */
    private void gDuplicateSelected() {
        final List<JSONObject> sel = new ArrayList<>();
        for (JSONObject g : MacroStore.listGroups(this)) {
            if (gSelected.contains(g.optString("id"))) sel.add(g);
        }
        if (sel.isEmpty()) {
            Toast.makeText(this, R.string.macro_export_none, Toast.LENGTH_SHORT).show();
            return;
        }
        int n = 0;
        for (JSONObject g : sel) {
            try {
                JSONObject c = new JSONObject(g.toString()); // 深拷贝
                c.put("id", "g" + System.currentTimeMillis() + "_" + (n++));
                c.put("name", MacroStore.name(g) + "（复制）");
                MacroStore.addGroup(this, c);
            } catch (Throwable ignored) {}
        }
        Toast.makeText(this, getString(R.string.macro_group_duplicated, n), Toast.LENGTH_SHORT).show();
        exitGroupSelecting();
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
        new CenteredDialogs.Builder(this)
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
        box.setBackground(roundBg(Night.card(this), 20, Night.line(this)));
        TextView t = new TextView(this);
        t.setText(R.string.macro_group_none);
        t.setTextSize(15f);
        t.setTextColor(Night.sub(this));
        box.addView(t);
        return shadowWrap(box);
    }

    private View gBuildRow(final JSONObject g) {
        final String id = g.optString("id");
        final boolean sel = gSelecting && gSelected.contains(id);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(14), dp(10), dp(14));
        box.setBackground(roundBg(sel ? Night.sel(this) : Night.card(this), 18, sel ? Night.slateText(this) : Night.line(this)));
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
        name.setTextColor(Night.ink(this));
        left.addView(name);

        JSONArray steps = g.optJSONArray("steps");
        int n = steps == null ? 0 : steps.length();
        int repeat = MacroStore.repeat(g);
        String rep = repeat == 0 ? getString(R.string.macro_row_infinite) : (repeat + " 次");
        TextView info = new TextView(this);
        info.setText(getString(R.string.macro_group_info, n, rep, MacroStore.interval(g)));
        info.setTextSize(12f);
        info.setTextColor(Night.sub(this));
        info.setPadding(0, dp(4), 0, 0);
        left.addView(info);

        if (gSelecting) {
            TextView chk = new TextView(this);
            chk.setText(sel ? "✓" : "○");
            chk.setTextSize(18f);
            chk.setTextColor(Night.slateText(this));
            chk.setPadding(dp(10), dp(4), dp(10), dp(4));
            top.addView(chk);
        } else {
            top.addView(iconBtn("play", 0xFF43A047, v -> requestRunConfirm("g:" + id)));
            top.addView(iconBtn("edit", Night.sub(this), v -> {
                Intent i = new Intent(this, MacroGroupEditActivity.class);
                i.putExtra("groupId", id);
                startActivity(i);
            }));
            top.addView(iconBtn("export", Night.sub(this), v -> gDoExportOne(g)));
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
