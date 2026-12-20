package top.saymzx.floatnavball;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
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
    private static final int REQ_AUDIO_PERM = 2002;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 常规录屏会顺手录系统内部声音（Android 10+）：先要录音权限；拒绝也照录，只是没声音
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO_PERM);
            return;
        }
        startProjectionRequest();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_AUDIO_PERM) {
            if (grantResults.length == 0 || grantResults[0] != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, R.string.screen_record_audio_denied, Toast.LENGTH_SHORT).show();
            }
            startProjectionRequest();
        }
    }

    private void startProjectionRequest() {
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
