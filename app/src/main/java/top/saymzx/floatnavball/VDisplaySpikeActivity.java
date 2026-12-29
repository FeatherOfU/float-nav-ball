package top.saymzx.floatnavball;

import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.io.InputStream;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * 悬浮球工作台 v36 —— 全景屏（PaperFly OpenCanvas 同纪律，主人 2026-12-28 拍板替换拖拽工作台）。
 *
 * 画布 = 开窗朝向的全场景尺寸，开窗定死、会话内永不 resize（旋转除外，走 v33  proven 重建链）。
 * 应用按全屏布局渲染；所有姿态（SPLIT / FOCUS_L / FOCUS_R）= 宿主在画布上开的 1:1 裁切窗
 * （translation + setClipBounds，scale 恒 1）：分屏 = 半屏裁切窗，焦点 = 近全屏裁切窗（看更多、不糊），
 * 露边 = 1:1 裁切条。姿态切换 = 裁切窗矩形弹簧插值（~280ms），零系统调用、零重建、零 resize 竞赛链。
 * 交互（无分隔条拖拽）：点中缝条循环 SPLIT→FOCUS_L→FOCUS_R；点露边条或中缝条回 SPLIT。
 * 画布/视口解耦 + 裁切窗纪律 = PaperFly 全景屏单测锁死的那条（ZERO VirtualDisplay resize）。
 */
public class VDisplaySpikeActivity extends AppCompatActivity {

    private static final String TAG = "VDisplaySpike";
    private static final String INJ_DEX_PATH = "/data/local/tmp/fnb_inj.dex";
    private static final long POSE_ANIM_MS = 280L;

    public static final String EXTRA_PKG_A = "fnb_pkg_a";
    public static final String EXTRA_PKG_B = "fnb_pkg_b";

    enum Pose { SPLIT, FOCUS_L, FOCUS_R }

    /** 裁切窗状态：视图平移 (tx,ty) + 画布内区域 (rx,ry,rw,rh)。 */
    private static final class Crop {
        float tx, ty, rw, rh, rx, ry;
    }

    /** 带命中过滤的 TextureView。setClipBounds 只裁绘制不裁命中：tv 的 bounds 是全画布+translation，
     *  姿态切换后露边（Z 序高）会以全场景 bounds 抢走所有落在对面裁切窗里的点击
     *  （主人 2026-12-28 实测：切几次姿态后触摸错位、再切直接失效）。
     *  这里按与 clipBounds 相同的矩形在视图坐标里过滤（ViewGroup 投递前已逆平移）：
     *  窗外点 return false，父容器把命中交给下一个 Z 序更低的子 View；
     *  已持有目标的 gesture 由 dispatch 直送目标，不受影响。 */
    private static class ClipTextureView extends android.view.TextureView {
        Rect clipHit;

        ClipTextureView(android.content.Context c) {
            super(c);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            Rect cr = clipHit;
            if (cr != null) {
                float x = ev.getX();
                float y = ev.getY();
                if (x < cr.left || x >= cr.right || y < cr.top || y >= cr.bottom) return false;
            }
            return super.dispatchTouchEvent(ev);
        }
    }

    /** 单个 pane：TextureView（画布尺寸）+ vd + 裁切窗当前/目标。 */
    private final class Pane {
        final String name;
        final ClipTextureView tv;
        android.hardware.display.VirtualDisplay vd;
        int displayId = -1;
        int dispW = -1;
        int dispH = -1;
        int canvasW = -1;
        int canvasH = -1;
        String lastComponent;
        long gestureDownTime;
        long cmdDownTime;
        final float[] cmdDownPt = new float[2];
        Runnable paneUnmask;
        final Crop cur = new Crop();
        final Crop tgt = new Crop();
        /** 任务丢失占位块（主人 2026-12-28 拍板：零重拉闪动，点按重开）。 */
        final android.widget.TextView ph;
        /** 白底图标遮罩（主人 2026-12-28：重排/开场遮罩 = 白底 + 应用图标，就绪后去掉）。 */
        final android.widget.FrameLayout mask;
        final android.widget.ImageView maskIcon;
        /** 当前已施加到任务窗的 bounds（display 坐标），null = 未发过。 */
        int[] bounds;
        /** 重排就绪观察器：bounds 变化后等帧空闲再去白底遮罩。 */
        boolean awaitingReflow;
        long boundsAt;
        volatile long lastFrameAt;
        /** 观察期内无新帧（应用不响应 bounds 重绘，如 heytap 浏览器）时是否兜底重拉。 */
        boolean stuckRelaunch;

        Pane(String name) {
            this.name = name;
            tv = new ClipTextureView(VDisplaySpikeActivity.this);
            Log.i(TAG, "[" + name + "] pane ctor");
            tv.setOpaque(false);
            tv.setSurfaceTextureListener(new android.view.TextureView.SurfaceTextureListener() {
                @Override public void onSurfaceTextureAvailable(android.graphics.SurfaceTexture st, int w, int h) {
                    createDisplay(st, w, h);
                }
                @Override public void onSurfaceTextureSizeChanged(android.graphics.SurfaceTexture st, int w, int h) {
                    if (w > 0 && h > 0) scheduleRecreate(st, w, h);
                }
                @Override public boolean onSurfaceTextureDestroyed(android.graphics.SurfaceTexture st) {
                    releaseDisplay();
                    return true;
                }
                @Override public void onSurfaceTextureUpdated(android.graphics.SurfaceTexture st) {
                    tv.invalidate();
                    lastFrameAt = SystemClock.uptimeMillis();
                    if (awaitingReflow) uiHandler.post(() -> reflowCheck(false));
                }
            });
            tv.setOnTouchListener((v, ev) -> {
                handleTouch(Pane.this, ev);
                return true;
            });
            ph = new android.widget.TextView(VDisplaySpikeActivity.this);
            ph.setGravity(android.view.Gravity.CENTER);
            ph.setTextColor(0xFFB8C0C8);
            ph.setBackgroundColor(0xF2101418);
            ph.setTextSize(15f);
            ph.setVisibility(View.GONE);
            ph.setOnClickListener(v -> tapPlaceholder());
            mask = new android.widget.FrameLayout(VDisplaySpikeActivity.this);
            mask.setBackgroundColor(0xFFFFFFFF);
            mask.setClickable(true); // 遮罩期间拦触摸（应用重排/启动中）
            mask.setVisibility(View.GONE);
            maskIcon = new android.widget.ImageView(VDisplaySpikeActivity.this);
            mask.addView(maskIcon, new android.widget.FrameLayout.LayoutParams(
                    dp(72), dp(72), android.view.Gravity.CENTER));
        }

        private String simplePkg() {
            String c = lastComponent;
            if (c == null) return "";
            int slash = c.indexOf('/');
            // 只在包名段里找点：lastIndexOf('.') 会搜到斜杠后类名里的点，
            // substring(begin>end) 直接抛 StringIndexOutOfBounds（v44 实机崩溃点）
            String pkg = slash > 0 ? c.substring(0, slash) : c;
            int dot = pkg.lastIndexOf('.');
            return pkg.substring(dot + 1);
        }

        private long phRelaunchAt;

        void tapPlaceholder() {
            long now = SystemClock.uptimeMillis();
            if (now - phRelaunchAt < 3000) return; // 防连点双拉
            phRelaunchAt = now;
            Log.i(TAG, "[" + name + "] placeholder tap -> relaunch");
            relaunchOnNewDisplay();
        }

        void createDisplay(android.graphics.SurfaceTexture st, int w, int h) {
            if (w <= 0 || h <= 0) return;
            releaseDisplay();
            try {
                DisplayMetrics dm = getResources().getDisplayMetrics();
                android.hardware.display.DisplayManager dmm =
                        (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
                android.hardware.display.VirtualDisplayConfig cfg =
                        new android.hardware.display.VirtualDisplayConfig.Builder("fnb-" + name, w, h, dm.densityDpi)
                                .setSurface(new android.view.Surface(st))
                                .setRequestedRefreshRate(peakRefreshRate())
                                .build();
                vd = dmm.createVirtualDisplay(cfg, null, null);
                displayId = vd.getDisplay().getDisplayId();
                dispW = w;
                dispH = h;
                canvasW = w;
                canvasH = h;
                Log.i(TAG, "[" + name + "] display id=" + displayId + " " + w + "x" + h);
                ensureInjectorAsync();
                // v91：遮罩提前——虚拟显示建成即上白底遮罩，不等 relaunch 线程的
                // injector 就绪（进程被杀后开场需重建注入器，实测黑窗 ~1.2s）。
                // maskPane/showMask 幂等，relaunch 线程里那次 post 保留作双保险。
                if (lastComponent != null) {
                    uiHandler.post(() -> maskPane(Pane.this));
                    relaunchOnNewDisplay();
                } else schedulePaneUnmask(120);
            } catch (Throwable t) {
                Log.e(TAG, "[" + name + "] createVirtualDisplay failed", t);
                schedulePaneUnmask(120);
            }
        }

        void releaseDisplay() {
            uiHandler.removeCallbacks(pendingCreate);
            pendingSt = null;
            try { if (vd != null) vd.release(); } catch (Throwable ignored) {}
            vd = null;
            displayId = -1;
            bounds = null;
            awaitingReflow = false;
            uiHandler.removeCallbacks(reflowCap);
        }

        private android.graphics.SurfaceTexture pendingSt;
        private int pendingW;
        private int pendingH;
        private final Runnable pendingCreate = new Runnable() {
            @Override public void run() {
                if (pendingSt != null) createDisplay(pendingSt, pendingW, pendingH);
            }
        };

        /** 画布尺寸未变（裁切窗/姿态动画）不重建；仅开场与旋转重建。 */
        void scheduleRecreate(android.graphics.SurfaceTexture st, int w, int h) {
            if (w == dispW && h == dispH) return;
            pendingSt = st;
            pendingW = w;
            pendingH = h;
            uiHandler.removeCallbacks(pendingCreate);
            uiHandler.postDelayed(pendingCreate, 250);
        }

        private void relaunchOnNewDisplay() {
            final int did = displayId;
            final String comp = lastComponent;
            new Thread(() -> {
                try {
                    long t0 = SystemClock.uptimeMillis();
                    while (!injectorReady && SystemClock.uptimeMillis() - t0 < 25000) {
                        Thread.sleep(200);
                    }
                    uiHandler.post(() -> maskPane(Pane.this));
                    injQueue.offer("killtask " + comp);
                    Thread.sleep(250);
                    ShizukuShell.exec("am start --display " + did + " -n " + comp + " 2>&1", 4000);
                    uiHandler.post(() -> {
                        int[] br = paneBoundsRect(Pane.this);
                        bounds = br;
                        // wctwait：等任务出现再施加 bounds（解暖启动竞态——窗口生来带 bounds，
                        // 不依赖应用对运行中改 bounds 的重绘）
                        String rect = br[0] + " " + br[1] + " " + (br[0] + br[2]) + " " + (br[1] + br[3]);
                        String mode = (dispW > dispH || pose == Pose.SPLIT) ? " 5" : " 1";
                        injQueue.offer("wctwait " + name + " " + displayId + " " + comp + " "
                                + rect + " " + comp + " " + rect + mode + " 3000");
                        startReflowWatch(6000, false); // 开场/旋转：任务丢失归哨兵管，不在此兜底重拉
                    });
                } catch (Throwable t) {
                    Log.e(TAG, "[" + name + "] relaunch failed", t);
                    schedulePaneUnmask(120);
                }
            }, "wb-relaunch-" + name).start();
        }

        /** 豁免 WCT：模式按画布长宽比（宽>高踩 letterbox → 模式 5）+ SPLIT 半幅窗也要模式 5
         *  （freeform 才认 bounds，竖屏半幅同样需要）。bounds 跟姿态（主人 2026-12-28 半幅 bounds 方案）。 */
        void sendPaneWct(String comp, int x, int y, int w, int h, boolean half) {
            if (displayId < 0 || comp == null) return;
            String rect = x + " " + y + " " + (x + w) + " " + (y + h);
            String mode = (dispW > dispH || half) ? " 5" : " 1";
            injQueue.offer("wct " + name + " " + displayId + " " + comp + " " + rect + " " + comp + " " + rect + mode);
        }

        void schedulePaneUnmask(long delayMs) {
            if (paneUnmask != null) uiHandler.removeCallbacks(paneUnmask);
            paneUnmask = () -> unmaskPane(this);
            uiHandler.postDelayed(paneUnmask, delayMs);
        }

        /** 把当前裁切窗刷到视图：translation + clip（视图坐标 = 画布坐标区域）。 */
        void applyCrop(Crop c) {
            tv.setTranslationX(c.tx);
            tv.setTranslationY(c.ty);
            Rect hit = new Rect((int) c.rx, (int) c.ry,
                    (int) (c.rx + c.rw), (int) (c.ry + c.rh));
            tv.setClipBounds(hit);
            tv.clipHit = hit;
            if (ph.getVisibility() == View.VISIBLE) {
                android.view.ViewGroup.LayoutParams plp = ph.getLayoutParams();
                plp.width = (int) c.rw;
                plp.height = (int) c.rh;
                ph.setLayoutParams(plp);
                ph.setTranslationX(c.tx + c.rx);
                ph.setTranslationY(c.ty + c.ry);
            }
            android.view.ViewGroup.LayoutParams ml = mask.getLayoutParams();
            ml.width = (int) c.rw;
            ml.height = (int) c.rh;
            mask.setLayoutParams(ml);
            mask.setTranslationX(c.tx + c.rx);
            mask.setTranslationY(c.ty + c.ry);
        }

        /** 白底图标遮罩：重排/开场期间盖住本窗，就绪（帧空闲）或兜底超时去掉。 */
        void showMask() {
            if (mask.getVisibility() == View.VISIBLE) return;
            String pkg = pkgOf(this);
            if (!pkg.isEmpty() && maskIcon.getDrawable() == null) {
                try {
                    maskIcon.setImageDrawable(getPackageManager().getApplicationIcon(pkg));
                } catch (Throwable ignored) {}
            }
            mask.animate().cancel();
            mask.setVisibility(View.VISIBLE);
            mask.setAlpha(1f);
        }

        void hideMask() {
            if (mask.getVisibility() != View.VISIBLE) return;
            mask.animate().cancel();
            mask.animate().alpha(0f).setDuration(150)
                    .withEndAction(() -> mask.setVisibility(View.GONE)).start();
        }

        void startReflowWatch(long capMs, boolean stuckRelaunch) {
            awaitingReflow = true;
            this.stuckRelaunch = stuckRelaunch;
            boundsAt = SystemClock.uptimeMillis();
            lastFrameAt = 0;
            uiHandler.removeCallbacks(reflowCap);
            uiHandler.postDelayed(reflowCap, capMs);
        }

        private final Runnable reflowCap = new Runnable() {
            @Override public void run() {
                reflowCheck(true);
            }
        };

        /** 重排就绪判定（主人 2026-12-28 拍板帧检测兜底）：bounds 变化后必须有新帧（lastFrameAt>boundsAt）
         *  且帧空闲 ≥450ms = 重排完成去遮罩；观察期内一帧都没有 = 应用不响应 bounds 重绘
         *  （WM 已放位但窗口面不跟，如 heytap 浏览器）→ 2.5s 兜底重拉本 pane（白底遮罩盖住过程）。 */
        void reflowCheck(boolean cap) {
            if (!awaitingReflow) return;
            long now = SystemClock.uptimeMillis();
            if (lastFrameAt == 0) {
                if (stuckRelaunch && now - boundsAt >= 2500) {
                    awaitingReflow = false;
                    uiHandler.removeCallbacks(reflowCap);
                    Log.i(TAG, "[" + name + "] reflow stuck (no new frame), relaunch");
                    relaunchOnNewDisplay();
                } else {
                    uiHandler.postDelayed(() -> reflowCheck(false), 120);
                }
                return;
            }
            boolean idle = now - lastFrameAt >= 450;
            if (cap || (now - boundsAt >= 600 && idle)) {
                awaitingReflow = false;
                uiHandler.removeCallbacks(reflowCap);
                unmaskPane(this);
                Log.i(TAG, "[" + name + "] reflow ready, unmask");
            } else {
                uiHandler.postDelayed(() -> reflowCheck(false), 120);
            }
        }
    }

    private FrameLayout root;
    private FrameLayout content;
    private View seam;
    private View peekTouch;
    private Pane paneL;
    private Pane paneR;

    private Pose pose = Pose.SPLIT;
    private boolean horizontal = true;
    /** 焦点 pane = 最后触摸的 pane（FOCUS 姿态默认裁切窗 pane）；返回键注入对象。 */
    private Pane focusedPane;
    private int seamPx;
    private int peekPx;

    private android.os.Handler uiHandler;
    private final Runnable animStep = new Runnable() {
        @Override public void run() {
            stepPoseAnim();
        }
    };
    private long animStart;
    private boolean animating;
    private final float[] animFrom = new float[16];
    private final float[] animTo = new float[16];

    // ---- 共享注入器 ----
    private ShizukuShell injector;
    private final Object injLock = new Object();
    private final LinkedBlockingQueue<String> injQueue = new LinkedBlockingQueue<>();
    private volatile boolean injectorReady = false;

    private ShizukuShell shell;
    private final Object shellLock = new Object();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        uiHandler = new android.os.Handler(android.os.Looper.getMainLooper());
        seamPx = dp(12);
        peekPx = dp(48);
        horizontal = getResources().getConfiguration().orientation
                != android.content.res.Configuration.ORIENTATION_PORTRAIT;

        // 主人 2026-12-28：工作台全屏 = 隐藏状态栏。setContentView 前 hide，首块 surface
        // 就是全屏尺寸，避开「先有状态栏画布再重建」的二次链。手势滑出瞬时状态栏后自动回隐。
        androidx.core.view.WindowInsetsControllerCompat ics =
                androidx.core.view.WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        // 盒子 One UI 实测：只 hide 状态栏不够，系统栏区被涂黑成上下黑边；
        // 连导航栏一起 hide + 传统 FLAG_FULLSCREEN 兜底。手机 ColorOS 行为不变。
        ics.hide(androidx.core.view.WindowInsetsCompat.Type.statusBars()
                | androidx.core.view.WindowInsetsCompat.Type.navigationBars());
        ics.setSystemBarsBehavior(
                androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);

        root = new RootFrame(this);
        root.setBackgroundColor(0xFF101418);
        content = new FrameLayout(this);
        root.addView(content, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // 窗口挖孔/系统栏属性跟朝向走（applyWindowInsetsAttrs）；insets listener 常驻，
        // padding 按 horizontal 取 systemBars top/bottom（竖屏 0，横屏让状态栏/导航栏位）
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            // 盒子 One UI 实测黑边排查：padding 恒 0（edge-to-edge，系统栏盖在内容上=标准行为），
            // 让位逻辑取消；诊断日志留一条看 inset 报告值。
            androidx.core.graphics.Insets sb = insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.systemBars());
            if (sb.top > 0 || sb.bottom > 0) {
                Log.i(TAG, "[insets] top=" + sb.top + " bottom=" + sb.bottom
                        + " vis=" + insets.isVisible(androidx.core.view.WindowInsetsCompat.Type.statusBars())
                        + "/" + insets.isVisible(androidx.core.view.WindowInsetsCompat.Type.navigationBars()));
            }
            v.setPadding(0, 0, 0, 0);
            return insets;
        });
        applyWindowInsetsAttrs();

        paneL = new Pane("L");
        paneR = new Pane("R");
        content.addView(paneL.tv, new FrameLayout.LayoutParams(1, 1));
        content.addView(paneL.mask, new FrameLayout.LayoutParams(1, 1));
        content.addView(paneR.tv, new FrameLayout.LayoutParams(1, 1));
        content.addView(paneR.mask, new FrameLayout.LayoutParams(1, 1));
        focusedPane = paneL;

        peekTouch = new View(this);
        peekTouch.setBackgroundColor(0x00FFFFFF);
        peekTouch.setVisibility(View.INVISIBLE);
        peekTouch.setOnClickListener(v -> {
            // 主人 2026-12-28：点露边小窗 = 把它放大（左右焦点互换）；回分屏走中缝
            if (pose == Pose.FOCUS_L) setPose(Pose.FOCUS_R);
            else if (pose == Pose.FOCUS_R) setPose(Pose.FOCUS_L);
        });
        content.addView(peekTouch, new FrameLayout.LayoutParams(1, 1));

        seam = buildSeam();
        content.addView(seam, new FrameLayout.LayoutParams(seamPx, seamPx));
        // 占位块 Z 序最上：露边/中缝触摸区之下它说了算（pane 死了没得点）
        content.addView(paneL.ph, new FrameLayout.LayoutParams(1, 1));
        content.addView(paneR.ph, new FrameLayout.LayoutParams(1, 1));
        // 退出红标：独立浮层放屏幕最上（中缝带才 42px 厚，红标画缝里会被裁切——主人 2026-12-28），
        // 点灰点呼出/收回，淡入淡出，点标退出
        closeBadge = new View(this) {
            @Override protected void onDraw(android.graphics.Canvas canvas) {
                super.onDraw(canvas);
                int w = getWidth();
                int h = getHeight();
                float cx = w / 2f;
                float cy = h / 2f;
                float r = Math.min(w, h) / 2f - dp(1);
                badgePaint.setStyle(android.graphics.Paint.Style.FILL);
                badgePaint.setColor(0xFFD93025);
                canvas.drawCircle(cx, cy, r, badgePaint);
                float cross = r * 0.45f;
                badgePaint.setColor(0xFFFFFFFF);
                badgePaint.setStyle(android.graphics.Paint.Style.STROKE);
                badgePaint.setStrokeWidth(dp(3));
                canvas.drawLine(cx - cross, cy - cross, cx + cross, cy + cross, badgePaint);
                canvas.drawLine(cx - cross, cy + cross, cx + cross, cy - cross, badgePaint);
            }
        };
        closeBadge.setVisibility(View.GONE);
        closeBadge.setOnClickListener(v -> exitWorkbench());
        // 锚定中缝灰点中心（applyPose 里按 seamRect 摆 translation）：完整不裁切、跟姿态走
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(48), dp(48));
        content.addView(closeBadge, blp);
        // 红标呼出期间模态.dismiss：点标以外任何地方 = 立即淡出关掉（主人 2026-12-28，
        // 不等 4s 自动收回）；该拍消费掉，不触发底下窗体/中缝动作。点标本体 click 不受影响。
        // （setOnTouchListener 在 ViewGroup 上拦不住子 View 命中，改 RootFrame.dispatchTouchEvent 拦）
        ((RootFrame) root).badge = closeBadge;
        ((RootFrame) root).onOutsideTap = this::hideBadge;

        setContentView(root);

        float peak = peakRefreshRate();
        if (peak > 0) {
            android.view.Window w = getWindow();
            WindowManager.LayoutParams a = w.getAttributes();
            a.preferredRefreshRate = peak;
            w.setAttributes(a);
        }

        android.content.Intent intent = getIntent();
        if (intent != null) {
            String pkgA = intent.getStringExtra(EXTRA_PKG_A);
            String pkgB = intent.getStringExtra(EXTRA_PKG_B);
            if (pkgA != null && !pkgA.isEmpty()) paneL.lastComponent = resolveComponent(pkgA);
            if (pkgB != null && !pkgB.isEmpty()) paneR.lastComponent = resolveComponent(pkgB);
        }

        // Shizuku 服务在跑但本包授权缺失时主动弹授权请求（master 2026-12-28 手机掉授权实测）
        if (!ShizukuShell.available()) {
            try {
                Class<?> shizuku = Class.forName("rikka.shizuku.Shizuku");
                shizuku.getMethod("requestPermission", int.class).invoke(null, 0x5616);
            } catch (Throwable ignored) {}
        }

        // 逃主屏哨兵：开场即扫（兼收上一会话遗留的逃屏任务），之后 1.2s 一轮
        uiHandler.postDelayed(escScanStep, 1500);

        Log.i(TAG, "onCreate: setContentView done, rebased=false");
        rebased = false;
        content.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> rebaseOnce());

        new Thread(() -> {
            try {
                String line;
                while ((line = injQueue.take()) != null) {
                    synchronized (injLock) {
                        if (injector != null) injector.write(line);
                    }
                }
            } catch (Throwable ignored) {}
        }, "wb-inj-writer").start();

        uiHandler.postDelayed(() -> toast("点中缝条切分屏/焦点，点露边条回分屏"), 1500);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        boolean h = newConfig.orientation != android.content.res.Configuration.ORIENTATION_PORTRAIT;
        if (h == horizontal) return;
        horizontal = h;
        // configChanges 不重建 activity：窗口挖孔/系统栏属性必须这里补刷，
        // 否则旧朝向属性黏住（v47 实机回归：竖开横翻后挖孔区被 cutout inset 推开不盖画面）
        applyWindowInsetsAttrs();
        // 旋转 = v33 proven 重建链：画布跟新朝向（裁切窗模型下画布必须跟场景朝向），掩罩过渡
        maskPane(paneL);
        maskPane(paneR);
        root.post(this::rotateRebase);
    }

    /** 两朝向 decorFits 关（全屏模式窗口盖满，含状态栏区/挖孔区）+ cutout ALWAYS；
     *  让位交给 insets listener 的 systemBars padding（状态栏隐藏时 inset=0 即全屏，
     *  手势瞬时滑出状态栏时照旧让位）。v46 实锤：只设 ALWAYS 不够，ColorOS fitsSystemWindows 会推开窗口。 */
    private void applyWindowInsetsAttrs() {
        android.view.WindowManager.LayoutParams wa = getWindow().getAttributes();
        wa.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams
                .LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        getWindow().setAttributes(wa);
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        root.requestApplyInsets();
    }

    private void rotateRebase() {
        int sw = content.getWidth();
        int sh = content.getHeight();
        if (sw <= 0 || sh <= 0) return;
        paneL.tv.setLayoutParams(new FrameLayout.LayoutParams(sw, sh));
        paneR.tv.setLayoutParams(new FrameLayout.LayoutParams(sw, sh));
        // st 尺寸变化 → scheduleRecreate → 重建 + relaunch + 豁免 + 显形（v33 链）
        applyPose(true, false);
    }

    private boolean rebased;

    /** 开场：画布 = 场景全尺寸定死；裁切窗按 SPLIT 摆好。 */
    private void rebaseOnce() {
        if (rebased) return;
        int sw = content.getWidth();
        int sh = content.getHeight();
        if (sw <= 0 || sh <= 0) return;
        rebased = true;
        paneL.tv.setLayoutParams(new FrameLayout.LayoutParams(sw, sh));
        paneR.tv.setLayoutParams(new FrameLayout.LayoutParams(sw, sh));
        applyPose(false, false);
    }

    // ---------------- 姿态几何 ----------------

    /** 姿态 → 两 pane 裁切窗（场景坐标）+ 露边归属。 */
    private void poseRects(Pose p, int sw, int sh, int[] lr, int[] rr) {
        // horizontal=true 横屏 → 左右分；false 竖屏 → 上下分
        int halfA = ((horizontal ? sw : sh) - seamPx) / 2;
        if (p == Pose.SPLIT) {
            if (horizontal) {
                lr[0] = 0; lr[1] = 0; lr[2] = halfA; lr[3] = sh;
                rr[0] = halfA + seamPx; rr[1] = 0; rr[2] = sw - halfA - seamPx; rr[3] = sh;
            } else {
                lr[0] = 0; lr[1] = 0; lr[2] = sw; lr[3] = halfA;
                rr[0] = 0; rr[1] = halfA + seamPx; rr[2] = sw; rr[3] = sh - halfA - seamPx;
            }
            return;
        }
        // 露边一律置顶（内容顶 = 状态栏偏移下，避开底部手势导航区吞点击），中缝紧随其下
        int[] peek = p == Pose.FOCUS_L ? rr : lr;
        int[] zoom = p == Pose.FOCUS_L ? lr : rr;
        peek[0] = 0; peek[1] = 0; peek[2] = sw; peek[3] = peekPx;
        zoom[0] = 0; zoom[1] = peekPx + seamPx; zoom[2] = sw; zoom[3] = sh - peekPx - seamPx;
    }

    /** 裁切窗 → 画布内区域 + 平移：分屏/焦点 = 场景同位区域；露边 = 画布靠缝一侧边缘 1:1 条。 */
    private void cropFor(Pane pane, int[] scene, boolean peek, Crop out) {
        int rx = scene[0];
        int ry = scene[1];
        int rw = scene[2];
        int rh = scene[3];
        if (peek) {
            // 露边置顶 → 显示画布顶边条
            rx = 0;
            ry = 0;
        }
        if (pose == Pose.SPLIT || pose == Pose.FOCUS_L || pose == Pose.FOCUS_R) {
            // SPLIT/FOCUS 任务窗顶锚 (0,0)：buffer 内容都在顶边区域，摆放靠 translation。
            // v90：FOCUS 姿态任务窗高度让位露边条+中缝（见 paneBoundsRect），buffer 顶区域
            // 整块摆到中缝下方；修「焦点应用顶部 210px 被露边条/中缝盖住」的裁切观感。
            rx = 0;
            ry = 0;
        }
        rx = Math.max(0, Math.min(rx, Math.max(0, pane.canvasW - rw)));
        ry = Math.max(0, Math.min(ry, Math.max(0, pane.canvasH - rh)));
        out.tx = scene[0] - rx;
        out.ty = scene[1] - ry;
        out.rx = rx;
        out.ry = ry;
        out.rw = rw;
        out.rh = rh;
    }

    private void setPose(Pose p) {
        if (p == pose) return;
        pose = p;
        Log.i(TAG, "pose -> " + p);
        applyPose(true, true);
    }

    /** 摆姿态：目标裁切窗/中缝/露边触摸区；animate 则弹簧插值；syncBounds 同步任务窗 bounds。 */
    private void applyPose(boolean animate, boolean syncBounds) {
        if (pose == Pose.FOCUS_L) focusedPane = paneL;
        else if (pose == Pose.FOCUS_R) focusedPane = paneR;
        int sw = content.getWidth();
        int sh = content.getHeight();
        if (sw <= 0 || sh <= 0 || !rebased) return;
        int[] lr = new int[4];
        int[] rr = new int[4];
        poseRects(pose, sw, sh, lr, rr);
        // per-pose 任务窗 bounds（主人 2026-12-28 拍板）：SPLIT=半幅、FOCUS=全幅。
        // 运行中改 bounds 重绘不可靠（WM 放位但应用不一定跟，帧检测被空帧骗过）→
        // 切姿态时重拉「变成可见」的 pane（白底图标遮罩盖过程）；露边 pane 保持旧 bounds。
        if (syncBounds) {
            boolean jumped = false;
            if (pose == Pose.SPLIT) {
                jumped = syncBoundsFor(paneL) | syncBoundsFor(paneR);
            } else {
                jumped = syncBoundsFor(pose == Pose.FOCUS_L ? paneL : paneR);
            }
            if (jumped) animate = false;
        }
        Crop lT = new Crop();
        Crop rT = new Crop();
        cropFor(paneL, lr, pose != Pose.SPLIT && pose == Pose.FOCUS_R, lT);
        cropFor(paneR, rr, pose != Pose.SPLIT && pose == Pose.FOCUS_L, rT);
        // 露边 pane 的触摸区 = 露边条；中缝条摆在两窗之间
        int[] peekRect = pose == Pose.FOCUS_L ? rr : pose == Pose.FOCUS_R ? lr : null;
        int[] seamRect = pose == Pose.SPLIT
                ? (horizontal ? new int[]{lr[2], 0, seamPx, sh} : new int[]{0, lr[3], sw, seamPx})
                : new int[]{0, peekPx, sw, seamPx};
        Log.i(TAG, "applyPose " + pose + " horiz=" + horizontal
                + " seam=" + seamRect[0] + "," + seamRect[1] + "," + seamRect[2] + "," + seamRect[3]
                + " L=" + lr[0] + "," + lr[1] + "," + lr[2] + "," + lr[3]
                + " R=" + rr[0] + "," + rr[1] + "," + rr[2] + "," + rr[3]);
        if (peekRect != null) {
            FrameLayout.LayoutParams plp = (FrameLayout.LayoutParams) peekTouch.getLayoutParams();
            plp.width = peekRect[2];
            plp.height = peekRect[3];
            peekTouch.setLayoutParams(plp);
            peekTouch.setVisibility(View.VISIBLE);
        } else {
            peekTouch.setVisibility(View.INVISIBLE);
        }
        FrameLayout.LayoutParams slp = (FrameLayout.LayoutParams) seam.getLayoutParams();
        slp.width = seamRect[2];
        slp.height = seamRect[3];
        seam.setLayoutParams(slp);
        seam.setTranslationX(seamRect[0]);
        seam.setTranslationY(seamRect[1]);
        // 退出红标锚定中缝中心（浮层不裁切，跟姿态/朝向走）
        closeBadge.setTranslationX(seamRect[0] + seamRect[2] / 2f - dp(24));
        closeBadge.setTranslationY(seamRect[1] + seamRect[3] / 2f - dp(24));

        if (!animate) {
            copyCrop(paneL.cur, lT);
            paneL.applyCrop(paneL.cur);
            copyCrop(paneR.cur, rT);
            paneR.applyCrop(paneR.cur);
            animating = false;
            uiHandler.removeCallbacks(animStep);
            return;
        }
        // 动画起点 = 当前值
        animFrom[0] = paneL.cur.tx; animFrom[1] = paneL.cur.ty; animFrom[2] = paneL.cur.rw; animFrom[3] = paneL.cur.rh;
        animFrom[4] = paneL.cur.rx; animFrom[5] = paneL.cur.ry;
        animFrom[6] = paneR.cur.tx; animFrom[7] = paneR.cur.ty;
        animTo[0] = lT.tx; animTo[1] = lT.ty; animTo[2] = lT.rw; animTo[3] = lT.rh;
        animTo[4] = lT.rx; animTo[5] = lT.ry;
        animTo[6] = rT.tx; animTo[7] = rT.ty;
        // rw/rh/rx/ry 的插值单独存
        animTo[8] = lT.rw; animTo[9] = lT.rh; animTo[10] = lT.rx; animTo[11] = lT.ry;
        animTo[12] = rT.rw; animTo[13] = rT.rh;
        animTo[14] = rT.rx; animTo[15] = rT.ry;
        animFrom[8] = paneL.cur.rw; animFrom[9] = paneL.cur.rh; animFrom[10] = paneL.cur.rx; animFrom[11] = paneL.cur.ry;
        animFrom[12] = paneR.cur.rw; animFrom[13] = paneR.cur.rh; animFrom[14] = paneR.cur.rx; animFrom[15] = paneR.cur.ry;
        animStart = SystemClock.uptimeMillis();
        animating = true;
        uiHandler.removeCallbacks(animStep);
        uiHandler.post(animStep);
    }

    /** 该 pane 在当前姿态下的任务窗 bounds：SPLIT=半幅但顶锚 (0,0,w,h)，
     *  FOCUS=全宽顶锚 (0,0,w,h-露边条-中缝)（v90：高度让位，应用整页落在中缝下方）。
     *  顶锚原因（v65 实机 dumpsys 实锤）：ColorOS 私有显示上带偏移的 freeform 窗口
     *  surface 退化 [0,0][0,0] 不合成（便签放下半黑屏）；(0,0) 起窗稳定。
     *  下半/右半的摆放改由裁切窗 translation 实现（buffer 取顶边区域）。 */
    private int[] paneBoundsRect(Pane p) {
        int sw = content.getWidth();
        int sh = content.getHeight();
        if (sw <= 0 || sh <= 0) return new int[]{0, 0, p.canvasW, p.canvasH};
        int[] lr = new int[4];
        int[] rr = new int[4];
        poseRects(pose, sw, sh, lr, rr);
        if (pose == Pose.SPLIT) {
            int[] sc = p == paneL ? lr : rr;
            return new int[]{0, 0, sc[2], sc[3]};
        }
        return new int[]{0, 0, sw, sh - peekPx - seamPx};
    }

    /** 任务窗 bounds 跟姿态：变了就重拉本 pane（白底图标遮罩盖过程）。返回本次是否变化。
     *  任务没被哨兵见过（开场链未落地）不管——relaunch 链会按姿态自送 bounds。 */
    private boolean syncBoundsFor(Pane p) {
        int idx = p == paneL ? 0 : 1;
        if (!ownSeen[idx]) return false;
        int[] tgt = paneBoundsRect(p);
        if (p.bounds != null && p.bounds[0] == tgt[0] && p.bounds[1] == tgt[1]
                && p.bounds[2] == tgt[2] && p.bounds[3] == tgt[3]) return false;
        p.bounds = tgt;
        Log.i(TAG, "[bounds] pane " + p.name + " -> " + tgt[0] + "," + tgt[1] + "," + tgt[2] + "," + tgt[3]
                + " relaunch");
        p.relaunchOnNewDisplay();
        return true;
    }

    private void copyCrop(Crop d, Crop s) {
        d.tx = s.tx; d.ty = s.ty; d.rw = s.rw; d.rh = s.rh; d.rx = s.rx; d.ry = s.ry;
    }

    private void stepPoseAnim() {
        if (!animating) return;
        float t = Math.min(1f, (SystemClock.uptimeMillis() - animStart) / (float) POSE_ANIM_MS);
        float e = 1f - (1f - t) * (1f - t) * (1f - t);
        paneL.cur.tx = lerp(animFrom[0], animTo[0], e);
        paneL.cur.ty = lerp(animFrom[1], animTo[1], e);
        paneL.cur.rw = lerp(animFrom[8], animTo[8], e);
        paneL.cur.rh = lerp(animFrom[9], animTo[9], e);
        paneL.cur.rx = lerp(animFrom[10], animTo[10], e);
        paneL.cur.ry = lerp(animFrom[11], animTo[11], e);
        paneL.applyCrop(paneL.cur);
        paneR.cur.tx = lerp(animFrom[6], animTo[6], e);
        paneR.cur.ty = lerp(animFrom[7], animTo[7], e);
        paneR.cur.rw = lerp(animFrom[12], animTo[12], e);
        paneR.cur.rh = lerp(animFrom[13], animTo[13], e);
        paneR.cur.rx = lerp(animFrom[14], animTo[14], e);
        paneR.cur.ry = lerp(animFrom[15], animTo[15], e);
        paneR.applyCrop(paneR.cur);
        if (t >= 1f) {
            animating = false;
            return;
        }
        uiHandler.postDelayed(animStep, 16);
    }

    private float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    // ---------------- 中缝条（点按换姿态；点灰点呼出退出红标——主人 2026-12-28） ----------------

    /** 中缝条：点灰点 = 呼出/收回顶部退出红标（回调给 activity）；点条上其他区域 = 姿态循环。 */
    private final class SeamView extends View {
        Runnable onDotTap;
        final float dotR;
        final android.graphics.Paint pill = new android.graphics.Paint();

        SeamView(android.content.Context c) {
            super(c);
            dotR = dp(16);
            pill.setAntiAlias(true);
        }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            canvas.drawColor(0xFF17181A);
            float cx = w / 2f;
            float cy = h / 2f;
            float thick = dp(4);
            float pillLen;
            android.graphics.RectF r;
            if (w >= h) {
                // 竖带：纵向 pill 居中
                pillLen = h * 0.4f;
                r = new android.graphics.RectF(cx - thick / 2, cy - pillLen / 2,
                        cx + thick / 2, cy + pillLen / 2);
            } else {
                // 横带：横向 pill 居中
                pillLen = w * 0.4f;
                r = new android.graphics.RectF(cx - pillLen / 2, cy - thick / 2,
                        cx + pillLen / 2, cy + thick / 2);
            }
            pill.setColor(0xFF8A8D91);
            pill.setStyle(android.graphics.Paint.Style.FILL);
            canvas.drawRoundRect(r, thick / 2, thick / 2, pill);
        }

        @Override public boolean onTouchEvent(MotionEvent ev) {
            if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                float cx = getWidth() / 2f;
                float cy = getHeight() / 2f;
                float dx = ev.getX() - cx;
                float dy = ev.getY() - cy;
                if (dx * dx + dy * dy <= dotR * dotR) {
                    if (onDotTap != null) onDotTap.run();
                    return true;
                }
            }
            return super.onTouchEvent(ev);
        }
    }

    private View buildSeam() {
        SeamView v = new SeamView(this);
        v.onDotTap = () -> {
            if (closeBadge.getVisibility() == View.VISIBLE) hideBadge();
            else showBadge();
        };
        v.setOnClickListener(view -> {
            if (pose == Pose.SPLIT) setPose(Pose.FOCUS_L);
            else if (pose == Pose.FOCUS_L) setPose(Pose.FOCUS_R);
            else setPose(Pose.SPLIT);
        });
        return v;
    }

    // ---------------- 退出红标（浮层锚定中缝 + 淡入淡出 + 模态 dismiss，主人 2026-12-28） ----------------

    /** 根容器：红标呼出期间拦截标外 DOWN（模态 dismiss），dispatchTouchEvent 比
     *  setOnTouchListener 可靠（后者在 ViewGroup 上拦不住子 View 命中）。 */
    private static class RootFrame extends FrameLayout {
        View badge;
        Runnable onOutsideTap;

        RootFrame(android.content.Context c) {
            super(c);
        }

        @Override public boolean dispatchTouchEvent(MotionEvent ev) {
            if (badge != null && badge.getVisibility() == View.VISIBLE
                    && ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                float bx = badge.getX();
                float by = badge.getY();
                float bw = badge.getWidth();
                float bh = badge.getHeight();
                float x = ev.getX();
                float y = ev.getY();
                if (x < bx || x > bx + bw || y < by || y > by + bh) {
                    if (onOutsideTap != null) onOutsideTap.run();
                    return true;
                }
            }
            return super.dispatchTouchEvent(ev);
        }
    }

    private View closeBadge;
    private final Runnable badgeHide = this::hideBadge;
    private final android.graphics.Paint badgePaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

    private void showBadge() {
        uiHandler.removeCallbacks(badgeHide);
        closeBadge.animate().cancel();
        closeBadge.setVisibility(View.VISIBLE);
        closeBadge.setAlpha(0f);
        closeBadge.animate().alpha(1f).setDuration(150).start();
        uiHandler.postDelayed(badgeHide, 4000); // 4s 自动收回，防 armed 态卡住
    }

    private void hideBadge() {
        uiHandler.removeCallbacks(badgeHide);
        closeBadge.animate().cancel();
        closeBadge.animate().alpha(0f).setDuration(150)
                .withEndAction(() -> closeBadge.setVisibility(View.GONE)).start();
    }

    /** 优雅退出（红标）：先杀两 pane 任务 + sweep 清 recents 孤儿卡，再 finish。 */
    private void exitWorkbench() {
        Log.i(TAG, "[exit] graceful exit workbench");
        // v91：点红标即满幅白遮罩先上（root 白底盖中缝条/露边条 + 两 pane 白遮罩带图标），
        // 盖住 killdisp/sweep/800ms finish 等待链——此前这段露 root 暗底 = 退出前闪黑。
        root.setBackgroundColor(0xFFFFFFFF);
        seam.setVisibility(View.GONE);
        maskPane(paneL);
        maskPane(paneR);
        for (Pane p : new Pane[]{paneL, paneR}) {
            String pkg = pkgOf(p);
            if (!pkg.isEmpty() && p.displayId >= 0 && injectorReady) {
                injQueue.offer("killdisp " + p.displayId + " " + pkg);
            }
        }
        offerSweep();
        hideBadge();
        uiHandler.postDelayed(this::finish, 800);
    }

    private void offerSweep() {
        String pa = pkgOf(paneL);
        String pb = pkgOf(paneR);
        if (!pa.isEmpty() || !pb.isEmpty()) injQueue.offer("sweep " + pa + " " + pb);
    }

    // ---------------- 遮罩 ----------------

    private void maskPane(Pane p) {
        if (p == null) return;
        if (p.paneUnmask != null) uiHandler.removeCallbacks(p.paneUnmask);
        p.tv.setAlpha(0f);
        p.showMask();
    }

    private void unmaskPane(Pane p) {
        if (p == null) return;
        if (p.paneUnmask != null) uiHandler.removeCallbacks(p.paneUnmask);
        p.tv.setAlpha(1f);
        p.hideMask();
        Log.i(TAG, "[" + p.name + "] unmask");
    }

    // ---------------- 触摸 ----------------

    /** 主人 2026-12-28：返回键给焦点应用，不退出工作台。手势返回与实体返回都走
     *  KEYCODE_BACK 派发到本窗口 → 这里消费掉、注入焦点 pane 的 vd。
     *  注入器/焦点 pane 没就绪时兜底退出，避免返回键变死键。 */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) sendBackToFocused();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void sendBackToFocused() {
        Pane p = focusedPane;
        long now = SystemClock.uptimeMillis();
        if (p == null || p.displayId < 0 || !injectorReady) {
            Log.i(TAG, "[back] focused pane not ready, exiting workbench");
            finish();
            return;
        }
        Log.i(TAG, "[back] -> " + p.name + " display " + p.displayId);
        injQueue.offer("key " + p.displayId + " " + now + " " + now);
    }

    private void handleTouch(Pane pane, MotionEvent ev) {
        float x = ev.getX();
        float y = ev.getY();
        long now = SystemClock.uptimeMillis();
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            pane.gestureDownTime = now;
            focusedPane = pane;
            // 路由证据：命中过滤生效后，窗内点按只应落到该 pane
            Log.i(TAG, "[touch] " + pane.name + " down @ " + (int) x + "," + (int) y);
        }

        if (injectorReady && pane.displayId >= 0) {
            injQueue.offer("inj " + action + " " + (int) x + " " + (int) y
                    + " " + pane.gestureDownTime + " " + now + " " + pane.displayId);
            return;
        }
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                pane.cmdDownTime = now;
                pane.cmdDownPt[0] = x;
                pane.cmdDownPt[1] = y;
                ensureInjectorAsync();
                return;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (pane.displayId < 0) return;
                long dt = now - pane.cmdDownTime;
                float dx = x - pane.cmdDownPt[0];
                float dy = y - pane.cmdDownPt[1];
                String cmd;
                if (Math.hypot(dx, dy) < 24f && dt < 350L) {
                    cmd = "input -d " + pane.displayId + " tap " + (int) x + " " + (int) y;
                } else {
                    cmd = "input -d " + pane.displayId + " swipe " + (int) pane.cmdDownPt[0]
                            + " " + (int) pane.cmdDownPt[1] + " " + (int) x + " " + (int) y
                            + " " + Math.min(dt, 400);
                }
                forwardCmd(cmd);
                return;
            default:
                return;
        }
    }

    // ---------------- 注入器生命周期 ----------------

    private void ensureInjectorAsync() {
        new Thread(this::ensureInjector, "wb-inj-ensure").start();
    }

    private int injAttempt;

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
                offerSweep(); // 开场清 recents 孤儿卡（stale 任务，活任务集合排除在外）
                injAttempt = 0;
            } catch (Throwable t) {
                Log.e(TAG, "ensureInjector failed", t);
            }
        }
    }

    // ---------------- 逃主屏哨兵（主人 2026-12-28 拍板方案 3：自动搬回） ----------------

    private final java.util.HashMap<Integer, Long> escMoveAt = new java.util.HashMap<>();
    /** 自家任务白名单：pkg → pane vd 上实际任务 id（ownscan 维护）。
     *  逃屏搬回只认白名单 id，防止把主人从桌面/recents 打开的同包名实例搬进 pane。 */
    private final java.util.HashMap<String, Integer> escKnown = new java.util.HashMap<>();
    /** ownscan 轮次比对：上轮 pane 上有自家任务、本轮没有 = 应用自己把任务 finish 了
     *  （主人 2026-12-28：连按返回把便签退出去、窗变黑）。兜底拦截：立刻重拉应用，
     *  用户视角=最后一次返回"回主页"，窗不黑、工作台不退出。 */
    private final boolean[] ownThis = new boolean[2];
    private final boolean[] ownPrev = new boolean[2];
    private final boolean[] ownSeen = new boolean[2];
    /** 开场 relaunch 只跑一次：am start 瞬态失败（Shizuku 抖动/BAL 拒）会让窗黑整个实例生命周期
     *  （主人 2026-12-35 实机）。哨兵兜底：pane 有组件但任务连续 6 轮空（~7s，避开开场链本身）
     *  → 重试 relaunch；5s 冷却防风暴。 */
    private final int[] emptyRounds = new int[2];
    private final long[] retryAt = new long[2];

    private void roundOwnScan() {
        for (int i = 0; i < 2; i++) {
            Pane p = i == 0 ? paneL : paneR;
            if (ownThis[i]) {
                emptyRounds[i] = 0;
            } else if (!ownSeen[i] && p.lastComponent != null && p.displayId >= 0
                    && injectorReady) {
                // 只兜"从没见过任务"（开场 relaunch 瞬态失败的黑窗）；见过再丢归占位块管
                emptyRounds[i]++;
                long now = SystemClock.uptimeMillis();
                if (emptyRounds[i] >= 6 && now - retryAt[i] >= 5000) {
                    retryAt[i] = now;
                    emptyRounds[i] = 0;
                    Log.i(TAG, "[esc] pane " + p.name + " no task after open, retry relaunch");
                    p.relaunchOnNewDisplay();
                }
            } else {
                emptyRounds[i] = 0;
            }
            // 见过任务之后、连续两轮（prev 与 this 皆空）才判丢：单轮空响应
            // （binder 抖动/任务瞬时 hidden）会误弹占位块
            boolean lost = ownSeen[i] && !ownPrev[i] && !ownThis[i];
            if (lost) {
                showPlaceholder(p);
            } else if (ownSeen[i] && ownThis[i]) {
                hidePlaceholder(p);
            } else {
                ownSeen[i] = ownSeen[i] || ownThis[i];
            }
            ownPrev[i] = ownThis[i];
            ownThis[i] = false;
        }
    }

    /** 任务丢 → 裁切窗位置盖占位块（零重拉闪动）；任务回来 → 收起。 */
    private void showPlaceholder(Pane p) {
        if (p.lastComponent == null || p.displayId < 0) return;
        if (p.ph.getVisibility() != View.VISIBLE) {
            p.ph.setText(p.simplePkg() + " 已退出 · 点按重开");
            p.ph.setVisibility(View.VISIBLE);
            p.applyCrop(p.cur);
            Log.i(TAG, "[esc] pane " + p.name + " task lost, show placeholder");
        }
    }

    private void hidePlaceholder(Pane p) {
        if (p.ph.getVisibility() == View.VISIBLE) p.ph.setVisibility(View.GONE);
    }

    private final Runnable escScanStep = new Runnable() {
        @Override public void run() {
            if (isFinishing() || isDestroyed()) return;
            if (injectorReady) {
                String pa = pkgOf(paneL);
                String pb = pkgOf(paneR);
                if (!pa.isEmpty() || !pb.isEmpty()) {
                    injQueue.offer("escscan " + pa + " " + pb);
                    injQueue.offer("ownscan " + pa + " " + pb + " "
                            + paneL.displayId + " " + paneR.displayId);
                }
            }
            uiHandler.postDelayed(this, 1200);
        }
    };

    private static String pkgOf(Pane p) {
        String c = p == null ? null : p.lastComponent;
        if (c == null) return "";
        int i = c.indexOf('/');
        return i > 0 ? c.substring(0, i) : "";
    }

    /** ColorOS（FlexibleTaskController）在 pane 内应用启动新 Activity 时把整个任务搬去
     *  display 0 并夺前台：哨兵扫描命中 → am display move-stack 搬回对应 pane 的 vd
     *  （2026-12-28 手机实锤该命令可用）。每任务 3s 冷却防搬不动死循环。 */
    private void rescueEscapedTask(int tid, String pkg) {
        Integer known = escKnown.get(pkg);
        if (known == null || known.intValue() != tid) {
            Log.i(TAG, "[esc] skip task " + tid + " (" + pkg + "): not our pane task (known="
                    + known + ")");
            return;
        }
        long now = SystemClock.uptimeMillis();
        Long last = escMoveAt.get(tid);
        if (last != null && now - last < 3000) return;
        escMoveAt.put(tid, now);
        int disp = -1;
        if (pkg.equals(pkgOf(paneL))) disp = paneL.displayId;
        else if (pkg.equals(pkgOf(paneR))) disp = paneR.displayId;
        if (disp < 0) return;
        Log.i(TAG, "[esc] task " + tid + " (" + pkg + ") escaped to display 0, moving back to " + disp);
        final int d = disp;
        new Thread(() -> {
            try {
                ShizukuShell.exec("am display move-stack " + tid + " " + d, 3000);
            } catch (Throwable t) {
                Log.e(TAG, "[esc] move-stack failed", t);
            }
        }, "wb-esc-move").start();
    }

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
                        Log.i(TAG, "inj ack: " + s);
                        String[] parts = s.split(" ");
                        if (parts.length >= 3 && parts[0].equals("ESC") && !parts[1].equals("SCAN")) {
                            final int tid;
                            try {
                                tid = Integer.parseInt(parts[1]);
                            } catch (NumberFormatException e) {
                                continue;
                            }
                            final String pkg = parts[2];
                            uiHandler.post(() -> rescueEscapedTask(tid, pkg));
                        }
                        if (parts.length >= 4 && parts[0].equals("OWN") && !parts[1].equals("SCAN")) {
                            final int disp = Integer.parseInt(parts[1]);
                            final int tid = Integer.parseInt(parts[2]);
                            final String pkg = parts[3];
                            uiHandler.post(() -> {
                                escKnown.put(pkg, tid);
                                int idx = disp == paneL.displayId ? 0
                                        : disp == paneR.displayId ? 1 : -1;
                                if (idx >= 0) ownThis[idx] = true;
                            });
                        }
                        if (parts.length >= 2 && parts[0].equals("OWN")
                                && parts[1].equals("SCAN")) {
                            uiHandler.post(this::roundOwnScan);
                        }
                        // WCT ack 只留日志：去遮罩改由重排就绪观察器驱动（帧空闲/兜底超时）
                    }
                }
            } catch (Throwable ignored) {}
        }, "wb-inj-reader").start();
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
        }, "wb-forward").start();
    }

    private String resolveComponent(String pkg) {
        try {
            android.content.Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null && i.getComponent() != null) {
                return pkg + "/" + i.getComponent().getClassName();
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

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onDestroy() {
        if (paneL != null) paneL.releaseDisplay();
        if (paneR != null) paneR.releaseDisplay();
        final String ca = paneL != null ? paneL.lastComponent : null;
        final String cb = paneR != null ? paneR.lastComponent : null;
        new Thread(() -> {
            try {
                if (ca != null) injQueue.offer("killtask " + ca);
                if (cb != null) injQueue.offer("killtask " + cb);
                Thread.sleep(800);
            } catch (Throwable ignored) {}
            synchronized (injLock) {
                try { if (injector != null) injector.close(); } catch (Throwable ignored) {}
                injector = null;
                injectorReady = false;
            }
        }, "wb-destroy-clean").start();
        synchronized (shellLock) {
            try { if (shell != null) shell.close(); } catch (Throwable ignored) {}
            shell = null;
        }
        super.onDestroy();
    }
}
