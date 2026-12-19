package top.saymzx.floatnavball;

import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

/**
 * 录屏授权中转：透明 Activity，只负责调系统 MediaProjection 授权框。
 * 悬浮球在 Service 里无法 startActivityForResult，借它拿到 result 再交给录屏服务。
 * 验证原型：确认从悬浮球点击能否稳定弹出授权框。
 */
public class ScreenRecordAuthActivity extends Activity {

    private static final int REQ_CAPTURE = 2001;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MediaProjectionManager mpm =
                (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        if (mpm == null) {
            Toast.makeText(this, R.string.screen_record_denied, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_CAPTURE) return;
        if (resultCode == RESULT_OK && data != null) {
            Intent i = new Intent(this, ScreenRecordService.class);
            i.putExtra(ScreenRecordService.EXTRA_RESULT_CODE, resultCode);
            i.putExtra(ScreenRecordService.EXTRA_DATA, data);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(i);
            } else {
                startService(i);
            }
        } else {
            Toast.makeText(this, R.string.screen_record_denied, Toast.LENGTH_SHORT).show();
        }
        finish();
    }
}
