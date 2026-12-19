package top.saymzx.floatnavball;

import android.os.Bundle;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;

/**
 * 录屏设置（实验室）：三选一路线（未选择 / Shizuku 无感 / 常规 MediaProjection）。
 * 选了路线才把录屏动作加入动作库；Shizuku 路线需先授权。
 */
public class RecordSettingsActivity extends AppCompatActivity {

    private static final int REQ_SHIZUKU = 2001;

    private MaterialButton btnNone, btnShizuku, btnNormal, btnGrant;
    private TextView shizukuStatus;

    private final rikka.shizuku.Shizuku.OnRequestPermissionResultListener permListener =
            (requestCode, grantResult) -> {
                if (requestCode == REQ_SHIZUKU) {
                    refresh();
                    if (grantResult == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        Toast.makeText(this, R.string.record_shizuku_granted, Toast.LENGTH_SHORT).show();
                    }
                }
            };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_record_settings);
        androidx.appcompat.app.ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.setTitle(R.string.record_title);
            ab.setDisplayHomeAsUpEnabled(true);
        }
        btnNone = findViewById(R.id.btnRouteNone);
        btnShizuku = findViewById(R.id.btnRouteShizuku);
        btnNormal = findViewById(R.id.btnRouteNormal);
        btnGrant = findViewById(R.id.btnGrantShizuku);
        shizukuStatus = findViewById(R.id.shizukuStatus);

        btnNone.setOnClickListener(v -> {
            Prefs.setRecordRoute(this, Prefs.RECORD_ROUTE_NONE);
            refresh();
        });
        btnShizuku.setOnClickListener(v -> {
            if (!shizukuReady()) {
                Toast.makeText(this, R.string.record_shizuku_unavailable_hint, Toast.LENGTH_LONG).show();
                return;
            }
            Prefs.setRecordRoute(this, Prefs.RECORD_ROUTE_SHIZUKU);
            refresh();
        });
        btnNormal.setOnClickListener(v -> {
            Prefs.setRecordRoute(this, Prefs.RECORD_ROUTE_NORMAL);
            refresh();
        });
        btnGrant.setOnClickListener(v -> {
            try {
                rikka.shizuku.Shizuku.requestPermission(REQ_SHIZUKU);
            } catch (Throwable t) {
                Toast.makeText(this, R.string.record_shizuku_unavailable_hint, Toast.LENGTH_LONG).show();
            }
        });

        rikka.shizuku.Shizuku.addRequestPermissionResultListener(permListener);
        refresh();
    }

    @Override
    protected void onDestroy() {
        try { rikka.shizuku.Shizuku.removeRequestPermissionResultListener(permListener); } catch (Throwable ignored) {}
        super.onDestroy();
    }

    /** Shizuku 服务在跑且已授权本应用。 */
    private boolean shizukuReady() {
        try {
            if (!rikka.shizuku.Shizuku.pingBinder()) return false;
            return rikka.shizuku.Shizuku.checkSelfPermission()
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private void refresh() {
        int route = Prefs.getRecordRoute(this);
        boolean shizukuService = false;
        boolean shizukuGranted = false;
        try {
            shizukuService = rikka.shizuku.Shizuku.pingBinder();
            shizukuGranted = shizukuService && rikka.shizuku.Shizuku.checkSelfPermission()
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {}

        // 高亮当前路线：选中=填充主色+白字，未选=透明填充+正常字色
        applySelected(btnNone, route == Prefs.RECORD_ROUTE_NONE);
        applySelected(btnShizuku, route == Prefs.RECORD_ROUTE_SHIZUKU);
        applySelected(btnNormal, route == Prefs.RECORD_ROUTE_NORMAL);

        if (!shizukuService) {
            shizukuStatus.setText(R.string.record_shizuku_not_installed);
            btnGrant.setVisibility(android.view.View.GONE);
            btnShizuku.setEnabled(false);
        } else if (!shizukuGranted) {
            shizukuStatus.setText(R.string.record_shizuku_need_grant);
            btnGrant.setVisibility(android.view.View.VISIBLE);
            btnShizuku.setEnabled(false);
        } else {
            shizukuStatus.setText(R.string.record_shizuku_ready);
            btnGrant.setVisibility(android.view.View.GONE);
            btnShizuku.setEnabled(true);
        }
    }

    /** 选中态：填充主色+白字；未选：透明填充+正常字色。 */
    private void applySelected(MaterialButton b, boolean selected) {
        android.content.res.ColorStateList bg = android.content.res.ColorStateList.valueOf(
                selected ? androidx.core.content.ContextCompat.getColor(this, R.color.primary)
                         : android.graphics.Color.TRANSPARENT);
        b.setBackgroundTintList(bg);
        b.setTextColor(selected
                ? androidx.core.content.ContextCompat.getColor(this, R.color.on_primary)
                : androidx.core.content.ContextCompat.getColor(this, R.color.text_primary));
        // 选中时去掉描边，未选时保留描边
        b.setStrokeColor(android.content.res.ColorStateList.valueOf(
                selected ? android.graphics.Color.TRANSPARENT
                         : androidx.core.content.ContextCompat.getColor(this, R.color.text_tertiary)));
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
