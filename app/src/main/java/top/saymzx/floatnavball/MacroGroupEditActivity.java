package top.saymzx.floatnavball;

import top.saymzx.floatnavball.view.SoftShadowFrameLayout;
import android.app.AlertDialog;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * #24 组合编辑：流程块编辑器。
 * 步骤类型：macro（缺省）/ action / group（#42）/ repeat（#46）/ cond（#44）/ counter（#48）。
 * 条件分支采用「单线切换」：编辑时一次只显示满足线或不满足线，两条数据都保存。
 */
public class MacroGroupEditActivity extends AppCompatActivity {

    private static final int C_MACRO = 0xFF56606E;
    private static final int C_ACTION = 0xFF7A5FA8;
    private static final int C_GROUP = 0xFF2E8B6B;
    private static final int C_REPEAT = 0xFFC77700;
    private static final int C_COND = 0xFF2A7FA8;
    private static final int C_YES = 0xFF1E9E5A;
    private static final int C_COUNT = 0xFF8A5A2A;
    private static final int C_CHOOSE = 0xFFB0486A;
    private static final int C_JUMP = 0xFF4F5BC4;
    private static final int C_NOTIFY = 0xFF00897B;
    private static final int C_SWITCH = 0xFF607D8B;
    private static final int REQ_IMAGE_CAPTURE = 320;
    /** v175：裁切页回传时正在编辑的条件步骤。 */
    private JSONObject pendingCondStep;

    private EditText nameEt;
    private TextView loopBtn;
    private LinearLayout stepsBox;
    private final List<JSONObject> steps = new ArrayList<>();
    private String groupId;
    private int repeat = 1;
    private long interval = 300;
    // #47 步骤失败时：skip = 跳过继续（默认，等价于旧版行为）/ abort = 中止整次回放
    private String failMode = "skip";
    // 条件分支当前显示哪条线（按 JSONObject 身份记，重排/增删不影响）
    private final Map<JSONObject, String> activeBranch = new IdentityHashMap<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_macro_group_edit);
        androidx.appcompat.app.ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.setTitle(R.string.macro_group_title);
            ab.setDisplayHomeAsUpEnabled(true);
        }
        nameEt = findViewById(R.id.groupName);
        loopBtn = findViewById(R.id.btnLoopSetting);
        stepsBox = findViewById(R.id.groupSteps);
        groupId = getIntent().getStringExtra("groupId");

        if (groupId != null) {
            JSONObject g = MacroStore.getGroup(this, groupId);
            if (g != null) {
                nameEt.setText(MacroStore.name(g));
                repeat = MacroStore.repeat(g);
                interval = MacroStore.interval(g);
                failMode = g.optString("failMode", "skip");
                MacroFormat.ensureSids(g.optJSONArray("steps")); // v184：补隐藏稳定 ID
                loadSteps(g.optJSONArray("steps"), steps);
            }
        }
        loopBtn.setOnClickListener(v -> openLoopDialog());
        // 这一行（回放次数 · 间隔）点了可以改，加个铅笔图标提示可点
        android.widget.ImageView loopEdit = findViewById(R.id.btnLoopEdit);
        loopEdit.setImageDrawable(androidx.core.content.ContextCompat.getDrawable(this, IconSet.resolve(this, "edit")));
        loopEdit.setColorFilter(Night.sub(this));
        loopEdit.setOnClickListener(v -> openLoopDialog());
        findViewById(R.id.btnAddStep).setOnClickListener(v -> showAddStepSheet());
        findViewById(R.id.btnRunLog).setOnClickListener(v -> showRunLog());
        render();
        // v176：注册放 onCreate、注销放 onDestroy——典型流程是切界面按剪刀，这时编辑页是暂停态，
        // 放 onResume 注册会必漏广播，模板丢
        try {
            // Android 14+ 运行时注册必须带 exported 标志，否则 SecurityException；老系统走兜底
            registerReceiver(templateCaptured, new android.content.IntentFilter(ImageCaptureActivity.ACTION_CAPTURED),
                    android.content.Context.RECEIVER_NOT_EXPORTED);
        } catch (Throwable t) {
            try {
                registerReceiver(templateCaptured, new android.content.IntentFilter(ImageCaptureActivity.ACTION_CAPTURED));
            } catch (Throwable ignored) {}
        }
    }

    @Override
    protected void onDestroy() {
        try { unregisterReceiver(templateCaptured); } catch (Throwable ignored) {}
        super.onDestroy();
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private GradientDrawable roundBg(int color, float radiusDp, int strokeColor) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(1) * radiusDp);
        if (strokeColor != 0) bg.setStroke(Math.max(1, dp(1)), strokeColor);
        return bg;
    }

    private static void loadSteps(JSONArray arr, List<JSONObject> out) {
        out.clear();
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject st = arr.optJSONObject(i);
            if (st != null) out.add(st);
        }
    }

    private static JSONArray toArray(List<JSONObject> list) {
        JSONArray arr = new JSONArray();
        for (JSONObject o : list) arr.put(o);
        return arr;
    }

    private static void putSafe(JSONObject o, String k, Object v) {
        try { o.put(k, v); } catch (Throwable ignored) {}
    }

    private List<JSONObject> subList(JSONObject st, String key) {
        List<JSONObject> out = new ArrayList<>();
        loadSteps(st.optJSONArray(key), out);
        return out;
    }

    private void saveSub(JSONObject st, String key, List<JSONObject> list) {
        putSafe(st, key, toArray(list));
    }

    // ---------------- 小组件 ----------------

    private TextView badge(String ch, int color) {
        TextView v = new TextView(this);
        v.setText(ch);
        v.setTextSize(15f);
        v.setTextColor(0xFFFFFFFF);
        v.setGravity(Gravity.CENTER);
        v.setBackground(roundBg(color, 9, 0));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(30), dp(30)));
        return v;
    }

    private TextView chip(String text, View.OnClickListener click) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(11f);
        v.setTextColor(Night.sub(this));
        v.setBackground(roundBg(Night.press(this), 12, 0));
        v.setPadding(dp(8), dp(5), dp(8), dp(5));
        v.setOnClickListener(click);
        return v;
    }

    private TextView smallText(String text, int color, float size, View.OnClickListener click) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(size);
        v.setTextColor(color);
        v.setPadding(dp(4), dp(4), dp(4), dp(4));
        if (click != null) v.setOnClickListener(click);
        return v;
    }

    private View connector() {
        View v = new View(this);
        v.setBackgroundColor(Night.on(this) ? 0xFF3A414A : 0xFFD9DDE3);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(2), dp(12));
        lp.leftMargin = dp(26);
        v.setLayoutParams(lp);
        return v;
    }

    /** 给卡片套均匀淡阴影容器：容器 padding 10dp 给光晕留空间，负 margin 抵消保持原宽原间距。 */
    private SoftShadowFrameLayout shadowWrap(View v) {
        SoftShadowFrameLayout w = new SoftShadowFrameLayout(this);
        w.setPadding(dp(10), dp(10), dp(10), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        // 步骤卡间距由连接竖线提供：padT+padB(20) + marginB(-10) + marginT(-10) = 0；首卡对齐
        lp.setMargins(-dp(10), -dp(10), -dp(10), -dp(10));
        w.setLayoutParams(lp);
        w.addView(v, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT));
        return w;
    }

    private LinearLayout card(int bg, int stroke, float radius) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(11), dp(10), dp(11));
        box.setBackground(roundBg(bg, radius, stroke));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        box.setLayoutParams(lp);
        return box;
    }

    // ---------------- 渲染 ----------------

    private String gapText(JSONObject st) {
        String raw = st.optString("gap", "0");
        return raw + "ms";
    }

    // ---------------- v195 步骤自定义名字 ----------------

    /** 特殊步骤可起名：点标题改名；改名后原类型名+参数降为小字。 */
    private static boolean renameable(String type) {
        return "repeat".equals(type) || "cond".equals(type) || "choose".equals(type)
                || isRunCtl(type) || "counter".equals(type) || "notify".equals(type)
                || "wait".equals(type) || "switch".equals(type);
    }

    private String customName(JSONObject st) {
        return st.optString("name", "").trim();
    }

    /** 改了名字时的小字：原类型名（+关键参数）。 */
    private String customSub(JSONObject st) {
        String c = customName(st);
        if (c.isEmpty()) return "";
        String type = st.optString("type", "macro");
        if ("repeat".equals(type)) {
            int t = st.optInt("times", 3);
            return getString(R.string.macro_group_repeat_title) + " × " + (t == 0 ? "∞" : t);
        }
        if ("cond".equals(type)) return condDesc(st);
        if ("choose".equals(type)) return getString(R.string.macro_group_choose_title);
        if (isRunCtl(type)) {
            String m = runCtlMode(st);
            String base = getString(R.string.macro_group_runctl_title);
            if ("stop".equals(m)) return base + " · " + getString(R.string.macro_group_runctl_stop);
            if ("restart".equals(m)) return base + " · " + getString(R.string.macro_group_runctl_restart);
            return base + " · " + getString(R.string.macro_group_jump_title)
                    + " · 等 " + st.optInt("gap", 300) + "ms";
        }
        if ("notify".equals(type)) {
            String t = st.optString("title", "").trim();
            String b = st.optString("body", "").trim();
            return getString(R.string.macro_group_notify_title) + " · "
                    + (t.isEmpty() ? "标题空=组合名" : t) + " · " + b;
        }
        if ("wait".equals(type)) {
            return getString(R.string.macro_group_wait_sub, st.optInt("gap", 500), retriesStr(st));
        }
        if ("switch".equals(type)) {
            JSONArray sk = st.optJSONArray("steps");
            return getString(R.string.macro_group_switch_sub,
                    st.optBoolean("on", true) ? getString(R.string.macro_group_switch_on)
                            : getString(R.string.macro_group_switch_off),
                    sk == null ? 0 : sk.length());
        }
        if ("counter".equals(type)) {
            return getString("reset".equals(st.optString("op", "inc"))
                    ? R.string.macro_group_count_reset : R.string.macro_group_count_inc);
        }
        return "";
    }

    private void openStepNameDialog(JSONObject st, Runnable persist) {
        EditText et = new EditText(this);
        et.setText(customName(st));
        et.setHint(R.string.macro_group_step_name_hint);
        et.setSingleLine(true);
        new AlertDialog.Builder(this).setTitle(R.string.macro_group_step_name_title)
                .setView(et)
                .setPositiveButton(R.string.macro_ok, (d, w) -> {
                    String s = et.getText().toString().trim();
                    try {
                        if (s.isEmpty()) st.remove("name");
                        else st.put("name", s);
                    } catch (Throwable ignored) {}
                    if (persist != null) persist.run();
                    render();
                })
                .setNegativeButton(R.string.macro_cancel, null)
                .show();
    }

    private String stepName(JSONObject st) {
        String custom = customName(st);
        if (!custom.isEmpty()) return custom; // v195：自定义名字优先
        String type = st.optString("type", "macro");
        if ("action".equals(type)) {
            return getString(R.string.macro_group_step_action,
                    ActionRegistry.name(this, st.optString("binding", "")));
        }
        if ("group".equals(type)) {
            JSONObject g = MacroStore.getGroup(this, st.optString("group", ""));
            return getString(R.string.macro_group_step_group,
                    g == null ? getString(R.string.macro_group_deleted_group) : MacroStore.name(g));
        }
        if ("counter".equals(type)) {
            return getString("reset".equals(st.optString("op", "inc"))
                    ? R.string.macro_group_count_reset : R.string.macro_group_count_inc);
        }
        if ("repeat".equals(type)) {
            return getString(R.string.macro_group_repeat_title);
        }
        if (isRunCtl(type)) return getString(R.string.macro_group_runctl_title);
        if ("notify".equals(type)) return getString(R.string.macro_group_notify_title);
        if ("wait".equals(type)) return getString(R.string.macro_group_wait_title);
        if ("switch".equals(type)) return getString(R.string.macro_group_switch_title);
        // v186：跳转目标选择器要用判断/选择器的名字（原来漏了，判断步显示成「宏已删除」）
        if ("cond".equals(type)) {
            return condDesc(st);
        }
        if ("choose".equals(type)) {
            return getString(R.string.macro_group_choose_title);
        }
        JSONObject m = MacroStore.get(this, st.optString("macro", ""));
        return getString(R.string.macro_group_step_macro,
                m == null ? getString(R.string.macro_group_deleted_macro) : MacroStore.name(m));
    }

    private String stepSub(JSONObject st) {
        String type = st.optString("type", "macro");
        String cs = customSub(st);
        if (!cs.isEmpty()) return cs; // v195：改了名字就把原类型名+参数降为小字
        if ("counter".equals(type)) {
            return getString(R.string.macro_group_counter_current, MacroPlayer.getCounter(this));
        }
        if (isRunCtl(type)) {
            String m = runCtlMode(st);
            if ("stop".equals(m)) return getString(R.string.macro_group_runctl_stop_sub);
            if ("stoplayer".equals(m)) return getString(R.string.macro_group_runctl_stop_layer_sub);
            if ("restart".equals(m)) return getString(R.string.macro_group_runctl_restart_sub);
            return getString(R.string.macro_group_jump_wait_sub, st.optInt("gap", 300));
        }
        if ("notify".equals(type)) {
            String b = st.optString("body", "").trim();
            return b.isEmpty() ? getString(R.string.macro_group_notify_sub_empty) : b;
        }
        if ("wait".equals(type)) {
            return getString(R.string.macro_group_wait_sub, st.optInt("gap", 500), retriesStr(st));
        }
        if ("switch".equals(type)) {
            JSONArray sk = st.optJSONArray("steps");
            return getString(R.string.macro_group_switch_sub,
                    st.optBoolean("on", true) ? getString(R.string.macro_group_switch_on)
                            : getString(R.string.macro_group_switch_off),
                    sk == null ? 0 : sk.length());
        }
        if ("action".equals(type)) {
            String b = st.optString("binding", "");
            if (ActionRegistry.usesAppIcon(ActionRegistry.actionIdOf(b))) {
                String p = ActionRegistry.paramOf(b);
                if (!p.isEmpty()) {
                    try {
                        return String.valueOf(getPackageManager().getApplicationLabel(
                                getPackageManager().getApplicationInfo(p, 0)));
                    } catch (Throwable ignored) {}
                }
            }
        }
        if ("macro".equals(type)) {
            JSONObject m = MacroStore.get(this, st.optString("macro", ""));
            if (m != null) {
                JSONArray arr = m.optJSONArray("strokes");
                return (arr == null ? 0 : arr.length()) + " 触点 · "
                        + Math.round(m.optLong("dur", 0) / 1000f) + " 秒";
            }
        }
        return "";
    }

    private void render() {
        stepsBox.removeAllViews();
        renderList(steps, stepsBox, 0, () -> {});
        if (steps.isEmpty()) {
            TextView tv = smallText(getString(R.string.macro_group_empty), Night.ter(this), 14f, null);
            tv.setPadding(dp(4), dp(10), dp(4), dp(10));
            stepsBox.addView(tv);
        }
    }

    /**
     * 渲染一层步骤（主线 / 重复段子步骤 / 条件分支线）。
     * persist：这一层列表是临时副本时，改完要把它写回所属步骤（否则改动会丢）。
     */
    private void renderList(final List<JSONObject> list, LinearLayout parent, final int indent,
                            final Runnable persist) {
        final List<View> views = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            final int idx = i;
            final JSONObject st = list.get(i);
            if (i > 0 && indent == 0) parent.addView(connector());
            View v = renderBlock(st, list, idx, indent, parent, persist, views);
            if (v != null) views.add(v);
        }
    }

    private View renderBlock(final JSONObject st, final List<JSONObject> list, final int idx,
                             final int indent, LinearLayout parent, final Runnable persist,
                             final List<View> views) {
        String type = st.optString("type", "macro");
        if ("repeat".equals(type)) {
            return renderRepeat(st, list, idx, indent, parent, persist, views);
        } else if ("switch".equals(type)) {
            return renderSwitch(st, list, idx, indent, parent, persist, views);
        } else if ("cond".equals(type) || "wait".equals(type)) {
            return renderCond(st, list, idx, indent, parent, "wait".equals(type), persist, views);
        } else if ("choose".equals(type)) {
            return renderChoose(st, list, idx, indent, parent, persist, views);
        } else {
            return renderSimple(st, list, idx, indent, parent, type, persist, views);
        }
    }

    // ---------------- 卡片上的图标按钮（走图标包，随外观设置的图标风格变） ----------------

    private android.widget.ImageView iconBtn(String key, int color, View.OnClickListener click) {
        android.widget.ImageView iv = new android.widget.ImageView(this);
        iv.setImageDrawable(androidx.core.content.ContextCompat.getDrawable(this, IconSet.resolve(this, key)));
        iv.setColorFilter(color);
        iv.setPadding(dp(8), dp(8), dp(8), dp(8));
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(36)));
        iv.setOnClickListener(click);
        return iv;
    }

    /** 拖动把手：按住它上下拖，松手后把这个步骤移动到新位置（同一层内）。 */
    private View dragHandle(final List<JSONObject> list, final int idx, final List<View> views,
                            final View card, final Runnable persist) {
        android.widget.ImageView iv = new android.widget.ImageView(this);
        iv.setImageDrawable(androidx.core.content.ContextCompat.getDrawable(this, IconSet.resolve(this, "drag")));
        iv.setColorFilter(0xFFB0B6BE);
        iv.setPadding(dp(9), dp(9), dp(9), dp(9));
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(34), dp(34)));
        iv.setOnTouchListener(new View.OnTouchListener() {
            float downRawY;
            int target;
            int[] centers;      // 每个兄弟卡片原始的中心 Y（屏幕坐标）
            float stepShift;    // 其他卡片让位时挪动的距离 = 被拖卡片高 + 间距

            @Override
            public boolean onTouch(View v, android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN: {
                        downRawY = e.getRawY();
                        target = idx;
                        if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                        // 记下每个兄弟卡片的中心，用于实时判断落点
                        int n = Math.min(views.size(), list.size());
                        centers = new int[n];
                        for (int i = 0; i < n; i++) {
                            int[] l = new int[2];
                            views.get(i).getLocationOnScreen(l);
                            centers[i] = l[1] + views.get(i).getHeight() / 2;
                        }
                        int spacing = 0;
                        if (n > 1) {
                            spacing = Math.max(0, views.get(1).getTop() - views.get(0).getBottom());
                        }
                        stepShift = card.getHeight() + spacing;
                        card.setAlpha(0.9f);
                        card.setElevation(dp(8));
                        return true;
                    }
                    case android.view.MotionEvent.ACTION_MOVE: {
                        float dy = e.getRawY() - downRawY;
                        card.setTranslationY(dy);
                        int myCenter = centers[idx] + (int) dy;
                        int t = 0;
                        for (int i = 0; i < centers.length; i++) {
                            if (i == idx) continue;
                            if (centers[i] < myCenter) t++;
                        }
                        int newTarget = Math.max(0, Math.min(t, list.size() - 1));
                        if (newTarget != target) {
                            target = newTarget;
                            // 实时让位：被拖卡片经过的地方，其他卡片挪开一格
                            for (int i = 0; i < centers.length; i++) {
                                if (i == idx) continue;
                                float shift = 0;
                                if (target > idx && i > idx && i <= target) shift = -stepShift;
                                else if (target < idx && i >= target && i < idx) shift = stepShift;
                                final float to = shift;
                                views.get(i).animate().translationY(to).setDuration(110).start();
                            }
                        }
                        return true;
                    }
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL: {
                        boolean up = e.getActionMasked() == android.view.MotionEvent.ACTION_UP;
                        if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(false);
                        // 让位动画归零，然后按落点重排重绘
                        for (int i = 0; i < views.size(); i++) {
                            if (i != idx) {
                                views.get(i).animate().cancel();
                                views.get(i).setTranslationY(0);
                            }
                        }
                        card.setAlpha(1f);
                        card.setElevation(0);
                        if (up && target != idx && target >= 0 && target < list.size() && idx < list.size()) {
                            JSONObject moved = list.remove(idx);
                            list.add(Math.min(target, list.size()), moved);
                            if (persist != null) persist.run();
                            render();
                        } else {
                            card.setTranslationY(0);
                        }
                        return true;
                    }
                }
                return false;
            }
        });
        return iv;
    }

    private void deleteStep(final JSONObject st, final List<JSONObject> list, final int idx,
                            final Runnable persist) {
        try {
            if (idx >= 0 && idx < list.size()) {
                list.remove(idx);
                if (persist != null) persist.run();
                render();
            }
        } catch (Throwable ignored) {}
    }

    private View renderSimple(final JSONObject st, final List<JSONObject> list, final int idx,
                              final int indent, LinearLayout parent, String type,
                              final Runnable persist, final List<View> views) {
        int color = typeColor(type);
        String icon = typeGlyph(type);
        LinearLayout box = card(Night.card(this), Night.line(this), 16);
        SoftShadowFrameLayout wrap = shadowWrap(box);
        if (indent > 0) ((LinearLayout.LayoutParams) wrap.getLayoutParams()).leftMargin = dp(indent);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(badge(icon, color));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        blp.leftMargin = dp(10);
        top.addView(body, blp);
        body.addView(smallText(stepName(st), Night.ink(this), 14f,
                renameable(type) ? v -> openStepNameDialog(st, persist) : null));
        String sub = stepSub(st);
        if (!sub.isEmpty()) {
            boolean bad = "notify".equals(type) && st.optString("body", "").trim().isEmpty();
            body.addView(smallText(sub, bad ? 0xFFC8473B : Night.ter(this), 11f, null));
        }
        if ("notify".equals(type) && !notifGranted()) {
            body.addView(smallText(getString(R.string.macro_group_notify_perm_hint),
                    Night.ter(this), 11f, v -> openAppNotifSettings()));
        }

        // 停止模式没有「间隔/等待」语义，不挂间隔 chip
        if (!isRunCtl(type) || !"stop".equals(runCtlMode(st))) {
            top.addView(chip(gapText(st), v -> openGapDialog(st)));
        }
        final View boxRef = wrap;
        top.addView(iconBtn("edit", Night.sub(this), v -> editStep(st, list, idx, persist)));
        top.addView(iconBtn("delete", 0xFFC8473B, v -> deleteStep(st, list, idx, persist)));
        top.addView(dragHandle(list, idx, views, boxRef, persist));
        box.addView(top);
        parent.addView(wrap);
        return wrap;
    }

    /** v251：开关步卡片——头部名称+删除/拖拽，名称下一行开关闭胶囊+间隔 chip，子步骤列表关时灰显。 */
    private View renderSwitch(final JSONObject st, final List<JSONObject> list, final int idx,
                              final int indent, LinearLayout parent, final Runnable persist,
                              final List<View> views) {
        LinearLayout box = card(Night.card(this), Night.line(this), 18);
        SoftShadowFrameLayout wrap = shadowWrap(box);
        if (indent > 0) ((LinearLayout.LayoutParams) wrap.getLayoutParams()).leftMargin = dp(indent);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(badge("⏻", C_SWITCH));
        final boolean on = st.optBoolean("on", true);
        LinearLayout nbox = new LinearLayout(this);
        nbox.setOrientation(LinearLayout.VERTICAL);
        nbox.addView(smallText(customName(st).isEmpty()
                ? getString(R.string.macro_group_switch_title) : customName(st),
                on ? Night.ink(this) : Night.ter(this), 14f, v -> openStepNameDialog(st, persist)));
        if (!customSub(st).isEmpty()) {
            nbox.addView(smallText(customSub(st), Night.ter(this), 11f, null));
        }
        nbox.setPadding(dp(10), 0, dp(6), 0);
        head.addView(nbox, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        final View boxRef = wrap;
        head.addView(iconBtn("delete", 0xFFC8473B, v -> deleteStep(st, list, idx, persist)));
        head.addView(dragHandle(list, idx, views, boxRef, persist));
        box.addView(head);

        LinearLayout crow = new LinearLayout(this);
        crow.setOrientation(LinearLayout.HORIZONTAL);
        crow.setGravity(Gravity.CENTER_VERTICAL);
        crow.setPadding(dp(52), 0, dp(12), dp(8));
        TextView sw = smallText(on ? getString(R.string.macro_group_switch_on)
                        : getString(R.string.macro_group_switch_off),
                0xFFFFFFFF, 12f, v -> {
                    try { putSafe(st, "on", !on); } catch (Throwable ignored) {}
                    if (persist != null) persist.run();
                    render();
                });
        sw.setPadding(dp(14), dp(4), dp(14), dp(4));
        sw.setBackground(roundBg(on ? C_SWITCH : 0xFF9AA0A8, 10, 0));
        crow.addView(sw);
        TextView gapChip = chip(gapText(st), v -> openGapDialog(st));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = dp(8);
        crow.addView(gapChip, clp);
        box.addView(crow);

        final List<JSONObject> children = subList(st, "steps");
        final Runnable saveChildren = () -> saveSub(st, "steps", children);
        LinearLayout cbody = new LinearLayout(this);
        cbody.setOrientation(LinearLayout.VERTICAL);
        cbody.setPadding(dp(10), dp(8), 0, dp(2));
        if (!on) cbody.setAlpha(0.55f); // 关着灰显子步骤，表示整块停用
        box.addView(cbody);
        renderList(children, cbody, 0, saveChildren);
        if (children.isEmpty()) {
            cbody.addView(smallText(getString(R.string.macro_group_empty), Night.ter(this), 12f, null));
        }
        TextView addChild = smallText(getString(R.string.macro_group_add_child), Night.sub(this), 12f,
                v -> showAddStepSheet(children, -1, saveChildren));
        addChild.setPadding(dp(10), dp(8), 0, dp(4));
        cbody.addView(addChild);
        parent.addView(wrap);
        return wrap;
    }

    private View renderRepeat(final JSONObject st, final List<JSONObject> list, final int idx,
                              final int indent, LinearLayout parent, final Runnable persist,
                              final List<View> views) {
        LinearLayout box = card(Night.card(this), Night.line(this), 18);
        GradientDrawable bg = roundBg(Night.card(this), 18, Night.line(this));
        bg.setStroke(Math.max(1, dp(1)), Night.line(this));
        bg.setCornerRadius(dp(18));
        box.setBackground(bg);
        SoftShadowFrameLayout wrap = shadowWrap(box);
        if (indent > 0) ((LinearLayout.LayoutParams) wrap.getLayoutParams()).leftMargin = dp(indent);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(badge("⟳", C_REPEAT));
        // v195：标题可点改名；改名后原类型名+参数降为小字
        LinearLayout nbox = new LinearLayout(this);
        nbox.setOrientation(LinearLayout.VERTICAL);
        nbox.addView(smallText(customName(st).isEmpty()
                ? getString(R.string.macro_group_repeat_title) : customName(st),
                Night.ink(this), 14f, v -> openStepNameDialog(st, persist)));
        if (!customSub(st).isEmpty()) {
            nbox.addView(smallText(customSub(st), Night.ter(this), 11f, null));
        }
        nbox.setPadding(dp(10), 0, dp(6), 0);
        head.addView(nbox, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        int times = st.optInt("times", 3);
        TextView cnt = smallText("×" + (times == 0 ? "∞" : times),
                Night.on(this) ? 0xFFE5A44A : C_REPEAT, 12f, null);
        cnt.setPadding(dp(6), dp(3), dp(6), dp(3));
        cnt.setBackground(roundBg(Night.on(this) ? 0xFF33291A : 0xFFFDF3E6, 10, 0));
        cnt.setOnClickListener(v -> editStep(st, list, idx, persist));
        head.addView(cnt);
        TextView gapChip = chip(gapText(st), v -> openGapDialog(st));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        glp.leftMargin = dp(8);
        head.addView(gapChip, glp);
        final View boxRef = wrap;
        head.addView(iconBtn("delete", 0xFFC8473B, v -> deleteStep(st, list, idx, persist)));
        head.addView(dragHandle(list, idx, views, boxRef, persist));
        box.addView(head);

        final List<JSONObject> children = subList(st, "steps");
        final Runnable saveChildren = () -> saveSub(st, "steps", children);
        LinearLayout cbody = new LinearLayout(this);
        cbody.setOrientation(LinearLayout.VERTICAL);
        cbody.setPadding(dp(10), dp(8), 0, dp(2));
        box.addView(cbody);
        renderList(children, cbody, 0, saveChildren);
        if (children.isEmpty()) {
            cbody.addView(smallText(getString(R.string.macro_group_empty), Night.ter(this), 12f, null));
        }
        TextView addChild = smallText(getString(R.string.macro_group_add_child), Night.sub(this), 12f,
                v -> showAddStepSheet(children, -1, saveChildren));
        addChild.setPadding(dp(10), dp(8), dp(10), dp(4));
        cbody.addView(addChild);
        parent.addView(wrap);
        return wrap;
    }

    private View renderCond(final JSONObject st, final List<JSONObject> list, final int idx,
                            final int indent, LinearLayout parent, final boolean isWait,
                            final Runnable persist, final List<View> views) {
        // 判断头 + 单线切换合为一张卡片（统一白底、无拼接底色），卡片间距靠主线竖线连接
        LinearLayout box = card(Night.card(this), Night.line(this), 16);
        SoftShadowFrameLayout wrap = shadowWrap(box);
        if (indent > 0) ((LinearLayout.LayoutParams) wrap.getLayoutParams()).leftMargin = dp(indent);
        box.setPadding(0, 0, 0, 0);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(12), dp(11), dp(10), dp(11));
        TextView dia = smallText(isWait ? "⏳" : "◈", 0xFFFFFFFF, 15f, null);
        dia.setGravity(Gravity.CENTER);
        dia.setBackground(roundBg(C_COND, 8, 0));
        dia.setLayoutParams(new LinearLayout.LayoutParams(dp(30), dp(30)));
        head.addView(dia);
        // v195：标题可点改名；改名后原条件描述降为小字
        LinearLayout nbox = new LinearLayout(this);
        nbox.setOrientation(LinearLayout.VERTICAL);
        nbox.addView(smallText(customName(st).isEmpty()
                ? (isWait ? getString(R.string.macro_group_wait_title) + " · " + condDesc(st) : condDesc(st))
                : customName(st),
                Night.ink(this), 14f, v -> openStepNameDialog(st, persist)));
        if (!customSub(st).isEmpty()) {
            nbox.addView(smallText(customSub(st), Night.ter(this), 11f, null));
        }
        nbox.setPadding(dp(10), 0, dp(6), 0);
        head.addView(nbox, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(iconBtn("edit", C_COND, v -> openCondDialog(st)));
        head.addView(iconBtn("delete", 0xFFC8473B, v -> deleteStep(st, list, idx, persist)));
        head.addView(dragHandle(list, idx, views, wrap, persist));
        box.addView(head);
        if (isWait) {
            // v249：轮询/重试 chip 挪到名称下面单独一行，头部不再挤得标题竖排
            LinearLayout crow = new LinearLayout(this);
            crow.setOrientation(LinearLayout.HORIZONTAL);
            crow.setGravity(Gravity.CENTER_VERTICAL);
            crow.setPadding(dp(52), 0, dp(12), dp(8));
            crow.addView(chip(gapText(st), v -> openGapDialog(st)));
            TextView rChip = chip(retriesStr(st), v -> openRetriesDialog(st));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            clp.leftMargin = dp(6);
            crow.addView(rChip, clp);
            box.addView(crow);
        }

        // 头部与下面的切换条之间：一条很淡的分隔线
        View divider = new View(this);
        divider.setBackgroundColor(Night.line(this));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        dlp.leftMargin = dp(12);
        dlp.rightMargin = dp(12);
        box.addView(divider, dlp);

        // 切换条
        final List<JSONObject> thenList = subList(st, "then");
        final List<JSONObject> elseList = subList(st, "else");
        String cur = activeBranch.get(st);
        if (!"then".equals(cur) && !"else".equals(cur)) cur = "then";
        if (isWait) cur = "else"; // v249：等待步只有子线（重试用完进），满足回主线
        final String line = cur;

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setBackground(roundBg(Night.press(this), 12, 0));
        tabs.setPadding(dp(4), dp(4), dp(4), dp(4));
        LinearLayout.LayoutParams tabsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tabsLp.leftMargin = dp(12);
        tabsLp.rightMargin = dp(12);
        tabsLp.topMargin = dp(10);
        tabs.setLayoutParams(tabsLp);
        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        final TextView thenTab = isWait ? null : branchTab(getString(R.string.macro_group_then),
                thenList.size(), "then".equals(line), C_YES, 0xFFE7F5EC, 0xFF1F3527);
        final TextView elseTab = branchTab(isWait ? getString(R.string.macro_group_wait_else)
                        : getString(R.string.macro_group_else), elseList.size(),
                // v245：不满足线激活态改红色高亮（红字+浅红底），跟满足线绿区分
                "else".equals(line), 0xFFC8473B, 0xFFFAE7E4, 0xFF3A2320);
        if (thenTab != null) {
            thenTab.setLayoutParams(tabLp);
            thenTab.setOnClickListener(v -> { activeBranch.put(st, "then"); render(); });
        }
        elseTab.setLayoutParams(tabLp);
        elseTab.setOnClickListener(v -> { activeBranch.put(st, "else"); render(); });
        if (thenTab != null) tabs.addView(thenTab);
        tabs.addView(elseTab);
        box.addView(tabs);

        final List<JSONObject> shown = "then".equals(line) ? thenList : elseList;
        final Runnable saveBranch = () -> saveSub(st, line, shown);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(12), dp(10), dp(12), dp(10));
        renderList(shown, body, 0, saveBranch);
        if (shown.isEmpty()) body.addView(smallText(getString(R.string.macro_group_empty),
                Night.ter(this), 12f, null));
        TextView add = smallText(isWait ? getString(R.string.macro_group_wait_add_else)
                : ("then".equals(line) ? getString(R.string.macro_group_add_then)
                        : getString(R.string.macro_group_add_else)),
                Night.sub(this), 12f, v -> showAddStepSheet(shown, -1, saveBranch));
        add.setPadding(dp(8), dp(6), dp(8), dp(4));
        body.addView(add);
        box.addView(body);
        parent.addView(wrap);
        return wrap;
    }

    private TextView branchTab(String label, int count, boolean active, int activeColor,
                               int bgLight, int bgNight) {
        TextView t = new TextView(this);
        t.setText(label + " " + getString(R.string.macro_group_step_count, count));
        t.setTextSize(12f);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(6), dp(8), dp(6), dp(8));
        t.setTextColor(active ? activeColor : Night.sub(this));
        t.setBackground(roundBg(active ? (Night.on(this) ? bgNight : bgLight) : 0x00000000, 10, 0));
        return t;
    }

    private String condDesc(JSONObject st) {
        return MacroFormat.cond(this, st.optJSONObject("cond"));
    }

    // ---------------- 添加步骤（底部选择面板） ----------------

    private void showAddStepSheet() { showAddStepSheet(steps, -1, () -> {}); }

    private void showAddStepSheet(final List<JSONObject> target, final int replaceIdx,
                                  final Runnable persist) {
        final String[] items = {
                "▤  " + getString(R.string.macro_group_add_macro),
                "⚡  " + getString(R.string.macro_group_add_action),
                "▣  " + getString(R.string.macro_group_add_group),
                "⟳  " + getString(R.string.macro_group_add_repeat),
                "◈  " + getString(R.string.macro_group_cond_title)
                , "⊕  " + getString(R.string.macro_group_add_counter)
                , "◉  " + getString(R.string.macro_group_add_choose)
                , "»  " + getString(R.string.macro_group_add_runctl)
                , "✉  " + getString(R.string.macro_group_add_notify)
                , "⏳  " + getString(R.string.macro_group_add_wait)
                , "⏻  " + getString(R.string.macro_group_add_switch)
        };
        new AlertDialog.Builder(this)
                .setTitle(R.string.macro_group_add_step)
                .setItems(items, (d, w) -> {
                    switch (w) {
                        case 0: pickMacro(target, replaceIdx, persist, false, ""); break;
                        case 1: pickAction(target, replaceIdx, persist, false, ""); break;
                        case 2: pickGroup(target, replaceIdx, persist, false, ""); break;
                        case 3: {
                            JSONObject st = new JSONObject();
                            putSafe(st, "type", "repeat");
                            putSafe(st, "times", 3);
                            putSafe(st, "gap", 300);
                            putSafe(st, "steps", new JSONArray());
                            insertStep(target, replaceIdx, st, persist);
                            break;
                        }
                        case 4: {
                            JSONObject st = new JSONObject();
                            putSafe(st, "type", "cond");
                            putSafe(st, "gap", 300);
                            putSafe(st, "cond", new JSONObject());
                            putSafe(st, "then", new JSONArray());
                            putSafe(st, "else", new JSONArray());
                            insertStep(target, replaceIdx, st, persist);
                            openCondDialog(st);
                            break;
                        }
                        case 5: {
                            pickCounterOp(target, replaceIdx, persist, false, "");
                            break;
                        }
                        case 6: {
                            JSONObject st = new JSONObject();
                            putSafe(st, "type", "choose");
                            putSafe(st, "active", 0);
                            putSafe(st, "steps", new JSONArray());
                            putSafe(st, "gap", 300);
                            insertStep(target, replaceIdx, st, persist);
                            openChooseDialog(st, persist);
                            break;
                        }
                        case 7: {
                            JSONObject st = new JSONObject();
                            putSafe(st, "type", "runctl");
                            putSafe(st, "mode", "jump");
                            putSafe(st, "gap", 300); // 间隔即「跳前等待」，chip 可改
                            insertStep(target, replaceIdx, st, persist);
                            openJumpPicker(st, persist);
                            break;
                        }
                        case 8: {
                            JSONObject st = new JSONObject();
                            putSafe(st, "type", "notify");
                            putSafe(st, "gap", 300);
                            insertStep(target, replaceIdx, st, persist);
                            openNotifyDialog(st, persist);
                            break;
                        }
                        case 10: {
                            JSONObject st = new JSONObject();
                            putSafe(st, "type", "switch");
                            putSafe(st, "on", true);
                            putSafe(st, "gap", 300);
                            putSafe(st, "steps", new JSONArray());
                            insertStep(target, replaceIdx, st, persist);
                            break;
                        }
                        case 9: {
                            JSONObject st = new JSONObject();
                            putSafe(st, "type", "wait");
                            putSafe(st, "gap", 500); // 间隔 chip 复用当轮询间隔
                            putSafe(st, "retries", 20); // 0=无限
                            putSafe(st, "cond", new JSONObject());
                            putSafe(st, "else", new JSONArray());
                            insertStep(target, replaceIdx, st, persist);
                            openCondDialog(st);
                            break;
                        }
                    }
                })
                .setNegativeButton(R.string.macro_cancel, null)
                .show();
    }

    private void insertStep(List<JSONObject> target, int replaceIdx, JSONObject st,
                            Runnable persist) {
        if (replaceIdx >= 0 && replaceIdx < target.size()) target.set(replaceIdx, st);
        else target.add(st);
        if (persist != null) persist.run();
        render();
    }

    /**
     * 选宏。replace=true 表示「更换」（标题写更换、当前项打 ✓、保留原间隔）；
     * replace=false 表示新增。
     */
    private void pickMacro(final List<JSONObject> target, final int replaceIdx,
                           final Runnable persist, final boolean replace, final String curId) {
        final List<JSONObject> ms = MacroStore.list(this);
        if (ms.isEmpty()) { Toast.makeText(this, R.string.macro_none, Toast.LENGTH_SHORT).show(); return; }
        final String[] labels = new String[ms.size()];
        for (int i = 0; i < ms.size(); i++) {
            String id = ms.get(i).optString("id");
            labels[i] = MacroStore.name(ms.get(i)) + (replace && id.equals(curId) ? "  ✓" : "");
        }
        new AlertDialog.Builder(this)
                .setTitle(replace ? R.string.macro_group_replace_macro : R.string.macro_group_add_macro)
                .setItems(labels, (d, w) -> {
                    JSONObject st = new JSONObject();
                    putSafe(st, "type", "macro");
                    putSafe(st, "macro", ms.get(w).optString("id"));
                    putSafe(st, "gap", currentGap(target, replaceIdx));
                    insertStep(target, replaceIdx, st, persist);
                }).setNegativeButton(R.string.macro_cancel, null).show();
    }

    private String currentGap(List<JSONObject> target, int replaceIdx) {
        if (replaceIdx >= 0 && replaceIdx < target.size()) {
            return target.get(replaceIdx).optString("gap", "300");
        }
        return "300";
    }

    private void pickAction(final List<JSONObject> target, final int replaceIdx,
                            final Runnable persist, final boolean replace, final String curBinding) {
        ActionPicker.show(this, replace ? curBinding : "", binding2 -> {
            if (binding2 == null || binding2.isEmpty()) return;
            JSONObject st = new JSONObject();
            putSafe(st, "type", "action");
            putSafe(st, "binding", binding2);
            putSafe(st, "gap", currentGap(target, replaceIdx));
            insertStep(target, replaceIdx, st, persist);
        }, false, new String[]{ActionRegistry.A_MACRO, ActionRegistry.A_MACRO_REC, ActionRegistry.A_NONE},
                replace ? R.string.macro_group_replace_action : R.string.action_picker_title);
    }

    private void pickGroup(final List<JSONObject> target, final int replaceIdx,
                           final Runnable persist, final boolean replace, final String curId) {
        final List<JSONObject> all = MacroStore.listGroups(this);
        final List<JSONObject> cand = new ArrayList<>();
        for (JSONObject g : all) {
            String gid = g.optString("id");
            if (gid.equals(groupId) || groupId != null && wouldCycle(gid, groupId, new HashSet<>())) continue;
            cand.add(g);
        }
        if (cand.isEmpty()) { Toast.makeText(this, R.string.macro_group_none_add, Toast.LENGTH_SHORT).show(); return; }
        final String[] labels = new String[cand.size()];
        for (int i = 0; i < cand.size(); i++) {
            String id = cand.get(i).optString("id");
            labels[i] = MacroStore.name(cand.get(i)) + (replace && id.equals(curId) ? "  ✓" : "");
        }
        new AlertDialog.Builder(this)
                .setTitle(replace ? R.string.macro_group_replace_group : R.string.macro_group_add_group)
                .setItems(labels, (d, w) -> {
                    JSONObject st = new JSONObject();
                    putSafe(st, "type", "group");
                    putSafe(st, "group", cand.get(w).optString("id"));
                    putSafe(st, "gap", currentGap(target, replaceIdx));
                    insertStep(target, replaceIdx, st, persist);
                }).setNegativeButton(R.string.macro_cancel, null).show();
    }

    private boolean wouldCycle(String target, final String self, HashSet<String> seen) {
        if (target.equals(self)) return true;
        if (!seen.add(target)) return false;
        JSONObject g = MacroStore.getGroup(this, target);
        if (g == null) return false;
        java.util.ArrayDeque<JSONArray> q = new java.util.ArrayDeque<>();
        JSONArray top = g.optJSONArray("steps");
        if (top != null) q.add(top);
        while (!q.isEmpty()) {
            JSONArray arr = q.poll();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject st = arr.optJSONObject(i);
                if (st == null) continue;
                String[] keys = {"steps", "then", "else"};
                for (String k : keys) {
                    JSONArray sub = st.optJSONArray(k);
                    if (sub != null) q.add(sub);
                }
                if ("group".equals(st.optString("type", "macro"))
                        && wouldCycle(st.optString("group", ""), self, seen)) return true;
            }
        }
        return false;
    }

    // ---------------- 步骤编辑 ----------------

    private void editStep(final JSONObject st, final List<JSONObject> list, final int idx,
                          final Runnable persist) {
        String type = st.optString("type", "macro");
        if ("repeat".equals(type)) {
            final EditText et = new EditText(this);
            et.setInputType(InputType.TYPE_CLASS_NUMBER);
            et.setText(String.valueOf(st.optInt("times", 3)));
            new AlertDialog.Builder(this).setTitle(R.string.macro_group_times_title).setView(et)
                    .setPositiveButton(R.string.macro_ok, (d, w) -> {
                        try { putSafe(st, "times", Math.max(0, Integer.parseInt(et.getText().toString().trim()))); }
                        catch (Throwable ignored) {}
                        if (persist != null) persist.run();
                        render();
                    }).setNegativeButton(R.string.macro_cancel, null).show();
        } else if ("cond".equals(type)) {
            openCondDialog(st);
        } else if ("counter".equals(type)) {
            pickCounterOp(list, idx, persist, true, st.optString("op", "inc"));
        } else if ("action".equals(type)) {
            pickAction(list, idx, persist, true, st.optString("binding", ""));
        } else if ("group".equals(type)) {
            pickGroup(list, idx, persist, true, st.optString("group", ""));
        } else if ("choose".equals(type)) {
            openChooseDialog(st, persist);
        } else if (isRunCtl(type)) {
            openRunCtlDialog(st, persist);
        } else if ("notify".equals(type)) {
            openNotifyDialog(st, persist);
        } else {
            pickMacro(list, idx, persist, true, st.optString("macro", ""));
        }
    }

    // ---------------- v246 运行控制 / 推送通知 ----------------

    /** 运行控制步（含旧 jump 类型别名）。 */
    private static boolean isRunCtl(String type) {
        return "runctl".equals(type) || "jump".equals(type);
    }

    /** 旧 jump 类型没有 mode 字段，一律当跳转模式。 */
    private static String runCtlMode(JSONObject st) {
        return "runctl".equals(st.optString("type", "")) ? st.optString("mode", "jump") : "jump";
    }

    private boolean notifGranted() {
        return android.os.Build.VERSION.SDK_INT < 33
                || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private void openAppNotifSettings() {
        try {
            android.content.Intent i = new android.content.Intent(
                    android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(i);
        } catch (Throwable ignored) {}
    }

    /** 运行控制模式选择；选跳转接着开目标选择器。 */
    private void openRunCtlDialog(final JSONObject st, final Runnable persist) {
        String cur = runCtlMode(st);
        final String[] modes = { "stop", "stoplayer", "restart", "jump" };
        String[] shown = {
                getString(R.string.macro_group_runctl_stop) + (modes[0].equals(cur) ? "  ✓" : ""),
                getString(R.string.macro_group_runctl_stop_layer) + (modes[1].equals(cur) ? "  ✓" : ""),
                getString(R.string.macro_group_runctl_restart) + (modes[2].equals(cur) ? "  ✓" : ""),
                getString(R.string.macro_group_jump_title) + (modes[3].equals(cur) ? "  ✓" : ""),
        };
        new AlertDialog.Builder(this).setTitle(R.string.macro_group_runctl_title)
                .setItems(shown, (d, w) -> {
                    try {
                        putSafe(st, "type", "runctl");
                        putSafe(st, "mode", modes[w]);
                    } catch (Throwable ignored) {}
                    if (persist != null) persist.run();
                    render();
                    if ("jump".equals(modes[w])) openJumpPicker(st, persist);
                })
                .setNegativeButton(R.string.macro_cancel, null)
                .show();
    }

    /** 推送通知内容：标题（空=组合名）+ 正文（必填）。 */
    private void openNotifyDialog(final JSONObject st, final Runnable persist) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        EditText tEt = new EditText(this);
        tEt.setHint(R.string.macro_group_notify_title_hint);
        tEt.setText(st.optString("title", ""));
        EditText bEt = new EditText(this);
        bEt.setHint(R.string.macro_group_notify_body_hint);
        bEt.setText(st.optString("body", ""));
        box.addView(tEt);
        box.addView(bEt);
        box.addView(smallText("占位符：{组合名} {时间} {电量} {前台应用}", Night.ter(this), 11f, null));
        new AlertDialog.Builder(this).setTitle(R.string.macro_group_notify_edit_title)
                .setView(box)
                .setPositiveButton(R.string.macro_ok, (d, w) -> {
                    try {
                        putSafe(st, "title", tEt.getText().toString().trim());
                        putSafe(st, "body", bEt.getText().toString().trim());
                    } catch (Throwable ignored) {}
                    if (persist != null) persist.run();
                    render();
                })
                .setNegativeButton(R.string.macro_cancel, null)
                .show();
    }

    /** v249：等待步重试次数弹窗（0=无限）。 */
    private void openRetriesDialog(final JSONObject st) {
        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setText(String.valueOf(st.optInt("retries", 20)));
        et.setHint(R.string.macro_group_wait_retries_hint);
        new AlertDialog.Builder(this).setTitle(R.string.macro_group_wait_retries_title).setView(et)
                .setPositiveButton(R.string.macro_ok, (d, w) -> {
                    try {
                        putSafe(st, "retries",
                                Math.max(0, Integer.parseInt(et.getText().toString().trim())));
                    } catch (Throwable ignored) {}
                    render();
                })
                .setNegativeButton(R.string.macro_cancel, null)
                .show();
    }

    private static String retriesStr(JSONObject st) {
        int r = st.optInt("retries", 20);
        return r <= 0 ? "无限" : r + " 次";
    }

    private void openGapDialog(final JSONObject st) {
        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setText(st.optString("gap", "0"));
        new AlertDialog.Builder(this).setTitle(R.string.macro_group_gap_title).setView(et)
                .setPositiveButton(R.string.macro_ok, (d, w) -> {
                    String raw = et.getText().toString().trim();
                    if (raw.isEmpty()) raw = "0";
                    putSafe(st, "gap", raw);
                    render();
                }).setNegativeButton(R.string.macro_cancel, null).show();
    }

    private void openCondDialog(final JSONObject st) {
        final JSONObject c = st.optJSONObject("cond");
        final String cur = c == null ? "" : c.optString("kind", "foreground");
        final String[] kinds = {
                getString(R.string.macro_group_cond_fg),
                getString(R.string.macro_group_cond_orient),
                getString(R.string.macro_group_cond_time),
                getString(R.string.macro_group_cond_charging),
                getString(R.string.macro_group_cond_battery),
                getString(R.string.macro_group_cond_wifi)
                , getString(R.string.macro_group_cond_count)
                , getString(R.string.macro_group_cond_image)
                , getString(R.string.macro_group_cond_text)
        };
        new AlertDialog.Builder(this).setTitle(R.string.macro_group_cond_title)
                .setItems(kinds, (d, w) -> {
                    switch (w) {
                        case 0: pickCondApp(st); break;
                        case 1: pickCondOrientation(st); break;
                        case 2: pickCondTime(st); break;
                        case 3: pickCondCharging(st); break;
                        case 4: pickCondBattery(st); break;
                        case 5: pickCondWifi(st); break;
                        case 6: pickCondCount(st); break;
                        case 7: {
                            JSONObject ic = st.optJSONObject("cond");
                            if (ic == null) ic = new JSONObject();
                            putSafe(ic, "kind", "image");
                            putSafe(st, "cond", ic);
                            openImageCondMenu(st);
                            break;
                        }
                        case 8: {
                            JSONObject tc = st.optJSONObject("cond");
                            if (tc == null) tc = new JSONObject();
                            putSafe(tc, "kind", "text");
                            putSafe(st, "cond", tc);
                            openTextCondMenu(st);
                            break;
                        }
                    }
                }).setNegativeButton(R.string.macro_cancel, null).show();
    }

    // ---------------- v175 图像模板匹配条件 ----------------

    /** 图像条件子菜单：截屏框选模板 / 调阈值 / 试匹配 / 清除。 */
    private void openImageCondMenu(final JSONObject st) {
        final JSONObject cond = st.optJSONObject("cond");
        if (cond == null) return;
        final String[] items = {
                getString(R.string.macro_group_cond_image_capture),
                getString(R.string.macro_group_cond_image_thresh),
                getString(R.string.macro_group_cond_image_test),
                getString(R.string.macro_group_cond_image_clear)
        };
        new AlertDialog.Builder(this).setTitle(R.string.macro_group_cond_image)
                .setItems(items, (d, w) -> {
                    switch (w) {
                        case 0:
                            // v176：先弹截屏控制浮窗（剪刀+×），切到目标界面按剪刀才真截屏
                            pendingCondStep = st;
                            android.content.Intent ci = new android.content.Intent(this, FloatBallService.class);
                            ci.setAction(FloatBallService.ACTION_TEMPLATE_CAPTURE_CTL);
                            startService(ci);
                            break;
                        case 1: pickImageThreshold(cond); break;
                        case 2: testImageMatch(cond); break;
                        case 3:
                            putSafe(cond, "tpl", "");
                            render();
                            break;
                    }
                })
                .setNegativeButton(R.string.macro_cancel, null)
                .show();
    }

    // ---------------- v215 文字条件（ML Kit 端侧识别） ----------------

    /** 文字条件子菜单：框区域 / 输文字 / 试识别 / 清除。 */
    private void openTextCondMenu(final JSONObject st) {
        final JSONObject cond = st.optJSONObject("cond");
        if (cond == null) return;
        final String[] items = {
                getString(R.string.macro_group_cond_text_region),
                getString(R.string.macro_group_cond_text_set),
                getString(R.string.macro_group_cond_text_test),
                getString(R.string.macro_group_cond_text_clear)
        };
        new AlertDialog.Builder(this).setTitle(R.string.macro_group_cond_text)
                .setItems(items, (d, w) -> {
                    switch (w) {
                        case 0:
                            // 同图像条件：先弹截屏控制浮窗，切到目标界面按剪刀进裁切页
                            pendingCondStep = st;
                            android.content.Intent ci = new android.content.Intent(this, FloatBallService.class);
                            ci.setAction(FloatBallService.ACTION_TEMPLATE_CAPTURE_CTL);
                            startService(ci);
                            break;
                        case 1: pickTextTarget(cond); break;
                        case 2: testTextMatch(cond); break;
                        case 3:
                            cond.remove("rx"); cond.remove("ry");
                            cond.remove("rw"); cond.remove("rh");
                            cond.remove("text");
                            render();
                            break;
                    }
                })
                .setNegativeButton(R.string.macro_cancel, null)
                .show();
    }

    private void pickTextTarget(final JSONObject cond) {
        final EditText et = new EditText(this);
        et.setText(cond.optString("text", ""));
        new AlertDialog.Builder(this).setTitle(R.string.macro_group_cond_text_set_title).setView(et)
                .setPositiveButton(R.string.macro_ok, (d, w) -> {
                    putSafe(cond, "text", et.getText().toString().trim());
                    render();
                })
                .setNegativeButton(R.string.macro_cancel, null)
                .show();
    }

    private void testTextMatch(final JSONObject cond) {
        if (cond.optString("text", "").isEmpty()) {
            Toast.makeText(this, R.string.macro_group_cond_text_unset, Toast.LENGTH_SHORT).show();
            return;
        }
        android.content.Intent i = new android.content.Intent(this, FloatBallService.class);
        i.setAction(FloatBallService.ACTION_TEMPLATE_TEST_CTL);
        i.putExtra(FloatBallService.EXTRA_COND_JSON, cond.toString());
        startService(i);
    }

    private void pickImageThreshold(final JSONObject cond) {
        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setText(String.valueOf(cond.optInt("thr", 80)));
        new AlertDialog.Builder(this).setTitle(R.string.macro_group_cond_image_thresh_title).setView(et)
                .setPositiveButton(R.string.macro_ok, (d, w) -> {
                    try {
                        putSafe(cond, "thr", Math.max(0, Math.min(100,
                                Integer.parseInt(et.getText().toString().trim()))));
                    } catch (Throwable ignored) {}
                    render();
                })
                .setNegativeButton(R.string.macro_cancel, null)
                .show();
    }

    private void testImageMatch(final JSONObject cond) {
        if (!TemplateMatcher.hasTemplate(cond)) {
            Toast.makeText(this, R.string.macro_group_cond_image_none, Toast.LENGTH_SHORT).show();
            return;
        }
        // v181：试匹配走浮窗——切到要判的界面再点放大镜截屏匹配，在编辑页直接试是跟编辑页比，没意义
        android.content.Intent i = new android.content.Intent(this, FloatBallService.class);
        i.setAction(FloatBallService.ACTION_TEMPLATE_TEST_CTL);
        i.putExtra(FloatBallService.EXTRA_COND_JSON, cond.toString());
        startService(i);
    }

    /** v184：跳转目标选择器——整树收集供选；v190 方案 A：缩进树+类型徽章+灰色父路径行。
     *  v193：带子步骤的容器步可折叠、默认全折叠，点箭头展开；点行仍选中目标。 */
    private void openJumpPicker(final JSONObject jumpSt, final Runnable persist) {
        final List<String> names = new ArrayList<>();
        final List<String> paths = new ArrayList<>();
        final List<Integer> depths = new ArrayList<>();
        final List<String> types = new ArrayList<>();
        final List<String> sids = new ArrayList<>();
        final List<Integer> parent = new ArrayList<>();
        final List<Boolean> hasKids = new ArrayList<>();
        collectJumpTargets(toArray(steps), "", names, paths, depths, types, sids, parent, hasKids, -1, 0);
        if (names.isEmpty()) {
            Toast.makeText(this, R.string.macro_group_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        final boolean[] expanded = new boolean[names.size()]; // v193：默认全折叠
        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(6), dp(4), dp(6), dp(4));
        final AlertDialog[] holder = new AlertDialog[1];
        final Runnable[] rebuildRef = new Runnable[1];
        rebuildRef[0] = () -> {
            list.removeAllViews();
            for (int i = 0; i < names.size(); i++) {
                if (!pickerVisible(i, parent, expanded)) continue;
                final int fi = i;
                // v194：线节点不可选目标，点行=展开/收起；其余行点行=选中
                final boolean sel = !types.get(i).startsWith("branch_");
                View.OnClickListener toggle = v -> {
                    expanded[fi] = !expanded[fi];
                    rebuildRef[0].run();
                };
                View.OnClickListener rowClick;
                if (sel) {
                    rowClick = v -> {
                        if (holder[0] != null) holder[0].dismiss();
                        putSafe(jumpSt, "target", sids.get(fi));
                        if (persist != null) persist.run();
                        render();
                    };
                } else {
                    rowClick = toggle;
                }
                list.addView(jumpPickerRow(names.get(i), paths.get(i), depths.get(i), types.get(i),
                        hasKids.get(i), expanded[i], rowClick,
                        () -> { expanded[fi] = !expanded[fi]; rebuildRef[0].run(); }));
            }
        };
        rebuildRef[0].run();
        android.widget.ScrollView sc = new android.widget.ScrollView(this);
        sc.addView(list);
        holder[0] = new AlertDialog.Builder(this).setTitle(R.string.macro_group_jump_title)
                .setView(sc)
                .setNegativeButton(R.string.macro_cancel, null)
                .create();
        holder[0].show();
    }

    /** 节点可见 = 根，或父可见且父已展开。 */
    private static boolean pickerVisible(int i, List<Integer> parent, boolean[] expanded) {
        int p = parent.get(i);
        if (p < 0) return true;
        return expanded[p] && pickerVisible(p, parent, expanded);
    }

    /** 跳转选择器一行：缩进竖线+折叠箭头槽+类型徽章+步骤名主色+父路径灰色小字。 */
    private View jumpPickerRow(String name, String path, int depth, String type,
                               boolean isContainer, boolean exp,
                               View.OnClickListener click, Runnable onArrow) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        // 根因 72：attr id 不能直接塞 setBackgroundResource（ColorOS 上 NotFoundException 崩溃），
        // 先从主题解析出真实 drawable 资源 ID 再设
        android.content.res.TypedArray ta = obtainStyledAttributes(
                new int[]{android.R.attr.selectableItemBackground});
        int rippleId = ta.getResourceId(0, 0);
        ta.recycle();
        if (rippleId != 0) row.setBackgroundResource(rippleId);
        row.setPadding(dp(10), dp(9), dp(10), dp(9));
        row.setClickable(true);
        row.setOnClickListener(click);
        for (int d = 0; d < depth; d++) {
            View line = new View(this);
            line.setBackgroundColor(Night.on(this) ? 0xFF3A414A : 0xFFE3E6EA);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                    Math.max(1, dp(1)), dp(20));
            llp.setMargins(dp(6), 0, dp(6), 0);
            row.addView(line, llp);
        }
        // v193 折叠箭头槽：容器步给 ▸/▾，叶子步留同宽空槽对齐
        if (isContainer) {
            TextView arrow = smallText(exp ? "▾" : "▸", Night.sub(this), 14f, v -> {
                if (onArrow != null) onArrow.run();
            });
            arrow.setGravity(Gravity.CENTER);
            row.addView(arrow, new LinearLayout.LayoutParams(dp(26), dp(26)));
        } else {
            row.addView(new View(this), new LinearLayout.LayoutParams(dp(26), 1));
        }
        row.addView(badge(typeGlyph(type), typeColor(type)));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        blp.leftMargin = dp(10);
        row.addView(body, blp);
        TextView nm = smallText(name, Night.ink(this), 14f, null);
        nm.setSingleLine(true);
        nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
        body.addView(nm);
        if (!path.isEmpty()) {
            TextView pt = smallText(path, Night.ter(this), 11f, null);
            pt.setSingleLine(true);
            pt.setEllipsize(android.text.TextUtils.TruncateAt.END);
            body.addView(pt);
        }
        return row;
    }

    private static String typeGlyph(String type) {
        switch (type) {
            case "branch_then": return "✓";
            case "branch_else": return "✕";
            case "action": return "⚡";
            case "group": return "▣";
            case "repeat": return "⟳";
            case "cond": return "◈";
            case "counter": return "⊕";
            case "choose": return "◉";
            case "jump": return "»";
            case "runctl": return "»";
            case "notify": return "✉";
            case "switch": return "⏻";
            default: return "▤";
        }
    }

    private static int typeColor(String type) {
        switch (type) {
            case "branch_then": return C_YES;
            case "branch_else": return 0xFFC8473B;
            case "action": return C_ACTION;
            case "group": return C_GROUP;
            case "repeat": return C_REPEAT;
            case "cond": return C_COND;
            case "counter": return C_COUNT;
            case "choose": return C_CHOOSE;
            case "jump": return C_JUMP;
            case "runctl": return C_JUMP;
            case "notify": return C_NOTIFY;
            case "switch": return C_SWITCH;
            default: return C_MACRO;
        }
    }

    private void collectJumpTargets(JSONArray arr, String prefix, List<String> names,
                                    List<String> paths, List<Integer> depths, List<String> types,
                                    List<String> sids, List<Integer> parent, List<Boolean> hasKids,
                                    int parentIdx, int depth) {
        if (arr == null || depth > 8) return;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject st = arr.optJSONObject(i);
            if (st == null) continue;
            String type = st.optString("type", "macro");
            // v192：跳转步不参与选目标——把它选成目标的概率极低、选错即错；
            // 轮询模式指向判断步不指向跳转步，无误伤；旧数据已指向跳转步的照常回放，只拦列表。
            if (isRunCtl(type)) continue;
            final int myIdx = names.size();
            names.add(stepName(st));
            paths.add(prefix);
            depths.add(depth);
            types.add(type);
            sids.add(st.optString("sid", ""));
            parent.add(parentIdx);
            hasKids.add(false);
            String self = prefix.isEmpty() ? stepName(st) : prefix + " › " + stepName(st);
            int before = names.size();
            collectJumpTargets(st.optJSONArray("steps"), self, names, paths, depths, types, sids,
                    parent, hasKids, myIdx, depth + 1);
            // v194：满足线/不满足线各自成一个可折叠节点（本身不可选目标），子步骤挂在线节点下
            addBranchNode(st.optJSONArray("then"), R.string.macro_group_branch_then, "branch_then",
                    self, names, paths, depths, types, sids, parent, hasKids, myIdx, depth);
            addBranchNode(st.optJSONArray("else"), R.string.macro_group_branch_else, "branch_else",
                    self, names, paths, depths, types, sids, parent, hasKids, myIdx, depth);
            if (names.size() > before) hasKids.set(myIdx, true);
        }
    }

    /** v194：线数组里有可选步骤才加线节点；线节点不可选目标，只负责折叠/展开。 */
    private void addBranchNode(JSONArray arr, int nameRes, String type, String self,
                               List<String> names, List<String> paths, List<Integer> depths,
                               List<String> types, List<String> sids, List<Integer> parent,
                               List<Boolean> hasKids, int parentIdx, int depth) {
        if (!hasSelectable(arr)) return;
        int bIdx = names.size();
        String nm = getString(nameRes);
        names.add(nm);
        paths.add(self);
        depths.add(depth + 1);
        types.add(type);
        sids.add("");
        parent.add(parentIdx);
        hasKids.add(false);
        int before = names.size();
        collectJumpTargets(arr, self + " › " + nm, names, paths, depths, types, sids,
                parent, hasKids, bIdx, depth + 1);
        if (names.size() > before) hasKids.set(bIdx, true);
    }

    private boolean hasSelectable(JSONArray arr) {
        if (arr == null) return false;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject st = arr.optJSONObject(i);
            if (st == null) continue;
            if (!isRunCtl(st.optString("type", "macro"))) return true;
        }
        return false;
    }

    @Override
    protected void onActivityResult(int req, int res, android.content.Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_IMAGE_CAPTURE && res == RESULT_OK && pendingCondStep != null) {
            try {
                java.io.File f = new java.io.File(getCacheDir(), ImageCaptureActivity.CROP_FILE);
                android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath());
                if (b != null) {
                    TemplateMatcher.storeTemplate(pendingCondStep.optJSONObject("cond"), b);
                    b.recycle();
                    render();
                }
            } catch (Throwable ignored) {}
            pendingCondStep = null;
        }
    }

    private static int parseClock(String s) {
        return parseClockImpl(s);
    }

    // ---------------- v163 选择器步骤：多子步骤只点亮一个，回放跑点亮的 ----------------

    private View renderChoose(final JSONObject st, final List<JSONObject> list, final int idx,
                              final int indent, LinearLayout parent, final Runnable persist,
                              final List<View> views) {
        LinearLayout box = card(Night.card(this), Night.line(this), 16);
        SoftShadowFrameLayout wrap = shadowWrap(box);
        if (indent > 0) ((LinearLayout.LayoutParams) wrap.getLayoutParams()).leftMargin = dp(indent);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView dia = smallText("◉", 0xFFFFFFFF, 15f, null);
        dia.setGravity(Gravity.CENTER);
        dia.setBackground(roundBg(C_CHOOSE, 8, 0));
        dia.setLayoutParams(new LinearLayout.LayoutParams(dp(30), dp(30)));
        head.addView(dia);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        blp.leftMargin = dp(10);
        head.addView(body, blp);
        JSONArray sub = st.optJSONArray("steps");
        // v195：标题可点改名；改名后原「选择器 · N 步」降为小字
        String chooseDef = getString(R.string.macro_group_choose_title) + " · "
                + getString(R.string.macro_group_step_count, sub == null ? 0 : sub.length());
        body.addView(smallText(customName(st).isEmpty() ? chooseDef : customName(st),
                Night.ink(this), 14f, v -> openStepNameDialog(st, persist)));
        if (!customName(st).isEmpty()) {
            body.addView(smallText(chooseDef, Night.ter(this), 11f, null));
        }
        int active = st.optInt("active", -1);
        String subLine;
        if (sub != null && active >= 0 && active < sub.length()) {
            JSONObject one = sub.optJSONObject(active);
            subLine = getString(R.string.macro_group_choose_active,
                    one == null ? getString(R.string.macro_group_deleted_macro) : stepName(one));
        } else {
            subLine = getString(R.string.macro_group_choose_none);
        }
        body.addView(smallText(subLine, Night.ter(this), 11f, null));

        head.addView(chip(gapText(st), v -> openGapDialog(st)));
        final View boxRef = wrap;
        head.addView(iconBtn("edit", C_CHOOSE, v -> openChooseDialog(st, persist)));
        head.addView(iconBtn("delete", 0xFFC8473B, v -> deleteStep(st, list, idx, persist)));
        head.addView(dragHandle(list, idx, views, boxRef, persist));
        box.addView(head);
        parent.addView(wrap);
        return wrap;
    }

    /** 选择器弹窗：点行点亮（单选）；子步骤可加/换/删；改动即时生效，点窗外关窗。 */
    private void openChooseDialog(final JSONObject st, final Runnable persist) {
        final List<JSONObject> subs = subList(st, "steps");
        final Runnable[] rebuildRef = new Runnable[1];
        // 改动统一收尾：把副本列表写回 st（加/换改的是 subList 副本，不写回卡片就永远空）、
        // 重建弹窗行、刷新编辑页
        final Runnable sync = () -> {
            saveSub(st, "steps", subs);
            if (rebuildRef[0] != null) rebuildRef[0].run();
            if (persist != null) persist.run();
            render();
        };
        final android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        // v168：底部留白补到跟顶上对齐（原来底边距 0，添加子步骤贴着窗底）
        box.setPadding(dp(20), dp(8), dp(20), dp(18));
        final android.widget.LinearLayout rows = new android.widget.LinearLayout(this);
        rows.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.addView(rows, new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
        rebuildRef[0] = () -> {
            rows.removeAllViews();
            if (subs.isEmpty()) {
                rows.addView(smallText(getString(R.string.macro_group_empty), Night.ter(this), 12f, null));
                return;
            }
            for (int i = 0; i < subs.size(); i++) {
                final int idx = i;
                final JSONObject one = subs.get(i);
                boolean act = st.optInt("active", -1) == idx;
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                TextView radio = smallText(act ? "◉" : "○", act ? C_CHOOSE : Night.ter(this), 16f, null);
                radio.setPadding(dp(4), dp(4), dp(10), dp(4));
                row.addView(radio);
                TextView name = smallText(stepName(one), act ? Night.ink(this) : Night.sub(this), 14f, null);
                row.addView(name, new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                row.addView(iconBtn("edit", Night.sub(this), v -> replaceChooseSub(subs, idx, sync)));
                row.addView(iconBtn("delete", 0xFFC8473B, v -> {
                    subs.remove(idx);
                    int a = st.optInt("active", -1);
                    if (idx == a) putSafe(st, "active", -1);
                    else if (idx < a) putSafe(st, "active", a - 1);
                    sync.run();
                }));
                row.setOnClickListener(v -> {
                    putSafe(st, "active", idx);
                    sync.run();
                });
                rows.addView(row);
            }
        };
        rebuildRef[0].run();
        TextView add = smallText(getString(R.string.macro_group_add_child), Night.sub(this), 12f,
                v -> showChooseAddSheet(subs, sync));
        add.setPadding(dp(4), dp(8), dp(4), dp(10));
        box.addView(add);
        // v167：改动即时生效，确定/取消都不要，点窗外关窗
        new AlertDialog.Builder(this).setTitle(R.string.macro_group_choose_title)
                .setView(box)
                .show();
    }

    private void replaceChooseSub(List<JSONObject> subs, int idx, Runnable sync) {
        JSONObject one = subs.get(idx);
        String t = one.optString("type", "macro");
        if ("action".equals(t)) {
            pickAction(subs, idx, sync, true, one.optString("binding", ""));
        } else if ("group".equals(t)) {
            pickGroup(subs, idx, sync, true, one.optString("group", ""));
        } else {
            pickMacro(subs, idx, sync, true, one.optString("macro", ""));
        }
    }

    /** 选择器里加子步骤：口径同普通步骤，只放宏/动作/组合。 */
    private void showChooseAddSheet(List<JSONObject> subs, Runnable sync) {
        final String[] items = {
                getString(R.string.macro_group_add_macro),
                getString(R.string.macro_group_add_action),
                getString(R.string.macro_group_add_group)
        };
        new AlertDialog.Builder(this).setTitle(R.string.macro_group_choose_title)
                .setItems(items, (d, w) -> {
                    switch (w) {
                        case 0: pickMacro(subs, -1, sync, false, ""); break;
                        case 1: pickAction(subs, -1, sync, false, ""); break;
                        case 2: pickGroup(subs, -1, sync, false, ""); break;
                    }
                })
                .setNegativeButton(R.string.macro_cancel, null)
                .show();
    }

    private static int parseClockImpl(String s) {
        try {
            String[] p = s.trim().split(":");
            if (p.length != 2) return -1;
            int h = Integer.parseInt(p[0].trim()), m = Integer.parseInt(p[1].trim());
            if (h < 0 || h > 23 || m < 0 || m > 59) return -1;
            return h * 60 + m;
        } catch (Throwable t) { return -1; }
    }

    private void pickCondTime(final JSONObject st) {
        JSONObject old = st.optJSONObject("cond");
        boolean same = old != null && "time".equals(old.optString("kind", ""));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(smallText(getString(R.string.macro_group_cond_time_from), Night.sub(this), 12f, null));
        final EditText fe = new EditText(this);
        fe.setInputType(InputType.TYPE_CLASS_TEXT);
        fe.setText(same ? old.optString("from", "08:00") : "08:00");
        box.addView(fe);
        box.addView(smallText(getString(R.string.macro_group_cond_time_to), Night.sub(this), 12f, null));
        final EditText te = new EditText(this);
        te.setInputType(InputType.TYPE_CLASS_TEXT);
        te.setText(same ? old.optString("to", "22:00") : "22:00");
        box.addView(te);
        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(R.string.macro_group_cond_time_title)
                .setView(box)
                .setPositiveButton(R.string.macro_ok, null)
                .setNegativeButton(R.string.macro_cancel, null).create();
        dlg.show();
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String f = fe.getText().toString().trim();
            String t = te.getText().toString().trim();
            if (parseClock(f) < 0 || parseClock(t) < 0) {
                Toast.makeText(this, R.string.macro_group_cond_time_bad, Toast.LENGTH_SHORT).show();
                return;
            }
            JSONObject nc = new JSONObject();
            putSafe(nc, "kind", "time");
            putSafe(nc, "from", f);
            putSafe(nc, "to", t);
            putSafe(st, "cond", nc);
            dlg.dismiss();
            render();
        });
    }

    private void pickCondCharging(final JSONObject st) {
        JSONObject old = st.optJSONObject("cond");
        boolean same = old != null && "charging".equals(old.optString("kind", ""));
        boolean cur = !same || old.optBoolean("value", true);
        final String[] opts = {
                getString(R.string.macro_group_cond_charging_now) + (cur ? "  ✓" : ""),
                getString(R.string.macro_group_cond_charging_no) + (!cur ? "  ✓" : "")
        };
        new AlertDialog.Builder(this).setTitle(R.string.macro_group_cond_charging)
                .setItems(opts, (d, w) -> {
                    JSONObject nc = new JSONObject();
                    putSafe(nc, "kind", "charging");
                    putSafe(nc, "value", w == 0);
                    putSafe(st, "cond", nc);
                    render();
                }).setNegativeButton(R.string.macro_cancel, null).show();
    }

    private void pickCondWifi(final JSONObject st) {
        JSONObject old = st.optJSONObject("cond");
        boolean same = old != null && "wifi".equals(old.optString("kind", ""));
        boolean cur = !same || old.optBoolean("value", true);
        final String[] opts = {
                getString(R.string.macro_group_cond_wifi_on) + (cur ? "  ✓" : ""),
                getString(R.string.macro_group_cond_wifi_off) + (!cur ? "  ✓" : "")
        };
        new AlertDialog.Builder(this).setTitle(R.string.macro_group_cond_wifi)
                .setItems(opts, (d, w) -> {
                    JSONObject nc = new JSONObject();
                    putSafe(nc, "kind", "wifi");
                    putSafe(nc, "value", w == 0);
                    putSafe(st, "cond", nc);
                    render();
                }).setNegativeButton(R.string.macro_cancel, null).show();
    }

    /** #48：选计数操作（新增 / 更换）。 */
    private void pickCounterOp(final List<JSONObject> target, final int replaceIdx,
                              final Runnable persist, final boolean replace, final String curOp) {
        final String[] opts = {
                getString(R.string.macro_group_count_inc) + (replace && "inc".equals(curOp) ? "  ✓" : ""),
                getString(R.string.macro_group_count_reset) + (replace && "reset".equals(curOp) ? "  ✓" : "")
        };
        new AlertDialog.Builder(this)
                .setTitle(replace ? R.string.macro_group_counter_edit : R.string.macro_group_add_counter)
                .setItems(opts, (d, w) -> {
                    JSONObject st = new JSONObject();
                    putSafe(st, "type", "counter");
                    putSafe(st, "op", w == 0 ? "inc" : "reset");
                    putSafe(st, "gap", currentGap(target, replaceIdx));
                    insertStep(target, replaceIdx, st, persist);
                }).setNegativeButton(R.string.macro_cancel, null).show();
    }

    /** #48：选「计数 ≥ N」阈值。 */
    private void pickCondCount(final JSONObject st) {
        JSONObject old = st.optJSONObject("cond");
        boolean same = old != null && "count".equals(old.optString("kind", ""));
        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setText(String.valueOf(same ? old.optInt("value", 3) : 3));
        new AlertDialog.Builder(this).setTitle(R.string.macro_group_cond_count_title).setView(et)
                .setPositiveButton(R.string.macro_ok, (d, w) -> {
                    int v;
                    try { v = Integer.parseInt(et.getText().toString().trim()); }
                    catch (Throwable t) { v = 3; }
                    v = Math.max(1, Math.min(1000000, v));
                    JSONObject nc = new JSONObject();
                    putSafe(nc, "kind", "count");
                    putSafe(nc, "value", v);
                    putSafe(st, "cond", nc);
                    render();
                }).setNegativeButton(R.string.macro_cancel, null).show();
    }

    private void pickCondBattery(final JSONObject st) {
        JSONObject old = st.optJSONObject("cond");
        boolean same = old != null && "battery".equals(old.optString("kind", ""));
        final String curCmp = same ? old.optString("cmp", "lt") : "";
        final int curVal = same ? old.optInt("value", 20) : 20;
        final String[] opts = {
                getString(R.string.macro_group_cond_battery_lt) + ("lt".equals(curCmp) ? "  ✓" : ""),
                getString(R.string.macro_group_cond_battery_gt) + ("gt".equals(curCmp) ? "  ✓" : "")
        };
        new AlertDialog.Builder(this).setTitle(R.string.macro_group_cond_battery_cmp)
                .setItems(opts, (d, w) -> {
                    final String cmp = w == 0 ? "lt" : "gt";
                    final EditText et = new EditText(this);
                    et.setInputType(InputType.TYPE_CLASS_NUMBER);
                    et.setText(String.valueOf(cmp.equals(curCmp) ? curVal : (w == 0 ? 20 : 80)));
                    new AlertDialog.Builder(this)
                            .setTitle(R.string.macro_group_cond_battery_title).setView(et)
                            .setPositiveButton(R.string.macro_ok, (d2, w2) -> {
                                int v;
                                try { v = Integer.parseInt(et.getText().toString().trim()); }
                                catch (Throwable t) { v = 20; }
                                v = Math.max(1, Math.min(100, v));
                                JSONObject nc = new JSONObject();
                                putSafe(nc, "kind", "battery");
                                putSafe(nc, "cmp", cmp);
                                putSafe(nc, "value", v);
                                putSafe(st, "cond", nc);
                                render();
                            }).setNegativeButton(R.string.macro_cancel, null).show();
                }).setNegativeButton(R.string.macro_cancel, null).show();
    }

    private void pickCondOrientation(final JSONObject st) {
        final String[] opts = {getString(R.string.macro_group_cond_landscape),
                getString(R.string.macro_group_cond_portrait)};
        new AlertDialog.Builder(this).setTitle(R.string.macro_group_cond_orient)
                .setItems(opts, (d, w) -> {
                    JSONObject c = new JSONObject();
                    putSafe(c, "kind", "orientation");
                    putSafe(c, "value", w == 0 ? "landscape" : "portrait");
                    putSafe(st, "cond", c);
                    render();
                }).setNegativeButton(R.string.macro_cancel, null).show();
    }

    private void pickCondApp(final JSONObject st) {
        final List<AppListCache.Entry> apps = FloatBallService.loadLaunchableApps(this);
        if (apps.isEmpty()) { Toast.makeText(this, R.string.panel_no_apps, Toast.LENGTH_SHORT).show(); return; }
        final String[] labels = new String[apps.size()];
        for (int i = 0; i < apps.size(); i++) labels[i] = apps.get(i).label;
        new AlertDialog.Builder(this).setTitle(R.string.macro_group_cond_pick_app)
                .setItems(labels, (d, w) -> {
                    JSONObject c = new JSONObject();
                    putSafe(c, "kind", "foreground");
                    putSafe(c, "pkg", apps.get(w).pkg);
                    putSafe(st, "cond", c);
                    render();
                }).setNegativeButton(R.string.macro_cancel, null).show();
    }

    // ---------------- #47 运行日志 ----------------

    private void showRunLog() {
        if (groupId == null) {
            Toast.makeText(this, R.string.macro_log_none, Toast.LENGTH_SHORT).show();
            return;
        }
        JSONObject log = MacroPlayer.getLastRunLog(this, groupId);
        if (log == null) {
            Toast.makeText(this, R.string.macro_log_none, Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.macro_log_title)
                .setMessage(formatRunLog(log))
                .setPositiveButton(R.string.macro_ok, null)
                .show();
    }

    private String formatRunLog(JSONObject log) {
        StringBuilder sb = new StringBuilder();
        long dur = log.optLong("dur", 0);
        String result = log.optString("result", "done");
        String resText;
        if ("stopped".equals(result)) resText = getString(R.string.macro_log_res_stopped);
        else if ("aborted".equals(result)) resText = getString(R.string.macro_log_res_aborted);
        else resText = getString(R.string.macro_log_res_done);
        String time = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.getDefault())
                .format(new java.util.Date(log.optLong("at", 0)));
        sb.append(getString(R.string.macro_log_header, time, resText,
                formatRunMs(dur), log.optInt("passes", 1)));
        sb.append("\n\n");
        JSONArray arr = log.optJSONArray("steps");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject e = arr.optJSONObject(i);
                if (e == null) continue;
                String s = e.optString("s", "ok");
                if ("mark".equals(s)) {
                    sb.append("── ").append(e.optString("t", "")).append(" ──\n");
                    continue;
                }
                int d = Math.max(0, Math.min(6, e.optInt("d", 0)));
                for (int k = 0; k < d; k++) sb.append("    ");
                sb.append("ok".equals(s) ? "✓ " : ("skip".equals(s) ? "↷ " : "✗ "));
                sb.append(e.optString("t", ""));
                sb.append("  ");
                sb.append(formatRunMs(e.optLong("ms", 0)));
                String note = e.optString("note", "");
                if (!note.isEmpty()) sb.append("  · ").append(note);
                sb.append("\n");
            }
        }
        if (log.optBoolean("truncated", false)) {
            sb.append("\n").append(getString(R.string.macro_log_truncated));
        }
        return sb.toString();
    }

    private String formatRunMs(long ms) {
        if (ms >= 1000) return String.format(java.util.Locale.getDefault(), "%.1fs", ms / 1000f);
        return ms + "ms";
    }

    private void openLoopDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        final EditText rep = new EditText(this);
        rep.setInputType(InputType.TYPE_CLASS_NUMBER);
        rep.setHint(R.string.macro_play_count);
        rep.setText(String.valueOf(repeat));
        final EditText iv = new EditText(this);
        iv.setInputType(InputType.TYPE_CLASS_NUMBER);
        iv.setHint(R.string.macro_interval_ms);
        iv.setText(String.valueOf(interval));
        box.addView(rep); box.addView(iv);
        // #47 失败处理（只在组合里生效；单宏没有「步骤」概念）
        TextView failTitle = smallText(getString(R.string.macro_group_fail_mode), Night.sub(this), 12f, null);
        failTitle.setPadding(dp(4), dp(14), dp(4), dp(2));
        box.addView(failTitle);
        final android.widget.RadioGroup rg = new android.widget.RadioGroup(this);
        final android.widget.RadioButton rbSkip = new android.widget.RadioButton(this);
        rbSkip.setId(1);
        rbSkip.setText(R.string.macro_group_fail_skip);
        rbSkip.setTextSize(13f);
        rg.addView(rbSkip);
        final android.widget.RadioButton rbAbort = new android.widget.RadioButton(this);
        rbAbort.setId(2);
        rbAbort.setText(R.string.macro_group_fail_abort);
        rbAbort.setTextSize(13f);
        rg.addView(rbAbort);
        rg.check("abort".equals(failMode) ? 2 : 1);
        box.addView(rg);
        new AlertDialog.Builder(this).setTitle(R.string.macro_group_loop_title).setView(box)
                .setPositiveButton(R.string.macro_ok, (d, w) -> {
                    try { repeat = Math.max(0, Integer.parseInt(rep.getText().toString().trim())); } catch (Throwable ignored) {}
                    try { interval = Math.max(0, Long.parseLong(iv.getText().toString().trim())); } catch (Throwable ignored) {}
                    failMode = rg.getCheckedRadioButtonId() == 2 ? "abort" : "skip";
                    updateLoopLabel();
                }).setNegativeButton(R.string.macro_cancel, null).show();
    }

    private void updateLoopLabel() {
        loopBtn.setText(getString(R.string.macro_group_loop,
                repeat == 0 ? getString(R.string.macro_row_infinite) : (repeat + " 次"), interval));
    }

    /** v176：裁切页回传广播 → 读裁切文件写回条件 → 刷新。 */
    private final android.content.BroadcastReceiver templateCaptured = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, android.content.Intent i) {
            if (pendingCondStep == null) return;
            JSONObject cond = pendingCondStep.optJSONObject("cond");
            // v215 文字条件：只取回传的区域坐标，不裁模板
            if (cond != null && "text".equals(cond.optString("kind", ""))
                    && i.hasExtra(ImageCaptureActivity.EXTRA_RX)) {
                try {
                    cond.put("rx", i.getIntExtra(ImageCaptureActivity.EXTRA_RX, 0));
                    cond.put("ry", i.getIntExtra(ImageCaptureActivity.EXTRA_RY, 0));
                    cond.put("rw", i.getIntExtra(ImageCaptureActivity.EXTRA_RW, 0));
                    cond.put("rh", i.getIntExtra(ImageCaptureActivity.EXTRA_RH, 0));
                    render();
                } catch (Throwable ignored) {}
                pendingCondStep = null;
                return;
            }
            try {
                java.io.File f = new java.io.File(getCacheDir(), ImageCaptureActivity.CROP_FILE);
                android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath());
                if (b != null) {
                    TemplateMatcher.storeTemplate(cond, b);
                    b.recycle();
                    render();
                }
            } catch (Throwable ignored) {}
            pendingCondStep = null;
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        updateLoopLabel();
    }

    @Override
    protected void onPause() {
        super.onPause();
        // 退出即保存（新建或编辑），不另设保存按钮；空的新建组合不落盘
        try {
            String nm = nameEt.getText().toString().trim();
            if (groupId == null && steps.isEmpty() && nm.isEmpty()) return;
            if (groupId == null) groupId = "g" + System.currentTimeMillis();
            JSONObject g = new JSONObject();
            putSafe(g, "id", groupId);
            String name = nameEt.getText().toString().trim();
            if (name.isEmpty()) name = "组合 " + (MacroStore.listGroups(this).size() + 1);
            putSafe(g, "name", name);
            putSafe(g, "repeat", repeat);
            putSafe(g, "interval", interval);
            putSafe(g, "failMode", failMode);
            putSafe(g, "steps", toArray(steps));
            if (MacroStore.getGroup(this, groupId) == null) MacroStore.addGroup(this, g);
            else MacroStore.updateGroup(this, g);
        } catch (Throwable ignored) {}
    }
}
