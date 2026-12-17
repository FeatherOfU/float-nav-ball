package top.saymzx.floatnavball;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

/** 首次安装引导：导航方式二选一，选好后才能进入主页授权。 */
public class OnboardingActivity extends AppCompatActivity {

    private LinearLayout cardMenu;
    private LinearLayout cardGesture;
    private Button btnEnter;
    private TextView hint;
    private int selected = -1; // -1 未选 / NAV_MODE_MENU / NAV_MODE_GESTURE

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 已完成引导则直接进主页（防止从 launcher 再次进入）
        if (Prefs.isOnboardingDone(this)) {
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }
        setContentView(R.layout.activity_onboarding);

        cardMenu = findViewById(R.id.cardMenu);
        cardGesture = findViewById(R.id.cardGesture);
        btnEnter = findViewById(R.id.btnEnter);
        hint = findViewById(R.id.hint);

        cardMenu.setOnClickListener(v -> select(Prefs.NAV_MODE_MENU));
        cardGesture.setOnClickListener(v -> select(Prefs.NAV_MODE_GESTURE));

        btnEnter.setOnClickListener(v -> {
            if (selected < 0) return;
            Prefs.setNavMode(this, selected);
            Prefs.setOnboardingDone(this);
            startActivity(new Intent(this, MainActivity.class));
            finish();
        });
    }

    private void select(int mode) {
        selected = mode;
        cardMenu.setSelected(mode == Prefs.NAV_MODE_MENU);
        cardGesture.setSelected(mode == Prefs.NAV_MODE_GESTURE);
        btnEnter.setEnabled(true);
        hint.setVisibility(View.GONE);
    }
}
