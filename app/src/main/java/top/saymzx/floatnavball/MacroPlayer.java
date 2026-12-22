package top.saymzx.floatnavball;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.Point;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.WindowManager;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * #24 操作录制：回放。
 * 单宏：dispatchGesture 按录下的时间轴重放（多指 = 多条 Stroke 并行）。
 * 组合：按步骤顺序跑（宏步骤 或 系统动作步骤），每步后等 gap 毫秒；组的 repeat/interval 控制循环。
 * repeat=0 无限循环（直到点「停止回放」气泡），>0 有限次；每次之间隔 interval 毫秒。
 */
public final class MacroPlayer {

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static volatile boolean playing = false;
    private static Context appCtx;
    private static NavBallAccessibilityService svc;
    private static JSONObject macro;        // 单宏模式下要放的宏
    private static JSONObject group;        // 组合模式下非 null
    private static JSONArray groupSteps;
    private static int stepIdx;
    private static boolean infinite;
    private static int remaining;
    private static long interval;
    private static int sw, sh;

    private MacroPlayer() {}

    public static boolean isPlaying() { return playing; }

    /** 回放一个宏（正在放就先停）。 */
    public static void toggle(Context ctx, String macroId) {
        if (playing) { stop(ctx); return; }
        play(ctx, macroId);
    }

    /** 回放一个组合（正在放就先停）。 */
    public static void toggleGroup(Context ctx, String groupId) {
        if (playing) { stop(ctx); return; }
        playGroup(ctx, groupId);
    }

    /** 公共开头：拿无障碍服务、藏球、显示停止气泡。 */
    private static boolean begin(Context ctx, int repeat, long iv) {
        Context app = ctx.getApplicationContext();
        NavBallAccessibilityService s = NavBallAccessibilityService.getInstance();
        if (s == null) {
            Toast.makeText(app, R.string.macro_need_a11y, Toast.LENGTH_LONG).show();
            return false;
        }
        appCtx = app;
        svc = s;
        infinite = repeat == 0;
        remaining = repeat;
        interval = iv;
        try {
            WindowManager wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
            Point pt = new Point();
            wm.getDefaultDisplay().getRealSize(pt);
            sw = pt.x; sh = pt.y;
        } catch (Throwable ignored) {}
        playing = true;
        try {
            Intent i = new Intent(app, FloatBallService.class);
            i.setAction(FloatBallService.ACTION_MACRO_HIDE);
            app.startService(i);
        } catch (Throwable ignored) {}
        svc.showMacroTouch();
        svc.showMacroStopBubble(() -> stop(appCtx));
        // 稍等一下再派第一手：ACTION_MACRO_HIDE 是 startService 异步送的，等它把球/菜单窗口
        // 藏好、去掉可触摸后再放，否则第一下触摸可能被还没收掉的菜单窗吃掉。
        H.postDelayed(MacroPlayer::playPass, 200);
        return true;
    }

    public static void play(Context ctx, String macroId) {
        Context app = ctx.getApplicationContext();
        JSONObject m = MacroStore.get(app, macroId);
        if (m == null) {
            Toast.makeText(app, R.string.macro_not_found, Toast.LENGTH_SHORT).show();
            return;
        }
        group = null;
        groupSteps = null;
        macro = m;
        begin(ctx, MacroStore.repeat(m), MacroStore.interval(m));
    }

    public static void playGroup(Context ctx, String groupId) {
        Context app = ctx.getApplicationContext();
        JSONObject g = MacroStore.getGroup(app, groupId);
        if (g == null) {
            Toast.makeText(app, R.string.macro_not_found, Toast.LENGTH_SHORT).show();
            return;
        }
        macro = null;
        group = g;
        groupSteps = g.optJSONArray("steps");
        begin(ctx, MacroStore.repeat(g), MacroStore.interval(g));
    }

    public static void stop(Context ctx) {
        if (!playing) return;
        playing = false;
        H.removeCallbacksAndMessages(null);
        final Context c = ctx != null ? ctx : appCtx;
        // 光把 playing 置 false 停不掉已经派发出去的那一手手势（它会按自己的时长放完）。
        // 系统规定：再派一个新 gesture 会把正在进行的旧手势取消 → 在「停止回放」气泡自己身上派一个点按，
        // 既取消了旧手势，这一点也不会落到别的 app 上。等这点按落完再收气泡/恢复球。
        boolean cancelDispatched = false;
        try { if (svc != null) cancelDispatched = svc.cancelMacroGestureByBubbleTap(); } catch (Throwable ignored) {}
        if (cancelDispatched) {
            H.postDelayed(() -> cleanupAfterStop(c), 160);
        } else {
            cleanupAfterStop(c);
        }
    }

    private static void cleanupAfterStop(Context c) {
        try { if (svc != null) svc.hideMacroStopBubble(); } catch (Throwable ignored) {}
        try { if (svc != null) svc.hideMacroTouch(); } catch (Throwable ignored) {}
        try {
            if (c != null) {
                Intent i = new Intent(c, FloatBallService.class);
                i.setAction(FloatBallService.ACTION_MACRO_SHOW);
                c.startService(i);
                Toast.makeText(c, R.string.macro_stopped, Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable ignored) {}
    }

    private static final class Entry {
        long down;
        long dur;
        Path path;
    }

    private static final class Chunk {
        long startMs;
        long endMs;
        GestureDescription gd;
    }

    /** 按时间轴把一条宏拆成若干 GestureDescription（≤60s、≤最多 Stroke 数）。 */
    private static List<Chunk> buildChunks(JSONObject m) throws Exception {
        JSONArray strokes = m.optJSONArray("strokes");
        List<Entry> es = new ArrayList<>();
        if (strokes != null) {
            for (int i = 0; i < strokes.length(); i++) {
                JSONObject so = strokes.optJSONObject(i);
                if (so == null) continue;
                JSONArray pts = so.optJSONArray("pts");
                if (pts == null || pts.length() == 0) continue;
                Path p = new Path();
                long down = so.optLong("down", 0);
                long lastT = down;
                boolean first = true;
                for (int k = 0; k < pts.length(); k++) {
                    JSONArray q = pts.optJSONArray(k);
                    if (q == null) continue;
                    long t = q.optLong(0);
                    float x = (float) q.optDouble(1, 0) * sw;
                    float y = (float) q.optDouble(2, 0) * sh;
                    if (first) { p.moveTo(x, y); first = false; }
                    else p.lineTo(x, y);
                    lastT = t;
                }
                if (first) continue;
                Entry e = new Entry();
                e.down = down;
                e.dur = Math.max(1, lastT - down);
                e.path = p;
                es.add(e);
            }
        }
        es.sort((a, b) -> Long.compare(a.down, b.down));

        long maxDur = GestureDescription.getMaxGestureDuration();
        int maxStrokes = GestureDescription.getMaxStrokeCount();
        List<Chunk> chunks = new ArrayList<>();
        int i = 0;
        while (i < es.size()) {
            int j = i;
            long base = es.get(i).down;
            long end = es.get(i).down + es.get(i).dur;
            while (j < es.size() && (j - i) < maxStrokes
                    && es.get(j).down - base < maxDur
                    && es.get(j).down + es.get(j).dur - base <= maxDur) {
                end = Math.max(end, es.get(j).down + es.get(j).dur);
                j++;
            }
            if (j == i) j = i + 1;
            GestureDescription.Builder b = new GestureDescription.Builder();
            for (int k = i; k < j; k++) {
                Entry e = es.get(k);
                long st = Math.max(0, e.down - base);
                long d = Math.min(e.dur, maxDur - st);
                if (d < 1) d = 1;
                b.addStroke(new GestureDescription.StrokeDescription(e.path, st, d));
            }
            Chunk c = new Chunk();
            c.startMs = base;
            c.endMs = end;
            c.gd = b.build();
            chunks.add(c);
            i = j;
        }
        return chunks;
    }

    /** 一轮开始：单宏=放这条宏；组合=从第 0 步开始串行跑。 */
    private static void playPass() {
        if (!playing) return;
        if (group == null) {
            playMacroOnce(macro, MacroPlayer::passDone);
        } else {
            stepIdx = 0;
            runNextStep();
        }
    }

    /** 组合：跑下一步。宏步骤走 dispatchGesture；系统动作步骤走 ActionRegistry。 */
    private static void runNextStep() {
        if (!playing) return;
        if (groupSteps == null || stepIdx >= groupSteps.length()) { passDone(); return; }
        JSONObject st = groupSteps.optJSONObject(stepIdx++);
        if (st == null) { H.postDelayed(MacroPlayer::runNextStep, 0); return; }
        final long gap = Math.max(0, st.optLong("gap", 0));
        String type = st.optString("type", "macro");
        if ("action".equals(type)) {
            try {
                ActionRegistry.run(appCtx, st.optString("binding", ""),
                        ga -> { if (svc != null) svc.performNav(ga); });
            } catch (Throwable ignored) {}
            H.postDelayed(MacroPlayer::runNextStep, gap);
        } else {
            JSONObject m = MacroStore.get(appCtx, st.optString("macro", ""));
            if (m == null) { H.postDelayed(MacroPlayer::runNextStep, gap); return; } // 宏被删了就跳过
            playMacroOnce(m, () -> H.postDelayed(MacroPlayer::runNextStep, gap));
        }
    }

    /** 放一条宏（单次，不分循环）；放完调 onDone。 */
    private static void playMacroOnce(final JSONObject m, final Runnable onDone) {
        if (!playing) return;
        try {
            final List<Chunk> chunks = buildChunks(m);
            if (chunks.isEmpty()) { if (onDone != null) onDone.run(); return; }
            // 回放时触点圆点：以这一轮开始时刻为 t0，按宏的时间轴插值当前位置
            if (svc != null) svc.setMacroTouchMacro(m, SystemClock.uptimeMillis());
            dispatchChunk(chunks, 0, onDone);
        } catch (Throwable t) {
            if (onDone != null) onDone.run();
        }
    }

    private static void dispatchChunk(final List<Chunk> chunks, final int idx, final Runnable onDone) {
        if (!playing) return;
        if (idx >= chunks.size()) { if (onDone != null) onDone.run(); return; }
        final Chunk c = chunks.get(idx);
        boolean ok = svc.dispatchGesture(c.gd, new AccessibilityService.GestureResultCallback() {
            @Override public void onCompleted(GestureDescription g) { nextChunk(chunks, idx, onDone); }
            @Override public void onCancelled(GestureDescription g) {
                // stop() 里为了取消旧手势会再派一个点按，这时 playing 已经是 false，别提前把气泡收了
                if (playing) finishAll();
            }
        }, H);
        if (!ok) { if (onDone != null) onDone.run(); }
    }

    private static void nextChunk(final List<Chunk> chunks, final int idx, final Runnable onDone) {
        if (!playing) return;
        if (idx + 1 < chunks.size()) {
            long gap = chunks.get(idx + 1).startMs - chunks.get(idx).endMs;
            if (gap < 0) gap = 0;
            H.postDelayed(() -> dispatchChunk(chunks, idx + 1, onDone), gap);
        } else {
            if (svc != null) svc.clearMacroTouch();
            if (onDone != null) onDone.run();
        }
    }

    /** 一轮结束（单宏放完 / 组合全部步骤跑完）：按 repeat 决定循环还是结束。 */
    private static void passDone() {
        if (!playing) return;
        if (infinite) {
            H.postDelayed(MacroPlayer::playPass, Math.max(0, interval));
        } else {
            remaining--;
            if (remaining <= 0) finishAll();
            else H.postDelayed(MacroPlayer::playPass, Math.max(0, interval));
        }
    }

    private static void finishAll() {
        playing = false;
        try { if (svc != null) svc.hideMacroStopBubble(); } catch (Throwable ignored) {}
        try { if (svc != null) svc.hideMacroTouch(); } catch (Throwable ignored) {}
        try {
            if (appCtx != null) {
                Intent i = new Intent(appCtx, FloatBallService.class);
                i.setAction(FloatBallService.ACTION_MACRO_SHOW);
                appCtx.startService(i);
            }
        } catch (Throwable ignored) {}
    }
}
