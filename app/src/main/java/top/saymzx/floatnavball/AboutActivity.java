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
    private View updateDot;
    private View rowUpdate;
    private String latestTag;
    private String apkUrl;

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

        UpdateChecker.check(version, (tag, hasUpdate, url) -> {
            latestTag = tag;
            apkUrl = url;
            if (hasUpdate) {
                updateValue.setText(getString(R.string.about_update_available, tag));
                updateDot.setVisibility(View.VISIBLE);
                // 发现新版本时，点击"版本更新"行直接开始下载
                rowUpdate.setOnClickListener(v ->
                        DownloadHelper.download(this, apkUrl, latestTag));
            } else {
                updateValue.setText(R.string.about_update_latest);
                updateDot.setVisibility(View.GONE);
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
