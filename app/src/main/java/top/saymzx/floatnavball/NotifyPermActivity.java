package top.saymzx.floatnavball;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;

/** v246 透明授权页：回放首次走到推送通知步且通知权限没授时，带出一次系统授权框。
 *  授不授都立刻 finish，界面零存在；拒绝后系统不再弹窗，回放里该步按跳过记日志。 */
public class NotifyPermActivity extends Activity {

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT < 33
                || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED) {
            finish();
            return;
        }
        requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 1);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        finish();
    }
}