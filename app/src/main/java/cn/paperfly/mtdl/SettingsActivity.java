package cn.paperfly.mtdl;

import android.app.Activity;
import android.os.Bundle;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** 设置：并发任务数、默认线程数、仅 Wi-Fi、完成后自动安装。 */
public class SettingsActivity extends BaseActivity {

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
        bindTheme();

        swWifi.setOnCheckedChangeListener((x, on) -> Prefs.setWifiOnly(on));
        swInstall.setOnCheckedChangeListener((x, on) -> Prefs.setAutoInstall(on));

        android.widget.EditText resolver = findViewById(R.id.resolver);
        android.widget.EditText cookie = findViewById(R.id.cookie);
        resolver.setText(Prefs.resolver());
        cookie.setText(Prefs.cookie());
        android.widget.EditText tokAli = findViewById(R.id.tokAli);
        android.widget.EditText tok123 = findViewById(R.id.tok123);
        android.widget.EditText tokQuark = findViewById(R.id.tokQuark);
        android.widget.EditText tokBaidu = findViewById(R.id.tokBaidu);
        tokAli.setText(Prefs.token("ali"));
        buildLogins();
        buildLogins();
        buildLogins();
        tok123.setText(Prefs.pan123Cookie());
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
            Prefs.setPan123Cookie(tok123.getText().toString());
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

    private void login(int id, final String key, final String url,
                       final String domain, final String marker) {
        login(id, key, url, domain, marker, "");
    }

    private void login(int id, final String key, final String url,
                       final String domain, final String marker, final String ua) {
        findViewById(id).setOnClickListener(new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) {
                android.content.Intent it = new android.content.Intent(
                        SettingsActivity.this, LoginActivity.class);
                it.putExtra(LoginActivity.EXTRA_KEY, key);
                it.putExtra(LoginActivity.EXTRA_URL, url);
                it.putExtra(LoginActivity.EXTRA_DOMAIN, domain);
                it.putExtra(LoginActivity.EXTRA_MARKER, marker);
                it.putExtra("ua", ua);
                startActivity(it);
            }
        });
    }

    private static final String[][] LOGINS = {
        {"123 云盘", "pan123", "https://www.123pan.com/", "https://www.123pan.com", "_token="},
        {"夸克网盘", "quark", "https://pan.quark.cn/", "https://pan.quark.cn", "__pus|__puus", "desktop"},
        {"UC 网盘", "uc", "https://drive.uc.cn/", "https://drive.uc.cn", "__pus"},
        {"百度网盘", "baidu", "https://pan.baidu.com/", "https://pan.baidu.com", "BDUSS"},
        {"阿里云盘", "ali", "https://www.alipan.com/", "https://www.alipan.com", ""},
        {"迅雷云盘", "xunlei", "https://pan.xunlei.com/", "https://pan.xunlei.com", ""},
        {"天翼云盘", "tianyi", "https://cloud.189.cn/", "https://cloud.189.cn", ""},
        {"移动云盘", "yidong", "https://yun.139.com/", "https://yun.139.com", ""},
        {"联通云盘", "liantong", "https://pan.wo.cn/", "https://pan.wo.cn", ""},
        {"腾讯微云", "weiyun", "https://www.weiyun.com/", "https://www.weiyun.com", ""},
        {"115 网盘", "115", "https://115.com/", "https://115.com", ""},
        {"蓝奏云", "lanzou", "https://wwaxy.lanzoum.com/", "https://wwaxy.lanzoum.com", ""},
        {"蓝奏云优享版", "lanzouyx", "https://www.ilanzou.com/", "https://www.ilanzou.com", ""},
        {"小飞机网盘", "xfj", "https://www.feijipan.com/", "https://www.feijipan.com", ""},
        {"城通网盘", "ctfile", "https://www.ctfile.com/", "https://www.ctfile.com", ""},
        {"PikPak", "pikpak", "https://mypikpak.com/", "https://mypikpak.com", ""},
        {"光鸭云盘", "guangya", "https://www.guangyapan.com/", "https://www.guangyapan.com", ""}
    };

    private void buildLogins() {
        android.widget.LinearLayout box = (android.widget.LinearLayout) findViewById(R.id.loginBox);
        box.removeAllViews();
        float d = getResources().getDisplayMetrics().density;
        for (final String[] it : LOGINS) {
            android.widget.Button bt = new android.widget.Button(this);
            bt.setText("登录 " + it[0] + "（自动存 Cookie）");
            bt.setTextSize(13);
            bt.setTextColor(getColor(R.color.on_accent));
            bt.setBackgroundResource(R.drawable.bg_cta);
            android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(-1, (int) (44 * d));
            lp.topMargin = (int) (6 * d);
            bt.setLayoutParams(lp);
            bt.setOnClickListener(new android.view.View.OnClickListener() {
                @Override public void onClick(android.view.View v) { openLogin(it); }
            });
            box.addView(bt);
        }
    }

    private void openLogin(String[] it) {
        android.content.Intent i2 = new android.content.Intent(this, LoginActivity.class);
        i2.putExtra(LoginActivity.EXTRA_KEY, it[1]);
        i2.putExtra(LoginActivity.EXTRA_URL, it[2]);
        i2.putExtra(LoginActivity.EXTRA_DOMAIN, it[3]);
        i2.putExtra(LoginActivity.EXTRA_MARKER, it[4]);
        i2.putExtra("ua", it.length > 5 ? it[5] : "");
        startActivity(i2);
    }

    /** 外观：跟随系统 / 白天 / 黑夜。 */
    private void bindTheme() {
        TextView[] ts = {
                findViewById(R.id.themeSystem),
                findViewById(R.id.themeLight),
                findViewById(R.id.themeDark)
        };
        TextView summary = findViewById(R.id.themeSummary);
        int cur = Prefs.theme();
        String[] names = {"跟随系统日夜模式", "白天模式", "黑夜模式"};
        summary.setText("当前：" + names[cur]);
        for (int i = 0; i < ts.length; i++) {
            final int m = i;
            boolean sel = m == cur;
            ts[i].setBackgroundResource(sel ? R.drawable.bg_chip_sel : R.drawable.bg_chip);
            ts[i].setTextColor(getColor(sel ? R.color.on_accent : R.color.fg_dim));
            ts[i].setOnClickListener(v -> {
                if (Prefs.theme() == m) return;
                Prefs.setTheme(m);
                recreate();
            });
        }
    }
}
