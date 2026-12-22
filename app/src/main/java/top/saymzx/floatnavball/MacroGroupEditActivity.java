package top.saymzx.floatnavball;

import android.app.AlertDialog;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** #24 组合编辑：有序步骤（宏 / 系统动作）+ 每步间隔 + 组的循环设置。 */
public class MacroGroupEditActivity extends AppCompatActivity {

    private EditText nameEt, repeatEt, intervalEt;
    private LinearLayout stepsBox;
    private final List<JSONObject> steps = new ArrayList<>();
    private final List<EditText> gapFields = new ArrayList<>();
    private String groupId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_macro_group_edit);
        androidx.appcompat.app.ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.setTitle(R.string.macro_group_title);
            ab.setDisplayHomeAsUpEnabled(true);
        }
        nameEt = findViewById(R.id.groupName);
        repeatEt = findViewById(R.id.groupRepeat);
        intervalEt = findViewById(R.id.groupInterval);
        stepsBox = findViewById(R.id.groupSteps);
        groupId = getIntent().getStringExtra("groupId");

        int repeat = 1;
        long interval = 300;
        String name = "";
        if (groupId != null) {
            JSONObject g = MacroStore.getGroup(this, groupId);
            if (g != null) {
                name = MacroStore.name(g);
                repeat = MacroStore.repeat(g);
                interval = MacroStore.interval(g);
                JSONArray arr = g.optJSONArray("steps");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject st = arr.optJSONObject(i);
                        if (st != null) steps.add(st);
                    }
                }
            }
        }
        nameEt.setText(name);
        repeatEt.setText(String.valueOf(repeat));
        intervalEt.setText(String.valueOf(interval));

        findViewById(R.id.btnAddMacroStep).setOnClickListener(v -> pickMacro());
        findViewById(R.id.btnAddActionStep).setOnClickListener(v -> pickAction());
        findViewById(R.id.btnGroupSave).setOnClickListener(v -> save());
        renderSteps();
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private void pickMacro() {
        final List<JSONObject> ms = MacroStore.list(this);
        if (ms.isEmpty()) {
            Toast.makeText(this, R.string.macro_none, Toast.LENGTH_SHORT).show();
            return;
        }
        final String[] labels = new String[ms.size()];
        for (int i = 0; i < ms.size(); i++) labels[i] = MacroStore.name(ms.get(i));
        new AlertDialog.Builder(this)
                .setTitle(R.string.macro_group_add_macro)
                .setItems(labels, (d, w) -> {
                    try {
                        JSONObject st = new JSONObject();
                        st.put("type", "macro");
                        st.put("macro", ms.get(w).optString("id"));
                        st.put("gap", 300);
                        steps.add(st);
                        renderSteps();
                    } catch (Throwable ignored) {}
                })
                .setNegativeButton(R.string.macro_cancel, null)
                .show();
    }

    private void pickAction() {
        final List<ActionRegistry.Action> acts = new ArrayList<>();
        for (ActionRegistry.Action a : ActionRegistry.availableActions(this)) {
            if (a.system) acts.add(a);
        }
        final String[] labels = new String[acts.size()];
        for (int i = 0; i < acts.size(); i++) labels[i] = getString(acts.get(i).nameRes);
        new AlertDialog.Builder(this)
                .setTitle(R.string.macro_group_add_action)
                .setItems(labels, (d, w) -> {
                    try {
                        JSONObject st = new JSONObject();
                        st.put("type", "action");
                        st.put("binding", acts.get(w).id);
                        st.put("gap", 300);
                        steps.add(st);
                        renderSteps();
                    } catch (Throwable ignored) {}
                })
                .setNegativeButton(R.string.macro_cancel, null)
                .show();
    }

    private String stepLabel(JSONObject st) {
        if ("action".equals(st.optString("type", "macro"))) {
            return getString(R.string.macro_group_step_action,
                    ActionRegistry.name(this, st.optString("binding", "")));
        }
        JSONObject m = MacroStore.get(this, st.optString("macro", ""));
        return getString(R.string.macro_group_step_macro,
                m == null ? getString(R.string.macro_group_deleted_macro) : MacroStore.name(m));
    }

    private void renderSteps() {
        stepsBox.removeAllViews();
        gapFields.clear();
        if (steps.isEmpty()) {
            TextView tv = new TextView(this);
            tv.setText(R.string.macro_group_empty);
            tv.setTextColor(0xFF9AA0A8);
            tv.setPadding(dp(4), dp(8), dp(4), dp(8));
            stepsBox.addView(tv);
            return;
        }
        for (int i = 0; i < steps.size(); i++) {
            final int idx = i;
            final JSONObject st = steps.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);

            TextView label = new TextView(this);
            label.setText((i + 1) + ". " + stepLabel(st));
            label.setTextSize(14f);
            label.setTextColor(0xFF1C1E23);
            label.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(label);

            EditText gap = new EditText(this);
            gap.setInputType(InputType.TYPE_CLASS_NUMBER);
            gap.setText(String.valueOf(st.optLong("gap", 0)));
            gap.setHint(R.string.macro_group_gap_hint);
            gap.setTextSize(13f);
            gap.setLayoutParams(new LinearLayout.LayoutParams(dp(72),
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            row.addView(gap);
            gapFields.add(gap);

            Button up = new Button(this);
            up.setText("↑");
            up.setOnClickListener(v -> {
                if (idx > 0) {
                    JSONObject t = steps.get(idx - 1);
                    steps.set(idx - 1, steps.get(idx));
                    steps.set(idx, t);
                    renderSteps();
                }
            });
            row.addView(up);
            Button down = new Button(this);
            down.setText("↓");
            down.setOnClickListener(v -> {
                if (idx < steps.size() - 1) {
                    JSONObject t = steps.get(idx + 1);
                    steps.set(idx + 1, steps.get(idx));
                    steps.set(idx, t);
                    renderSteps();
                }
            });
            row.addView(down);
            Button rm = new Button(this);
            rm.setText("✕");
            rm.setOnClickListener(v -> {
                steps.remove(idx);
                renderSteps();
            });
            row.addView(rm);
            stepsBox.addView(row);
        }
    }

    private void save() {
        try {
            for (int i = 0; i < steps.size() && i < gapFields.size(); i++) {
                long gap = 0;
                try {
                    gap = Long.parseLong(gapFields.get(i).getText().toString().trim());
                } catch (Throwable ignored) {}
                steps.get(i).put("gap", Math.max(0, gap));
            }
            String name = nameEt.getText().toString().trim();
            if (name.isEmpty()) name = "组合 " + (MacroStore.listGroups(this).size() + 1);
            int repeat = 1;
            try { repeat = Math.max(0, Integer.parseInt(repeatEt.getText().toString().trim())); } catch (Throwable ignored) {}
            long interval = 300;
            try { interval = Math.max(0, Long.parseLong(intervalEt.getText().toString().trim())); } catch (Throwable ignored) {}
            JSONObject g = new JSONObject();
            boolean isNew = groupId == null;
            if (isNew) groupId = "g" + System.currentTimeMillis();
            g.put("id", groupId);
            g.put("name", name);
            g.put("repeat", repeat);
            g.put("interval", interval);
            JSONArray arr = new JSONArray();
            for (JSONObject st : steps) arr.put(st);
            g.put("steps", arr);
            if (isNew) MacroStore.addGroup(this, g);
            else MacroStore.updateGroup(this, g);
            finish();
        } catch (Throwable t) {
            Toast.makeText(this, String.valueOf(t.getMessage()), Toast.LENGTH_LONG).show();
        }
    }
}
