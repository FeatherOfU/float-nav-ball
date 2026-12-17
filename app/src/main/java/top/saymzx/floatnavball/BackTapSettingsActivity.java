package top.saymzx.floatnavball;

import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.materialswitch.MaterialSwitch;

/** 双击背面换边 独立设置页。 */
public class BackTapSettingsActivity extends AppCompatActivity {

    private MaterialSwitch swDoubleTap;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_back_tap_settings);
        androidx.appcompat.app.ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.setTitle(R.string.lab_backtap);
            ab.setDisplayHomeAsUpEnabled(true);
        }
        swDoubleTap = findViewById(R.id.switchDoubleTap);
        swDoubleTap.setChecked(Prefs.isDoubleTapBackEnabled(this));
        swDoubleTap.setOnCheckedChangeListener((v, c) ->
                Prefs.setDoubleTapBackEnabled(this, c));
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
