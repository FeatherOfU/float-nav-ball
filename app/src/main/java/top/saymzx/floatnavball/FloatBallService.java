package top.saymzx.floatnavball;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Point;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;

import top.saymzx.floatnavball.view.NavBallView;
import top.saymzx.floatnavball.view.RecallDotView;

import java.util.Locale;

/**
 * 悬浮球前台服务：悬浮球的全部生命周期与交互都集中在这里。
 *  - 拖拽移动、边缘半隐藏（透明度升高）、底部隐藏 + 召回点
 *  - 点按展开 返回/主页/多任务 菜单（动作委托给无障碍服务）
 *  - 实时响应主界面里的大小 / 透明度 / 开关改动
 */
public class FloatBallService extends Service
        implements SharedPreferences.OnSharedPreferenceChangeListener {

    private static final String CHANNEL_ID = "float_ball_channel";
    private static final int NOTIF_ID = 1001;
    private static volatile boolean running = false;

    public static boolean isRunning() {
        return running;
    }

    // 交互参数
    private static final float EDGE_ALPHA_FACTOR = 0.5f;   // 半隐藏时透明度系数
    private static final float EDGE_VISIBLE_FRACTION = 0.42f; // 半隐藏时露出比例
    private static final float BOTTOM_ZONE_DP = 56f;      // 底部隐藏区高度
    private static final float RECALL_SIZE_DP = 48f;      // 召回点触摸区域
    private static final float MENU_GAP_DP = 12f;

    private WindowManager windowManager;
    private NavBallView ballView;
    private WindowManager.LayoutParams ballParams;
    private boolean ballAttached = false;

    private RecallDotView recallDotView;
    private WindowManager.LayoutParams recallParams;
    private boolean recallAttached = false;

    private FrameLayout menuContainer;
    private LinearLayout menuPanel;
    private boolean menuOpen = false;

    // 球状态
    private static final int STATE_NORMAL = 0;   // 完全可见
    private static final int STATE_EDGE = 1;     // 边缘半隐藏
    private static final int STATE_HIDDEN = 2;   // 彻底隐藏（召回点）
    private int ballState = STATE_NORMAL;
    private int edgeSide = 0; // -1 左, 1 右

    private float ballSizePx;
    private float normalAlpha;
    private int screenW, screenH;
    private int touchSlop;

    // 拖拽跟踪
    private boolean dragging = false;
    private float downRawX, downRawY;
    private float startBallX, startBallY;
    private float curBallX, curBallY;

    // 诊断：记录触摸 raw 坐标范围；长按悬浮球弹出坐标信息
    private final Handler diagHandler = new Handler(Looper.getMainLooper());
    private final Runnable diagRunnable = this::showDiagOverlay;
    private float minRawX = Float.MAX_VALUE, maxRawX = -Float.MAX_VALUE;
    private float minRawY = Float.MAX_VALUE, maxRawY = -Float.MAX_VALUE;
    private boolean fingerDown = false;
    private boolean longPressShown = false;
    private FrameLayout diagContainer;
    private TextView diagText;

    // 自动回睡：召回/落点在底部附近且 2s 无交互 → 重新隐藏
    private static final long AUTO_HIDE_DELAY_MS = 2000L;
    private final Handler autoHideHandler = new Handler(Looper.getMainLooper());
    private final Runnable autoHideRunnable = this::autoHideNow;

    // 触摸坐标 -> 渲染坐标 的映射（应对外接屏 wm size override 造成的坐标空间错位）
    private float touchScaleX = 1f, touchScaleY = 1f;
    private float touchOffX = 0f, touchOffY = 0f;
    // 校准来源：触摸设备轴范围（-1 表示未检测到）
    private float calibXMin = -1, calibXMax = -1, calibYMin = -1, calibYMax = -1;

    private SharedPreferences prefs;
    private SharedPreferences.OnSharedPreferenceChangeListener selfListener;

    @Override
    public void onCreate() {
        super.onCreate();
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        prefs = Prefs.get(this);
        selfListener = this;
        touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        updateScreenSize();
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        running = true;
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, buildNotification(),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, buildNotification());
        }

        if (!Settings.canDrawOverlays(this)) {
            // 无悬浮窗权限：提示后退出（主界面会引导授权）
            Toast.makeText(this, R.string.need_overlay_permission, Toast.LENGTH_LONG).show();
            stopSelf();
            return START_NOT_STICKY;
        }

        prefs.registerOnSharedPreferenceChangeListener(selfListener);

        if (Prefs.isEnabled(this)) {
            showBall(true);
        } else {
            removeBall();
            stopSelf();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        autoHideHandler.removeCallbacks(autoHideRunnable);
        if (prefs != null && selfListener != null) {
            prefs.unregisterOnSharedPreferenceChangeListener(selfListener);
        }
        removeMenu();
        removeRecall();
        removeBall();
        closeDiagOverlay();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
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
                removeMenu();
                removeRecall();
                removeBall();
            }
        } else if (Prefs.KEY_SIZE_DP.equals(key) || Prefs.KEY_ALPHA.equals(key)) {
            applySizeAndAlpha();
            if (ballAttached) updateBallWindow();
        } else if (Prefs.KEY_RECALL_SIZE_DP.equals(key) || Prefs.KEY_RECALL_ALPHA.equals(key)
                || Prefs.KEY_RECALL_COLOR.equals(key)) {
            if (recallAttached) applyRecallStyle(recallDotView); // 召回点设置实时生效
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
        v.setOnTouchListener(ballTouchAdapter());
        return v;
    }

    private void showBall(boolean animateIn) {
        if (!Settings.canDrawOverlays(this)) return;
        applySizeAndAlphaValuesOnly();

        if (ballView == null) ballView = createBallView();

        // 恢复位置（始终恢复为完全可见的普通态）
        float[] def = defaultBallPosition();
        float[] pos = Prefs.getLastPosition(this, def[0], def[1]);
        curBallX = pos[0];
        curBallY = pos[1];
        ballState = STATE_NORMAL;
        edgeSide = 0;
        clampPosition();
        if (curBallY < topGuardPx()) {
            curBallY = topGuardPx(); // 恢复位置时也避开顶部带区
        }

        if (!ballAttached) {
            ballParams = buildBallParams();
            ballParams.x = (int) curBallX;
            ballParams.y = (int) curBallY;
            windowManager.addView(ballView, ballParams);
            ballAttached = true;
        } else {
            updateBallWindow();
        }

        if (animateIn) {
            ballView.setAlpha(0f);
            ballView.animate().alpha(normalAlpha).setDuration(200).start();
        } else {
            ballView.setAlpha(normalAlpha);
        }
        removeRecall();
        scheduleAutoHideIfNeeded(); // 召回后若停在底部附近，2s 无交互自动回睡
    }

    private void applySizeAndAlphaValuesOnly() {
        ballSizePx = dp(Prefs.getSizeDp(this));
        normalAlpha = Prefs.getAlpha(this);
    }

    private WindowManager.LayoutParams buildBallParams() {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                (int) ballSizePx, (int) ballSizePx,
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
        ballParams.width = (int) ballSizePx;
        ballParams.height = (int) ballSizePx;
        ballParams.x = (int) curBallX;
        ballParams.y = (int) curBallY;
        try {
            windowManager.updateViewLayout(ballView, ballParams);
        } catch (Exception ignored) {
        }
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
        float target = (ballState == STATE_EDGE) ? normalAlpha * EDGE_ALPHA_FACTOR : normalAlpha;
        ballView.setAlpha(target);
    }

    // ---------------------------------------------------------------- 触摸交互

    private View.OnTouchListener ballTouchAdapter() {
        return new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                updateRawRange(event);
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        dragging = false;
                        longPressShown = false;
                        fingerDown = true;
                        autoHideHandler.removeCallbacks(autoHideRunnable); // 有交互，取消回睡
                        downRawX = mapTouchX(event.getRawX());
                        downRawY = mapTouchY(event.getRawY());
                        startBallX = curBallX;
                        startBallY = curBallY;
                        v.setPressed(true);
                        diagHandler.postDelayed(diagRunnable, 700); // 长按 0.7s 弹诊断
                        return true;

                    case MotionEvent.ACTION_MOVE: {
                        float dx = mapTouchX(event.getRawX()) - downRawX;
                        float dy = mapTouchY(event.getRawY()) - downRawY;
                        if (!dragging && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                            dragging = true;
                            diagHandler.removeCallbacks(diagRunnable); // 拖动则取消诊断
                            if (menuOpen) removeMenu();
                        }
                        if (dragging) {
                            curBallX = startBallX + dx;
                            curBallY = startBallY + dy;
                            // 拖拽时允许越过左右边界一点，便于触发边缘吸附
                            curBallX = Math.max(-ballSizePx * 0.7f,
                                    Math.min(curBallX, screenW - ballSizePx * 0.3f));
                            curBallY = Math.max(0, Math.min(curBallY, screenH - ballSizePx));
                            ballState = STATE_NORMAL; // 拖动中先恢复为普通态
                            updateBallWindow();
                            applyBallAlpha();
                        }
                        return true;
                    }

                    case MotionEvent.ACTION_UP:
                        diagHandler.removeCallbacks(diagRunnable);
                        fingerDown = false;
                        v.setPressed(false);
                        if (longPressShown) {
                            // 已弹出诊断，本次不触发点击/拖拽逻辑
                        } else if (!dragging) {
                            handleBallTap();
                        } else {
                            handleBallDrop();
                        }
                        return true;

                    case MotionEvent.ACTION_CANCEL:
                        diagHandler.removeCallbacks(diagRunnable);
                        fingerDown = false;
                        v.setPressed(false);
                        return true;
                }
                return false;
            }
        };
    }

    private void updateRawRange(MotionEvent e) {
        float x = e.getRawX();
        float y = e.getRawY();
        if (x < minRawX) minRawX = x;
        if (x > maxRawX) maxRawX = x;
        if (y < minRawY) minRawY = y;
        if (y > maxRawY) maxRawY = y;
    }

    /** 长按悬浮球：弹出全屏大面板显示诊断信息（Toast 太小显示不全）。点按任意处关闭。 */
    private void showDiagOverlay() {
        if (!fingerDown || dragging) return;
        longPressShown = true;
        String msg = buildDiagMessage();

        if (diagContainer == null) {
            diagText = new TextView(this);
            diagText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
            diagText.setTextColor(0xFFEEEEEE);
            diagText.setLineSpacing(dp(5), 1.0f);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xE6101216);
            bg.setCornerRadius(dp(16));
            diagText.setBackground(bg);
            diagText.setPadding((int) dp(22), (int) dp(18), (int) dp(22), (int) dp(18));

            diagContainer = new FrameLayout(this);
            diagContainer.setBackgroundColor(0x66000000);
            diagContainer.setClickable(true);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
            diagContainer.addView(diagText, lp);
            diagContainer.setOnClickListener(v -> closeDiagOverlay());

            WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                    screenW, screenH, overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT);
            p.gravity = Gravity.TOP | Gravity.START;
            p.x = 0;
            p.y = 0;
            applyFullDisplay(p);
            windowManager.addView(diagContainer, p);
        }
        diagText.setText(msg);
    }

    private String buildDiagMessage() {
        int mw = -1, mh = -1;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.graphics.Rect b = windowManager.getCurrentWindowMetrics().getBounds();
            mw = b.width();
            mh = b.height();
        }
        Point rp = new Point();
        windowManager.getDefaultDisplay().getRealSize(rp);
        float density = getResources().getDisplayMetrics().density;
        return String.format(Locale.US,
                "逻辑用(实际采用) %1$d × %2$d\nRealSize %3$d × %4$d\ndensity %5$.2f\n" +
                        "校正缩放 X%6$.2f Y%7$.2f\n触摸轴X %8$.0f~%9$.0f\n触摸轴Y %10$.0f~%11$.0f\n" +
                        "球当前坐标 %12$.0f , %13$.0f\n触摸 rawX %14$.0f ~ %15$.0f\n触摸 rawY %16$.0f ~ %17$.0f\n\n（点按任意处关闭）",
                screenW, screenH, rp.x, rp.y,
                density, touchScaleX, touchScaleY,
                calibXMin, calibXMax, calibYMin, calibYMax,
                curBallX, curBallY, minRawX, maxRawX, minRawY, maxRawY);
    }

    private void closeDiagOverlay() {
        if (diagContainer != null) {
            try {
                windowManager.removeViewImmediate(diagContainer);
            } catch (Exception ignored) {
            }
        }
        diagContainer = null;
        diagText = null;
    }

    private void handleBallTap() {
        if (ballState == STATE_EDGE) {
            // 从边缘弹出为完全可见
            popOutFromEdge();
        } else {
            if (menuOpen) removeMenu();
            else openMenu();
        }
    }

    /** 顶部守卫高度：状态栏带区在本机约 188px(≈63dp)，取 70dp 留余量。 */
    private float topGuardPx() {
        return dp(70);
    }

    // ---------------------------------------------------------------- 自动回睡

    private boolean isNearBottom() {
        return curBallY + ballSizePx > screenH - dp(120);
    }

    private void scheduleAutoHideIfNeeded() {
        autoHideHandler.removeCallbacks(autoHideRunnable);
        if (dragging || !ballAttached || ballState != STATE_NORMAL) return;
        if (!isNearBottom()) return;
        autoHideHandler.postDelayed(autoHideRunnable, AUTO_HIDE_DELAY_MS);
    }

    private void autoHideNow() {
        if (!dragging && ballAttached && ballState == STATE_NORMAL && isNearBottom()) {
            hideBallToRecall();
        }
    }

    private void applyRecallStyle(RecallDotView v) {
        if (v == null) return;
        v.setDotStyle(Prefs.recallColor(Prefs.getRecallColorIndex(this)),
                Prefs.getRecallAlpha(this), Prefs.getRecallSizeDp(this));
    }

    private void popOutFromEdge() {
        float margin = dp(12);
        if (edgeSide < 0) {
            curBallX = margin;
        } else {
            curBallX = screenW - ballSizePx - margin;
        }
        curBallY = Math.max(0, Math.min(curBallY, screenH - ballSizePx));
        ballState = STATE_NORMAL;
        edgeSide = 0;
        applyBallAlpha();
        updateBallWindow();
        Prefs.savePosition(this, curBallX, curBallY);
        scheduleAutoHideIfNeeded();
    }

    private void handleBallDrop() {
        float bottomZone = dp(BOTTOM_ZONE_DP);
        float edgeThreshold = Math.max(dp(20), ballSizePx * 0.35f);

        if (curBallY + ballSizePx > screenH - bottomZone) {
            hideBallToRecall();
            return;
        }
        // 顶部守卫：顶部带区是状态栏/通知栏的触摸地盘（层级比球高，应用侧无法越过），
        // 球停在那里会抓不住；松手时自动吸附到最靠上的可控制行。
        if (curBallY < topGuardPx()) {
            curBallY = topGuardPx();
            applyBallAlpha();
            updateBallWindow();
        }
        if (curBallX < edgeThreshold) {
            snapToEdge(-1);
        } else if (curBallX + ballSizePx > screenW - edgeThreshold) {
            snapToEdge(1);
        } else {
            ballState = STATE_NORMAL;
            edgeSide = 0;
            applyBallAlpha();
            updateBallWindow();
            Prefs.savePosition(this, curBallX, curBallY);
            scheduleAutoHideIfNeeded();
        }
    }

    private void snapToEdge(int side) {
        edgeSide = side;
        ballState = STATE_EDGE;
        if (side < 0) {
            curBallX = -ballSizePx * (1f - EDGE_VISIBLE_FRACTION);
        } else {
            curBallX = screenW - ballSizePx * EDGE_VISIBLE_FRACTION;
        }
        curBallY = Math.max(0, Math.min(curBallY, screenH - ballSizePx));
        applyBallAlpha();
        updateBallWindow();
    }

    // ---------------------------------------------------------------- 隐藏 + 召回点

    private void hideBallToRecall() {
        ballState = STATE_HIDDEN;
        // 记住当前位置以便召回
        Prefs.savePosition(this,
                Math.max(0, Math.min(curBallX, screenW - ballSizePx)),
                Math.max(0, Math.min(curBallY, screenH - ballSizePx)));
        removeMenu();

        // 球淡出后移除
        if (ballView != null) {
            ballView.animate().alpha(0f).setDuration(160).withEndAction(this::removeBallViewOnly).start();
        } else {
            removeBallViewOnly();
        }
        showRecallDot();
    }

    private void showRecallDot() {
        float recallSize = dp(RECALL_SIZE_DP);
        float rx = Math.max(dp(4), Math.min(curBallX + ballSizePx / 2f - recallSize / 2f,
                screenW - recallSize - dp(4)));
        float ry = screenH - recallSize - dp(6);

        if (!recallAttached) {
            recallDotView = new RecallDotView(this);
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
        recallParams.x = (int) rx;
        recallParams.y = (int) ry;
        if (recallAttached) {
            try {
                windowManager.updateViewLayout(recallDotView, recallParams);
            } catch (Exception ignored) {
            }
        }
    }

    private void recallBall() {
        removeRecall();
        showBall(true);
    }

    private void removeRecall() {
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

    // ---------------------------------------------------------------- 菜单

    private void openMenu() {
        if (menuOpen) return;
        updateScreenSize();

        menuContainer = new FrameLayout(this);
        menuContainer.setBackgroundColor(Color.TRANSPARENT);
        menuContainer.setOnClickListener(v -> removeMenu()); // 点空白处收起

        menuPanel = new LinearLayout(this);
        menuPanel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF526292E); // 中性深灰，扁平
        bg.setCornerRadius(dp(16));
        menuPanel.setBackground(bg);
        menuPanel.setPadding((int) dp(8), (int) dp(10), (int) dp(8), (int) dp(10));
        menuPanel.setElevation(dp(6));

        menuPanel.addView(makeMenuItem(R.drawable.ic_back, getString(R.string.action_back),
                AccessibilityService.GLOBAL_ACTION_BACK));
        menuPanel.addView(makeMenuItem(R.drawable.ic_home, getString(R.string.action_home),
                AccessibilityService.GLOBAL_ACTION_HOME));
        menuPanel.addView(makeMenuItem(R.drawable.ic_recents, getString(R.string.action_recents),
                AccessibilityService.GLOBAL_ACTION_RECENTS));
        menuPanel.addView(makeMenuItem(R.drawable.ic_shade, getString(R.string.action_notifications),
                AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS));

        // 预测量以便精确定位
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

        WindowManager.LayoutParams menuParams = new WindowManager.LayoutParams(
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
    }

    private View makeMenuItem(int iconRes, String label, int globalAction) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding((int) dp(10), (int) dp(9), (int) dp(14), (int) dp(9));
        GradientDrawable itemBg = new GradientDrawable();
        itemBg.setColor(0x00000000);
        itemBg.setCornerRadius(dp(12));
        RippleDrawable ripple = new RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33FFFFFF), itemBg, null);
        row.setBackground(ripple);

        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        int iconBox = (int) dp(34);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(iconBox, iconBox);
        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        icon.setPadding((int) dp(6), (int) dp(6), (int) dp(6), (int) dp(6));
        row.addView(icon, iconLp);

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(0xFFEDEDF2);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tvLp.leftMargin = (int) dp(10);
        row.addView(tv, tvLp);

        row.setOnClickListener(v -> {
            removeMenu();
            performGlobalNav(globalAction);
        });
        return row;
    }

    private void performGlobalNav(int globalAction) {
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
    }

    private void removeMenu() {
        if (menuOpen && menuContainer != null) {
            try {
                windowManager.removeViewImmediate(menuContainer);
            } catch (Exception ignored) {
            }
        }
        menuOpen = false;
        menuContainer = null;
        menuPanel = null;
        scheduleAutoHideIfNeeded(); // 菜单收起也算"交互结束"，重新计时
    }

    // ---------------------------------------------------------------- 工具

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

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        updateScreenSize();
        if (ballAttached) {
            clampPosition();
            updateBallWindow();
        }
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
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
        Intent intent = new Intent(this, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        PendingIntent pi = PendingIntent.getActivity(this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(R.string.notif_title))
                .setContentText(getString(R.string.notif_text))
                .setContentIntent(pi)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }
}
