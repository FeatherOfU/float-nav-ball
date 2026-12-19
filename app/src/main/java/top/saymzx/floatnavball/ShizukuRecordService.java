package top.saymzx.floatnavball;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.widget.Toast;

import java.io.File;

/**
 * Shizuku 无感录屏服务：用特权 shell 跑系统 screenrecord，
 * 无授权框、无跳主页、无录屏指示。开始/停止靠往持久 shell 会话写命令。
 */
public class ShizukuRecordService extends Service {

    public static final String ACTION_STOP = "top.saymzx.floatnavball.SHIZUKU_RECORD_STOP";

    private static volatile boolean recording = false;
    public static boolean isRecording() { return recording; }

    private ShizukuShell shell;
    private String pidFile;
    private String outPath;
    private boolean stopped = false;
    private int sessionSeq = 0; // 每次开始录屏递增，用于区分「停止后延迟收尾」属于哪一次会话
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final BroadcastReceiver stopReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            stopRecording();
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (recording) return START_NOT_STICKY; // 已在录：忽略重复开始，避免多路 screenrecord 并发
        stopped = false;
        sessionSeq++;
        if (!ShizukuShell.available()) {
            Toast.makeText(this, R.string.screen_record_shizuku_unavailable, Toast.LENGTH_LONG).show();
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            shell = ShizukuShell.open();
            File outDir = new File("/sdcard/Movies/FloatNavBall");
            shell.write("mkdir -p '" + outDir.getAbsolutePath() + "'");

            String name = "FloatNavBall_" +
                    new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault())
                            .format(new java.util.Date()) + ".mp4";
            outPath = outDir.getAbsolutePath() + "/" + name;
            pidFile = outDir.getAbsolutePath() + "/.record_pid";

            // 后台起 screenrecord，把 pid 写文件；末尾 sleep 确保 pidfile 落盘。
            shell.write("screenrecord --bit-rate 6000000 '" + outPath + "' >/dev/null 2>&1 & echo $! > '" + pidFile + "'; sleep 1");
            recording = true;
            Toast.makeText(this, R.string.screen_record_started, Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, getString(R.string.screen_record_fail, String.valueOf(t.getMessage())),
                    Toast.LENGTH_LONG).show();
            if (shell != null) shell.close();
            stopSelf();
            return START_NOT_STICKY;
        }

        IntentFilter filter = new IntentFilter(ACTION_STOP);
        try { unregisterReceiver(stopReceiver); } catch (Throwable ignored) {} // 上一轮若还没收尾，先换掉旧注册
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
        final ShizukuShell s = shell;
        final String pid = pidFile;
        final String out = outPath;
        final int sid = sessionSeq;
        shell = null;

        if (s != null && pid != null) {
            try {
                // SIGINT 让 screenrecord 正常封装 mp4；读不到 pid 就 pkill 兜底。
                // 末尾 sleep 2 给封装留时间，之后才关 shell 会话。
                s.write("P=$(cat '" + pid + "' 2>/dev/null); "
                        + "if [ -n \"$P\" ]; then kill -INT \"$P\" 2>/dev/null; else pkill -INT screenrecord 2>/dev/null; fi; "
                        + "sleep 2; rm -f '" + pid + "'");
            } catch (Throwable ignored) {}
        }

        // 延迟关 shell，等 screenrecord 把 mp4 写完再断开会话。
        mainHandler.postDelayed(() -> {
            if (s != null) s.close();
            if (out != null) {
                triggerMediaScan(out);
                Toast.makeText(this, getString(R.string.screen_record_saved_path, out),
                        Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(this, R.string.screen_record_stopped, Toast.LENGTH_SHORT).show();
            }
            // 收尾期间若已经开了新一轮录屏（sessionSeq 变了），不能停掉新会话的服务/注销它的停止广播
            if (sessionSeq == sid) {
                try { unregisterReceiver(stopReceiver); } catch (Throwable ignored) {}
                stopSelf();
            }
        }, 2600);
    }

    /** 通知相册扫描新文件，让视频马上出现在相册里。 */
    private void triggerMediaScan(String path) {
        try {
            File f = new File(path);
            sendBroadcast(new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, Uri.fromFile(f)));
        } catch (Throwable ignored) {}
    }

    @Override
    public void onDestroy() {
        if (recording) stopRecording();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
