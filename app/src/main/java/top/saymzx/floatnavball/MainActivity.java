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
import android.view.animation.OvershootInterpolator;
import android.widget.TextView;
import android.widget.Toast;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import top.saymzx.floatnavball.databinding.ActivityMainBinding;

/**
 * 主界面：开关悬浮球、调节大小 / 透明度、引导授予悬浮窗与无障碍权限。
 * 所有改动写入 SharedPreferences，悬浮球服务通过监听器实时生效。
 */
public class MainActivity extends AppCompatActivity {

    private static final int REQ_NOTIF = 100;
    private ActivityMainBinding binding;
    private boolean updatingUi = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        setupSliders();
        setupNavMode();
        setupRecallControls();
        setupSwitch();
        setupButtons();
        setupPanelApps();
        setupPanelStyle();
        setupPanelSize();
        setupMenuStyle();
        setupBallColor();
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
        binding.btnNavMenu.setAlpha(mode == Prefs.NAV_MODE_MENU ? 1f : 0.4f);
        binding.btnNavGesture.setAlpha(mode == Prefs.NAV_MODE_GESTURE ? 1f : 0.4f);
        refreshNavCard();
    }

    private void setupRecallControls() {
        binding.sliderRecallSize.setValueFrom(Prefs.MIN_RECALL_SIZE_DP);
        binding.sliderRecallSize.setValueTo(Prefs.MAX_RECALL_SIZE_DP);
        binding.sliderRecallSize.setStepSize(1f);
        binding.sliderRecallSize.setValue(Prefs.getRecallSizeDp(this));
        binding.sliderRecallSize.addOnChangeListener((s, v, fromUser) -> {
            if (fromUser) Prefs.setRecallSizeDp(this, v);
        });

        binding.sliderRecallAlpha.setValueFrom(Prefs.MIN_RECALL_ALPHA * 100f);
        binding.sliderRecallAlpha.setValueTo(Prefs.MAX_RECALL_ALPHA * 100f);
        binding.sliderRecallAlpha.setStepSize(1f);
        binding.sliderRecallAlpha.setValue(Prefs.getRecallAlpha(this) * 100f);
        binding.sliderRecallAlpha.addOnChangeListener((s, v, fromUser) -> {
            if (fromUser) Prefs.setRecallAlpha(this, v / 100f);
        });

        binding.btnColorBlack.setOnClickListener(v -> {
            Prefs.setRecallColorIndex(this, Prefs.COLOR_BLACK);
            refreshColorButtons();
        });
        binding.btnColorWhite.setOnClickListener(v -> {
            Prefs.setRecallColorIndex(this, Prefs.COLOR_WHITE);
            refreshColorButtons();
        });
        binding.btnColorGray.setOnClickListener(v -> {
            Prefs.setRecallColorIndex(this, Prefs.COLOR_GRAY);
            refreshColorButtons();
        });
        refreshColorButtons();
    }

    private void setupPanelApps() {
        binding.btnPanelApps.setOnClickListener(v -> showPanelAppsDialog());
    }

    private void showPanelAppsDialog() {
        List<AppListCache.Entry> apps = FloatBallService.loadLaunchableApps(this);
        if (apps.isEmpty()) {
            Toast.makeText(this, R.string.panel_no_apps, Toast.LENGTH_SHORT).show();
            return;
        }
        Set<String> chosen = Prefs.getPanelApps(this);
        String[] labels = new String[apps.size()];
        boolean[] checks = new boolean[apps.size()];
        for (int i = 0; i < apps.size(); i++) {
            labels[i] = apps.get(i).label;
            checks[i] = chosen.contains(apps.get(i).pkg);
        }
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.panel_apps_title)
                .setMultiChoiceItems(labels, checks, (d, w, c) -> checks[w] = c)
                .setPositiveButton(R.string.ok, (d, w) -> {
                    Set<String> set = new HashSet<>();
                    for (int i = 0; i < apps.size(); i++) {
                        if (checks[i]) set.add(apps.get(i).pkg);
                    }
                    Prefs.setPanelApps(this, set);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void setupPanelStyle() {
        binding.sliderPanelAlpha.setValueFrom(Math.round(Prefs.MIN_PANEL_ALPHA * 100f));
        binding.sliderPanelAlpha.setValueTo(Math.round(Prefs.MAX_PANEL_ALPHA * 100f));
        binding.sliderPanelAlpha.setStepSize(1f); // 与其它滑条统一显示刻度点
        binding.sliderPanelAlpha.setValue(Math.round(Prefs.getPanelAlpha(this) * 100f));
        binding.sliderPanelAlpha.addOnChangeListener((s, v, fromUser) -> {
            if (fromUser) Prefs.setPanelAlpha(this, v / 100f);
        });
        binding.btnPanelColorBlack.setOnClickListener(v -> {
            Prefs.setPanelColorIndex(this, Prefs.COLOR_BLACK);
            refreshPanelColorButtons();
        });
        binding.btnPanelColorWhite.setOnClickListener(v -> {
            Prefs.setPanelColorIndex(this, Prefs.COLOR_WHITE);
            refreshPanelColorButtons();
        });
        binding.btnPanelColorGray.setOnClickListener(v -> {
            Prefs.setPanelColorIndex(this, Prefs.COLOR_GRAY);
            refreshPanelColorButtons();
        });
        refreshPanelColorButtons();
    }

    private void refreshPanelColorButtons() {
        int idx = Prefs.getPanelColorIndex(this);
        binding.btnPanelColorBlack.setAlpha(idx == Prefs.COLOR_BLACK ? 1f : 0.4f);
        binding.btnPanelColorWhite.setAlpha(idx == Prefs.COLOR_WHITE ? 1f : 0.4f);
        binding.btnPanelColorGray.setAlpha(idx == Prefs.COLOR_GRAY ? 1f : 0.4f);
    }

    private void setupBallColor() {
        binding.btnBallColorBlack.setOnClickListener(v -> {
            Prefs.setBallColorIndex(this, Prefs.COLOR_BLACK);
            refreshBallColor();
        });
        binding.btnBallColorWhite.setOnClickListener(v -> {
            Prefs.setBallColorIndex(this, Prefs.COLOR_WHITE);
            refreshBallColor();
        });
        binding.btnBallColorGray.setOnClickListener(v -> {
            Prefs.setBallColorIndex(this, Prefs.COLOR_GRAY);
            refreshBallColor();
        });
        refreshBallColor();
    }

    private void refreshBallColor() {
        int idx = Prefs.getBallColorIndex(this);
        binding.btnBallColorBlack.setAlpha(idx == Prefs.COLOR_BLACK ? 1f : 0.4f);
        binding.btnBallColorWhite.setAlpha(idx == Prefs.COLOR_WHITE ? 1f : 0.4f);
        binding.btnBallColorGray.setAlpha(idx == Prefs.COLOR_GRAY ? 1f : 0.4f);
        int[] colors = Prefs.ballColors(idx);
        binding.ballPreview.setBallColors(colors[0], colors[1]);
    }

    private void setupMenuStyle() {
        binding.sliderMenuAlpha.setValueFrom(Prefs.MIN_MENU_ALPHA * 100f);
        binding.sliderMenuAlpha.setValueTo(Prefs.MAX_MENU_ALPHA * 100f);
        binding.sliderMenuAlpha.setStepSize(1f);
        binding.sliderMenuAlpha.setValue(Prefs.getMenuAlpha(this) * 100f);
        binding.sliderMenuAlpha.addOnChangeListener((s, v, fromUser) -> {
            if (fromUser) Prefs.setMenuAlpha(this, v / 100f);
        });
        binding.btnMenuColorBlack.setOnClickListener(v -> {
            Prefs.setMenuColorIndex(this, Prefs.COLOR_BLACK);
            refreshMenuColorButtons();
        });
        binding.btnMenuColorWhite.setOnClickListener(v -> {
            Prefs.setMenuColorIndex(this, Prefs.COLOR_WHITE);
            refreshMenuColorButtons();
        });
        binding.btnMenuColorGray.setOnClickListener(v -> {
            Prefs.setMenuColorIndex(this, Prefs.COLOR_GRAY);
            refreshMenuColorButtons();
        });
        refreshMenuColorButtons();
    }

    private void refreshMenuColorButtons() {
        int idx = Prefs.getMenuColorIndex(this);
        binding.btnMenuColorBlack.setAlpha(idx == Prefs.COLOR_BLACK ? 1f : 0.4f);
        binding.btnMenuColorWhite.setAlpha(idx == Prefs.COLOR_WHITE ? 1f : 0.4f);
        binding.btnMenuColorGray.setAlpha(idx == Prefs.COLOR_GRAY ? 1f : 0.4f);
    }

    private void refreshColorButtons() {
        int idx = Prefs.getRecallColorIndex(this);
        binding.btnColorBlack.setAlpha(idx == Prefs.COLOR_BLACK ? 1f : 0.4f);
        binding.btnColorWhite.setAlpha(idx == Prefs.COLOR_WHITE ? 1f : 0.4f);
        binding.btnColorGray.setAlpha(idx == Prefs.COLOR_GRAY ? 1f : 0.4f);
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
        binding.btnLeftHalfHide.setAlpha(leftHalf ? 1f : 0.4f);
        binding.btnLeftRecall.setAlpha(leftHalf ? 0.4f : 1f);
        boolean rightHalf = Prefs.getRightEdgeBehavior(this) == Prefs.EDGE_HALF_HIDE;
        binding.btnRightHalfHide.setAlpha(rightHalf ? 1f : 0.4f);
        binding.btnRightRecall.setAlpha(rightHalf ? 0.4f : 1f);
    }

    private void setupPanelSize() {
        binding.sliderPanelWidth.setValueFrom(Prefs.MIN_PANEL_WIDTH_DP);
        binding.sliderPanelWidth.setValueTo(Prefs.MAX_PANEL_WIDTH_DP);
        binding.sliderPanelWidth.setStepSize(1f);
        binding.sliderPanelWidth.setValue(Math.round(Prefs.getPanelWidthDp(this)));
        binding.sliderPanelWidth.addOnChangeListener((s, v, fromUser) -> {
            if (fromUser) Prefs.setPanelWidthDp(this, v);
        });

        binding.sliderPanelHeight.setValueFrom(Math.round(Prefs.MIN_PANEL_HEIGHT_PCT * 100f));
        binding.sliderPanelHeight.setValueTo(Math.round(Prefs.MAX_PANEL_HEIGHT_PCT * 100f));
        binding.sliderPanelHeight.setStepSize(1f);
        binding.sliderPanelHeight.setValue(Math.round(Prefs.getPanelHeightPct(this) * 100f));
        binding.sliderPanelHeight.addOnChangeListener((s, v, fromUser) -> {
            if (fromUser) Prefs.setPanelHeightPct(this, v / 100f);
        });
    }

    private void setupSliders() {
        binding.sliderSize.setValueFrom(Prefs.MIN_SIZE_DP);
        binding.sliderSize.setValueTo(Prefs.MAX_SIZE_DP);
        binding.sliderSize.setStepSize(1f);
        binding.sliderSize.setValue(Prefs.getSizeDp(this));
        binding.sliderSize.addOnChangeListener((slider, value, fromUser) -> {
            if (fromUser) Prefs.setSizeDp(this, value);
        });

        binding.sliderAlpha.setValueFrom(Prefs.MIN_ALPHA * 100f);
        binding.sliderAlpha.setValueTo(Prefs.MAX_ALPHA * 100f);
        binding.sliderAlpha.setStepSize(1f);
        binding.sliderAlpha.setValue(Prefs.getAlpha(this) * 100f);
        binding.sliderAlpha.addOnChangeListener((slider, value, fromUser) -> {
            if (fromUser) Prefs.setAlpha(this, value / 100f);
        });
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
        refreshColorButtons();
        refreshMenuColorButtons();
        refreshBallColor();
        refreshEdgeButtons();
        // 保险：已启用但服务没在跑（被杀/重装/开机漏启）时，打开应用即复活悬浮球
        if (Prefs.isEnabled(this) && !FloatBallService.isRunning()
                && Settings.canDrawOverlays(this)) {
            ContextCompat.startForegroundService(this,
                    new Intent(this, FloatBallService.class));
        }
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
