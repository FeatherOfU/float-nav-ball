package top.saymzx.floatnavball;

import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.materialswitch.MaterialSwitch;

/** 分屏打开（实验室）设置页：开关决定长按面板应用时弹窗里是否显示「分屏打开」。 */
public class SplitSettingsActivity extends AppCompatActivity {

    private MaterialSwitch swSplit;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_split_settings);
        androidx.appcompat.app.ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.setTitle(R.string.lab_split);
            ab.setDisplayHomeAsUpEnabled(true);
        }
        swSplit = findViewById(R.id.switchSplit);
        swSplit.setChecked(Prefs.isPanelSplitEnabled(this));
        swSplit.setOnCheckedChangeListener((v, c) ->
                Prefs.setPanelSplitEnabled(this, c));
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
