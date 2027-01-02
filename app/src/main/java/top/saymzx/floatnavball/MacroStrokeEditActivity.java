package top.saymzx.floatnavball;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** v219 触点编辑器：画布管空间（拖点/删点/插点/删笔），时间轴管时间（整笔平移/拉伸/scrub）。
 *  交互同 HTML 原型 stroke-editor-preview.html；撤销栈空间+时间共用；退出即保存。 */
public class MacroStrokeEditActivity extends AppCompatActivity {

    // v237：12 色，笔数超过不再重色
    static final int[] COLORS = {
            0xFF43A047, 0xFF56606E, 0xFFE67E22, 0xFF2E8B6B, 0xFF8E44AD, 0xFFD81B60,
            0xFF3949AB, 0xFF00ACC1, 0xFFC0CA33, 0xFF795548, 0xFFEF5350, 0xFF7CB342};
    private static final long LP_MS = 500;

    private String macroId;
    private JSONObject macro;          // 工作副本
    private final List<String> undoStack = new ArrayList<>();
    private String pendingSnapshot;

    private int selStroke = -1, selPt = -1;
    private float playT;
    private boolean playing;
    private TextView playBtn;
    private android.os.Handler playH = new android.os.Handler(android.os.Looper.getMainLooper());
    private long playLast;

    // ---------------- 数据工具 ----------------

    private static JSONObject clone(JSONObject o) {
        try { return new JSONObject(o.toString()); } catch (Throwable t) { return null; }
    }

    private boolean dirty = false;

    private void pushUndo(String snap) {
        undoStack.add(snap);
        if (undoStack.size() > 60) undoStack.remove(0);
        dirty = true; // 有改动才会在退出时弹「是否保存」
    }

    private static JSONArray strokes(JSONObject m) { return m.optJSONArray("strokes"); }

    private static long strokeEnd(JSONObject s) {
        JSONArray pts = s.optJSONArray("pts");
        return pts != null && pts.length() > 0 ? pts.optJSONArray(pts.length() - 1).optLong(0) : s.optLong("down");
    }

    private static long durMax(JSONObject m) {
        long d = 500;
        JSONArray ss = strokes(m);
        if (ss != null) for (int i = 0; i < ss.length(); i++) {
            JSONObject s = ss.optJSONObject(i);
            if (s == null) continue;
            d = Math.max(d, s.optLong("down"));
            JSONArray pts = s.optJSONArray("pts");
            if (pts != null) for (int k = 0; k < pts.length(); k++) d = Math.max(d, pts.optJSONArray(k).optLong(0));
        }
        return d;
    }

    /** 归一坐标 → 视图像素（点=q 为 JSONArray [ms,x,y]；防 double 隐式窄化）。 */
    private static float px(JSONArray q, float scale, float off) { return off + (float) (q.optDouble(1, 0) * scale); }
    private static float py(JSONArray q, float scale, float off) { return off + (float) (q.optDouble(2, 0) * scale); }

    /** t 时刻某笔的手指位置 [xNorm,yNorm]；不在区间返回 null。 */
    private static float[] posAt(JSONObject s, float t) {
        JSONArray pts = s.optJSONArray("pts");
        if (pts == null || pts.length() == 0 || t < s.optLong("down")) return null;
        if (t > strokeEnd(s)) return null;
        JSONArray a = null, b = null;
        for (int i = 0; i < pts.length(); i++) {
            JSONArray q = pts.optJSONArray(i);
            long ms = q.optLong(0);
            if (ms <= t) a = q;
            if (ms >= t && b == null) b = q;
        }
        if (a == null) a = b;
        if (b == null) b = a;
        if (a != b && b.optLong(0) > a.optLong(0)) {
            float f = (t - a.optLong(0)) / (float) (b.optLong(0) - a.optLong(0));
            return new float[]{(float) (a.optDouble(1, 0) + (b.optDouble(1, 0) - a.optDouble(1, 0)) * f),
                    (float) (a.optDouble(2, 0) + (b.optDouble(2, 0) - a.optDouble(2, 0)) * f)};
        }
        return new float[]{(float) a.optDouble(1, 0), (float) a.optDouble(2, 0)};
    }

    // ---------------- 生命周期 ----------------

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        macroId = getIntent().getStringExtra("macroId");
        JSONObject src = macroId == null ? null : MacroStore.get(this, macroId);
        macro = src != null ? clone(src) : null;
        if (macro == null) { finish(); return; }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Night.bg(this));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(14), dp(12), dp(14), dp(6));
        TextView title = new TextView(this);
        title.setText(getString(R.string.macro_stroke_edit, MacroStore.name(macro)));
        title.setTextSize(16f);
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        title.setTextColor(Night.ink(this));
        top.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // v241：帮助图标化收进标题行（小圆 ⓘ 点开同款弹窗），顶上不占整块文字
        TextView helpIcon = new TextView(this);
        helpIcon.setText("ⓘ");
        helpIcon.setTextSize(12f);
        helpIcon.setTextColor(Night.ter(this));
        helpIcon.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable hg = new android.graphics.drawable.GradientDrawable();
        hg.setColor(Night.card(this));
        hg.setCornerRadius(dp(13));
        hg.setStroke(dp(1), Night.edge(this));
        helpIcon.setBackground(hg);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(26), dp(26));
        hlp.setMargins(dp(8), 0, 0, 0);
        helpIcon.setLayoutParams(hlp);
        helpIcon.setOnClickListener(v -> showHelpDialog());
        top.addView(helpIcon);
        top.addView(topBtn(R.string.macro_stroke_save, v -> { dirty = false; saveAndFinish(); }, 1));
        root.addView(top);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setGravity(Gravity.CENTER_VERTICAL);
        row2.setPadding(dp(14), 0, dp(14), dp(10));
        TextView undo = topBtn(R.string.macro_stroke_undo, v -> doUndo());
        ((LinearLayout.LayoutParams) undo.getLayoutParams()).setMargins(0, 0, 0, 0); // 首键贴左对齐
        row2.addView(undo);
        playBtn = topBtn(R.string.macro_stroke_play, v -> togglePlay());
        row2.addView(playBtn);
        addBtn = topBtn(R.string.macro_stroke_add_pen, v -> setAddMode(!addMode));
        row2.addView(addBtn);
        snapBtn = topBtn(R.string.macro_stroke_snap_on, v -> setSnap(!snapOn));
        styleChip(snapBtn, 2); // 默认吸附开，点亮
        row2.addView(snapBtn);
        root.addView(row2);

        StrokeEditView cv = new StrokeEditView(this);
        this.cv = cv;
        root.addView(cv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(14), dp(4), dp(14), dp(4));
        // v232：INVISIBLE 而非 GONE——常占位，选中笔时画布高度不变，不会整体上移
        bar.setVisibility(View.INVISIBLE);
        delBtn = new TextView(this);
        delBtn.setTextSize(13f);
        delBtn.setTextColor(Color.WHITE);
        delBtn.setBackground(fill(0xFFC8473B));
        delBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        delBtn.setOnClickListener(v -> {
            // v238：选中点是删点，只选中笔是删笔
            if (selPt >= 0) {
                cv.deleteSelectedPoint();
            } else if (selStroke >= 0) {
                pendingSnapshot = macro.toString();
                strokes(macro).remove(selStroke);
                selStroke = -1; selPt = -1;
                commitUndo();
                updateBar(); cv.invalidate(); tl.invalidate();
                Toast.makeText(this, R.string.macro_stroke_del_stroke, Toast.LENGTH_SHORT).show();
            }
        });
        bar.addView(delBtn);
        addPtBtn = new TextView(this);
        addPtBtn.setText(R.string.macro_stroke_add_point);
        addPtBtn.setTextSize(13f);
        addPtBtn.setTextColor(Color.WHITE);
        addPtBtn.setBackground(fill(Night.selFill(this)));
        addPtBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        addPtBtn.setVisibility(View.GONE);
        addPtBtn.setOnClickListener(v -> cv.addPointAtPreview());
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        alp.setMargins(dp(8), 0, 0, 0);
        bar.addView(addPtBtn, alp);
        barTxt = new TextView(this);
        barTxt.setTextSize(12f);
        barTxt.setTextColor(Night.sub(this));
        barTxt.setPadding(dp(8), 0, 0, 0);
        bar.addView(barTxt);
        root.addView(bar);

        // v221：时间轴缩放滑动条（像剪辑软件放大缩小）；时间轴左右留边避开全屏手势返回区
        zoom = new android.widget.SeekBar(this);
        zoom.setMax(1000);
        zoom.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar s, int p, boolean fromUser) {
                if (fromUser) setZoom(p / 1000f);
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar s) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar s) {}
        });
        LinearLayout.LayoutParams zlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(24));
        zlp.setMargins(dp(28), dp(2), dp(28), 0);
        root.addView(zoom, zlp);

        StrokeTimelineView tl = new StrokeTimelineView(this);
        this.tl = tl;
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(86));
        tlp.setMargins(dp(28), 0, dp(28), dp(10));
        root.addView(tl, tlp);

        setContentView(root);
    }

    private android.widget.SeekBar zoom;
    private float viewSpan;   // 时间轴视窗跨度；0=全览
    private float viewStart;  // 视窗起点

    /** 缩放：frac 0=全览 1=最小视窗（5% 时长）；保持播放头在视窗内。 */
    private void setZoom(float frac) {
        float dur = durMax(macro);
        float span = dur * (1f - 0.95f * Math.max(0, Math.min(1, frac)));
        float center = viewSpan > 0 ? viewStart + viewSpan / 2f : playT;
        viewSpan = span;
        viewStart = Math.max(0, Math.min(center - span / 2f, dur - span));
        if (playT < viewStart || playT > viewStart + span) playT = Math.max(0, Math.min(dur, center));
        tl.invalidate(); cv.invalidate();
    }

    // ---------------- v237 吸附开关 + 使用说明弹窗 ----------------

    private boolean snapOn = true;
    private TextView snapBtn;

    private void setSnap(boolean on) {
        snapOn = on;
        snapBtn.setText(on ? R.string.macro_stroke_snap_on : R.string.macro_stroke_snap_off);
        styleChip(snapBtn, on ? 2 : 0);
    }

    private void showHelpDialog() {
        androidx.appcompat.app.AlertDialog dlg = new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.macro_help_link)
                .setMessage(getString(R.string.macro_stroke_hint) + "\n" + hintInfo())
                .setPositiveButton(R.string.macro_ok, null)
                .create();
        WorkbenchPresetEditDialog.roundWindow(dlg); // 圆角窗
        dlg.show();
    }

    /** 基准信息：宏存的 w/h vs 当前屏 vs 触点归一范围，排查位置用。 */
    private String hintInfo() {
        float minX = 1, maxX = 0, minY = 1, maxY = 0;
        JSONArray ss = strokes(macro);
        if (ss != null) for (int i = 0; i < ss.length(); i++) {
            JSONObject s = ss.optJSONObject(i);
            JSONArray pts = s == null ? null : s.optJSONArray("pts");
            if (pts == null) continue;
            for (int k = 0; k < pts.length(); k++) {
                JSONArray q = pts.optJSONArray(k);
                minX = Math.min(minX, (float) q.optDouble(1, 0)); maxX = Math.max(maxX, (float) q.optDouble(1, 0));
                minY = Math.min(minY, (float) q.optDouble(2, 0)); maxY = Math.max(maxY, (float) q.optDouble(2, 0));
            }
        }
        if (minX > maxX) { minX = 0; maxX = 0; minY = 0; maxY = 0; }
        android.graphics.Point pt = new android.graphics.Point();
        ((android.view.WindowManager) getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealSize(pt);
        return "宏基准 "
                + macro.optInt("w", 0) + "×" + macro.optInt("h", 0) + " · 当前屏 " + pt.x + "×" + pt.y
                + " · 触点 x[" + fmt(minX) + "," + fmt(maxX) + "] y[" + fmt(minY) + "," + fmt(maxY) + "]";
    }

    private static String fmt(float v) { return String.format("%.2f", v); }

    private StrokeEditView cv;
    private StrokeTimelineView tl;
    private LinearLayout bar;
    private TextView barTxt;

    private void saveAndFinish() {
        stopPlay();
        try {
            MacroStore.update(this, macro);
            Toast.makeText(this, R.string.macro_stroke_saved, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {}
        finish();
    }

    // ---------------- v231 手绘加笔 ----------------

    private boolean addMode = false;
    private TextView addBtn;

    private void setAddMode(boolean on) {
        addMode = on;
        cv.setAddMode(on);
        addBtn.setText(on ? R.string.macro_stroke_add_drawing : R.string.macro_stroke_add_pen);
        styleChip(addBtn, on ? 2 : 0);
        if (on) Toast.makeText(this, R.string.macro_stroke_add_hint, Toast.LENGTH_SHORT).show();
    }

    /** v232：手绘提交——新笔落在播放头（黑线）位置，松手即提交并自动退出绘制模式。 */
    private void commitDraw(JSONArray pts, long down) {
        if (pts == null || pts.length() < 2) return;
        pendingSnapshot = macro.toString();
        JSONArray ss = strokes(macro);
        if (ss == null) { try { macro.put("strokes", new JSONArray()); } catch (Throwable ignored) { return; } }
        JSONObject s = new JSONObject();
        try {
            s.put("down", down);
            s.put("pts", pts);
            strokes(macro).put(s);
        } catch (Throwable ignored) { return; }
        commitUndo();
        setAddMode(false); // 松手即结束，不一直绘制中
        Toast.makeText(this, R.string.macro_stroke_added, Toast.LENGTH_SHORT).show();
        updateBar(); cv.invalidate(); tl.invalidate();
    }

    /** v223：没保存就退出要弹提示问是否保存；保存只认顶栏「保存」键。 */
    @Override public void onBackPressed() {
        if (dirty) {
            androidx.appcompat.app.AlertDialog unsaved = new androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle(R.string.macro_stroke_unsaved)
                    .setPositiveButton(R.string.macro_stroke_save_exit, (d, w) -> { dirty = false; saveAndFinish(); })
                    .setNegativeButton(R.string.macro_stroke_drop_exit, (d, w) -> finish())
                    .setNeutralButton(R.string.macro_cancel, null)
                    .create();
            WorkbenchPresetEditDialog.roundWindow(unsaved); // 圆角窗
            unsaved.show();
            return;
        }
        finish();
    }

    private void doUndo() {
        stopPlay();
        if (undoStack.isEmpty()) { Toast.makeText(this, R.string.macro_stroke_undo_empty, Toast.LENGTH_SHORT).show(); return; }
        try { macro = new JSONObject(undoStack.remove(undoStack.size() - 1)); } catch (Throwable ignored) {}
        selStroke = -1; selPt = -1;
        updateBar(); cv.invalidate(); tl.invalidate();
        Toast.makeText(this, R.string.macro_stroke_undone, Toast.LENGTH_SHORT).show();
    }

    /** 拖拽类操作结束提交快照。 */
    private void commitUndo() {
        if (pendingSnapshot != null) { pushUndo(pendingSnapshot); pendingSnapshot = null; }
    }

    private void togglePlay() {
        playing = !playing;
        playBtn.setText(playing ? R.string.macro_stroke_pause : R.string.macro_stroke_play);
        styleChip(playBtn, playing ? 2 : 0);
        if (playing) {
            playLast = android.os.SystemClock.uptimeMillis();
            playH.post(postPlay);
        } else playH.removeCallbacks(postPlay);
    }

    private final Runnable postPlay = new Runnable() {
        @Override public void run() {
            if (!playing) return;
            long now = android.os.SystemClock.uptimeMillis();
            playT += now - playLast;
            playLast = now;
            if (playT > durMax(macro)) playT = durMax(macro);
            cv.invalidate(); tl.invalidate();
            if (playT < durMax(macro)) playH.post(this);
            else togglePlay(); // 跑到头自动停，按钮文案跟着翻
        }
    };

    private void stopPlay() {
        if (playing) { playing = false; playBtn.setText(R.string.macro_stroke_play); styleChip(playBtn, 0); playH.removeCallbacks(postPlay); }
    }

    // ---------------- 选择状态 ----------------

    void setSelection(int si, int pi) {
        selStroke = si; selPt = pi;
        updateBar();
        cv.invalidate(); tl.invalidate();
    }

    private TextView delBtn;
    private TextView addPtBtn;

    private void updateBar() {
        bar.setVisibility(selStroke >= 0 ? View.VISIBLE : View.INVISIBLE);
        if (selStroke >= 0) {
            delBtn.setText(selPt >= 0 ? R.string.macro_stroke_del_point : R.string.macro_stroke_del_stroke);
            barTxt.setText(selPt >= 0
                    ? getString(R.string.macro_stroke_sel, selStroke + 1) + " · 点 " + (selPt + 1)
                    : getString(R.string.macro_stroke_sel, selStroke + 1));
        }
        // v238：有插点预览才露「添加点」键
        if (addPtBtn != null) addPtBtn.setVisibility(cv != null && cv.previewActive() ? View.VISIBLE : View.GONE);
    }

    // ---------------- 画布视图 ----------------

    class StrokeEditView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float ox, oy, vw, vh;
        private boolean moved, downOnPt, downOnLine;
        private int dSi = -1, dPi = -1, dPi2 = -1;
        private float dF, dMx, dMy;
        private final Runnable lp = new Runnable() {
            @Override public void run() {
                if (moved) return;
                // v238：长按点不再删点——删点改「单击点选中 + 底部红键」
                if (downOnLine && dSi >= 0) {
                    // v237：长按线=整笔拖动（插点改到双击线）
                    wholeDrag = true;
                    wholeSi = dSi;
                    wholeMx = dMx; wholeMy = dMy;
                    JSONArray pts = strokes(macro).optJSONObject(dSi).optJSONArray("pts");
                    wholeOrig = new float[pts.length() * 2];
                    for (int i = 0; i < pts.length(); i++) {
                        wholeOrig[2 * i] = (float) pts.optJSONArray(i).optDouble(1, 0);
                        wholeOrig[2 * i + 1] = (float) pts.optJSONArray(i).optDouble(2, 0);
                    }
                }
                cv.invalidate(); tl.invalidate();
            }
        };

        // v237 整笔拖动 / 吸附；v238 插点预览
        private boolean wholeDrag;
        private int wholeSi = -1;
        private float wholeMx, wholeMy;
        private float[] wholeOrig = new float[0];
        private boolean insShow;
        private int insSi = -1, insSeg = -1;
        private float insF;
        private float[] dragOrig = new float[0]; // v239 拖前全笔坐标快照

        private static float c01(float v) { return Math.max(0f, Math.min(1f, v)); }

        boolean previewActive() { return insShow && insSi >= 0; }

        /** v238：删选中点（底部红键）。 */
        void deleteSelectedPoint() {
            if (selStroke < 0 || selPt < 0 || selStroke >= strokes(macro).length()) return;
            pendingSnapshot = macro.toString();
            JSONArray pts = strokes(macro).optJSONObject(selStroke).optJSONArray("pts");
            pts.remove(selPt);
            if (pts.length() == 0) { strokes(macro).remove(selStroke); selStroke = -1; }
            selPt = -1; insShow = false;
            commitUndo(); updateBar(); invalidate(); tl.invalidate();
            Toast.makeText(MacroStrokeEditActivity.this, R.string.macro_stroke_pt_deleted, Toast.LENGTH_SHORT).show();
        }

        /** v238：在预览位置插点（底部按钮）。 */
        void addPointAtPreview() {
            if (!previewActive()) return;
            pendingSnapshot = macro.toString();
            insertPointAt(insSi, insSeg, insF);
            commitUndo();
            insShow = false;
            Toast.makeText(MacroStrokeEditActivity.this, R.string.macro_stroke_pt_inserted, Toast.LENGTH_SHORT).show();
            invalidate(); tl.invalidate();
        }

        private int dispW = 1080, dispH = 2400;

        StrokeEditView(android.content.Context c) {
            super(c);
            // v221：跟回放同基准——用当前屏尺寸算比例，不用宏存的旧 w/h
            try {
                android.graphics.Point pt = new android.graphics.Point();
                ((android.view.WindowManager) c.getSystemService(android.content.Context.WINDOW_SERVICE))
                        .getDefaultDisplay().getRealSize(pt);
                if (pt.x > 0 && pt.y > 0) { dispW = pt.x; dispH = pt.y; }
            } catch (Throwable ignored) {}
        }

        private void geom() {
            float w = getWidth(), h = getHeight();
            float scale = Math.min(w / dispW, h / dispH);
            float bw = dispW * scale, bh = dispH * scale;
            // v231：缩放/平移折进映射——ox/oy/vw/vh 即最终视图坐标，
            // 后面绘制、命中、拖拽反算天然共用同一套基准
            ox = panX + z * (w - bw) / 2f;
            oy = panY + z * (h - bh) / 2f;
            vw = bw * z; vh = bh * z;
        }

        // v231：双指缩放/平移 + 手绘加笔
        private float z = 1f, panX = 0f, panY = 0f;
        private boolean pinching;
        private float prevDist = -1f, prevCx, prevCy, lastTap;
        private boolean addMode;
        private JSONArray drawPts;
        private long drawT0;
        // v235：手绘点的时间必须是绝对毫秒（格式约定：down=起点，pts 为绝对时间）。
        // 旧版点从 0 起算，黑线不在最左时条反画/回放错位，看着像「缺失」
        private long drawBase, drawDown;

        void setAddMode(boolean on) { addMode = on; if (!on) drawPts = null; }

        private float[] normOf(float x, float y) {
            return new float[]{(x - ox) / vw, (y - oy) / vh};
        }

        private void addDrawPoint(float x, float y, long ms) {
            float[] n = normOf(x, y);
            JSONArray q = new JSONArray();
            try { q.put(ms); q.put(n[0]); q.put(n[1]); } catch (Throwable ignored) {}
            try { drawPts.put(q); } catch (Throwable ignored) {}
        }

        /** 双指介入时清掉单指编辑的半截状态，防抬手误提交。 */
        private void mode2Reset() {
            dSi = -1; dPi = -1; dPi2 = -1;
            downOnPt = downOnLine = false;
            moved = true;
        }

        @Override protected void onDraw(Canvas canvas) {
            geom();
            canvas.drawColor(Night.on(getContext()) ? 0xFF191C21 : 0xFFFAFBFC);
            p.setStyle(Paint.Style.STROKE); p.setColor(Night.on(getContext()) ? 0xFF262B31 : 0xFFE7EAEE); p.setStrokeWidth(dp(1));
            for (int i = 1; i < 10; i++) {
                float x = ox + vw * i / 10f, y = oy + vh * i / 10f;
                canvas.drawLine(x, oy, x, oy + vh, p);
                canvas.drawLine(ox, y, ox + vw, y, p);
            }
            // v230：屏幕矩形描边框（跟时间轴卡片同色），左右边界看得见
            p.setStyle(Paint.Style.STROKE); p.setColor(Night.on(getContext()) ? 0xFF2E333A : 0xFFE9EBEF); p.setStrokeWidth(dp(1));
            canvas.drawRect(ox, oy, ox + vw, oy + vh, p);
            JSONArray ss = strokes(macro);
            if (ss == null) return;
            for (int si = 0; si < ss.length(); si++) {
                JSONObject s = ss.optJSONObject(si);
                JSONArray pts = s == null ? null : s.optJSONArray("pts");
                if (pts == null || pts.length() == 0) continue;
                boolean sel = si == selStroke;
                p.setColor(COLORS[si % COLORS.length]);
                p.setAlpha(sel ? 255 : 190);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(sel ? dp(3.5f) : dp(2.5f));
                p.setStrokeJoin(Paint.Join.ROUND);
                for (int i = 0; i < pts.length() - 1; i++) {
                    canvas.drawLine(px(pts.optJSONArray(i), vw, ox), py(pts.optJSONArray(i), vh, oy),
                            px(pts.optJSONArray(i + 1), vw, ox), py(pts.optJSONArray(i + 1), vh, oy), p);
                }
                p.setAlpha(255);
                p.setStyle(Paint.Style.FILL);
                canvas.drawCircle(px(pts.optJSONArray(0), vw, ox), py(pts.optJSONArray(0), vh, oy), dp(5), p);
                if (pts.length() > 1) {
                    float ax = px(pts.optJSONArray(pts.length() - 2), vw, ox);
                    float ay = py(pts.optJSONArray(pts.length() - 2), vh, oy);
                    float bx = px(pts.optJSONArray(pts.length() - 1), vw, ox);
                    float by = py(pts.optJSONArray(pts.length() - 1), vh, oy);
                    float ang = (float) Math.atan2(by - ay, bx - ax);
                    canvas.save(); canvas.rotate((float) Math.toDegrees(ang), bx, by);
                    Path path = new Path();
                    path.moveTo(bx + dp(8), by);
                    path.lineTo(bx - dp(4), by - dp(5));
                    path.lineTo(bx - dp(4), by + dp(5));
                    path.close();
                    canvas.drawPath(path, p);
                    canvas.restore();
                }
                if (sel) for (int i = 0; i < pts.length(); i++) {
                    float x = px(pts.optJSONArray(i), vw, ox), y = py(pts.optJSONArray(i), vh, oy);
                    p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE);
                    canvas.drawCircle(x, y, dp(6), p);
                    p.setColor(COLORS[si % COLORS.length]);
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(2));
                    canvas.drawCircle(x, y, dp(6), p);
                    if (i == selPt) canvas.drawCircle(x, y, dp(10), p);
                }
            }
            // v231：手绘中的预览笔
            if (drawPts != null && drawPts.length() > 0) {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(3)); p.setAlpha(255);
                p.setColor(COLORS[ss.length() % COLORS.length]);
                for (int i = 0; i < drawPts.length() - 1; i++) {
                    canvas.drawLine(px(drawPts.optJSONArray(i), vw, ox), py(drawPts.optJSONArray(i), vh, oy),
                            px(drawPts.optJSONArray(i + 1), vw, ox), py(drawPts.optJSONArray(i + 1), vh, oy), p);
                }
            }
            // 播放头此刻位置
            for (int si = 0; si < ss.length(); si++) {
                JSONObject s = ss.optJSONObject(si);
                if (s == null) continue;
                float[] pos = posAt(s, playT);
                if (pos == null) continue;
                float x = ox + pos[0] * vw, y = oy + pos[1] * vh;
                p.setStyle(Paint.Style.FILL); p.setColor(COLORS[si % COLORS.length]); p.setAlpha(255);
                canvas.drawCircle(x, y, dp(7), p);
                p.setStyle(Paint.Style.STROKE); p.setColor(Color.WHITE); p.setStrokeWidth(dp(2.5f));
                canvas.drawCircle(x, y, dp(7), p);
            }
            // v238：插点预览标记（单击线后显示，底部按钮提交）
            if (insShow && insSi >= 0 && insSi < ss.length()) {
                JSONArray pts = ss.optJSONObject(insSi).optJSONArray("pts");
                if (pts != null && insSeg + 1 < pts.length()) {
                    JSONArray a = pts.optJSONArray(insSeg), b = pts.optJSONArray(insSeg + 1);
                    float x = ox + (float) (a.optDouble(1, 0) + (b.optDouble(1, 0) - a.optDouble(1, 0)) * insF) * vw;
                    float y = oy + (float) (a.optDouble(2, 0) + (b.optDouble(2, 0) - a.optDouble(2, 0)) * insF) * vh;
                    p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE);
                    canvas.drawCircle(x, y, dp(7), p);
                    p.setStyle(Paint.Style.STROKE); p.setColor(COLORS[insSi % COLORS.length]); p.setStrokeWidth(dp(2));
                    canvas.drawCircle(x, y, dp(7), p);
                    canvas.drawLine(x - dp(3), y, x + dp(3), y, p);
                    canvas.drawLine(x, y - dp(3), x, y + dp(3), p);
                }
            }
            // 选中点气泡
            if (selStroke >= 0 && selPt >= 0 && selStroke < ss.length()) {
                JSONArray pts = ss.optJSONObject(selStroke).optJSONArray("pts");
                if (pts != null && selPt < pts.length()) {
                    JSONArray q = pts.optJSONArray(selPt);
                    String txt = "(" + Math.round(q.optDouble(1, 0) * macro.optInt("w", 1080)) + ","
                            + Math.round(q.optDouble(2, 0) * macro.optInt("h", 2400)) + ")  " + q.optLong(0) + "ms";
                    p.setTextSize(dp(11));
                    float tw = p.measureText(txt);
                    float bx = px(q, vw, ox) + dp(10), by = py(q, vh, oy) - dp(28);
                    if (bx + tw + dp(14) > getWidth()) bx = px(q, vw, ox) - tw - dp(24);
                    if (by < dp(2)) by = py(q, vh, oy) + dp(12);
                    p.setStyle(Paint.Style.FILL); p.setColor(0xFF1C1E23);
                    canvas.drawRoundRect(bx, by, bx + tw + dp(14), by + dp(22), dp(6), dp(6), p);
                    p.setColor(Color.WHITE);
                    canvas.drawText(txt, bx + dp(7), by + dp(15), p);
                }
            }
        }

        private void insertPointAt(int si, int seg, float f) {
            JSONArray pts = strokes(macro).optJSONObject(si).optJSONArray("pts");
            if (seg < 0 || seg + 1 >= pts.length()) return;
            JSONArray a = pts.optJSONArray(seg), b = pts.optJSONArray(seg + 1);
            JSONArray q = new JSONArray();
            try {
                q.put(Math.round(a.optLong(0) + (b.optLong(0) - a.optLong(0)) * f));
                q.put(a.optDouble(1, 0) + (b.optDouble(1, 0) - a.optDouble(1, 0)) * f);
                q.put(a.optDouble(2, 0) + (b.optDouble(2, 0) - a.optDouble(2, 0)) * f);
            } catch (Throwable ignored) { return; }
            try { pts.put(seg + 1, q); } catch (Throwable ignored) { return; }
            selStroke = si; selPt = -1; updateBar();
        }

        private int hitPoint(float mx, float my) {
            geom();
            JSONArray ss = strokes(macro);
            dSi = -1; dPi = -1;
            if (ss == null) return -1;
            float thr = dp(20);
            int n = ss.length();
            int[] order = new int[n];
            for (int i = 0; i < n; i++) order[i] = i;
            if (selStroke >= 0 && selStroke < n) {
                order = new int[n];
                order[0] = selStroke;
                for (int i = 0, k = 1; i < n; i++) if (i != selStroke) order[k++] = i;
            }
            for (int si : order) {
                JSONObject s = ss.optJSONObject(si);
                JSONArray pts = s == null ? null : s.optJSONArray("pts");
                if (pts == null) continue;
                for (int i = 0; i < pts.length(); i++) {
                    float x = px(pts.optJSONArray(i), vw, ox), y = py(pts.optJSONArray(i), vh, oy);
                    if (Math.hypot(mx - x, my - y) < thr) { dSi = si; dPi = i; return i; }
                }
            }
            return -1;
        }

        /** 命中线：{si, seg, f} 存字段；无命中 false。 */
        private boolean hitLine(float mx, float my) {
            geom();
            JSONArray ss = strokes(macro);
            if (ss == null) return false;
            float thr = dp(14), bd = thr;
            dSi = -1; dF = 0; dPi2 = -1;
            for (int si = 0; si < ss.length(); si++) {
                JSONObject s = ss.optJSONObject(si);
                JSONArray pts = s == null ? null : s.optJSONArray("pts");
                if (pts == null) continue;
                for (int i = 0; i < pts.length() - 1; i++) {
                    float ax = px(pts.optJSONArray(i), vw, ox), ay = py(pts.optJSONArray(i), vh, oy);
                    float bx = px(pts.optJSONArray(i + 1), vw, ox), by = py(pts.optJSONArray(i + 1), vh, oy);
                    float dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy;
                    if (l2 < 1) continue;
                    float f = Math.max(0, Math.min(1, ((mx - ax) * dx + (my - ay) * dy) / l2));
                    float d = (float) Math.hypot(mx - (ax + dx * f), my - (ay + dy * f));
                    if (d < bd) { bd = d; dSi = si; dPi2 = i; dF = f; }
                }
            }
            return dSi >= 0;
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            int act = e.getActionMasked();
            int ptr = e.getPointerCount();
            float mx = e.getX(), my = e.getY();
            // v231：双击复位缩放/平移（只在 zoom 过/pan 过时生效，否则走正常点按）
            if (act == MotionEvent.ACTION_DOWN && ptr == 1 && (z > 1.01f || panX != 0f || panY != 0f)) {
                if (e.getEventTime() - lastTap < 300) {
                    z = 1f; panX = 0f; panY = 0f; invalidate(); return true;
                }
                lastTap = e.getEventTime();
            }
            // v231：双指捏合缩放 / 双指拖动平移，让位给单指编辑手势
            if (ptr >= 2) {
                if (!pinching) {
                    pinching = true;
                    removeCallbacks(lp);
                    drawPts = null;
                    mode2Reset();
                }
                float d = (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
                float cx = (e.getX(0) + e.getX(1)) / 2f, cy = (e.getY(0) + e.getY(1)) / 2f;
                if (prevDist > 0) {
                    float nz = Math.max(1f, Math.min(8f, z * d / prevDist));
                    panX += cx - prevCx; panY += cy - prevCy;
                    panX = cx - (cx - panX) * (nz / z);
                    panY = cy - (cy - panY) * (nz / z);
                    z = nz;
                }
                prevDist = d; prevCx = cx; prevCy = cy;
                invalidate();
                return true;
            }
            pinching = false; prevDist = -1f;
            // v231：手绘加笔模式——单指划一笔 = 新触点
            if (addMode) {
                switch (act) {
                    case MotionEvent.ACTION_DOWN:
                        drawT0 = e.getEventTime();
                        drawDown = drawBase = Math.round(playT); // 起点=落笔时播放头位置
                        drawPts = new JSONArray();
                        addDrawPoint(mx, my, drawBase);
                        invalidate();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (drawPts != null && drawPts.length() > 0) {
                            JSONArray la = drawPts.optJSONArray(drawPts.length() - 1);
                            float lx = ox + (float) la.optDouble(1, 0) * vw;
                            float ly = oy + (float) la.optDouble(2, 0) * vh;
                            if (Math.hypot(mx - lx, my - ly) >= dp(6)) {
                                addDrawPoint(mx, my,
                                        Math.round(drawBase + (e.getEventTime() - drawT0)));
                            }
                        }
                        invalidate();
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        commitDraw(drawPts, drawDown);
                        drawPts = null;
                        invalidate();
                        return true;
                }
                return true;
            }
            switch (act) {
                case MotionEvent.ACTION_DOWN:
                    dMx = mx; dMy = my; moved = false;
                    removeCallbacks(lp);
                    int pi = hitPoint(mx, my);
                    if (pi >= 0) {
                        downOnPt = true; downOnLine = false;
                        pendingSnapshot = macro.toString(); // 拖前抓快照，拖完提交
                        insShow = false; // 选点时清插点预览
                        // v239：拖前快照全笔坐标——磁吸邻点按「原始+增量×权重」覆写
                        JSONArray pts0 = strokes(macro).optJSONObject(dSi).optJSONArray("pts");
                        dragOrig = new float[pts0.length() * 2];
                        for (int i = 0; i < pts0.length(); i++) {
                            dragOrig[2 * i] = (float) pts0.optJSONArray(i).optDouble(1, 0);
                            dragOrig[2 * i + 1] = (float) pts0.optJSONArray(i).optDouble(2, 0);
                        }
                        setSelection(dSi, dPi);
                        postDelayed(lp, LP_MS);
                    } else if (hitLine(mx, my)) {
                        downOnPt = false; downOnLine = true;
                        postDelayed(lp, LP_MS);
                    } else {
                        insShow = false; // 点空白清插点预览
                        downOnPt = downOnLine = false;
                        setSelection(-1, -1);
                    }
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (Math.hypot(mx - dMx, my - dMy) > dp(6)) {
                        if (!moved) removeCallbacks(lp);
                        moved = true;
                    }
                    if (wholeDrag && moved && wholeSi >= 0) {
                        // v237：整笔跟手平移
                        geom();
                        JSONArray pts = strokes(macro).optJSONObject(wholeSi).optJSONArray("pts");
                        float dxn = (mx - wholeMx) / vw, dyn = (my - wholeMy) / vh;
                        for (int i = 0; i < pts.length(); i++) {
                            try {
                                pts.optJSONArray(i).put(1, c01(wholeOrig[2 * i] + dxn));
                                pts.optJSONArray(i).put(2, c01(wholeOrig[2 * i + 1] + dyn));
                            } catch (Throwable ignored) {}
                        }
                        invalidate();
                    } else if (downOnPt && moved && dSi >= 0) {
                        geom();
                        JSONArray pts = strokes(macro).optJSONObject(dSi).optJSONArray("pts");
                        JSONArray q = pts.optJSONArray(dPi);
                        float dxn = (mx - dMx) / vw, dyn = (my - dMy) / vh;
                        try {
                            q.put(1, c01(dragOrig[2 * dPi] + dxn));
                            q.put(2, c01(dragOrig[2 * dPi + 1] + dyn));
                            // v239：吸附开=同笔邻点磁吸跟动，权重随距离衰减
                            if (snapOn) {
                                for (int i = 0; i < pts.length(); i++) {
                                    int dist = Math.abs(i - dPi);
                                    if (dist == 0) continue;
                                    float w = (float) Math.pow(0.35, dist);
                                    if (w < 0.01) continue;
                                    pts.optJSONArray(i).put(1, c01(dragOrig[2 * i] + dxn * w));
                                    pts.optJSONArray(i).put(2, c01(dragOrig[2 * i + 1] + dyn * w));
                                }
                            }
                        } catch (Throwable ignored) {}
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    removeCallbacks(lp);
                    if (moved && downOnPt) commitUndo();
                    if (wholeDrag && moved) commitUndo(); // 整笔拖提交
                    wholeDrag = false;
                    if (downOnLine && !moved) {
                        // v238：单击线标出插点预览位置，底部按钮提交（先设预览再 updateBar）
                        insShow = true; insSi = dSi; insSeg = dPi2; insF = dF;
                        setSelection(dSi, -1);
                    }
                    if (downOnPt && !moved) insShow = false;
                    if (!moved) pendingSnapshot = null;
                    downOnPt = downOnLine = false;
                    invalidate();
                    return true;
            }
            return super.onTouchEvent(e);
        }
    }

    // ---------------- 时间轴视图 ----------------

    class StrokeTimelineView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private String tlSnap;
        private int mode = 0; // 1=平移笔 2=拉伸 3=scrub 4=平移视窗 0=待定
        private int tSi = -1;
        private float tStartT, tStartDown, tStartEnd, panStartT, panStartView;
        private int downBar = -1;   // 按在笔条上的笔号（长按才进入编辑）
        private int downZone = 1;   // 按下时判定：1=平移 2=右端拉伸
        private float downX, lastX;
        // v224：按下时快照原始时间——每帧用「原始值+增量」绝对覆写，
        // 旧版在已改值上累加增量，时间 runaway 导致笔条变窄/抖动
        private long[] origTimes = new long[0];
        private long origDown;
        private int[] laneCache = new int[0]; // v236：onDraw 算好的分轨，触控命中共用

        /** 笔条长按 500ms 才进入平移/拉伸，避免误拖；平移还是拉伸看按下位置。 */
        private final Runnable lpBar = new Runnable() {
            @Override public void run() {
                if (downBar < 0 || mode != 0) return;
                mode = downZone;
                invalidate();
            }
        };

        private float clampT(float t) { return Math.max(0, Math.min(durMax(macro), t)); }

        StrokeTimelineView(android.content.Context c) { super(c); }

        private float winSpan() { return viewSpan > 0 ? viewSpan : durMax(macro); }
        private float t2x(float t) { return dp(10) + (t - viewStart) / winSpan() * (getWidth() - dp(20)); }
        private float x2t(float x) { return viewStart + (x - dp(10)) / (getWidth() - dp(20)) * winSpan(); }

        @Override protected void onDraw(Canvas canvas) {
            float W = getWidth(), H = getHeight();
            // v221：圆角卡片+外边框，刻度行和笔条行分离，都收在卡片里
            p.setStyle(Paint.Style.FILL); p.setColor(Night.card(getContext()));
            canvas.drawRoundRect(dp(2), dp(2), W - dp(2), H - dp(2), dp(14), dp(14), p);
            p.setStyle(Paint.Style.STROKE); p.setColor(Night.on(getContext()) ? 0xFF2E333A : 0xFFE9EBEF); p.setStrokeWidth(dp(1));
            canvas.drawRoundRect(dp(2), dp(2), W - dp(2), H - dp(2), dp(14), dp(14), p);
            // v227：内容裁进圆角卡片——笔条起点在视窗外/拖出边界时不再画到卡外灰底上
            android.graphics.Path clip = new android.graphics.Path();
            clip.addRoundRect(dp(2), dp(2), W - dp(2), H - dp(2), dp(14), dp(14), android.graphics.Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clip);
            // v236：时间区间重叠分轨——重叠的笔各占一行，不重叠的挤同一行
            JSONArray ss = strokes(macro);
            if (ss == null) ss = new JSONArray();
            int n = ss.length();
            int[] laneOf = new int[n];
            long[] laneEnd = new long[32];
            int laneCnt = 0;
            for (int si = 0; si < n; si++) {
                JSONObject s = ss.optJSONObject(si);
                long d = s == null ? 0 : s.optLong("down");
                long e = s == null ? 0 : strokeEnd(s);
                int ln = 0;
                while (ln < laneCnt && laneEnd[ln] > d) ln++;
                if (ln >= laneCnt) laneCnt = Math.min(32, laneCnt + 1);
                if (ln < 32) laneEnd[ln] = e;
                laneOf[si] = ln;
            }
            laneCache = laneOf;
            float top = dp(8), barH = dp(20), gap = dp(3);
            float need = top + laneCnt * (barH + gap) + dp(4) + dp(22);
            if (H < need) { // 多轨装不下：加高重排
                android.widget.LinearLayout.LayoutParams lp =
                        (android.widget.LinearLayout.LayoutParams) getLayoutParams();
                lp.height = (int) need;
                setLayoutParams(lp);
                return;
            }
            if (laneCnt == 1 && H > dp(86) + 2) { // 回到单轨：收高度
                android.widget.LinearLayout.LayoutParams lp =
                        (android.widget.LinearLayout.LayoutParams) getLayoutParams();
                lp.height = dp(86);
                setLayoutParams(lp);
                return;
            }
            float tickTop = top + laneCnt * (barH + gap) + dp(4);
            float tickBottom = H - dp(16);
            long dm = durMax(macro);
            float span = winSpan();
            // v226：刻度步自适应——像素间距至少容下一个标签宽，放大时标签不挤
            float pxPerMs = (W - dp(20)) / span;
            p.setTextSize(dp(10));
            float labW = p.measureText("0.0s");
            long step = 5000;
            for (long cand : new long[]{100, 200, 500, 1000, 2000, 5000}) {
                step = cand;
                if (cand * pxPerMs >= labW + dp(10)) break;
            }
            // v229：刻度向左右各多画一步，出界交给圆角 clipPath 裁，滑进滑出
            long first = (long) Math.floor((viewStart - step) / step) * step;
            for (long t = first; t <= Math.min(dm, viewStart + span + step); t += step) {
                float x = t2x(t);
                p.setStyle(Paint.Style.STROKE); p.setColor(Night.on(getContext()) ? 0xFF262B31 : 0xFFE7EAEE); p.setStrokeWidth(dp(1));
                canvas.drawLine(x, tickTop, x, tickBottom, p);
                String lab = String.format("%.1fs", t / 1000f);
            p.setStyle(Paint.Style.FILL); p.setColor(Night.ter(getContext())); p.setTextSize(dp(10));
                canvas.drawText(lab, x + dp(3), H - dp(5), p);
            }
            for (int si = 0; si < n; si++) {
                JSONObject s = ss.optJSONObject(si);
                if (s == null) continue;
                float y0 = top + laneOf[si] * (barH + gap);
                float x0 = t2x(s.optLong("down")), x1 = t2x(strokeEnd(s));
                p.setStyle(Paint.Style.FILL);
                p.setColor(COLORS[si % COLORS.length]);
                p.setAlpha(si == selStroke ? 255 : 200);
                canvas.drawRoundRect(x0, y0, Math.max(x0 + dp(6), x1), y0 + barH, dp(6), dp(6), p);
                p.setAlpha(255);
                if (si == selStroke) {
                    p.setStyle(Paint.Style.STROKE); p.setColor(Night.ink(getContext())); p.setStrokeWidth(dp(1.5f));
                    canvas.drawRoundRect(x0, y0, Math.max(x0 + dp(6), x1), y0 + barH, dp(6), dp(6), p);
                }
                p.setColor(Color.WHITE); p.setTextSize(dp(11));
                canvas.drawText("#" + (si + 1), x0 + dp(4), y0 + barH - dp(6), p);
            }
            float px = t2x(playT);
            p.setColor(Night.ink(getContext())); p.setStrokeWidth(dp(2)); p.setStyle(Paint.Style.STROKE);
            canvas.drawLine(px, top - dp(2), px, tickBottom + dp(3), p);
            p.setStyle(Paint.Style.FILL);
            canvas.drawCircle(px, top - dp(2), dp(5), p);
            canvas.restore();
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    tlSnap = macro.toString();
                    downX = x; lastX = x; downBar = -1;
                    removeCallbacks(lpBar);
                    if (Math.abs(x - t2x(playT)) < dp(18)) {
                        mode = 3; playT = clampT(x2t(x)); invalidate(); cv.invalidate();
                        return true;
                    }
                    JSONArray ss = strokes(macro);
                    if (ss != null) for (int si = 0; si < ss.length(); si++) {
                        JSONObject s = ss.optJSONObject(si);
                        if (s == null) continue;
                        float x0 = t2x(s.optLong("down")), x1 = t2x(strokeEnd(s));
                        // v236：命中按笔条所在轨的 y 范围
                        float y0 = dp(8) + (si < laneCache.length ? laneCache[si] : 0) * (dp(20) + dp(3));
                        if (y >= y0 - dp(3) && y <= y0 + dp(20) + dp(3) && x >= x0 - dp(6) && x <= x1 + dp(6)) {
                            downBar = si;
                            downZone = x > x1 - dp(10) ? 2 : 1;
                            tSi = si; tStartT = x2t(x); tStartDown = s.optLong("down"); tStartEnd = strokeEnd(s);
                            JSONArray pts0 = s.optJSONArray("pts");
                            origDown = (long) tStartDown;
                            origTimes = pts0 == null ? new long[0] : new long[pts0.length()];
                            if (pts0 != null) for (int i = 0; i < pts0.length(); i++) origTimes[i] = pts0.optJSONArray(i).optLong(0);
                            mode = 0;
                            setSelection(si, -1);
                            postDelayed(lpBar, 500); // 长按笔条才进入编辑
                            return true;
                        }
                    }
                    // 空白/刻度行：点按=播放头跳过去；拖动=跟手（放大时=平移视窗）
                    mode = 0;
                    panStartT = x2t(x); panStartView = viewStart;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    lastX = x;
                    if (mode == 3) { playT = clampT(x2t(x)); invalidate(); cv.invalidate(); return true; }
                    if (mode == 4) {
                        // v225：增量用像素×固定比例换算；旧版用 x2t(x) 算增量，
                        // 而 x2t 依赖正在变的 viewStart，反馈环导致左右抖
                        float dur = durMax(macro);
                        float span = viewSpan > 0 ? viewSpan : dur;
                        float dt = (x - downX) / (getWidth() - dp(20)) * span;
                        viewStart = Math.max(0, Math.min(panStartView - dt, dur - span));
                        invalidate();
                        return true;
                    }
                    if (mode == 0) {
                        if (Math.abs(x - downX) > dp(6)) {
                            removeCallbacks(lpBar);
                            if (downBar >= 0) { mode = 3; playT = clampT(x2t(x)); } // 没长按就拖=当跟手，不编辑
                            else if (viewSpan > 0) { mode = 4; }
                            else { mode = 3; playT = clampT(x2t(x)); }
                            invalidate(); cv.invalidate();
                        }
                        return true;
                    }
                    JSONObject s = strokes(macro).optJSONObject(tSi);
                    if (s == null) return true;
                    float t = x2t(x);
                    JSONArray pts = s.optJSONArray("pts");
                    if (pts == null) return true;
                    if (mode == 1) {
                        // 平移：原始 down/时间 + 总增量，绝对覆写
                        long d = Math.round(Math.max(t - tStartT, -origDown));
                        try { s.put("down", origDown + d); } catch (Throwable ignored) { return true; }
                        for (int i = 0; i < pts.length(); i++) {
                            JSONArray q = pts.optJSONArray(i);
                            try { q.put(0, origTimes[i] + d); } catch (Throwable ignored) {}
                        }
                    } else {
                        // 拉伸：原始时间为锚缩放；比例钳住，不塌缩不抖
                        float span0 = Math.max(1, tStartEnd - origDown);
                        float f = (t - origDown) / span0;
                        f = Math.max(0.15f, Math.min(8f, f));
                        for (int i = 0; i < pts.length(); i++) {
                            JSONArray q = pts.optJSONArray(i);
                            try { q.put(0, Math.round(origDown + (origTimes[i] - origDown) * f)); } catch (Throwable ignored) {}
                        }
                    }
                    invalidate(); cv.invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    removeCallbacks(lpBar);
                    // 点空白（没拖）= 播放头跳到点的位置
                    if (mode == 0 && downBar < 0) {
                        playT = clampT(x2t(downX)); invalidate(); cv.invalidate();
                    }
                    if ((mode == 1 || mode == 2) && tlSnap != null) { pushUndo(tlSnap); tlSnap = null; }
                    mode = 0; downBar = -1;
                    return true;
            }
            return super.onTouchEvent(e);
        }
    }

    // ---------------- 小工具 ----------------

    /** 顶栏胶囊按钮 v240：0=白底细边 1=深色主操作 2=点亮（开关激活/播放中）。 */
    private TextView topBtn(int res, View.OnClickListener l) { return topBtn(res, l, 0); }

    private TextView topBtn(int res, View.OnClickListener l, int style) {
        TextView tv = new TextView(this);
        tv.setText(res);
        tv.setTextSize(13f);
        tv.setPadding(dp(14), dp(7), dp(14), dp(7));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(8), 0, 0, 0);
        tv.setLayoutParams(lp);
        styleChip(tv, style);
        tv.setOnClickListener(l);
        return tv;
    }

    private void styleChip(TextView tv, int style) {
        android.graphics.drawable.GradientDrawable g = fill(style == 1 ? Night.selFill(this) : style == 2 ? Night.sel(this) : Night.card(this));
        if (style != 1) g.setStroke(dp(1), style == 2 ? Night.slateText(this) : Night.edge(this));
        tv.setBackground(g);
        tv.setTextColor(style == 1 ? Night.selFillText(this) : style == 2 ? Night.ink(this) : Night.slateText(this));
    }

    /** 圆角胶囊底，半径 16dp≈全圆角。 */
    private android.graphics.drawable.GradientDrawable fill(int color) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(16));
        return g;
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
