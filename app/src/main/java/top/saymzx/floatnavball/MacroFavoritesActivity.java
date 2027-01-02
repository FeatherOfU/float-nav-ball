package top.saymzx.floatnavball;

import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** v201 操作收藏夹页：看收藏（宏/组合）、加/移收藏；点行弹运行确认浮窗（同球菜单入口）。 */
public class MacroFavoritesActivity extends AppCompatActivity {

    private LinearLayout list;
    private TextView favCount;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_macro_favs);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(R.string.macro_fav_title);
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        list = findViewById(R.id.favList);
        favCount = findViewById(R.id.favCount);
        android.widget.ImageView add = findViewById(R.id.btnFavAdd);
        add.setImageDrawable(androidx.core.content.ContextCompat.getDrawable(this, IconSet.resolve(this, "add")));
        add.setColorFilter(0xFFFFFFFF);
        add.setBackground(roundBg(Night.selFill(this), 28, 0));
        add.setOnClickListener(v -> openAddPicker());
        refresh();
    }

    @Override
    public boolean onOptionsItemSelected(android.view.MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void refresh() {
        list.removeAllViews();
        List<MacroFavs.Fav> favs = MacroFavs.list(this);
        // v211：页头统计行——空态提示也走页头，列表区不再塞空态文字
        int m = 0, g = 0;
        for (MacroFavs.Fav f : favs) {
            if (MacroFavs.KIND_GROUP.equals(f.kind)) g++; else m++;
        }
        if (favs.isEmpty()) {
            favCount.setText(R.string.macro_fav_empty);
            return;
        }
        favCount.setText(getString(R.string.macro_fav_head, m, g, favs.size()));
        for (MacroFavs.Fav f : favs) list.addView(buildRow(f));
    }

    private View buildRow(final MacroFavs.Fav f) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(10), dp(4), dp(10));

        boolean g = MacroFavs.KIND_GROUP.equals(f.kind);
        TextView badge = new TextView(this);
        badge.setText(g ? "▣" : "▤");
        badge.setTextSize(15f);
        badge.setTextColor(0xFFFFFFFF);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(roundBg(g ? 0xFF2E8B6B : Night.selFill(this), 9, 0));
        badge.setLayoutParams(new LinearLayout.LayoutParams(dp(30), dp(30)));
        row.addView(badge);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        blp.setMargins(dp(10), 0, 0, 0);
        row.addView(body, blp);
        TextView name = new TextView(this);
        name.setText(f.name);
        name.setTextSize(14f);
        name.setTextColor(f.src != null ? Night.ink(this) : Night.ter(this));
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        body.addView(name);
        String sub = subText(f);
        if (!sub.isEmpty()) {
            TextView st = new TextView(this);
            st.setText(sub);
            st.setTextSize(11f);
            st.setTextColor(Night.ter(this));
            st.setPadding(0, dp(2), 0, 0);
            body.addView(st);
        }

        TextView del = new TextView(this);
        del.setText(R.string.macro_fav_remove);
        del.setTextSize(13f);
        del.setTextColor(0xFFC8473B);
        del.setPadding(dp(10), dp(6), dp(10), dp(6));
        del.setOnClickListener(v -> {
            MacroFavs.remove(this, f.kind, f.id);
            refresh();
        });
        row.addView(del);

        // 点行 = 弹运行确认浮窗（宏直接跑要确认，组合带 g: 前缀同球菜单）
        row.setOnClickListener(v -> {
            Intent i = new Intent(this, FloatBallService.class);
            i.setAction(FloatBallService.ACTION_MACRO_RUN_CONFIRM);
            i.putExtra(FloatBallService.EXTRA_MACRO_ID, g ? "g:" + f.id : f.id);
            startService(i);
        });
        return row;
    }

    private String subText(MacroFavs.Fav f) {
        if (f.src == null) return "";
        if (MacroFavs.KIND_GROUP.equals(f.kind)) {
            JSONArray steps = f.src.optJSONArray("steps");
            return getString(R.string.macro_group_step_count, steps == null ? 0 : steps.length());
        }
        JSONArray arr = f.src.optJSONArray("strokes");
        return (arr == null ? 0 : arr.length()) + " 触点 · "
                + Math.round(f.src.optLong("dur", 0) / 1000f) + " 秒";
    }

    /** 加收藏选择器：宏和组合混排，名字带类型前缀区分。 */
    private void openAddPicker() {
        List<String> labels = new ArrayList<>();
        final List<String[]> picks = new ArrayList<>();
        for (JSONObject m : MacroStore.list(this)) {
            labels.add(getString(R.string.macro_group_step_macro, MacroStore.name(m)));
            picks.add(new String[]{MacroFavs.KIND_MACRO, m.optString("id")});
        }
        for (JSONObject g : MacroStore.listGroups(this)) {
            labels.add(getString(R.string.macro_group_step_group, MacroStore.name(g)));
            picks.add(new String[]{MacroFavs.KIND_GROUP, g.optString("id")});
        }
        if (labels.isEmpty()) {
            Toast.makeText(this, R.string.macro_none, Toast.LENGTH_SHORT).show();
            return;
        }
        androidx.appcompat.app.AlertDialog favDlg = new AlertDialog.Builder(this).setTitle(R.string.macro_fav_add)
                .setItems(labels.toArray(new String[0]), (d, w) -> {
                    String[] p = picks.get(w);
                    MacroFavs.add(this, p[0], p[1]);
                    Toast.makeText(this, R.string.macro_fav_added, Toast.LENGTH_SHORT).show();
                    refresh();
                })
                .setNegativeButton(R.string.macro_cancel, null)
                .create();
        WorkbenchPresetEditDialog.roundWindow(favDlg); // 圆角窗
        favDlg.show();
    }

    private GradientDrawable roundBg(int color, float radiusDp, int strokeColor) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(1) * radiusDp);
        if (strokeColor != 0) bg.setStroke(Math.max(1, dp(1)), strokeColor);
        return bg;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
