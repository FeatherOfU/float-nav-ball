package top.saymzx.floatnavball;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

import androidx.core.content.ContextCompat;

/**
 * 开机自启动：设备启动 / 应用更新后，若用户已启用悬浮球且已授予悬浮窗权限，
 * 则拉起前台服务恢复悬浮球。部分 ROM 限制后台拉起时，用户手动打开一次应用即可。
 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        boolean shouldStart =
                Intent.ACTION_BOOT_COMPLETED.equals(action)
                        || "android.intent.action.QUICKBOOT_POWERON".equals(action)
                        || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action);
        if (!shouldStart) return;

        if (!Prefs.isEnabled(context)) return;
        if (!Settings.canDrawOverlays(context)) return; // 无权限时不强行拉起

        try {
            ContextCompat.startForegroundService(context,
                    new Intent(context, FloatBallService.class));
        } catch (Exception ignored) {
            // 某些 ROM 限制后台启动前台服务；忽略，用户可手动打开应用启用
        }
    }
}
