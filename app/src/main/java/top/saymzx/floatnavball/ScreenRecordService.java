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
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 录屏前台服务：拿 MediaProjection 后用 MediaRecorder + VirtualDisplay
 * 把整屏录成 mp4 直接存到公共 Movies 目录。再点一次录屏动作（广播）或点通知即停止。
 *
 * Android 10+ 还会同时用 AudioPlaybackCapture 录系统内部正在播放的声音，
 * 录完把视频轨+音频轨合成一个 mp4（合成失败就退回纯视频，不影响录屏本身）。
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

    // 内录音频（Android 10+）：视频/音频先录到 cache 临时文件，停止后合成再写进相册
    private ScreenAudioRecorder audioRecorder;
    private File tempVideoFile;
    private File tempAudioFile;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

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

            // 先录到临时文件；停止后（可能带音频）再写进上面的相册 uri
            tempVideoFile = new File(getCacheDir(), "sr_video_" + System.currentTimeMillis() + ".mp4");
            recorder = new MediaRecorder();
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
            recorder.setVideoSize(width, height);
            recorder.setVideoFrameRate(30);
            recorder.setVideoEncodingBitRate(6_000_000);
            recorder.setOutputFile(tempVideoFile.getAbsolutePath());
            recorder.prepare();

            virtualDisplay = projection.createVirtualDisplay(
                    "FloatNavBallRecord", width, height, density,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    recorder.getSurface(), null, null);

            recorder.start();
            recorderStarted = true;
            recording = true;
            startAudioCapture();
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

    /** 尽量开内录音频：Android 10+ 且已授 RECORD_AUDIO；失败就只录视频，不影响录屏本身。 */
    private void startAudioCapture() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        try {
            tempAudioFile = new File(getCacheDir(), "sr_audio_" + System.currentTimeMillis() + ".mp4");
            audioRecorder = new ScreenAudioRecorder(projection, tempAudioFile);
            audioRecorder.start();
        } catch (Throwable t) {
            audioRecorder = null;
            tempAudioFile = null;
        }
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
        final ScreenAudioRecorder ar = audioRecorder;
        audioRecorder = null;
        if (ar != null) ar.stop();
        // 音频还在收尾时不能先 stop projection（AudioPlaybackCapture 依赖 projection 有效）
        final MediaProjection proj = projection;
        virtualDisplay = null;
        recorder = null;
        projection = null;
        recorderStarted = false;
        try { unregisterReceiver(stopReceiver); } catch (Throwable ignored) {}
        stopForeground(true);

        final ParcelFileDescriptor pfd = outputPfd;
        final File vf = tempVideoFile;
        final File af = tempAudioFile;
        outputPfd = null;
        tempVideoFile = null;
        tempAudioFile = null;
        final Context appCtx = getApplicationContext();

        Thread fin = new Thread(() -> {
            try {
                if (ar != null) ar.await(4000);
                try { if (proj != null) proj.stop(); } catch (Throwable ignored) {}
                boolean audioOk = ar != null && ar.isSuccess()
                        && af != null && af.exists() && af.length() > 0;
                if (pfd != null && vf != null && vf.exists() && vf.length() > 0) {
                    boolean done = false;
                    if (audioOk) {
                        File merged = new File(appCtx.getCacheDir(),
                                "sr_out_" + System.currentTimeMillis() + ".mp4");
                        try {
                            muxVideoAudio(vf, af, merged);
                            copyFileToPfd(merged, pfd);
                            done = true;
                        } catch (Throwable t) {
                            done = false;
                        } finally {
                            try { merged.delete(); } catch (Throwable ignored) {}
                        }
                    }
                    if (!done) {
                        try { copyFileToPfd(vf, pfd); } catch (Throwable ignored) {}
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                try { if (pfd != null) pfd.close(); } catch (Throwable ignored) {}
                try { if (vf != null) vf.delete(); } catch (Throwable ignored) {}
                try { if (af != null) af.delete(); } catch (Throwable ignored) {}
                mainHandler.post(() -> {
                    Toast.makeText(appCtx, R.string.screen_record_stopped, Toast.LENGTH_SHORT).show();
                    stopSelf();
                });
            }
        }, "screenrec-finalize");
        fin.start();
    }

    /**
     * 把视频 mp4（MediaRecorder 录的）和音频 mp4（ScreenAudioRecorder 录的）
     * 按时间戳交错写进同一个 mp4。
     */
    private static void muxVideoAudio(File video, File audio, File out) throws Exception {
        MediaExtractor ve = new MediaExtractor();
        MediaExtractor ae = new MediaExtractor();
        MediaMuxer mux = null;
        try {
            ve.setDataSource(video.getAbsolutePath());
            ae.setDataSource(audio.getAbsolutePath());
            int vTrack = -1, aTrack = -1;
            MediaFormat vFmt = null, aFmt = null;
            for (int i = 0; i < ve.getTrackCount(); i++) {
                MediaFormat f = ve.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("video/")) { vTrack = i; vFmt = f; break; }
            }
            for (int i = 0; i < ae.getTrackCount(); i++) {
                MediaFormat f = ae.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) { aTrack = i; aFmt = f; break; }
            }
            if (vTrack < 0 || vFmt == null) throw new IllegalStateException("没有视频轨");
            if (aTrack < 0 || aFmt == null) throw new IllegalStateException("没有音频轨");

            mux = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int vOut = mux.addTrack(vFmt);
            int aOut = mux.addTrack(aFmt);
            mux.start();

            ve.selectTrack(vTrack);
            ae.selectTrack(aTrack);
            ByteBuffer buf = ByteBuffer.allocate(1 << 20);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long vTs = ve.getSampleTime();
            long aTs = ae.getSampleTime();
            while (vTs >= 0 || aTs >= 0) {
                boolean takeVideo = vTs >= 0 && (aTs < 0 || vTs <= aTs);
                MediaExtractor src = takeVideo ? ve : ae;
                long ts = takeVideo ? vTs : aTs;
                buf.clear();
                int size = src.readSampleData(buf, 0);
                if (size < 0) {
                    if (takeVideo) vTs = -1; else aTs = -1;
                    continue;
                }
                info.offset = 0;
                info.size = size;
                info.presentationTimeUs = ts;
                info.flags = src.getSampleFlags();
                mux.writeSampleData(takeVideo ? vOut : aOut, buf, info);
                src.advance();
                if (takeVideo) vTs = ve.getSampleTime(); else aTs = ae.getSampleTime();
            }
            mux.stop();
            mux.release();
            mux = null;
        } finally {
            try { ve.release(); } catch (Throwable ignored) {}
            try { ae.release(); } catch (Throwable ignored) {}
            try { if (mux != null) mux.release(); } catch (Throwable ignored) {}
        }
    }

    /** 把临时 mp4 整个写进相册 uri 的 fd（不关闭 fd，交给调用方关闭 pfd）。 */
    private static void copyFileToPfd(File src, ParcelFileDescriptor pfd) throws Exception {
        FileInputStream in = new FileInputStream(src);
        try {
            FileOutputStream out = new FileOutputStream(pfd.getFileDescriptor());
            byte[] buf = new byte[256 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
        }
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
