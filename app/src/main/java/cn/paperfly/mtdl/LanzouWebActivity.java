package cn.paperfly.mtdl;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import org.json.JSONObject;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

/** 用 WebView 让页面自己跑完 JS 挑战，再取 ajaxdata 换直链。 */
public class LanzouWebActivity extends BaseActivity {

    private WebView wv;
    private String shareUrl;
    private String pwd = "";
    private boolean pwdUsed = false;
    private boolean pwdSubmitOk = false;
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean done;

    /** 先尝试填提取码并提交（页面有密码框时）。 */
    private static String pwdJs(String pwd) {
        return "(function(){var p=" + JSONObject.quote(pwd == null ? "" : pwd) + ";" +
            "var f=document.querySelector('input[name=p]')||document.querySelector('#pwd')||document.querySelector('input[type=password]');" +
            "if(!p||!f) return 'none';" +
            "f.value=p; f.dispatchEvent(new Event('input',{bubbles:true}));" +
            "var fm=f.form||document.querySelector('form');" +
            "if(fm){fm.submit(); return 'submit';}" +
            "var b=document.querySelector('button,input[type=submit],.passwd');" +
            "if(b){b.click(); return 'click';} return 'filled';})()";
    }

    private static final String JS =
        "(function(){" +
        " function all(){" +
        "  var s='',a=document.querySelectorAll('script');" +
        "  for(var i=0;i<a.length;i++){s+=(a[i].textContent||'');}" +
        "  return s;" +
        " }" +
        " var d=(typeof ajaxdata!=='undefined'&&ajaxdata)?ajaxdata:'';" +
        " var sg=(typeof vidksek!=='undefined'&&vidksek)?vidksek:((typeof sign!=='undefined'&&sign)?sign:'');" +
        " var wk=(typeof websignkey!=='undefined'&&websignkey)?websignkey:'4poR';" +
        " if(!d||!sg){var t=all();" +
        "  var m=t.match(/data\\\\s*:\\\\s*['\\\"]([^'\\\"]{3,})['\\\"]/); if(!d&&m)d=m[1];" +
        "  m=t.match(/sign\\\\s*[:=]\\\\s*['\\\"]([^'\\\"]{3,})['\\\"]/); if(!sg&&m)sg=m[1];" +
        "  m=t.match(/websignkey\\\\s*[:=]\\\\s*['\\\"]([^'\\\"]{2,})['\\\"]/); if(m)wk=m[1];" +
        " }" +
        " if(!sg){var fl=(document.querySelector('input[name=p]')||document.querySelector('input[type=password]'))?1:0;"+
        "  return JSON.stringify({err:'nosign',diag:'url='+location.href+' pwdField='+fl+' len='+document.documentElement.innerHTML.length+' body='+(document.body?document.body.innerText.slice(0,60):'')});}" +
        " try{" +
        "  var b=new URLSearchParams(); b.set('action','downprocess'); b.set('sign',sg);" +
        "  b.set('websignkey',wk||'4poR'); b.set('ves','1');" +
        "  if(d){b.set('ajaxdata',d); b.set('websign','');}" +
        "  var api=(typeof vidksek!=='undefined')?'https://apifile2.woozooo.com/ajaxfile.php?file='+(document.documentElement.innerHTML.match(/ajaxfile\\.php\\?file=(\\d+)/)||[])[1]:'/ajaxm.php';" +
        "  var b2=new URLSearchParams(); if(typeof vidksek!=='undefined'){b2.set('action','downprocess');b2.set('sign',sg);b2.set('p',(document.querySelector('input[name=pwd]')||{}).value||'');b2.set('kd','1');}" +
        "  var x=new XMLHttpRequest(); x.open('POST',api,false);" +
        "  x.setRequestHeader('content-type','application/x-www-form-urlencoded');" +
        "  x.send((typeof vidksek!=='undefined')?b2.toString():b.toString());" +
        "  var j=JSON.parse(x.responseText);" +
        "  if(j.z!==1) return JSON.stringify({err:'fail',info:(j.inf||'')});" +
        "  return JSON.stringify({url:j.dom+'/file/'+j.url});" +
        " }catch(e){ return JSON.stringify({err:String(e)}); }" +
        "})()";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        shareUrl = getIntent().getStringExtra("url");
        pwd = getIntent().getStringExtra("pwd");
        if (pwd == null) pwd = "";

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(getColor(R.color.bg));
        TextView tip = new TextView(this);
        tip.setText("正在让页面完成校验…");
        tip.setTextColor(getColor(R.color.fg_dim));
        tip.setTextSize(14);
        tip.setGravity(Gravity.CENTER);
        root.addView(tip, new FrameLayout.LayoutParams(-1, -1));

        wv = new WebView(this);
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setUserAgentString(s.getUserAgentString());
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true);
        wv.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView v, String u) {
                if (!pwdUsed && pwd != null && !pwd.isEmpty()) {
                    pwdUsed = true;
                    v.evaluateJavascript(pwdJs(pwd), null);
                    poll(v, 0);
                } else {
                    poll(v, 0);
                }
            }
            private void onJs(String r) { handle(r); }
        });
        root.addView(wv, new FrameLayout.LayoutParams(1, 1));
        setContentView(root);
        wv.loadUrl(shareUrl);

        h.postDelayed(() -> {
            if (!done) finishWith(null, "解析超时：页面没给出下载参数（可能仍需要提取码）");
        }, 14000);
    }

    private int pollLeft = 6;

    private void poll(WebView v, int n) {
        if (done) return;
        if (!pwdSubmitOk && pwd != null && !pwd.isEmpty()) {
            v.evaluateJavascript(pwdJs(pwd), r -> { if (r != null && r.contains("submit")) pwdSubmitOk = true; });
        }
        v.evaluateJavascript(JS, this2 -> {
            String r = this2;
            if (r != null && r.contains("nosign") && pollLeft-- > 0) {
                h.postDelayed(() -> poll(v, n + 1), 700);
            } else {
                onJs(r);
            }
        });
    }

    private void onJs(String r) { handle(r); }

    private void handle(String jsResult) {
        if (done || jsResult == null) return;
        String s = jsResult;
        if (s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length() - 1).replace("\\\"", "\"");
        s = s.replace("\\\\/", "/");
        if (s.contains("\"url\"")) {
            int i = s.indexOf("\"url\":\"") + 7;
            int j = s.indexOf('"', i);
            if (i > 6 && j > i) { finishWith(s.substring(i, j), null); return; }
        }
        if (s.contains("nosign")) { finishWith(null, "页面没有 sign 参数，可能需要提取码或改版"); return; }
        finishWith(null, "解析失败：" + (s.length() > 120 ? s.substring(0, 120) : s));
    }

    private void finishWith(String url, String err) {
        if (done) return;
        done = true;
        h.removeCallbacksAndMessages(null);
        Intent out = new Intent();
        if (url != null) out.putExtra("url", url);
        if (err != null) out.putExtra("err", err);
        setResult(url != null ? RESULT_OK : RESULT_CANCELED, out);
        finish();
    }

    @Override
    protected void onDestroy() {
        if (wv != null) wv.destroy();
        super.onDestroy();
    }
}
