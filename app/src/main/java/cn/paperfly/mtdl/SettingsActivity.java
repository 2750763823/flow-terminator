package cn.paperfly.mtdl;

import android.app.Activity;
import android.os.Bundle;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** 设置：并发任务数、默认线程数、仅 Wi-Fi、完成后自动安装。 */
public class SettingsActivity extends Activity {

    private TextView maxTasks, threads;
    private Switch swWifi, swInstall;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_settings);
        Prefs.init(this);
        TaskStore.init(this);

        maxTasks = findViewById(R.id.maxTasks);
        threads = findViewById(R.id.threads);
        swWifi = findViewById(R.id.swWifi);
        swInstall = findViewById(R.id.swInstall);

        findViewById(R.id.back).setOnClickListener(v -> finish());

        maxTasks.setText(String.valueOf(Prefs.maxTasks()));
        threads.setText(String.valueOf(Prefs.defaultThreads()));
        swWifi.setChecked(Prefs.wifiOnly());
        swInstall.setChecked(Prefs.autoInstall());

        findViewById(R.id.btnMinusTask).setOnClickListener(v -> {
            Prefs.setMaxTasks(Prefs.maxTasks() - 1);
            maxTasks.setText(String.valueOf(Prefs.maxTasks()));
            Toast.makeText(this, "下次启动下载服务时生效", Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.btnPlusTask).setOnClickListener(v -> {
            Prefs.setMaxTasks(Prefs.maxTasks() + 1);
            maxTasks.setText(String.valueOf(Prefs.maxTasks()));
            Toast.makeText(this, "下次启动下载服务时生效", Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.btnMinusThread).setOnClickListener(v -> {
            Prefs.setDefaultThreads(Prefs.defaultThreads() - 1);
            threads.setText(String.valueOf(Prefs.defaultThreads()));
        });
        findViewById(R.id.btnPlusThread).setOnClickListener(v -> {
            Prefs.setDefaultThreads(Prefs.defaultThreads() + 1);
            threads.setText(String.valueOf(Prefs.defaultThreads()));
        });
        swWifi.setOnCheckedChangeListener((x, on) -> Prefs.setWifiOnly(on));
        swInstall.setOnCheckedChangeListener((x, on) -> Prefs.setAutoInstall(on));

        android.widget.EditText resolver = findViewById(R.id.resolver);
        android.widget.EditText cookie = findViewById(R.id.cookie);
        resolver.setText(Prefs.resolver());
        cookie.setText(Prefs.cookie());
        android.widget.EditText tokAli = findViewById(R.id.tokAli);
        android.widget.EditText tokQuark = findViewById(R.id.tokQuark);
        android.widget.EditText tokBaidu = findViewById(R.id.tokBaidu);
        tokAli.setText(Prefs.token("ali"));
        tokQuark.setText(Prefs.token("quark"));
        tokBaidu.setText(Prefs.token("baidu"));
        TextView state = findViewById(R.id.resolveState);
        findViewById(R.id.btnTestResolve).setOnClickListener(v -> {
            String url = resolver.getText().toString().trim();
            if (!url.isEmpty() && !url.startsWith("http")) {
                state.setVisibility(android.view.View.VISIBLE);
                state.setText("地址要以 http:// 或 https:// 开头");
                return;
            }
            state.setVisibility(android.view.View.VISIBLE);
            state.setText("测试中…");
            new Thread(() -> {
                String r = Resolver.test(url, cookie.getText().toString().trim());
                runOnUiThread(() -> state.setText(r));
            }).start();
        });

        findViewById(R.id.btnSaveResolve).setOnClickListener(v -> {
            String svc = resolver.getText().toString().trim();
            if (!svc.isEmpty() && !svc.startsWith("http")) {
                Toast.makeText(this, "解析服务地址要以 http:// 或 https:// 开头", Toast.LENGTH_LONG).show();
                return;
            }
            Prefs.setResolver(svc);
            Prefs.setCookie(cookie.getText().toString());
            Prefs.setToken("ali", tokAli.getText().toString());
            Prefs.setToken("quark", tokQuark.getText().toString());
            Prefs.setToken("baidu", tokBaidu.getText().toString());
            Toast.makeText(this, "已保存解析设置", Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btnSplash).setOnClickListener(v -> {
            boolean on = !Prefs.splash();
            Prefs.setSplash(on);
            bindSplash();
            Toast.makeText(this, on ? "已开启启动画面" : "已关闭启动画面，下次启动直接进主界面",
                    Toast.LENGTH_SHORT).show();
        });
        bindSplash();

        findViewById(R.id.btnAbout).setOnClickListener(v ->
                startActivity(new android.content.Intent(this, AboutActivity.class)));
        ((TextView) findViewById(R.id.aboutSummary)).setText(versionSummary());

        TextView savePath = findViewById(R.id.savePath);
        savePath.setText("保存目录：" + TaskStore.downloadDir(this).getAbsolutePath());

        TextView about = findViewById(R.id.about);
        about.setText("流量终结者 2.1 · 多线程分段下载，支持断点续传\n单任务最多 64 线程，默认拉满，追求最快速度");
    }

    private void bindSplash() {
        boolean on = Prefs.splash();
        ((TextView) findViewById(R.id.splashSummary)).setText(on
                ? "显示 1.5 秒动画，可点「跳过」"
                : "已关闭，启动直接进主界面");
        ((TextView) findViewById(R.id.splashSwitch)).setText(on ? "开" : "关");
    }

    private String versionSummary() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager()
                    .getPackageInfo(getPackageName(), 0);
            return "v" + pi.versionName + "（" + pi.getLongVersionCode() + "）· 点击查看详情";
        } catch (Throwable e) {
            return "点击查看详情";
        }
    }
}
