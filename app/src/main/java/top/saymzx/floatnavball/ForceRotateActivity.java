package top.saymzx.floatnavball;

import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Point;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.TextureView;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import java.io.InputStream;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 强制旋转（实验，交接文档方案 A「旋转容器」，主人 2026-12-28 拍板）：
 * 盒子物理屏固定横屏，竖屏应用前台时系统把逻辑屏转成竖幅 → 物理输出缩小居中留黑边。
 * 破局：建竖幅 VirtualDisplay（min×max + 系统 density，盒子 = 1440×2160@480）→ 目标应用
 * force-stop 清旧任务后经 Shizuku `am start --display` 拉上 VD → 容器不锁方向（跟物理屏原生
 * 朝向）→ TextureView 旋转 90°/270° 后保持原始宽高比按比例适配屏幕：盒子横屏比例合上=铺满
 * （scale=1 零变化）；手机竖屏比例不合=纯黑 letterbox 居中（竖着拿手机、上下黑边，主人口径）。
 * 触摸转发跟工作台同款低延迟路径（主人 2026-12-28 提醒：拖动延迟别重犯）：
 * 注入器就绪时逐 MotionEvent 流式 `inj`（IInputManager.injectInputEvent + displayId +
 * SOURCE_TOUCHSCREEN，手指实时跟手）；未就绪回退聚合 tap/swipe 走持久 sh 会话
 * （forwardCmd），DOWN 时顺手 ensureInjectorAsync 把快路径拉起来。
 * 退出（返回键/划卡）= 释放 VD + force-stop 目标（再进 = 冷启动；冷启动语义主人已对齐）。
 */
public class ForceRotateActivity extends AppCompatActivity {

    private static final String TAG = "ForceRotate";
    private static final String INJ_DEX_PATH = "/data/local/tmp/fnb_inj.dex";

    public static final String EXTRA_PKG = "fnb_fr_pkg";
    public static final String EXTRA_DEG = "fnb_fr_deg";

    private String pkg;
    private int deg = 90;

    private TextureView tv;
    private android.hardware.display.VirtualDisplay vd;
    private int displayId = -1;
    /** 会话换目标时复用同一 SurfaceTexture 重建 VD（onNewIntent 路径用）。 */
    private android.graphics.SurfaceTexture lastSt;
    private int lastW = -1;
    private int lastH = -1;
    /** 存活实例静态引用：服务侧发现活着就直接进程内换会话（FloatBallService.startForceRotate）。 */
    static ForceRotateActivity current;

    // ---- 逃主屏哨兵（工作台 escscan/ownscan + move-stack 同款，主人 2026-12-28：
    //      B站进视频页任务被搬去 display 0 夺前台，工作台解决过、同因移植）----
    /** 白名单：pkg → 我们 vd 上实际任务 id（ownscan 维护）；救回只认它，
     *  防把主人从主屏正常打开的同包名实例搬进容器。 */
    private final java.util.HashMap<String, Integer> escKnown = new java.util.HashMap<>();
    private final java.util.HashMap<Integer, Long> escMoveAt = new java.util.HashMap<>();
    /** 自退守卫：上轮 vd 上有自家任务、本轮没有 = 应用自己 finish 了（返回到根再按返回），
     *  重拉防黑窗（工作台 ownscan 同款语义）。 */
    private boolean ownThis;
    private boolean ownPrev;
    /** 本轮 ESC ack 命中 = 任务逃到了 display 0（归救回管，自退守卫别误判）。 */
    private boolean escThis;
    /** 启动/重拉抑制窗截止时刻：任务还没落上 vd 的窗口期别判自退，
     *  否则重拉启动窗被误判 → 重拉风暴（v83 实测：一次返回连拉两次）。 */
    private long ownSuppressUntil;
    private final Runnable escScanStep = new Runnable() {
        @Override public void run() {
            if (injectorReady && pkg != null && displayId >= 0) {
                injQueue.offer("escscan " + pkg);
                injQueue.offer("ownscan " + pkg + " " + pkg + " " + displayId + " " + displayId);
            }
            uiHandler.postDelayed(this, 1200);
        }
    };

    // ---- 共享注入器（工作台同款生命周期）----
    private android.os.Handler uiHandler;
    private ShizukuShell injector;
    private final Object injLock = new Object();
    private final LinkedBlockingQueue<String> injQueue = new LinkedBlockingQueue<>();
    private volatile boolean injectorReady = false;
    private volatile boolean injWriterRunning = true;
    private int injAttempt;

    // ---- 持久 sh 会话（回退聚合注入用）----
    private ShizukuShell shell;
    private final Object shellLock = new Object();

    // ---- 手势聚合（回退路径用）----
    private boolean multiTouch;
    private long gestureDownTime;
    private long cmdDownTime;
    private float cmdDownX, cmdDownY;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        uiHandler = new android.os.Handler(android.os.Looper.getMainLooper());
        if (getIntent() != null) {
            pkg = getIntent().getStringExtra(EXTRA_PKG);
            deg = getIntent().getIntExtra(EXTRA_DEG, 90);
        }
        if (pkg == null || pkg.isEmpty() || (deg != 90 && deg != 270)) {
            Log.w(TAG, "bad intent pkg=" + pkg + " deg=" + deg);
            finish();
            return;
        }
        // 朝向+几何基准：外接 HDMI 亮着（盒子=主人显示器）=锁横屏、几何取外显真实尺寸；
        // 没外接（手机）=锁竖屏、几何取本机。不看 display 0 当前配置——v85 不锁方向留下的
        // 竖转 override 会脏读（盒子实锤：stale override 下 getRealSize=1440x2160，LOCKED
        // 锁错朝向）。外显亮着时 display 0 会被横屏锁掰回横配置（v84 验证过）。
        android.view.Display def = getWindowManager().getDefaultDisplay();
        android.view.Display ext = null;
        try {
            // stub 缺 getType()/TYPE_*：用等价判定「ON + 非默认 + 真实尺寸横 = 外显」（盒子 HDMI）。
            android.hardware.display.DisplayManager dmm0 =
                    (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
            for (android.view.Display d : dmm0.getDisplays()) {
                if (d == def || d.getState() != android.view.Display.STATE_ON) continue;
                Point p = new Point();
                d.getRealSize(p);
                if (p.x > p.y) { ext = d; break; }
            }
        } catch (Throwable ignored) {}
        setRequestedOrientation(ext != null
                ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        // 刷新率对齐工作台：滚动期间系统省电策略给容器窗口评 60Hz（实测：工作台会话 120 /
        // 容器会话 60，主人体感卡）。显式 preferredDisplayModeId 锁最高刷新率模式，不靠启发式。
        try {
            android.view.Display d0 = getWindowManager().getDefaultDisplay();
            int prefer = 0;
            float best = 0f;
            for (android.view.Display.Mode m : d0.getSupportedModes()) {
                if (m.getRefreshRate() > best) { best = m.getRefreshRate(); prefer = m.getModeId(); }
            }
            if (prefer != 0) {
                android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.preferredDisplayModeId = prefer;
                getWindow().setAttributes(lp);
            }
        } catch (Throwable ignored) {}
        // edge-to-edge + 藏系统栏（盒子有 bogus cutout inset，藏掉最大化显示面积）
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowInsetsControllerCompat bars =
                new WindowInsetsControllerCompat(getWindow(), getWindow().getDecorView());
        bars.hide(WindowInsetsCompat.Type.systemBars());
        bars.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);

        // 语义（主人 2026-12-28 定死）：容器不锁方向、跟物理屏原生朝向；应用保持原始
        // 宽高比渲染进竖幅 VD（min×max），整块旋转 deg 度后按比例适配屏幕：比例合上=
        // 铺满（盒子横屏 scale=1，零变化），比例不合=纯黑 letterbox 居中（手机竖屏=
        // 上下黑边，竖着拿手机）。触摸命中经 View 变换矩阵逆映射回本地坐标 = VD 逻辑坐标。
        Point size = new Point();
        if (ext != null) {
            ext.getRealSize(size);
        } else {
            getWindowManager().getDefaultDisplay().getRealSize(size);
        }
        int sw = size.x;
        int sh = size.y;
        int vdW = Math.min(sw, sh);
        int vdH = Math.max(sw, sh);
        float fit = Math.min(sw / (float) vdH, sh / (float) vdW);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        root.setClipChildren(false); // 旋转前 tv 超出父容器的部分靠 clipChildren=false 保留
        root.setClipToPadding(false);
        tv = new TextureView(this);
        tv.setPivotX(vdW / 2f);
        tv.setPivotY(vdH / 2f);
        tv.setRotation(deg);
        tv.setScaleX(fit);
        tv.setScaleY(fit);
        tv.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(android.graphics.SurfaceTexture st, int w, int h) {
                lastSt = st;
                lastW = w;
                lastH = h;
                createDisplay(st, w, h);
            }
            @Override public void onSurfaceTextureSizeChanged(android.graphics.SurfaceTexture st, int w, int h) { }
            @Override public boolean onSurfaceTextureDestroyed(android.graphics.SurfaceTexture st) {
                releaseDisplay();
                return true;
            }
            @Override public void onSurfaceTextureUpdated(android.graphics.SurfaceTexture st) {
                // 工作台同款拉帧：VD 每帧更新都 invalidate 一次 TextureView，否则视图只在
                // 别的事件顺带重绘时才换帧，稳态滚动会卡成旧帧（主人 2026-12-28 手机体感）
                tv.invalidate();
            }
        });
        tv.setOnTouchListener((v, ev) -> { handleTouch(ev); return true; });
        root.addView(tv, new FrameLayout.LayoutParams(vdW, vdH, Gravity.CENTER));
        setContentView(root);
        current = this;
        uiHandler.postDelayed(escScanStep, 1500);
        Log.i(TAG, "onCreate pkg=" + pkg + " deg=" + deg + " screen=" + sw + "x" + sh
                + " vd=" + vdW + "x" + vdH + " fit=" + fit);

        // 注入器命令保序写出线程（工作台 wb-inj-writer 同款，加退出标志防线程泄漏）
        new Thread(() -> {
            try {
                while (injWriterRunning) {
                    String line = injQueue.poll(500, TimeUnit.MILLISECONDS);
                    if (line == null) continue;
                    synchronized (injLock) {
                        if (injector != null) injector.write(line);
                    }
                }
            } catch (Throwable ignored) {}
        }, "fr-inj-writer").start();
    }

    /**
     * 容器已在后台存活时再触发：NEW_TASK 把新 intent 投递给现有实例（不新建实例）。
     * 不处理的话旧会话（旧应用画面）会冒充新目标——主人 2026-12-28 盒子实测：触发 B站
     * 结果前台是上次会话的 TapTap。这里原地换会话：释放旧 VD（旧目标任务随之结束）+
     * force-stop 旧目标 + 新目标重建 VD 启动 + 旋转角更新。
     */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        swapSession(intent.getStringExtra(EXTRA_PKG), intent.getIntExtra(EXTRA_DEG, 90));
    }

    /**
     * 进程内换会话：释放旧 VD（旧目标任务随之结束）+ force-stop 旧目标 +
     * 新目标重建 VD 启动 + 旋转角更新。主入口=服务侧发现存活实例直接调
     * （FloatBallService.startForceRotate）；onNewIntent 留作兜底。
     */
    boolean swapSession(String npkg, int ndeg) {
        if (npkg == null || npkg.isEmpty() || (ndeg != 90 && ndeg != 270)) return false;
        if (npkg.equals(pkg) && ndeg == deg) return true; // 同会话重复触发：保持现状
        Log.i(TAG, "swapSession " + pkg + "/" + deg + " -> " + npkg + "/" + ndeg);
        final String oldPkg = pkg;
        pkg = npkg;
        deg = ndeg;
        tv.setRotation(deg);
        ownPrev = false; // 换会话重置自退守卫，防旧任务消失误判自退
        ownThis = false;
        releaseDisplay();
        if (!oldPkg.equals(pkg)) {
            new Thread(() -> {
                try { ShizukuShell.exec("am force-stop " + oldPkg, 4000); } catch (Throwable ignored) {}
            }, "fr-swap-clean").start();
        }
        if (lastSt != null && lastW > 0 && lastH > 0) {
            createDisplay(lastSt, lastW, lastH);
        } else {
            Log.w(TAG, "swapSession: surface not ready, 本次触发忽略");
        }
        return true;
    }

    private void createDisplay(android.graphics.SurfaceTexture st, int w, int h) {
        if (w <= 0 || h <= 0) return;
        releaseDisplay();
        try {
            int dpi = getResources().getDisplayMetrics().densityDpi;
            android.hardware.display.DisplayManager dmm =
                    (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
            android.hardware.display.VirtualDisplayConfig cfg =
                    new android.hardware.display.VirtualDisplayConfig.Builder("fnb-fr", w, h, dpi)
                            .setSurface(new android.view.Surface(st))
                            .setRequestedRefreshRate(peakRefreshRate())
                            .build();
            vd = dmm.createVirtualDisplay(cfg, null, null);
            displayId = vd.getDisplay().getDisplayId();
            Log.i(TAG, "VD id=" + displayId + " " + w + "x" + h + "@" + dpi);
            ensureInjectorAsync(); // 开场就把快路径拉起来（工作台同款时机）
            launchTarget();
        } catch (Throwable t) {
            Log.e(TAG, "createVirtualDisplay failed", t);
            Toast.makeText(this, R.string.force_rotate_vd_fail, Toast.LENGTH_LONG).show();
            finish();
        }
    }

    /** 目标应用拉上 VD：force-stop 清掉真屏旧任务（冷启动语义已对齐）→ am start --display。 */
    private void launchTarget() {
        final int did = displayId;
        final String comp = resolveComponent(pkg);
        final String targetPkg = pkg; // 捕获：CLEAR_TOP 换会话后字段会变，旧线程别误读误杀
        ownSuppressUntil = SystemClock.uptimeMillis() + 6000; // 抑制窗：启动期别判自退
        ownPrev = false;
        ownThis = false;
        escThis = false;
        if (comp == null) {
            Toast.makeText(this, R.string.force_rotate_launch_fail, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        new Thread(() -> {
            try {
                ShizukuShell.exec("am force-stop " + targetPkg, 4000);
                Thread.sleep(250);
                if (isFinishing()) return; // CLEAR_TOP 换会话时旧启动线程作废，别往死 display 打
                String out = ShizukuShell.exec("am start --display " + did + " -n " + comp + " 2>&1", 6000);
                Log.i(TAG, "am start -> " + out.trim());
            } catch (Throwable t) {
                Log.e(TAG, "launch failed", t);
                runOnUiThread(() -> {
                    Toast.makeText(this, R.string.force_rotate_launch_fail, Toast.LENGTH_LONG).show();
                    finish();
                });
            }
        }, "fr-launch").start();
    }

    /**
     * 触摸转发（工作台 handleTouch 同款）：注入器就绪 → 逐事件流式 inj（跟手）；
     * 未就绪 → 聚合 tap/swipe 走持久 sh 会话，DOWN 时 ensureInjectorAsync。
     * 坐标 = TextureView 本地坐标（View 旋转逆映射已把物理坐标转回 VD 逻辑坐标）。
     */
    /** 返回键注入 VD 应用（工作台 sendBackToFocused 同款）：容器不退出；
     *  注入器/VD 没就绪才回退成退出容器。退出主路径=划卡。 */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) sendBackToApp();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void sendBackToApp() {
        long now = SystemClock.uptimeMillis();
        if (displayId < 0 || !injectorReady) {
            Log.i(TAG, "[back] app not ready, exiting container");
            finish();
            return;
        }
        Log.i(TAG, "[back] -> display " + displayId);
        injQueue.offer("key " + displayId + " " + now + " " + now);
    }

    /** ownscan 轮末：上轮有本轮无 = 应用自退 → 重拉（冷启动回主页语义，工作台同款）。 */
    private void roundOwn() {
        long now = SystemClock.uptimeMillis();
        if (now < ownSuppressUntil) { // 启动/重拉窗口期：任务未落 vd 不判自退
            ownPrev = ownThis;
            ownThis = false;
            return;
        }
        // 逃屏-aware：任务在 display 0（escThis）归救回管，不判自退——两机制抢同一事件
        // 会互相打架（v85 盒子实锤：escape→relaunch→escape 循环，bili 反复重启）。
        if (ownPrev && !ownThis && !escThis && pkg != null && displayId >= 0) {
            Log.i(TAG, "[own] app self-exited on vd, relaunch");
            launchTarget();
        }
        ownPrev = ownThis;
        ownThis = false;
        escThis = false;
    }

    private void handleTouch(MotionEvent ev) {
        float x = ev.getX();
        float y = ev.getY();
        long now = SystemClock.uptimeMillis();
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            gestureDownTime = now;
            multiTouch = ev.getPointerCount() > 1;
        }
        if (multiTouch) return;
        if (injectorReady && displayId >= 0) {
            injQueue.offer("inj " + action + " " + (int) x + " " + (int) y
                    + " " + gestureDownTime + " " + now + " " + displayId);
            return;
        }
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                cmdDownTime = now;
                cmdDownX = x;
                cmdDownY = y;
                ensureInjectorAsync();
                return;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (displayId < 0) return;
                long dt = now - cmdDownTime;
                float dx = x - cmdDownX;
                float dy = y - cmdDownY;
                String cmd;
                if (Math.hypot(dx, dy) < 24f && dt < 350L) {
                    cmd = "input -d " + displayId + " tap " + (int) x + " " + (int) y;
                } else {
                    cmd = "input -d " + displayId + " swipe " + (int) cmdDownX + " " + (int) cmdDownY
                            + " " + (int) x + " " + (int) y + " " + Math.min(dt, 400);
                }
                forwardCmd(cmd);
                return;
            }
            default:
                return;
        }
    }

    /** 持久 sh 会话写一条命令（工作台 forwardCmd 同款；失败即弃会话，下次重开）。 */
    private void forwardCmd(final String cmd) {
        new Thread(() -> {
            try {
                ShizukuShell s;
                synchronized (shellLock) {
                    if (shell == null) shell = ShizukuShell.open();
                    s = shell;
                }
                s.write(cmd + " 2>&1");
            } catch (Throwable t) {
                synchronized (shellLock) {
                    try { if (shell != null) shell.close(); } catch (Throwable ignored) {}
                    shell = null;
                }
                Log.e(TAG, "forward failed", t);
            }
        }, "fr-forward").start();
    }

    // ---------------- 注入器生命周期（工作台 ensureInjector 同款，去掉工作台专属哨兵） ----------------

    private void ensureInjectorAsync() {
        new Thread(this::ensureInjector, "fr-inj-ensure").start();
    }

    private void ensureInjector() {
        synchronized (injLock) {
            if (injectorReady || injector != null) return;
            try {
                if (!ShizukuShell.available()) {
                    if (injAttempt++ < 10) uiHandler.postDelayed(this::ensureInjector, 2000);
                    return;
                }
                pushInjectorDex();
                ShizukuShell inj = ShizukuShell.openExec(new String[]{
                        "/system/bin/app_process",
                        "-Djava.class.path=" + INJ_DEX_PATH,
                        "/", "com.fnb.spike.InjectMain"});
                synchronized (injLock) {
                    injector = inj;
                }
                startInjectorReader();
                inj.write("init");
                injectorReady = true;
                injAttempt = 0;
                Log.i(TAG, "injector ready");
            } catch (Throwable t) {
                Log.e(TAG, "ensureInjector failed", t);
            }
        }
    }

    private void pushInjectorDex() throws Exception {
        InputStream in = getResources().openRawResource(R.raw.fnb_inj);
        byte[] data = new byte[in.available()];
        int read = 0;
        while (read < data.length) {
            int n = in.read(data, read, data.length - read);
            if (n <= 0) break;
            read += n;
        }
        in.close();
        String b64 = Base64.encodeToString(data, Base64.NO_WRAP);
        ShizukuShell sh = ShizukuShell.open();
        try {
            sh.write(": > /data/local/tmp/fnb_inj.b64");
            Thread.sleep(150);
            for (int i = 0; i < b64.length(); i += 3000) {
                sh.write("printf '%s' '" + b64.substring(i, Math.min(b64.length(), i + 3000))
                        + "' >> /data/local/tmp/fnb_inj.b64");
                Thread.sleep(120);
            }
            sh.write("base64 -d /data/local/tmp/fnb_inj.b64 > " + INJ_DEX_PATH);
            Thread.sleep(300);
        } finally {
            try { sh.close(); } catch (Throwable ignored) {}
        }
    }

    /** 注入器 ack 按行解析：ESC=逃屏报告（救回），OWN=vd 上白名单任务（维护 escKnown），其余留日志。 */
    private void startInjectorReader() {
        new Thread(() -> {
            try {
                byte[] buf = new byte[1024];
                InputStream in;
                synchronized (injLock) { in = injector == null ? null : injector.input(); }
                if (in == null) return;
                int n;
                StringBuilder acc = new StringBuilder();
                while ((n = in.read(buf)) > 0) {
                    acc.append(new String(buf, 0, n, "UTF-8"));
                    int nl;
                    while ((nl = acc.indexOf("\n")) >= 0) {
                        String s = acc.substring(0, nl).trim();
                        acc.delete(0, nl + 1);
                        if (s.isEmpty()) continue;
                        Log.d(TAG, "inj ack: " + s);
                        String[] parts = s.split(" ");
                        try {
                            if (parts.length >= 3 && parts[0].equals("ESC") && !parts[1].equals("SCAN")) {
                                final int tid = Integer.parseInt(parts[1]);
                                final String epkg = parts[2];
                                uiHandler.post(() -> {
                                    if (epkg.equals(pkg)) escThis = true;
                                    rescueEscapedTask(tid, epkg);
                                });
                            }
                            if (parts.length >= 4 && parts[0].equals("OWN") && !parts[1].equals("SCAN")) {
                                final int odisp = Integer.parseInt(parts[1]);
                                final int otid = Integer.parseInt(parts[2]);
                                final String opkg = parts[3];
                                uiHandler.post(() -> {
                                    if (odisp == displayId) escKnown.put(opkg, otid);
                                    if (opkg.equals(pkg)) ownThis = true;
                                });
                            }
                            if (parts.length >= 2 && parts[0].equals("OWN")
                                    && parts[1].equals("SCAN")) {
                                uiHandler.post(this::roundOwn);
                            }
                        } catch (NumberFormatException ignored) { }
                    }
                }
            } catch (Throwable ignored) {}
        }, "fr-inj-reader").start();
    }

    /** 逃屏救回（工作台 rescueEscapedTask 同款）：白名单核对 + 3s 冷却 + move-stack 搬回 vd。 */
    private void rescueEscapedTask(int tid, String pkg) {
        Integer known = escKnown.get(pkg);
        if (known == null || known.intValue() != tid) {
            Log.i(TAG, "[esc] skip task " + tid + " (" + pkg + "): not our vd task (known="
                    + known + ")");
            return;
        }
        long now = SystemClock.uptimeMillis();
        Long last = escMoveAt.get(tid);
        if (last != null && now - last < 3000) return;
        escMoveAt.put(tid, now);
        if (displayId < 0) return;
        Log.i(TAG, "[esc] task " + tid + " (" + pkg + ") escaped to display 0, moving back to " + displayId);
        final int d = displayId;
        new Thread(() -> {
            try {
                ShizukuShell.exec("am display move-stack " + tid + " " + d, 3000);
            } catch (Throwable t) {
                Log.e(TAG, "[esc] move-stack failed", t);
            }
        }, "fr-esc-move").start();
    }

    private void releaseDisplay() {
        try { if (vd != null) vd.release(); } catch (Throwable ignored) {}
        vd = null;
        displayId = -1;
    }

    private String resolveComponent(String p) {
        try {
            android.content.Intent i = getPackageManager().getLaunchIntentForPackage(p);
            if (i != null && i.getComponent() != null) {
                return p + "/" + i.getComponent().getClassName();
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private float peakRefreshRate() {
        try {
            android.view.Display d = getWindowManager().getDefaultDisplay();
            android.view.Display.Mode current = d.getMode();
            float best = 0f;
            for (android.view.Display.Mode m : d.getSupportedModes()) {
                if (current != null && (m.getPhysicalWidth() != current.getPhysicalWidth()
                        || m.getPhysicalHeight() != current.getPhysicalHeight())) continue;
                if (m.getRefreshRate() > best) best = m.getRefreshRate();
            }
            if (best <= 0f) best = d.getRefreshRate();
            return best;
        } catch (Throwable t) {
            return 0f;
        }
    }

    @Override
    protected void onDestroy() {
        if (current == this) current = null;
        uiHandler.removeCallbacks(escScanStep);
        injWriterRunning = false;
        releaseDisplay();
        synchronized (injLock) {
            try { if (injector != null) injector.close(); } catch (Throwable ignored) {}
            injector = null;
            injectorReady = false;
        }
        synchronized (shellLock) {
            try { if (shell != null) shell.close(); } catch (Throwable ignored) {}
            shell = null;
        }
        final String p = pkg;
        if (p != null) {
            // 划卡/返回退出：清掉 VD 上的目标任务，防 recents 孤儿卡（工作台 sweep 同款教训）
            new Thread(() -> {
                try { ShizukuShell.exec("am force-stop " + p, 4000); } catch (Throwable ignored) {}
            }, "fr-destroy-clean").start();
        }
        super.onDestroy();
    }
}