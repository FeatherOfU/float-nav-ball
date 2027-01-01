package top.saymzx.floatnavball;

import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.ArrayList;
import java.util.List;

/**
 * 分屏工作台（实验室）设置页：开关决定侧面板是否显示「分屏工作台」入口；
 * v139 加工作台预设卡片：点行直接带预设打开工作台；行尾三图标编辑/重命名/删除（主人裁，废长按菜单）；
 * 「新建」为 + 图标（跟全局图标风格），走多选弹窗选应用 + 命名（上限 {@link Prefs#WB_PRESET_MAX}）。
 */
public class WorkbenchSettingsActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_workbench_settings);
        androidx.appcompat.app.ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.setTitle(R.string.lab_workbench);
            ab.setDisplayHomeAsUpEnabled(true);
        }
        MaterialSwitch sw = findViewById(R.id.switchWorkbench);
        sw.setChecked(Prefs.isWorkbenchEntryEnabled(this));
        sw.setOnCheckedChangeListener((v, c) ->
                Prefs.setWorkbenchEntryEnabled(this, c));
        ImageButton newBtn = findViewById(R.id.wbPresetNew);
        newBtn.setImageResource(IconSet.resolve(this, "add"));
        newBtn.setColorFilter(Night.ink(this));
        newBtn.setOnClickListener(v -> newPreset());
        rebuildPresetList();
    }

    @Override
    protected void onResume() {
        super.onResume();
        rebuildPresetList(); // 工作台里存了预设回来要见
    }

    // ---- 预设列表 ----

    private void rebuildPresetList() {
        LinearLayout list = findViewById(R.id.wbPresetList);
        list.removeAllViews();
        List<Prefs.WbPreset> presets = Prefs.getWorkbenchPresets(this);
        findViewById(R.id.wbPresetEmpty).setVisibility(presets.isEmpty() ? View.VISIBLE : View.GONE);
        for (int i = 0; i < presets.size(); i++) {
            list.addView(makePresetRow(presets.get(i), i));
        }
    }

    /** 行 = 名字 + 图标行；点行 = 打开，长按 = 菜单。 */
    private View makePresetRow(final Prefs.WbPreset p, final int idx) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));

        TextView name = new TextView(this);
        name.setText(p.name);
        name.setTextSize(15f);
        name.setTextColor(Night.ink(this));
        name.setSingleLine(true);
        name.setPadding(dp(2), dp(4), dp(8), dp(4));
        // 名字不拉伸：点名字本身才触发重命名，空白留给「点行打开」
        row.addView(name, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        View spacer = new View(this);
        // 显式高 0 + weight 字段：三参构造语义实测会炸高度（v147 spacer 撑满行、卡片空半屏，主人实机抓）
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, 0);
        slp.weight = 1f;
        row.addView(spacer, slp);

        LinearLayout icons = new LinearLayout(this);
        icons.setOrientation(LinearLayout.HORIZONTAL);
        icons.setGravity(Gravity.CENTER_VERTICAL);
        for (String pkg : p.pkgs) {
            ImageView iv = new ImageView(this);
            int s = dp(26);
            iv.setLayoutParams(new LinearLayout.LayoutParams(s, s));
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) iv.getLayoutParams();
            lp.setMargins(dp(3), 0, 0, 0);
            try {
                iv.setImageDrawable(getPackageManager().getApplicationIcon(pkg));
            } catch (Throwable t) {
                iv.setImageResource(R.drawable.ic_launcher);
                iv.setAlpha(0.35f);
            }
            icons.addView(iv);
        }
        row.addView(icons);

        // 行尾两图标（主人裁 v147）：编辑（铅笔，废六点阵）/ 删除；重命名改点名字触发
        row.addView(rowIcon(this, "edit", Night.sub(this), v -> editPreset(p, idx)));
        row.addView(rowIcon(this, "delete", Night.sub(this), v -> deletePreset(p.name, idx)));
        name.setOnClickListener(v -> renamePreset(p.name, idx));
        row.setOnClickListener(v -> openPreset(p));
        return row;
    }

    /** 行尾小图标按钮：22dp、边距 6dp、tint 指定色。 */
    private ImageView rowIcon(android.content.Context ctx, String iconKey, int tint,
                              View.OnClickListener onClick) {
        ImageView iv = new ImageView(ctx);
        int s = dp(22);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
        lp.setMargins(dp(6), 0, 0, 0);
        iv.setLayoutParams(lp);
        iv.setImageResource(IconSet.resolve(ctx, iconKey));
        iv.setColorFilter(tint);
        iv.setOnClickListener(onClick);
        return iv;
    }

    private void renamePreset(final String oldName, final int idx) {
        WorkbenchPresetEditDialog.showNameDialog(this, getString(R.string.wb_preset_name_title),
                oldName, newName -> {
                    List<Prefs.WbPreset> all = Prefs.getWorkbenchPresets(this);
                    if (idx < all.size()) {
                        all.get(idx).name = newName;
                        Prefs.setWorkbenchPresets(this, all);
                    }
                    rebuildPresetList();
                });
    }

    private void editPreset(final Prefs.WbPreset p, final int idx) {
        WorkbenchPresetEditDialog.show(this, p.name, new ArrayList<>(p.pkgs), newPkgs -> {
            List<Prefs.WbPreset> all = Prefs.getWorkbenchPresets(this);
            if (idx < all.size()) {
                all.get(idx).pkgs.clear();
                all.get(idx).pkgs.addAll(newPkgs);
                Prefs.setWorkbenchPresets(this, all);
            }
            rebuildPresetList();
        });
    }

    private void deletePreset(final String name, final int idx) {
        new android.app.AlertDialog.Builder(this)
                .setMessage(getString(R.string.wb_preset_delete_confirm, name))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.wb_preset_menu_delete, (d, w) -> {
                    List<Prefs.WbPreset> all = Prefs.getWorkbenchPresets(this);
                    if (idx < all.size()) {
                        all.remove(idx);
                        Prefs.setWorkbenchPresets(this, all);
                    }
                    rebuildPresetList();
                })
                .show();
    }

    // ---- 新建 / 打开 ----

    private void newPreset() {
        List<Prefs.WbPreset> all = Prefs.getWorkbenchPresets(this);
        if (all.size() >= Prefs.WB_PRESET_MAX) {
            Toast.makeText(this, getString(R.string.wb_preset_cap_full, Prefs.WB_PRESET_MAX),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        WorkbenchPickDialog.show(this, getString(R.string.wb_pick_title),
                FloatBallService.loadLaunchableApps(this), java.util.Collections.emptyList(),
                4, getString(R.string.wb_cap_full, 4),
                pkgs -> WorkbenchPresetEditDialog.showNameDialog(this,
                        getString(R.string.wb_preset_name_title),
                        getString(R.string.wb_preset_default_name, all.size() + 1),
                        name -> {
                            Prefs.WbPreset np = new Prefs.WbPreset(name);
                            np.pkgs.addAll(pkgs);
                            all.add(np);
                            Prefs.setWorkbenchPresets(this, all);
                            rebuildPresetList();
                        }));
    }

    /** 点行打开：走统一链路（Shizuku 检查 + 卸载跳过 + 带组合进工作台）。 */
    private void openPreset(Prefs.WbPreset p) {
        WorkbenchPresetEditDialog.openWbPreset(this, p.pkgs);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
