package top.saymzx.floatnavball;

import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.materialswitch.MaterialSwitch;

/** 强制旋转（实验室）设置页：开关决定动作库是否出现「强制旋转」动作。 */
public class ForceRotateSettingsActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_force_rotate_settings);
        androidx.appcompat.app.ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.setTitle(R.string.lab_force_rotate);
            ab.setDisplayHomeAsUpEnabled(true);
        }
        MaterialSwitch sw = findViewById(R.id.switchForceRotate);
        sw.setChecked(Prefs.isForceRotateEntryEnabled(this));
        sw.setOnCheckedChangeListener((v, c) ->
                Prefs.setForceRotateEntryEnabled(this, c));
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}