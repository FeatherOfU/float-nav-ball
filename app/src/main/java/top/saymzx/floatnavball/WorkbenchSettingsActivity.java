package top.saymzx.floatnavball;

import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.materialswitch.MaterialSwitch;

/** 分屏工作台（实验室）设置页：开关决定侧面板是否显示「分屏工作台」入口。 */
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
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}