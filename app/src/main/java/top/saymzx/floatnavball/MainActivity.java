package top.saymzx.floatnavball;

import android.Manifest;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.slider.Slider;

import top.saymzx.floatnavball.databinding.ActivityMainBinding;

/**
 * 主界面：开关悬浮球、调节大小 / 透明度、引导授予悬浮窗与无障碍权限。
 * 所有改动写入 SharedPreferences，悬浮球服务通过监听器实时生效。
 */
public class MainActivity extends AppCompatActivity {

    private static final int REQ_NOTIF = 100;
    private static final int REQ_EXPORT = 200;
    private static final int REQ_IMPORT = 201;
    private ActivityMainBinding binding;
    private boolean updatingUi = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 首次安装：先做导航方式二选一，完成后才进主页授权
        if (!Prefs.isOnboardingDone(this)) {
            startActivity(new Intent(this, OnboardingActivity.class));
            finish();
            return;
        }
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        setupSliders();
        setupNavMode();
        setupRecallControls();
        setupSwitch();
        setupButtons();
        setupAppearanceEntry();
        setupShakeEntry();
        setupBackup();
        setupAboutEntry();
        setupPanelApps();
        setupPanelSize();
        setupMenuAlpha();
        setupPanelAlpha();
        setupEdgeBehavior();
        setupFolding();
        setupNavEntries();
        requestNotifPermissionIfNeeded();
    }

    /** 卡片折叠：点击标题栏展开/收起，默认首卡展开、其余折叠，不记住状态。 */
    private void setupFolding() {
        bindFold(binding.headerBall, binding.contentBall, binding.arrowBall, true);
        bindFold(binding.headerPermissions, binding.contentPermissions, binding.arrowPermissions, false);
        bindFold(binding.headerNav, binding.contentNav, binding.arrowNav, false);
        bindFold(binding.headerRecall, binding.contentRecall, binding.arrowRecall, false);
        bindFold(binding.headerPanel, binding.contentPanel, binding.arrowPanel, false);
        bindFold(binding.headerUsage, binding.contentUsage, binding.arrowUsage, false);
    }

    private void bindFold(final View header, final View content, final TextView arrow,
                          boolean expandedInitially) {
        setFolded(content, arrow, !expandedInitially);
        header.setOnClickListener(v -> {
            boolean willCollapse = content.getVisibility() == View.VISIBLE;
            setFolded(content, arrow, willCollapse);
        });
    }

    private void setFolded(View content, TextView arrow, boolean folded) {
        content.setVisibility(folded ? View.GONE : View.VISIBLE);
        arrow.setText(folded ? "›" : "⌄");
    }

    /** 导航卡随模式变形；编辑手势入口跳二级页面。 */
    private void setupNavEntries() {
        binding.btnEditGesture.setOnClickListener(v ->
                startActivity(new Intent(this, GestureCustomActivity.class)));
        binding.btnEditMenu.setOnClickListener(v ->
                startActivity(new Intent(this, MenuCustomActivity.class)));
        refreshNavCard();
    }

    private void refreshNavCard() {
        int mode = Prefs.getNavMode(this);
        boolean gesture = mode == Prefs.NAV_MODE_GESTURE;
        binding.navCardTitle.setText(gesture ? R.string.gesture_card_title : R.string.menu_card_title);
        binding.navMenuGroup.setVisibility(gesture ? View.GONE : View.VISIBLE);
        binding.navGestureGroup.setVisibility(gesture ? View.VISIBLE : View.GONE);
    }

    private void setupNavMode() {
        binding.btnNavMenu.setOnClickListener(v -> {
            Prefs.setNavMode(this, Prefs.NAV_MODE_MENU);
            refreshNavModeButtons();
        });
        binding.btnNavGesture.setOnClickListener(v -> {
            Prefs.setNavMode(this, Prefs.NAV_MODE_GESTURE);
            refreshNavModeButtons();
        });
        refreshNavModeButtons();
    }

    private void refreshNavModeButtons() {
        int mode = Prefs.getNavMode(this);
        // A3：选中保持原填充色，未选中改描边（不再靠 alpha 变淡）
        setToggleButtonState(binding.btnNavMenu, mode == Prefs.NAV_MODE_MENU);
        setToggleButtonState(binding.btnNavGesture, mode == Prefs.NAV_MODE_GESTURE);
        refreshNavCard();
    }

    /** 切换按钮统一选中态：选中 = 原填充色（primary 石板灰）+ 白字；未选中 = 透明底 + 灰色描边 + 灰色字。 */
    private void setToggleButtonState(MaterialButton b, boolean selected) {
        int gray = androidx.core.content.ContextCompat.getColor(this, R.color.text_secondary);
        if (selected) {
            // 深色模式换深石板灰底+灰白字：浅色底+白字在深色下太晃
            b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Night.selFill(this)));
            b.setStrokeWidth(0);
            b.setTextColor(Night.selFillText(this));
        } else {
            b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                    android.graphics.Color.TRANSPARENT));
            b.setStrokeWidth(Math.max(1, (int) (getResources().getDisplayMetrics().density)));
            b.setStrokeColor(android.content.res.ColorStateList.valueOf(gray));
            b.setTextColor(gray);
        }
        b.setAlpha(1f);
    }

    private void setupRecallControls() {
        binding.sliderRecallSize.setValueFrom(Prefs.MIN_RECALL_SIZE_DP);
        binding.sliderRecallSize.setValueTo(Prefs.MAX_RECALL_SIZE_DP);
        binding.sliderRecallSize.setStepSize(1f);
        binding.sliderRecallSize.setValue(Prefs.getRecallSizeDp(this));
        binding.sliderRecallSize.addOnChangeListener((s, v, fromUser) -> {
            if (fromUser) { Prefs.setRecallSizeDp(this, v); refreshPreview("recall"); }
        });
        bindPreview(binding.sliderRecallSize, "recall");

        binding.sliderRecallAlpha.setValueFrom(Prefs.MIN_RECALL_ALPHA * 100f);
        binding.sliderRecallAlpha.setValueTo(Prefs.MAX_RECALL_ALPHA * 100f);
        binding.sliderRecallAlpha.setStepSize(1f);
        binding.sliderRecallAlpha.setValue(Prefs.getRecallAlpha(this) * 100f);
        binding.sliderRecallAlpha.addOnChangeListener((s, v, fromUser) -> {
            if (fromUser) { Prefs.setRecallAlpha(this, v / 100f); refreshPreview("recall"); }
        });
        bindPreview(binding.sliderRecallAlpha, "recall");
    }

    private void setupPanelApps() {
        binding.btnPanelApps.setOnClickListener(v -> showPanelAppsDialog());
        binding.rowPanelLayout.setOnClickListener(v ->
                startActivity(new Intent(this, PanelLayoutActivity.class)));
    }

    private void showPanelAppsDialog() {
        List<AppListCache.Entry> apps = FloatBallService.loadLaunchableApps(this);
        if (apps.isEmpty()) {
            Toast.makeText(this, R.string.panel_no_apps, Toast.LENGTH_SHORT).show();
            return;
        }
        // 勾选状态存在集合里，搜索过滤只改显示、不动勾选
        final Set<String> selected = Prefs.getPanelApps(this);

        // 搜索框：圆角浅灰底 + 搜索图标
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, 0);

        EditText search = new EditText(this);
        search.setHint(R.string.panel_add_app_search);
        search.setSingleLine(true);
        search.setBackgroundResource(R.drawable.search_box_bg);
        search.setPadding((int) (40 * getResources().getDisplayMetrics().density), pad, pad, pad);
        search.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0);
        search.setCompoundDrawablePadding((int) (10 * getResources().getDisplayMetrics().density));
        box.addView(search, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final List<AppListCache.Entry> shown = new ArrayList<>(apps);
        final AppMultiAdapter adapter = new AppMultiAdapter(this, shown, selected);
        ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setDividerHeight(0);
        list.setPadding(0, pad, 0, 0);
        list.setClipToPadding(false);
        box.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) (420 * getResources().getDisplayMetrics().density)));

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

        androidx.appcompat.app.AlertDialog dialog = new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.panel_apps_title)
                .setView(box)
                .setPositiveButton(R.string.ok, (d, w) -> savePanelAppsKeepOrder(selected))
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.show();
        // 统一圆角：替换 AlertDialog 默认方角背景
        android.view.Window w = dialog.getWindow();
        if (w != null) w.setBackgroundDrawableResource(R.drawable.dialog_round_bg);
    }

    /** 保存面板应用：保留已排好的顺序，新增的按应用列表顺序追加，取消的移除。同时写 Set + Order。 */
    private void savePanelAppsKeepOrder(Set<String> selected) {
        List<AppListCache.Entry> all = FloatBallService.loadLaunchableApps(this);
        List<String> order = new ArrayList<>();
        // 先保留已保存顺序里仍被勾选的
        for (String pkg : Prefs.getPanelAppsOrder(this)) {
            if (selected.contains(pkg) && !order.contains(pkg)) order.add(pkg);
        }
        // 新勾选但没顺序记录的，按应用列表顺序追加到末尾
        for (AppListCache.Entry e : all) {
            if (selected.contains(e.pkg) && !order.contains(e.pkg)) order.add(e.pkg);
        }
        Prefs.setPanelAppsOrder(this, order);
    }

    /** 批量选择对话框的应用列表行：图标 + 应用名 + 勾选框，点整行切换。 */
    private static class AppMultiAdapter extends ArrayAdapter<AppListCache.Entry> {
        private final List<AppListCache.Entry> items;
        private final Set<String> selected;
        private final android.content.Context ctx;

        AppMultiAdapter(android.content.Context ctx, List<AppListCache.Entry> items, Set<String> selected) {
            super(ctx, 0, items);
            this.ctx = ctx;
            this.items = items;
            this.selected = selected;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView;
            if (v == null) {
                v = android.view.LayoutInflater.from(getContext())
                        .inflate(R.layout.item_panel_app_multi, parent, false);
            }
            AppListCache.Entry e = items.get(position);
            ImageView icon = v.findViewById(R.id.appIcon);
            TextView label = v.findViewById(R.id.appLabel);
            CheckBox check = v.findViewById(R.id.appCheck);
            try {
                icon.setImageDrawable(ctx.getPackageManager().getApplicationIcon(e.pkg));
            } catch (Throwable t) {
                icon.setImageResource(R.drawable.ic_launcher);
            }
            label.setText(e.label);
            check.setChecked(selected.contains(e.pkg));
            v.setOnClickListener(view -> {
                if (selected.contains(e.pkg)) selected.remove(e.pkg);
                else selected.add(e.pkg);
                check.setChecked(selected.contains(e.pkg));
            });
            return v;
        }
    }

    /** 外观入口：跳转独立外观页；主页球体预览随外观设置实时更新。 */
    private void setupAppearanceEntry() {
        binding.rowAppearance.setOnClickListener(v ->
                startActivity(new Intent(this, AppearanceActivity.class)));
        refreshBallPreview();
    }

    /** 关于入口：显示版本状态 + 更新红点，点击进入关于页。 */
    private void setupAboutEntry() {
        String version = BuildConfig.VERSION_NAME;
        binding.aboutSubtitle.setText(getString(R.string.about_subtitle_latest, version));
        binding.rowAbout.setOnClickListener(v ->
                startActivity(new Intent(this, AboutActivity.class)));
        // v300：回调加 error 参数；主页副标题失败不提示（保持旧行为），只关于页 toast 原因
        UpdateChecker.check(version, (tag, hasUpdate, apkUrl, err) -> {
            if (hasUpdate) {
                binding.aboutSubtitle.setText(
                        getString(R.string.about_subtitle_update, version, tag));
                binding.aboutDot.setVisibility(View.VISIBLE);
            }
        });
    }

    /** 实验室入口。 */
    private void setupShakeEntry() {
        binding.rowLab.setOnClickListener(v ->
                startActivity(new Intent(this, LabActivity.class)));
    }

    /** 数据备份：导出配置+图片到 zip；从 zip 导入并覆盖。 */
    private void setupBackup() {
        binding.btnBackupExport.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.setType("application/zip");
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.putExtra(Intent.EXTRA_TITLE, "float-nav-ball-backup.zip");
            try { startActivityForResult(i, REQ_EXPORT); }
            catch (Throwable t) { Toast.makeText(this, getString(R.string.backup_fail, t.getMessage()), Toast.LENGTH_LONG).show(); }
        });
        binding.btnBackupImport.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("*/*");
            i.addCategory(Intent.CATEGORY_OPENABLE);
            try { startActivityForResult(Intent.createChooser(i, getString(R.string.backup_pick)), REQ_IMPORT); }
            catch (Throwable t) { Toast.makeText(this, getString(R.string.backup_fail, t.getMessage()), Toast.LENGTH_LONG).show(); }
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQ_EXPORT) {
            try {
                File tmp = new File(getCacheDir(), "backup_export.zip");
                BackupHelper.export(this, tmp);
                InputStream in = new java.io.FileInputStream(tmp);
                OutputStream out = getContentResolver().openOutputStream(uri);
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                in.close(); out.flush(); out.close();
                Toast.makeText(this, R.string.backup_export_ok, Toast.LENGTH_LONG).show();
            } catch (Throwable t) {
                Toast.makeText(this, getString(R.string.backup_fail, t.getMessage()), Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_IMPORT) {
            try {
                File tmp = new File(getCacheDir(), "backup_import.zip");
                InputStream in = getContentResolver().openInputStream(uri);
                OutputStream out = new FileOutputStream(tmp);
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                in.close(); out.flush(); out.close();
                BackupHelper.restore(this, tmp);
                // 让当前界面与悬浮球立即反映导入的配置
                refreshPermissionStatus();
                refreshNavModeButtons();
                refreshBallPreview();
                refreshEdgeButtons();
                if (Prefs.isEnabled(this)) {
                    stopService(new Intent(this, FloatBallService.class));
                    ContextCompat.startForegroundService(this, new Intent(this, FloatBallService.class));
                }
                Toast.makeText(this, R.string.backup_import_ok, Toast.LENGTH_LONG).show();
            } catch (Throwable t) {
                Toast.makeText(this, getString(R.string.backup_fail, t.getMessage()), Toast.LENGTH_LONG).show();
            }
        }
    }

    /** 拖滑条时让对应元素在屏幕上淡入预览（非触摸悬浮窗），松手淡出。 */
    private void bindPreview(Slider slider, String kind) {
        slider.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override public void onStartTrackingTouch(Slider s) { showPreview(kind); }
            @Override public void onStopTrackingTouch(Slider s) { hidePreview(); }
        });
    }

    private void showPreview(String kind) {
        if (!Prefs.isEnabled(this)) return;
        Intent i = new Intent(this, FloatBallService.class);
        i.setAction(FloatBallService.ACTION_PREVIEW_SHOW);
        i.putExtra(FloatBallService.EXTRA_PREVIEW_KIND, kind);
        ContextCompat.startForegroundService(this, i);
    }

    private void hidePreview() {
        Intent i = new Intent(this, FloatBallService.class);
        i.setAction(FloatBallService.ACTION_PREVIEW_HIDE);
        ContextCompat.startForegroundService(this, i);
    }

    /** 拖滑条值变化时，显式让服务重绘预览元素。 */
    private void refreshPreview(String kind) {
        if (!Prefs.isEnabled(this)) return;
        Intent i = new Intent(this, FloatBallService.class);
        i.setAction(FloatBallService.ACTION_PREVIEW_REFRESH);
        i.putExtra(FloatBallService.EXTRA_PREVIEW_KIND, kind);
        ContextCompat.startForegroundService(this, i);
    }

    private void refreshBallPreview() {
        int idx = Prefs.effectiveColorIndex(this, Prefs.getBallColorIndex(this));
        int[] colors = Prefs.ballColors(idx);
        binding.ballPreview.setShadowRing(true);
        binding.ballPreview.setBallColors(colors[0], colors[1]);
        binding.ballPreview.setMode(Prefs.getBallMode(this));
        binding.ballPreview.setImagePath(Prefs.getBallImage(this));
        binding.ballPreview.setImageMask(Prefs.getMask(this, Prefs.KEY_MASK_BALL),
                Prefs.getMaskColor(this, Prefs.KEY_MASK_COLOR_BALL) == Prefs.MASK_BLACK);
    }

    private void setupEdgeBehavior() {
        binding.btnLeftHalfHide.setOnClickListener(v -> {
            Prefs.setLeftEdgeBehavior(this, Prefs.EDGE_HALF_HIDE);
            refreshEdgeButtons();
        });
        binding.btnLeftRecall.setOnClickListener(v -> {
            Prefs.setLeftEdgeBehavior(this, Prefs.EDGE_RECALL);
            refreshEdgeButtons();
        });
        binding.btnRightHalfHide.setOnClickListener(v -> {
            Prefs.setRightEdgeBehavior(this, Prefs.EDGE_HALF_HIDE);
            refreshEdgeButtons();
        });
        binding.btnRightRecall.setOnClickListener(v -> {
            Prefs.setRightEdgeBehavior(this, Prefs.EDGE_RECALL);
            refreshEdgeButtons();
        });
        refreshEdgeButtons();
    }

    private void refreshEdgeButtons() {
        boolean leftHalf = Prefs.getLeftEdgeBehavior(this) == Prefs.EDGE_HALF_HIDE;
        setToggleButtonState(binding.btnLeftHalfHide, leftHalf);
        setToggleButtonState(binding.btnLeftRecall, !leftHalf);
        boolean rightHalf = Prefs.getRightEdgeBehavior(this) == Prefs.EDGE_HALF_HIDE;
        setToggleButtonState(binding.btnRightHalfHide, rightHalf);
        setToggleButtonState(binding.btnRightRecall, !rightHalf);
    }

    private void setupPanelSize() {
        binding.sliderPanelScale.setStepSize(0.05f);
        binding.sliderPanelScale.addOnChangeListener((s, v, fromUser) -> {
            if (fromUser) { Prefs.setPanelScale(this, v); refreshPreview("panel_scale"); }
        });
        bindPreview(binding.sliderPanelScale, "panel_scale");

        binding.sliderPanelWidth.setStepSize(1f);
        binding.sliderPanelWidth.addOnChangeListener((s, v, fromUser) -> {
            if (fromUser) { Prefs.setPanelWidthDp(this, v); refreshPreview("panel_width"); }
        });
        bindPreview(binding.sliderPanelWidth, "panel_width");

        binding.sliderPanelHeight.setStepSize(1f);
        binding.sliderPanelHeight.addOnChangeListener((s, v, fromUser) -> {
            if (fromUser) { Prefs.setPanelHeightPct(this, v / 100f); refreshPreview("panel_height"); }
        });
        bindPreview(binding.sliderPanelHeight, "panel_height");

        refreshPanelSliderRanges();
    }

    /** 三个面板滑条的范围与当前值随单/双列模式切换（各自安全范围 + 各自保存的值）。 */
    private void refreshPanelSliderRanges() {
        float[] sr = Prefs.panelScaleRange(this);
        binding.sliderPanelScale.setValueFrom(sr[0]);
        binding.sliderPanelScale.setValueTo(sr[1]);
        binding.sliderPanelScale.setValue(Prefs.getPanelScale(this));

        float[] wr = Prefs.panelWidthRange(this);
        binding.sliderPanelWidth.setValueFrom(wr[0]);
        binding.sliderPanelWidth.setValueTo(wr[1]);
        binding.sliderPanelWidth.setValue(Math.round(Prefs.getPanelWidthDp(this)));

        float[] hr = Prefs.panelHeightRange(this);
        binding.sliderPanelHeight.setValueFrom(Math.round(hr[0] * 100f));
        binding.sliderPanelHeight.setValueTo(Math.round(hr[1] * 100f));
        binding.sliderPanelHeight.setValue(Math.round(Prefs.getPanelHeightPct(this) * 100f));
    }

    private void setupSliders() {
        binding.sliderSize.setValueFrom(Prefs.MIN_SIZE_DP);
        binding.sliderSize.setValueTo(Prefs.MAX_SIZE_DP);
        binding.sliderSize.setStepSize(1f);
        binding.sliderSize.setValue(Prefs.getSizeDp(this));
        binding.sliderSize.addOnChangeListener((slider, value, fromUser) -> {
            if (fromUser) { Prefs.setSizeDp(this, value); refreshPreview("ball"); }
        });
        bindPreview(binding.sliderSize, "ball");

        binding.sliderAlpha.setValueFrom(Prefs.MIN_ALPHA * 100f);
        binding.sliderAlpha.setValueTo(Prefs.MAX_ALPHA * 100f);
        binding.sliderAlpha.setStepSize(1f);
        binding.sliderAlpha.setValue(Prefs.getAlpha(this) * 100f);
        binding.sliderAlpha.addOnChangeListener((slider, value, fromUser) -> {
            if (fromUser) { Prefs.setAlpha(this, value / 100f); refreshPreview("ball"); }
        });
        bindPreview(binding.sliderAlpha, "ball");

        // 半隐藏透明度（v292）：与球透明度独立；半隐藏态直接读它，不绑球预览（预览是正常态）
        binding.sliderEdgeAlpha.setValueFrom(Math.round(Prefs.MIN_EDGE_ALPHA * 100f));
        binding.sliderEdgeAlpha.setValueTo(Math.round(Prefs.MAX_ALPHA * 100f));
        // 步长 0.5：迁移初值=球透明度×0.5，奇数百分比透明度会落出整数步长网格
        // （盒子 85% → 42.5 实机崩：Slider 布局期 ISE），0.5 步长下迁移值/拖值都落网格
        binding.sliderEdgeAlpha.setStepSize(0.5f);
        binding.sliderEdgeAlpha.setValue(Prefs.getEdgeAlpha(this) * 100f);
        binding.sliderEdgeAlpha.addOnChangeListener((slider, value, fromUser) -> {
            if (fromUser) Prefs.setEdgeAlpha(this, value / 100f);
        });
    }

    /** 菜单透明度（归位到导航卡，只接滑条；颜色由外观页管）。 */
    private void setupMenuAlpha() {
        binding.sliderMenuAlpha.setValueFrom(Math.round(Prefs.MIN_MENU_ALPHA * 100f));
        binding.sliderMenuAlpha.setValueTo(Math.round(Prefs.MAX_MENU_ALPHA * 100f));
        binding.sliderMenuAlpha.setStepSize(1f);
        binding.sliderMenuAlpha.setValue(Math.round(Prefs.getMenuAlpha(this) * 100f));
        binding.sliderMenuAlpha.addOnChangeListener((s, v, fromUser) -> {
            if (fromUser) { Prefs.setMenuAlpha(this, v / 100f); refreshPreview("menu"); }
        });
        bindPreview(binding.sliderMenuAlpha, "menu");
    }

    /** 面板透明度（归位到面板卡，只接滑条；颜色由外观页管）。 */
    private void setupPanelAlpha() {
        binding.sliderPanelAlpha.setValueFrom(Math.round(Prefs.MIN_PANEL_ALPHA * 100f));
        binding.sliderPanelAlpha.setValueTo(Math.round(Prefs.MAX_PANEL_ALPHA * 100f));
        binding.sliderPanelAlpha.setStepSize(1f);
        binding.sliderPanelAlpha.setValue(Math.round(Prefs.getPanelAlpha(this) * 100f));
        binding.sliderPanelAlpha.addOnChangeListener((s, v, fromUser) -> {
            if (fromUser) { Prefs.setPanelAlpha(this, v / 100f); refreshPreview("panel"); }
        });
        bindPreview(binding.sliderPanelAlpha, "panel");
    }

    private void setupSwitch() {
        binding.switchEnabled.setChecked(Prefs.isEnabled(this));
        binding.switchEnabled.setOnCheckedChangeListener((v, checked) -> {
            if (updatingUi) return;
            if (checked) {
                if (!Settings.canDrawOverlays(this)) {
                    updatingUi = true;
                    binding.switchEnabled.setChecked(false);
                    updatingUi = false;
                    Toast.makeText(this, R.string.need_overlay_permission, Toast.LENGTH_LONG).show();
                    openOverlaySettings();
                    return;
                }
                Prefs.setEnabled(this, true);
                startBallService();
            } else {
                Prefs.setEnabled(this, false);
                stopBallService();
            }
        });
    }

    private void setupButtons() {
        binding.btnOverlay.setOnClickListener(v -> openOverlaySettings());
        binding.btnA11y.setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
    }

    private void openOverlaySettings() {
        Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        startActivity(i);
    }

    private void startBallService() {
        ContextCompat.startForegroundService(this, new Intent(this, FloatBallService.class));
    }

    private void stopBallService() {
        stopService(new Intent(this, FloatBallService.class));
    }

    private void requestNotifPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshPermissionStatus();
        refreshNavModeButtons();
        refreshBallPreview();
        refreshEdgeButtons();
        refreshPanelSliderRanges(); // 单/双列模式可能在面板布局页改过，回来时同步滑条范围与值
        showCrashLogIfAny();
        // 保险：已启用但服务没在跑（被杀/重装/开机漏启）时，打开应用即复活悬浮球
        if (Prefs.isEnabled(this) && !FloatBallService.isRunning()
                && Settings.canDrawOverlays(this)) {
            ContextCompat.startForegroundService(this,
                    new Intent(this, FloatBallService.class));
        }
    }

    /** 诊断用：若上次闪退留下堆栈，弹窗显示并可复制，便于把真机专有崩溃发回定位。 */
    private void showCrashLogIfAny() {
        String log = Prefs.getCrashLog(this);
        if (log == null || log.isEmpty()) return;
        Prefs.clearCrashLog(this);
        final android.widget.EditText tv = new android.widget.EditText(this);
        tv.setText(log);
        tv.setInputType(android.text.InputType.TYPE_NULL);
        tv.setTextIsSelectable(true);
        tv.setTextSize(11f);
        int pad = (int) (12 * getResources().getDisplayMetrics().density);
        tv.setPadding(pad, pad, pad, pad);
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("捕获到一次闪退日志")
                .setMessage("请把下面的内容复制发给我（可滚动到底）：")
                .setView(tv)
                .setPositiveButton("复制日志", (d, w) -> {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager)
                            getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(
                            android.content.ClipData.newPlainText("crash", log));
                    Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void refreshPermissionStatus() {
        boolean overlay = Settings.canDrawOverlays(this);
        binding.overlayStatus.setText(overlay ? R.string.status_granted : R.string.status_not_granted);
        binding.overlayStatus.setTextColor(ContextCompat.getColor(this,
                overlay ? R.color.green_ok : R.color.amber_warn));
        binding.btnOverlay.setEnabled(!overlay);

        boolean a11y = isAccessibilityEnabled();
        binding.a11yStatus.setText(a11y ? R.string.status_granted : R.string.status_not_granted);
        binding.a11yStatus.setTextColor(ContextCompat.getColor(this,
                a11y ? R.color.green_ok : R.color.amber_warn));
        binding.btnA11y.setEnabled(!a11y);

        int granted = (overlay ? 1 : 0) + (a11y ? 1 : 0);
        binding.permSummary.setText(granted + "/2 " + getString(R.string.status_granted));
    }

    private boolean isAccessibilityEnabled() {
        String enabled = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null) return false;
        String name = getPackageName() + "/" + NavBallAccessibilityService.class.getName();
        return enabled.contains(name);
    }
}
