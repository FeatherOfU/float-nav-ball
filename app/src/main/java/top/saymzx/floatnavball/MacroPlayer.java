package top.saymzx.floatnavball;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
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
    private static boolean infinite;
    private static int remaining;
    private static long interval;
    private static int sw, sh;

    // ---------------- #47 运行反馈：运行日志 ----------------
    private static final int LOG_MAX_ENTRIES = 400;
    private static final String LOG_PREFS = "macro_run_log";

    // #48 轻量计数：全局一个持久计数，计数步骤 +1 / 清零，条件分支按「计数 ≥ N」求值
    private static final String COUNTER_PREFS = "macro_counter";
    private static final String COUNTER_KEY = "count";
    private static final int COUNTER_MAX = 1000000;

    private static final class LogEntry {
        int depth;
        String text;
        long startMs;
        long ms;
        String status = "ok";   // ok / skip / fail / mark
        String note;
    }

    private static final ArrayList<LogEntry> LOG = new ArrayList<>();
    private static long logStartAt;
    private static boolean logTruncated;
    private static String logGroupId;
    private static String logResult = "done";   // done / stopped / aborted
    private static int logPass;
    private static boolean logSaved;

    // ---------------- v184 跳转步骤 ----------------
    /** 本次回放的根步骤数组 + 根续线回调；跳转目标全树搜索，续线从这里收口。 */
    private static JSONArray playRootArr;
    private static Runnable playRootOnDone;
    private static int jumpCount;
    private static final int MAX_JUMP = 500;

    /** v248：通知占位符插值：{组合名} {时间} {电量} {前台应用}。 */
    private static String interpNotify(String s) {
        if (s == null || s.isEmpty()) return s;
        String out = s;
        try {
            out = out.replace("{组合名}",
                    group != null ? MacroStore.name(group) : appCtx.getString(R.string.app_name));
            out = out.replace("{时间}", new java.text.SimpleDateFormat("HH:mm:ss",
                    java.util.Locale.getDefault()).format(new java.util.Date()));
            out = out.replace("{电量}", batteryPct());
            out = out.replace("{前台应用}", fgAppLabel());
        } catch (Throwable ignored) {}
        return out;
    }

    private static String batteryPct() {
        try {
            android.content.Intent b = appCtx.registerReceiver(null,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (b == null) return "?";
            int lv = b.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
            int sc = b.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1);
            if (lv < 0 || sc <= 0) return "?";
            return Math.round(lv * 100f / sc) + "%";
        } catch (Throwable t) { return "?"; }
    }

    private static String fgAppLabel() {
        try {
            if (svc == null) return "?";
            String pkg = svc.currentForegroundPackage();
            if (pkg == null || pkg.isEmpty()) return "?";
            android.content.pm.ApplicationInfo ai =
                    appCtx.getPackageManager().getApplicationInfo(pkg, 0);
            return String.valueOf(appCtx.getPackageManager().getApplicationLabel(ai));
        } catch (Throwable t) { return "?"; }
    }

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
        jumpCount = 0; // v184：跳转计数每次回放重置
        // #47 重置本次运行日志
        LOG.clear();
        logStartAt = SystemClock.uptimeMillis();
        logTruncated = false;
        logSaved = false;
        logResult = "done";
        logPass = 0;
        logGroupId = group != null ? group.optString("id", "") : null;
        if (logGroupId != null && logGroupId.isEmpty()) logGroupId = null;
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
        logResult = "stopped";
        saveRunLog();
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
            playMacroOnce(macro, (ok, why) -> passDone());
        } else {
            logPass++;
            logMark(appCtx.getString(R.string.macro_log_round, logPass));
            java.util.HashSet<String> stack = new java.util.HashSet<>();
            stack.add(group.optString("id"));
            MacroFormat.ensureSids(groupSteps); // v184：补隐藏稳定 ID
            playRootArr = groupSteps;
            playRootOnDone = MacroPlayer::passDone;
            runSteps(groupSteps, 0, stack, MacroPlayer::passDone);
        }
    }

    /**
     * 串行跑组合的步骤。步骤类型：
     * - macro（缺省）：无障碍手势回放一条宏
     * - action：走 ActionRegistry.run（含带参数动作）
     * - group（#42）：嵌套执行另一个组合，用 stack 防环、限深 8 层
     * 每步跑完等 gap 再进入下一步，所有步骤跑完调 onDone。
     */
    private static void runSteps(final JSONArray steps, final int idx,
                                 final java.util.HashSet<String> stack, final Runnable onDone) {
        runSteps(steps, idx, stack, onDone, 0, "", 0, 0);
    }

    /**
     * 串行跑组合的步骤，并在顶部气泡显示「第 N/M 步 · 步骤名」（嵌套时带路径），
     * 同时把每一步写进运行日志（耗时 / 成功 / 跳过 / 失败）。
     * depth / prefix / rootIdx / rootTotal 只用于反馈，嵌套时仍显示最外层第几步。
     */
    private static void runSteps(final JSONArray steps, final int idx,
                                 final java.util.HashSet<String> stack, final Runnable onDone,
                                 final int depth, final String prefix,
                                 int rootIdx, int rootTotal) {
        if (!playing) return;
        if (steps == null || idx >= steps.length()) {
            if (onDone != null) onDone.run();
            return;
        }
        JSONObject st = steps.optJSONObject(idx);
        if (st == null) {
            H.postDelayed(() -> runSteps(steps, idx + 1, stack, onDone, depth, prefix, rootIdx, rootTotal), 0);
            return;
        }
        final int fRootIdx = depth == 0 ? idx : rootIdx;
        final int fRootTotal = depth == 0 ? steps.length() : rootTotal;
        final String label = MacroFormat.stepLabel(appCtx, st);
        final String childPrefix = prefix.isEmpty() ? label : prefix + " › " + label;
        if (svc != null) {
            try {
                svc.setMacroProgress(appCtx.getString(R.string.macro_progress,
                        fRootIdx + 1, Math.max(1, fRootTotal), childPrefix));
            } catch (Throwable ignored) {}
        }

        final long gap = stepGap(st);
        final Runnable next = () -> H.postDelayed(
                () -> runSteps(steps, idx + 1, stack, onDone, depth, prefix, fRootIdx, fRootTotal), gap);
        final LogEntry ent = logAdd(depth, label);
        String type = st.optString("type", "macro");
        if ("counter".equals(type)) {
            // #48：计数 +1 / 清零，持久保存，之后条件分支可按计数 ≥ N 走线
            if ("reset".equals(st.optString("op", "inc"))) resetCounter(appCtx);
            else incrementCounter(appCtx);
            logEnd(ent, "ok", null);
            next.run();
            return;
        }
        if ("choose".equals(type)) {
            // v163：选择器步骤，子步骤里只跑点亮的那一条
            JSONArray sub = st.optJSONArray("steps");
            int active = st.optInt("active", -1);
            if (sub == null || sub.length() == 0 || active < 0 || active >= sub.length()) {
                logEnd(ent, "skip", appCtx.getString(R.string.macro_log_no_children));
                next.run();
                return;
            }
            JSONArray one = new JSONArray();
            one.put(sub.optJSONObject(active));
            runSteps(one, 0, stack, () -> {
                logEnd(ent, "ok", null);
                next.run();
            }, depth + 1, childPrefix, fRootIdx, fRootTotal);
            return;
        }
        if ("switch".equals(type)) {
            // v251：开关步——关着整块跳过（skip 记日志），开着子步骤照序跑一遍。
            if (!st.optBoolean("on", true)) {
                JSONArray kids = st.optJSONArray("steps");
                logEnd(ent, "skip", appCtx.getString(R.string.macro_log_switch_off,
                        kids == null ? 0 : kids.length()));
                next.run();
                return;
            }
            JSONArray sub = st.optJSONArray("steps");
            if (sub == null || sub.length() == 0) {
                logEnd(ent, "skip", appCtx.getString(R.string.macro_log_no_children));
                next.run();
                return;
            }
            runSteps(sub, 0, stack, () -> {
                logEnd(ent, "ok", null);
                next.run();
            }, depth + 1, childPrefix, fRootIdx, fRootTotal);
        } else if ("repeat".equals(type)) {
            final int times = Math.max(0, st.optInt("times", 1));
            JSONArray sub = st.optJSONArray("steps");
            if (sub == null || sub.length() == 0) {
                logEnd(ent, "skip", appCtx.getString(R.string.macro_log_no_children));
                next.run();
                return;
            }
            runRepeat(sub, stack, times, 0, () -> {
                logEnd(ent, "ok", null);
                next.run();
            }, depth + 1, childPrefix, fRootIdx, fRootTotal);
        } else if ("action".equals(type)) {
            boolean ok = true;
            String err = null;
            try {
                ActionRegistry.run(appCtx, st.optString("binding", ""),
                        ga -> { if (svc != null) svc.performNav(ga); });
            } catch (Throwable t) { ok = false; err = brief(t); }
            if (ok) {
                logEnd(ent, "ok", null);
                next.run();
            } else {
                stepFailed(ent, err == null ? appCtx.getString(R.string.macro_log_action_fail)
                        : appCtx.getString(R.string.macro_log_action_fail_detail, err), next);
            }
        } else if ("group".equals(type)) {
            String gid = st.optString("group", "");
            JSONObject g = MacroStore.getGroup(appCtx, gid);
            if (g == null) {
                logEnd(ent, "skip", appCtx.getString(R.string.macro_log_group_missing));
                next.run();
                return;
            }
            if (stack.contains(gid) || stack.size() >= 8) {
                logEnd(ent, "skip", appCtx.getString(stack.contains(gid)
                        ? R.string.macro_log_cycle : R.string.macro_log_too_deep));
                next.run();
                return;
            }
            java.util.HashSet<String> subStack = new java.util.HashSet<>(stack);
            subStack.add(gid);
            runSteps(g.optJSONArray("steps"), 0, subStack, () -> {
                logEnd(ent, "ok", null);
                next.run();
            }, depth + 1, childPrefix, fRootIdx, fRootTotal);
        } else if ("cond".equals(type)) {
            // #44：条件分支，只走满足线或不满足线，跑完自然汇合继续主线
            final JSONObject cond = st.optJSONObject("cond");
            if (cond != null && "image".equals(cond.optString("kind", ""))) {
                // v175：图像模板匹配慢（截图+匹配），子线程跑，完成回主线程续线
                new Thread(() -> {
                    int sim = -1;
                    try {
                        sim = TemplateMatcher.matchScreen(cond);
                    } catch (Throwable ignored) {
                        sim = -1;
                    }
                    final int simF = sim;
                    final int thrF = cond.optInt("thr", 80);
                    final boolean okF = simF >= 0 && simF >= thrF;
                    H.post(() -> {
                        JSONArray branch = st.optJSONArray(okF ? "then" : "else");
                        if (ent != null) {
                            // v188：日志带原因——截屏不可用 / 相似度多少，不再只看到「不满足」
                            String reason = simF == -1
                                    ? appCtx.getString(R.string.macro_log_img_noscreen)
                                    : simF == -2
                                    ? appCtx.getString(R.string.macro_log_img_matcherr)
                                    : appCtx.getString(R.string.macro_log_img_sim, simF, thrF);
                            ent.note = reason + " · " + appCtx.getString(R.string.macro_log_cond_branch,
                                    appCtx.getString(okF ? R.string.macro_group_then : R.string.macro_group_else),
                                    branch == null ? 0 : branch.length());
                        }
                        runSteps(branch, 0, stack, () -> {
                            logEnd(ent, "ok", null);
                            next.run();
                        }, depth + 1, childPrefix, fRootIdx, fRootTotal);
                    });
                }).start();
                return;
            }
            if (cond != null && "text".equals(cond.optString("kind", ""))) {
                // v215：文字条件——截图+ML Kit 识别慢，子线程跑，完成回主线程续线
                new Thread(() -> {
                    String txt = null;
                    int state = 0;
                    try {
                        txt = TextMatcher.recognizeScreen(cond);
                        if (txt == null) state = -1; // 截图通道不可用
                    } catch (Throwable t) {
                        state = -2; // 识别异常
                    }
                    final int stF = state;
                    final String txtF = txt;
                    final boolean okF = stF == 0
                            && normText(txtF).contains(normText(cond.optString("text", "")));
                    H.post(() -> {
                        JSONArray branch = st.optJSONArray(okF ? "then" : "else");
                        if (ent != null) {
                            String reason;
                            if (stF == -1) {
                                reason = appCtx.getString(R.string.macro_log_img_noscreen);
                            } else if (stF == -2) {
                                reason = appCtx.getString(R.string.macro_log_text_err);
                            } else {
                                reason = appCtx.getString(
                                        okF ? R.string.macro_log_text_hit : R.string.macro_log_text_miss,
                                        briefText(txtF));
                            }
                            ent.note = reason + " · " + appCtx.getString(R.string.macro_log_cond_branch,
                                    appCtx.getString(okF ? R.string.macro_group_then : R.string.macro_group_else),
                                    branch == null ? 0 : branch.length());
                        }
                        runSteps(branch, 0, stack, () -> {
                            logEnd(ent, "ok", null);
                            next.run();
                        }, depth + 1, childPrefix, fRootIdx, fRootTotal);
                    });
                }).start();
                return;
            }
            boolean ok = evalCondition(cond);
            JSONArray branch = st.optJSONArray(ok ? "then" : "else");
            if (ent != null) {
                ent.note = appCtx.getString(R.string.macro_log_cond_branch,
                        appCtx.getString(ok ? R.string.macro_group_then : R.string.macro_group_else),
                        branch == null ? 0 : branch.length());
            }
            runSteps(branch, 0, stack, () -> {
                logEnd(ent, "ok", null);
                next.run();
            }, depth + 1, childPrefix, fRootIdx, fRootTotal);
        } else if ("runctl".equals(type) || "jump".equals(type)) {
            // v246：运行控制步——停止 / 从头开始 / 跳转到指定步骤（旧 jump 类型当跳转模式）。
            // 停止=作废整次回放；从头=根数组重入；两者都放弃当前续线、计入跳转配额。
            String mode = "runctl".equals(type) ? st.optString("mode", "jump") : "jump";
            if ("stop".equals(mode)) {
                logEnd(ent, "ok", appCtx.getString(R.string.macro_log_runctl_stop));
                stop(appCtx);
                return;
            }
            if ("stoplayer".equals(mode)) {
                // v248：停本层——只结束当前这层续线，回外层继续
                logEnd(ent, "ok", appCtx.getString(R.string.macro_log_runctl_stop_layer));
                next.run();
                return;
            }
            jumpCount++;
            if (jumpCount > MAX_JUMP) {
                logEnd(ent, "skip", appCtx.getString(R.string.macro_log_jump_overflow));
                stop(appCtx);
                return;
            }
            JSONArray target;
            int ti;
            if ("restart".equals(mode)) {
                target = playRootArr;
                ti = 0;
            } else {
                Object[] found = findPath(playRootArr, st.optString("target", ""));
                if (found == null) {
                    logEnd(ent, "skip", appCtx.getString(R.string.macro_log_jump_missing));
                    next.run();
                    return;
                }
                target = (JSONArray) found[0];
                ti = (Integer) found[1]; // v187：跳到目标步骤「本身」重跑
            }
            logEnd(ent, "ok", null);
            final JSONArray fTarget = target;
            final int fTi = ti;
            // v185：等待复用步骤间隔 chip（当「跳前等待」用）
            final int wait = Math.max(0, st.optInt("gap", 300));
            if (wait > 0) {
                H.postDelayed(() -> {
                    if (!playing) return;
                    runSteps(fTarget, fTi, stack, playRootOnDone, 0, "", 1, fTarget.length());
                }, wait);
            } else {
                runSteps(fTarget, fTi, stack, playRootOnDone, 0, "", 1, fTarget.length());
            }
        } else if ("countdown".equals(type)) {
            // 倒计时步：倒数设定秒数（支持 0.几 小数），顶部气泡刷新，数完进下一步；
            // 整秒显示整数、带小数显示一位小数（100ms 一跳）
            final double secsD = Math.max(0.1, st.optDouble("secs", 3));
            final long endAt = System.currentTimeMillis() + (long) (secsD * 1000);
            final Runnable[] tickRef = new Runnable[1];
            tickRef[0] = () -> {
                if (!playing) return;
                long rem = endAt - System.currentTimeMillis();
                if (rem <= 0) {
                    logEnd(ent, "ok", null);
                    next.run();
                    return;
                }
                if (svc != null) {
                    try {
                        svc.setMacroProgress(appCtx.getString(R.string.macro_countdown_progress,
                                MacroFormat.fmtDur(rem / 1000.0)));
                    } catch (Throwable ignored) {}
                }
                H.postDelayed(tickRef[0], 100);
            };
            tickRef[0].run();
            return;
        } else if ("wait".equals(type)) {
            // v249：等待条件步——每 gap ms 轮询一次条件；满足回主线；
            // 重试次数用完（0=无限，永不用完）走子线，子线没配就跳过。
            final JSONObject c = st.optJSONObject("cond");
            final JSONArray els = st.optJSONArray("else");
            final int poll = Math.max(100, st.optInt("gap", 500));
            final int retries = Math.max(0, st.optInt("retries", 20));
            final String hitNote = appCtx.getString(R.string.macro_log_wait_hit);
            final String exNote = appCtx.getString(R.string.macro_log_wait_exhausted);
            final String pollBase = appCtx.getString(R.string.macro_log_wait_polling,
                    poll, retries <= 0 ? "无限" : retries + " 次");
            final int[] tries = { 0 };
            final Runnable[] tickHolder = new Runnable[1];
            tickHolder[0] = new Runnable() {
                @Override public void run() {
                    if (!playing) return;
                    boolean ok;
                    try { ok = evalCondition(c); } catch (Throwable t) { ok = false; }
                    if (ok) {
                        logEnd(ent, "ok", hitNote);
                        next.run();
                        return;
                    }
                    tries[0]++;
                    if (retries > 0 && tries[0] >= retries) {
                        if (els != null && els.length() > 0) {
                            runSteps(els, 0, stack, () -> {
                                logEnd(ent, "ok", exNote);
                                next.run();
                            }, depth + 1, childPrefix, fRootIdx, fRootTotal);
                        } else {
                            logEnd(ent, "skip", exNote);
                            next.run();
                        }
                        return;
                    }
                    if (ent != null) {
                        ent.note = pollBase + " · 重试 " + tries[0]
                                + (retries > 0 ? "/" + retries : "");
                    }
                    H.postDelayed(tickHolder[0], poll);
                }
            };
            if (ent != null) ent.note = pollBase;
            H.postDelayed(tickHolder[0], poll);
        } else if ("notify".equals(type)) {
            // v246：推送通知步——自定义标题/正文推系统通知栏；
            // 权限没授拉起透明授权页一次并跳过本步；正文空按无效配置跳过。
            String body = interpNotify(st.optString("body", "").trim());
            if (body.isEmpty()) {
                logEnd(ent, "skip", appCtx.getString(R.string.macro_log_notify_invalid));
                next.run();
                return;
            }
            if (android.os.Build.VERSION.SDK_INT >= 33
                    && appCtx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                logEnd(ent, "skip", appCtx.getString(R.string.macro_log_notify_no_perm));
                try {
                    Intent pi = new Intent(appCtx, NotifyPermActivity.class);
                    pi.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    appCtx.startActivity(pi);
                } catch (Throwable ignored) {}
                next.run();
                return;
            }
            String title = interpNotify(st.optString("title", "").trim());
            if (title.isEmpty()) {
                title = group != null ? MacroStore.name(group) : appCtx.getString(R.string.app_name);
            }
            logEnd(ent, "ok", null);
            try {
                android.app.NotificationManager nm = (android.app.NotificationManager)
                        appCtx.getSystemService(Context.NOTIFICATION_SERVICE);
                if (android.os.Build.VERSION.SDK_INT >= 26) {
                    android.app.NotificationChannel ch = new android.app.NotificationChannel(
                            "macro_notify", appCtx.getString(R.string.macro_group_notify_title),
                            android.app.NotificationManager.IMPORTANCE_DEFAULT);
                    nm.createNotificationChannel(ch);
                }
                // v247 修：8.0+ 不带 channelId 的通知被系统静默丢弃（不抛异常），必须挂渠道
                android.app.Notification n = new android.app.Notification.Builder(appCtx)
                        .setSmallIcon(R.drawable.ic_notification)
                        .setChannelId("macro_notify")
                        .setContentTitle(title)
                        .setContentText(body)
                        .setAutoCancel(true)
                        .build();
                nm.notify((int) (SystemClock.uptimeMillis() % 100000), n);
            } catch (Throwable t) {
                android.util.Log.w("MacroPlayer", "notify failed", t);
                if (ent != null) ent.note = "通知发送失败：" + t;
            }
            final int wait = Math.max(0, st.optInt("gap", 300));
            if (wait > 0) H.postDelayed(() -> { if (playing) next.run(); }, wait);
            else next.run();
        } else {
            JSONObject m = MacroStore.get(appCtx, st.optString("macro", ""));
            if (m == null) {
                logEnd(ent, "skip", appCtx.getString(R.string.macro_log_macro_missing));
                next.run();
                return;
            }
            playMacroOnce(m, (ok, why) -> {
                if (!playing) return;
                if (ok) {
                    logEnd(ent, "ok", null);
                    next.run();
                } else {
                    stepFailed(ent, why == null ? appCtx.getString(R.string.macro_log_macro_fail)
                            : appCtx.getString(R.string.macro_log_macro_fail_detail, why), next);
                }
            });
        }
    }

    // ---------------- #47 运行日志：记录 / 保存 / 读取 ----------------

    private static LogEntry logAdd(int depth, String text) {
        if (LOG.size() >= LOG_MAX_ENTRIES) { logTruncated = true; return null; }
        LogEntry e = new LogEntry();
        e.depth = depth;
        e.text = text;
        e.startMs = SystemClock.uptimeMillis();
        LOG.add(e);
        return e;
    }

    private static void logEnd(LogEntry e, String status, String note) {
        if (e == null) return;
        e.ms = Math.max(0, SystemClock.uptimeMillis() - e.startMs);
        e.status = status;
        if (note != null) e.note = note;
    }

    /** 轮次分隔行（不计耗时）。 */
    private static void logMark(String text) {
        if (LOG.size() >= LOG_MAX_ENTRIES) { logTruncated = true; return; }
        LogEntry e = new LogEntry();
        e.text = text;
        e.status = "mark";
        LOG.add(e);
    }

    /** 步骤失败：按组合的「步骤失败时」设置跳过还是中止整次回放，并写日志。 */
    private static void stepFailed(LogEntry ent, String note, Runnable next) {
        logEnd(ent, "fail", note);
        boolean abort = group != null && "abort".equals(group.optString("failMode", "skip"));
        if (abort) {
            logResult = "aborted";
            try {
                Toast.makeText(appCtx, R.string.macro_log_aborted_toast, Toast.LENGTH_SHORT).show();
            } catch (Throwable ignored) {}
            finishAll();
        } else {
            next.run();
        }
    }

    /** 日志用异常摘要：toString 截断，防日志过长。 */
    /** 识别文本去空白（判定包含时双方都去，免得识别断行/空格误判）。 */
    private static String normText(String s) {
        return s == null ? "" : s.replaceAll("\\s+", "");
    }

    /** 日志里识别文本截断，别刷屏。 */
    private static String briefText(String s) {
        if (s == null) return "";
        String n = s.replaceAll("\\s+", " ").trim();
        return n.length() > 40 ? n.substring(0, 40) + "…" : n;
    }

    private static String brief(Throwable t) {
        String s = String.valueOf(t);
        if (s.length() > 90) s = s.substring(0, 90) + "…";
        return s;
    }

    private static void saveRunLog() {
        if (logSaved || logGroupId == null || appCtx == null) return;
        logSaved = true;
        try {
            JSONArray arr = new JSONArray();
            for (LogEntry e : LOG) {
                JSONObject o = new JSONObject();
                o.put("d", e.depth);
                o.put("t", e.text);
                o.put("s", e.status);
                o.put("ms", e.ms);
                if (e.note != null && !e.note.isEmpty()) o.put("note", e.note);
                arr.put(o);
            }
            JSONObject o = new JSONObject();
            o.put("at", System.currentTimeMillis());
            o.put("dur", Math.max(0, SystemClock.uptimeMillis() - logStartAt));
            o.put("result", logResult);
            o.put("passes", Math.max(1, logPass));
            o.put("truncated", logTruncated);
            o.put("steps", arr);
            appCtx.getApplicationContext()
                    .getSharedPreferences(LOG_PREFS, Context.MODE_PRIVATE)
                    .edit().putString("g_" + logGroupId, o.toString()).apply();
        } catch (Throwable ignored) {}
    }

    /** 某个组合最近一次回放的日志；从没跑过 / 被清掉返回 null。 */
    public static JSONObject getLastRunLog(Context ctx, String groupId) {
        if (ctx == null || groupId == null) return null;
        try {
            String s = ctx.getApplicationContext()
                    .getSharedPreferences(LOG_PREFS, Context.MODE_PRIVATE)
                    .getString("g_" + groupId, null);
            if (s == null) return null;
            return new JSONObject(s);
        } catch (Throwable t) {
            return null;
        }
    }

    /** #44：条件求值（前台应用 / 屏幕方向 / 时间段 / 充电 / 电量 / Wi-Fi）。 */
    private static boolean evalCondition(JSONObject c) {
        if (c == null) return true; // 未设置条件的旧/空分支节点默认走满足线
        String kind = c.optString("kind", "foreground");
        if ("orientation".equals(kind)) {
            int ori = appCtx.getResources().getConfiguration().orientation;
            boolean wantLand = "landscape".equals(c.optString("value", "landscape"));
            return ori == android.content.res.Configuration.ORIENTATION_LANDSCAPE == wantLand;
        }
        if ("time".equals(kind)) {
            int from = parseClock(c.optString("from", "00:00"));
            int to = parseClock(c.optString("to", "23:59"));
            if (from < 0 || to < 0) return true; // 格式不对不当真，别把流程卡死
            java.util.Calendar cal = java.util.Calendar.getInstance();
            int now = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE);
            if (from <= to) return now >= from && now <= to; // 含结束分钟
            return now >= from || now <= to; // 跨零点，如 22:00 ~ 06:00
        }
        if ("charging".equals(kind)) {
            boolean want = c.optBoolean("value", true);
            int st = batteryStatus();
            if (st < 0) return true;
            boolean charging = st == android.os.BatteryManager.BATTERY_STATUS_CHARGING
                    || st == android.os.BatteryManager.BATTERY_STATUS_FULL;
            return charging == want;
        }
        if ("battery".equals(kind)) {
            int lv = batteryLevel();
            if (lv < 0) return true;
            int v = c.optInt("value", 20);
            boolean lt = "lt".equals(c.optString("cmp", "lt"));
            return lt ? lv < v : lv > v;
        }
        if ("wifi".equals(kind)) {
            return isWifiConnected() == c.optBoolean("value", true);
        }
        if ("count".equals(kind)) {
            return getCounter(appCtx) >= c.optInt("value", 3);
        }
        String pkg = c.optString("pkg", "");
        if (pkg.isEmpty()) return true;
        return svc != null && pkg.equals(svc.currentForegroundPackage());
    }

    /** #48：当前全局计数（从没动过 = 0）。 */
    public static int getCounter(Context ctx) {
        if (ctx == null) return 0;
        try {
            return ctx.getApplicationContext()
                    .getSharedPreferences(COUNTER_PREFS, Context.MODE_PRIVATE)
                    .getInt(COUNTER_KEY, 0);
        } catch (Throwable t) { return 0; }
    }

    /** #48：计数 +1（上限 100 万，防止无限循环把计数撑爆）。 */
    public static void incrementCounter(Context ctx) {
        if (ctx == null) return;
        try {
            int v = Math.min(COUNTER_MAX, getCounter(ctx) + 1);
            ctx.getApplicationContext()
                    .getSharedPreferences(COUNTER_PREFS, Context.MODE_PRIVATE)
                    .edit().putInt(COUNTER_KEY, v).apply();
        } catch (Throwable ignored) {}
    }

    /** #48：计数清零。 */
    public static void resetCounter(Context ctx) {
        if (ctx == null) return;
        try {
            ctx.getApplicationContext()
                    .getSharedPreferences(COUNTER_PREFS, Context.MODE_PRIVATE)
                    .edit().putInt(COUNTER_KEY, 0).apply();
        } catch (Throwable ignored) {}
    }

    /** "HH:mm" → 当天分钟数；格式不对返回 -1。 */
    private static int parseClock(String s) {
        try {
            String[] p = s.trim().split(":");
            if (p.length != 2) return -1;
            int h = Integer.parseInt(p[0].trim()), m = Integer.parseInt(p[1].trim());
            if (h < 0 || h > 23 || m < 0 || m > 59) return -1;
            return h * 60 + m;
        } catch (Throwable t) { return -1; }
    }

    private static int batteryLevel() {
        try {
            android.os.BatteryManager bm = (android.os.BatteryManager)
                    appCtx.getSystemService(Context.BATTERY_SERVICE);
            if (bm == null) return -1;
            int lv = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
            return (lv >= 0 && lv <= 100) ? lv : -1;
        } catch (Throwable t) { return -1; }
    }

    private static int batteryStatus() {
        try {
            Intent i = appCtx.registerReceiver(null,
                    new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (i == null) return -1;
            return i.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1);
        } catch (Throwable t) { return -1; }
    }

    private static boolean isWifiConnected() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    appCtx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            android.net.Network n = cm.getActiveNetwork();
            android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            return caps != null && caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI);
        } catch (Throwable t) { return false; }
    }

    /** #46：重复执行一段子步骤 times 次（times=0 无限直到停止）。 */
    private static void runRepeat(final JSONArray sub, final java.util.HashSet<String> stack,
                                  final int times, final int done, final Runnable onDone,
                                  final int depth, final String prefix,
                                  final int rootIdx, final int rootTotal) {
        if (!playing) return;
        if (times > 0 && done >= times) { if (onDone != null) onDone.run(); return; }
        runSteps(sub, 0, stack, () -> {
            if (!playing) return;
            if (times == 0 || done + 1 < times) {
                // 每轮让出一次主线程，避免空子步骤把主线程塞死
                H.post(() -> runRepeat(sub, stack, times, done + 1, onDone, depth, prefix, rootIdx, rootTotal));
            } else if (onDone != null) {
                onDone.run();
            }
        }, depth, prefix, rootIdx, rootTotal);
    }

    /** 兼容旧的数字间隔，并支持 #46 的「min~max」随机范围。 */
    private static long stepGap(JSONObject st) {
        String raw = st.optString("gap", "0");
        int t = raw.indexOf('~');
        if (t > 0) {
            try {
                long a = Long.parseLong(raw.substring(0, t).trim());
                long b = Long.parseLong(raw.substring(t + 1).trim());
                if (a < 0) a = 0;
                if (b < 0) b = 0;
                if (b < a) { long x = a; a = b; b = x; }
                return a + (long) (Math.random() * (b - a + 1));
            } catch (Throwable ignored) {}
        }
        try { return Math.max(0, Long.parseLong(raw.trim())); } catch (Throwable ignored) { return 0; }
    }

    /** 单条宏放完的回调：ok = 正常派发并完成；why = 失败原因摘要（日志用，可空）。 */
    private interface PlayDone { void done(boolean ok, String why); }

    /** 放一条宏（单次，不分循环）；放完调 onDone。 */
    /** v184：全树按隐藏 ID 找步骤，返回 {所在数组, 下标}。 */
    private static Object[] findPath(JSONArray arr, String sid) {
        if (arr == null || sid == null || sid.isEmpty()) return null;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject st = arr.optJSONObject(i);
            if (st == null) continue;
            if (sid.equals(st.optString("sid", ""))) return new Object[]{arr, i};
            for (String k : new String[]{"steps", "then", "else"}) {
                Object[] r = findPath(st.optJSONArray(k), sid);
                if (r != null) return r;
            }
        }
        return null;
    }

    private static void playMacroOnce(final JSONObject m, final PlayDone onDone) {
        if (!playing) return;
        try {
            final List<Chunk> chunks = buildChunks(m);
            if (chunks.isEmpty()) { if (onDone != null) onDone.done(true, null); return; }
            // 回放时触点圆点：以这一轮开始时刻为 t0，按宏的时间轴插值当前位置
            if (svc != null) svc.setMacroTouchMacro(m, SystemClock.uptimeMillis());
            dispatchChunk(chunks, 0, onDone);
        } catch (Throwable t) {
            if (onDone != null) onDone.done(false, brief(t));
        }
    }

    private static void dispatchChunk(final List<Chunk> chunks, final int idx, final PlayDone onDone) {
        if (!playing) return;
        if (idx >= chunks.size()) { if (onDone != null) onDone.done(true, null); return; }
        final Chunk c = chunks.get(idx);
        boolean ok = svc.dispatchGesture(c.gd, new AccessibilityService.GestureResultCallback() {
            @Override public void onCompleted(GestureDescription g) { nextChunk(chunks, idx, onDone); }
            @Override public void onCancelled(GestureDescription g) {
                // stop() 里为了取消旧手势会再派一个点按，这时 playing 已经是 false，别提前把气泡收了
                if (playing) {
                    logResult = "aborted";
                    finishAll();
                }
            }
        }, H);
        if (!ok) {
            if (onDone != null) onDone.done(false, appCtx.getString(R.string.macro_log_gesture_rejected));
        }
    }

    private static void nextChunk(final List<Chunk> chunks, final int idx, final PlayDone onDone) {
        if (!playing) return;
        if (idx + 1 < chunks.size()) {
            long gap = chunks.get(idx + 1).startMs - chunks.get(idx).endMs;
            if (gap < 0) gap = 0;
            H.postDelayed(() -> dispatchChunk(chunks, idx + 1, onDone), gap);
        } else {
            if (svc != null) svc.clearMacroTouch();
            if (onDone != null) onDone.done(true, null);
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
        saveRunLog();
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
