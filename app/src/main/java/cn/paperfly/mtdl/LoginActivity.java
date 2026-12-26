package cn.paperfly.mtdl;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** 通用网盘登录页：网页登录成功后自动抓 Cookie 存进对应字段。 */
public class LoginActivity extends BaseActivity {

    public static final String EXTRA_KEY = "key";       // pan123 / quark / baidu / ali
    public static final String EXTRA_URL = "url";
    public static final String EXTRA_DOMAIN = "domain";
    public static final String EXTRA_MARKER = "marker"; // cookie 里必须出现的片段，空=任意

    private WebView wv;
    private String key, domain, marker, ua;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent it = getIntent();
        key = it.getStringExtra(EXTRA_KEY);
        domain = it.getStringExtra(EXTRA_DOMAIN);
        marker = it.getStringExtra(EXTRA_MARKER);
        ua = it.getStringExtra("ua");
        String url = it.getStringExtra(EXTRA_URL);
        if (domain == null) domain = "https://www.123pan.com";
        if (url == null) url = domain;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColor(R.color.bg));

        TextView tip = new TextView(this);
        tip.setText("登录后会自动保存 Cookie 并返回；若已登录，页面加载完即保存");
        tip.setTextColor(getColor(R.color.fg_dim));
        tip.setTextSize(13);
        tip.setPadding(30, 36, 30, 20);
        root.addView(tip, new LinearLayout.LayoutParams(-1, -2));

        wv = new WebView(this);
        WebSettings s = wv.getSettings();
        if ("desktop".equals(ua)) {
            s.setUserAgentString("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36");
        } else {
            s.setUserAgentString("Mozilla/5.0 (Linux; Android 14; SM-S9280) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36");
        }
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(wv, true);
        wv.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView v, String u) {
                grab();
            }
        });
        root.addView(wv, new LinearLayout.LayoutParams(-1, -1));
        setContentView(root);
        wv.loadUrl(url);
    }

    private void grab() {
        String c = CookieManager.getInstance().getCookie(domain);
        if ("lanzou".equals(key) && (c == null || !c.contains("phpdisk_info"))) {
            String alt = CookieManager.getInstance().getCookie("https://pc.woozooo.com");
            if (alt != null && alt.contains("phpdisk_info")) c = alt;
        }
        if (c == null || c.trim().isEmpty()) return;
        if (marker != null && !marker.isEmpty()) {
            boolean any = false;
            for (String m : marker.split("\\|")) if (!m.isEmpty() && c.contains(m)) { any = true; break; }
            if (!any) return;
        }
        save(c);
        Toast.makeText(this, "已保存登录态", Toast.LENGTH_SHORT).show();
        finish();
    }

    private void save(String c) {
        if ("pan123".equals(key)) Prefs.setPan123Cookie(c);
        else if ("quark".equals(key)) Prefs.setToken("quark", c);
        else if ("baidu".equals(key)) Prefs.setToken("baidu", c);
        else if ("ali".equals(key)) Prefs.setToken("ali", c);
        else if ("lanzou".equals(key)) Prefs.setToken("lanzou", c);
        else Prefs.setCookie(c);
    }

    @Override
    public void onBackPressed() {
        if (wv != null && wv.canGoBack()) wv.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (wv != null) wv.destroy();
        super.onDestroy();
    }
}
