package top.saymzx.floatnavball;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

/** 关于页：版本信息 + 更新红点 + 项目主页 / 更新日志。 */
public class AboutActivity extends AppCompatActivity {

    private TextView updateValue;
    private TextView mirrorValue;
    private View updateDot;
    private View rowUpdate;
    private String latestTag;
    private String apkUrl;
    private boolean checking = false;
    private boolean hasUpdate = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_about);
        setupBack();

        String version = BuildConfig.VERSION_NAME;
        ((TextView) findViewById(R.id.versionValue)).setText(version);
        updateValue = findViewById(R.id.updateValue);
        updateDot = findViewById(R.id.updateDot);
        rowUpdate = findViewById(R.id.rowUpdate);

        // 默认展示"已是最新版本"，联网查到新版本后再更新（失败不兜底，保持默认）
        updateValue.setText(R.string.about_update_latest);

        findViewById(R.id.rowGithub).setOnClickListener(v ->
                openUrl("https://github.com/FeatherOfU/float-nav-ball"));
        findViewById(R.id.rowChangelog).setOnClickListener(v ->
                openUrl("https://github.com/FeatherOfU/float-nav-ball/blob/main/CHANGELOG.md"));

        // v294：行常驻可点——没更新时点=重查（文字变「检测中…」），有更新时点=跳转浏览器下载
        rowUpdate.setOnClickListener(v -> {
            if (checking) return;
            if (hasUpdate && apkUrl != null && !apkUrl.isEmpty()) {
                openBrowserDownload();
                return;
            }
            runCheck(version);
        });
        runCheck(version);

        // v294：下载镜像前缀设置（更新包走探测链：自定义前缀 > 内置候选 > 直连）
        mirrorValue = findViewById(R.id.mirrorValue);
        refreshMirrorValue();
        findViewById(R.id.rowMirror).setOnClickListener(v -> showMirrorDialog());

    }

    private void refreshMirrorValue() {
        String p = Prefs.getDlMirrorPrefix(this);
        mirrorValue.setText(p.isEmpty() ? getString(R.string.about_mirror_direct) : p);
    }

    /** v299：更新下载改跳转浏览器——浏览器自带下载器接管（续传/多线程看浏览器能力）。
     *  v302：跳之前先跑探测链选源（自定义前缀>内置镜像>直连），把选中地址交给浏览器。 */
    private void openBrowserDownload() {
        android.widget.Toast.makeText(this, R.string.about_dl_probing,
                android.widget.Toast.LENGTH_SHORT).show();
        DownloadHelper.probeAndPick(this, apkUrl, chosen -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(chosen)));
            } catch (Throwable t) {
                android.widget.Toast.makeText(this, R.string.about_dl_browser_fail,
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** 下载镜像前缀编辑弹窗：空 = 直连 GitHub。 */
    private void showMirrorDialog() {
        final android.widget.EditText et = new android.widget.EditText(this);
        et.setText(Prefs.getDlMirrorPrefix(this));
        et.setHint(R.string.about_mirror_hint);
        int pad = (int) (getResources().getDisplayMetrics().density * 20);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(et);
        new CenteredDialogs.Builder(this)
                .setTitle(R.string.about_mirror_title)
                .setView(box)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    Prefs.setDlMirrorPrefix(this, et.getText().toString());
                    refreshMirrorValue();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** 跑一次检查更新：文字进「检测中…」，回调后刷新文字/红点/行行为；网络失败 toast 提示。 */
    private void runCheck(String version) {
        checking = true;
        updateValue.setText(R.string.about_update_checking);
        UpdateChecker.check(version, (tag, upd, url, err) -> {
            checking = false;
            latestTag = tag;
            apkUrl = url;
            hasUpdate = upd;
            if (upd) {
                updateValue.setText(getString(R.string.about_update_available, tag));
                updateDot.setVisibility(View.VISIBLE);
            } else {
                updateValue.setText(R.string.about_update_latest);
                updateDot.setVisibility(View.GONE);
                if (tag == null) {
                    // v300：失败原因跟 toast（代理/弱网定位用）：如 SocketTimeoutException / HTTP 403
                    String msg = getString(R.string.about_update_check_fail);
                    if (err != null && !err.isEmpty()) msg = msg + "：" + err;
                    android.widget.Toast.makeText(this, msg,
                            android.widget.Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    private void setupBack() {
        androidx.appcompat.app.ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.setTitle(R.string.about_title);
            ab.setDisplayHomeAsUpEnabled(true);
        }
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
