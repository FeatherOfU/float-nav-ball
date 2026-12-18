package top.saymzx.floatnavball;

import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;

/** #35 体感移动设置页：开启、三状态、水平校准、移动力度、方向校准。 */
public class TiltSettingsActivity extends AppCompatActivity {

    private static final long CAL_DURATION_MS = 1500L;

    private MaterialSwitch swEnable, swNormal, swEdge, swRecall, swFlipX, swFlipY;
    private Slider sliderStrength;
    private TextView textCalStatus;
    private MaterialButton btnCalibrate;
    private boolean updating = false;

    private SensorManager sensorManager;
    private Sensor rotationSensor;
    private boolean calibrating = false;
    private long calStartMs;
    private float calSumPitch, calSumRoll;
    private int calCount;
    private final float[] rotMatrix = new float[9];
    private final float[] orientation = new float[3];
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final SensorEventListener calListener = new SensorEventListener() {
        @Override public void onSensorChanged(SensorEvent e) {
            if (!calibrating || e.values == null || e.values.length < 4) return;
            SensorManager.getRotationMatrixFromVector(rotMatrix, e.values);
            SensorManager.getOrientation(rotMatrix, orientation);
            calSumPitch += (float) Math.toDegrees(orientation[1]);
            calSumRoll += (float) Math.toDegrees(orientation[2]);
            calCount++;
            if (System.currentTimeMillis() - calStartMs >= CAL_DURATION_MS) finishCalibration();
        }
        @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_tilt_settings);
        androidx.appcompat.app.ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.setTitle(R.string.tilt_title);
            ab.setDisplayHomeAsUpEnabled(true);
        }

        swEnable = findViewById(R.id.switchTilt);
        swNormal = findViewById(R.id.switchTiltNormal);
        swEdge = findViewById(R.id.switchTiltEdge);
        swRecall = findViewById(R.id.switchTiltRecall);
        swFlipX = findViewById(R.id.switchTiltFlipX);
        swFlipY = findViewById(R.id.switchTiltFlipY);
        sliderStrength = findViewById(R.id.sliderStrength);
        textCalStatus = findViewById(R.id.textCalStatus);
        btnCalibrate = findViewById(R.id.btnCalibrate);

        refresh();

        swEnable.setOnCheckedChangeListener((v, c) -> {
            if (updating) return;
            Prefs.setTiltEnabled(this, c);
            refresh();
        });
        swNormal.setOnCheckedChangeListener((v, c) -> {
            if (updating) return;
            Prefs.setTiltState(this, Prefs.KEY_TILT_NORMAL, c);
        });
        swEdge.setOnCheckedChangeListener((v, c) -> {
            if (updating) return;
            Prefs.setTiltState(this, Prefs.KEY_TILT_EDGE, c);
        });
        swRecall.setOnCheckedChangeListener((v, c) -> {
            if (updating) return;
            Prefs.setTiltState(this, Prefs.KEY_TILT_RECALL, c);
        });
        sliderStrength.addOnChangeListener((s, value, fromUser) -> {
            if (updating || !fromUser) return;
            Prefs.setTiltStrength(this, Math.round(value));
        });
        swFlipX.setOnCheckedChangeListener((v, c) -> {
            if (updating) return;
            Prefs.setTiltFlipX(this, c);
        });
        swFlipY.setOnCheckedChangeListener((v, c) -> {
            if (updating) return;
            Prefs.setTiltFlipY(this, c);
        });
        btnCalibrate.setOnClickListener(v -> startCalibration());
    }

    private void refresh() {
        updating = true;
        boolean enabled = Prefs.isTiltEnabled(this);
        swEnable.setChecked(enabled);
        swNormal.setChecked(Prefs.isTiltStateOn(this, Prefs.KEY_TILT_NORMAL));
        swEdge.setChecked(Prefs.isTiltStateOn(this, Prefs.KEY_TILT_EDGE));
        swRecall.setChecked(Prefs.isTiltStateOn(this, Prefs.KEY_TILT_RECALL));
        sliderStrength.setValue(Prefs.getTiltStrength(this));
        swFlipX.setChecked(Prefs.isTiltFlipX(this));
        swFlipY.setChecked(Prefs.isTiltFlipY(this));
        updateCalStatus();
        updating = false;
    }

    private void updateCalStatus() {
        if (Prefs.isTiltCalibrated(this)) {
            float[] c = Prefs.getTiltCalibration(this);
            textCalStatus.setText(getString(R.string.tilt_calibrated, c[0], c[1]));
        } else {
            textCalStatus.setText(R.string.tilt_not_calibrated);
        }
    }

    private void startCalibration() {
        if (sensorManager == null) {
            sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
        }
        rotationSensor = sensorManager != null
                ? sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) : null;
        if (rotationSensor == null) {
            textCalStatus.setText("此设备不支持旋转矢量传感器");
            return;
        }
        calibrating = true;
        calSumPitch = 0f;
        calSumRoll = 0f;
        calCount = 0;
        calStartMs = System.currentTimeMillis();
        btnCalibrate.setEnabled(false);
        textCalStatus.setText(R.string.tilt_calibrating);
        sensorManager.registerListener(calListener, rotationSensor, SensorManager.SENSOR_DELAY_GAME);
        handler.postDelayed(this::finishCalibration, CAL_DURATION_MS + 600);
    }

    private void finishCalibration() {
        if (!calibrating) return;
        calibrating = false;
        handler.removeCallbacksAndMessages(null);
        try { if (sensorManager != null) sensorManager.unregisterListener(calListener); }
        catch (Throwable ignored) { }
        if (calCount > 0) {
            float p = calSumPitch / calCount;
            float r = calSumRoll / calCount;
            Prefs.setTiltCalibration(this, p, r);
            textCalStatus.setText(getString(R.string.tilt_calibrated, p, r));
        } else {
            textCalStatus.setText(R.string.tilt_not_calibrated);
        }
        btnCalibrate.setEnabled(true);
    }

    @Override
    protected void onDestroy() {
        calibrating = false;
        handler.removeCallbacksAndMessages(null);
        try { if (sensorManager != null) sensorManager.unregisterListener(calListener); }
        catch (Throwable ignored) { }
        super.onDestroy();
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
