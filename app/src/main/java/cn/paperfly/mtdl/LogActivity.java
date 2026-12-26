package cn.paperfly.mtdl;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.*;
import java.io.File;

/** 诊断日志页：查看 / 复制 / 分享 / 清空。 */
public class LogActivity extends BaseActivity {
    private TextView tv;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LogStore.init(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColor(R.color.bg));
        root.setPadding(28, 28, 28, 28);

        TextView title = new TextView(this);
        title.setText("诊断日志");
        title.setTextColor(getColor(R.color.fg));
        title.setTextSize(20);
        title.setPadding(0, 0, 0, 12);
        root.addView(title);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(bar);
        bar.addView(btn("复制", v -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("log", LogStore.text()));
            Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show();
        }));
        bar.addView(btn("分享", v -> {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_TEXT, LogStore.text());
            startActivity(Intent.createChooser(i, "分享日志"));
        }));
        bar.addView(btn("清空", v -> { LogStore.clear(); refresh(); }));
        bar.addView(btn("刷新", v -> refresh()));

        ScrollView sv = new ScrollView(this);
        tv = new TextView(this);
        tv.setTextColor(getColor(R.color.fg_dim));
        tv.setTextSize(11);
        tv.setPadding(0, 12, 0, 12);
        sv.addView(tv);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        refresh();
    }

    private Button btn(String s, android.view.View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.rightMargin = 8;
        b.setLayoutParams(lp);
        return b;
    }

    private void refresh() { tv.setText(LogStore.text()); }
}
