package top.saymzx.floatnavball;

import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import top.saymzx.floatnavball.databinding.ActivityGestureCustomBinding;

/** 手势自定义页：为 7 个手势分别绑定动作，调节蓄力时长。 */
public class GestureCustomActivity extends AppCompatActivity {

    private ActivityGestureCustomBinding binding;

    private static final String[] GESTURE_KEYS = {
            Prefs.KEY_GESTURE_SINGLE, Prefs.KEY_GESTURE_DOUBLE,
            Prefs.KEY_GESTURE_UP, Prefs.KEY_GESTURE_DOWN,
            Prefs.KEY_GESTURE_LEFT, Prefs.KEY_GESTURE_RIGHT,
            Prefs.KEY_GESTURE_NO_MOVE
    };
    private static final int[] GESTURE_LABELS = {
            R.string.gesture_single, R.string.gesture_double,
            R.string.gesture_up, R.string.gesture_down,
            R.string.gesture_left, R.string.gesture_right,
            R.string.gesture_no_move
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityGestureCustomBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        setTitle(R.string.gesture_custom_title);

        buildRows();

        binding.sliderHold.setValueFrom(Prefs.MIN_HOLD_MS);
        binding.sliderHold.setValueTo(Prefs.MAX_HOLD_MS);
        binding.sliderHold.setStepSize(10f);
        binding.sliderHold.setValue(Prefs.getHoldDurationMs(this));
        binding.sliderHold.addOnChangeListener((s, v, fromUser) -> {
            if (fromUser) Prefs.setHoldDurationMs(this, Math.round(v));
        });

        binding.btnResetGesture.setOnClickListener(v -> {
            Prefs.resetGestureActions(this);
            Prefs.setHoldDurationMs(this, Prefs.DEFAULT_HOLD_MS);
            binding.sliderHold.setValue(Prefs.DEFAULT_HOLD_MS);
            buildRows();
            Toast.makeText(this, R.string.gesture_reset_done, Toast.LENGTH_SHORT).show();
        });
    }

    private void buildRows() {
        LinearLayout root = binding.gestureRows;
        root.removeAllViews();
        for (int i = 0; i < GESTURE_KEYS.length; i++) {
            final String key = GESTURE_KEYS[i];
            String current = Prefs.getGestureAction(this, key);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(7), dp(12), dp(7));
            row.setClickable(true);
            // 解析 ?attr/selectableItemBackground 作为按压高亮（不能直接把 attr id 当资源 id 传给 getDrawable）
            android.content.res.TypedArray ta = obtainStyledAttributes(
                    new int[]{android.R.attr.selectableItemBackground});
            row.setBackground(ta.getDrawable(0));
            ta.recycle();
            row.setOnClickListener(v -> ActionPicker.show(this, current, binding2 -> {
                Prefs.setGestureAction(this, key, binding2);
                buildRows();
            }));

            TextView label = new TextView(this);
            label.setText(getString(GESTURE_LABELS[i]));
            label.setTextColor(getColorCompat(R.color.text_primary));
            label.setTextSize(15f);
            label.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView value = new TextView(this);
            value.setText(ActionRegistry.name(this, current));
            value.setTextColor(getColorCompat(R.color.text_secondary));
            value.setTextSize(14f);
            value.setGravity(Gravity.END);
            value.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            row.addView(label);
            row.addView(value);
            root.addView(row);
        }
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private int getColorCompat(int res) {
        return androidx.core.content.ContextCompat.getColor(this, res);
    }
}
