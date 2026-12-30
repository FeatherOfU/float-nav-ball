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
 * 交互（v96 手势表，主人 2026-12-29 定死）：点格子 = 触摸注入；点露边槽（聚焦态）= 切聚焦；
 * 点握把 = 弹菜单（切姿态 / 互换 / 退出工作台）；细缝吞点按无反应。
 * 画布/视口解耦 + 裁切窗纪律 = PaperFly 全景屏单测锁死的那条（ZERO VirtualDisplay resize）。
 */
public class VDisplaySpikeActivity extends AppCompatActivity {

    private static final String TAG = "VDisplaySpike";
    private static final String INJ_DEX_PATH = "/data/local/tmp/fnb_inj.dex";
    private static final long POSE_ANIM_MS = 280L;

    public static final String EXTRA_PKG_A = "fnb_pkg_a";
    public static final String EXTRA_PKG_B = "fnb_pkg_b";
    /** v93 多格：槽位包名数组（顺序 = 槽位顺序）；旧 A/B 留兜底。 */
    public static final String EXTRA_PKGS = "fnb_pkgs";

    /** 裁切窗状态：视图平移 (tx,ty) + 画布内区域 (rx,ry,rw,rh)。 */
    private static final class Crop {
        float tx, ty, rw, rh, rx, ry;
        /** v122 放大系数（1 = 不缩放；围绕 (rx,ry) pivot 缩放）。 */
        float s = 1f;
        /** v122 遮罩/占位块尺寸 = 格矩形（与 clip 的窗框矩形解耦；缩放时两者不同）。 */
        float mw, mh;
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
        /** v93 兼容哨兵：SurfaceTexture buffer 尺寸（sizeChanged 回调记，SurfaceTexture 无尺寸 getter）。 */
        int bufW;
        int bufH;
        int canvasW = -1;
        int canvasH = -1;
        String lastComponent;
        long gestureDownTime;
        long cmdDownTime;
        final float[] cmdDownPt = new float[2];
        Runnable paneUnmask;
        final Crop cur = new Crop();
        final Crop tgt = new Crop();
        final float[] animFrom = new float[9];
        /** v93 兼容哨兵：letterbox/无帧降级标记（占位出提示，点按 = 重试）。 */
        boolean degraded;
        /** v107：逃逸救回白遮罩在途（盖窗计数配对 + 占位抑制；v104 引入）。 */
        boolean escMasked;
        /** v126：聚焦态露边格白遮罩在途（姿态遮罩语言；reflow 链不碰、切姿态/切焦点重算）。 */
        boolean poseMasked;
        /** 任务丢失占位块（主人 2026-12-28 拍板：零重拉闪动，点按重开）。 */
        final android.widget.TextView ph;
        /** 白底图标遮罩（主人 2026-12-28：重排/开场遮罩 = 白底 + 应用图标，就绪后去掉）。 */
        final android.widget.FrameLayout mask;
        final android.widget.ImageView maskIcon;
        /** 当前已施加到任务窗的 bounds（display 坐标），null = 未发过。 */
        int[] bounds;
        /** v133：最近一次 SurfaceTexture（互换重建 VD 用；VD 密度会话内恒定红线只对切姿态成立，
         *  互换不等尺寸对 = 跨密度类且本就接受 relaunch 丢状态，VD 搭车重建。 */
        android.graphics.SurfaceTexture stLast;
        /** v121-v123 救回幸存窗框 [x,y,w,h]（buffer 坐标），null = 不处理；cropFor 据此居中+
         *  宽 fit 放大；relaunch/旋转清空。 */
        int[] rescueRect;
        /** 当前 VirtualDisplay 的 density（v100 密度虚拟化；会话内恒定，见 desiredDpiFor）。 */
        int vdDpi;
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
                    stLast = st; // v133：存 st 供互换重建 VD 用
                    createDisplay(st, w, h);
                }
                @Override public void onSurfaceTextureSizeChanged(android.graphics.SurfaceTexture st, int w, int h) {
                    stLast = st; // v133
                    bufW = w;
                    bufH = h;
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
                // v96 手势表（主人 2026-12-29 定死）：分屏态点格子 = 正常触摸注入（跟 2 分屏一样），
                // 不切聚焦；切姿态只走握把菜单；聚焦态点顶部露边槽 = 切聚焦应用、
                // 点满幅区 = 正常触摸注入。细缝吞点按无反应。
                if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    int idx = panes.indexOf(Pane.this);
                    if (focusedPose && idx != focusIdx) {
                        setFocusedPose(true, idx);
                        return true;
                    }
                }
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
            // v93：长按占位 = 换本槽应用（picker 单选）；空槽点按走 tapPlaceholder 进 picker。
            ph.setOnLongClickListener(v -> { pickForSlot(Pane.this); return true; });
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
            if (lastComponent == null) {
                pickForSlot(this);
                return;
            }
            Log.i(TAG, "[" + name + "] placeholder tap -> relaunch");
            degraded = false;
            relaunchOnNewDisplay();
        }

        void createDisplay(android.graphics.SurfaceTexture st, int w, int h) {
            if (w <= 0 || h <= 0) return;
            releaseDisplay();
            try {
                DisplayMetrics dm = getResources().getDisplayMetrics();
                int dpi = desiredDpiFor(this, dm.densityDpi, w, h); // v100 窄格密度虚拟化（主人 2026-12-29 拍板 A 案，380dp 起步）
                vdDpi = dpi;
                android.hardware.display.DisplayManager dmm =
                        (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
                // v112 赌败留痕（主人 2026-12-29 终判接受逃逸救回现状）：VD 加 FLAG_PRIVATE|
                // FLAG_TRUSTED 创建即抛 SecurityException（TRUSTED 要 CAPTURE_SECURE_VIDEO_OUTPUT/
                // MediaProjection）；PRIVATE 单flag 过不了拒绝链门1（不可信分支先拒 bili）；
                // 防逃逸在本 ROM 无解，勿再尝试 flag 组合。
                android.hardware.display.VirtualDisplayConfig cfg =
                        new android.hardware.display.VirtualDisplayConfig.Builder("fnb-" + name, w, h, dpi)
                                .setSurface(new android.view.Surface(st))
                                .setRequestedRefreshRate(peakRefreshRate())
                                .build();
                vd = dmm.createVirtualDisplay(cfg, null, null);
                displayId = vd.getDisplay().getDisplayId();
                dispW = w;
                dispH = h;
                canvasW = w;
                canvasH = h;
                Log.i(TAG, "[" + name + "] display id=" + displayId + " " + w + "x" + h + " dpi=" + dpi);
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

        /** v133：按当前格子类密度重建 VD（互换不等尺寸对 = 跨密度类：3 应用竖屏上下格
         *  377 虚拟/560 系统两档，位置换密度不换 = UI 左右裁）。createDisplay 自带 relaunch+
         *  遮罩链；st/尺寸缺失兜底裸 relaunch。 */
        void recreateForCellClass() {
            if (stLast == null) {
                relaunchOnNewDisplay();
                return;
            }
            int w = dispW > 0 ? dispW : canvasW;
            int h = dispH > 0 ? dispH : canvasH;
            if (w <= 0 || h <= 0) {
                relaunchOnNewDisplay();
                return;
            }
            createDisplay(stLast, w, h);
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
            degraded = false;
            rescueRect = null; // v121-v123：重拉 = 任务出生新几何，裁切特判作废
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
                        applyPose(true, false); // v124：bounds 定形后裁切按新源窗形重拟合
                        // wctwait：等任务出现再施加 bounds（解暖启动竞态——窗口生来带 bounds，
                        // 不依赖应用对运行中改 bounds 的重绘）
                        String rect = br[0] + " " + br[1] + " " + (br[0] + br[2]) + " " + (br[1] + br[3]);
                        String mode = (dispW > dispH || !focusedPose) ? " 5" : " 1";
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

        /** 把当前裁切窗刷到视图：translation + scale + clip（视图坐标 = 画布坐标区域；
         *  v122 起可带放大系数，pivot = clip 左上角）。遮罩/占位块跟格矩形（mw/mh）。 */
        void applyCrop(Crop c) {
            tv.setTranslationX(c.tx);
            tv.setTranslationY(c.ty);
            tv.setScaleX(c.s);
            tv.setScaleY(c.s);
            tv.setPivotX(c.rx);
            tv.setPivotY(c.ry);
            Rect hit = new Rect((int) c.rx, (int) c.ry,
                    (int) (c.rx + c.rw), (int) (c.ry + c.rh));
            tv.setClipBounds(hit);
            tv.clipHit = hit;
            if (ph.getVisibility() == View.VISIBLE) {
                android.view.ViewGroup.LayoutParams plp = ph.getLayoutParams();
                plp.width = (int) c.mw;
                plp.height = (int) c.mh;
                ph.setLayoutParams(plp);
                ph.setTranslationX(c.tx + c.rx);
                ph.setTranslationY(c.ty + c.ry);
            }
            android.view.ViewGroup.LayoutParams ml = mask.getLayoutParams();
            ml.width = (int) c.mw;
            ml.height = (int) c.mh;
            mask.setLayoutParams(ml);
            mask.setTranslationX(c.tx + c.rx);
            mask.setTranslationY(c.ty + c.ry);
            updateMaskIconSize(); // v126：遮罩尺寸变（格子↔露边条）图标档跟换
        }

        /** 白底图标遮罩：重排/开场期间盖住本窗，就绪（帧空闲）或兜底超时去掉。
         *  v126：图标尺寸跟遮罩高度走（露边条 168px 高用 36dp 档，防 72dp 溢出裁脸）。
         *  v128：强制可见语义——先取消挂着的隐藏动画再上屏；旧 early-return（可见即返）
         *  与姿态遮罩 150ms 淡出竞态：淡出中 visibility 仍 VISIBLE → relaunch showMask
         *  early-return → 淡出赢 → 加载全程黑屏（切聚焦露边格复现）。显示永远赢。 */
        void showMask() {
            mask.animate().cancel();
            mask.setVisibility(View.VISIBLE);
            mask.setAlpha(1f);
            String pkg = pkgOf(this);
            if (!pkg.isEmpty() && maskIcon.getDrawable() == null) {
                try {
                    maskIcon.setImageDrawable(getPackageManager().getApplicationIcon(pkg));
                } catch (Throwable ignored) {}
            }
            updateMaskIconSize();
        }

        /** v126：遮罩图标尺寸 = f(遮罩高)：矮于 100px（露边条）用 36dp，否则 72dp。 */
        void updateMaskIconSize() {
            android.view.ViewGroup.LayoutParams mp = mask.getLayoutParams();
            int h = mp != null ? mp.height : 0;
            int sz = (h > 0 && h < dp(100)) ? dp(36) : dp(72);
            android.view.ViewGroup.LayoutParams il = maskIcon.getLayoutParams();
            if (il.width != sz || il.height != sz) {
                il.width = sz;
                il.height = sz;
                maskIcon.setLayoutParams(il);
            }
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
    /** v93 多格：槽位列表（1~4，v116 四格实装）；顺序 = 槽位顺序。 */
    private final java.util.List<Pane> panes = new java.util.ArrayList<>();
    private FrameLayout seamLayer;

    /** v93 手势语义：focusedPose = 聚焦态（focusIdx = 聚焦槽）；否则分屏态（GRID）。 */
    private boolean focusedPose;
    private int focusIdx;
    /** v106：分屏态返回键目标 = 最后触摸的 pane（主人 2026-12-29：分屏也该有焦点用来输入返回）；
     *  聚焦态仍走 focusIdx。 */
    private int lastTouchIdx;
    private boolean horizontal = true;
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
        seamPx = dp(2); // v96：12dp→4dp 空间让给应用（主人 2026-12-29）；v134：4dp→2dp 主人再细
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

        // v93 多格：槽位数 = 包名列表长度（intent/prefs），不足 2 补空格（默认显 2 空格），上限 4（v116 四格实装）。
        String[] pkgs = slotPkgsFromIntent();
        int slots = Math.max(2, Math.min(pkgs.length, 4));
        for (int i = 0; i < slots; i++) {
            Pane p = new Pane(String.valueOf(i + 1));
            if (i < pkgs.length) p.lastComponent = resolveComponent(pkgs[i]);
            panes.add(p);
            content.addView(p.tv, new FrameLayout.LayoutParams(1, 1));
            content.addView(p.mask, new FrameLayout.LayoutParams(1, 1));
            // 占位块 Z 序最上：中缝/露边触摸区之下它说了算（pane 死了没得点）
            content.addView(p.ph, new FrameLayout.LayoutParams(1, 1));
        }
        initSlotState(panes.size());
        // v94：空槽直接出占位块（点按 = 选应用填入）；此前空槽纯黑无 affordance。
        for (Pane p : panes) {
            if (p.lastComponent == null) {
                p.ph.setText("空槽 · 点按选应用");
                p.ph.setVisibility(View.VISIBLE);
            }
        }

        seamLayer = new FrameLayout(this);
        content.addView(seamLayer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        // v96 握把菜单（替代退出红标，主人 2026-12-29；v130 加互换项）：点握把在该处弹小菜单，三项——
        // ① 切姿态（文案跟当前姿态：分屏态「切换为焦点模式」/ 焦点态「切换分屏模式」）；② 位置互换（焦点态隐藏）；③ 存为预设（v139）；④ 退出工作台。
        // 点菜单外任意处收起（模态，RootFrame.dispatchTouchEvent 拦）；返回键呼出期间 = 先收菜单。
        seamMenu = new android.widget.LinearLayout(this);
        seamMenu.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.graphics.drawable.GradientDrawable mbg = new android.graphics.drawable.GradientDrawable();
        mbg.setColor(0xF617181A);
        mbg.setCornerRadius(dp(10));
        mbg.setStroke(dp(1), 0xFF3A3D40);
        seamMenu.setBackground(mbg);
        seamMenu.setElevation(dp(6));
        seamMenuPose = new android.widget.TextView(this);
        seamMenuPose.setTextSize(14f);
        seamMenuPose.setTextColor(0xFFE8EAED);
        seamMenuPose.setPadding(dp(18), dp(13), dp(18), dp(13));
        seamMenuPose.setOnClickListener(v -> {
            setFocusedPose(!focusedPose, focusIdx);
            hideSeamMenu();
        });
        seamMenu.addView(seamMenuPose, new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
        // v130 互换项（切姿态与退出之间；焦点态隐藏）
        seamMenuSwap = new android.widget.TextView(this);
        seamMenuSwap.setTextSize(14f);
        seamMenuSwap.setTextColor(0xFFE8EAED);
        seamMenuSwap.setPadding(dp(18), dp(13), dp(18), dp(13));
        seamMenuSwap.setOnClickListener(v -> {
            swapSlots(swapA, swapB);
            hideSeamMenu();
        });
        seamMenu.addView(seamMenuSwap, new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
        // v139 存为预设项（互换与分隔线之间）：把当前组合存成预设，设置页可一键再开
        android.widget.TextView seamMenuSave = new android.widget.TextView(this);
        seamMenuSave.setText(R.string.wb_preset_save_menu);
        seamMenuSave.setTextSize(14f);
        seamMenuSave.setTextColor(0xFFE8EAED);
        seamMenuSave.setPadding(dp(18), dp(13), dp(18), dp(13));
        seamMenuSave.setOnClickListener(v -> {
            hideSeamMenu();
            saveCurrentAsPreset();
        });
        seamMenu.addView(seamMenuSave, new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
        View mdiv = new View(this);
        mdiv.setBackgroundColor(0xFF2C2E30);
        seamMenu.addView(mdiv, new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        android.widget.TextView seamMenuExit = new android.widget.TextView(this);
        seamMenuExit.setText("退出工作台");
        seamMenuExit.setTextSize(14f);
        seamMenuExit.setTextColor(0xFFE8EAED);
        seamMenuExit.setPadding(dp(18), dp(13), dp(18), dp(13));
        seamMenuExit.setOnClickListener(v -> exitWorkbench());
        seamMenu.addView(seamMenuExit, new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
        seamMenu.setVisibility(View.GONE);
        content.addView(seamMenu, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        // 菜单呼出期间模态.dismiss：点菜单以外任何地方 = 收起；该拍消费掉，不触发底下窗体/中缝动作。
        ((RootFrame) root).modal = seamMenu;
        ((RootFrame) root).onOutsideTap = this::hideSeamMenu;

        setContentView(root);

        float peak = peakRefreshRate();
        if (peak > 0) {
            android.view.Window w = getWindow();
            WindowManager.LayoutParams a = w.getAttributes();
            a.preferredRefreshRate = peak;
            w.setAttributes(a);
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

        uiHandler.postDelayed(() -> toast("点击握把 切换姿态/退出工作台"), 1500); // v97 文案：「直接：」是主人对我说的话，不进 toast（2026-12-29 抓包实锤）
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
        for (Pane p : panes) maskPane(p);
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
        for (Pane p : panes) {
            p.tv.setLayoutParams(new FrameLayout.LayoutParams(sw, sh));
            p.rescueRect = null; // v121-v123：旋转重基，裁切特判作废
        }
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
        for (Pane p : panes) p.tv.setLayoutParams(new FrameLayout.LayoutParams(sw, sh));
        applyPose(false, false);
    }

    // ---------------- 姿态几何 ----------------

    /** GRID 态格子矩形（顺序 = panes）：竖3 = 上二下一、横3 = 三列；2 = 现有分屏；
     *  4 = 竖 2×2 / 横四列（v116 实装，顺序 = 左上→右上→左下→右下）。硬约束：每格虚拟显示竖幅（宽&lt;高），
     *  避开 ColorOS 对横幅私有显示窗口的 letterbox（主人 2026-12-29 定稿图）。 */
    private void gridCells(int n, boolean horiz, int sw, int sh, int[][] out) {
        for (int i = 0; i < out.length; i++) out[i] = new int[4];
        if (n == 2) {
            int half = ((horiz ? sw : sh) - seamPx) / 2;
            if (horiz) {
                out[0][0] = 0; out[0][1] = 0; out[0][2] = half; out[0][3] = sh;
                out[1][0] = half + seamPx; out[1][1] = 0; out[1][2] = sw - half - seamPx; out[1][3] = sh;
            } else {
                out[0][0] = 0; out[0][1] = 0; out[0][2] = sw; out[0][3] = half;
                out[1][0] = 0; out[1][1] = half + seamPx; out[1][2] = sw; out[1][3] = sh - half - seamPx;
            }
            return;
        }
        if (n == 3) {
            if (horiz) {
                int cw = (sw - 2 * seamPx) / 3;
                for (int i = 0; i < 3; i++) {
                    out[i][0] = i * (cw + seamPx); out[i][1] = 0; out[i][2] = cw; out[i][3] = sh;
                }
            } else {
                int hw = (sw - seamPx) / 2;
                int hh = (sh - seamPx) / 2;
                out[0][0] = 0; out[0][1] = 0; out[0][2] = hw; out[0][3] = hh;
                out[1][0] = hw + seamPx; out[1][1] = 0; out[1][2] = hw; out[1][3] = hh;
                out[2][0] = 0; out[2][1] = hh + seamPx; out[2][2] = sw; out[2][3] = hh;
            }
            return;
        }
        if (horiz) {
            int cw = (sw - 3 * seamPx) / 4;
            for (int i = 0; i < 4; i++) {
                out[i][0] = i * (cw + seamPx); out[i][1] = 0; out[i][2] = cw; out[i][3] = sh;
            }
        } else {
            int hw = (sw - seamPx) / 2;
            int hh = (sh - seamPx) / 2;
            int[] xs = { 0, hw + seamPx, 0, hw + seamPx };
            int[] ys = { 0, 0, hh + seamPx, hh + seamPx };
            for (int i = 0; i < 4; i++) {
                out[i][0] = xs[i]; out[i][1] = ys[i]; out[i][2] = hw; out[i][3] = hh;
            }
        }
    }

    /** GRID 态中缝条矩形（v96 细缝纯视觉、吞点按），由格子边界推导。 */
    private void gridSeams(int n, boolean horiz, int sw, int sh, java.util.List<int[]> out) {
        out.clear();
        if (n == 2) {
            if (horiz) out.add(new int[]{ (sw - seamPx) / 2, 0, seamPx, sh });
            else out.add(new int[]{ 0, (sh - seamPx) / 2, sw, seamPx });
            return;
        }
        if (n == 3) {
            if (horiz) {
                int cw = (sw - 2 * seamPx) / 3;
                out.add(new int[]{ cw, 0, seamPx, sh });
                out.add(new int[]{ 2 * cw + seamPx, 0, seamPx, sh });
            } else {
                int hw = (sw - seamPx) / 2;
                int hh = (sh - seamPx) / 2;
                out.add(new int[]{ 0, hh, sw, seamPx });   // 一整横缝
                out.add(new int[]{ hw, 0, seamPx, hh });   // 上半竖缝
            }
            return;
        }
        if (horiz) {
            int cw = (sw - 3 * seamPx) / 4;
            for (int i = 1; i < 4; i++) out.add(new int[]{ i * cw + (i - 1) * seamPx, 0, seamPx, sh });
        } else {
            int hw = (sw - seamPx) / 2;
            int hh = (sh - seamPx) / 2;
            out.add(new int[]{ hw, 0, seamPx, sh });
            out.add(new int[]{ 0, hh, sw, seamPx });
        }
    }

    /** GRID 态握把 = 互换锚点 + 胶囊握把朝向（v130/v137）：元素 = [x, y, slotA, slotB, orient]
     *  （orient 0 = 竖缝竖胶囊 / 1 = 横缝横胶囊）；每对相邻格子一点、落共用缝段中段；
     *  交叉点删除；非相邻对不设点。聚焦态握把不在本函数（露边带下横缝中心、横胶囊、无对）。 */
    private void gridDots(int n, boolean horiz, int sw, int sh, java.util.List<int[]> out) {
        out.clear();
        if (n == 3 && !horiz) {
            // 上二下一：竖缝(上半) = (1,2) 竖胶囊；横缝左半 = (1,3)、右半 = (2,3) 横胶囊
            out.add(new int[]{ sw / 2, (sh - seamPx) / 4, 0, 1, 0 });
            out.add(new int[]{ sw / 4, sh / 2, 0, 2, 1 });
            out.add(new int[]{ sw - sw / 4, sh / 2, 1, 2, 1 });
            return;
        }
        if (n == 3 && horiz) {
            int cw = (sw - 2 * seamPx) / 3;
            out.add(new int[]{ cw + seamPx / 2, sh / 2, 0, 1, 0 });
            out.add(new int[]{ 2 * cw + seamPx + seamPx / 2, sh / 2, 1, 2, 0 });
            return;
        }
        if (n == 4 && !horiz) {
            // 2×2：上排竖缝上半中 (1,2)、下排竖缝下半中 (3,4) 竖胶囊；横缝左半中 (1,3)、
            // 右半中 (2,4) 横胶囊
            out.add(new int[]{ sw / 2, (sh - seamPx) / 4, 0, 1, 0 });
            out.add(new int[]{ sw / 2, sh - (sh - seamPx) / 4, 2, 3, 0 });
            out.add(new int[]{ sw / 4, sh / 2, 0, 2, 1 });
            out.add(new int[]{ sw - sw / 4, sh / 2, 1, 3, 1 });
            return;
        }
        if (n == 4 && horiz) {
            int cw = (sw - 3 * seamPx) / 4;
            for (int i = 1; i < 4; i++) {
                out.add(new int[]{ i * cw + (i - 1) * seamPx + seamPx / 2, sh / 2, i - 1, i, 0 });
            }
            return;
        }
        // n == 2：单缝中点 = (1,2)；横屏竖缝竖胶囊、竖屏横缝横胶囊
        out.add(new int[]{ sw / 2, sh / 2, 0, 1, horiz ? 0 : 1 });
    }

    /** v90/v93 统一顶锚：buffer 内容恒在顶边区域（任务窗顶锚 (0,0)，ColorOS freeform 偏移退化红线），
     *  摆放靠 translation（tx/ty = 场景原点）。 */
    private void cropFor(Pane pane, int[] scene, Crop out) {
        out.mw = scene[2];
        out.mh = scene[3];
        int[] rr = pane.rescueRect;
        if (rr != null && rr[2] > 0 && rr[3] > 0) {
            // v121-v123 幸存窗框居中+宽 fit 放大（v125 复用 v124 缩放通道）：救回 dump 的幸存
            // 窗框等比缩到格宽、垂直居中；v124 满幅 B 案死路（满幅源窗生不出来 / 逃逸照切
            // 小盒），回退 v123 语义。FOCUS 幸存框 == 裁切区时 s=1 退化现状。
            float s = scene[2] / (float) rr[2];
            out.rx = rr[0];
            out.ry = rr[1];
            out.rw = rr[2];
            out.rh = rr[3];
            out.tx = scene[0] - rr[0];
            out.ty = scene[1] + (scene[3] - s * rr[3]) / 2f - rr[1];
            out.s = s;
            return;
        }
        out.rx = 0;
        out.ry = 0;
        out.rw = scene[2];
        out.rh = scene[3];
        out.tx = scene[0];
        out.ty = scene[1];
        out.s = 1f;
    }

    /** v121-v123：dump 里首个 bili 窗bundle（= 屏幕上可见的 topmost stale 窗）的窗框 rect
     *  [x, y, w, h]（dump 角点式 [x0,y0][x1,y1] 换算成宽高；v123 修过角点当宽高的错）。 */
    private static int[] firstWinRect(String dump) {
        if (dump == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("parent=\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]").matcher(dump);
        if (!m.find()) return null;
        int x0 = Integer.parseInt(m.group(1));
        int y0 = Integer.parseInt(m.group(2));
        int x1 = Integer.parseInt(m.group(3));
        int y1 = Integer.parseInt(m.group(4));
        return new int[]{ x0, y0, x1 - x0, y1 - y0 };
    }

    private void setFocusedPose(boolean f, int idx) {
        if (f == focusedPose && idx == focusIdx) return;
        focusedPose = f;
        focusIdx = Math.max(0, Math.min(idx, panes.size() - 1));
        Log.i(TAG, "pose -> " + (f ? "FOCUS#" + focusIdx : "GRID"));
        applyPose(true, true);
    }

    /** v100 密度虚拟化（主人 2026-12-29 拍板 A 案）：窄格里应用只看到 175dp 宽，固定宽度元素被自己裁掉；
     *  把格子 dp 宽假装成 VIRT_DP_TARGET（380 起步，实机手感再调 360/430/480）。仅 dp 宽 < 320 才虚拟：
     *  2 分屏/下半格是正常手机宽，不碰。
     *  v101：密度按开场 GRID 格类会话内恒定——姿态切换不再重建 VD：重建 = 杀任务 + 冷重拉，
     *  切焦点会连杀两个 pane 的任务，竞态下恢复不了就露「已退出」占位（主人 2026-12-29 实机抓现行）。
     *  代价：聚焦满幅时窄格 pane 按虚拟 density 排宽 dp 布局（字同 GRID 大小），换零杀任务。
     *  v102：旋钮 380→300（主人 2026-12-29「字再大一些代价更能接受」）：字 +27%、格子 dp 宽 300，
     *  固定宽度元素的新裁切风险实机复核；继续调只改这一个常量。
     *  v103：300→260（主人实机「比上次好一些，继续稍微大一点找极限」）：字 33px（+15%）；
     *  260dp 档固定宽度元素裁切预期显现，作为极限探测点；裁切回退则极限在 (260,300)。
     *  v116：2×2 四格全窄（175dp 宽）→ 四格全按 260dp 虚拟（同 n=3 上两格档），逻辑不变。 */
    private static final int VIRT_DP_TARGET = 260;

    private int desiredDpiFor(Pane p, int sysDpi, int cw, int ch) {
        if (cw <= 4 || ch <= 4) return sysDpi; // 开场瞬态小 surface
        int idx = panes.indexOf(p);
        int[][] cells = new int[panes.size()][4];
        gridCells(panes.size(), horizontal, cw, ch, cells);
        int visW = cells[idx][2];
        if (visW * 160.0 / sysDpi >= 320) return sysDpi;
        int dpi = (int) Math.round(160.0 * visW / VIRT_DP_TARGET);
        return Math.max(100, Math.min(640, dpi));
    }

    /** 摆姿态：每 pane 裁切窗 + 中缝层（缝条/握把）；animate = 弹簧插值；syncBounds 同步任务窗 bounds。 */
    private void applyPose(boolean animate, boolean syncBounds) {
        int sw = content.getWidth();
        int sh = content.getHeight();
        if (sw <= 0 || sh <= 0 || !rebased) return;
        int n = panes.size();
        int[][] cells = new int[n][4];
        java.util.List<int[]> seams = new java.util.ArrayList<>();
        java.util.List<int[]> dots = new java.util.ArrayList<>();
        if (!focusedPose) {
            gridCells(n, horizontal, sw, sh, cells);
            gridSeams(n, horizontal, sw, sh, seams);
            gridDots(n, horizontal, sw, sh, dots);
        } else {
            // 聚焦态：露边带分格（段数 = 隐藏槽数，段宽均分）+ 带下缝条 + 满幅区
            int k = Math.max(1, n - 1);
            int segW = (sw - (k - 1) * seamPx) / k;
            int[][] peekSegs = new int[k][4];
            for (int i = 0; i < k; i++) {
                peekSegs[i][0] = i * (segW + seamPx);
                peekSegs[i][1] = 0;
                peekSegs[i][2] = segW;
                peekSegs[i][3] = peekPx;
            }
            int[] zoom = new int[]{ 0, peekPx + seamPx, sw, sh - peekPx - seamPx };
            seams.add(new int[]{ 0, peekPx, sw, seamPx });
            for (int i = 0; i < k - 1; i++) {
                seams.add(new int[]{ peekSegs[i][0] + segW, 0, seamPx, peekPx });
            }
            dots.add(new int[]{ sw / 2, peekPx + seamPx / 2, -1, -1, 1 });
            for (int i = 0; i < n; i++) {
                cells[i] = (i == focusIdx) ? zoom : peekSegs[i < focusIdx ? i : i - 1];
            }
        }
        // per-pose 任务窗 bounds：GRID = 全 pane 格尺寸；FOCUS = 聚焦 pane 全宽高让位露边+中缝（v90）；
        // 运行中改 bounds 重绘不可靠 → 切姿态重拉「变成可见」的 pane（白底遮罩盖过程）；露边 pane 保持旧 bounds。
        if (syncBounds) {
            boolean jumped = false;
            if (focusedPose) jumped = syncBoundsFor(panes.get(focusIdx));
            else for (Pane p : panes) jumped |= syncBoundsFor(p);
            if (jumped) animate = false;
        }
        Log.i(TAG, "applyPose " + (focusedPose ? "FOCUS#" + focusIdx : "GRID") + " horiz=" + horizontal
                + " panes=" + n);
        rebuildSeamLayer(seams, dots);
        if (!animate) {
            for (int i = 0; i < n; i++) {
                Pane p = panes.get(i);
                cropFor(p, cells[i], p.tgt);
                copyCrop(p.cur, p.tgt);
                p.applyCrop(p.cur);
            }
            animating = false;
            uiHandler.removeCallbacks(animStep);
            updatePoseMasks(); // v126：姿态定形后刷露边格白遮罩
            return;
        }
        // 动画起点 = 当前值
        for (int i = 0; i < n; i++) {
            Pane p = panes.get(i);
            cropFor(p, cells[i], p.tgt);
            p.animFrom[0] = p.cur.tx; p.animFrom[1] = p.cur.ty;
            p.animFrom[2] = p.cur.rw; p.animFrom[3] = p.cur.rh;
            p.animFrom[4] = p.cur.rx; p.animFrom[5] = p.cur.ry;
            p.animFrom[6] = p.cur.s;
            p.animFrom[7] = p.cur.mw; p.animFrom[8] = p.cur.mh;
        }
        animStart = SystemClock.uptimeMillis();
        animating = true;
        uiHandler.removeCallbacks(animStep);
        uiHandler.post(animStep);
        updatePoseMasks(); // v126：姿态切换即刷露边格白遮罩（滑动中遮罩尺寸跟动画步换）
    }

    /** 该 pane 在当前姿态下的任务窗 bounds：顶锚 (0,0)（v65 红线）；GRID = 格尺寸；
     *  FOCUS 聚焦 pane = 全宽高让位露边+中缝（v90）；露边 pane 保持旧 bounds（调用方不同步）。 */
    private int[] paneBoundsRect(Pane p) {
        int sw = content.getWidth();
        int sh = content.getHeight();
        if (sw <= 0 || sh <= 0) return new int[]{0, 0, p.canvasW, p.canvasH};
        int idx = panes.indexOf(p);
        if (!focusedPose) {
            int[][] cells = new int[panes.size()][4];
            gridCells(panes.size(), horizontal, sw, sh, cells);
            int[] c = cells[idx];
            return new int[]{0, 0, c[2], c[3]};
        }
        if (idx == focusIdx) return new int[]{0, 0, sw, sh - peekPx - seamPx};
        return p.bounds != null ? p.bounds : new int[]{0, 0, sw, sh};
    }

    /** 任务窗 bounds 跟姿态：变了就重拉本 pane（白底图标遮罩盖过程）。返回本次是否变化。
     *  任务没被哨兵见过（开场链未落地）不管——relaunch 链会按姿态自送 bounds。 */
    private boolean syncBoundsFor(Pane p) {
        int idx = panes.indexOf(p);
        if (idx < 0 || !ownSeen[idx]) return false;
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
        d.s = s.s; d.mw = s.mw; d.mh = s.mh; // v122：放大系数与遮罩尺寸同刷
    }

    private void stepPoseAnim() {
        if (!animating) return;
        float t = Math.min(1f, (SystemClock.uptimeMillis() - animStart) / (float) POSE_ANIM_MS);
        float e = 1f - (1f - t) * (1f - t) * (1f - t);
        for (Pane p : panes) {
            p.cur.tx = lerp(p.animFrom[0], p.tgt.tx, e);
            p.cur.ty = lerp(p.animFrom[1], p.tgt.ty, e);
            p.cur.rw = lerp(p.animFrom[2], p.tgt.rw, e);
            p.cur.rh = lerp(p.animFrom[3], p.tgt.rh, e);
            p.cur.rx = lerp(p.animFrom[4], p.tgt.rx, e);
            p.cur.ry = lerp(p.animFrom[5], p.tgt.ry, e);
            p.cur.s = lerp(p.animFrom[6], p.tgt.s, e);
            p.cur.mw = lerp(p.animFrom[7], p.tgt.mw, e);
            p.cur.mh = lerp(p.animFrom[8], p.tgt.mh, e);
            p.applyCrop(p.cur);
        }
        if (t >= 1f) {
            animating = false;
            return;
        }
        uiHandler.postDelayed(animStep, 16);
    }

    private float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    // ---------------- 中缝层（v96：细缝纯视觉吞点按；握把点按 = 弹切姿态/互换/退出菜单） ----------------

    /** v96 中缝层重建：细缝（纯视觉，点按吞掉无反应）+ 握把（点 = 在该处弹菜单，不压应用内容）。 */
    private void rebuildSeamLayer(java.util.List<int[]> seams, java.util.List<int[]> dots) {
        seamLayer.removeAllViews();
        for (int[] s : seams) {
            View v = new View(this);
            v.setBackgroundColor(0xFF17181A);
            v.setClickable(true); // 吞点按：无反应（主人 2026-12-29），不放行到下层 pane
            seamLayer.addView(v, new FrameLayout.LayoutParams(s[2], s[3]));
            v.setTranslationX(s[0]);
            v.setTranslationY(s[1]);
        }
        int dsz = dp(24); // v137：胶囊握把容器（方形点按区）
        for (int[] d : dots) {
            final int[] dc = d;
            View v = new View(this) {
                @Override protected void onDraw(android.graphics.Canvas canvas) {
                    super.onDraw(canvas);
                    // v137 主人选 A：缝色胶囊握把 = 分隔线自身的加粗段（点线成一个元素）；
                    // 与缝同色不透明；方向 = dc[4]（0 竖缝竖胶囊 / 1 横缝横胶囊）
                    float cx = getWidth() / 2f;
                    float cy = getHeight() / 2f;
                    float half = dp(4); // 胶囊半宽（8dp 宽）
                    float len = dp(12); // 胶囊半长（24dp 长）
                    android.graphics.Paint pt =
                            new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                    pt.setColor(0xFF17181A);
                    if (dc[4] == 0) {
                        canvas.drawRoundRect(cx - half, cy - len, cx + half, cy + len,
                                half, half, pt);
                    } else {
                        canvas.drawRoundRect(cx - len, cy - half, cx + len, cy + half,
                                half, half, pt);
                    }
                }
            };
            v.setOnClickListener(x -> showSeamMenuAt(dc[0], dc[1], dc[2], dc[3]));
            seamLayer.addView(v, new FrameLayout.LayoutParams(dsz, dsz));
            v.setTranslationX(d[0] - dsz / 2f);
            v.setTranslationY(d[1] - dsz / 2f);
        }
    }

    /** v139 握把菜单「存为预设」：当前 panes 组合（顺序 = 槽位顺序）存成预设；
     *  命名弹窗预填「工作台预设 N」，上限 {@link Prefs#WB_PRESET_MAX}，存完 toast。 */
    private void saveCurrentAsPreset() {
        final java.util.List<String> cur = new java.util.ArrayList<>();
        for (Pane p : panes) {
            String pkg = pkgOf(p);
            if (pkg != null && !pkg.isEmpty()) cur.add(pkg);
        }
        if (cur.isEmpty()) return;
        java.util.List<Prefs.WbPreset> all = Prefs.getWorkbenchPresets(this);
        if (all.size() >= Prefs.WB_PRESET_MAX) {
            Toast.makeText(this, getString(R.string.wb_preset_cap_full, Prefs.WB_PRESET_MAX),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        WorkbenchPresetEditDialog.showNameDialog(this, getString(R.string.wb_preset_name_title),
                getString(R.string.wb_preset_default_name, all.size() + 1),
                name -> {
                    Prefs.WbPreset np = new Prefs.WbPreset(name);
                    np.pkgs.addAll(cur);
                    all.add(np);
                    Prefs.setWorkbenchPresets(this, all);
                    Toast.makeText(this, getString(R.string.wb_preset_saved, name),
                            Toast.LENGTH_SHORT).show();
                });
    }

    /** v96 握把菜单：在握把处弹出（默认右下，空间不足翻向左上，夹在屏内），淡入；
     *  切换项文案跟当前姿态走（分屏态→「切换为焦点模式」，焦点态→「切换分屏模式」）；
     *  v130 互换项 = 该点相邻对（焦点态隐藏该项，主人裁）。 */
    private void showSeamMenuAt(int cx, int cy, int ai, int aj) {
        seamMenuPose.setText(focusedPose ? "切换分屏模式" : "切换为焦点模式");
        swapA = ai;
        swapB = aj;
        seamMenuSwap.setVisibility((focusedPose || ai < 0) ? View.GONE : View.VISIBLE);
        if (ai >= 0) seamMenuSwap.setText("位置互换 " + (ai + 1) + "↔" + (aj + 1));
        seamMenu.animate().cancel();
        seamMenu.setVisibility(View.VISIBLE);
        seamMenu.setAlpha(0f);
        // 先 measure 再摆位：首显时还没 layout，getWidth 为 0（post 也赶不上 layout 遍历）
        seamMenu.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED),
                android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED));
        int mw = seamMenu.getMeasuredWidth();
        int mh = seamMenu.getMeasuredHeight();
        int sw = content.getWidth();
        int sh = content.getHeight();
        int x = cx + dp(10);
        int y = cy + dp(10);
        if (x + mw > sw - dp(8)) x = cx - mw - dp(10); // 右侧不够 → 翻到点左侧
        if (y + mh > sh - dp(8)) y = cy - mh - dp(10); // 下方不够 → 翻到点上方
        x = Math.max(dp(8), Math.min(x, sw - mw - dp(8)));
        y = Math.max(dp(8), Math.min(y, sh - mh - dp(8)));
        seamMenu.setTranslationX(x);
        seamMenu.setTranslationY(y);
        seamMenu.animate().alpha(1f).setDuration(150).start();
    }

    private void hideSeamMenu() {
        seamMenu.animate().cancel();
        seamMenu.animate().alpha(0f).setDuration(120)
                .withEndAction(() -> seamMenu.setVisibility(View.GONE)).start();
    }

    /** v130 位置互换（主人 2026-12-29 裁：相邻对一点、空槽侧 = 移动）：pane 槽位序对调 +
     *  任务窗 bounds 互换到对方格矩形（WCT freeform 认 bounds、不 relaunch = 状态不丢；
     *  运行时改 bounds 应用是否重排 = 本版探针点）+ 索引耦合状态随槽对调 + applyPose 重裁。 */
    private void swapSlots(int a, int b) {
        if (a < 0 || b < 0 || a == b || a >= panes.size() || b >= panes.size()) return;
        Log.i(TAG, "[swap] slots " + a + "<->" + b);
        java.util.Collections.swap(panes, a, b);
        int ti = lastTouchIdx;
        if (ti == a) lastTouchIdx = b; else if (ti == b) lastTouchIdx = a;
        int fi = focusIdx;
        if (fi == a) focusIdx = b; else if (fi == b) focusIdx = a;
        swapBool(ownThis, a, b);
        swapBool(ownPrev, a, b);
        swapBool(ownSeen, a, b);
        swapInt(emptyRounds, a, b);
        swapLong(retryAt, a, b);
        int sw = content.getWidth();
        int sh = content.getHeight();
        if (sw > 0 && sh > 0) {
            int[][] cells = new int[panes.size()][4];
            gridCells(panes.size(), horizontal, sw, sh, cells);
            boolean unequal = cells[a][2] != cells[b][2] || cells[a][3] != cells[b][3];
            for (int idx : new int[]{ a, b }) {
                Pane p = panes.get(idx);
                p.bounds = new int[]{0, 0, cells[idx][2], cells[idx][3]};
                p.rescueRect = null; // stale 小窗特判随互换作废
                if (unequal && p.lastComponent != null) {
                    // v132 主人裁决定案：不等尺寸对 = 两格直接重建（状态丢失接受）。v133 加：
                    // 重建前先按新格子类重算密度重建 VD（上下格 377 虚拟/560 系统两档，位置换
                    // 密度不换 = UI 左右裁）；createDisplay 自带 relaunch+遮罩链，故不再另发
                    // relaunch。等尺寸对不跨密度类，零动作瞬时换位。空槽侧只移占位。
                    p.recreateForCellClass();
                }
            }
        }
        applyPose(true, false);
    }

    private static void swapBool(boolean[] arr, int a, int b) {
        boolean t = arr[a]; arr[a] = arr[b]; arr[b] = t;
    }

    private static void swapInt(int[] arr, int a, int b) {
        int t = arr[a]; arr[a] = arr[b]; arr[b] = t;
    }

    private static void swapLong(long[] arr, int a, int b) {
        long t = arr[a]; arr[a] = arr[b]; arr[b] = t;
    }

    // ---------------- 握把菜单（v96 替代退出红标：锚定握把 + 淡入淡出 + 模态 dismiss） ----------------

    /** 根容器：菜单呼出期间拦截菜单外 DOWN（模态 dismiss），dispatchTouchEvent 比
     *  setOnTouchListener 可靠（后者在 ViewGroup 上拦不住子 View 命中）。 */
    private static class RootFrame extends FrameLayout {
        View modal;
        Runnable onOutsideTap;

        RootFrame(android.content.Context c) {
            super(c);
        }

        @Override public boolean dispatchTouchEvent(MotionEvent ev) {
            if (modal != null && modal.getVisibility() == View.VISIBLE
                    && ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                float bx = modal.getX();
                float by = modal.getY();
                float bw = modal.getWidth();
                float bh = modal.getHeight();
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

    private android.widget.LinearLayout seamMenu;
    private android.widget.TextView seamMenuPose;
    /** v130 互换项 + 当前握把对应槽位对。 */
    private android.widget.TextView seamMenuSwap;
    private int swapA = -1;
    private int swapB = -1;
    private int escTick;

    /** 优雅退出（菜单「退出工作台」）：先杀各 pane 任务 + sweep 清 recents 孤儿卡 + 存槽位记忆，再 finish。 */
    private void exitWorkbench() {
        Log.i(TAG, "[exit] graceful exit workbench");
        // v91：点退出即满幅白遮罩先上（root 白底盖中缝层 + 各 pane 白遮罩带图标），
        // 盖住 killdisp/sweep/800ms finish 等待链——此前这段露 root 暗底 = 退出前闪黑。
        root.setBackgroundColor(0xFFFFFFFF);
        seamLayer.setVisibility(View.GONE);
        for (Pane p : panes) maskPane(p);
        java.util.List<String> slots = new java.util.ArrayList<>();
        for (Pane p : panes) {
            String pkg = pkgOf(p);
            if (!pkg.isEmpty()) slots.add(pkg);
            if (!pkg.isEmpty() && p.displayId >= 0 && injectorReady) {
                injQueue.offer("killdisp " + p.displayId + " " + pkg);
            }
        }
        offerSweep();
        Prefs.setWorkbenchSlots(this, slots); // v93 槽位记忆：优雅退出存已填槽位
        seamMenu.setVisibility(View.GONE);
        uiHandler.postDelayed(this::finishToHome, 800);
    }

    /** v98 退出落点 = 桌面（主人 2026-12-29 实测纠正）：工作台与 MainActivity 同 taskAffinity，
     *  挂在应用任务下时裸 finish 会露出底下的 MainActivity。先发 CATEGORY_HOME 把桌面拉前，再 finish 本页。 */
    private void finishToHome() {
        try {
            startActivity(new android.content.Intent(android.content.Intent.ACTION_MAIN)
                    .addCategory(android.content.Intent.CATEGORY_HOME)
                    .setFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable ignored) {}
        finish();
    }

    private void offerSweep() {
        StringBuilder sb = new StringBuilder();
        for (Pane p : panes) {
            String pkg = pkgOf(p);
            if (!pkg.isEmpty()) sb.append(' ').append(pkg);
        }
        if (sb.length() > 0) injQueue.offer("sweep" + sb);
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
        if (p.escMasked) return; // v114：逃逸 settle 抬遮罩由救回固定计时（2.2s）控，reflow 链不插嘴
        if (p.poseMasked) return; // v126：姿态遮罩（露边格白遮罩）reflow 链不碰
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
            // v96：菜单呼出时返回 = 先收菜单（模态标准语义），不派发给应用
            if (seamMenu != null && seamMenu.getVisibility() == View.VISIBLE) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) hideSeamMenu();
                return true;
            }
            if (event.getAction() == KeyEvent.ACTION_DOWN) sendBackToFocused();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void sendBackToFocused() {
        // v106：GRID 态返回给最后触摸的 pane（原先恒给 focusIdx=左格，主人实机纠正）；FOCUS 态给聚焦 pane
        int backIdx = focusedPose ? focusIdx : lastTouchIdx;
        backIdx = Math.max(0, Math.min(backIdx, panes.size() - 1));
        Pane p = panes.isEmpty() ? null : panes.get(backIdx);
        long now = SystemClock.uptimeMillis();
        if (p == null || p.displayId < 0 || !injectorReady) {
            Log.i(TAG, "[back] focused pane not ready, exiting workbench");
            finishToHome(); // v98：兜底退出也落桌面，不落 MainActivity
            return;
        }
        Log.i(TAG, "[back] -> pane " + p.name + " (idx " + backIdx + ") display " + p.displayId);
        injQueue.offer("key " + p.displayId + " " + now + " " + now);
    }

    private void handleTouch(Pane pane, MotionEvent ev) {
        float x = ev.getX();
        float y = ev.getY();
        long now = SystemClock.uptimeMillis();
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_UP) {
            // v104：点按 = 逃逸前奏（应用起新 Activity → ColorOS 搬任务去 display 0），
            // touch-up 后补两次即时扫描，把暴露窗从哨兵周期压到最小
            uiHandler.postDelayed(this::offerEscScan, 150);
            uiHandler.postDelayed(this::offerEscScan, 400);
        }
        if (action == MotionEvent.ACTION_DOWN) {
            pane.gestureDownTime = now;
            lastTouchIdx = Math.max(0, Math.min(panes.indexOf(pane), panes.size() - 1)); // v106 分屏返回焦点跟手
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
    private boolean[] ownThis = new boolean[2];
    private boolean[] ownPrev = new boolean[2];
    private boolean[] ownSeen = new boolean[2];
    /** 开场 relaunch 只跑一次：am start 瞬态失败（Shizuku 抖动/BAL 拒）会让窗黑整个实例生命周期
     *  （主人 2026-12-35 实机）。哨兵兜底：pane 有组件但任务连续 6 轮空（~7s，避开开场链本身）
     *  → 重试 relaunch；5s 冷却防风暴。 */
    private int[] emptyRounds = new int[2];
    private long[] retryAt = new long[2];

    /** v93：槽位状态数组随 panes 数量重建。 */
    private void initSlotState(int n) {
        ownThis = new boolean[n];
        ownPrev = new boolean[n];
        ownSeen = new boolean[n];
        emptyRounds = new int[n];
        retryAt = new long[n];
    }

    private void roundOwnScan() {
        for (int i = 0; i < panes.size(); i++) {
            Pane p = panes.get(i);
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
        if (p.escMasked) return; // v104：逃逸救回遮罩在途，占位不叠白遮罩上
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

    /** v104：哨兵周期 1.2s→250ms（压逃逸暴露窗）；ownscan 仍 ~1s 拍（每 4  tick）。 */
    private final Runnable escScanStep = new Runnable() {
        @Override public void run() {
            if (isFinishing() || isDestroyed()) return;
            offerEscScan();
            if ((escTick++ & 3) == 0) offerOwnScan();
            uiHandler.postDelayed(this, 250);
        }
    };

    private void offerEscScan() {
        if (!injectorReady) return;
        StringBuilder esc = new StringBuilder();
        for (Pane p : panes) {
            String pkg = pkgOf(p);
            if (!pkg.isEmpty()) esc.append(' ').append(pkg);
        }
        if (esc.length() > 0) injQueue.offer("escscan" + esc);
    }

    private void offerOwnScan() {
        if (!injectorReady) return;
        StringBuilder ownPkgs = new StringBuilder();
        StringBuilder ownDisps = new StringBuilder();
        for (Pane p : panes) {
            String pkg = pkgOf(p);
            if (!pkg.isEmpty()) ownPkgs.append(' ').append(pkg);
            ownDisps.append(' ').append(p.displayId);
        }
        if (ownPkgs.length() > 0) injQueue.offer("ownscan" + ownPkgs + ownDisps);
    }

    private static String pkgOf(Pane p) {
        String c = p == null ? null : p.lastComponent;
        if (c == null) return "";
        int i = c.indexOf('/');
        return i > 0 ? c.substring(0, i) : "";
    }

    /** v93：槽位包名来源 = intent EXTRA_PKGS（旧 A/B 单值兜底），无 intent 恢复 prefs 槽位记忆。 */
    private String[] slotPkgsFromIntent() {
        android.content.Intent intent = getIntent();
        if (intent != null) {
            String[] arr = intent.getStringArrayExtra(EXTRA_PKGS);
            if (arr != null && arr.length > 0) return arr;
            java.util.List<String> old = new java.util.ArrayList<>();
            String a = intent.getStringExtra(EXTRA_PKG_A);
            String b = intent.getStringExtra(EXTRA_PKG_B);
            if (a != null && !a.isEmpty()) old.add(a);
            if (b != null && !b.isEmpty()) old.add(b);
            if (!old.isEmpty()) return old.toArray(new String[0]);
        }
        return Prefs.getWorkbenchSlots(this).toArray(new String[0]);
    }

    /** v93：换本槽应用（空槽点占位 / 长按占位）：picker 单选 → 换组件重拉。 */
    private void pickForSlot(Pane p) {
        java.util.List<String> pre = new java.util.ArrayList<>();
        String cur = pkgOf(p);
        if (!cur.isEmpty()) pre.add(cur);
        WorkbenchPickDialog.show(this, getString(R.string.wb_pick_title),
                FloatBallService.loadLaunchableApps(this), pre, 1,
                getString(R.string.wb_cap_full, 1),
                pkgs -> {
                    String comp = resolveComponent(pkgs.get(0));
                    if (comp == null) return;
                    p.lastComponent = comp;
                    p.degraded = false;
                    hidePlaceholder(p);
                    p.relaunchOnNewDisplay();
                });
    }

    // v94：兼容哨兵宽高比比较移除——buffer = VD 全屏画布 aspect，与格子/满幅 aspect 恒不等，
    // 横屏下会全格误判降级盖占位。letterbox 真检测（盒子横幅 VD）改 dumpsys 窗口帧方案，挂起待做。

    /** v110：逃逸 settle 后只收逃逸 pane 的遮罩（主人 2026-12-29 拍板：放弃全窗遮罩，
     *  取消遮别的应用窗口，只保留逃逸应用窗口上的遮罩把黑窗遮住）。 */
    private void unmaskEscPane(Pane q) {
        if (q.escMasked) {
            q.escMasked = false;
            q.tv.setAlpha(1f);
            int qi = panes.indexOf(q);
            if (focusedPose && qi != focusIdx) {
                // v126：露边格逃逸 settle 后白遮罩保持（姿态语言优先，只抬 tv alpha）
                q.poseMasked = true;
                q.mask.setClickable(false); // v127：姿态遮罩不吞触摸
            } else {
                q.hideMask();
                q.poseMasked = false;
            }
            Log.i(TAG, "[" + q.name + "] unmask (esc settle)");
        }
    }

    /** v126 聚焦态露边格白遮罩语言（主人 2026-12-29）：FOCUS 态非聚焦 pane = 白遮罩+应用图标
     *  （开场遮罩同款语言）；切姿态/切焦点重算；空槽（无组件）不遮、留占位块；逃逸救回在途
     *  不抢（rescue 遮罩优先，settle 后回姿态语言由 unmaskEscPane 接）。 */
    private void updatePoseMasks() {
        for (int i = 0; i < panes.size(); i++) {
            Pane p = panes.get(i);
            boolean peek = focusedPose && i != focusIdx && p.lastComponent != null;
            if (peek && !p.escMasked) {
                p.showMask();
                p.poseMasked = true;
                p.mask.setClickable(false); // v127：姿态遮罩不吞触摸（点露边格=切聚焦，命中落tv）
            } else if (p.poseMasked && !peek) {
                p.hideMask();
                p.poseMasked = false;
                p.mask.setClickable(true); // 恢复默认拦截语义（重排/启动遮罩要用）
            }
        }
    }

    /** ColorOS（FlexibleTaskController）在 pane 内应用启动新 Activity 时把整个任务搬去
     *  display 0 并夺前台：哨兵扫描命中 → v115 终稿 move-stack 救回（主人 2026-12-29
     *  选 (a)：视频/状态全回来，stale 小窗 = ROM 限制接受）。每任务 3s 冷却防死循环。 */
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
        for (Pane p : panes) {
            if (pkg.equals(pkgOf(p))) {
                disp = p.displayId;
                break;
            }
        }
        if (disp < 0) return;
        Log.i(TAG, "[esc] task " + tid + " (" + pkg + ") escaped to display 0, move-stack rescue (final)");
        // v110/v115（主人 2026-12-29）：逃逸只遮本 pane（把黑窗遮住）别窗不遮；抬遮罩固定
        // 2.2s 计时控（move-stack 回家 + 应用重画完）
        Pane target = null;
        for (Pane p : panes) {
            if (pkg.equals(pkgOf(p))) {
                target = p;
                break;
            }
        }
        if (target == null || target.displayId < 0) return;
        if (!target.escMasked) {
            maskPane(target);
            target.escMasked = true;
        }
        final Pane pt = target;
        uiHandler.postDelayed(() -> unmaskEscPane(pt), 2200);
        final int tidF = tid;
        // v115 终稿（主人 2026-12-29 选 (a)）：move-stack 单线救回——视频/状态全回来，
        // 代价是 stale 小窗样子。遮罩只盖逃逸格、2.2s 固定计时抬（别窗不遮，v110 定）。
        // 探针史（均死、勿再试）：v118 wctpkg 裸重设 bounds → 窗框变了但 surface 钉死在
        // 逃逸时几何；v119 WCT 模式翻转 1→5 → 窗框又变、surface 仍钉死。运行中几何杠杆
        // 两族全死：只有出生几何能到达 surface（wctwait 注释同款结论的 surface 级实锤）。
        // 机制终稿：逃逸去 display 0 按源窗形态重排（窄格源→770×770 小窗盒@(190,609)、
        // 满幅源→满幅框）；move 搬回窗框原样保留；看到 = 裁切区 ∩ 幸存窗框。聚焦态正常 =
        // 幸存框恰等于满幅裁切区的几何巧合。GRID 小窗 = 终态接受（根因链 #39/#41/#46 已修正）。
        new Thread(() -> {
            try {
                Log.i(TAG, "[esc-s0] pre-move " + windowDumpFor(pkg));
                ShizukuShell.exec("am display move-stack " + tidF + " " + pt.displayId, 3000);
                // v121-v123（v125 复用）：move 回 0.8s 窗框 settle 到 display 0 几何后，dump 取
                // topmost stale 窗框 [x,y,w,h]，裁切特判居中+宽 fit 放大（遮罩盖着滑）。
                Thread.sleep(800);
                final int[] r = firstWinRect(windowDumpFor(pkg));
                Log.i(TAG, "[esc-rescue-rect] " + (r == null ? "no-win"
                        : (r[0] + "," + r[1] + "," + r[2] + "," + r[3])));
                if (r != null) {
                    uiHandler.post(() -> {
                        pt.rescueRect = r;
                        applyPose(true, false);
                    });
                }
            } catch (Throwable t) {
                Log.e(TAG, "[esc] move-stack failed", t);
            }
        }, "wb-esc-move").start();
    }

    /** v117 取证：设备端 dump 该包的窗bundle（窗头/mDisplayId/Frames），只记日志。 */
    private String windowDumpFor(String pkg) {
        try {
            String out = ShizukuShell.exec("dumpsys window windows | grep -A 25 'Window{[^}]*" + pkg
                    + "' | grep -E 'Window\\{|mDisplayId=|Frames: parent' | head -18", 3000);
            return out == null ? "" : out.replace('\n', ' ');
        } catch (Throwable t) {
            return "dump-fail:" + t;
        }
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
                                for (int i = 0; i < panes.size(); i++) {
                                    if (panes.get(i).displayId == disp) ownThis[i] = true;
                                }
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
        for (Pane p : panes) p.releaseDisplay();
        final java.util.List<String> comps = new java.util.ArrayList<>();
        for (Pane p : panes) {
            if (p.lastComponent != null) comps.add(p.lastComponent);
        }
        new Thread(() -> {
            try {
                for (String c : comps) injQueue.offer("killtask " + c);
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
