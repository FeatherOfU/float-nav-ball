package top.saymzx.floatnavball;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 录屏前台服务：拿 MediaProjection 后用 MediaRecorder + VirtualDisplay
 * 把整屏录成 mp4 直接存到公共 Movies 目录。再点一次录屏动作（广播）或点通知即停止。
 */
public class ScreenRecordService extends Service {

    public static final String ACTION_STOP = "top.saymzx.floatnavball.SCREEN_RECORD_STOP";
    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_DATA = "data";

    private static final String CHANNEL_ID = "screen_record_channel";
    private static final int NOTIF_ID = 2002;

    private static volatile boolean recording = false;
    public static boolean isRecording() { return recording; }

    private MediaProjection projection;
    private MediaRecorder recorder;
    private VirtualDisplay virtualDisplay;
    private ParcelFileDescriptor outputPfd;
    private boolean recorderStarted = false;
    private boolean stopped = false;

    private final BroadcastReceiver stopReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            stopRecording();
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (recording) return START_NOT_STICKY; // 已在录：忽略重复开始，避免覆盖正在录制的实例
        if (intent == null || intent.getExtras() == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        Bundle extras = intent.getExtras();
        int resultCode = extras.getInt(EXTRA_RESULT_CODE, -1);
        Intent data = extras.getParcelable(EXTRA_DATA);
        if (resultCode != android.app.Activity.RESULT_OK || data == null) {
            Toast.makeText(this, R.string.screen_record_denied, Toast.LENGTH_SHORT).show();
            stopSelf();
            return START_NOT_STICKY;
        }
        stopped = false;

        createChannel();
        Notification notif = buildNotification();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIF_ID, notif);
        }

        try {
            MediaProjectionManager mpm =
                    (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            projection = mpm.getMediaProjection(resultCode, data);
            projection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    stopRecording();
                }
            }, null);

            DisplayMetrics dm = new DisplayMetrics();
            WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            wm.getDefaultDisplay().getRealMetrics(dm);
            int width = dm.widthPixels;
            int height = dm.heightPixels;
            int density = dm.densityDpi;

            // 视频存公共 Movies/FloatNavBall 目录
            String name = "FloatNavBall_" +
                    new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date()) + ".mp4";
            ContentValues values = new ContentValues();
            values.put(MediaStore.Video.Media.DISPLAY_NAME, name);
            values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.put(MediaStore.Video.Media.RELATIVE_PATH,
                        android.os.Environment.DIRECTORY_MOVIES + "/FloatNavBall");
            }
            Uri uri = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IllegalStateException("相册插入失败");
            outputPfd = getContentResolver().openFileDescriptor(uri, "w");
            if (outputPfd == null) throw new IllegalStateException("文件描述符获取失败");

            recorder = new MediaRecorder();
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
            recorder.setVideoSize(width, height);
            recorder.setVideoFrameRate(30);
            recorder.setVideoEncodingBitRate(6_000_000);
            recorder.setOutputFile(outputPfd.getFileDescriptor());
            recorder.prepare();

            virtualDisplay = projection.createVirtualDisplay(
                    "FloatNavBallRecord", width, height, density,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    recorder.getSurface(), null, null);

            recorder.start();
            recorderStarted = true;
            recording = true;
            Toast.makeText(this, R.string.screen_record_started, Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, getString(R.string.screen_record_fail, String.valueOf(t.getMessage())),
                    Toast.LENGTH_LONG).show();
            stopRecording();
        }

        IntentFilter filter = new IntentFilter(ACTION_STOP);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(stopReceiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(stopReceiver, filter);
        }
        return START_NOT_STICKY;
    }

    private void stopRecording() {
        if (stopped) return;
        stopped = true;
        recording = false;
        try { if (virtualDisplay != null) virtualDisplay.release(); } catch (Throwable ignored) {}
        try {
            if (recorder != null) {
                if (recorderStarted) recorder.stop();
                recorder.reset();
                recorder.release();
            }
        } catch (Throwable ignored) {}
        try { if (projection != null) projection.stop(); } catch (Throwable ignored) {}
        try { if (outputPfd != null) outputPfd.close(); } catch (Throwable ignored) {}
        virtualDisplay = null;
        recorder = null;
        projection = null;
        outputPfd = null;
        recorderStarted = false;
        try { unregisterReceiver(stopReceiver); } catch (Throwable ignored) {}
        Toast.makeText(this, R.string.screen_record_stopped, Toast.LENGTH_SHORT).show();
        stopForeground(true);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        if (recording) stopRecording();
        super.onDestroy();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, getString(R.string.screen_record_notif_title),
                        NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification() {
        Intent stop = new Intent(ACTION_STOP).setPackage(getPackageName());
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getBroadcast(this, 0, stop, flags);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(R.string.screen_record_notif_title))
                .setContentText(getString(R.string.screen_record_notif_text))
                .setContentIntent(pi)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
