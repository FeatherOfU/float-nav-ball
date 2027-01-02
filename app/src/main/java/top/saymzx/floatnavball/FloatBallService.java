package top.saymzx.floatnavball;

import top.saymzx.floatnavball.view.ImageBackgroundDrawable;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Point;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.Display;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import top.saymzx.floatnavball.view.NavBallView;
import top.saymzx.floatnavball.view.RecallDotView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 悬浮球前台服务：悬浮球的全部生命周期与交互都集中在这里。
 *  - 拖拽移动、边缘半隐藏（透明度升高）、底部隐藏 + 召回点
 *  - 点按展开 返回/主页/多任务 菜单（动作委托给无障碍服务）
 *  - 实时响应主界面里的大小 / 透明度 / 开关改动
 */
public class FloatBallService extends Service
        implements SharedPreferences.OnSharedPreferenceChangeListener,
        ActionRegistry.SidePanelHost, ActionRegistry.AppSettingsHost,
        ActionRegistry.SystemSettingsHost,
        ActionRegistry.OpenMenuHost {

    private static final String CHANNEL_ID = "float_ball_channel";
    private static final int NOTIF_ID = 1001;
    private static volatile boolean running = false;

    private static volatile FloatBallService instance;

    public static boolean isRunning() {
        return running;
    }

    /** #39 剪贴板菜单定位用：返回 {球中心X, 球中心Y, 屏幕宽, 屏幕高}，无服务实例返回 null。 */
    public static float[] ballAnchor() {
        FloatBallService s = instance;
        if (s == null) return null;
        return new float[]{s.curBallX + s.ballSizePx / 2f, s.curBallY + s.ballSizePx / 2f,
                s.screenW, s.screenH};
    }

    // 交互参数

    private static final float EDGE_VISIBLE_FRACTION = 0.42f; // 半隐藏时露出比例
    private static final float BOTTOM_ZONE_DP = 56f;      // 底部隐藏区高度
    private static final float RECALL_SIZE_DP = 48f;      // 召回点触摸区域
    private static final float MENU_GAP_DP = 12f;
    private static final int MENU_ANIM_MS = 170;          // 菜单进出场动画时长
    private static final int PRESS_ANIM_MS = 110;         // 按压底色高亮过渡时长

    // 惯性滑行
    private static final float VELOCITY_SLOP = 60f;       // px/s 以下视为无速度
    private static final float MAX_FLING_VELOCITY = 4500f; // px/s 限速
    private static final float FLING_FRICTION = 0.90f;    // 每帧(16ms)速度衰减系数
    private static final float BOUNCE_FACTOR = 0.28f;     // 触边反弹保留比例
    private static final long SNAP_DURATION_MS = 200L;   // 边缘/顶部吸附动画时长

    private WindowManager windowManager;
    public static final String ACTION_PREVIEW_SHOW = "top.saymzx.floatnavball.PREVIEW_SHOW";
    public static final String ACTION_PREVIEW_HIDE = "top.saymzx.floatnavball.PREVIEW_HIDE";
    public static final String ACTION_PREVIEW_REFRESH = "top.saymzx.floatnavball.PREVIEW_REFRESH";
    public static final String ACTION_REFRESH_ICONS = "top.saymzx.floatnavball.REFRESH_ICONS";
    public static final String ACTION_BALL_SHADOW_REFRESH = "top.saymzx.floatnavball.BALL_SHADOW_REFRESH";
    public static final String ACTION_COMPONENT_SHADOW_REFRESH = "top.saymzx.floatnavball.COMPONENT_SHADOW_REFRESH";
    public static final String ACTION_MACRO_HIDE = "top.saymzx.floatnavball.MACRO_HIDE";
    public static final String ACTION_MACRO_SHOW = "top.saymzx.floatnavball.MACRO_SHOW";
    public static final String ACTION_MACRO_CTL = "top.saymzx.floatnavball.MACRO_CTL";
    public static final String ACTION_MACRO_RUN_CONFIRM = "top.saymzx.floatnavball.MACRO_RUN_CONFIRM";
    public static final String EXTRA_MACRO_ID = "macro_id";
    public static final String ACTION_TEMPLATE_CAPTURE_CTL = "top.saymzx.floatnavball.TEMPLATE_CAPTURE_CTL";
    public static final String ACTION_TEMPLATE_TEST_CTL = "top.saymzx.floatnavball.TEMPLATE_TEST_CTL";
    public static final String EXTRA_COND_JSON = "cond_json";
    /** 强制旋转调试入口（仅同包可发）：走 startForceRotate 真实路径，adb 验证换会话用。 */
    public static final String ACTION_FORCE_ROTATE = "top.saymzx.floatnavball.FORCE_ROTATE";
    // 通知栏「重新显示悬浮球」动作：把球重新显示出来（不用回主页）
    public static final String ACTION_SHOW_BALL = "top.saymzx.floatnavball.action.SHOW_BALL";
    // 通知栏「隐藏悬浮球」动作（v292）：球在屏时通知按钮切换为隐藏，一键收回召回点态
    public static final String ACTION_HIDE_BALL = "top.saymzx.floatnavball.action.HIDE_BALL";
    // 定时/Job 兜底拉起用：服务其实还活着时收到它直接忽略，避免重复 showBall
    public static final String ACTION_RESTART_SERVICE = "top.saymzx.floatnavball.action.RESTART_SERVICE";
    private static final int JOB_RESTART_ID = 1001;
    public static final String EXTRA_PREVIEW_KIND = "preview_kind";

    // 拖滑条时的真实元素预览：临时把已有元素显示到原位并设为非触摸，松手恢复
    private boolean previewMode = false;
    private String previewKind;
    private int ballStateBeforePreview = -1;       // -1=无快照
    private final Handler previewHideHandler = new Handler(Looper.getMainLooper());
    private final Runnable previewHideRunnable = () -> endPreview();

    // #4 侧面板截屏快键长按录屏：录屏中图标引用 + 长按计时/触发标记
    private android.widget.ImageView recordQuickIcon;   // 当前录屏对应的截屏快键图标
    private final Handler recordUiHandler = new Handler(Looper.getMainLooper());
    private Runnable recordLongPressRunnable;           // 长按 500ms 触发
    private boolean recordLongPressFired = false;       // 本次按下是否已触发长按（防松手又截屏）
    private boolean recordStopGreen = false;            // 正处于「已保存」绿色提示期，忽略点击

    // 截屏时临时隐藏悬浮球，避免被截进去；2 秒后恢复（保留位置/状态）
    private final Handler screenshotHandler = new Handler(Looper.getMainLooper());
    private boolean screenshotBallHidden = false;

    private WindowManager.LayoutParams menuParams;
    private WindowManager.LayoutParams panelParams;
    private FrameLayout.LayoutParams panelStripLp;

    private NavBallView ballView;
    private WindowManager.LayoutParams ballParams;
    private boolean ballAttached = false;

    private RecallDotView recallDotView;
    private WindowManager.LayoutParams recallParams;
    private boolean recallAttached = false;

    private FrameLayout menuContainer;
    private FrameLayout menuClosingContainer; // 正在播退场动画、待移除的菜单窗口（截屏时强制清掉）
    private LinearLayout menuPanel;
    private GradientDrawable menuBg;
    private int menuFgColor = 0xFFEDEDF2;   // 菜单前景色（文字/图标），随配色反转
    private int menuPressColor = 0x22FFFFFF; // 按压高亮底色，随配色反转
    private final List<TextView> menuLabelViews = new ArrayList<>();
    private final List<ImageView> menuIconViews = new ArrayList<>();
    private boolean menuOpen = false;

    // 球状态
    private static final int STATE_NORMAL = 0;   // 完全可见
    private static final int STATE_EDGE = 1;     // 边缘半隐藏
    private static final int STATE_HIDDEN = 2;   // 彻底隐藏（召回点）
    private int ballState = STATE_NORMAL;
    private int edgeSide = 0; // -1 左, 1 右

    /** 球显示/隐藏代次令牌：每次 showBall 递增，使旧的淡出动画回调失效（防召回竞态）。 */
    private int ballGeneration = 0;

    private float ballSizePx;
    private float normalAlpha;
    private int screenW, screenH;
    private int touchSlop;

    // 拖拽跟踪
    private boolean dragging = false;
    private float downRawX, downRawY;
    private float startBallX, startBallY;
    private float curBallX, curBallY;
    private float lastMoveX, lastMoveY;   // 上一帧渲染坐标（算速度）
    private long lastMoveTime;            // 上一帧时间戳
    private float velX, velY;             // 松手速度 px/s
    private final Handler flingHandler = new Handler(Looper.getMainLooper());
    private boolean flinging = false;
    // #18 改良：用 Choreographer 把惯性/吸附动画对齐 vsync，帧间隔用真实时间戳。
    // motionToken 作为代次令牌：启动新动画或取消时递增，旧帧回调发现 token 不符即停止，
    // 比 removeCallbacks 更可靠（Choreographer 回调无法精确按 Runnable 移除）。
    private final Choreographer choreographer = Choreographer.getInstance();
    private int motionToken = 0;
    private long lastFlingFrameNanos = 0L;   // 惯性上一帧时间戳
    private long flingStartNanos = 0L;       // 吸附动画起始时间戳
    private boolean snapAnimating = false;   // 吸附动画进行中
    private final Handler menuHandler = new Handler(Looper.getMainLooper());

    // #8 底部隐形触摸带：球隐藏时全宽可点/上滑召回，不依赖找那个小圆点
    private View recallStrip;
    private WindowManager.LayoutParams recallStripParams;
    private boolean recallStripAttached = false;
    private static final float RECALL_STRIP_H_DP = 16f;   // 贴底细带，只占系统手势区那一小条
    private static final float RECALL_SWIPE_DP = 24f;     // 上滑超过这个距离才算召回（单纯点按不召回）

    // 长按悬浮球：打开应用主界面（菜单模式）
    private final Handler longPressHandler = new Handler(Looper.getMainLooper());
    private final Runnable longPressRunnable = this::openMainActivity;
    private boolean longPressShown = false;

    // ---- 手势模式（虚拟摇杆）----
    // 蓄力时长改为读取 Prefs.getHoldDurationMs()，支持自定义
    private static final float GESTURE_DEADZONE_DP = 18f; // 判定滑动方向的最小位移
    private final Handler holdHandler = new Handler(Looper.getMainLooper());
    private final Runnable holdRunnable = this::onHoldReady;
    private ValueAnimator holdAnim;                        // 蓄力进度弧动画
    private boolean gestureMode = false;                   // 当前是否手势模式（按下时快照）
    private boolean holdInProgress = false;                // 正在蓄力（未就绪）
    private boolean gestureArmed = false;                  // 已进入摇杆态
    private float gestureBaseX, gestureBaseY;              // 摇杆底盘中心（原球中心，渲染坐标）
    private boolean gestureFired = false;                  // 本次手势是否已触发动作
    private int snappedDir = -1;                           // 当前吸附方向（-1=无），用于换方向时轻震动
    // 摇杆画圈取消：累计旋转角度（顺逆都算），≥360° 且回中心→红叉提示，松手取消
    private float joystickSpinAccum = 0f;
    private float joystickLastAngle = 0f;
    private boolean joystickHasAngle = false;
    private boolean joystickSpinDone = false;
    private boolean doubleTapPending = false;              // 双击判定：等待第二击
    private final Handler doubleTapHandler = new Handler(Looper.getMainLooper());
    private final Runnable doubleTapTimeout = () -> {
        doubleTapPending = false;
        // 250ms 内没有第二击 => 判定为单击；若单击绑定了动作则执行
        String binding = Prefs.getGestureAction(this, Prefs.KEY_GESTURE_SINGLE);
        showTapActionIcon(binding);
        runAction(binding);
    };

    /** 单击/双击触发后，球上短暂显示该动作的图标，900ms 后恢复三横。 */
    private void showTapActionIcon(String binding) {
        if (ballView == null) return;
        String actionId = ActionRegistry.actionIdOf(binding);
        ActionRegistry.Action action = ActionRegistry.find(actionId);
        ballView.showTempIcon(action != null ? action.iconKey : null, 900);
    }

    // 独立摇杆层：全屏透明窗口，绘制底盘+可偏移小球，避免改动球窗口尺寸导致的偏移
    private top.saymzx.floatnavball.view.JoystickView joystickView;
    private WindowManager.LayoutParams joystickParams;
    private boolean joystickAttached = false;

    // 自动回睡：召回/落点在底部附近且 2s 无交互 → 重新隐藏
    private static final long AUTO_HIDE_DELAY_MS = 2000L;
    private final Handler autoHideHandler = new Handler(Looper.getMainLooper());
    private final Runnable autoHideRunnable = this::autoHideNow;

    // ---- #29 甩动召唤球 ----
    private SensorManager sensorManager;
    private Sensor shakeSensor;
    private Sensor backSensor;                         // 翻转换边：加速度计三轴
    private boolean shakeSensorRegistered = false;
    private long lastShakeTimeMs = 0L;                 // 触发冷却
    private static final long SHAKE_COOLDOWN_MS = 1000L;
    private int shakeMotionToken = 0;                  // 甩动抛球动画代次
    private boolean shakeThrowing = false;             // 甩动抛球进行中
    private long lastShakeEdgeVibrateMs = 0L;          // 上次撞边震动时间（防贴边连震）
    private int shakePhase = 0;                        // 0=自由乱弹 1=收敛到目标
    private long shakePhaseStartMs = 0L;               // 自由弹阶段起始时间
    private float shakeGoalX, shakeGoalY;              // 收敛目标（像素）
    private long lastBackTapMs = 0L;                   // 翻转换边：上次冲击时间
    private long lastBackSwapMs = 0L;                  // 翻转换边：上次换边时间（冷却）
    private float backGravityBase = 9.8f;             // 加速度模基线（≈9.8 恒定）
    private float backGzBase = 9.8f;                  // 重力 Z 分量基线：判姿态（背面朝天≈-9.8）
    private boolean backPulseActive = false;          // 是否正在一次冲击脉冲中
    private long backPulseStartMs = 0L;               // 脉冲起始
    private float backPulsePeak = 0f;                 // 脉冲峰值偏离
    private float backPulseMinAz = 9.8f;              // 脉冲期间观测到的最小 Z（判姿态：背面朝天为负）
    private boolean faceDownLocked = false;           // 姿态翻转：已翻到背面朝天，等翻回来才解锁

    // ---------------------------------------------------------------- #35 体感移动（先拿平，再慢倾斜）
    private static final float TILT_LEVEL_TOL = 5f;        // 判定"拿平"的容差（度，相对校准基准）
    private static final long TILT_LEVEL_HOLD_MS = 400L;   // 保持拿平多久进入就绪
    private static final float TILT_START_ANGLE = 7f;      // 开始移动的角度
    private static final float TILT_MAX_ANGLE = 25f;       // 超过此角度判定误触，不动
    private static final float TILT_MAX_RATE = 90f;        // 角速度上限（度/秒），超过判定太猛

    // 持续模式：传感器回调更新目标速度，Choreographer 帧循环平滑推进
    private boolean tiltContinuous = false;
    private int tiltContinuousToken = 0;
    private float tiltContVelX = 0f, tiltContVelY = 0f;     // 当前速度（平滑逼近目标）
    private float tiltTargetVelX = 0f, tiltTargetVelY = 0f; // 目标速度（传感器给定）
    private long tiltContLastNanos = 0L;
    private boolean tiltEdgeTouching = false;               // 是否已贴边（防贴边连震）

    private Sensor tiltSensor;
    private boolean tiltSensorRegistered = false;
    private final SensorEventListener tiltListener = new SensorEventListener() {
        @Override public void onSensorChanged(SensorEvent e) { onTiltSensor(e); }
        @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }
    };
    private final float[] tiltRotMatrix = new float[9];
    private final float[] tiltOrientation = new float[3];
    private boolean tiltArmed = false;          // 已拿平并就绪，可推一次
    private long tiltStableSinceMs = 0L;        // 开始保持拿平的时间
    private long tiltLastSampleMs = 0L;         // 上一帧采样时间（算角速度）
    private float tiltLastPitch = 0f, tiltLastRoll = 0f;
    private long lastFlingEdgeVibrateMs = 0L;   // 主球惯性撞边防连震

    private final SensorEventListener shakeListener = new SensorEventListener() {
        @Override public void onSensorChanged(SensorEvent e) {
            onShakeSensor(e);
        }
        @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }
    };

    // 触摸坐标 -> 渲染坐标 的映射（应对外接屏 wm size override 造成的坐标空间错位）
    private float touchScaleX = 1f, touchScaleY = 1f;
    private float touchOffX = 0f, touchOffY = 0f;
    // 校准来源：触摸设备轴范围（-1 表示未检测到）
    private float calibXMin = -1, calibXMax = -1, calibYMin = -1, calibYMax = -1;

    private SharedPreferences prefs;
    private SharedPreferences.OnSharedPreferenceChangeListener selfListener;

    // 真正安装/卸载应用时使应用列表缓存失效（不监听 PACKAGE_CHANGED——它在手机上过于敏感，
    // 会频繁误伤缓存；App 更新产生的 REMOVED+ADDED 用 EXTRA_REPLACING 过滤掉）
    private boolean packageReceiverRegistered = false;
    private final BroadcastReceiver packageReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            String action = intent.getAction();
            if (!Intent.ACTION_PACKAGE_ADDED.equals(action)
                    && !Intent.ACTION_PACKAGE_REMOVED.equals(action)) return;
            boolean replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false);
            if (replacing) return; // 更新（卸载旧+装新）不算真正增删，缓存仍有效
            AppListCache.invalidate(context);
        }
    };

    // 熄屏/亮屏门控：体感移动、甩动召唤、翻转换边只在屏幕点亮时工作。
    // 熄屏时若不停掉，传感器不再回调后目标速度没人清零，解锁后帧循环会按旧方向把球推到屏幕边缘。
    private boolean screenStateRegistered = false;
    private final BroadcastReceiver screenStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) onScreenOff();
            // ACTION_SCREEN_ON 不用特别处理：体感移动被重置为未就绪，要重新"拿平"才会再次工作
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        installCrashLogger();
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        prefs = Prefs.get(this);
        selfListener = this;
        touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        updateScreenSize();
        lastDensity = getResources().getDisplayMetrics().density;
        lastScreenW = screenW;
        lastScreenH = screenH;
        createNotificationChannel();
        registerPackageReceiver();
        registerScreenStateReceiver();
        displayPollHandler.postDelayed(displayPollRunnable, DISPLAY_POLL_MS);
        try {
            displayManager = (DisplayManager) getSystemService(DISPLAY_SERVICE);
            if (displayManager != null) {
                displayManager.registerDisplayListener(displayListener, new Handler(Looper.getMainLooper()));
            }
        } catch (Throwable ignored) {
        }
    }

    /** 诊断用：把未捕获异常的完整堆栈存下，下次打开 App 弹窗显示，便于定位真机专有崩溃。 */
    private void installCrashLogger() {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, ex) -> {
            try {
                java.io.StringWriter sw = new java.io.StringWriter();
                java.io.PrintWriter pw = new java.io.PrintWriter(sw);
                ex.printStackTrace(pw);
                pw.flush();
                Prefs.saveCrashLog(this, sw.toString());
            } catch (Throwable ignored) { }
            if (prev != null) prev.uncaughtException(thread, ex);
            else { android.os.Process.killProcess(android.os.Process.myPid()); System.exit(1); }
        });
    }

    private void registerPackageReceiver() {
        if (packageReceiverRegistered) return;
        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_PACKAGE_ADDED);
            filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
            filter.addDataScheme("package");
            registerReceiver(packageReceiver, filter);
            packageReceiverRegistered = true;
        } catch (Throwable ignored) {
            packageReceiverRegistered = false;
        }
    }

    private void unregisterPackageReceiver() {
        if (!packageReceiverRegistered) return;
        try {
            unregisterReceiver(packageReceiver);
        } catch (Throwable ignored) {
        }
        packageReceiverRegistered = false;
    }

    private void registerScreenStateReceiver() {
        try {
            if (!screenStateRegistered) {
                IntentFilter filter = new IntentFilter();
                filter.addAction(Intent.ACTION_SCREEN_OFF);
                filter.addAction(Intent.ACTION_SCREEN_ON);
                registerReceiver(screenStateReceiver, filter);
                screenStateRegistered = true;
            }
        } catch (Throwable ignored) {
            screenStateRegistered = false;
        }
        // 服务可能在熄屏状态下才被拉起：先同步一次当前屏幕状态
        if (!isScreenInteractive()) onScreenOff();
    }

    private void unregisterScreenStateReceiver() {
        if (!screenStateRegistered) return;
        try {
            unregisterReceiver(screenStateReceiver);
        } catch (Throwable ignored) {
        }
        screenStateRegistered = false;
    }

    /** 屏幕是否点亮可交互（熄屏、AOD 时为 false）。 */
    private boolean isScreenInteractive() {
        try {
            android.os.PowerManager pm =
                    (android.os.PowerManager) getSystemService(POWER_SERVICE);
            return pm == null || pm.isInteractive();
        } catch (Throwable t) {
            return true;
        }
    }

    /**
     * 熄屏：停掉体感移动/甩动/惯性动画，清空速度与就绪状态。
     * 不这么做的话，熄屏后传感器不再回调，没有传感器事件把目标速度归零，
     * 解锁后帧循环会按熄屏前的倾斜方向继续把球推走（曾表现为球跑到顶部/状态栏）。
     */
    private void onScreenOff() {
        try {
            if (tiltContinuous) stopTiltContinuous();
            tiltArmed = false;
            tiltStableSinceMs = 0L;
            tiltLastSampleMs = 0L;
            tiltTargetVelX = 0f;
            tiltTargetVelY = 0f;
            tiltContVelX = 0f;
            tiltContVelY = 0f;
            tiltEdgeTouching = false;
            cancelShake();
            cancelGesture(); // v292：熄屏同拆摇杆层，防残影层留屏
            faceDownLocked = false;
            faceDownFrameCount = 0;
            backGzBase = 9.8f;
            if (flinging || snapAnimating) cancelMotion();
            if (ballAttached) saveBallPositionRel();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        boolean wasRunning = running;
        running = true;
        // v292 自愈：本进程不在手势态却还挂着摇杆层 = 漏拆的残影层，当场拆掉
        if (!gestureArmed && joystickAttached) restoreBallWindowFromJoystick();

        // 每一次 startForegroundService 投递都必须在超时窗内跟一次 startForeground，
        // 否则系统抛 ForegroundServiceDidNotStartInTimeException 崩应用。下面的早退分支
        // （服务活着时 RESTART/SHOW_BALL 只 showBall 就 return）会跳过原来的 startForeground，
        // 所以把它提到 onStartCommand 最顶：所有路径（含早退）都满足超时窗。幂等，重复调用无害。
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, buildNotification(),
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIF_ID, buildNotification());
            }
        } catch (Throwable t) {
            android.util.Log.e("FloatBallService", "startForeground failed", t);
        }

        // 设置页滑条拖动时：把真实元素显示到原位（非触摸），松手恢复
        if (intent != null && ACTION_PREVIEW_SHOW.equals(intent.getAction())) {
            String kind = intent.getStringExtra(EXTRA_PREVIEW_KIND);
            if (kind != null) startPreview(kind);
            return START_STICKY;
        }
        if (intent != null && ACTION_PREVIEW_HIDE.equals(intent.getAction())) {
            previewHideHandler.removeCallbacks(previewHideRunnable);
            previewHideHandler.postDelayed(previewHideRunnable, 600);
            return START_STICKY;
        }
        if (intent != null && ACTION_PREVIEW_REFRESH.equals(intent.getAction())) {
            String kind = intent.getStringExtra(EXTRA_PREVIEW_KIND);
            refreshPreview(kind);
            return START_STICKY;
        }
        // v155 修：分支误嵌进 REFRESH_ICONS 块内致永不可达（v154 日志实锤），提为平行分支
        if (intent != null && ACTION_BALL_SHADOW_REFRESH.equals(intent.getAction())) {
            android.util.Log.i("FNBDBG", "onStartCommand BALL_SHADOW_REFRESH");
            refreshBallShadow(); // v152 外观开关实时生效
            return START_STICKY;
        }
        if (intent != null && ACTION_COMPONENT_SHADOW_REFRESH.equals(intent.getAction())) {
            refreshComponentShadows(); // v156 菜单/面板/召回点/短语弹窗阴影开关实时生效
            return START_STICKY;
        }
        if (intent != null && ACTION_REFRESH_ICONS.equals(intent.getAction())) {
            // 图标风格变了：关掉当前菜单/面板，下次打开即用新图标
            if (menuOpen) removeMenu();
            if (panelOpen) closeSidePanel(false);
            return START_STICKY;
        }
        if (intent != null && ACTION_MACRO_HIDE.equals(intent.getAction())) {
            setMacroBallHidden(true);
            return START_STICKY;
        }
        if (intent != null && ACTION_MACRO_SHOW.equals(intent.getAction())) {
            setMacroBallHidden(false);
            return START_STICKY;
        }
        if (intent != null && ACTION_MACRO_CTL.equals(intent.getAction())) {
            showMacroControl();
            return START_STICKY;
        }
        if (intent != null && ACTION_MACRO_RUN_CONFIRM.equals(intent.getAction())) {
            showMacroRunConfirm(intent.getStringExtra(EXTRA_MACRO_ID)); // v161 运行确认浮窗
            return START_STICKY;
        }
        if (intent != null && ACTION_TEMPLATE_CAPTURE_CTL.equals(intent.getAction())) {
            showTemplateCaptureCtl(); // v176 图像条件截屏控制浮窗
            return START_STICKY;
        }
        if (intent != null && ACTION_TEMPLATE_TEST_CTL.equals(intent.getAction())) {
            showTemplateTestCtl(intent.getStringExtra(EXTRA_COND_JSON)); // v181 试匹配控制浮窗
            return START_STICKY;
        }
        if (intent != null && ACTION_FORCE_ROTATE.equals(intent.getAction())) {
            startForceRotate(intent.getStringExtra(ForceRotateActivity.EXTRA_PKG),
                    intent.getIntExtra(ForceRotateActivity.EXTRA_DEG, 90));
            return START_STICKY;
        }
        if (intent != null && ACTION_SHOW_BALL.equals(intent.getAction())) {
            // 通知栏「重新显示悬浮球」：若功能是开着的，接着走下面的正常启动流程
            // （startForeground + showBall(true)）。这样服务/进程刚被系统重建时也能恢复成前台服务，
            // 而不只是把球画出来却没有前台通知。
            if (!Prefs.isEnabled(this)) return START_STICKY;
        }
        if (intent != null && ACTION_RESTART_SERVICE.equals(intent.getAction())) {
            if (!Prefs.isEnabled(this)) return START_STICKY;
        }
        // 服务其实一直活着（running=true）但划卡片后球看不见：光"跳过后台启动流程"没用，
        // 要当场把球重新显示出来。用 showBall(false) 不走淡入动画，避免动画没跑完球还是 alpha=0。
        if (wasRunning && intent != null && ACTION_HIDE_BALL.equals(intent.getAction())) {
            // 通知「隐藏悬浮球」：服务还活着时球直接回召回点态（v292）
            if (ballState != STATE_HIDDEN) hideBallToRecall();
            return START_STICKY;
        }
        if (wasRunning && intent != null
                && (ACTION_RESTART_SERVICE.equals(intent.getAction())
                        || ACTION_SHOW_BALL.equals(intent.getAction()))) {
            // v292：按当前姿态重挂窗口。只有通知「重新显示悬浮球」(SHOW_BALL) 是明确要弹出；
            // RESTART（划卡兜底等）不能改姿态——否则兜底重挂刷通知的瞬间球同步退出半隐藏/召回点。
            int st = ballState;
            int side = edgeSide;
            showBall(false);
            if (!ACTION_SHOW_BALL.equals(intent.getAction())) applyBootBallState(st, side);
            return START_STICKY;
        }

        if (!Settings.canDrawOverlays(this)) {
            // 无悬浮窗权限：提示后退出（主界面会引导授权）
            Toast.makeText(this, R.string.need_overlay_permission, Toast.LENGTH_LONG).show();
            stopSelf();
            return START_NOT_STICKY;
        }

        prefs.registerOnSharedPreferenceChangeListener(selfListener);

        if (Prefs.isEnabled(this)) {
            // 兜底重启/重新显示这类动作：服务是刚被系统重建的（wasRunning=false），不走淡入动画，
            // 免得进程刚起来又被冻住、alpha 卡在 0 球看不见
            boolean noAnim = intent != null
                    && (ACTION_RESTART_SERVICE.equals(intent.getAction())
                            || ACTION_SHOW_BALL.equals(intent.getAction()));
            // v292：进程被杀重建后先记下杀前球态，球显示出来再恢复那个姿态（半隐藏/召回点）
            int bootState = Prefs.getBallState(this);
            int bootSide = Prefs.getEdgeSide(this);
            // 通知「隐藏悬浮球」拉起的进程：直接以隐藏态启动（球挂上即淡出回召回点）
            if (intent != null && ACTION_HIDE_BALL.equals(intent.getAction())) bootState = STATE_HIDDEN;
            showBall(!noAnim);
            applyBootBallState(bootState, bootSide);
            refreshShakeSensor();
        } else {
            removeBall();
            stopSelf();
        }
        return START_STICKY;
    }

    /**
     * 用户在最近任务里划掉 App 卡片时（ColorOS 等国产 ROM 会连进程一起杀）。
     * 只靠 AlarmManager 在部分 ROM 上会被一起清掉/拦下（实测 ColorOS 划卡片后球没回来），
     * 所以这里叠三层兜底：
     *  ① 当场再 startForegroundService 一次（任务刚被移除，这一下还来得及）；
     *  ② AlarmManager 300ms 后拉起（原方案）；
     *  ③ JobScheduler 作业（系统作业调度，Alarm 被清时还能把服务叫起来）。
     * 另外无障碍服务被系统重新绑定时（NavBallAccessibilityService.onServiceConnected）也会补拉一次。
     * START_STICKY 只在系统内存压力回收后自动重建，管不了这种「用户主动移除任务」。
     */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        tryRestartForeground();
        scheduleAlarmRestart();
        scheduleJobRestart();
        super.onTaskRemoved(rootIntent);
    }

    /** 兜底重启①：当场再拉一次前台服务（服务还在跑时 onStartCommand 走一遍是幂等的）。 */
    private void tryRestartForeground() {
        try {
            if (!Prefs.isEnabled(this) || !Settings.canDrawOverlays(this)) return;
            Intent i = new Intent(this, FloatBallService.class);
            i.setAction(ACTION_RESTART_SERVICE);
            ContextCompat.startForegroundService(this, i);
        } catch (Throwable ignored) {
        }
    }

    /** 兜底重启②：AlarmManager 延时 300ms 重拉服务。 */
    private void scheduleAlarmRestart() {
        try {
            Intent restart = new Intent(getApplicationContext(), FloatBallService.class);
            restart.setAction(ACTION_RESTART_SERVICE);
            PendingIntent pi;
            if (Build.VERSION.SDK_INT >= 26) {
                // Android 8+ 后台不允许 startService（服务会被拒），而 onStartCommand 里马上会
                // startForeground，所以用 getForegroundService 拉起。
                pi = PendingIntent.getForegroundService(getApplicationContext(), 0, restart,
                        PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE);
            } else {
                pi = PendingIntent.getService(getApplicationContext(), 0, restart,
                        PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE);
            }
            android.app.AlarmManager am =
                    (android.app.AlarmManager) getSystemService(ALARM_SERVICE);
            if (am != null) {
                am.set(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        android.os.SystemClock.elapsedRealtime() + 300L, pi);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 兜底重启③：JobScheduler 作业，Alarm 被 ROM 清掉/拦截时还能由系统把服务叫起来。 */
    private void scheduleJobRestart() {
        try {
            android.app.job.JobScheduler js =
                    (android.app.job.JobScheduler) getSystemService(JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            android.content.ComponentName cn = new android.content.ComponentName(
                    getApplicationContext(), RestartJobService.class);
            android.app.job.JobInfo info = new android.app.job.JobInfo.Builder(JOB_RESTART_ID, cn)
                    .setMinimumLatency(300L)
                    .setOverrideDeadline(3000L)
                    .build();
            js.schedule(info);
        } catch (Throwable ignored) {
        }
    }

    /** JobScheduler 兜底用的 JobService：把悬浮球服务重新拉起来。 */
    public static class RestartJobService extends android.app.job.JobService {
        @Override
        public boolean onStartJob(android.app.job.JobParameters params) {
            try {
                Context ctx = getApplicationContext();
                // 不管服务是不是还活着都发一次：活着时 onStartCommand 会直接 showBall(false) 把球显示出来，
                // 不活着时走完整启动流程。isRunning 曾经为 true 但球不见了，所以不能再"活着就跳过"。
                if (Prefs.isEnabled(ctx) && Settings.canDrawOverlays(ctx)) {
                    Intent i = new Intent(ctx, FloatBallService.class);
                    i.setAction(ACTION_RESTART_SERVICE);
                    ContextCompat.startForegroundService(ctx, i);
                }
            } catch (Throwable ignored) {
            }
            jobFinished(params, false);
            return false;
        }

        @Override
        public boolean onStopJob(android.app.job.JobParameters params) {
            return false;
        }
    }

    @Override
    public void onDestroy() {
        instance = null;
        // 双保险：服务被销毁但功能还开着（不是用户关开关/没权限）→ 过一会儿再拉回来。
        // 用户关开关会先把 Prefs 的 enabled 置 false，停用时这里不会误重启。
        boolean shouldRestart = Prefs.isEnabled(this) && Settings.canDrawOverlays(this);
        running = false;
        hideMacroControl();
        autoHideHandler.removeCallbacks(autoHideRunnable);
        cancelMotion();
        displayPollHandler.removeCallbacks(displayPollRunnable);
        flinging = false;
        holdHandler.removeCallbacks(holdRunnable);
        doubleTapHandler.removeCallbacks(doubleTapTimeout);
        if (holdAnim != null) holdAnim.cancel();
        if (joystickAttached) restoreBallWindowFromJoystick();
        try {
            if (displayManager != null) displayManager.unregisterDisplayListener(displayListener);
        } catch (Throwable ignored) {
        }
        unregisterPackageReceiver();
        unregisterScreenStateReceiver();
        cancelShake();
        if (shakeSensorRegistered) {
            try { if (sensorManager != null) sensorManager.unregisterListener(shakeListener); }
            catch (Throwable ignored) { }
            shakeSensorRegistered = false;
        }
        if (prefs != null && selfListener != null) {
            prefs.unregisterOnSharedPreferenceChangeListener(selfListener);
        }
        previewHideHandler.removeCallbacks(previewHideRunnable);
        if (previewMode) endPreview();
        forceRemoveMenu();
        closeSidePanel(false);
        removeRecallStrip();
        removeRecall();
        removeBall();
        longPressHandler.removeCallbacks(longPressRunnable);
        super.onDestroy();
        if (shouldRestart) {
            // 服务被回收/停掉但用户还开着悬浮球：用同一套延时兜底再拉回来
            scheduleAlarmRestart();
            scheduleJobRestart();
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---------------------------------------------------------------- 拖滑条元素预览

    /** 拖动滑条时把真实元素显示到原位；非触摸，不挡设置页滑条。 */
    private void startPreview(String kind) {
        if (!Settings.canDrawOverlays(this)) return;
        previewHideHandler.removeCallbacks(previewHideRunnable);

        if (!previewMode) {
            previewMode = true;
            ballStateBeforePreview = ballState; // 快照球的可见状态
        }
        previewKind = kind;

        switch (kind) {
            case "ball":
                if (ballState != STATE_NORMAL || !ballAttached) showBall(false);
                setPreviewTouch(ballParams, ballView, true);
                break;
            case "menu":
                if (!menuOpen) openMenu();
                else setPreviewTouch(menuParams, menuContainer, true);
                break;
            case "panel":
            case "panel_scale":
            case "panel_width":
            case "panel_height":
                if (!panelOpen) {
                    panelPreviewBaseScale = Prefs.getPanelScale(this);
                    openSidePanel();
                }
                else setPreviewTouch(panelParams, panelContainer, true);
                break;
            case "recall":
                showRecallDot();
                setPreviewTouch(recallParams, recallDotView, true);
                break;
            case "clip":
                ClipboardPhraseMenu.show(this);
                break;
        }
    }

    /** 拖动滑条值变化时显式重绘预览元素。 */
    private void refreshPreview(String kind) {
        if (kind == null) return;
        switch (kind) {
            case "ball":
                applySizeAndAlpha();
                if (ballAttached) updateBallWindow();
                applyBallColor();
                break;
            case "menu":
                if (menuOpen) applyMenuStyle();
                break;
            case "panel":
            case "panel_scale":
            case "panel_width":
            case "panel_height":
                // #26 尺寸解耦：
                // - 缩放条：对 strip 整体做等比 scale，内部元素跟着一起缩放，所见即所得、不重建不闪。
                // - 宽/长条：只改外框 LayoutParams。
                applyPanelStyle();
                if (panelOpen && strip != null && panelStripLp != null) {
                    if ("panel_scale".equals(kind)) {
                        // 等比缩放：比例 = 当前缩放 / 打开基准；pivot 右缘中点为轴，与真实面板贴右缘居中一致
                        float cur = Prefs.getPanelScale(this);
                        float ratio = cur / panelPreviewBaseScale;
                        strip.setPivotX(strip.getWidth());
                        strip.setPivotY(strip.getHeight() / 2f);
                        strip.setScaleX(ratio);
                        strip.setScaleY(ratio);
                    } else {
                        // 宽/长变化：外框 LayoutParams（先把 scale 复位，避免叠加）
                        strip.setScaleX(1f);
                        strip.setScaleY(1f);
                        int[] sz = panelStripSize();
                        panelStripLp.width = sz[0];
                        panelStripLp.height = sz[1];
                        panelStripLp.leftMargin = screenW - sz[0] - (int) dp(8);
                        panelStripLp.topMargin = sz[2] + (sz[3] - sz[1]) / 2;
                        try { strip.setLayoutParams(panelStripLp); } catch (Throwable ignored) {}
                    }
                }
                break;
            case "recall":
                if (recallAttached) applyRecallStyle(recallDotView);
                break;
            case "clip":
                ClipboardPhraseMenu.refresh(this);
                break;
        }
    }

    /** 松手后恢复：去掉非触摸 flag，关掉为预览而开的菜单/面板，还原球状态。 */
    private void endPreview() {
        if (!previewMode) return;
        previewMode = false;

        setPreviewTouch(ballParams, ballView, false);
        setPreviewTouch(menuParams, menuContainer, false);
        setPreviewTouch(panelParams, panelContainer, false);
        setPreviewTouch(recallParams, recallDotView, false);

        String kind = previewKind;
        // 播放与唤出对称的退场动画，而不是直接消失
        if ("menu".equals(kind)) removeMenu();
        // 面板预览退场带动画（与唤出对称）；openSidePanel 开头会清理正在动画的旧窗口防叠加
        if (kind != null && kind.startsWith("panel")) closeSidePanel(true);
        if ("recall".equals(kind) && ballState == STATE_NORMAL) removeRecall();
        if ("clip".equals(kind)) ClipboardPhraseMenu.close();

        // 球状态还原：预览前是半隐藏/隐藏的，拖完回到原状态
        if (ballStateBeforePreview >= 0 && ballState != ballStateBeforePreview) {
            int prev = ballStateBeforePreview;
            if (prev == STATE_HIDDEN) hideBallToRecall();
            else if (prev == STATE_EDGE) snapToEdge(edgeSide);
        }
        ballStateBeforePreview = -1;
        previewKind = null;
    }

    /**
     * 预览态触摸处理：留空实现。
     * 曾试 FLAG_NOT_TOUCHABLE 想让事件穿透，但本 ROM 会把非触摸悬浮窗整体渲染成半透明，
     * 导致透明度预览不准；因此预览窗口保持正常可触摸、不透明度与手势召出完全一致。
     * 菜单在球侧、面板在右缘，一般不遮挡设置页中间的滑条。
     */
    private void setPreviewTouch(WindowManager.LayoutParams lp, View v, boolean passthrough) {
        // no-op：预览窗口保持与真实元素完全相同的窗口属性
    }

    // ---------------------------------------------------------------- 配置响应

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sp, String key) {
        if (Prefs.KEY_ENABLED.equals(key)) {
            if (Prefs.isEnabled(this)) {
                if (!ballAttached && !Settings.canDrawOverlays(this)) {
                    Toast.makeText(this, R.string.need_overlay_permission, Toast.LENGTH_LONG).show();
                    return;
                }
                showBall(true);
            } else {
                forceRemoveMenu();
                removeRecall();
                removeBall();
            }
        } else if (Prefs.KEY_SIZE_DP.equals(key) || Prefs.KEY_ALPHA.equals(key)
                || Prefs.KEY_EDGE_ALPHA.equals(key)) {
            applySizeAndAlpha();
            if (ballAttached) updateBallWindow();
        } else if (Prefs.KEY_RECALL_SIZE_DP.equals(key) || Prefs.KEY_RECALL_ALPHA.equals(key)
                || Prefs.KEY_RECALL_COLOR.equals(key) || Prefs.KEY_MODE_RECALL.equals(key)
                || Prefs.KEY_IMG_RECALL.equals(key)) {
            if (recallAttached) applyRecallStyle(recallDotView); // 召回点设置实时生效
        } else if (Prefs.KEY_PANEL_COLOR.equals(key) || Prefs.KEY_PANEL_ALPHA.equals(key)
                || Prefs.KEY_MODE_PANEL.equals(key) || Prefs.KEY_IMG_PANEL.equals(key)
                || Prefs.KEY_MASK_PANEL.equals(key) || Prefs.KEY_MASK_COLOR_PANEL.equals(key)) {
            applyPanelStyle(); // 侧面板配色 / 图片实时生效
        } else if (Prefs.KEY_MENU_COLOR.equals(key) || Prefs.KEY_MENU_ALPHA.equals(key)
                || Prefs.KEY_MODE_MENU.equals(key) || Prefs.KEY_IMG_MENU.equals(key)
                || Prefs.KEY_MASK_MENU.equals(key) || Prefs.KEY_MASK_COLOR_MENU.equals(key)) {
            if (menuOpen) applyMenuStyle(); // 菜单配色 / 图片实时生效
        } else if (Prefs.KEY_BALL_COLOR.equals(key) || Prefs.KEY_MODE_BALL.equals(key)
                || Prefs.KEY_IMG_BALL.equals(key) || Prefs.KEY_MASK_BALL.equals(key)
                || Prefs.KEY_MASK_COLOR_BALL.equals(key)) {
            applyBallColor(); // 球体配色 / 图片 / 遮罩实时生效
        } else if (Prefs.KEY_SHAKE_ENABLED.equals(key) || Prefs.KEY_SHAKE_NORMAL.equals(key)
                || Prefs.KEY_SHAKE_EDGE.equals(key) || Prefs.KEY_SHAKE_RECALL.equals(key)
                || Prefs.KEY_SHAKE_MODE.equals(key) || Prefs.KEY_SHAKE_SENSITIVITY.equals(key)
                || Prefs.KEY_SHAKE_ELASTICITY.equals(key) || Prefs.KEY_DOUBLE_TAP_BACK.equals(key)) {
            refreshShakeSensor(); // 甩动/翻转换边设置实时生效
        } else if (Prefs.KEY_TILT_ENABLED.equals(key) || Prefs.KEY_TILT_NORMAL.equals(key)
                || Prefs.KEY_TILT_EDGE.equals(key) || Prefs.KEY_TILT_RECALL.equals(key)
                || Prefs.KEY_TILT_CALIBRATED.equals(key)) {
            stopTiltContinuous(); // 开关变化先停持续移动
            refreshTiltSensor(); // 体感移动设置实时生效
        }
    }

    private void applySizeAndAlpha() {
        ballSizePx = dp(Prefs.getSizeDp(this));
        normalAlpha = Prefs.getAlpha(this);
        if (ballAttached) {
            updateBallWindow(); // 同步新的宽高与位置，View 会按新尺寸自动重绘
            applyBallAlpha();
        }
    }

    // ---------------------------------------------------------------- 悬浮球

    private NavBallView createBallView() {
        NavBallView v = new NavBallView(this);
        v.setShadowRing(Prefs.getBallShadow(this)); // v152：真悬浮球也按开关画阴影
        android.util.Log.i("FNBDBG", "createBallView shadow=" + Prefs.getBallShadow(this));
        v.setOnTouchListener(ballTouchAdapter());
        applyBallColorTo(v);
        return v;
    }

    /** 球体配色实时生效：按黑白灰设置取填充色 + 图标色。 */
    private void applyBallColor() {
        if (ballView != null) applyBallColorTo(ballView);
    }

    private void applyBallColorTo(NavBallView v) {
        int idx = Prefs.effectiveColorIndex(this, Prefs.getBallColorIndex(this));
        int[] colors = Prefs.ballColors(idx);
        v.setBallColors(colors[0], colors[1]);
        v.setMode(Prefs.getBallMode(this));
        v.setImagePath(Prefs.getBallImage(this));
        v.setImageMask(Prefs.getMask(this, Prefs.KEY_MASK_BALL),
                Prefs.getMaskColor(this, Prefs.KEY_MASK_COLOR_BALL) == Prefs.MASK_BLACK);
    }

    /** 球状态转移统一走这里：内存赋值 + 落盘（v292），进程被杀服务重建后才能恢复杀前姿态。 */
    private void setBallState(int state) {
        ballState = state;
        Prefs.setBallState(this, state);
        if (state != STATE_EDGE) Prefs.setEdgeSide(this, 0);
        try {
            // v292：通知按钮随球态切换显示/隐藏，状态转移后重挂前台通知
            startForeground(NOTIF_ID, buildNotification());
        } catch (Throwable ignored) {
        }
    }

    private void showBall(boolean animateIn) {
        if (!Settings.canDrawOverlays(this)) return;
        // v292：唤球顺带拆掉可能漏挂的摇杆残影层（与主人清残影手法同路径）
        if (joystickAttached) cancelGesture();
        // 关键修复：取消淡出/缩放等残留动画，避免它们的 withEndAction 在召回后
        // 又把刚显示的球 remove 掉（曾导致球消失且无法召回）。
        cancelMotion();
        ballGeneration++; // 旧淡出动画的 withEndAction 见到代次变化会放弃移除球
        applySizeAndAlphaValuesOnly();

        if (ballView == null) ballView = createBallView();
        else ballView.animate().cancel(); // 取消该 View 上所有进行中的属性动画

        // 恢复位置（按相对比例 × 当前屏幕尺寸，分辨率变化后位置仍相对一致）
        float[] def = defaultBallPosition();
        float[] pos = Prefs.getLastPosition(this, def[0], def[1], screenW, screenH, ballSizePx);
        curBallX = pos[0];
        curBallY = pos[1];
        setBallState(STATE_NORMAL);
        edgeSide = 0;
        clampPosition();
        if (curBallY < topGuardPx()) {
            curBallY = topGuardPx(); // 恢复位置时也避开顶部带区
        }

        // 幂等：若服务标记已附加、但 View 实际已不在窗口层级（淡出动画的
        // withEndAction 竞态移除），则重建窗口；正常情况沿用 updateViewLayout。
        boolean reallyAttached = ballAttached && ballView.isAttachedToWindow();
        if (!reallyAttached) {
            if (ballAttached) {
                try {
                    windowManager.removeViewImmediate(ballView);
                } catch (Exception ignored) {
                }
            }
            ballParams = buildBallParams();
            float m = shadowMarginPx();
            ballParams.x = (int) (curBallX - m / 2f);
            ballParams.y = (int) (curBallY - m / 2f);
            try {
                windowManager.addView(ballView, ballParams);
                ballAttached = true;
            } catch (Exception ignored) {
                ballAttached = false;
            }
        } else {
            updateBallWindow();
        }

        if (animateIn) {
            // v305：淡入改 ValueAnimator 驱动——ViewPropertyAnimator 在本机新挂视图上
            // 实测不跑帧（alpha 恒 0 = 隐形球元凶），框架 animator 不依赖视图 attach 时序
            ballView.setAlpha(0f);
            final NavBallView fv = ballView;
            final float ftarget = normalAlpha;
            final ValueAnimator fa = ValueAnimator.ofFloat(0f, ftarget);
            fa.setDuration(200);
            fa.addUpdateListener(a -> fv.setAlpha((Float) a.getAnimatedValue()));
            fa.start();
        } else {
            ballView.setAlpha(normalAlpha);
        }
        removeRecall();
        scheduleAutoHideIfNeeded(); // 召回后若停在底部附近，2s 无交互自动回睡
        refreshShakeSensor();
    }

    private void applySizeAndAlphaValuesOnly() {
        ballSizePx = dp(Prefs.getSizeDp(this));
        normalAlpha = Prefs.getAlpha(this);
    }

    private WindowManager.LayoutParams buildBallParams() {
        float m = shadowMarginPx();
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                (int) (ballSizePx + m), (int) (ballSizePx + m),
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        applyFullDisplay(lp);
        return lp;
    }

    /**
     * 让悬浮窗铺满整屏：不被状态栏 / 导航栏 / 挖孔的内嵌边距(inset)限制。
     * 盒子上默认屏的 app 区顶部被吃了 188px inset，不解除的话球永远进不去顶部那条带。
     */
    private void applyFullDisplay(WindowManager.LayoutParams lp) {
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        if (Build.VERSION.SDK_INT >= 30) {
            lp.setFitInsetsTypes(0); // 不贴合任何系统栏 inset
        }
    }

    private void updateBallWindow() {
        if (!ballAttached || ballParams == null) return;
        float m = shadowMarginPx();
        ballParams.width = (int) (ballSizePx + m);
        ballParams.height = (int) (ballSizePx + m);
        // curBallX/Y 语义 = 球左上角；窗扩边距后窗口原点左/上移半边距，球位置不变
        ballParams.x = (int) (curBallX - m / 2f);
        ballParams.y = (int) (curBallY - m / 2f);
        try {
            windowManager.updateViewLayout(ballView, ballParams);
        } catch (Exception ignored) {
        }
    }

    /** v152 阴影边距：开阴影时窗扩 14dp（球径不变，阴影落边距里），关时 0。 */
    private float shadowMarginPx() {
        return Prefs.getBallShadow(this) ? dp(14) : 0f;
    }

    /** v152 外观开关「悬浮球阴影」实时生效：view 阴影态 + 窗尺寸/边距补偿。 */
    public void refreshBallShadow() {
        float m = shadowMarginPx();
        android.util.Log.i("FNBDBG", "refreshBallShadow m=" + m + " attached=" + ballAttached
                + " size=" + ballSizePx + " cur=" + curBallX + "," + curBallY);
        if (ballView != null) ballView.setShadowRing(m > 0);
        if (ballParams != null) {
            ballParams.width = (int) (ballSizePx + m);
            ballParams.height = (int) (ballSizePx + m);
            ballParams.x = (int) (curBallX - m / 2f);
            ballParams.y = (int) (curBallY - m / 2f);
            if (ballAttached) {
                try {
                    windowManager.updateViewLayout(ballView, ballParams);
                } catch (Exception ignored) {
                }
            }
        }
    }

    /** v156 组件阴影开关统一实时生效：菜单/侧面板/召回点/短语弹窗 + 球。 */
    public void refreshComponentShadows() {
        android.util.Log.i("FNBDBG", "refreshComponentShadows");
        if (menuOpen && menuPanel != null) {
            menuPanel.setElevation(Prefs.getBoolPref(this, Prefs.KEY_MENU_SHADOW) ? dp(8) : 0);
        }
        if (strip != null && panelOpen) {
            // v290：阴影再重一档要悬浮感
            strip.setElevation(Prefs.getBoolPref(this, Prefs.KEY_PANEL_SHADOW) ? dp(20) : 0);
        }
        if (recallDotView != null) {
            recallDotView.setShadowElevation(Prefs.getBoolPref(this, Prefs.KEY_RECALL_SHADOW));
        }
        ClipboardPhraseMenu.refreshShadow(this);
        refreshBallShadow();
    }

    private void removeBallViewOnly() {
        if (ballAttached && ballView != null) {
            try {
                windowManager.removeViewImmediate(ballView);
            } catch (Exception ignored) {
            }
            ballAttached = false;
        }
    }

    private void removeBall() {
        removeBallViewOnly();
        ballView = null;
        ballParams = null;
    }

    /** 按相对比例保存球位置（分辨率变化后可还原）。 */
    private void saveBallPositionRel() {
        Prefs.savePosition(this, curBallX, curBallY, screenW, screenH, ballSizePx);
    }

    private int[] currentBallPos() {
        return new int[]{(int) curBallX, (int) curBallY};
    }

    private float[] defaultBallPosition() {
        // 默认：右侧、垂直居上 1/3
        return new float[]{screenW - ballSizePx - dp(12), screenH * 0.33f};
    }

    private void clampPosition() {
        float maxX = screenW - ballSizePx;
        float maxY = screenH - ballSizePx;
        // 边缘半隐藏允许部分越界，由 snapToEdge 处理；普通拖拽限制在屏内
        if (ballState == STATE_NORMAL) {
            curBallX = Math.max(0, Math.min(curBallX, maxX));
            curBallY = Math.max(0, Math.min(curBallY, maxY));
        }
    }

    private void applyBallAlpha() {
        if (ballView == null) return;
        // v292：半隐藏透明度独立设置（Prefs），不再跟球透明度乘系数
        float target = (ballState == STATE_EDGE) ? Prefs.getEdgeAlpha(this) : normalAlpha;
        ballView.setAlpha(target);
    }

    // ---------------------------------------------------------------- 触摸交互

    private View.OnTouchListener ballTouchAdapter() {
        return new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        cancelMotion();
                        dragging = false;
                        longPressShown = false;
                        autoHideHandler.removeCallbacks(autoHideRunnable); // 有交互，取消回睡
                        downRawX = mapTouchX(event.getRawX());
                        downRawY = mapTouchY(event.getRawY());
                        startBallX = curBallX;
                        startBallY = curBallY;
                        lastMoveX = downRawX;
                        lastMoveY = downRawY;
                        lastMoveTime = event.getEventTime();
                        velX = 0f;
                        velY = 0f;
                        v.setPressed(true);
                        gestureMode = Prefs.getNavMode(FloatBallService.this) == Prefs.NAV_MODE_GESTURE;
                        // 手势模式不跑 0.94 缩放：该动画的 pivot 会在窗口扩大时造成摇杆偏移
                        if (!gestureMode) {
                            v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(80).start();
                        }
                        cancelGesture(); // 清理上一次可能残留的状态
                        if (gestureMode) {
                            // 手势模式：启动蓄力进度弧 + 定时进入摇杆态
                            long holdMs = Prefs.getHoldDurationMs(FloatBallService.this);
                            holdInProgress = true;
                            holdHandler.postDelayed(holdRunnable, holdMs);
                            if (holdAnim != null) holdAnim.cancel();
                            holdAnim = ValueAnimator.ofFloat(0f, 1f);
                            holdAnim.setDuration(holdMs);
                            final NavBallView nbv = (NavBallView) v;
                            holdAnim.addUpdateListener(a -> {
                                if (holdInProgress) nbv.setHoldProgress((Float) a.getAnimatedValue());
                            });
                            holdAnim.start();
                        } else {
                            longPressHandler.postDelayed(longPressRunnable, 700); // 菜单模式：长按开主界面
                        }
                        return true;

                    case MotionEvent.ACTION_MOVE: {
                        float dx = mapTouchX(event.getRawX()) - downRawX;
                        float dy = mapTouchY(event.getRawY()) - downRawY;

                        // 摇杆态：摇杆头跟随手指，不走拖拽
                        if (gestureArmed) {
                            updateJoystick(dx, dy);
                            return true;
                        }

                        // 蓄力中（手势模式未就绪）：移动超过 slop 则取消蓄力，转普通拖拽
                        if (holdInProgress && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                            cancelGesture();
                        }

                        if (!dragging && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                            dragging = true;
                            stopTiltContinuous(); // 手动拖拽打断体感持续移动
                            longPressHandler.removeCallbacks(longPressRunnable);
                            if (menuOpen) removeMenu();
                        }
                        if (dragging) {
                            curBallX = startBallX + dx;
                            curBallY = startBallY + dy;
                            curBallX = Math.max(-ballSizePx * 0.7f,
                                    Math.min(curBallX, screenW - ballSizePx * 0.3f));
                            curBallY = Math.max(0, Math.min(curBallY, screenH - ballSizePx));
                            long now = event.getEventTime();
                            float dt = (now - lastMoveTime) / 1000f;
                            if (dt > 0f) {
                                float instVx = (mapTouchX(event.getRawX()) - lastMoveX) / dt;
                                float instVy = (mapTouchY(event.getRawY()) - lastMoveY) / dt;
                                velX = velX * 0.6f + instVx * 0.4f;
                                velY = velY * 0.6f + instVy * 0.4f;
                            }
                            lastMoveX = mapTouchX(event.getRawX());
                            lastMoveY = mapTouchY(event.getRawY());
                            lastMoveTime = now;
                            setBallState(STATE_NORMAL);
                            updateBallWindow();
                            applyBallAlpha();
                        }
                        return true;
                    }

                    case MotionEvent.ACTION_UP: {
                        longPressHandler.removeCallbacks(longPressRunnable);
                        v.setPressed(false);
                        v.animate().scaleX(1f).scaleY(1f).setDuration(140)
                                .setInterpolator(new OvershootInterpolator(1.2f)).start();

                        if (gestureArmed) {
                            // 摇杆态松手：按偏移方向触发手势
                            float dx = mapTouchX(event.getRawX()) - downRawX;
                            float dy = mapTouchY(event.getRawY()) - downRawY;
                            float dead = dp(GESTURE_DEADZONE_DP);
                            boolean atCenter = Math.max(Math.abs(dx), Math.abs(dy)) < dead;
                            if (joystickSpinDone && atCenter) {
                                // 画满一圈并回到中心松手 = 取消本次操作
                                playTapFeedback(); // 取消的确认反馈
                            } else {
                                fireGesture(dx, dy);
                            }
                            cancelGesture(); // 收起摇杆、窗口复原
                            gestureMode = false;
                            // ACTION_DOWN 取消过回睡；摇杆松手后也要重新排程，
                            // 否则球停在底部时不会自动变召回点（手势模式主推路径）
                            scheduleAutoHideIfNeeded();
                            return true;
                        }
                        // 蓄力未完成就松手：取消蓄力，当作普通点击/拖拽
                        if (holdInProgress) cancelGesture();

                        boolean wasDragging = dragging;
                        dragging = false;
                        if (longPressShown) {
                            // 长按打开主界面后松手
                        } else if (!wasDragging) {
                            handleBallTap();
                        } else {
                            handleBallDrop();
                        }
                        // 统一兜底：ACTION_DOWN 取消过回睡，任何松手都重新评估；
                        // 球停在底部且无后续交互时，2s 后自动变召回点。
                        scheduleAutoHideIfNeeded();
                        gestureMode = false;
                        return true;
                    }

                    case MotionEvent.ACTION_CANCEL:
                        longPressHandler.removeCallbacks(longPressRunnable);
                        v.setPressed(false);
                        v.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
                        cancelMotion();
                        cancelGesture();
                        gestureMode = false;
                        return true;
                }
                return false;
            }
        };
    }

    /** ActionRegistry 应用内动作的宿主实现。 */
    @Override
    public void openAppSettings() {
        openMainActivity();
    }

    @Override
    public void openSystemSettings() {
        launchSystemSettings();
    }

    @Override
    public void openBallMenu() {
        if (!menuOpen) openMenu();
    }

    /** 统一动作执行入口：把动作 ID 交给动作库分派。 */
    private void runAction(String actionId) {
        ActionRegistry.run(this, actionId, this::performGlobalNav);
    }

    /** 长按悬浮球 0.7s / 右滑手势：打开本软件——优先原样置顶回上次停留的页面。 */
    private void openMainActivity() {
        if (dragging) return;
        longPressShown = true;
        // v198：先查自己任务的顶页面原样置顶（在录制页就回录制页，不回主页重置）；
        // 没有任务才退回打开主页
        if (resumeOwnTaskTop()) return;
        try {
            Intent i = new Intent(this, MainActivity.class);
            // v197：SINGLE_TOP 主页在顶就复用；REORDER_TO_FRONT 主页埋在栈里时提到顶且不清栈
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            startActivity(i);
        } catch (Throwable ignored) {
        }
    }

    /** v198：把本应用自己任务的顶 Activity 拉回前台（SINGLE_TOP 复用顶实例，滚动状态不丢）。
     *  Android 10+ getRunningTasks 只返回调用者自己的任务，正好够用；查不到回 false 走主页兜底。 */
    private boolean resumeOwnTaskTop() {
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am == null) return false;
            String pkg = getPackageName();
            java.util.List<android.app.ActivityManager.RunningTaskInfo> tasks = am.getRunningTasks(5);
            if (tasks == null) return false;
            for (android.app.ActivityManager.RunningTaskInfo t : tasks) {
                if (t.topActivity != null && pkg.equals(t.topActivity.getPackageName())) {
                    Intent i = new Intent();
                    i.setComponent(t.topActivity);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    startActivity(i);
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    // ---------------------------------------------------------------- 手势模式核心

    /** 蓄力完成：进入摇杆态。扩大窗口、显示大底盘、震动。 */
    private void onHoldReady() {
        if (!holdInProgress || dragging) return;
        holdInProgress = false;
        gestureArmed = true;
        gestureFired = false;
        snappedDir = -1;
        joystickSpinAccum = 0f;
        joystickLastAngle = 0f;
        joystickHasAngle = false;
        joystickSpinDone = false;
        gestureBaseX = curBallX;
        gestureBaseY = curBallY;
        if (holdAnim != null) holdAnim.cancel();
        if (ballView != null) ballView.setHoldProgress(0f);
        // 球本体隐藏（绘制交给独立摇杆层），窗口尺寸/位置完全不动
        if (ballView != null) {
            ballView.animate().cancel();
            ballView.setScaleX(1f);
            ballView.setScaleY(1f);
            ballView.setAlpha(0f);
        }
        showJoystickLayer();
        vibrate(20);
    }

    /** 添加全屏摇杆层：底盘画在球中心（屏幕坐标），原地淡入。球窗口不改动。 */
    private void showJoystickLayer() {
        if (joystickAttached) return;
        joystickView = new top.saymzx.floatnavball.view.JoystickView(this);
        int[] colors = Prefs.ballColors(Prefs.effectiveColorIndex(this, Prefs.getBallColorIndex(this)));
        joystickView.setColors(colors[0], colors[1]);
        // 摇杆头外观与球本体一致：纯色 / 自定义背景图 + 遮罩
        joystickView.setAppearance(
                Prefs.getBallMode(this),
                Prefs.getBallImage(this),
                Prefs.getMask(this, Prefs.KEY_MASK_BALL),
                Prefs.getMaskColor(this, Prefs.KEY_MASK_COLOR_BALL) == Prefs.MASK_BLACK);
        // 底盘中心 = 球中心（屏幕渲染坐标）
        float centerX = gestureBaseX + ballSizePx / 2f;
        float centerY = gestureBaseY + ballSizePx / 2f;
        float baseR = ballSizePx * 0.75f; // 底盘比球略大
        joystickView.setBase(centerX, centerY, baseR);
        joystickView.setAppear(0f);
        // 初始（摇杆头在中间）：显示"不滑松手"绑的动作图标
        joystickView.setActionIcon(actionIconKeyForDir(GESTURE_HOME), actionPkgForDir(GESTURE_HOME));

        joystickParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        joystickParams.gravity = Gravity.TOP | Gravity.START;
        joystickParams.x = 0;
        joystickParams.y = 0;
        applyFullDisplay(joystickParams);
        try {
            windowManager.addView(joystickView, joystickParams);
            joystickAttached = true;
        } catch (Exception ignored) {
            joystickAttached = false;
        }
        // 原地淡入 + 底盘放大
        ValueAnimator appearAnim = ValueAnimator.ofFloat(0f, 1f);
        appearAnim.setDuration(140);
        final top.saymzx.floatnavball.view.JoystickView jv = joystickView;
        appearAnim.addUpdateListener(a -> jv.setAppear((Float) a.getAnimatedValue()));
        appearAnim.start();
    }

    /** 移除摇杆层，恢复球本体显示（窗口尺寸/位置从未改变）。 */
    private void restoreBallWindowFromJoystick() {
        if (joystickAttached && joystickView != null) {
            try {
                windowManager.removeViewImmediate(joystickView);
            } catch (Exception ignored) {
            }
        }
        joystickAttached = false;
        joystickView = null;
        joystickParams = null;
        if (ballView != null) {
            ballView.animate().cancel();
            ballView.setScaleX(1f);
            ballView.setScaleY(1f);
            ballView.setAlpha(normalAlpha);
        }
    }

    /** 摇杆态：更新摇杆头偏移（相对球中心）。默认自由跟随；仅当非常接近垂直方向
     *  （±5° 内）时才轻微吸附到该轴，进入/切换吸附方向时震动一次。返回是否超过阈值。 */
    private static final float SNAP_COS = 0.99619f; // cos(5°)：离垂直方向 5° 内才算吸附
    private boolean updateJoystick(float dx, float dy) {
        float maxKnob = ballSizePx * 1.25f; // 摇杆头可偏移范围（底盘半径内）
        float dead = dp(GESTURE_DEADZONE_DP);
        float nx = dx, ny = dy;
        float len = (float) Math.hypot(nx, ny);
        if (len > maxKnob && len > 0f) {
            nx = nx / len * maxKnob;
            ny = ny / len * maxKnob;
        }

        boolean pastDead = Math.max(Math.abs(dx), Math.abs(dy)) >= dead;

        // 画圈追踪：只有手指离中心够远（超过死区）才累计角度，避免中心抖动乱算
        if (len > dead) {
            float angle = (float) Math.atan2(dy, dx); // -π..π
            if (joystickHasAngle) {
                float diff = angle - joystickLastAngle;
                // 归一化到 -π..π，处理 ±180° 跨越
                while (diff > Math.PI) diff -= 2 * Math.PI;
                while (diff < -Math.PI) diff += 2 * Math.PI;
                joystickSpinAccum += Math.abs(diff); // 顺逆都算
                if (joystickSpinAccum >= 2 * Math.PI) joystickSpinDone = true;
            }
            joystickLastAngle = angle;
            joystickHasAngle = true;
        } else {
            joystickHasAngle = false; // 回中心后重新开始算角度
        }

        int dir = -1;
        if (pastDead && len > 0f) {
            // 与 fireGesture 一致的主导轴判定
            if (Math.abs(dx) >= Math.abs(dy)) dir = dx > 0 ? GESTURE_RIGHT : GESTURE_LEFT;
            else dir = dy > 0 ? GESTURE_DOWN : GESTURE_UP;
            // 仅当离垂直方向足够近（±5°）才吸附，其余角度保持自由跟随
            float mainComp = Math.max(Math.abs(dx), Math.abs(dy));
            if (mainComp / len >= SNAP_COS) {
                float mag = (dir == GESTURE_RIGHT || dir == GESTURE_LEFT) ? nx : ny;
                nx = 0f; ny = 0f;
                switch (dir) {
                    case GESTURE_RIGHT: nx = mag; break;
                    case GESTURE_LEFT:  nx = mag; break;
                    case GESTURE_DOWN:  ny = mag; break;
                    case GESTURE_UP:    ny = mag; break;
                }
                if (dir != snappedDir) {
                    snappedDir = dir;
                    vibrateSnap();
                }
            } else {
                snappedDir = -1; // 离开吸附角，重置，下次再进入会再震
            }
        } else if (snappedDir != -1) {
            snappedDir = -1;
        }

        if (joystickView != null) {
            joystickView.setKnob(nx, ny);
            // 转满一圈且回到中心：显示红叉提示"松手取消"
            boolean cancelReady = joystickSpinDone && !pastDead;
            joystickView.setCancelMode(cancelReady);
            if (!cancelReady) {
                // 否则摇杆头图标 = 当前方向松手将执行的动作（所见即所得）
                int gdir = gestureDirFromDelta(dx, dy);
                joystickView.setActionIcon(actionIconKeyForDir(gdir), actionPkgForDir(gdir));
            }
        }
        return pastDead;
    }

    /** 吸附震动：比进入摇杆的满强度 20ms 轻，但足以明显感知。 */
    private void vibrateSnap() {
        try {
            android.os.Vibrator v = (android.os.Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null) return;
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                v.vibrate(android.os.VibrationEffect.createOneShot(18, 180));
            } else {
                v.vibrate(18);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 松手时根据摇杆偏移方向触发手势；未超阈值则视为"长按不滑"=回主页。 */
    private void fireGesture(float dx, float dy) {
        if (gestureFired) return;
        gestureFired = true;
        vibrate(12); // 松手触发的即时确认（此时球隐藏，用震动反馈）
        runAction(Prefs.getGestureAction(this, prefKeyForGesture(gestureDirFromDelta(dx, dy))));
    }

    /** 松手方向判定（图标预览与实际触发共用，保证所见即所得）。 */
    private int gestureDirFromDelta(float dx, float dy) {
        float dead = dp(GESTURE_DEADZONE_DP);
        if (Math.abs(dx) >= dead && Math.abs(dx) > Math.abs(dy)) {
            return dx > 0 ? GESTURE_RIGHT : GESTURE_LEFT;
        }
        if (Math.abs(dy) >= dead) {
            return dy > 0 ? GESTURE_DOWN : GESTURE_UP;
        }
        return GESTURE_HOME; // 长按不滑
    }

    private String prefKeyForGesture(int dir) {
        switch (dir) {
            case GESTURE_UP:    return Prefs.KEY_GESTURE_UP;
            case GESTURE_DOWN:  return Prefs.KEY_GESTURE_DOWN;
            case GESTURE_LEFT:  return Prefs.KEY_GESTURE_LEFT;
            case GESTURE_RIGHT: return Prefs.KEY_GESTURE_RIGHT;
            case GESTURE_HOME:
            default:            return Prefs.KEY_GESTURE_NO_MOVE;
        }
    }

    /** 当前方向松手将执行的动作 iconKey；未绑定(A_NONE)返回 null。 */
    private String actionIconKeyForDir(int dir) {
        String binding = Prefs.getGestureAction(this, prefKeyForGesture(dir));
        String actionId = ActionRegistry.actionIdOf(binding);
        if (actionId == null || actionId.isEmpty()) return null; // A_NONE
        ActionRegistry.Action action = ActionRegistry.find(actionId);
        return action != null ? action.iconKey : null;
    }

    /** 该方向若绑的是「启动应用 / 小窗打开应用」，返回应用 pkg 供摇杆头显示真实图标；否则 null。 */
    private String actionPkgForDir(int dir) {
        String binding = Prefs.getGestureAction(this, prefKeyForGesture(dir));
        if (!ActionRegistry.usesAppIcon(ActionRegistry.actionIdOf(binding))) return null;
        String pkg = ActionRegistry.paramOf(binding);
        return (pkg == null || pkg.isEmpty()) ? null : pkg;
    }

    private static final int GESTURE_UP = 0;
    private static final int GESTURE_DOWN = 1;
    private static final int GESTURE_LEFT = 2;
    private static final int GESTURE_RIGHT = 3;
    private static final int GESTURE_HOME = 4;

    /** 单次点击的即时轻反馈：缩短、幅度更小的缩放 + 极短震动，保证跟手。 */
    private void playLightTapFeedback() {
        if (ballView != null) {
            ballView.animate().cancel();
            ballView.animate().scaleX(0.9f).scaleY(0.9f).setDuration(50)
                    .withEndAction(() -> ballView.animate().scaleX(1f).scaleY(1f)
                            .setDuration(90).start())
                    .start();
        }
        vibrate(8);
    }

    /** 手势触发的即时确认：球快速缩放脉冲 + 极短震动（不打扰、低存在感）。 */
    private void playTapFeedback() {
        if (ballView != null) {
            ballView.animate().cancel();
            ballView.animate().scaleX(0.84f).scaleY(0.84f).setDuration(70)
                    .withEndAction(() -> ballView.animate().scaleX(1f).scaleY(1f)
                            .setDuration(130)
                            .setInterpolator(new OvershootInterpolator(1.4f)).start())
                    .start();
        }
        vibrate(12);
    }

    private void vibrate(long ms) {
        try {
            android.os.Vibrator v = (android.os.Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null) v.vibrate(ms);
        } catch (Throwable ignored) {
        }
    }

    /** 取消蓄力/摇杆态（拖拽、来电等打断时）。 */
    private void cancelGesture() {
        holdHandler.removeCallbacks(holdRunnable);
        if (holdAnim != null) {
            holdAnim.cancel();
            holdAnim = null;
        }
        if (ballView != null) ballView.setHoldProgress(0f);
        holdInProgress = false;
        if (gestureArmed) {
            gestureArmed = false;
            snappedDir = -1;
            restoreBallWindowFromJoystick();
        }
        // 重置画圈取消状态
        joystickSpinAccum = 0f;
        joystickLastAngle = 0f;
        joystickHasAngle = false;
        joystickSpinDone = false;
    }

    private void handleBallTap() {
        // #24 操作录制中：点球 = 停止录制（把球这一下的触摸也剔掉）
        if (MacroRecorder.isRecording()) {
            MacroRecorder.setExcludeRect((int) curBallX, (int) curBallY,
                    (int) (curBallX + ballSizePx), (int) (curBallY + ballSizePx));
            MacroRecorder.stop(this);
            hideMacroControl();
            return;
        }
        // 手势模式：单击暂定不绑定，双击=返回（250ms 内第二次点击）
        // 边缘半隐藏态：无论哪种模式，点击都先弹出为完全可见（手势模式的双击逻辑不能吞掉这个）
        if (ballState == STATE_EDGE) {
            popOutFromEdge();
            return;
        }
        if (gestureMode) {
            // 每一下点击都给即时轻反馈（跟手感），双击成立时再叠加确认反馈 + 返回
            playLightTapFeedback();
            if (doubleTapPending) {
                doubleTapHandler.removeCallbacks(doubleTapTimeout);
                doubleTapPending = false;
                playTapFeedback(); // 双击成立的确认反馈
                String binding = Prefs.getGestureAction(this, Prefs.KEY_GESTURE_DOUBLE);
                showTapActionIcon(binding);
                runAction(binding);
            } else {
                doubleTapPending = true;
                doubleTapHandler.postDelayed(doubleTapTimeout, 250L);
            }
            return;
        }
        // 菜单模式：原逻辑
        if (menuOpen) removeMenu();
        else openMenu();
    }

    // #24 操作录制回放时：把球藏起来且不可触摸，免得注入的触点落在球上被它截走
    private boolean macroBallHidden = false;

    private void setMacroBallHidden(boolean hide) {
        try {
            if (hide == macroBallHidden) return;
            if (ballView == null || ballParams == null) return;
            if (hide) {
                // 球菜单点的回放：removeMenu() 是带 170ms 淡出动画、动画完才 removeView 的，
                // 这期间那层全屏可点的菜单窗还在 → 回放的第一个手势会被它吃掉。
                // 所以回放前用 forceRemoveMenu() 立刻把菜单（含淡出中的旧窗）清干净。
                forceRemoveMenu();
                if (panelOpen) closeSidePanel(false);
                ballParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            } else {
                ballParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            }
            windowManager.updateViewLayout(ballView, ballParams);
            if (hide) ballView.setAlpha(0f); else applyBallAlpha();
            macroBallHidden = hide;
        } catch (Throwable ignored) {}
    }

    // ---------------- #24 操作录制：录制控制悬浮窗（开始 / 结束） ----------------

    private View macroCtlView;
    private WindowManager.LayoutParams macroCtlParams;
    private android.widget.TextView macroCtlText;
    private View macroCtlDot;
    private android.widget.ImageView macroCtlClose;

    private void showMacroControl() {
        if (macroCtlView != null) { updateMacroControl(); return; }
        try {
            // v165：绿圆点 + 开始录制 + 红 × 取消（× 只在未录制时显示，点它关窗）
            android.widget.LinearLayout row = new android.widget.LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor(0xCC1C1E23);
            bg.setCornerRadius(dp(22));
            row.setBackground(bg);
            // v166 对称收边：行内边距归零，左右视觉边距靠 margin 配平（× 图形只占盒一半）
            row.setPadding(0, (int) dp(4), 0, (int) dp(4));
            // v171：两态统一高度，录制中（× 收起）时不塌下去
            row.setMinimumHeight((int) dp(36));

            macroCtlDot = new View(this);
            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setColor(0xFF43A047);
            macroCtlDot.setBackground(dot);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams((int) dp(14), (int) dp(14));
            dlp.leftMargin = (int) dp(10);
            row.addView(macroCtlDot, dlp);

            macroCtlText = new android.widget.TextView(this);
            macroCtlText.setTextSize(14f);
            macroCtlText.setTextColor(0xFFFFFFFF);
            macroCtlText.setGravity(android.view.Gravity.CENTER);
            macroCtlText.setPadding((int) dp(8), 0, (int) dp(8), 0);
            row.addView(macroCtlText, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            macroCtlClose = new android.widget.ImageView(this);
            macroCtlClose.setImageDrawable(androidx.core.content.ContextCompat.getDrawable(this, IconSet.resolve(this, "close")));
            macroCtlClose.setColorFilter(0xFFEF5350);
            macroCtlClose.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            macroCtlClose.setPadding(0, 0, 0, 0);
            macroCtlClose.setOnClickListener(v -> hideMacroControl());
            LinearLayout.LayoutParams xlp = new LinearLayout.LayoutParams((int) dp(28), (int) dp(28));
            xlp.rightMargin = (int) dp(3);
            row.addView(macroCtlClose, xlp);

            row.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int cw = row.getMeasuredWidth(), ch = row.getMeasuredHeight();
            final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            // 默认屏幕顶部中间，但要避开状态栏触摸热区（和悬浮球一样留 topGuard 高度）
            lp.x = Math.max(0, (screenW - cw) / 2);
            lp.y = (int) topGuardPx();
            if (Build.VERSION.SDK_INT >= 28) {
                lp.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            }
            if (Build.VERSION.SDK_INT >= 30) lp.setFitInsetsTypes(0);
            // 根节点接管拖动；命中红 × 时让给图标自己点
            row.setOnTouchListener(new View.OnTouchListener() {
                float downRawX, downRawY;
                int startX, startY;
                boolean moved;

                @Override
                public boolean onTouch(View view, MotionEvent e) {
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN: {
                            downRawX = e.getRawX();
                            downRawY = e.getRawY();
                            startX = lp.x;
                            startY = lp.y;
                            moved = false;
                            float x = e.getX(), y = e.getY();
                            boolean onX = macroCtlClose != null
                                    && macroCtlClose.getVisibility() == View.VISIBLE
                                    && x >= macroCtlClose.getLeft() && x <= macroCtlClose.getRight()
                                    && y >= macroCtlClose.getTop() && y <= macroCtlClose.getBottom();
                            return !onX;
                        }
                        case MotionEvent.ACTION_MOVE: {
                            float dx = e.getRawX() - downRawX;
                            float dy = e.getRawY() - downRawY;
                            if (!moved && (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6))) moved = true;
                            if (moved) {
                                lp.x = Math.max(0, Math.min(startX + (int) dx, screenW - cw));
                                lp.y = Math.max((int) topGuardPx(),
                                        Math.min(startY + (int) dy, screenH - ch));
                                try { windowManager.updateViewLayout(view, lp); } catch (Throwable ignored) {}
                            }
                            return true;
                        }
                        case MotionEvent.ACTION_UP:
                            if (!moved) onMacroControlTap();
                            return true;
                        case MotionEvent.ACTION_CANCEL:
                            return true;
                    }
                    return false;
                }
            });
            windowManager.addView(row, lp);
            macroCtlView = row;
            macroCtlParams = lp;
            updateMacroControl();
        } catch (Throwable ignored) {}
    }

    private void updateMacroControl() {
        if (macroCtlView == null) return;
        boolean rec = MacroRecorder.isRecording();
        if (macroCtlText != null) macroCtlText.setText(rec ? "结束录制" : "开始录制");
        if (macroCtlDot != null) {
            // v171：前导图标随状态变——未录绿圆点 / 录制中红方块（同尺寸），文字不再带 ■
            GradientDrawable dotBg = new GradientDrawable();
            if (rec) {
                dotBg.setColor(0xFFEF5350);
                dotBg.setCornerRadius(dp(2));
            } else {
                dotBg.setShape(GradientDrawable.OVAL);
                dotBg.setColor(0xFF43A047);
            }
            macroCtlDot.setBackground(dotBg);
        }
        if (macroCtlClose != null) macroCtlClose.setVisibility(rec ? View.GONE : View.VISIBLE);
    }

    private void hideMacroControl() {
        try { if (macroCtlView != null) windowManager.removeViewImmediate(macroCtlView); } catch (Throwable ignored) {}
        macroCtlView = null;
        macroCtlParams = null;
        macroCtlText = null;
        macroCtlDot = null;
        macroCtlClose = null;
    }

    private void onMacroControlTap() {
        try {
            int[] loc = new int[2];
            macroCtlView.getLocationOnScreen(loc);
            int w = macroCtlView.getWidth(), h = macroCtlView.getHeight();
            // 这一下点悬浮窗的触摸要剔掉（开始和结束都是）
            MacroRecorder.setExcludeRect(loc[0], loc[1], loc[0] + w, loc[1] + h);
            if (MacroRecorder.isRecording()) {
                MacroRecorder.stop(this);
                hideMacroControl();
            } else {
                if (MacroRecorder.start(this)) updateMacroControl();
            }
        } catch (Throwable ignored) {}
    }

    // ---------------- v161 宏运行确认浮窗：回放不直接跑，先弹带名称+运行+取消的窗，点绿三角才开始 ----------------

    private View runConfirmRoot;
    private android.widget.ImageView runConfirmPlay;
    private android.widget.ImageView runConfirmClose;
    private WindowManager.LayoutParams runConfirmParams;
    private String runConfirmMacroId;
    private android.widget.TextView runConfirmName;
    private boolean runConfirmGroup;

    /** 弹运行确认浮窗（可拖动）：卡片图标 / 球菜单 / 手势的回放都走这里（单宏或组合）；点绿三角开始，点 × 取消。 */
    public void showMacroRunConfirm(String param) {
        if (param == null || param.isEmpty()) return;
        boolean group = param.startsWith("g:");
        String id = group ? param.substring(2) : param;
        org.json.JSONObject m = group ? MacroStore.getGroup(this, id) : MacroStore.get(this, id);
        if (m == null) {
            Toast.makeText(this, R.string.macro_not_found, Toast.LENGTH_SHORT).show();
            return;
        }
        if (runConfirmRoot != null) {
            // 窗已开着：同目标保持原样，不同目标直接换名字
            runConfirmMacroId = param;
            runConfirmGroup = group;
            if (runConfirmName != null) runConfirmName.setText(MacroStore.name(m));
            return;
        }
        try {
            android.widget.LinearLayout row = new android.widget.LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor(0xCC1C1E23);
            bg.setCornerRadius(dp(20));
            row.setBackground(bg);

            runConfirmName = new android.widget.TextView(this);
            runConfirmName.setText(MacroStore.name(m));
            runConfirmName.setTextSize(14f);
            runConfirmName.setTextColor(0xFFFFFFFF);
            runConfirmName.setSingleLine(true);
            runConfirmName.setEllipsize(android.text.TextUtils.TruncateAt.END);
            runConfirmName.setMaxWidth((int) dp(200));
            runConfirmName.setPadding((int) dp(14), 0, (int) dp(6), 0);
            row.addView(runConfirmName, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            runConfirmPlay = new android.widget.ImageView(this);
            runConfirmPlay.setImageDrawable(androidx.core.content.ContextCompat.getDrawable(this, IconSet.resolve(this, "play")));
            runConfirmPlay.setColorFilter(0xFF43A047);
            runConfirmPlay.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            runConfirmPlay.setPadding((int) dp(11), (int) dp(11), (int) dp(11), (int) dp(11));
            runConfirmPlay.setOnClickListener(v -> onRunConfirmTap());
            row.addView(runConfirmPlay, new LinearLayout.LayoutParams((int) dp(44), (int) dp(44)));

            runConfirmClose = new android.widget.ImageView(this);
            runConfirmClose.setImageDrawable(androidx.core.content.ContextCompat.getDrawable(this, IconSet.resolve(this, "close")));
            runConfirmClose.setColorFilter(0xFFCFD3DA);
            runConfirmClose.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            runConfirmClose.setPadding((int) dp(11), (int) dp(11), (int) dp(11), (int) dp(11));
            runConfirmClose.setOnClickListener(v -> hideRunConfirm());
            row.addView(runConfirmClose, new LinearLayout.LayoutParams((int) dp(44), (int) dp(44)));

            row.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int cw = row.getMeasuredWidth(), ch = row.getMeasuredHeight();
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            // 默认屏幕顶部中间，避开状态栏触摸热区（和录制控制窗一样）
            lp.x = Math.max(0, (screenW - cw) / 2);
            lp.y = (int) topGuardPx();
            if (Build.VERSION.SDK_INT >= 28) {
                lp.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            }
            if (Build.VERSION.SDK_INT >= 30) lp.setFitInsetsTypes(0);
            attachRunConfirmDrag(row, lp, cw, ch);
            windowManager.addView(row, lp);
            runConfirmRoot = row;
            runConfirmParams = lp;
            runConfirmMacroId = param;
            runConfirmGroup = group;
        } catch (Throwable ignored) {}
    }

    /** 拖动运行确认浮窗：根节点接管拖动；命中运行/× 图标时让给图标自己点，拖和点互不打架。 */
    private void attachRunConfirmDrag(final View v, final WindowManager.LayoutParams lp,
                                      final int w, final int h) {
        v.setOnTouchListener(new View.OnTouchListener() {
            float downRawX, downRawY;
            int startX, startY;
            boolean moved;
            boolean onIcon;

            @Override
            public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = e.getRawX();
                        downRawY = e.getRawY();
                        startX = lp.x;
                        startY = lp.y;
                        moved = false;
                        onIcon = hitRunConfirmIcon(view, e.getX(), e.getY());
                        return !onIcon; // 命中图标：让给图标处理点击；其余区域根节点接管拖动
                    case MotionEvent.ACTION_MOVE: {
                        if (onIcon) return false;
                        float dx = e.getRawX() - downRawX;
                        float dy = e.getRawY() - downRawY;
                        if (!moved && (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6))) moved = true;
                        if (moved) {
                            lp.x = Math.max(0, Math.min(startX + (int) dx, screenW - w));
                            lp.y = Math.max((int) topGuardPx(),
                                    Math.min(startY + (int) dy, screenH - h));
                            try { windowManager.updateViewLayout(view, lp); } catch (Throwable ignored) {}
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        if (!moved) view.performClick();
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        return true;
                }
                return false;
            }
        });
    }

    private boolean hitRunConfirmIcon(View root, float x, float y) {
        if (root == null) return false;
        for (View child : new View[]{runConfirmPlay, runConfirmClose}) {
            if (child != null && x >= child.getLeft() && x <= child.getRight()
                    && y >= child.getTop() && y <= child.getBottom()) return true;
        }
        return false;
    }

    private void onRunConfirmTap() {
        String param = runConfirmMacroId;
        boolean group = runConfirmGroup;
        String id = (group && param != null && param.startsWith("g:")) ? param.substring(2) : param;
        hideRunConfirm();
        if (id == null || id.isEmpty()) return;
        if (group) MacroPlayer.toggleGroup(this, id);
        else MacroPlayer.toggle(this, id);
    }

    private void hideRunConfirm() {
        try { if (runConfirmRoot != null) windowManager.removeViewImmediate(runConfirmRoot); } catch (Throwable ignored) {}
        runConfirmRoot = null;
        runConfirmParams = null;
        runConfirmName = null;
        runConfirmPlay = null;
        runConfirmClose = null;
        runConfirmMacroId = null;
        runConfirmGroup = false;
    }

    /** 顶部守卫高度：状态栏带区在本机约 188px(≈63dp)，取 70dp 留余量。 */
    private float topGuardPx() {
        return dp(70);
    }

    // ---------------- v176 图像条件截屏控制浮窗（剪刀 + 红 ×，样式同录制控制窗） ----------------

    private View templateCtlView;
    private android.widget.ImageView templateCtlScissors;
    private android.widget.ImageView templateCtlClose;

    /** 弹截屏控制浮窗：先切到要截的界面，点剪刀才真截屏进裁切页；× 取消。 */
    private void showTemplateCaptureCtl() {
        if (templateCtlView != null) return;
        try {
            android.widget.LinearLayout row = new android.widget.LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor(0xCC1C1E23);
            bg.setCornerRadius(dp(22));
            row.setBackground(bg);
            row.setPadding((int) dp(6), (int) dp(4), (int) dp(6), (int) dp(4));

            templateCtlScissors = new android.widget.ImageView(this);
            templateCtlScissors.setImageDrawable(androidx.core.content.ContextCompat.getDrawable(this, IconSet.resolve(this, "scissors")));
            templateCtlScissors.setColorFilter(0xFFFFFFFF);
            templateCtlScissors.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            templateCtlScissors.setPadding((int) dp(8), (int) dp(8), (int) dp(8), (int) dp(8));
            templateCtlScissors.setOnClickListener(v -> onTemplateCaptureTap());
            row.addView(templateCtlScissors, new LinearLayout.LayoutParams((int) dp(40), (int) dp(40)));

            templateCtlClose = new android.widget.ImageView(this);
            templateCtlClose.setImageDrawable(androidx.core.content.ContextCompat.getDrawable(this, IconSet.resolve(this, "close")));
            templateCtlClose.setColorFilter(0xFFEF5350);
            templateCtlClose.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            templateCtlClose.setPadding((int) dp(8), (int) dp(8), (int) dp(8), (int) dp(8));
            templateCtlClose.setOnClickListener(v -> hideTemplateCaptureCtl());
            row.addView(templateCtlClose, new LinearLayout.LayoutParams((int) dp(40), (int) dp(40)));

            row.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int cw = row.getMeasuredWidth(), ch = row.getMeasuredHeight();
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = Math.max(0, (screenW - cw) / 2);
            lp.y = (int) topGuardPx();
            if (Build.VERSION.SDK_INT >= 28) {
                lp.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            }
            if (Build.VERSION.SDK_INT >= 30) lp.setFitInsetsTypes(0);
            windowManager.addView(row, lp);
            templateCtlView = row;
            // v180：提示 toast 去掉——它消失前要等，点慢了还会被截进图里；浮窗本身截之前已收
        } catch (Throwable ignored) {}
    }

    private void onTemplateCaptureTap() {
        hideTemplateCaptureCtl();
        try {
            // v178：点剪刀这一刻就截图（浮窗已收、目标界面还在），存缓存文件再进裁切页。
            // 之前是裁切页 onCreate 里截，截图命令和它自己窗口绘制 race，会拍到自己。
            final java.io.File f = new java.io.File(getCacheDir(), "fnb_tpl_screen.png");
            new Thread(() -> {
                try {
                    android.graphics.Bitmap b = TemplateMatcher.captureScreen();
                    if (b != null) {
                        java.io.FileOutputStream os = new java.io.FileOutputStream(f);
                        b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, os);
                        os.flush();
                        os.close();
                        b.recycle();
                    }
                } catch (Throwable ignored) {}
                new android.os.Handler(android.os.Looper.getMainLooper())
                        .post(() -> launchTemplateCapture(f));
            }).start();
        } catch (Throwable ignored) {}
    }

    private void launchTemplateCapture(java.io.File screenFile) {
        try {
            Intent i = new Intent(this, ImageCaptureActivity.class);
            // v177：单实例保护——连点剪刀不要叠第二层裁切页
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            i.putExtra(ImageCaptureActivity.EXTRA_SCREEN_FILE, screenFile.getAbsolutePath());
            startActivity(i);
        } catch (Throwable ignored) {}
    }

    private void hideTemplateCaptureCtl() {
        try { if (templateCtlView != null) windowManager.removeViewImmediate(templateCtlView); } catch (Throwable ignored) {}
        templateCtlView = null;
        templateCtlScissors = null;
        templateCtlClose = null;
    }

    // ---------------- v181 试匹配控制浮窗（放大镜 + 红 ×） ----------------

    private View templateTestView;
    private android.widget.ImageView templateTestIcon;
    private android.widget.ImageView templateTestClose;

    /** 切到要判的界面后点放大镜：截当前屏跟模板匹配报相似度；× 取消。样式同截屏控制浮窗。 */
    private void showTemplateTestCtl(final String condJson) {
        if (templateTestView != null) return;
        try {
            android.widget.LinearLayout row = new android.widget.LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor(0xCC1C1E23);
            bg.setCornerRadius(dp(22));
            row.setBackground(bg);
            row.setPadding((int) dp(6), (int) dp(4), (int) dp(6), (int) dp(4));

            templateTestIcon = new android.widget.ImageView(this);
            templateTestIcon.setImageDrawable(androidx.core.content.ContextCompat.getDrawable(this, IconSet.resolve(this, "search")));
            templateTestIcon.setColorFilter(0xFFFFFFFF);
            templateTestIcon.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            templateTestIcon.setPadding((int) dp(8), (int) dp(8), (int) dp(8), (int) dp(8));
            templateTestIcon.setOnClickListener(v -> onTemplateTestTap(condJson));
            row.addView(templateTestIcon, new LinearLayout.LayoutParams((int) dp(40), (int) dp(40)));

            templateTestClose = new android.widget.ImageView(this);
            templateTestClose.setImageDrawable(androidx.core.content.ContextCompat.getDrawable(this, IconSet.resolve(this, "close")));
            templateTestClose.setColorFilter(0xFFEF5350);
            templateTestClose.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            templateTestClose.setPadding((int) dp(8), (int) dp(8), (int) dp(8), (int) dp(8));
            templateTestClose.setOnClickListener(v -> hideTemplateTestCtl());
            row.addView(templateTestClose, new LinearLayout.LayoutParams((int) dp(40), (int) dp(40)));

            row.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int cw = row.getMeasuredWidth(), ch = row.getMeasuredHeight();
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = Math.max(0, (screenW - cw) / 2);
            lp.y = (int) topGuardPx();
            if (Build.VERSION.SDK_INT >= 28) {
                lp.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            }
            if (Build.VERSION.SDK_INT >= 30) lp.setFitInsetsTypes(0);
            windowManager.addView(row, lp);
            templateTestView = row;
        } catch (Throwable ignored) {}
    }

    private void onTemplateTestTap(final String condJson) {
        hideTemplateTestCtl();
        new Thread(() -> {
            org.json.JSONObject cond;
            try {
                cond = new org.json.JSONObject(condJson == null ? "{}" : condJson);
            } catch (Throwable t) {
                cond = new org.json.JSONObject();
            }
            // v215 文字条件试识别：识别文本 + 命中/未命中报 Toast
            if ("text".equals(cond.optString("kind", ""))) {
                String txt = null;
                int state = 0;
                try {
                    txt = TextMatcher.recognizeScreen(cond);
                    if (txt == null) state = -1;
                } catch (Throwable t) {
                    state = -2;
                }
                final int stF = state;
                final String txtF = txt;
                final boolean okF = stF == 0 && txtF != null
                        && txtF.replaceAll("\\s+", "")
                        .contains(cond.optString("text", "").replaceAll("\\s+", ""));
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                    if (stF == -2) {
                        Toast.makeText(this, R.string.macro_log_text_err, Toast.LENGTH_LONG).show();
                    } else if (stF == -1) {
                        Toast.makeText(this, R.string.macro_group_cond_image_need_shizuku,
                                Toast.LENGTH_LONG).show();
                    } else {
                        String t = txtF == null ? "" : txtF.replaceAll("\\s+", " ").trim();
                        if (t.length() > 40) t = t.substring(0, 40) + "…";
                        Toast.makeText(this, getString(okF
                                        ? R.string.macro_group_cond_text_test_hit
                                        : R.string.macro_group_cond_text_test_miss, t),
                                Toast.LENGTH_LONG).show();
                    }
                });
                return;
            }
            int sim = -1;
            int thr = 80;
            try {
                thr = cond.optInt("thr", 80);
                sim = TemplateMatcher.matchScreen(cond);
            } catch (Throwable t) {
                sim = -1;
            }
            final int simF = sim;
            final int thrF = thr;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (simF == -2) {
                    Toast.makeText(this, R.string.macro_group_cond_image_matcherr,
                            Toast.LENGTH_LONG).show();
                } else if (simF < 0) {
                    Toast.makeText(this, R.string.macro_group_cond_image_need_shizuku,
                            Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(this,
                            getString(R.string.macro_group_cond_image_test_result, simF, thrF),
                            Toast.LENGTH_LONG).show();
                }
            });
        }).start();
    }

    private void hideTemplateTestCtl() {
        try { if (templateTestView != null) windowManager.removeViewImmediate(templateTestView); } catch (Throwable ignored) {}
        templateTestView = null;
        templateTestIcon = null;
        templateTestClose = null;
    }

    // ---------------------------------------------------------------- 自动回睡

    private boolean isNearBottom() {
        return curBallY + ballSizePx > screenH - dp(120);
    }

    /** 球是否停在"会触发自动隐藏"的区域：底部附近，或左右边缘且该边缘行为=召回点。 */
    private boolean shouldAutoHide() {
        if (isNearBottom()) return true;
        float edgeThreshold = Math.max(dp(20), ballSizePx * 0.35f);
        if (curBallX < edgeThreshold
                && Prefs.getLeftEdgeBehavior(this) == Prefs.EDGE_RECALL) return true;
        if (curBallX + ballSizePx > screenW - edgeThreshold
                && Prefs.getRightEdgeBehavior(this) == Prefs.EDGE_RECALL) return true;
        return false;
    }

    private void scheduleAutoHideIfNeeded() {
        autoHideHandler.removeCallbacks(autoHideRunnable);
        if (dragging || !ballAttached || ballState != STATE_NORMAL) return;
        // v292：手势蓄力/摇杆态不排自动回睡（回睡藏球与摇杆层竞态会漏拆层留残影）
        if (gestureArmed || holdInProgress) return;
        // v174：球菜单 / 侧面板开着时不排程——否则 2s 后球收起，forceRemoveMenu 把开着的菜单一起掀掉
        if (menuOpen || panelOpen) return;
        if (!shouldAutoHide()) return;
        autoHideHandler.postDelayed(autoHideRunnable, AUTO_HIDE_DELAY_MS);
    }

    private void autoHideNow() {
        // v174：面板/菜单开着时即使有在途倒计时也不执行（双保险）
        if (!dragging && ballAttached && ballState == STATE_NORMAL && !gestureArmed
                && !holdInProgress && !menuOpen && !panelOpen && shouldAutoHide()) {
            hideBallToRecall();
        }
    }

    // ---------------------------------------------------------------- #29 甩动召唤球

    /** 当前球状态是否允许甩动生效（按用户勾选的三状态开关；常态也在内）。 */
    private boolean shakeAllowedForState() {
        if (!Prefs.isShakeEnabled(this)) return false;
        if (ballState == STATE_NORMAL) return Prefs.isShakeStateOn(this, Prefs.KEY_SHAKE_NORMAL);
        if (ballState == STATE_EDGE)    return Prefs.isShakeStateOn(this, Prefs.KEY_SHAKE_EDGE);
        if (ballState == STATE_HIDDEN)  return Prefs.isShakeStateOn(this, Prefs.KEY_SHAKE_RECALL);
        return false;
    }

    /** 传感器开关：甩动（任一状态开）或翻转换边任一开启，且悬浮球启用 → 注册。
     *  翻转换边要"全部生效"，故它开着时传感器常驻；只有甩动时仍按状态省电。 */
    private boolean shakeSensorWanted() {
        if (!Prefs.isEnabled(this)) return false;
        if (Prefs.isDoubleTapBackEnabled(this)) return true; // 翻转换边需全程监听
        if (!Prefs.isShakeEnabled(this)) return false;
        // 仅甩动：勾选了任一状态就注册（球可见态是否监听取决于"常态"开关）
        return Prefs.isShakeStateOn(this, Prefs.KEY_SHAKE_NORMAL)
                || Prefs.isShakeStateOn(this, Prefs.KEY_SHAKE_EDGE)
                || Prefs.isShakeStateOn(this, Prefs.KEY_SHAKE_RECALL);
    }

    private void refreshShakeSensor() {
        boolean want = shakeSensorWanted();
        if (want && !shakeSensorRegistered) {
            // 重新注册时清空脉冲/姿态状态，避免残留半截脉冲导致误判
            backPulseActive = false;
            lastBackTapMs = 0L;
            backPulseMinAz = 9.8f;
            faceDownLocked = false;
            faceDownFrameCount = 0;
            try {
                if (sensorManager == null) {
                    sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
                }
                if (sensorManager != null) {
                    // 甩动用线性加速度（去重力），翻转换边用加速度计三轴（冲击尖峰）
                    shakeSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION);
                    if (shakeSensor == null) {
                        shakeSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
                    }
                    if (shakeSensor != null) {
                        sensorManager.registerListener(shakeListener, shakeSensor,
                                SensorManager.SENSOR_DELAY_NORMAL);
                    }
                    backSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
                    if (backSensor != null && backSensor != shakeSensor) {
                        // 敲击是很短促的脉冲，用高采样率避免漏检
                        sensorManager.registerListener(shakeListener, backSensor,
                                SensorManager.SENSOR_DELAY_GAME);
                    }
                    shakeSensorRegistered = true;
                }
            } catch (Throwable ignored) {
                shakeSensorRegistered = false;
            }
        } else if (!want && shakeSensorRegistered) {
            try { if (sensorManager != null) sensorManager.unregisterListener(shakeListener); }
            catch (Throwable ignored) { }
            shakeSensorRegistered = false;
        }
        refreshTiltSensor();
    }

    /** 倾斜推力：球启用 + 功能开 + 已校准 + 任一状态勾选 → 注册旋转矢量。 */
    private boolean tiltSensorWanted() {
        if (!Prefs.isEnabled(this)) return false;
        if (!Prefs.isTiltEnabled(this) || !Prefs.isTiltCalibrated(this)) return false;
        return Prefs.isTiltStateOn(this, Prefs.KEY_TILT_NORMAL)
                || Prefs.isTiltStateOn(this, Prefs.KEY_TILT_EDGE)
                || Prefs.isTiltStateOn(this, Prefs.KEY_TILT_RECALL);
    }

    private boolean tiltAllowedForState() {
        if (!Prefs.isTiltEnabled(this) || !Prefs.isTiltCalibrated(this)) return false;
        if (ballState == STATE_NORMAL) return Prefs.isTiltStateOn(this, Prefs.KEY_TILT_NORMAL);
        if (ballState == STATE_EDGE)    return Prefs.isTiltStateOn(this, Prefs.KEY_TILT_EDGE);
        if (ballState == STATE_HIDDEN)  return Prefs.isTiltStateOn(this, Prefs.KEY_TILT_RECALL);
        return false;
    }

    private void refreshTiltSensor() {
        boolean want = tiltSensorWanted();
        if (want && !tiltSensorRegistered) {
            try {
                if (sensorManager == null) {
                    sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
                }
                if (sensorManager != null) {
                    tiltSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
                    if (tiltSensor != null) {
                        sensorManager.registerListener(tiltListener, tiltSensor,
                                SensorManager.SENSOR_DELAY_GAME);
                        tiltSensorRegistered = true;
                        tiltArmed = false;
                        tiltStableSinceMs = 0L;
                        tiltLastSampleMs = 0L;
                    }
                }
            } catch (Throwable ignored) {
                tiltSensorRegistered = false;
            }
        } else if (!want && tiltSensorRegistered) {
            stopTiltContinuous();
            try { if (sensorManager != null) sensorManager.unregisterListener(tiltListener); }
            catch (Throwable ignored) { }
            tiltSensorRegistered = false;
            tiltArmed = false;
            tiltStableSinceMs = 0L;
        }
    }

    /** 体感移动：拿平→就绪(轻震)；推力模式推一次、持续模式持续移动；太猛/角度过大→取消。 */
    private void onTiltSensor(SensorEvent e) {
        if (!tiltSensorRegistered || e.values == null || e.values.length < 4) return;
        // 熄屏不响应倾斜
        if (!isScreenInteractive()) return;
        if (!tiltAllowedForState()) return;
        if (dragging || gestureArmed || previewMode || flinging || shakeThrowing) return;

        SensorManager.getRotationMatrixFromVector(tiltRotMatrix, e.values);
        SensorManager.getOrientation(tiltRotMatrix, tiltOrientation);
        float pitch = (float) Math.toDegrees(tiltOrientation[1]);
        float roll = (float) Math.toDegrees(tiltOrientation[2]);

        long now = System.currentTimeMillis();
        float[] cal = Prefs.getTiltCalibration(this);
        float dp = pitch - cal[0];
        float dr = roll - cal[1];
        if (dp > 180f) dp -= 360f; else if (dp < -180f) dp += 360f;
        if (dr > 180f) dr -= 360f; else if (dr < -180f) dr += 360f;

        // 角速度（度/秒）用于识别"慢慢倾斜" vs "正常拿手机"
        float rate = 0f;
        if (tiltLastSampleMs > 0L) {
            float dt = (now - tiltLastSampleMs) / 1000f;
            if (dt > 0.001f && dt < 0.5f) {
                rate = (float) (Math.hypot(pitch - tiltLastPitch, roll - tiltLastRoll) / dt);
            }
        }
        tiltLastPitch = pitch;
        tiltLastRoll = roll;
        tiltLastSampleMs = now;

        boolean level = Math.abs(dp) <= TILT_LEVEL_TOL && Math.abs(dr) <= TILT_LEVEL_TOL;
        if (level) {
            setTiltTarget(0f, 0f); // 拿平：目标归零，由帧循环平滑减速停下
            if (tiltStableSinceMs == 0L) tiltStableSinceMs = now;
            if (!tiltArmed && now - tiltStableSinceMs >= TILT_LEVEL_HOLD_MS) {
                tiltArmed = true;
                vibrateSnap(); // 就绪反馈：现在可以倾斜移球了
            }
            return;
        }

        // 离开水平姿态
        tiltStableSinceMs = 0L;
        if (!tiltArmed) return;

        float angle = (float) Math.hypot(dp, dr);
        if (angle > TILT_MAX_ANGLE || rate > TILT_MAX_RATE) {
            // 动作太猛或角度过大：判定为正常使用手机，取消就绪
            tiltArmed = false;
            stopTiltContinuous();
            return;
        }
        if (angle < TILT_START_ANGLE) { setTiltTarget(0f, 0f); return; }

        // roll→左右，pitch→上下；校准基准已扣除
        // 实测默认 pitch 方向与直觉相反：前倾(pitch 增大)应让球往下滑，故取负
        float vx = dr;
        float vy = -dp;
        if (Prefs.isTiltFlipX(this)) vx = -vx;
        if (Prefs.isTiltFlipY(this)) vy = -vy;
        float norm = (float) Math.hypot(vx, vy);
        if (norm < 0.001f) { setTiltTarget(0f, 0f); return; }
        vx /= norm; vy /= norm;

        // 速度随角度与力度增大；只设目标速度，由帧循环平滑逼近，起步/转向/停下都柔和
        float speed = dp(240) + (Prefs.getTiltStrength(this) / 100f) * dp(900);
        speed *= 0.6f + 0.4f * Math.min(angle / TILT_MAX_ANGLE, 1f);
        setTiltTarget(vx * speed, vy * speed);
    }

    /** 体感移动每帧：当前速度平滑逼近目标速度（起步/转向/停下都柔和），钳在屏幕内；停后记位置并重排回睡。 */
    private void tiltContinuousStep(long frameTimeNanos, final int token) {
        if (!tiltContinuous || token != tiltContinuousToken || !ballAttached) return;
        if (!isScreenInteractive()) {
            // 熄屏打断：停掉并不再按旧目标速度继续移动
            stopTiltContinuous();
            return;
        }
        if (tiltContLastNanos == 0L) {
            tiltContLastNanos = frameTimeNanos;
            postTiltContinuousFrame(token);
            return;
        }
        float dt = (frameTimeNanos - tiltContLastNanos) / 1_000_000_000f;
        tiltContLastNanos = frameTimeNanos;
        dt = Math.max(0.001f, Math.min(dt, 0.05f));

        // 指数平滑：tau≈90ms，速度不会突变，手感更绵密、不生硬
        float k = 1f - (float) Math.exp(-dt / 0.09f);
        tiltContVelX += (tiltTargetVelX - tiltContVelX) * k;
        tiltContVelY += (tiltTargetVelY - tiltContVelY) * k;

        // 目标为 0 且已基本停住：收尾（保存位置 + 重排回睡），避免空转耗电
        if (tiltTargetVelX == 0f && tiltTargetVelY == 0f
                && Math.abs(tiltContVelX) < dp(4) && Math.abs(tiltContVelY) < dp(4)) {
            tiltContinuous = false;
            tiltContinuousToken++;
            tiltEdgeTouching = false;
            runOnUiThreadForShake(() -> {
                if (ballAttached) {
                    saveBallPositionRel();
                    scheduleAutoHideIfNeeded();
                }
            });
            return;
        }

        float nx = curBallX + tiltContVelX * dt;
        float ny = curBallY + tiltContVelY * dt;
        // 和拖拽松手/边缘吸附/甩动一样守顶部守卫：倾斜也不能把球推进状态栏/上角
        float minX = 0f;
        float minY = topGuardPx();
        float maxX = screenW - ballSizePx;
        float maxY = screenH - ballSizePx;
        boolean touching = nx <= minX || nx >= maxX || ny <= minY || ny >= maxY;
        curBallX = Math.max(minX, Math.min(nx, maxX));
        curBallY = Math.max(minY, Math.min(ny, maxY));
        // 刚碰到边缘震一下；顶在边上不连震，离开再撞才再震
        if (touching && !tiltEdgeTouching) vibrateSnap();
        tiltEdgeTouching = touching;
        updateBallWindow();
        postTiltContinuousFrame(token);
    }

    private void postTiltContinuousFrame(final int token) {
        choreographer.postFrameCallback(t -> {
            if (token == tiltContinuousToken && tiltContinuous) tiltContinuousStep(t, token);
        });
    }

    /** 设置目标速度（传感器线程调用，切主线程执行）；已在移动则只更新目标，起步由帧循环平滑。 */
    private void setTiltTarget(final float vx, final float vy) {
        tiltTargetVelX = vx;
        tiltTargetVelY = vy;
        // 目标为 0 且未在移动：无需启动
        if (vx == 0f && vy == 0f && !tiltContinuous) return;
        if (tiltContinuous) return;
        runOnUiThreadForShake(() -> {
            if (!Prefs.isEnabled(this) || !Settings.canDrawOverlays(this) || !isScreenInteractive()) return;
            if (ballState != STATE_NORMAL) showBall(true);
            cancelMotion();
            tiltContinuous = true;
            tiltContVelX = 0f; // 从静止起步，帧循环平滑加速
            tiltContVelY = 0f;
            final int token = ++tiltContinuousToken;
            tiltContLastNanos = 0L;
            postTiltContinuousFrame(token);
        });
    }

    /** 停止持续移动（拿平/误触/关闭时）。 */
    private void stopTiltContinuous() {
        if (!tiltContinuous) return;
        tiltContinuous = false;
        tiltContinuousToken++;
        tiltEdgeTouching = false;
        tiltTargetVelX = 0f;
        tiltTargetVelY = 0f;
        tiltContVelX = 0f;
        tiltContVelY = 0f;
        runOnUiThreadForShake(() -> {
            if (ballAttached) {
                saveBallPositionRel();
                scheduleAutoHideIfNeeded();
            }
        });
    }

    /** 传感器事件分发：加速度计三轴→翻转换边；平面加速度→甩动召唤。 */
    private void onShakeSensor(SensorEvent e) {
        if (!shakeSensorRegistered || e.values == null || e.values.length < 3) return;
        // 熄屏（含 AOD）不响应甩动/翻转换边，避免锁屏/口袋误触发把球移走
        if (!isScreenInteractive()) return;
        int type = e.sensor == null ? -1 : e.sensor.getType();

        // —— 翻转换边：纯姿态翻转（屏幕朝上 → 背面朝天）检测 ——
        if (type == Sensor.TYPE_ACCELEROMETER && Prefs.isDoubleTapBackEnabled(this)) {
            detectFaceDownFlip(e.values[2]);
        }

        // —— 甩动召唤（平面加速度，按状态开关）——
        if (!shakeAllowedForState()) return;
        boolean isShakeSource = (shakeSensor != null && e.sensor == shakeSensor)
                || (shakeSensor == null && type == Sensor.TYPE_LINEAR_ACCELERATION);
        if (!isShakeSource) return;
        if (dragging || gestureArmed || previewMode) return;
        long now = System.currentTimeMillis();
        if (now - lastShakeTimeMs < SHAKE_COOLDOWN_MS) return;

        float ax = e.values[0], ay = e.values[1];
        // 加速度计是"设备固定坐标系"，不随屏幕旋转；旋到屏幕坐标系，横屏左右甩才对
        float sx, sy;
        int rot;
        try { rot = windowManager.getDefaultDisplay().getRotation(); }
        catch (Throwable t) { rot = android.view.Surface.ROTATION_0; }
        switch (rot) {
            case android.view.Surface.ROTATION_90:  sx = -ay; sy = -ax; break;
            case android.view.Surface.ROTATION_180: sx = -ax;  sy = ay;  break;
            case android.view.Surface.ROTATION_270: sx = ay;   sy = ax;  break;
            default:                                 sx = ax;   sy = -ay; break; // ROTATION_0
        }
        // 方向校准开关（折叠机/外接屏等特殊情况，用户实测后自行反转）
        if (Prefs.isShakeFlipX(this)) sx = -sx;
        if (Prefs.isShakeFlipY(this)) sy = -sy;

        // 灵敏度 0-100 → 阈值：高灵敏度阈值低（轻甩即可），低灵敏度阈值高（要用力）
        int sens = Prefs.getShakeSensitivity(this);
        float threshold = 10f - (sens / 100f) * 8.5f; // 10(低敏) → 1.5(高敏) m/s²
        // 用合力大小判定是否达到甩动强度；两轴分量都保留，斜向甩就是斜向（不再只取主导轴）
        float strength = (float) Math.hypot(sx, sy);
        if (strength < threshold) return;

        lastShakeTimeMs = now;
        triggerShake(sx, sy, strength);
    }

    /** 甩动触发：把球从隐藏/边缘态恢复，按甩动方向抛出。召唤模式先乱弹2秒再收敛到指定位置。 */
    private void triggerShake(float dirX, float dirY, float strength) {
        runOnUiThreadForShake(() -> {
            if (!Prefs.isEnabled(this) || !Settings.canDrawOverlays(this)) return;
            boolean summon = Prefs.getShakeMode(this) == Prefs.SHAKE_MODE_SUMMON;
            // 恢复球到可见态，放在屏幕中间，保证四周都有弹的空间
            showBall(true);
            cancelShake();
            curBallX = screenW / 2f - ballSizePx / 2f;
            curBallY = screenH / 2f - ballSizePx / 2f;
            updateBallWindow();

            float vx = dirX, vy = dirY;
            if (vx == 0f && vy == 0f) vx = 1f;
            float norm = (float) Math.hypot(vx, vy);
            vx /= norm; vy /= norm;
            float kick = dp(1500) + Math.min(strength, 25f) * dp(120);
            shakeVelX = vx * kick;
            shakeVelY = vy * kick;

            shakePhase = 0;
            shakePhaseStartMs = System.currentTimeMillis();
            if (summon) {
                float[] t = Prefs.getShakeTarget(this);
                shakeGoalX = t[0] * (screenW - ballSizePx);
                shakeGoalY = t[1] * (screenH - ballSizePx);
            }
            shakeThrowing = true;
            lastShakeFrameNanos = 0L;
            final int token = ++shakeMotionToken;
            choreographer.postFrameCallback(t -> shakeFlingStep(t, token));
        });
    }

    private float shakeVelX, shakeVelY;
    private long lastShakeFrameNanos = 0L;

    private void finishShake() {
        shakeThrowing = false;
        setBallState(STATE_NORMAL);
        edgeSide = 0;
        applyBallAlpha();
        saveBallPositionRel();
        scheduleAutoHideIfNeeded();
        refreshShakeSensor();
    }

    /** 弹力球帧：阶段0 重力抛物线+边缘弹性碰撞（每次撞墙震动）；阶段1 收敛到目标回摆停住。 */
    private void shakeFlingStep(long frameTimeNanos, int token) {
        if (!shakeThrowing || token != shakeMotionToken || !ballAttached) return;
        if (!isScreenInteractive()) {
            // 熄屏：停在当前位置，不再继续弹/收敛
            cancelShake();
            if (ballAttached) saveBallPositionRel();
            return;
        }
        if (lastShakeFrameNanos == 0L) {
            lastShakeFrameNanos = frameTimeNanos;
            choreographer.postFrameCallback(t -> shakeFlingStep(t, token));
            return;
        }
        float dt = (frameTimeNanos - lastShakeFrameNanos) / 1_000_000_000f;
        lastShakeFrameNanos = frameTimeNanos;
        dt = Math.max(0.001f, Math.min(dt, 0.032f));

        boolean summon = Prefs.getShakeMode(this) == Prefs.SHAKE_MODE_SUMMON;
        // 自由弹满 2 秒 → 进入收敛阶段（仅召唤模式）
        if (summon && shakePhase == 0
                && System.currentTimeMillis() - shakePhaseStartMs >= Prefs.getShakeSettleMs(this)) {
            shakePhase = 1;
        }

        float minX = 0f, maxX = screenW - ballSizePx;
        float minY = topGuardPx(), maxY = screenH - ballSizePx;

        if (shakePhase == 0) {
            final float gravity = dp(1600);
            final float elasticity = Prefs.shakeElasticityFactor(this);
            shakeVelY += gravity * dt;
            float air = (float) Math.pow(0.992f, dt / 0.016f);
            shakeVelX *= air; shakeVelY *= air;
            curBallX += shakeVelX * dt;
            curBallY += shakeVelY * dt;
            boolean hit = false;
            if (curBallX < minX) { curBallX = minX; if (shakeVelX < 0) { shakeVelX = -shakeVelX * elasticity; hit = true; } }
            else if (curBallX > maxX) { curBallX = maxX; if (shakeVelX > 0) { shakeVelX = -shakeVelX * elasticity; hit = true; } }
            if (curBallY < minY) { curBallY = minY; if (shakeVelY < 0) { shakeVelY = -shakeVelY * elasticity; hit = true; } }
            else if (curBallY > maxY) {
                curBallY = maxY;
                if (shakeVelY > 0) { shakeVelY = -shakeVelY * elasticity; shakeVelX *= 0.92f; hit = true; }
                if (Math.abs(shakeVelY) < dp(60)) { shakeVelY = 0f; }
            }
            if (hit) {
                long now = System.currentTimeMillis();
                if (now - lastShakeEdgeVibrateMs > 70) {
                    lastShakeEdgeVibrateMs = now;
                    vibrateSnap();
                }
            }
        } else {
            // 收敛阶段：弹簧把球拉向目标点，欠阻尼回摆几下后停住
            final float k = 120f;
            final float c = 12f;
            shakeVelX += (-k * (curBallX - shakeGoalX) - c * shakeVelX) * dt;
            shakeVelY += (-k * (curBallY - shakeGoalY) - c * shakeVelY) * dt;
            curBallX += shakeVelX * dt;
            curBallY += shakeVelY * dt;
            // 收敛阶段也别飞出屏
            curBallX = Math.max(minX, Math.min(curBallX, maxX));
            curBallY = Math.max(minY, Math.min(curBallY, maxY));
        }
        updateBallWindow();

        if (shakePhase == 1) {
            float d = (float) Math.hypot(curBallX - shakeGoalX, curBallY - shakeGoalY);
            if (d < dp(2) && Math.abs(shakeVelX) < dp(30) && Math.abs(shakeVelY) < dp(30)) {
                curBallX = shakeGoalX; curBallY = shakeGoalY;
                updateBallWindow();
                finishShake();
                return;
            }
        } else if (!summon) {
            // 纯乱弹模式：弹到贴底且几乎停住就结束
            boolean atBottom = curBallY >= maxY - 1f;
            if (atBottom && Math.abs(shakeVelY) < dp(30) && Math.abs(shakeVelX) < dp(30)) {
                finishShake();
                return;
            }
        }
        choreographer.postFrameCallback(t -> shakeFlingStep(t, token));
    }

    private void cancelShake() {
        shakeMotionToken++;
        shakeThrowing = false;
    }

    /** 传感器回调切回主线程执行（SensorEventListener 默认在传感器线程）。 */
    private void runOnUiThreadForShake(Runnable r) {
        new Handler(Looper.getMainLooper()).post(r);
    }

    /** 纯姿态翻转换边：屏幕朝上(Z>+5) → 背面朝天(Z<-5) 触发一次；翻回朝上才解锁。
     *  不依赖冲击次数/灵敏度，下扣快慢都触发；左右翻转(Z≈0)与敲击/放桌面(姿态未翻)均不触发。 */
    private static final int FACE_DOWN_FRAMES = 3;    // 连续 N 帧背面朝天才确认（滤冲击瞬时干扰）
    private int faceDownFrameCount = 0;

    private void detectFaceDownFlip(float az) {
        if (!isScreenInteractive()) {
            faceDownFrameCount = 0;
            return;
        }
        long now = System.currentTimeMillis();

        // 平滑基线代表当前姿态（约 0.1s 时间常数，快慢下扣都能跟上）
        backGzBase = backGzBase * 0.85f + az * 0.15f;

        if (backGzBase > 5f) {
            // 屏幕朝上（或接近水平朝上）→ 解锁
            faceDownLocked = false;
            faceDownFrameCount = 0;
            return;
        }

        if (backGzBase < -5f) {
            // 背面朝天：连续若干帧确认，避免冲击瞬时把读数打负造成假阳性
            faceDownFrameCount++;
            if (!faceDownLocked && faceDownFrameCount >= FACE_DOWN_FRAMES) {
                faceDownLocked = true;
                if (now - lastBackSwapMs < 1200) return; // 换边后冷却
                lastBackSwapMs = now;
                runOnUiThreadForShake(this::swapBallToOtherSide);
            }
        } else {
            // Z 在 -5~+5 之间（手机竖起/横放）→ 不算翻转，清零计数
            faceDownFrameCount = 0;
        }
    }

    /** 球换到对侧镜像位置（同一高度，x 镜像到对侧边缘内侧）。隐藏态先恢复可见。 */
    private void swapBallToOtherSide() {
        if (!Prefs.isEnabled(this) || !Settings.canDrawOverlays(this)) return;
        // 记录换边前的实际位置（隐藏态时 curX/curY 仍是最后位置）
        boolean wasLeft = curBallX < screenW / 2f;
        float keepY = Math.max(topGuardPx(), Math.min(curBallY, screenH - ballSizePx));
        if (ballState != STATE_NORMAL) showBall(true); // 从半隐藏/召回点恢复
        // 对侧边缘内侧，同高度
        float targetX = wasLeft
                ? screenW - ballSizePx - dp(12)
                : dp(12);
        animateBallTo(targetX, keepY, SNAP_DURATION_MS, true);
        vibrateSnap();
    }

    private void applyRecallStyle(RecallDotView v) {
        if (v == null) return;
        int idx = Prefs.effectiveColorIndex(this, Prefs.getRecallColorIndex(this));
        v.setDotStyle(Prefs.recallColor(idx),
                Prefs.getRecallAlpha(this), Prefs.getRecallSizeDp(this));
        v.setMode(Prefs.getRecallMode(this));
        v.setImagePath(Prefs.getRecallImage(this));
    }

    private void popOutFromEdge() {
        float margin = dp(12);
        float targetX;
        if (edgeSide < 0) {
            targetX = margin;
        } else {
            targetX = screenW - ballSizePx - margin;
        }
        curBallY = Math.max(0, Math.min(curBallY, screenH - ballSizePx));
        setBallState(STATE_NORMAL);
        edgeSide = 0;
        applyBallAlpha();
        animateBallTo(targetX, curBallY, SNAP_DURATION_MS, true);
    }

    private void handleBallDrop() {
        float bottomZone = dp(BOTTOM_ZONE_DP);
        float edgeThreshold = Math.max(dp(20), ballSizePx * 0.35f);

        if (curBallY + ballSizePx > screenH - bottomZone) {
            hideBallToRecall();
            return;
        }

        // #1 惯性滑行：有速度时先做减速动画，落点再交给边缘吸附/顶部守卫。
        // 直接下落在边缘内且速度很小的场景走原来的瞬时吸附，避免多余动画。
        float vx = clamp(velX, -MAX_FLING_VELOCITY, MAX_FLING_VELOCITY);
        float vy = clamp(velY, -MAX_FLING_VELOCITY, MAX_FLING_VELOCITY);
        if (Math.abs(vx) >= VELOCITY_SLOP || Math.abs(vy) >= VELOCITY_SLOP) {
            cancelMotion();
            motionToken++;
            final int token = motionToken;
            flinging = true;
            lastFlingFrameNanos = 0L;
            choreographer.postFrameCallback(new Choreographer.FrameCallback() {
                @Override public void doFrame(long frameTimeNanos) {
                    if (token != motionToken || !flinging || !ballAttached) return;
                    flingStep(frameTimeNanos, token);
                }
            });
            return;
        }
        settleBall(edgeThreshold);
    }

    /** 惯性滑行每一帧：用真实帧间隔推进，摩擦按 dt 换算，触边反弹，速度耗尽交给吸附。 */
    private void flingStep(long frameTimeNanos, final int token) {
        if (!flinging || !ballAttached || token != motionToken) return;
        // 首帧只记录时间戳，不推进（没有上一帧可算 dt）
        if (lastFlingFrameNanos == 0L) {
            lastFlingFrameNanos = frameTimeNanos;
            choreographer.postFrameCallback(new Choreographer.FrameCallback() {
                @Override public void doFrame(long t) {
                    if (token == motionToken && flinging) flingStep(t, token);
                }
            });
            return;
        }
        // 真实帧间隔（秒），夹到合理范围避免切后台回来后一帧跳很远
        float dt = (frameTimeNanos - lastFlingFrameNanos) / 1_000_000_000f;
        lastFlingFrameNanos = frameTimeNanos;
        dt = Math.max(0.001f, Math.min(dt, 0.05f));

        boolean bounced = false;
        curBallX += velX * dt;
        curBallY += velY * dt;
        float minX = -ballSizePx * 0.7f;
        float maxX = screenW - ballSizePx * 0.3f;
        float minY = 0f;
        float maxY = screenH - ballSizePx;
        if (curBallX < minX) { curBallX = minX; velX = -velX * BOUNCE_FACTOR; bounced = true; }
        if (curBallX > maxX) { curBallX = maxX; velX = -velX * BOUNCE_FACTOR; bounced = true; }
        if (curBallY < minY) { curBallY = minY; velY = -velY * BOUNCE_FACTOR; bounced = true; }
        if (curBallY > maxY) { curBallY = maxY; velY = -velY * BOUNCE_FACTOR; bounced = true; }
        if (bounced) {
            long now = System.currentTimeMillis();
            if (now - lastFlingEdgeVibrateMs > 70) {
                lastFlingEdgeVibrateMs = now;
                vibrateSnap(); // 主球甩动撞边也震一下，和体感球一致
            }
        }
        updateBallWindow();
        // 速度耗尽，或反弹过且已明显减速（避免贴边无限颤抖）
        if ((Math.abs(velX) < VELOCITY_SLOP && Math.abs(velY) < VELOCITY_SLOP)
                || (bounced && Math.abs(velX) < VELOCITY_SLOP * 2f)) {
            flinging = false;
            settleBall(Math.max(dp(20), ballSizePx * 0.35f));
            return;
        }
        // 摩擦系数原为"每 16ms"衰减，按真实 dt 换算，保证不同帧率手感一致
        float friction = (float) Math.pow(FLING_FRICTION, dt / 0.016f);
        velX *= friction;
        velY *= friction;
        choreographer.postFrameCallback(new Choreographer.FrameCallback() {
            @Override public void doFrame(long t) {
                if (token == motionToken && flinging) flingStep(t, token);
            }
        });
    }

    /** 根据当前落点决定边缘吸附 / 顶部守卫 / 普通停靠（带动画）。 */
    private void settleBall(float edgeThreshold) {
        // 注意：底部隐藏判定在 handleBallDrop 已经做过；这里只做边缘与顶部。
        if (curBallX < edgeThreshold) {
            if (Prefs.getLeftEdgeBehavior(this) == Prefs.EDGE_RECALL) hideBallToRecall();
            else snapToEdge(-1);
        } else if (curBallX + ballSizePx > screenW - edgeThreshold) {
            if (Prefs.getRightEdgeBehavior(this) == Prefs.EDGE_RECALL) hideBallToRecall();
            else snapToEdge(1);
        } else {
            setBallState(STATE_NORMAL);
            edgeSide = 0;
            applyBallAlpha();
            float targetY = curBallY;
            if (targetY < topGuardPx()) targetY = topGuardPx();
            // 顶部守卫过渡用动画而非瞬移；普通停靠无需动画（已跟手到落点）
            if (targetY != curBallY) {
                animateBallTo(curBallX, targetY, SNAP_DURATION_MS, true);
            } else {
                updateBallWindow();
                saveBallPositionRel();
                scheduleAutoHideIfNeeded();
            }
        }
    }

    /** 把球平滑移动到目标位置；save=true 时动画完成后记住位置并重排回睡。对齐 vsync。 */
    private void animateBallTo(final float targetX, final float targetY, final long duration,
                               final boolean save) {
        cancelMotion();
        motionToken++;
        final int token = motionToken;
        final float fromX = curBallX, fromY = curBallY;
        flingStartNanos = 0L;
        snapAnimating = true;
        choreographer.postFrameCallback(new Choreographer.FrameCallback() {
            @Override public void doFrame(long frameTimeNanos) {
                if (token != motionToken || !snapAnimating || !ballAttached) return;
                if (flingStartNanos == 0L) flingStartNanos = frameTimeNanos;
                float t = Math.min(1f, (frameTimeNanos - flingStartNanos) / (float) (duration * 1_000_000L));
                float eased = 1f - (float) Math.pow(1f - t, 3); // ease-out
                curBallX = fromX + (targetX - fromX) * eased;
                curBallY = fromY + (targetY - fromY) * eased;
                updateBallWindow();
                if (t < 1f) {
                    choreographer.postFrameCallback(this);
                } else {
                    curBallX = targetX;
                    curBallY = targetY;
                    updateBallWindow();
                    snapAnimating = false;
                    if (save) {
                        saveBallPositionRel();
                        scheduleAutoHideIfNeeded();
                    }
                }
            }
        });
    }

    /** 取消所有进行中的运动动画（惯性/吸附）。递增令牌使在途的帧回调自动失效。 */
    private void cancelMotion() {
        motionToken++;
        flinging = false;
        snapAnimating = false;
        flingHandler.removeCallbacksAndMessages(null);
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** 顶部守卫常驻动画版：从当前位置吸附到边缘（速度衰减配合 overshoot）。 */
    private void snapToEdge(int side) {
        edgeSide = side;
        setBallState(STATE_EDGE);
        Prefs.setEdgeSide(this, side);
        refreshShakeSensor();
        float targetX;
        if (side < 0) {
            targetX = -ballSizePx * (1f - EDGE_VISIBLE_FRACTION);
        } else {
            targetX = screenW - ballSizePx * EDGE_VISIBLE_FRACTION;
        }
        // 顶部守卫也要覆盖到角落：左右边缘吸附时若 y 在顶部带区（状态栏触摸热区），
        // 球会被状态栏盖住而无法拖动。把 y 下限抬到 topGuard，左右上角同样适用。
        // 注意：修正值作为动画的目标传入，不要提前写进 curBallY——否则 animateBallTo
        // 的 fromY 已是修正值，y 方向没有位移可插值，两个上角会表现为瞬移而非平滑回弹。
        float targetY = Math.max(topGuardPx(), Math.min(curBallY, screenH - ballSizePx));
        applyBallAlpha();
        // 吸附完成也要保存位置：以前 save=false 会让 Prefs 里留着吸附前的旧比例，
        // 之后遇到配置变化或进程重启，球会跳回吸附前的位置
        animateBallTo(targetX, targetY, SNAP_DURATION_MS, true);
    }

    // ---------------------------------------------------------------- 隐藏 + 召回点

    private void hideBallToRecall() {
        // v292 残影修复：藏球时摇杆层若还挂着先拆掉——全屏不可触窗留屏上就是残影
        // （主人实机：长按/手势期间自动隐藏等路径漏拆摇杆层，点残影无反应）
        if (joystickAttached) cancelGesture();
        setBallState(STATE_HIDDEN);
        refreshShakeSensor();
        // 记住当前位置以便召回（相对比例）
        saveBallPositionRel();
        forceRemoveMenu();

        // 球淡出后移除。先 cancel 掉 ACTION_UP 遗留的缩放动画——它带着 OvershootInterpolator，
        // 若复用同一个 ViewPropertyAnimator，淡出会继承 overshoot 使 alpha 瞬间冲过 0，
        // 表现得像"直接消失"。这里显式用普通插值器做 180ms 淡出 + 轻微收缩，与召回淡入呼应。
        final NavBallView fading = ballView;
        final int gen = ballGeneration;
        if (fading != null) {
            fading.animate().cancel();
            fading.animate().alpha(0f).scaleX(0.92f).scaleY(0.92f)
                    .setDuration(180)
                    .setInterpolator(new DecelerateInterpolator())
                    .withEndAction(() -> {
                        // 只有代次未变（期间没有被召回/重建）才移除球。
                        // 一旦 showBall 递增令牌，这个回调就放弃移除，避免把召回的球又删掉。
                        if (gen == ballGeneration && ballView == fading) {
                            removeBallViewOnly();
                        }
                    }).start();
        } else {
            removeBallViewOnly();
        }
        showRecallDot();
    }

    private void showRecallDot() {
        // 触摸区 = max(固定值, 点径+四周各 10dp 余量)：给 elevation 阴影留画布，
        // 否则点尺寸调最大时 outline 圆顶到视图边、阴影被窗整圈裁掉（v288 实机抓）
        float recallSize = Math.max(dp(RECALL_SIZE_DP),
                dp(Prefs.getRecallSizeDp(this) + 20f));
        float rx = Math.max(dp(4), Math.min(curBallX + ballSizePx / 2f - recallSize / 2f,
                screenW - recallSize - dp(4)));
        float ry = screenH - recallSize - dp(6);

        if (!recallAttached) {
            recallDotView = new RecallDotView(this);
            recallDotView.setShadowElevation(Prefs.getBoolPref(this, Prefs.KEY_RECALL_SHADOW)); // v156 阴影开关
            recallParams = new WindowManager.LayoutParams(
                    (int) recallSize, (int) recallSize,
                    overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            recallParams.gravity = Gravity.TOP | Gravity.START;
            applyFullDisplay(recallParams);
            recallDotView.setOnTouchListener((v, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                    recallBall();
                    return true;
                }
                return true;
            });
            windowManager.addView(recallDotView, recallParams);
            recallAttached = true;
            // 淡入，避免突兀
            recallDotView.setAlpha(0f);
            recallDotView.animate().alpha(1f).setDuration(300).start();
        }
        applyRecallStyle(recallDotView);
        recallParams.width = (int) recallSize;
        recallParams.height = (int) recallSize;
        recallParams.x = (int) rx;
        recallParams.y = (int) ry;
        if (recallAttached) {
            try {
                windowManager.updateViewLayout(recallDotView, recallParams);
            } catch (Exception ignored) {
            }
        }
        // #8 同时铺一条全宽隐形触摸带：找不到小圆点时，在底部任意处点按/上滑都能召回
        showRecallStrip();
    }

    /** 服务重建后恢复杀前球态（v292）：半隐藏→回边缘半隐藏；召回点→球保持隐藏只显召回点。 */
    private void applyBootBallState(int state, int side) {
        // 先取消 showBall 刚起的淡入动画：否则它在途把 alpha 拉回 full，半隐藏姿态被动画顶掉
        if (ballView != null) ballView.animate().cancel();
        if (state == STATE_EDGE) {
            setBallState(STATE_EDGE);
            Prefs.setEdgeSide(this, side);
            edgeSide = side;
            curBallX = side < 0
                    ? -ballSizePx * (1f - EDGE_VISIBLE_FRACTION)
                    : screenW - ballSizePx * EDGE_VISIBLE_FRACTION;
            updateBallWindow();
            applyBallAlpha();
        } else if (state == STATE_HIDDEN) {
            // 球刚被 showBall 挂上：alpha 先压 0，淡出动画不闪
            if (ballView != null) ballView.setAlpha(0f);
            hideBallToRecall();
        }
    }

    private void recallBall() {
        removeRecall();
        showBall(true);
    }

    private void removeRecall() {
        removeRecallStrip();
        if (recallAttached && recallDotView != null) {
            try {
                windowManager.removeViewImmediate(recallDotView);
            } catch (Exception ignored) {
            }
        }
        recallAttached = false;
        recallDotView = null;
        recallParams = null;
    }

    /** #8 全宽隐形触摸带：仅拦截底部一条窄带，点按或明显上滑即召回球。 */
    private void showRecallStrip() {
        if (recallStripAttached) {
            // 已附加：屏幕尺寸/密度变化后重定位（旋转时 y 需按新屏高重算）
            if (recallStripParams != null) {
                int stripH = (int) dp(RECALL_STRIP_H_DP);
                recallStripParams.height = stripH;
                recallStripParams.width = WindowManager.LayoutParams.MATCH_PARENT;
                recallStripParams.y = screenH - stripH;
                try {
                    windowManager.updateViewLayout(recallStrip, recallStripParams);
                } catch (Exception ignored) {
                }
            }
            return;
        }
        recallStrip = new View(this);
        // 完全透明、不绘制任何东西；只作为触摸热区
        recallStrip.setBackgroundColor(Color.TRANSPARENT);

        final float[] stripDownY = new float[1];
        recallStrip.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    stripDownY[0] = mapTouchY(event.getRawY());
                    return true;
                case MotionEvent.ACTION_UP: {
                    // 点按即召回（最兜底、最不易失败）；上滑更不用说。
                    // 这条带只有贴底 16dp、位于系统手势区，点按召回不会额外抢占应用可交互区域。
                    recallBall();
                    return true;
                }
                case MotionEvent.ACTION_MOVE:
                    return true;
            }
            return true;
        });

        int stripH = (int) dp(RECALL_STRIP_H_DP);
        recallStripParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, stripH,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        recallStripParams.gravity = Gravity.TOP | Gravity.START;
        recallStripParams.x = 0;
        recallStripParams.y = screenH - stripH;
        applyFullDisplay(recallStripParams);
        try {
            windowManager.addView(recallStrip, recallStripParams);
            recallStripAttached = true;
        } catch (Exception ignored) {
            recallStripAttached = false;
        }
    }

    private void removeRecallStrip() {
        if (recallStripAttached && recallStrip != null) {
            try {
                windowManager.removeViewImmediate(recallStrip);
            } catch (Exception ignored) {
            }
        }
        recallStripAttached = false;
        recallStrip = null;
        recallStripParams = null;
    }

    // ---------------------------------------------------------------- 菜单

    private void openMenu() {
        if (menuOpen) return;
        updateScreenSize();

        menuContainer = new FrameLayout(this);
        menuContainer.setBackgroundColor(Color.TRANSPARENT);
        menuContainer.setOnClickListener(v -> removeMenu()); // 点空白处收起

        menuPanel = new LinearLayout(this);
        menuPanel.setOrientation(LinearLayout.VERTICAL);
        menuBg = new ImageBackgroundDrawable(0xFFF2F3F5, dp(16));
        menuBg.setCornerRadius(dp(16));
        menuPanel.setBackground(menuBg);
        menuPanel.setPadding((int) dp(8), (int) dp(10), (int) dp(8), (int) dp(10));
        menuPanel.setElevation(Prefs.getBoolPref(this, Prefs.KEY_MENU_SHADOW) ? dp(8) : 0); // v156 开关化
        menuLabelViews.clear();
        menuIconViews.clear();

        // 菜单项放进可滚动容器：条目过多时菜单可在屏内滚动，不再顶出屏幕
        ScrollView menuScroll = new ScrollView(this);
        menuScroll.setVerticalScrollBarEnabled(false);
        LinearLayout itemsBox = new LinearLayout(this);
        itemsBox.setOrientation(LinearLayout.VERTICAL);

        // #13：菜单项从配置读取（顺序即显示顺序），每项含动作ID+可选参数
        String csv = Prefs.getMenuActions(this);
        for (String binding : csv.split(",")) {
            binding = binding.trim();
            if (binding.isEmpty()) continue;
            String actionId = ActionRegistry.actionIdOf(binding);
            ActionRegistry.Action action = ActionRegistry.find(actionId);
            if (action == null || !action.available()) continue; // 跳过无效/当前系统不支持的动作
            final String itemBinding = binding;
            itemsBox.addView(makeMenuItem(ActionRegistry.iconDrawable(this, binding),
                    ActionRegistry.name(this, binding),
                    () -> runAction(itemBinding),
                    !ActionRegistry.usesAppIcon(actionId)));
        }
        menuScroll.addView(itemsBox);
        menuPanel.addView(menuScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        applyMenuStyle(); // 菜单项加完后再应用配色，图标/文字才能随白/灰底反转

        // 预测量：先测菜单自然高度，超过上限则把滚动容器高度固定到上限后重测
        int maxMenuH = (int) Math.max(dp(120), screenH * 0.7f);
        menuScroll.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        if (menuScroll.getMeasuredHeight() > maxMenuH) {
            ViewGroup.LayoutParams sp = menuScroll.getLayoutParams();
            sp.height = maxMenuH;
            menuScroll.setLayoutParams(sp);
        }
        menuPanel.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int mw = menuPanel.getMeasuredWidth();
        int mh = menuPanel.getMeasuredHeight();

        float ballCenterX = curBallX + ballSizePx / 2f;
        float ballCenterY = curBallY + ballSizePx / 2f;
        float menuX, menuY;
        if (ballCenterX < screenW / 2f) {
            menuX = curBallX + ballSizePx + dp(MENU_GAP_DP);
        } else {
            menuX = curBallX - mw - dp(MENU_GAP_DP);
        }
        menuX = Math.max(dp(8), Math.min(menuX, screenW - mw - dp(8)));
        menuY = ballCenterY - mh / 2f;
        menuY = Math.max(dp(8), Math.min(menuY, screenH - mh - dp(8)));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.leftMargin = (int) menuX;
        lp.topMargin = (int) menuY;
        menuContainer.addView(menuPanel, lp);

        menuParams = new WindowManager.LayoutParams(
                screenW, screenH,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        menuParams.gravity = Gravity.TOP | Gravity.START;
        menuParams.x = 0;
        menuParams.y = 0;
        applyFullDisplay(menuParams);
        windowManager.addView(menuContainer, menuParams);
        menuOpen = true;

        // #6 出场：透明度直接设定（不进动画，避免拖动时被旧目标拽回），动画只做缩放位移
        menuPanel.setAlpha(Prefs.getMenuAlpha(this));
        menuPanel.setScaleX(0.86f);
        menuPanel.setScaleY(0.86f);
        menuPanel.setPivotX(ballCenterX < screenW / 2f ? 0f : menuPanel.getWidth());
        menuPanel.setPivotY(menuPanel.getHeight() / 2f);
        menuPanel.setTranslationX(ballCenterX < screenW / 2f ? -dp(12) : dp(12));
        menuPanel.animate().scaleX(1f).scaleY(1f).translationX(0f)
                .setDuration(MENU_ANIM_MS).setInterpolator(new OvershootInterpolator(0.8f)).start();
    }

    /** 菜单配色 / 透明度实时生效；白/灰底时前景转深色、按压高亮也转深色。 */
    private void applyMenuStyle() {
        if (menuBg == null) return;
        int idx = Prefs.effectiveColorIndex(this, Prefs.getMenuColorIndex(this));
        int alpha = (int) (Prefs.getMenuAlpha(this) * 255);
        int rgb = Prefs.paletteColorArgb(idx);
        boolean imageMode = Prefs.getMenuMode(this) == Prefs.MODE_IMAGE;


        if (menuBg instanceof ImageBackgroundDrawable) {
            ImageBackgroundDrawable ib = (ImageBackgroundDrawable) menuBg;
            int mask = Prefs.getMask(this, Prefs.KEY_MASK_MENU);
            boolean darkMask = Prefs.getMaskColor(this, Prefs.KEY_MASK_COLOR_MENU) == Prefs.MASK_BLACK;
            ib.configure(imageMode ? Prefs.getMenuImage(this) : null,
                    imageMode ? mask : 0, darkMask,
                    (alpha << 24) | (rgb & 0x00FFFFFF), dp(16));
        } else {
            menuBg.setColor((alpha << 24) | (rgb & 0x00FFFFFF));
        }
        if (menuPanel != null) {
            // v157 修：applyMenuStyle 每次跑会覆盖开关值，此处也开关化（v156 漏改这处致菜单开关无效）
            menuPanel.setElevation(Prefs.getBoolPref(this, Prefs.KEY_MENU_SHADOW) ? dp(8) : 0);
            // View alpha 承载整体透明度：纯色/图片模式都生效，且是实际生效的通道
            menuPanel.setAlpha(Prefs.getMenuAlpha(this));
        }

        // 文字色：图片模式按遮罩颜色定（黑遮罩→浅字，白遮罩→深字）；纯色模式按黑白灰定
        boolean darkFg;
        if (imageMode) {
            darkFg = Prefs.getMaskColor(this, Prefs.KEY_MASK_COLOR_MENU) == Prefs.MASK_WHITE;
        } else {
            darkFg = Prefs.isLightPalette(idx);
        }
        menuFgColor = darkFg ? 0xFF202225 : 0xFFEDEDF2;
        menuPressColor = darkFg ? 0x22000000 : 0x22FFFFFF;
        for (TextView tv : menuLabelViews) tv.setTextColor(menuFgColor);
        for (ImageView iv : menuIconViews) {
            if ("no_tint".equals(iv.getTag())) continue; // 真实应用图标不反色
            if (darkFg) iv.setColorFilter(0xFF202225);
            else iv.clearColorFilter();
        }
    }

    private View makeMenuItem(int iconRes, String label, int globalAction) {
        return makeMenuItem(iconRes, label, () -> performGlobalNav(globalAction));
    }

    private View makeMenuItem(int iconRes, String label, Runnable onClick) {
        return makeMenuItem(ContextCompat.getDrawable(this, iconRes), label, onClick, true);
    }

    private View makeMenuItem(android.graphics.drawable.Drawable iconDrawable, String label, Runnable onClick,
                              boolean tintIcon) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding((int) dp(10), (int) dp(9), (int) dp(14), (int) dp(9));
        GradientDrawable itemBg = new GradientDrawable();
        itemBg.setCornerRadius(dp(12));
        row.setBackground(itemBg); // 按压高亮直接改这个 drawable 的颜色

        ImageView icon = new ImageView(this);
        icon.setImageDrawable(iconDrawable);
        if (!tintIcon) icon.setTag("no_tint");
        int iconBox = (int) dp(34);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(iconBox, iconBox);
        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        icon.setPadding((int) dp(6), (int) dp(6), (int) dp(6), (int) dp(6));
        row.addView(icon, iconLp);
        menuIconViews.add(icon);

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(menuFgColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tvLp.leftMargin = (int) dp(10);
        row.addView(tv, tvLp);
        menuLabelViews.add(tv);

        row.setOnClickListener(v -> {
            removeMenu();
            onClick.run();
        });
        attachPressHighlight(row, itemBg);
        return row;
    }

    /**
     * #5 按压反馈（方案2）：按下时行底色淡入为按压高亮色，抬起淡出回透明。
     * 高亮色由配色决定——白/灰底用深色、黑底用浅色，不动尺寸不缩放。
     */
    private void attachPressHighlight(final View view, final GradientDrawable bg) {
        attachPressHighlight(view, bg, false);
    }

    private void attachPressHighlight(final View view, final GradientDrawable bg, final boolean panel) {
        view.setOnTouchListener((v, event) -> {
            int hi = panel ? panelPressColor : menuPressColor;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                case MotionEvent.ACTION_MOVE:
                    animateDrawableColor(bg, Color.TRANSPARENT, hi);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    animateDrawableColor(bg, hi, Color.TRANSPARENT);
                    break;
            }
            return false; // 不拦截，让 onClick 照常工作
        });
    }

    /** 用 ValueAnimator 在两色间过渡 GradientDrawable 的填充色。 */
    private void animateDrawableColor(final GradientDrawable bg, int from, int to) {
        ValueAnimator anim = ValueAnimator.ofObject(new ArgbEvaluator(), from, to);
        anim.addUpdateListener(a -> bg.setColor((Integer) a.getAnimatedValue()));
        anim.setDuration(PRESS_ANIM_MS).start();
    }

    private void performGlobalNav(int globalAction) {
        // 截屏前统一隐藏浮层（面板/球），避免被截进截图；2 秒后淡入恢复。
        // 所有入口（侧面板快键/球菜单/手势）的截屏都走这里，一处覆盖。
        final boolean isScreenshot =
                globalAction == android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT;
        if (isScreenshot) hideOverlaysForScreenshot();

        if (NavBallAccessibilityService.isAvailable()) {
            boolean ok = NavBallAccessibilityService.getInstance().performNav(globalAction);
            if (!ok) {
                // 个别 ROM 的 SystemUI 不响应全局动作时给个提示，不做手势模拟回退
                Toast.makeText(this, R.string.nav_fail, Toast.LENGTH_LONG).show();
            }
        } else {
            Toast.makeText(this, R.string.need_accessibility, Toast.LENGTH_LONG).show();
            Intent i = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        }

        if (isScreenshot) scheduleRestoreBallAfterScreenshot();
    }

    /** 截屏前：无动画立即收起菜单/面板 + 临时隐藏球（保留 ballView/位置/状态）。 */
    private void hideOverlaysForScreenshot() {
        // 球菜单项点击时先走了 removeMenu()（带淡出动画），这里把残影窗口强制清掉
        if (menuClosingContainer != null) {
            try {
                windowManager.removeViewImmediate(menuClosingContainer);
            } catch (Exception ignored) {
            }
            menuClosingContainer = null;
        }
        closeSidePanel(false); // 无动画，立即 removeView
        if (ballAttached) {
            removeBallViewOnly();
            screenshotBallHidden = true;
        } else {
            screenshotBallHidden = false;
        }
    }

    /** 截屏后 2 秒淡入恢复球（覆盖系统截屏的异步时机）。 */
    private void scheduleRestoreBallAfterScreenshot() {
        screenshotHandler.postDelayed(() -> {
            if (!screenshotBallHidden) return;
            screenshotBallHidden = false;
            if (ballView != null && ballParams != null && !ballAttached) {
                try {
                    windowManager.addView(ballView, ballParams);
                    ballAttached = true;
                    // v306：与 showBall 淡入同因——同 turn 起 ViewPropertyAnimator 不跑帧，改 ValueAnimator
                    ballView.setAlpha(0f);
                    final NavBallView rv = ballView;
                    final float rtarget = normalAlpha;
                    ValueAnimator ra = ValueAnimator.ofFloat(0f, rtarget);
                    ra.setDuration(200);
                    ra.addUpdateListener(a -> rv.setAlpha((Float) a.getAnimatedValue()));
                    ra.start();
                } catch (Exception e) {
                    showBall(false);
                }
            }
        }, 2000L);
    }

    private void removeMenu() {
        if (menuOpen && menuContainer != null) {
            final FrameLayout container = menuContainer;
            final LinearLayout panel = menuPanel;
            menuOpen = false;
            menuContainer = null;
            menuPanel = null;
            menuClosingContainer = container;
            if (panel != null) {
                // #6 退场：反向淡出 + 轻微缩放，动画结束再移除窗口
                panel.animate().alpha(0f).scaleX(0.9f).scaleY(0.9f)
                        .setDuration(MENU_ANIM_MS)
                        .setInterpolator(new DecelerateInterpolator(1.5f))
                        .withEndAction(() -> {
                            try {
                                windowManager.removeViewImmediate(container);
                            } catch (Exception ignored) {
                            }
                            if (menuClosingContainer == container) menuClosingContainer = null;
                        }).start();
            } else {
                try {
                    windowManager.removeViewImmediate(container);
                } catch (Exception ignored) {
                }
                menuClosingContainer = null;
            }
        } else {
            menuOpen = false;
            menuContainer = null;
            menuPanel = null;
        }
        scheduleAutoHideIfNeeded(); // 菜单收起也算"交互结束"，重新计时
    }

    /** 立即移除菜单（无动画），用于服务销毁、球体隐藏等需要干净清理的场景。 */
    private void forceRemoveMenu() {
        menuHandler.removeCallbacksAndMessages(null);
        if (menuContainer != null) {
            try {
                windowManager.removeViewImmediate(menuContainer);
            } catch (Exception ignored) {
            }
        }
        if (menuClosingContainer != null) {
            try {
                windowManager.removeViewImmediate(menuClosingContainer);
            } catch (Exception ignored) {
            }
            menuClosingContainer = null;
        }
        menuOpen = false;
        menuContainer = null;
        menuPanel = null;
    }

    // ---------------------------------------------------------------- 工具

    // ---------------------------------------------------------------- 侧面板

    private FrameLayout panelContainer;
    private FrameLayout panelClosingContainer; // 正在播退场动画、待移除的旧窗口（防预览快速交替累积）
    private LinearLayout strip;
    private GradientDrawable stripBg;
    private View panelDivider;
    private int panelPressColor = 0x22FFFFFF;
    private final List<ImageView> quickIconViews = new ArrayList<>();
    private boolean panelOpen = false;
    private boolean panelEditMode = false;       // 面板应用列是否处于编辑态（增删排序）
    private ViewGroup panelAppCol;               // 当前面板应用列容器（编辑态重建用，单列 LinearLayout / 双列 GridLayout）
    private int panelCols = 1;                   // 应用列显示列数（#26）：1 单列 / 2 双列
    private android.app.AlertDialog addDialog;   // 添加应用选择器
    private String pendingAddPkg;                // 刚添加的应用 pkg，重建时播放大动画
    private ScrollView panelScroll;              // 面板应用列滚动容器（拖动到边缘自动滚动用）
    private final Handler dragHandler = new Handler(Looper.getMainLooper());
    private Runnable dragAutoScroll;             // 拖拽边缘自动滚动循环
    private float panelScale = 1f; // 面板宽度相对基准 48dp 的缩放因子，图标/内边距/圆角统一绑定
    private float panelPreviewBaseScale = 1.25f; // 预览开始时的缩放基准，用于等比 scale 预览

    /**
     * #26 尺寸解耦：最终面板宽高 = 基准宽/长 × 缩放系数（默认缩放 1.25 对应旧版观感，故除以 1.25 归一）。
     * 横屏修正：手机横过来后可用高度只剩竖屏的一半左右，而快键/图标按 dp 固定大小，
     * 所以长度按「竖屏算出的物理长度」固定，横屏放不下就截到可用高度上限（撑满）。
     * 盒子那种原生横屏（rotation 0）不算旋转横屏，仍按当前高度百分比算。
     */
    private int[] panelStripSize() {
        float scaleFactor = panelScale / Prefs.DEFAULT_PANEL_SCALE;
        int stripW = (int) dp(Prefs.getPanelWidthDp(this) * scaleFactor);
        int topBound = statusBarHeightPx() + (int) dp(8);
        int bottomBound = screenH - (int) dp(40);
        int availH = Math.max((int) dp(240), bottomBound - topBound);
        float pct = Prefs.getPanelHeightPct(this);
        int stripH = (int) (availH * pct * scaleFactor);
        if (isRotatedLandscape()) {
            // 竖屏高度 = 横屏时的屏幕宽 screenW；放不下就截到可用高度（铺满）
            int portraitAvailH = Math.max((int) dp(240), screenW - topBound - (int) dp(40));
            int fixedH = (int) (portraitAvailH * pct * scaleFactor);
            stripH = Math.min(availH, fixedH);
        }
        return new int[]{stripW, stripH, topBound, availH};
    }

    /** 手机被横过来（rotation 90/270）；原生横屏/外接屏（rotation 0）返回 false。 */
    private boolean isRotatedLandscape() {
        try {
            int rot = windowManager.getDefaultDisplay().getRotation();
            return rot == android.view.Surface.ROTATION_90
                    || rot == android.view.Surface.ROTATION_270;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public void openSidePanel() {
        openSidePanel(false);
    }

    /** noAnim：预览重建时用，跳过入场滑入动画，避免拖动滑条时面板反复闪动。 */
    private void openSidePanel(boolean noAnim) {
        if (panelOpen || !Settings.canDrawOverlays(this)) return;
        // 先清掉可能正在播退场动画的旧窗口，避免快速交替时多个面板叠加
        if (panelClosingContainer != null) {
            try { windowManager.removeViewImmediate(panelClosingContainer); } catch (Exception ignored) {}
            panelClosingContainer = null;
        }
        updateScreenSize();

        // #2 宽度 = 整体缩放因子（图标/内边距/圆角同步绑定），高度 = 竖条长度百分比
        panelScale = Prefs.getPanelScale(this); // #26：缩放改由独立滑条驱动，宽度只管宽度

        panelContainer = new FrameLayout(this);
        panelContainer.setBackgroundColor(Color.TRANSPARENT);
        panelContainer.setClickable(true);
        panelContainer.setOnClickListener(v -> {
            if (panelEditMode) exitPanelEditMode(); // 编辑态点空白=完成编辑，不关面板
            else closeSidePanel();
        });
        // 返回键跟点空白同语义：编辑态先退编辑，再按关面板
        panelContainer.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == android.view.KeyEvent.KEYCODE_BACK
                    && event.getAction() == android.view.KeyEvent.ACTION_UP) {
                if (panelEditMode) exitPanelEditMode();
                else closeSidePanel();
                return true;
            }
            return false;
        });

        strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.VERTICAL);
        strip.setGravity(Gravity.CENTER_HORIZONTAL);
        stripBg = new ImageBackgroundDrawable(0xFFF2F3F5, dp(20 * panelScale));
        stripBg.setCornerRadius(dp(20 * panelScale));
        strip.setBackground(stripBg);
        strip.setPadding((int) dp(6 * panelScale), (int) dp(8 * panelScale),
                (int) dp(6 * panelScale), (int) dp(8 * panelScale));

        // 显示模式（#26）：快键区与应用列都跟随列数
        panelCols = Prefs.getPanelColumns(this);

        // 顶部快键：读取自定义配置循环渲染，点击统一走 runAction（#25）；双列时两列排布
        ViewGroup quickArea;
        if (panelCols >= 2) {
            android.widget.GridLayout g = new android.widget.GridLayout(this);
            g.setColumnCount(2);
            quickArea = g;
        } else {
            LinearLayout q = new LinearLayout(this);
            q.setOrientation(LinearLayout.VERTICAL);
            quickArea = q;
        }
        for (String s : Prefs.getPanelQuick(this).split(",")) {
            s = s.trim();
            if (s.isEmpty()) continue;
            final String binding = s;
            String id = ActionRegistry.actionIdOf(binding);
            ActionRegistry.Action action = ActionRegistry.find(id);
            if (action == null || !action.available()) continue; // 低版本不支持的动作跳过
            boolean isAppIcon = ActionRegistry.usesAppIcon(id);
            // #4：侧面板快键里绑定「截屏」的那一格，短按截屏 / 长按开始录屏
            View qrow = ActionRegistry.A_SCREENSHOT.equals(id)
                    ? makeScreenshotQuickRow(ActionRegistry.iconDrawable(this, binding), binding, !isAppIcon)
                    : makePanelRow(ActionRegistry.iconDrawable(this, binding),
                            () -> runAction(binding), !isAppIcon);
            if (quickArea instanceof android.widget.GridLayout) {
                android.widget.GridLayout.LayoutParams glp = new android.widget.GridLayout.LayoutParams();
                int qi = quickArea.getChildCount(); // 尚未 add，当前数量即序号
                glp.columnSpec = android.widget.GridLayout.spec(qi % 2, 1f); // 显式列号 + 平分
                glp.rowSpec = android.widget.GridLayout.spec(qi / 2);
                glp.width = 0;
                glp.height = (int) dp(40 * panelScale);
                qrow.setLayoutParams(glp);
            }
            quickArea.addView(qrow);
        }
        // 快键区限高滚动：最多占可用高度的 40%，超出部分在快键区内部滚动，
        // 保证矮屏（横屏）下快键多时应用列还有位置；竖屏 8 个快键本来就放得下，外观不变。
        int[] stripMeta = panelStripSize();
        final int maxQuickH = Math.max(1, (int) (stripMeta[3] * 0.40f));
        ScrollView quickScroll = new ScrollView(this) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                super.onMeasure(widthMeasureSpec,
                        MeasureSpec.makeMeasureSpec(maxQuickH, MeasureSpec.AT_MOST));
            }
        };
        quickScroll.addView(quickArea, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        strip.addView(quickScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        strip.addView(makePanelDivider());

        // 下方可滚动应用列（滑动只发生在应用区）—— #26 单列 LinearLayout / 双列 GridLayout
        if (panelCols >= 2) {
            android.widget.GridLayout grid = new android.widget.GridLayout(this);
            grid.setColumnCount(2);
            panelAppCol = grid;
        } else {
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            panelAppCol = col;
        }
        panelAppCol.setClipChildren(false);
        fillPanelAppColumn();
        ScrollView scroll = new ScrollView(this);
        panelScroll = scroll;
        scroll.setClipChildren(false); // 拖拽时允许行移出应用列范围
        // 上下留裁切余量，滚动时边缘半行看起来像渐隐区而不是"被切坏"
        scroll.setPadding(0, (int) dp(2), 0, (int) dp(16));
        scroll.addView(panelAppCol);
        LinearLayout.LayoutParams splp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        splp.topMargin = (int) dp(2);
        strip.addView(scroll, splp);
        applyPanelStyle();

        // 定位：右缘。上界贴着状态栏下方留一点空隙；长度按百分比，在可用区间内居中。
        int[] sz = panelStripSize();
        int stripW = sz[0], stripH = sz[1], topBound = sz[2], availH = sz[3];
        int topMargin = topBound + (availH - stripH) / 2;
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(stripW, stripH);
        slp.gravity = Gravity.TOP | Gravity.START;
        slp.leftMargin = screenW - stripW - (int) dp(8);
        slp.topMargin = topMargin;
        panelStripLp = slp;
        panelContainer.addView(strip, slp);

        // 面板要可聚焦才收得到返回键（NOT_FOCUSABLE 的窗收不到键事件）
        panelParams = new WindowManager.LayoutParams(
                screenW, screenH, overlayType(),
                0,
                PixelFormat.TRANSLUCENT);
        panelParams.gravity = Gravity.TOP | Gravity.START;
        panelParams.x = 0;
        panelParams.y = 0;
        applyFullDisplay(panelParams);
        windowManager.addView(panelContainer, panelParams);
        // 容器自聚焦：键事件才派发到它的 OnKeyListener（BACK 关面板/退编辑）
        panelContainer.setFocusable(true);
        panelContainer.setFocusableInTouchMode(true);
        panelContainer.requestFocus();
        panelOpen = true;

        // 从右缘滑入：透明度直接设定（不进动画，避免拖动时被旧目标拽回），动画只做位移
            strip.setAlpha(Prefs.getPanelAlpha(this));
            // v290：阴影再重一档要悬浮感；v156 阴影开关
            strip.setElevation(Prefs.getBoolPref(this, Prefs.KEY_PANEL_SHADOW) ? dp(20) : 0);
            if (noAnim) {
            strip.setTranslationX(0f);
        } else {
            strip.setTranslationX(dp(90));
            strip.animate().translationX(0f).setDuration(180).start();
        }
    }

    private void closeSidePanel() {
        closeSidePanel(true);
    }

    /** 收起面板；animate=true 时播和唤出对称的滑出+淡出动画再移除窗口。 */
    private void closeSidePanel(boolean animate) {
        if (panelContainer == null) return;
        final FrameLayout container = panelContainer;
        panelContainer = null;
        panelOpen = false;
        LinearLayout s = strip;
        strip = null;
        stripBg = null;
        panelStripLp = null;
        panelDivider = null;
        panelEditMode = false;
        panelAppCol = null;
        panelScroll = null;
        pendingAddPkg = null;
        stopAutoScroll();
        if (addDialog != null) { try { addDialog.dismiss(); } catch (Throwable ignored) { } addDialog = null; }
        quickIconViews.clear();
        if (animate && s != null) {
            panelClosingContainer = container;
            s.animate().alpha(0f).translationX(dp(90)).setDuration(180)
                    .withEndAction(() -> {
                        try {
                            windowManager.removeViewImmediate(container);
                        } catch (Exception ignored) {
                        }
                        if (panelClosingContainer == container) panelClosingContainer = null;
                    }).start();
        } else {
            panelClosingContainer = null;
            try {
                windowManager.removeViewImmediate(container);
            } catch (Exception ignored) {
            }
        }
    }

    /** 侧面板配色 / 透明度实时生效；白底时快键图标反色成深色。 */
    private void applyPanelStyle() {
        if (strip == null || stripBg == null) return;
        int idx = Prefs.effectiveColorIndex(this, Prefs.getPanelColorIndex(this));
        int alpha = (int) (Prefs.getPanelAlpha(this) * 255);
        int rgb = Prefs.panelColorArgb(idx);
        boolean imageMode = Prefs.getPanelMode(this) == Prefs.MODE_IMAGE;

        if (stripBg instanceof ImageBackgroundDrawable) {
            ImageBackgroundDrawable ib = (ImageBackgroundDrawable) stripBg;
            int mask = Prefs.getMask(this, Prefs.KEY_MASK_PANEL);
            boolean darkMask = Prefs.getMaskColor(this, Prefs.KEY_MASK_COLOR_PANEL) == Prefs.MASK_BLACK;
            ib.configure(imageMode ? Prefs.getPanelImage(this) : null,
                    imageMode ? mask : 0, darkMask,
                    (alpha << 24) | (rgb & 0x00FFFFFF), dp(20 * panelScale));
        } else {
            stripBg.setColor((alpha << 24) | (rgb & 0x00FFFFFF));
        }
        // View alpha 承载整体透明度（纯色/图片模式都生效）
        if (strip != null) strip.setAlpha(Prefs.getPanelAlpha(this));

        // 图标/按压/分割线明暗：图片模式按遮罩颜色（白遮罩→深图标），纯色模式按黑白灰
        final boolean lightSurface = imageMode
                ? (Prefs.getMaskColor(this, Prefs.KEY_MASK_COLOR_PANEL) == Prefs.MASK_WHITE)
                : Prefs.isLightPalette(idx);
        boolean invertIcons = lightSurface && (imageMode || idx == Prefs.COLOR_WHITE);
        panelPressColor = lightSurface ? 0x22000000 : 0x22FFFFFF;
        if (panelDivider != null) {
            panelDivider.setBackgroundColor(lightSurface ? 0x30000000 : 0x30FFFFFF);
        }
        for (ImageView iv : quickIconViews) {
            if ("no_tint".equals(iv.getTag())) continue; // 真实应用图标不反色
            if ("recording".equals(iv.getTag())) continue; // #4 录屏中红标不被反色覆盖
            if (invertIcons) iv.setColorFilter(0xFF202225);
            else iv.clearColorFilter();
        }
    }

    private View makePanelAppRow(final String pkg, final String cls) {
        // 图标按包名实时取（轻量）：缓存里不存 Drawable，避免进程重建后失效
        Drawable icon;
        try {
            icon = getPackageManager().getApplicationIcon(pkg);
        } catch (Throwable t) {
            icon = ContextCompat.getDrawable(this, IconSet.resolve(this, "settings"));
        }
        final Drawable launchIcon = icon;
        View row = makePanelRowBase(
                launchIcon,
                () -> {
                    closeSidePanel();
                    launchPanelApp(pkg, cls);
                }, false, 1f);
        // #3：普通态长按应用图标 → 快捷菜单（打开 / 小窗打开 / 应用信息 / 从面板移除）
        row.setOnLongClickListener(v -> {
            showPanelAppMenu(pkg, cls);
            return true;
        });
        return row;
    }

    /** 面板固定入口行：分屏工作台（v291：双列模式用 v158  era 的宽图标行；
     *  单列用跟应用行同构的 recents 窄图标（宽图标单列下会被裁，v245 拍板））。 */
    private View makeWorkbenchRow() {
        if (panelCols >= 2) return makeWorkbenchWideRow();
        return makePanelRowBase(
                androidx.core.content.ContextCompat.getDrawable(this, IconSet.resolve(this, "recents")),
                () -> {
                    closeSidePanel();
                    showWorkbenchPicker();
                }, true, 1f);
    }

    /** 宽图标入口行（v158 骨架，v291 双列模式恢复）：48×24 向量宽图标放 64×32dp 盒，随面板底色反色。 */
    private View makeWorkbenchWideRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(Gravity.CENTER);
        int pad = (int) dp(2 * panelScale); // 双列格窄，内边距收小
        row.setPadding(pad, pad, pad, pad);
        GradientDrawable itemBg = new GradientDrawable();
        itemBg.setColor(0x00000000);
        itemBg.setCornerRadius(dp(12 * panelScale));
        row.setBackground(itemBg); // 按压高亮直接改这个 drawable 的颜色

        ImageView iconView = new ImageView(this);
        iconView.setImageDrawable(androidx.core.content.ContextCompat.getDrawable(
                this, IconSet.resolve(this, "workbench")));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                (int) dp(64 * panelScale), (int) dp(32 * panelScale));
        row.addView(iconView, ilp);
        quickIconViews.add(iconView); // 宽图标随面板底色反色（同 tint 行）

        row.setOnClickListener(v -> {
            closeSidePanel();
            showWorkbenchPicker();
        });
        attachPressHighlight(row, itemBg, true);
        return row;
    }

    /**
     * 分屏工作台入口流程（v93 多格，主人 2026-12-29 拍板；v116 四格实装）：
     * 侧栏入口 = 多选选应用弹窗（上限 4）；
     * 旧「桌面双选 / 有前台配对」语义废除（前台应用不加入会话）。
     */
    public void showWorkbenchPicker() {
        if (!ShizukuShell.available()) {
            Toast.makeText(this, R.string.workbench_need_shizuku, Toast.LENGTH_LONG).show();
            return; // v150：Shizuku 不可用不开工作台（主人裁），提示保留
        }
        WorkbenchPickDialog.show(this, getString(R.string.wb_pick_title),
                loadLaunchableApps(this), java.util.Collections.emptyList(), 4,
                getString(R.string.wb_cap_full, 4), this::openWorkbenchWith);
    }

    /** 长按菜单「分屏工作台打开」（v116：统一 4 格，主人拍板）：长按应用预勾选并计入总数；
     *  前台应用不加入会话，旧「有前台 2 格」分档是配对语义残留，废除（前台检测线程一并去掉）。 */
    private void openWorkbenchWithPanelApp(final String pkg) {
        if (!ShizukuShell.available()) {
            Toast.makeText(this, R.string.workbench_need_shizuku, Toast.LENGTH_LONG).show();
            return;
        }
        WorkbenchPickDialog.show(this, getString(R.string.wb_pick_title),
                loadLaunchableApps(this), java.util.Collections.singletonList(pkg), 4,
                getString(R.string.wb_cap_full, 4), this::openWorkbenchWith);
    }

    /** 当前前台应用包名：Shizuku dumpsys topResumedActivity 优先（不受浮层/无障碍服务
     *  实例影响——机器上正式包+共存包两个无障碍服务同时启用，getInstance 静态实例
     *  可能被对方占用，无障碍路径不可靠）；Shizuku 不可用时退无障碍最上非自身窗口。 */
    private String currentForegroundPackage() {
        try {
            if (ShizukuShell.available()) {
                String out = ShizukuShell.exec(
                        "dumpsys activity activities 2>/dev/null | grep -m1 topResumedActivity", 3000);
                int i = out.indexOf("u0 ");
                if (i >= 0) {
                    String rest = out.substring(i + 3);
                    int j = rest.indexOf('/');
                    if (j > 0) return rest.substring(0, j).trim();
                }
            }
        } catch (Throwable ignored) {}
        try {
            NavBallAccessibilityService svc = NavBallAccessibilityService.getInstance();
            if (svc != null) {
                String s = svc.topNonSelfPackage();
                if (s != null && !s.isEmpty() && !s.equals("com.android.systemui")) return s;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /** 是否系统桌面（CATEGORY_HOME 解析）。 */
    private boolean isLauncherPackage(String pkg) {
        try {
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            android.content.pm.ResolveInfo ri = getPackageManager().resolveActivity(home,
                    android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            return ri != null && pkg.equals(ri.activityInfo.packageName);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 带包名列表进工作台（v93 多格；顺序 = 槽位顺序）。 */
    private void openWorkbenchWith(List<String> pkgs) {
        if (!ShizukuShell.available()) { // v150 兜底闸：任何入口最终都过这里
            Toast.makeText(this, R.string.workbench_need_shizuku, Toast.LENGTH_LONG).show();
            return;
        }
        try {
            Intent i = new Intent(this, VDisplaySpikeActivity.class);
            i.putExtra(VDisplaySpikeActivity.EXTRA_PKGS, pkgs.toArray(new String[0]));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, R.string.launch_fail, Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * 强制旋转（实验）流程：抓当前前台应用 → 弹 90°/270° → 进旋转容器。
     * 前台判定放后台线程（Shizuku dumpsys 有百毫秒级延迟，别冻点击）。
     */
    public void showForceRotateFlow() {
        if (!ShizukuShell.available()) {
            Toast.makeText(this, R.string.force_rotate_need_shizuku, Toast.LENGTH_LONG).show();
            return;
        }
        new Thread(() -> {
            String fg = currentForegroundPackage();
            android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
            if (fg == null || fg.equals(getPackageName()) || isLauncherPackage(fg)) {
                main.post(() -> Toast.makeText(this, R.string.force_rotate_no_foreground,
                        Toast.LENGTH_SHORT).show());
            } else {
                final String target = fg;
                main.post(() -> showForceRotateAnglePicker(target));
            }
        }, "fr-fg-detect").start();
    }

    /** 90°/270° 方向选择弹窗（从 Service 弹必须悬浮窗类型，同 showAppPickerDialog 范式）。 */
    private void showForceRotateAnglePicker(final String pkg) {
        final String[] items = {
                getString(R.string.force_rotate_angle_90),
                getString(R.string.force_rotate_angle_270)
        };
        android.app.AlertDialog dlg = new CenteredDialogs.Builder(this)
                .setTitle(R.string.act_force_rotate)
                .setItems(items, (d, which) -> startForceRotate(pkg, which == 0 ? 90 : 270))
                .setNegativeButton(R.string.cancel, null)
                .create();
        try {
            android.view.Window w = dlg.getWindow();
            if (w != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    w.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
                } else {
                    w.setType(WindowManager.LayoutParams.TYPE_PHONE);
                }
            }
        } catch (Throwable ignored) { }
        dlg.show();
    }

    /** 起旋转容器：把 pkg 搬进 VirtualDisplay，按 deg 旋转铺满物理屏。 */
    private void startForceRotate(String pkg, int deg) {
        // 容器已在后台存活：进程内换会话（同进程静态引用直接调）。不赌 WM 启动/投递语义——
        // 盒子实测 NEW_TASK 与 CLEAR_TOP 都走 task-to-front 通道、intent 落不到实例上，
        // 旧会话画面会冒充新目标（主人 2026-12-28 触发 B站 见到 TapTap 实锤）。
        ForceRotateActivity cur = ForceRotateActivity.current;
        if (cur != null && !cur.isFinishing() && cur.swapSession(pkg, deg)) {
            // 会话换完但容器还在后台：把任务拉回前台。fresh 路径靠 startActivity 带前台，
            // swap 路径不补这一步主人看到的就是桌面——目标应用被 swap 的 force-stop 从真屏
            // 杀掉、新 VD 里的它又藏在不可见容器里（主人 2026-12-28 实测：换 B 直接回桌面）。
            // intent 投递语义无所谓（会话已进程内换完），这里只要 task-to-front。
            try {
                Intent bring = new Intent(this, ForceRotateActivity.class);
                bring.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(bring);
            } catch (Throwable ignored) { }
            return;
        }
        try {
            Intent i = new Intent(this, ForceRotateActivity.class);
            i.putExtra(ForceRotateActivity.EXTRA_PKG, pkg);
            i.putExtra(ForceRotateActivity.EXTRA_DEG, deg);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, R.string.launch_fail, Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * 通用应用选择弹窗（带搜索）：从 Service 弹必须设悬浮窗类型，否则 BadTokenException。
     * 范式照面板应用选择弹窗。
     */
    private void showAppPickerDialog(String title, List<AppListCache.Entry> candidates,
                                     java.util.function.Consumer<AppListCache.Entry> onPick) {
        List<AppListCache.Entry> list0 = candidates == null ? loadLaunchableApps(this) : candidates;
        if (list0.isEmpty()) {
            Toast.makeText(this, R.string.panel_no_apps, Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout box = new LinearLayout(VisualContext.wrap(this)); // v99 根视图也包：浮动工具栏弹窗跟窗口根视图的 context 走
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) dp(16);
        box.setPadding(pad, pad, pad, 0);

        android.widget.EditText search = new android.widget.EditText(VisualContext.wrap(this)); // v99 防 ColorOS 浮动工具栏 getDisplay 崩
        search.setHint(R.string.panel_add_app_search);
        search.setSingleLine(true);
        search.setBackgroundResource(R.drawable.search_box_bg);
        search.setPadding((int) dp(40), (int) dp(12), (int) dp(12), (int) dp(12));
        search.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0);
        box.addView(search, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final List<AppListCache.Entry> shown = new ArrayList<>(list0);
        final android.widget.ArrayAdapter<AppListCache.Entry> adapter =
                new android.widget.ArrayAdapter<AppListCache.Entry>(this, 0, shown) {
                    @Override public View getView(int position, View convertView, ViewGroup parent) {
                        View v = convertView;
                        if (v == null) v = android.view.LayoutInflater.from(this.getContext())
                                .inflate(R.layout.item_app_single, parent, false);
                        AppListCache.Entry e = shown.get(position);
                        ImageView icon = v.findViewById(R.id.appIcon);
                        TextView label = v.findViewById(R.id.appLabel);
                        View radio = v.findViewById(R.id.appRadio);
                        radio.setVisibility(View.GONE);
                        try {
                            icon.setImageDrawable(getPackageManager().getApplicationIcon(e.pkg));
                        } catch (Throwable t) {
                            icon.setImageResource(R.drawable.ic_launcher);
                        }
                        label.setText(e.label);
                        return v;
                    }
                };
        android.widget.ListView listView = new android.widget.ListView(this);
        listView.setAdapter(adapter);
        listView.setDividerHeight(0);
        box.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) dp(280)));

        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(android.text.Editable s) {
                String q = s.toString().trim().toLowerCase();
                shown.clear();
                for (AppListCache.Entry e : list0) {
                    if (q.isEmpty() || e.label.toLowerCase().contains(q)
                            || e.pkg.toLowerCase().contains(q)) shown.add(e);
                }
                adapter.notifyDataSetChanged();
            }
        });

        android.app.AlertDialog picker = new CenteredDialogs.Builder(this)
                .setTitle(title)
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .create();
        try {
            android.view.Window w = picker.getWindow();
            if (w != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    w.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
                } else {
                    w.setType(WindowManager.LayoutParams.TYPE_PHONE);
                }
            }
        } catch (Throwable ignored) { }
        listView.setOnItemClickListener((parent, view, which, id) -> {
            picker.dismiss();
            onPick.accept(shown.get(which));
        });
        picker.show();
    }

    /** v201 操作收藏夹浮层：圆角弹窗+搜索；点行弹运行确认浮窗（宏/组合同球菜单入口）。 */
    public void showFavoritesDialog() {
        final List<MacroFavs.Fav> list0 = new ArrayList<>();
        for (MacroFavs.Fav f : MacroFavs.list(this)) if (f.src != null) list0.add(f);
        if (list0.isEmpty()) {
            Toast.makeText(this, R.string.macro_fav_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout box = new LinearLayout(VisualContext.wrap(this));
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) dp(16);
        box.setPadding(pad, pad, pad, 0);

        android.widget.EditText search = new android.widget.EditText(VisualContext.wrap(this));
        search.setHint(R.string.macro_fav_search);
        search.setSingleLine(true);
        search.setBackgroundResource(R.drawable.search_box_bg);
        search.setPadding((int) dp(40), (int) dp(12), (int) dp(12), (int) dp(12));
        search.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0);
        box.addView(search, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final List<MacroFavs.Fav> shown = new ArrayList<>(list0);
        final android.widget.ArrayAdapter<MacroFavs.Fav> adapter =
                new android.widget.ArrayAdapter<MacroFavs.Fav>(this, 0, shown) {
                    @Override public View getView(int position, View convertView, ViewGroup parent) {
                        LinearLayout row = (LinearLayout) convertView;
                        if (row == null) {
                            row = new LinearLayout(getContext());
                            row.setOrientation(LinearLayout.HORIZONTAL);
                            row.setGravity(Gravity.CENTER_VERTICAL);
                            row.setPadding((int) dp(4), (int) dp(10), (int) dp(4), (int) dp(10));
                            TextView badge = new TextView(getContext());
                            badge.setTextSize(13f);
                            badge.setTextColor(0xFFFFFFFF);
                            badge.setGravity(Gravity.CENTER);
                            badge.setLayoutParams(new LinearLayout.LayoutParams((int) dp(26), (int) dp(26)));
                            row.addView(badge);
                            TextView name = new TextView(getContext());
                            name.setTextSize(14f);
                            name.setTextColor(0xFF1C1E23);
                            name.setSingleLine(true);
                            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0,
                                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                            nlp.setMargins((int) dp(10), 0, 0, 0);
                            row.addView(name, nlp);
                            row.setTag(new TextView[]{badge, name});
                        }
                        MacroFavs.Fav f = shown.get(position);
                        TextView[] parts = (TextView[]) row.getTag();
                        boolean g = MacroFavs.KIND_GROUP.equals(f.kind);
                        parts[0].setText(g ? "▣" : "▤");
                        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
                        bg.setColor(g ? 0xFF2E8B6B : 0xFF56606E);
                        bg.setCornerRadius((int) dp(8));
                        parts[0].setBackground(bg);
                        parts[1].setText(f.name);
                        return row;
                    }
                };
        android.widget.ListView listView = new android.widget.ListView(this);
        listView.setAdapter(adapter);
        listView.setDividerHeight(0);
        box.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) dp(280)));

        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(android.text.Editable s) {
                String q = s.toString().trim().toLowerCase();
                shown.clear();
                for (MacroFavs.Fav f : list0) {
                    if (q.isEmpty() || f.name.toLowerCase().contains(q)) shown.add(f);
                }
                adapter.notifyDataSetChanged();
            }
        });

        android.app.AlertDialog picker = new CenteredDialogs.Builder(this)
                .setTitle(R.string.macro_fav_title)
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .create();
        try {
            android.view.Window w = picker.getWindow();
            if (w != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    w.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
                } else {
                    w.setType(WindowManager.LayoutParams.TYPE_PHONE);
                }
            }
        } catch (Throwable ignored) { }
        listView.setOnItemClickListener((parent, view, which, id) -> {
            picker.dismiss();
            MacroFavs.Fav f = shown.get(which);
            showMacroRunConfirm(MacroFavs.KIND_GROUP.equals(f.kind) ? "g:" + f.id : f.id);
        });
        picker.show();
    }

    private void launchPanelApp(String pkg, String cls) {
        try {
            Intent launch = new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER);
            launch.setClassName(pkg, cls);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(launch);
        } catch (Throwable t) {
            Toast.makeText(this, R.string.launch_fail, Toast.LENGTH_SHORT).show();
        }
    }

    /** #3：面板应用长按菜单。从 Service 弹窗需设悬浮窗类型（无 Activity token）。 */
    private void showPanelAppMenu(final String pkg, final String cls) {
        String appLabel = pkg;
        try {
            android.content.pm.ApplicationInfo ai = getPackageManager().getApplicationInfo(pkg, 0);
            appLabel = String.valueOf(getPackageManager().getApplicationLabel(ai));
        } catch (Throwable ignored) {}
        final String label = appLabel;
        closeSidePanel();
        final boolean wbOn = Prefs.isWorkbenchEntryEnabled(this);
        List<String> itemList = new ArrayList<>();
        itemList.add(getString(R.string.panel_app_open));
        itemList.add(getString(R.string.panel_app_float));
        if (wbOn) itemList.add(getString(R.string.panel_app_workbench));
        itemList.add(getString(R.string.panel_app_info));
        itemList.add(getString(R.string.panel_app_remove));
        final String[] items = itemList.toArray(new String[0]);
        final String openText = getString(R.string.panel_app_open);
        final String floatText = getString(R.string.panel_app_float);
        final String wbText = getString(R.string.panel_app_workbench);
        final String infoText = getString(R.string.panel_app_info);
        android.app.AlertDialog dialog = new CenteredDialogs.Builder(this)
                .setTitle(label)
                .setItems(items, (d, which) -> {
                    String it = items[which];
                    if (openText.equals(it)) launchPanelApp(pkg, cls);
                    else if (floatText.equals(it)) ActionRegistry.openInFloatWindow(this, pkg, cls);
                    else if (wbOn && wbText.equals(it)) openWorkbenchWithPanelApp(pkg);
                    else if (infoText.equals(it)) openPanelAppInfo(pkg);
                    else removePanelApp(pkg, label);
                })
                .setNegativeButton(R.string.cancel, null)
                .create();
        try {
            android.view.Window w = dialog.getWindow();
            if (w != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    w.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
                } else {
                    w.setType(WindowManager.LayoutParams.TYPE_PHONE);
                }
            }
        } catch (Throwable ignored) {}
        dialog.show();
    }


    private void openPanelAppInfo(String pkg) {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package", pkg, null));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, R.string.nav_fail, Toast.LENGTH_SHORT).show();
        }
    }

    private void removePanelApp(String pkg, String label) {
        List<String> pkgs = new ArrayList<>();
        boolean removed = false;
        for (AppListCache.Entry e : orderedPanelApps()) {
            if (e.pkg.equals(pkg)) { removed = true; continue; }
            pkgs.add(e.pkg);
        }
        if (!removed) return;
        Prefs.setPanelAppsOrder(this, pkgs);
        Toast.makeText(this, getString(R.string.panel_app_removed, label), Toast.LENGTH_SHORT).show();
    }

    /** 按保存顺序填充面板应用列；末尾加「编辑」入口。编辑态下每行带删除角标 + 可拖动。 */
    private void fillPanelAppColumn() {
        if (panelAppCol == null) return;
        panelAppCol.removeAllViews();
        // 清掉已销毁行的图标引用（父 View 为空），避免累积 + 重建后 tint 不生效
        for (int i = quickIconViews.size() - 1; i >= 0; i--) {
            if (quickIconViews.get(i).getParent() == null) quickIconViews.remove(i);
        }
        List<AppListCache.Entry> ordered = orderedPanelApps();
        if (panelEditMode) {
            // 编辑态：每行可删除、可拖动排序
            for (AppListCache.Entry e : ordered) {
                View row = makePanelEditRow(e);
                addRowToAppCol(row, row.getHeight(), false);
                if (pendingAddPkg != null && pendingAddPkg.equals(e.pkg)) {
                    playAddAppear(row);
                }
            }
            pendingAddPkg = null;
            // 编辑态末尾「+」添加（不关面板）
            View addRow = makePanelRowNoClose(IconSet.resolve(this, "add"), this::showAddAppPicker);
            addRow.setTag("add");
            addRowToAppCol(addRow, -1, true);
        } else {
            // 实验室开关开时：应用列下方放固定入口「分屏工作台」（v291 从顶部移到应用下面）：纯图标、独占一行、居中
            // （spanAll 行在双列网格跨满整行，单列本来就整行；行内 gravity 居中）
            for (AppListCache.Entry e : ordered) {
                View row = makePanelAppRow(e.pkg, e.cls);
                addRowToAppCol(row, row.getHeight(), false);
                if (pendingAddPkg != null && pendingAddPkg.equals(e.pkg)) {
                    playAddAppear(row);
                }
            }
            pendingAddPkg = null;
            if (Prefs.isWorkbenchEntryEnabled(this)) {
                addRowToAppCol(makeWorkbenchRow(), -1, true);
            }
            // 普通态末尾「编辑」入口（不关面板，直接进入编辑态）
            View editRow = makePanelRowNoClose(IconSet.resolve(this, "edit"),
                    this::enterPanelEditMode, panelEditIconScale());
            addRowToAppCol(editRow, -1, true);
        }
        // 双列网格按孩子顺序重算行列号（头部插入 spanAll 行后旧公式会错行重叠）
        assignGridSpecs();
        // 重建后重新应用图标反色（否则新增的 add/edit 图标不带 tint，白底上显示成白色）
        applyPanelStyle();
    }

    /** 把一行加进应用列容器：单列 MATCH_PARENT；双列按列宽，spanAll 的行跨满整行。 */
    private void addRowToAppCol(View row, int fallbackH, boolean spanAll) {
        if (panelCols >= 2 && panelAppCol instanceof android.widget.GridLayout) {
            int idx = panelAppCol.getChildCount(); // 尚未 add，当前数量即新格子序号
            row.setLayoutParams(buildGridLp(idx, spanAll, fallbackH));
            row.setTag(spanAll ? "span-row" : row.getTag());
        } else if (panelAppCol instanceof LinearLayout) {
            row.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    fallbackH > 0 ? fallbackH : (int) dp(40 * panelScale)));
        }
        panelAppCol.addView(row);
    }

    /**
     * 双列网格按孩子顺序重算行列号：spanAll 行独占一行，其余两两一行。
     * 旧公式 idx/2 在头部插入 spanAll 行时会让后面所有格子错行重叠（工作台入口插队就踩了），
     * 改成顺序分配，插入/删除/拖拽重排后都正确。
     */
    private void assignGridSpecs() {
        if (!(panelAppCol instanceof android.widget.GridLayout)) return;
        int row = 0;
        int col = 0;
        for (int k = 0; k < panelAppCol.getChildCount(); k++) {
            View child = panelAppCol.getChildAt(k);
            android.widget.GridLayout.LayoutParams glp =
                    (android.widget.GridLayout.LayoutParams) child.getLayoutParams();
            if (glp == null) continue;
            boolean spanAll = "span-row".equals(child.getTag());
            if (spanAll) {
                // v245：前面留着未配对的单格时，跨行行另起一行，别叠在同一行上
                if (col > 0) row++;
                glp.columnSpec = android.widget.GridLayout.spec(0, 2);
                glp.rowSpec = android.widget.GridLayout.spec(row);
                glp.width = android.widget.GridLayout.LayoutParams.MATCH_PARENT;
                row++;
                col = 0;
            } else {
                glp.columnSpec = android.widget.GridLayout.spec(col, 1f);
                glp.rowSpec = android.widget.GridLayout.spec(row);
                glp.width = 0;
                col++;
                if (col >= 2) {
                    col = 0;
                    row++;
                }
            }
            child.setLayoutParams(glp);
        }
    }

    /** 构造双列格子的 LayoutParams：按序号定行列，spanAll 行跨满整行。 */
    private android.widget.GridLayout.LayoutParams buildGridLp(int idx, boolean spanAll, int fallbackH) {
        android.widget.GridLayout.LayoutParams glp = new android.widget.GridLayout.LayoutParams();
        if (spanAll) {
            glp.columnSpec = android.widget.GridLayout.spec(0, 2);
            glp.rowSpec = android.widget.GridLayout.spec(idx / 2 + 1);
            glp.width = android.widget.GridLayout.LayoutParams.MATCH_PARENT;
        } else {
            glp.columnSpec = android.widget.GridLayout.spec(idx % 2, 1f);
            glp.rowSpec = android.widget.GridLayout.spec(idx / 2);
            glp.width = 0;
        }
        glp.height = fallbackH > 0 ? fallbackH : (int) dp(40 * panelScale);
        return glp;
    }

    /** 拖动排序后：按新的子顺序重算每个格子的行列号（否则 GridLayout 视觉位置停在旧格）。 */
    private void reindexGridCells() {
        if (!(panelAppCol instanceof android.widget.GridLayout)) return;
        // 行列号顺序重算（高度沿用现有 LayoutParams）
        assignGridSpecs();
    }

    /** 双列时每个格子的宽度：面板宽度减去左右 padding 后平分。 */
    private int appCellWidth() {
        int stripW = (int) dp(Prefs.getPanelWidthDp(this));
        int pad = (int) dp(6 * panelScale) * 2;
        return Math.max((int) dp(36 * panelScale), (stripW - pad) / 2);
    }

    /** 面板图标尺寸：双列时列宽只有一半，图标同步缩小，避免被挤压变形。 */
    private int panelIconBox() {
        if (panelCols >= 2) {
            int cell = appCellWidth();
            int pad = (int) dp(6 * panelScale) * 2; // 行内左右 padding
            return Math.max((int) dp(16), Math.min((int) dp(24 * panelScale), cell - pad));
        }
        return (int) dp(24 * panelScale);
    }

    /** 编辑入口铅笔图标比加号画得大，按风格缩放到与「+」视觉一致（不动官方 drawable）。 */
    private float panelEditIconScale() {
        switch (Prefs.getIconStyle(this)) {
            case IconSet.STYLE_LUCIDE:   return 0.74f;
            case IconSet.STYLE_PHOSPHOR: return 0.88f;
            case IconSet.STYLE_MATERIAL: return 0.79f;
            default:                     return 0.87f; // 自绘
        }
    }

    /** 面板应用的有序条目：先按 panel_apps_order，未记录的按应用名顺序追加。 */
    private List<AppListCache.Entry> orderedPanelApps() {
        List<AppListCache.Entry> all = AppListCache.get(this);
        Set<String> chosen = Prefs.getPanelApps(this);
        List<String> order = Prefs.getPanelAppsOrder(this);
        List<AppListCache.Entry> out = new ArrayList<>();
        // 先按 order 顺序
        for (String pkg : order) {
            if (!chosen.contains(pkg)) continue;
            for (AppListCache.Entry e : all) {
                if (e.pkg.equals(pkg)) { out.add(e); break; }
            }
        }
        // order 里没有的（旧数据 / 主页多选新加的）按全应用顺序追加
        for (AppListCache.Entry e : all) {
            if (chosen.contains(e.pkg) && !order.contains(e.pkg)) out.add(e);
        }
        return out;
    }

    /** 保存当前面板应用顺序。 */
    private void savePanelAppOrder(List<AppListCache.Entry> entries) {
        List<String> pkgs = new ArrayList<>();
        for (AppListCache.Entry e : entries) pkgs.add(e.pkg);
        Prefs.setPanelAppsOrder(this, pkgs);
    }

    private void enterPanelEditMode() {
        panelEditMode = true;
        if (panelAppCol != null) fillPanelAppColumn();
    }

    private void exitPanelEditMode() {
        panelEditMode = false;
        if (panelAppCol == null) return;
        // 角标消失动画：遍历所有应用行的角标（FrameLayout 的第 2 个子 View）缩小后重建
        final int[] pending = {0};
        for (int k = 0; k < panelAppCol.getChildCount(); k++) {
            View child = panelAppCol.getChildAt(k);
            if (child instanceof FrameLayout && child.getTag() instanceof AppListCache.Entry
                    && ((FrameLayout) child).getChildCount() >= 2) {
                View badge = ((FrameLayout) child).getChildAt(1);
                pending[0]++;
                badge.animate().scaleX(0f).scaleY(0f).setDuration(140)
                        .withEndAction(() -> {
                            pending[0]--;
                            if (pending[0] == 0) fillPanelAppColumn();
                        }).start();
            }
        }
        if (pending[0] == 0) fillPanelAppColumn(); // 没有应用行时直接重建
    }

    /** 编辑态应用行：图标长按拖拽排序 + 右上角删除角标。 */
    private View makePanelEditRow(final AppListCache.Entry entry) {
        FrameLayout row = new FrameLayout(this);
        row.setTag(entry);
        int iconBox = panelIconBox();
        int rowH = (int) dp(40 * panelScale);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, rowH));

        // 图标居中
        final ImageView icon = new ImageView(this);
        try {
            icon.setImageDrawable(getPackageManager().getApplicationIcon(entry.pkg));
        } catch (Throwable t) {
            icon.setImageResource(IconSet.resolve(this, "settings"));
        }
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(iconBox, iconBox);
        ilp.gravity = Gravity.CENTER;
        icon.setLayoutParams(ilp);
        row.addView(icon);

        // 右上角删除角标
        int btn = (int) dp(15 * panelScale);
        TextView del = makeEditBadge("−", 0xFFD9534F);
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(btn, btn);
        dlp.gravity = Gravity.TOP | Gravity.END;
        dlp.rightMargin = (int) dp(2 * panelScale);
        dlp.topMargin = (int) dp(2 * panelScale);
        del.setLayoutParams(dlp);
        del.setOnClickListener(v -> {
            del.setEnabled(false); // 防连点
            // 缩小消失动画，结束后再真正删数据重建
            row.animate().scaleX(0f).scaleY(0f).alpha(0f).setDuration(180)
                    .setInterpolator(new DecelerateInterpolator(1.2f))
                    .withEndAction(() -> {
                        List<AppListCache.Entry> cur = orderedPanelApps();
                        cur.remove(entry);
                        savePanelAppOrder(cur);
                        fillPanelAppColumn();
                    }).start();
        });
        row.addView(del);
        del.setScaleX(0f); del.setScaleY(0f);
        del.animate().scaleX(1f).scaleY(1f).setStartDelay(120)
                .setDuration(160).setInterpolator(new DecelerateInterpolator(1.4f)).start();

        // 长按 300ms 进入拖拽：振动 + 图标变大；拖到边缘自动滚动；越界 clamp
        final float[] downRawY = {0f}, downRawX = {0f};
        final boolean[] dragging = {false};
        final boolean[] longPressScheduled = {false};
        final int[] targetIndex = {-1};
        final Runnable[] startDrag = {null};
        startDrag[0] = () -> {
            if (!longPressScheduled[0] || dragging[0]) return;
            dragging[0] = true;
            longPressScheduled[0] = false;
            // 只有真正长按进入拖拽后，才禁止 ScrollView 拦截；否则编辑态下列表无法滚动
            ViewGroup p = (ViewGroup) row.getParent();
            if (p != null) p.requestDisallowInterceptTouchEvent(true);
            dragLastRawY = downRawY[0]; // 初始化手指位置
            row.setElevation(dp(8));
            row.animate().scaleX(1.12f).scaleY(1.12f).setDuration(120).start();
            vibrateSnap(); // 进入拖拽的反馈
            startAutoScroll(row, rowH, targetIndex, iconBox);
        };
        row.setOnTouchListener((v, ev) -> {
            switch (ev.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    // 点在删除角标上：不接管，让角标自己处理点击
                    int[] loc = new int[2];
                    del.getLocationOnScreen(loc);
                    if (ev.getRawX() >= loc[0] && ev.getRawX() <= loc[0] + btn
                            && ev.getRawY() >= loc[1] && ev.getRawY() <= loc[1] + btn) {
                        return false;
                    }
                    downRawY[0] = ev.getRawY();
                    downRawX[0] = ev.getRawX();
                    dragging[0] = false;
                    targetIndex[0] = panelAppCol != null ? panelAppCol.indexOfChild(row) : -1;
                    longPressScheduled[0] = true;
                    dragHandler.postDelayed(startDrag[0], 300); // 长按门槛
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dy = ev.getRawY() - downRawY[0];
                    float dx = ev.getRawX() - downRawX[0];
                    // 长按未到就大幅移动：取消长按（视为想滚动，不进入拖拽）
                    if (!dragging[0] && longPressScheduled[0]
                            && (Math.abs(dy) > dp(10) || Math.abs(dx) > dp(10))) {
                        longPressScheduled[0] = false;
                        dragHandler.removeCallbacks(startDrag[0]);
                        return false; // 交回 ScrollView 滚动
                    }
                    if (dragging[0] && panelAppCol != null) {
                        dragLastRawY = ev.getRawY(); // 供边缘自动滚动判断
                        int start = panelAppCol.indexOfChild(row);
                        if (start >= 0) {
                            int appCount = appItemCount();
                            int ti;
                            if (panelCols >= 2) {
                                // 双列：dx 定列、dy 定行，换算成一维 index
                                int cw = appCellWidth();
                                int rh = appRowH();
                                int startRow = start / 2, startCol = start % 2;
                                int tRow = Math.max(0, Math.min(startRow + Math.round(dy / rh),
                                        (appCount - 1) / 2));
                                int tCol = Math.max(0, Math.min(startCol + Math.round(dx / cw), 1));
                                ti = Math.max(0, Math.min(tRow * 2 + tCol, appCount - 1));
                                // 被拖行跟手（clamp 到格子范围）
                                float[] d = cellDelta(start, ti);
                                row.setTranslationX(d[0]);
                                row.setTranslationY(d[1]);
                            } else {
                                // 单列：保持原逻辑
                                float maxDown = (appCount - 1 - start) * rowH;
                                float maxUp = -start * rowH;
                                float clampedDy = Math.max(maxUp, Math.min(dy, maxDown));
                                row.setTranslationY(clampedDy);
                                ti = Math.max(0, Math.min(start + Math.round(clampedDy / rowH), appCount - 1));
                            }
                            if (ti != targetIndex[0]) {
                                targetIndex[0] = ti;
                                animateSiblings(start, ti, row);
                            }
                        }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    dragHandler.removeCallbacks(startDrag[0]);
                    longPressScheduled[0] = false;
                    stopAutoScroll();
                    if (dragging[0]) {
                        row.setElevation(0);
                        row.animate().scaleX(1f).scaleY(1f).setDuration(90).start();
                        int start = panelAppCol.indexOfChild(row);
                        final int from = start, to = targetIndex[0];
                        float[] d = cellDelta(from, to);
                        row.animate().translationX(d[0]).translationY(d[1]).setDuration(130)
                                .withEndAction(() -> commitDragReorder(row, from, to)).start();
                        return true;
                    }
                    return false;
                case MotionEvent.ACTION_CANCEL:
                    dragHandler.removeCallbacks(startDrag[0]);
                    longPressScheduled[0] = false;
                    stopAutoScroll();
                    return false;
            }
            return false;
        });
        return row;
    }

    /** 新添加应用行的变大显现动画。 */
    private void playAddAppear(View row) {
        row.setScaleX(0.3f);
        row.setScaleY(0.3f);
        row.setAlpha(0f);
        row.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(260)
                .setInterpolator(new DecelerateInterpolator(1.5f)).start();
    }

    /** 编辑态小圆按钮。 */
    private TextView makeEditBadge(String text, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(10);
        t.setTextColor(0xFFFFFFFF);
        t.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(color);
        t.setBackground(bg);
        return t;
    }

    /** 应用格子数量（不含末尾「编辑」/「+」行）。 */
    private int appItemCount() {
        int n = 0;
        if (panelAppCol != null) {
            for (int k = 0; k < panelAppCol.getChildCount(); k++) {
                if (panelAppCol.getChildAt(k).getTag() instanceof AppListCache.Entry) n++;
            }
        }
        return n;
    }

    /** 格子高度。 */
    private int appRowH() { return (int) dp(40 * panelScale); }

    /** 从 index a 的格子挪到 index b 的格子的位移（单/双列统一：单列时 dx 恒 0）。 */
    private float[] cellDelta(int a, int b) {
        int cols = Math.max(1, panelCols);
        int cw = appCellWidth();
        int rh = appRowH();
        int ra = a / cols, ca = a % cols;
        int rb = b / cols, cb = b % cols;
        return new float[]{(cb - ca) * cw, (rb - ra) * rh};
    }

    /** 拖拽让位：start→target 之间的格子各挪一格（单列=上下，双列=含左右）。 */
    private void animateSiblings(int start, int target, View dragged) {
        if (panelAppCol == null) return;
        for (int k = 0; k < panelAppCol.getChildCount(); k++) {
            View child = panelAppCol.getChildAt(k);
            if (child == dragged || !(child.getTag() instanceof AppListCache.Entry)) continue;
            float[] d;
            if (target > start && k > start && k <= target) d = cellDelta(k, k - 1);
            else if (target < start && k >= target && k < start) d = cellDelta(k, k + 1);
            else d = new float[]{0f, 0f};
            child.animate().translationX(d[0]).translationY(d[1]).setDuration(120).start();
        }
    }

    /** 拖拽到滚动容器边缘时自动滚动列表。手指位置存在 dragLastRawY/X 里。 */
    private float dragLastRawY = 0f;
    private void startAutoScroll(final View dragged, final int rowH,
                                 final int[] targetIndex, final int iconBox) {
        stopAutoScroll();
        dragAutoScroll = new Runnable() {
            @Override public void run() {
                if (panelScroll == null || panelAppCol == null || !dragged.isAttachedToWindow()) return;
                // 长按进入拖拽后，MOVE 会持续更新 dragLastRawY
                float handY = dragLastRawY;
                int[] loc = new int[2];
                panelScroll.getLocationOnScreen(loc);
                int top = loc[1], bottom = loc[1] + panelScroll.getHeight();
                int edge = (int) dp(48);
                int step = 0;
                if (handY > 0 && handY < top + edge) step = -Math.max(2, (int) ((top + edge - handY) / 4));
                else if (handY > bottom - edge) step = Math.max(2, (int) ((handY - (bottom - edge)) / 4));
                if (step != 0) {
                    int before = panelScroll.getScrollY();
                    panelScroll.scrollBy(0, step);
                    int moved = panelScroll.getScrollY() - before;
                    if (moved != 0) {
                        // 列表滚动了，被拖行视觉位置跟着变，补偿 translationY 保持跟手
                        float curTy = dragged.getTranslationY();
                        int start = panelAppCol.indexOfChild(dragged);
                        int appCount = appItemCount();
                        int ti;
                        if (panelCols >= 2) {
                            int cw = appCellWidth(), rh = appRowH();
                            int startRow = start / 2, startCol = start % 2;
                            float curTx = dragged.getTranslationX();
                            int tRow = Math.max(0, Math.min(startRow + Math.round((curTy - moved) / rh),
                                    (appCount - 1) / 2));
                            int tCol = Math.max(0, Math.min(startCol + Math.round(curTx / cw), 1));
                            ti = Math.max(0, Math.min(tRow * 2 + tCol, appCount - 1));
                            float[] d = cellDelta(start, ti);
                            dragged.setTranslationX(d[0]);
                            dragged.setTranslationY(d[1]);
                        } else {
                            float maxDown = (appCount - 1 - start) * rowH;
                            float maxUp = -start * rowH;
                            float newTy = Math.max(maxUp, Math.min(curTy - moved, maxDown));
                            dragged.setTranslationY(newTy);
                            ti = Math.max(0, Math.min(start + Math.round(newTy / rowH), appCount - 1));
                        }
                        if (ti != targetIndex[0]) {
                            targetIndex[0] = ti;
                            animateSiblings(start, ti, dragged);
                        }
                    }
                }
                dragHandler.postDelayed(this, 16);
            }
        };
        dragHandler.postDelayed(dragAutoScroll, 16);
    }

    private void stopAutoScroll() {
        if (dragAutoScroll != null) {
            dragHandler.removeCallbacks(dragAutoScroll);
            dragAutoScroll = null;
        }
    }

    /** 拖拽结束：真正把行移到目标 index，清 translation，保存顺序。 */
    private void commitDragReorder(View dragged, int from, int to) {
        if (panelAppCol == null) return;
        panelAppCol.removeView(dragged);
        int insertAt = Math.max(0, Math.min(to, panelAppCol.getChildCount()));
        panelAppCol.addView(dragged, insertAt);
        for (int k = 0; k < panelAppCol.getChildCount(); k++) {
            panelAppCol.getChildAt(k).setTranslationY(0f);
            panelAppCol.getChildAt(k).setTranslationX(0f);
        }
        reindexGridCells(); // 双列：按新顺序重算行列号，视觉位置跟上数据顺序
        List<AppListCache.Entry> order = new ArrayList<>();
        for (int k = 0; k < panelAppCol.getChildCount(); k++) {
            Object tag = panelAppCol.getChildAt(k).getTag();
            if (tag instanceof AppListCache.Entry) order.add((AppListCache.Entry) tag);
        }
        if (!order.isEmpty()) savePanelAppOrder(order);
    }

    /** 添加应用：搜索式选择器（过滤包名/应用名），选中后追加到面板末尾。 */
    private void showAddAppPicker() {
        List<AppListCache.Entry> all = AppListCache.get(this);
        final Set<String> chosen = Prefs.getPanelApps(this);
        List<AppListCache.Entry> available = new ArrayList<>();
        for (AppListCache.Entry e : all) if (!chosen.contains(e.pkg)) available.add(e);
        if (available.isEmpty()) {
            Toast.makeText(this, R.string.panel_no_apps, Toast.LENGTH_SHORT).show();
            return;
        }
        // 自定义布局：搜索框 + 结果列表（AlertDialog 不能同时 setView 和 setAdapter，会崩）
        LinearLayout box = new LinearLayout(VisualContext.wrap(this)); // v99 根视图也包：浮动工具栏弹窗跟窗口根视图的 context 走
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) dp(16);
        box.setPadding(pad, pad, pad, 0);

        final android.widget.EditText search = new android.widget.EditText(VisualContext.wrap(this)); // v99 防 ColorOS 浮动工具栏 getDisplay 崩
        search.setHint(R.string.panel_add_app_search);
        search.setSingleLine(true);
        search.setBackgroundResource(R.drawable.search_box_bg);
        search.setPadding((int) dp(40), (int) dp(12), (int) dp(12), (int) dp(12));
        search.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0);
        search.setCompoundDrawablePadding((int) dp(10));
        box.addView(search, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final List<AppListCache.Entry> shown = new ArrayList<>(available);
        final android.widget.ArrayAdapter<AppListCache.Entry> adapter =
                new android.widget.ArrayAdapter<AppListCache.Entry>(this, 0, shown) {
                    @Override public View getView(int position, View convertView, ViewGroup parent) {
                        View v = convertView;
                        if (v == null) v = android.view.LayoutInflater.from(this.getContext())
                                .inflate(R.layout.item_app_single, parent, false);
                        AppListCache.Entry e = shown.get(position);
                        ImageView icon = v.findViewById(R.id.appIcon);
                        TextView label = v.findViewById(R.id.appLabel);
                        View radio = v.findViewById(R.id.appRadio);
                        radio.setVisibility(View.GONE); // 点击即添加，不显示单选圈
                        try {
                            icon.setImageDrawable(getPackageManager().getApplicationIcon(e.pkg));
                        } catch (Throwable t) {
                            icon.setImageResource(R.drawable.ic_launcher);
                        }
                        label.setText(e.label);
                        return v;
                    }
                };
        android.widget.ListView listView = new android.widget.ListView(this);
        listView.setAdapter(adapter);
        listView.setDividerHeight(0); // 去掉分割横线
        box.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) dp(280)));
        listView.setOnItemClickListener((parent, view, which, id) -> {
            AppListCache.Entry picked = shown.get(which);
            List<AppListCache.Entry> cur = orderedPanelApps();
            cur.add(picked);
            savePanelAppOrder(cur);
            pendingAddPkg = picked.pkg; // 重建时对新行播放放大动画
            fillPanelAppColumn();
            Toast.makeText(this, getString(R.string.panel_add_app_added, picked.label),
                    Toast.LENGTH_SHORT).show();
            addDialog.dismiss();
        });

        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(android.text.Editable s) {
                String q = s.toString().trim().toLowerCase();
                shown.clear();
                for (AppListCache.Entry e : available) {
                    if (q.isEmpty() || e.label.toLowerCase().contains(q) || e.pkg.toLowerCase().contains(q)) {
                        shown.add(e);
                    }
                }
                adapter.notifyDataSetChanged();
            }
        });

        addDialog = new CenteredDialogs.Builder(this)
                .setTitle(R.string.panel_add_app)
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .create();
        // 从 Service 弹窗没有 Activity token，必须设成悬浮窗类型，否则 BadTokenException 闪退
        try {
            android.view.Window w = addDialog.getWindow();
            if (w != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    w.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
                } else {
                    w.setType(WindowManager.LayoutParams.TYPE_PHONE);
                }
            }
        } catch (Throwable ignored) { }
        addDialog.show();
    }

    private List<String> labelList(List<AppListCache.Entry> entries) {
        List<String> out = new ArrayList<>();
        for (AppListCache.Entry e : entries) out.add(e.label);
        return out;
    }

    /** 面板行（点击后先收起面板，再执行动作）——快键、编辑入口用。 */
    private View makePanelRow(int iconRes, Runnable onClick) {
        return makePanelRowBase(ContextCompat.getDrawable(this, iconRes),
                () -> { closeSidePanel(); onClick.run(); }, true, 1f);
    }

    private View makePanelRow(android.graphics.drawable.Drawable icon, Runnable onClick) {
        return makePanelRowBase(icon, () -> { closeSidePanel(); onClick.run(); }, true, 1f);
    }

    private View makePanelRow(android.graphics.drawable.Drawable icon, Runnable onClick, boolean tint) {
        return makePanelRowBase(icon, () -> { closeSidePanel(); onClick.run(); }, tint, 1f);
    }

    /** 面板行（点击不收起面板）——编辑态「+」等用。 */
    private View makePanelRowNoClose(int iconRes, Runnable onClick) {
        return makePanelRowBase(ContextCompat.getDrawable(this, iconRes), onClick, true, 1f);
    }

    /** 面板行（点击不收起面板，图标可单独缩放）——普通态「编辑」入口用。 */
    private View makePanelRowNoClose(int iconRes, Runnable onClick, float iconScale) {
        return makePanelRowBase(ContextCompat.getDrawable(this, iconRes), onClick, true, iconScale);
    }

    /**
     * #4 侧面板「截屏」快键：短按=截屏，长按=开始录屏（图标变红），
     * 录屏中再点=停止录屏（图标变绿 1.5 秒后恢复）。
     */
    private View makeScreenshotQuickRow(Drawable icon, final String binding, boolean tint) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(Gravity.CENTER);
        int pad = panelCols >= 2 ? (int) dp(2 * panelScale) : (int) dp(6 * panelScale);
        row.setPadding(pad, pad, pad, pad);
        GradientDrawable itemBg = new GradientDrawable();
        itemBg.setColor(0x00000000);
        itemBg.setCornerRadius(dp(12 * panelScale));
        row.setBackground(itemBg);

        final ImageView iconView = new ImageView(this);
        int box = panelIconBox();
        iconView.setImageDrawable(icon);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(box, box);
        row.addView(iconView, ilp);
        if (tint) quickIconViews.add(iconView);
        attachPressHighlight(row, itemBg, true);

        final android.graphics.PorterDuffColorFilter redFilter =
                new android.graphics.PorterDuffColorFilter(0xFFE53935, android.graphics.PorterDuff.Mode.SRC_IN);
        final android.graphics.PorterDuffColorFilter greenFilter =
                new android.graphics.PorterDuffColorFilter(0xFF21A366, android.graphics.PorterDuff.Mode.SRC_IN);

        row.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    recordLongPressFired = false;
                    if (recordStopGreen) return true; // 绿色提示期忽略
                    final Runnable fire = new Runnable() {
                        @Override public void run() {
                            recordLongPressFired = true;
                            // 录屏中（红标）长按无效：只允许短按停止，不再重新开始录屏
                            if (ScreenRecordService.isRecording() || ShizukuRecordService.isRecording()) return;
                            startRecordFromQuick(iconView, redFilter);
                        }
                    };
                    recordLongPressRunnable = fire;
                    recordUiHandler.postDelayed(fire, 500L);
                    return true; // 自己处理，等 UP 再决定短按/长按
                case android.view.MotionEvent.ACTION_UP:
                    if (recordLongPressRunnable != null) {
                        recordUiHandler.removeCallbacks(recordLongPressRunnable);
                        recordLongPressRunnable = null;
                    }
                    if (recordStopGreen) return true;
                    if (recordLongPressFired) {
                        recordLongPressFired = false;
                        return true; // 长按已触发，松手不再截屏
                    }
                    // 短按：录屏中则停止，否则执行绑定动作（截屏）
                    if (ScreenRecordService.isRecording() || ShizukuRecordService.isRecording()) {
                        stopRecordFromQuick(iconView, greenFilter);
                    } else {
                        // 走统一动作派发；截屏的浮层隐藏在 performGlobalNav 里处理
                        closeSidePanel(false);
                        runAction(binding);
                    }
                    return true;
                case android.view.MotionEvent.ACTION_CANCEL:
                    if (recordLongPressRunnable != null) {
                        recordUiHandler.removeCallbacks(recordLongPressRunnable);
                        recordLongPressRunnable = null;
                    }
                    recordLongPressFired = false;
                    return true;
            }
            return false;
        });
        // 面板在录屏期间被重建时，截屏格也要显示录制中红标
        if (ScreenRecordService.isRecording() || ShizukuRecordService.isRecording()) {
            iconView.setColorFilter(redFilter);
            iconView.setTag("recording");
            recordQuickIcon = iconView;
        }
        return row;
    }

    /** 长按触发：按当前路线开始录屏，并把图标染红。 */
    private void startRecordFromQuick(ImageView iconView, android.graphics.PorterDuffColorFilter red) {
        if (ScreenRecordService.isRecording() || ShizukuRecordService.isRecording()) return; // 已在录，防重入
        recordQuickIcon = iconView;
        iconView.setColorFilter(red);
        iconView.setTag("recording"); // applyPanelStyle 跳过，避免被面板反色覆盖
        closeSidePanel();
        // 复用 ActionRegistry 的路线派发（同 toggleScreenRecord 逻辑）
        int route = Prefs.getRecordRoute(this);
        if (!Prefs.isRecordEnabled(this)) {
            // 没启用录屏路线时不触发长按
            recordQuickIcon = null;
            iconView.setTag(null);
            applyPanelStyle();
            Toast.makeText(this, R.string.record_not_enabled, Toast.LENGTH_SHORT).show();
            return;
        }
        if (route == Prefs.RECORD_ROUTE_SHIZUKU) {
            // Shizuku 路线保持纯无感：不弹授权框、不录声音
            startService(new Intent(this, ShizukuRecordService.class));
        } else {
            Intent i = new Intent(this, ScreenRecordAuthActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        }
    }

    /** 录屏中短按：发停止广播，图标变绿 1.5 秒后恢复。 */
    private void stopRecordFromQuick(ImageView iconView, android.graphics.PorterDuffColorFilter green) {
        recordStopGreen = true;
        iconView.setColorFilter(green);
        iconView.setTag(null); // 恢复参与面板反色
        int route = Prefs.getRecordRoute(this);
        String action = route == Prefs.RECORD_ROUTE_SHIZUKU
                ? ShizukuRecordService.ACTION_STOP : ScreenRecordService.ACTION_STOP;
        sendBroadcast(new Intent(action).setPackage(getPackageName()));
        final ImageView iv = iconView;
        recordUiHandler.postDelayed(() -> {
            recordQuickIcon = null;
            recordStopGreen = false;
            applyPanelStyle(); // 恢复成面板配色对应的正常色
        }, 1500L);
    }

    /** 极简风：面板行只放图标，不带文字。 */
    private View makePanelRowBase(Drawable icon, Runnable onClick, boolean tint, float iconScale) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(Gravity.CENTER);
        int pad = panelCols >= 2 ? (int) dp(2 * panelScale) : (int) dp(6 * panelScale);
        row.setPadding(pad, pad, pad, pad);
        GradientDrawable itemBg = new GradientDrawable();
        itemBg.setColor(0x00000000);
        itemBg.setCornerRadius(dp(12 * panelScale));
        row.setBackground(itemBg); // 按压高亮直接改这个 drawable 的颜色

        ImageView iconView = new ImageView(this);
        int box = panelIconBox();
        iconView.setImageDrawable(icon);
        iconView.setScaleX(iconScale);
        iconView.setScaleY(iconScale);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(box, box);
        row.addView(iconView, ilp);
        if (tint) quickIconViews.add(iconView); // 快键图标随面板底色反色

        row.setOnClickListener(v -> onClick.run());
        attachPressHighlight(row, itemBg, true);
        return row;
    }

    private View makePanelDivider() {
        View v = new View(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, (int) dp(1 * panelScale)));
        lp.topMargin = (int) dp(4 * panelScale);
        lp.bottomMargin = (int) dp(4 * panelScale);
        v.setLayoutParams(lp);
        panelDivider = v; // 颜色由 applyPanelStyle 按白/灰/黑底反转
        return v;
    }

    private void launchSystemSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, R.string.launch_fail, Toast.LENGTH_SHORT).show();
        }
    }

    /** 可启动应用列表缓存条目——走缓存，避免重复全量扫描。 */
    public static List<AppListCache.Entry> loadLaunchableApps(Context ctx) {
        return AppListCache.get(ctx);
    }

    private int overlayType() {
        // 注意：TYPE_SYSTEM_DIALOG(2008/2009) 层级虽高但第三方应用被 permission denied，
        // 应用可用的最高层就是 APPLICATION_OVERLAY(≈111000)；
        // 顶部带区的触摸冲突改由系统设置隐藏状态栏解决（policy_control）。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        } else {
            return WindowManager.LayoutParams.TYPE_PHONE;
        }
    }

    private void updateScreenSize() {
        // 用真实屏幕尺寸（含系统栏），与触摸 raw 坐标 / 窗口坐标空间最一致，
        // 避免外接屏 + 分辨率/DPI override 时逻辑尺寸与实际坐标空间错位。
        Point p = new Point();
        windowManager.getDefaultDisplay().getRealSize(p);
        screenW = p.x;
        screenH = p.y;
        calibrateTouchScale();
    }

    /**
     * 校准触摸坐标映射：读取触摸屏输入设备的真实轴范围，计算
     * 「触摸坐标空间 -> 渲染坐标空间」的缩放与偏移。
     * 用于应对外接屏 wm size 分辨率 override 导致的触摸坐标比渲染空间大（如约 2 倍）的错位。
     */
    private void calibrateTouchScale() {
        touchScaleX = 1f;
        touchScaleY = 1f;
        touchOffX = 0f;
        touchOffY = 0f;
        float bestXMax = -1f, bestYMax = -1f, bestXMin = 0f, bestYMin = 0f;
        int[] ids = InputDevice.getDeviceIds();
        for (int id : ids) {
            InputDevice d = InputDevice.getDevice(id);
            if (d == null) continue;
            if ((d.getSources() & InputDevice.SOURCE_TOUCHSCREEN) == 0) continue;
            InputDevice.MotionRange xr = d.getMotionRange(MotionEvent.AXIS_X, InputDevice.SOURCE_TOUCHSCREEN);
            InputDevice.MotionRange yr = d.getMotionRange(MotionEvent.AXIS_Y, InputDevice.SOURCE_TOUCHSCREEN);
            if (xr == null || yr == null) continue;
            float xMax = xr.getMax();
            // 取轴范围最大的触摸屏设备（通常是外接高分辨率触摸框）
            if (xMax > bestXMax) {
                bestXMax = xMax;
                bestXMin = xr.getMin();
                bestYMax = yr.getMax();
                bestYMin = yr.getMin();
            }
        }
        if (bestXMax >= 0) {
            calibXMin = bestXMin;
            calibXMax = bestXMax;
            calibYMin = bestYMin;
            calibYMax = bestYMax;
        }
        if (bestXMax - bestXMin > screenW * 1.05f) {
            touchScaleX = (float) screenW / (bestXMax - bestXMin);
            touchOffX = bestXMin;
        }
        if (bestYMax - bestYMin > screenH * 1.05f) {
            touchScaleY = (float) screenH / (bestYMax - bestYMin);
            touchOffY = bestYMin;
        }
    }

    private float mapTouchX(float rawX) {
        return (rawX - touchOffX) * touchScaleX;
    }

    private float mapTouchY(float rawY) {
        return (rawY - touchOffY) * touchScaleY;
    }

    private int lastScreenW = -1, lastScreenH = -1;
    // 主动轮询显示配置：远控软件用 wm size+density 双 override 时，
    // DisplayListener / onConfigurationChanged 可能不触发，改为每秒主动检测。
    private float lastDensity = -1f;
    private int lastUiNight = -1;
    private final Handler displayPollHandler = new Handler(Looper.getMainLooper());
    private static final long DISPLAY_POLL_MS = 1000L;
    private final Runnable displayPollRunnable = new Runnable() {
        @Override
        public void run() {
            try {
                detectUiModeChange();
                Point p = new Point();
                windowManager.getDefaultDisplay().getRealSize(p);
                float density = getResources().getDisplayMetrics().density;
                if (p.x != screenW || p.y != screenH || Math.abs(density - lastDensity) > 0.01f) {
                    // 显示配置变化：用 Prefs 存的干净比例重定位（不依赖可能被 WMS 改动的当前坐标）
                    onDisplayConfigChanged(p.x, p.y, density);
                }
            } catch (Throwable ignored) {
            }
            displayPollHandler.postDelayed(this, DISPLAY_POLL_MS);
        }
    };

    /** 系统深浅色切换：让选了「跟随系统」的球/菜单/面板/召回点重新取色。 */
    private void detectUiModeChange() {
        int night = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        if (lastUiNight == -1) {
            lastUiNight = night;
            return;
        }
        if (night != lastUiNight) {
            lastUiNight = night;
            applyBallColor();
            if (menuOpen) applyMenuStyle();
            applyPanelStyle();
            if (recallAttached) applyRecallStyle(recallDotView);
        }
    }

    /** 显示配置（尺寸或密度）变化：按干净比例把球放回对应位置，并同步球尺寸。 */
    private void onDisplayConfigChanged(int newW, int newH, float newDensity) {
        screenW = newW;
        screenH = newH;
        lastDensity = newDensity;
        // 密度变了：球的物理尺寸按 dp 重算（ballSizePx = dp(sizeDp)）
        ballSizePx = dp(Prefs.getSizeDp(this));
        calibrateTouchScale();
        float[] ratio = Prefs.getStoredRatio(this);
        if (ratio != null && ballAttached) {
            float maxX = Math.max(1f, screenW - ballSizePx);
            float maxY = Math.max(1f, screenH - ballSizePx);
            curBallX = clamp(ratio[0] * maxX, 0f, maxX);
            curBallY = clamp(ratio[1] * maxY, 0f, maxY);
            updateBallWindow();
        }
        // 召回点状态：按新屏幕尺寸重新定位（否则旋转/改分辨率后旧 y 超出新屏，召回点消失）
        if (recallAttached) showRecallDot();
    }

    // 监听显示尺寸变化（wm size override 不触发 onConfigurationChanged，但会触发 DisplayListener）
    private DisplayManager displayManager;
    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override
        public void onDisplayAdded(int displayId) {}

        @Override
        public void onDisplayRemoved(int displayId) {}

        @Override
        public void onDisplayChanged(int displayId) {
            if (displayId != Display.DEFAULT_DISPLAY) return;
            int prevW = screenW, prevH = screenH;
            updateScreenSize();
            if (ballAttached && prevW > 0 && prevH > 0 && (prevW != screenW || prevH != screenH)) {
                float rx = clamp(curBallX / Math.max(1f, prevW - ballSizePx), 0f, 1f);
                float ry = clamp(curBallY / Math.max(1f, prevH - ballSizePx), 0f, 1f);
                curBallX = rx * Math.max(1f, screenW - ballSizePx);
                curBallY = ry * Math.max(1f, screenH - ballSizePx);
                saveBallPositionRel();
                clampPosition();
                updateBallWindow();
            }
        }
    };

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        int prevW = screenW, prevH = screenH;
        updateScreenSize();
        if (ballAttached) {
            // 分辨率变化：按相对比例把球移到新尺寸的对应位置，避免"球找不到"
            if (prevW > 0 && prevH > 0 && (prevW != screenW || prevH != screenH)) {
                float rx = clamp(curBallX / Math.max(1f, prevW - ballSizePx), 0f, 1f);
                float ry = clamp(curBallY / Math.max(1f, prevH - ballSizePx), 0f, 1f);
                curBallX = rx * Math.max(1f, screenW - ballSizePx);
                curBallY = ry * Math.max(1f, screenH - ballSizePx);
                saveBallPositionRel();
            }
            clampPosition();
            updateBallWindow();
        }
        // 旋转/配置变化后召回点也要按新屏幕重定位（否则旧 y 超出新屏高会"消失"）
        if (recallAttached) showRecallDot();
        // 摇杆/菜单打开时旋转，收起它们避免位置错乱
        if (gestureArmed) cancelGesture();
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    /** 真实状态栏高度（px）；取不到时回退 24dp。用于面板顶部避开状态栏。 */
    private int statusBarHeightPx() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        int h = id > 0 ? getResources().getDimensionPixelSize(id) : 0;
        return h > 0 ? h : (int) dp(24);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, getString(R.string.notif_channel_name),
                        NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification() {
        // 通知栏快捷动作（v292）：按钮随球态切换——球在屏=「隐藏悬浮球」，藏起来=「重新显示悬浮球」
        boolean hidden = ballState == STATE_HIDDEN;
        Intent showIntent = new Intent(this, FloatBallService.class);
        showIntent.setAction(ACTION_SHOW_BALL);
        PendingIntent showPi = PendingIntent.getService(this, 1, showIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(R.string.notif_title))
                .setContentText(getString(R.string.notif_text))
                // 点通知本体直接重新显示悬浮球（球在时幂等无副作用）
                .setContentIntent(showPi)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW);
        if (hidden) {
            b.addAction(0, getString(R.string.notif_show_ball), showPi);
        } else {
            Intent hideIntent = new Intent(this, FloatBallService.class);
            hideIntent.setAction(ACTION_HIDE_BALL);
            PendingIntent hidePi = PendingIntent.getService(this, 2, hideIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            b.addAction(0, getString(R.string.notif_hide_ball), hidePi);
        }
        return b.build();
    }
}
