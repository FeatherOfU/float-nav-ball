package top.saymzx.floatnavball;

import android.content.Context;
import android.graphics.Point;
import android.view.WindowManager;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * #24 操作录制：Shizuku shell 起 getevent -lt 读触摸屏的 /dev/input/eventN，
 * 解析成多指路径（归一化 0..1 坐标 + 相对毫秒），停止后存成一条宏。
 *
 * 录制不拦触摸（走内核事件），所以可以真·边操作边录。
 */
public final class MacroRecorder {

    public static final String ACTION_CHANGED = "top.saymzx.floatnavball.MACRO_CHANGED";

    private static volatile boolean recording = false;
    /** 要剔掉的悬浮窗区域（屏幕像素 {left, top, right, bottom}）：点「开始/结束录制」的那几下触摸 */
    private static volatile float[] excludeRect = null;

    public static void setExcludeRect(int l, int t, int r, int b) {
        excludeRect = new float[]{l, t, r, b};
    }
    private static ShizukuShell shell;
    private static Thread reader;
    private static final Object lock = new Object();
    private static List<Stroke> strokes = new ArrayList<>();
    private static float maxX = 1f, maxY = 1f;
    private static int screenW = 0, screenH = 0;

    private static final class Stroke {
        double t0;                 // 内核时间（秒）
        double t1;
        String tid;
        final List<float[]> pts = new ArrayList<>(); // {tSec, nx, ny}
    }

    private MacroRecorder() {}

    public static boolean isRecording() { return recording; }

    private static long parseMax(String block, String key) {
        Matcher m = Pattern.compile(key + "\\s*:.*?max\\s+(\\d+)").matcher(block);
        return m.find() ? Long.parseLong(m.group(1)) : 0;
    }

    /** 开始录制。返回是否成功。 */
    public static boolean start(Context ctx) {
        if (recording) return false;
        if (!ShizukuShell.available()) {
            Toast.makeText(ctx, R.string.macro_need_shizuku, Toast.LENGTH_LONG).show();
            return false;
        }
        try {
            String list = ShizukuShell.exec("getevent -pl", 6000);
            String dev = null;
            long mx = 0, my = 0;
            String[] blocks = list.split("add device ");
            for (String b : blocks) {
                if (!b.contains("ABS_MT_POSITION_X")) continue;
                int nl = b.indexOf('\n');
                String first = nl < 0 ? b : b.substring(0, nl);
                int colon = first.indexOf(": ");
                if (colon < 0) continue;
                dev = first.substring(colon + 2).trim();
                mx = parseMax(b, "ABS_MT_POSITION_X");
                my = parseMax(b, "ABS_MT_POSITION_Y");
                break;
            }
            if (dev == null || mx <= 0 || my <= 0) {
                Toast.makeText(ctx, R.string.macro_no_touch_device, Toast.LENGTH_LONG).show();
                return false;
            }
            maxX = mx;
            maxY = my;
            try {
                WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
                Point pt = new Point();
                wm.getDefaultDisplay().getRealSize(pt);
                screenW = pt.x;
                screenH = pt.y;
            } catch (Throwable ignored) {}

            synchronized (lock) { strokes = new ArrayList<>(); }
            shell = ShizukuShell.open();
            final InputStream in = shell.input();
            recording = true;
            shell.write("getevent -lt '" + dev + "'");
            reader = new Thread(() -> readLoop(in), "macro-recorder");
            reader.start();
            return true;
        } catch (Throwable t) {
            recording = false;
            try { if (shell != null) shell.close(); } catch (Throwable ignored) {}
            shell = null;
            Toast.makeText(ctx, ctx.getString(R.string.macro_record_fail, String.valueOf(t.getMessage())),
                    Toast.LENGTH_LONG).show();
            return false;
        }
    }

    private static final Pattern LINE = Pattern.compile(
            "^\\[\\s*([0-9.]+)\\]\\s+EV_(\\w+)\\s+(\\S+)\\s+([0-9a-fA-F]+)");

    private static void readLoop(InputStream in) {
        Map<Integer, Integer> slotTid = new HashMap<>();
        Map<Integer, Stroke> active = new HashMap<>();
        Map<Integer, float[]> pos = new HashMap<>();
        int slot = 0;
        try {
            BufferedReader br = new BufferedReader(new InputStreamReader(in));
            String line;
            while ((line = br.readLine()) != null) {
                if (!recording) break;
                Matcher m = LINE.matcher(line);
                if (!m.find()) continue;
                double t = Double.parseDouble(m.group(1));
                String type = m.group(2), code = m.group(3);
                int val = (int) Long.parseLong(m.group(4), 16);
                if (type.equals("ABS")) {
                    if (code.equals("ABS_MT_SLOT")) slot = val;
                    else if (code.equals("ABS_MT_TRACKING_ID")) {
                        Stroke cur = active.get(slot);
                        if (val != -1) {
                            if (cur != null) finish(slot, active, t);
                            Stroke s = new Stroke();
                            s.t0 = t;
                            s.t1 = t;
                            s.tid = String.valueOf(val);
                            active.put(slot, s);
                            slotTid.put(slot, val);
                        } else if (cur != null) {
                            finish(slot, active, t);
                        }
                    } else if (code.equals("ABS_MT_POSITION_X")) {
                        float[] p = pos.get(slot);
                        if (p == null) { p = new float[2]; pos.put(slot, p); }
                        p[0] = val / maxX;
                    } else if (code.equals("ABS_MT_POSITION_Y")) {
                        float[] p = pos.get(slot);
                        if (p == null) { p = new float[2]; pos.put(slot, p); }
                        p[1] = val / maxY;
                    }
                } else if (type.equals("SYN") && code.equals("SYN_REPORT")) {
                    for (Map.Entry<Integer, Stroke> e : active.entrySet()) {
                        float[] p = pos.get(e.getKey());
                        if (p == null) continue;
                        e.getValue().pts.add(new float[]{(float) t, p[0], p[1]});
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            for (Integer k : new ArrayList<>(active.keySet())) {
                finish(k, active, active.get(k) == null ? 0 : active.get(k).t1);
            }
        }
    }

    private static void finish(int slot, Map<Integer, Stroke> active, double t) {
        Stroke s = active.remove(slot);
        if (s == null) return;
        s.t1 = t;
        if (!s.pts.isEmpty()) {
            synchronized (lock) { strokes.add(s); }
        }
    }

    /** 这条触点的所有采样是否都落在悬浮窗矩形内。 */
    private static boolean strokeInRect(Stroke s, float[] r) {
        if (s.pts.isEmpty()) return false;
        for (float[] p : s.pts) {
            float x = p[1] * screenW, y = p[2] * screenH;
            if (x < r[0] || x > r[2] || y < r[1] || y > r[3]) return false;
        }
        return true;
    }

    /** 停止录制并保存成宏。返回是否保存成功。 */
    public static boolean stop(Context ctx) {
        if (!recording) return false;
        recording = false;
        try { if (shell != null) shell.write("pkill -f 'getevent -lt'"); } catch (Throwable ignored) {}
        try { if (shell != null) shell.close(); } catch (Throwable ignored) {}
        try { if (reader != null) reader.join(2000); } catch (Throwable ignored) {}
        shell = null;
        reader = null;

        List<Stroke> list;
        synchronized (lock) { list = strokes; strokes = new ArrayList<>(); }
        if (list.isEmpty()) {
            Toast.makeText(ctx, R.string.macro_empty, Toast.LENGTH_LONG).show();
            return false;
        }
        try {
            // 基准时间：第一笔的第一个采样
            double base = Double.MAX_VALUE, maxT = 0;
            for (Stroke s : list) {
                for (float[] p : s.pts) {
                    if (p[0] < base) base = p[0];
                    if (p[0] > maxT) maxT = p[0];
                }
            }
            // 剔掉点「开始录制 / 结束录制」悬浮窗的那几下（触点全在窗内），
            // 以及（旧的）点球停止那一下：开始时间在结束前 0.8 秒内
            List<Stroke> kept = new ArrayList<>();
            for (Stroke s : list) {
                if (excludeRect != null && strokeInRect(s, excludeRect)) continue;
                if (!s.pts.isEmpty() && s.pts.get(0)[0] > maxT - 0.8 && list.size() > 1) continue;
                kept.add(s);
            }
            if (kept.isEmpty()) kept = list;

            JSONArray arr = new JSONArray();
            long dur = 0;
            for (Stroke s : kept) {
                JSONArray pts = new JSONArray();
                for (float[] p : s.pts) {
                    JSONArray q = new JSONArray();
                    long ms = Math.round((p[0] - base) * 1000.0);
                    q.put(ms);
                    q.put(Math.round(p[1] * 100000f) / 100000f);
                    q.put(Math.round(p[2] * 100000f) / 100000f);
                    pts.put(q);
                    if (ms > dur) dur = ms;
                }
                JSONObject o = new JSONObject();
                o.put("down", Math.round((s.pts.get(0)[0] - base) * 1000.0));
                o.put("pts", pts);
                arr.put(o);
            }
            JSONObject macro = new JSONObject();
            macro.put("id", "m" + System.currentTimeMillis());
            macro.put("name", "宏 " + (MacroStore.list(ctx).size() + 1));
            macro.put("dur", dur);
            macro.put("w", screenW);
            macro.put("h", screenH);
            macro.put("repeat", 1);
            macro.put("interval", 300);
            macro.put("strokes", arr);
            MacroStore.add(ctx, macro);
            try {
                ctx.sendBroadcast(new android.content.Intent(ACTION_CHANGED).setPackage(ctx.getPackageName()));
            } catch (Throwable ignored) {}
            Toast.makeText(ctx, ctx.getString(R.string.macro_saved, arr.length(), Math.round(dur / 1000f)),
                    Toast.LENGTH_LONG).show();
            return true;
        } catch (Throwable t) {
            Toast.makeText(ctx, ctx.getString(R.string.macro_record_fail, String.valueOf(t.getMessage())),
                    Toast.LENGTH_LONG).show();
            return false;
        }
    }
}
