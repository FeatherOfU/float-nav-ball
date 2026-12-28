package top.saymzx.floatnavball;

import android.content.Intent;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

/** 实验室：传感器体感玩法入口（甩动召唤球 / 双击背面换边）。 */
public class LabActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_lab);
        androidx.appcompat.app.ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.setTitle(R.string.lab_title);
            ab.setDisplayHomeAsUpEnabled(true);
        }
        findViewById(R.id.rowShake).setOnClickListener(v ->
                startActivity(new Intent(this, ShakeSettingsActivity.class)));
        findViewById(R.id.rowBackTap).setOnClickListener(v ->
                startActivity(new Intent(this, BackTapSettingsActivity.class)));
        findViewById(R.id.rowTilt).setOnClickListener(v ->
                startActivity(new Intent(this, TiltSettingsActivity.class)));
        findViewById(R.id.rowRecord).setOnClickListener(v ->
                startActivity(new Intent(this, RecordSettingsActivity.class)));
        findViewById(R.id.rowWorkbench).setOnClickListener(v ->
                startActivity(new Intent(this, WorkbenchSettingsActivity.class)));
        findViewById(R.id.rowForceRotate).setOnClickListener(v ->
                startActivity(new Intent(this, ForceRotateSettingsActivity.class)));
        findViewById(R.id.rowMacro).setOnClickListener(v ->
                startActivity(new Intent(this, MacroActivity.class)));
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
