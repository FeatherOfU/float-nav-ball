package top.saymzx.floatnavball;

import android.os.Bundle;
import android.widget.RadioGroup;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;

import top.saymzx.floatnavball.view.TargetPickerView;

/** #29 甩动召唤球 设置页。 */
public class ShakeSettingsActivity extends AppCompatActivity {

    private MaterialSwitch swEnable, swNormal, swEdge, swRecall;
    private RadioGroup radioMode;
    private Slider sliderSensitivity, sliderElasticity, sliderSettle;
    private TargetPickerView targetPicker;
    private MaterialSwitch swFlipX, swFlipY;
    private boolean updating = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_shake_settings);
        androidx.appcompat.app.ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.setTitle(R.string.shake_title);
            ab.setDisplayHomeAsUpEnabled(true);
        }

        swEnable = findViewById(R.id.switchShake);
        swNormal = findViewById(R.id.switchNormal);
        swEdge = findViewById(R.id.switchEdge);
        swRecall = findViewById(R.id.switchRecall);
        radioMode = findViewById(R.id.radioMode);
        sliderSensitivity = findViewById(R.id.sliderSensitivity);
        sliderElasticity = findViewById(R.id.sliderElasticity);
        sliderSettle = findViewById(R.id.sliderSettle);
        targetPicker = findViewById(R.id.targetPicker);
        targetPicker.setListener((rx, ry) -> {
            if (updating) return;
            Prefs.setShakeTarget(this, rx, ry);
        });
        swFlipX = findViewById(R.id.switchFlipX);
        swFlipY = findViewById(R.id.switchFlipY);

        refresh();

        swEnable.setOnCheckedChangeListener((v, c) -> {
            if (updating) return;
            Prefs.setShakeEnabled(this, c);
            refresh();
        });
        swNormal.setOnCheckedChangeListener((v, c) -> {
            if (updating) return;
            Prefs.setShakeState(this, Prefs.KEY_SHAKE_NORMAL, c);
        });
        swEdge.setOnCheckedChangeListener((v, c) -> {
            if (updating) return;
            Prefs.setShakeState(this, Prefs.KEY_SHAKE_EDGE, c);
        });
        swRecall.setOnCheckedChangeListener((v, c) -> {
            if (updating) return;
            Prefs.setShakeState(this, Prefs.KEY_SHAKE_RECALL, c);
        });
        radioMode.setOnCheckedChangeListener((g, id) -> {
            if (updating) return;
            if (id == R.id.radioDirection) Prefs.setShakeMode(this, Prefs.SHAKE_MODE_DIRECTION);
            else Prefs.setShakeMode(this, Prefs.SHAKE_MODE_SUMMON);
            targetPicker.setPickEnabled(Prefs.getShakeMode(this) == Prefs.SHAKE_MODE_SUMMON);
        });
        sliderSensitivity.addOnChangeListener((s, value, fromUser) -> {
            if (updating || !fromUser) return;
            Prefs.setShakeSensitivity(this, Math.round(value));
        });
        sliderElasticity.addOnChangeListener((s, value, fromUser) -> {
            if (updating || !fromUser) return;
            Prefs.setShakeElasticity(this, Math.round(value));
        });
        sliderSettle.addOnChangeListener((s, value, fromUser) -> {
            if (updating || !fromUser) return;
            Prefs.setShakeSettleMs(this, Math.round(value));
        });
        swFlipX.setOnCheckedChangeListener((v, c) -> {
            if (updating) return;
            Prefs.setShakeFlipX(this, c);
        });
        swFlipY.setOnCheckedChangeListener((v, c) -> {
            if (updating) return;
            Prefs.setShakeFlipY(this, c);
        });
    }

    private void refresh() {
        updating = true;
        boolean enabled = Prefs.isShakeEnabled(this);
        swEnable.setChecked(enabled);
        swNormal.setChecked(Prefs.isShakeStateOn(this, Prefs.KEY_SHAKE_NORMAL));
        swEdge.setChecked(Prefs.isShakeStateOn(this, Prefs.KEY_SHAKE_EDGE));
        swRecall.setChecked(Prefs.isShakeStateOn(this, Prefs.KEY_SHAKE_RECALL));
        if (Prefs.getShakeMode(this) == Prefs.SHAKE_MODE_DIRECTION) {
            radioMode.check(R.id.radioDirection);
        } else {
            radioMode.check(R.id.radioSummon);
        }
        sliderSensitivity.setValue(Prefs.getShakeSensitivity(this));
        sliderElasticity.setValue(Prefs.getShakeElasticity(this));
        sliderSettle.setValue(Prefs.getShakeSettleMs(this));
        float[] t = Prefs.getShakeTarget(this);
        targetPicker.setTarget(t[0], t[1]);
        targetPicker.setPickEnabled(Prefs.getShakeMode(this) == Prefs.SHAKE_MODE_SUMMON);
        swFlipX.setChecked(Prefs.isShakeFlipX(this));
        swFlipY.setChecked(Prefs.isShakeFlipY(this));
        updating = false;
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
