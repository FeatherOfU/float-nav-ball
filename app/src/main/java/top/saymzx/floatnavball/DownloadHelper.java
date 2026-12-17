package top.saymzx.floatnavball;

import android.app.DownloadManager;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.widget.Toast;

/** 用系统 DownloadManager 在后台下载 APK，完成后系统通知栏可直接点击安装。 */
public final class DownloadHelper {

    private DownloadHelper() {}

    public static void download(Context ctx, String url, String versionTag) {
        if (url == null || url.isEmpty()) {
            Toast.makeText(ctx, "暂未找到下载地址", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            DownloadManager dm = (DownloadManager) ctx.getSystemService(Context.DOWNLOAD_SERVICE);
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            req.setTitle("悬浮导航球 " + versionTag);
            req.setDescription("正在下载新版安装包");
            req.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setMimeType("application/vnd.android.package-archive");
            req.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS, "float-nav-ball-" + versionTag + ".apk");
            dm.enqueue(req);
            Toast.makeText(ctx, "已开始下载，完成后点通知安装", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(ctx, "下载启动失败", Toast.LENGTH_SHORT).show();
        }
    }
}
