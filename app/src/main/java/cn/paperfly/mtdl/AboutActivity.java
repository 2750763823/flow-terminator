package cn.paperfly.mtdl;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.Signature;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** 关于：版本、构建信息、签名指纹、引擎参数与更新日志。 */
public class AboutActivity extends BaseActivity {

    /** 拿不到远端时的兜底文案。 */
    private static final String DEFAULT_LOG = "各个网盘解析优化";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_about);
        Prefs.init(this);
        TaskStore.init(this);
        findViewById(R.id.back).setOnClickListener(v -> finish());

        String verName = "?", verCode = "?", pkg = getPackageName(), sign = "?";
        String minSdk = "?", targetSdk = "?", apkSize = "?", updated = "?", installed = "?";
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(pkg, 0);
            verName = pi.versionName == null ? "?" : pi.versionName;
            verCode = String.valueOf(pi.getLongVersionCode());
            minSdk = String.valueOf(pi.applicationInfo.minSdkVersion);
            targetSdk = String.valueOf(pi.applicationInfo.targetSdkVersion);
            installed = android.text.format.DateFormat.format("yyyy-MM-dd",
                    pi.firstInstallTime).toString();
            updated = android.text.format.DateFormat.format("yyyy-MM-dd",
                    pi.lastUpdateTime).toString();
            File apk = new File(getPackageCodePath());
            if (apk.exists()) apkSize = Util.human(apk.length());
            Signature[] sigs = pi.signatures;
            if (sigs != null && sigs.length > 0) sign = sha256(sigs[0].toByteArray());
        } catch (Throwable ignored) {
        }

        ((TextView) findViewById(R.id.versionName)).setText("v" + verName);

        LinearLayout box = findViewById(R.id.infoBox);
        addCheckUpdate(box);
        addRow(box, "应用名称", getString(R.string.app_name));
        addRow(box, "作者", "禁止焦虑");
        addRow(box, "联系邮箱", "2750763823@qq.com");
        addRow(box, "版本号", verName);
        addRow(box, "版本代码", verCode);
        addRow(box, "包名", pkg);
        addRow(box, "签名指纹", sign);
        addRow(box, "最低版本", sdkName(minSdk));
        addRow(box, "目标版本", sdkName(targetSdk));
        addRow(box, "安装时间", installed);
        addRow(box, "更新时间", updated);
        addRow(box, "安装包大小", apkSize);
        addRow(box, "下载引擎", "分段 Range 下载 · 断点续传 · 重试 6 次");
        addRow(box, "线程上限", Task.MAX_THREADS + " 线程 / 任务");
        addRow(box, "默认设置", Prefs.defaultThreads() + " 线程 · 同时 "
                + Prefs.maxTasks() + " 个任务");
        addRow(box, "保存目录", TaskStore.downloadDir(this).getAbsolutePath());

        bindChangelog();
    }

    /** 更新日志：先显示缓存，随后异步拉取最近 5 个 Release 拼成多版本日志。 */
    private void bindChangelog() {
        final TextView log = findViewById(R.id.changelog);
        String cached = Prefs.notes();
        log.setText(cached.isEmpty() ? DEFAULT_LOG : cached);
        if (Prefs.updateRepo().isEmpty()) return;
        Updater.history(this, Prefs.updateRepo(), 5, (list, err) -> {
            if (list == null || list.isEmpty()) return;
            StringBuilder sb = new StringBuilder();
            for (Updater.Info it : list) {
                if (sb.length() > 0) sb.append("\n\n");
                sb.append("v").append(it.version);
                if (!it.date.isEmpty()) sb.append("   ").append(it.date);
                String notes = it.notes == null ? "" : it.notes.trim();
                if (notes.isEmpty()) notes = "（该版本没有写更新说明）";
                if (notes.length() > 600) notes = notes.substring(0, 600) + "…";
                sb.append("\n").append(notes);
            }
            String text = sb.toString();
            log.setText(text);
            Prefs.setNotes(text);
            Prefs.setNotesVer(list.get(0).version);
        });
    }

    /** 「检查更新 ›」行：GitHub Releases。 */
    private void addCheckUpdate(LinearLayout box) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, 10, 0, 10);
        row.setClickable(true);
        row.setBackgroundColor(0x00000000);

        TextView kt = new TextView(this);
        kt.setText("检查更新");
        kt.setTextSize(13);
        kt.setTextColor(getColor(R.color.fg));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        kt.setLayoutParams(lp);
        row.addView(kt);

        TextView vt = new TextView(this);
        vt.setText("›");
        vt.setTextSize(16);
        vt.setTextColor(getColor(R.color.fg_dim));
        row.addView(vt);

        row.setOnClickListener(v -> checkUpdate());
        box.addView(row);

        View line = new View(this);
        line.setBackgroundColor(getColor(R.color.stroke));
        box.addView(line, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1));
    }

    private void checkUpdate() {
        String repo = Prefs.updateRepo();
        if (repo.isEmpty()) {
            final EditText et = new EditText(this);
            et.setHint("owner/repo，例如 businiaoyo/paperfly-stage");
            et.setTextSize(13);
            int pad = (int) (16 * getResources().getDisplayMetrics().density);
            et.setPadding(pad, pad / 2, pad, pad / 2);
            new AlertDialog.Builder(this)
                    .setTitle("更新源（GitHub 仓库）")
                    .setView(et)
                    .setNegativeButton("取消", null)
                    .setPositiveButton("保存", (d, w) -> {
                        String v = et.getText().toString().trim();
                        if (v.startsWith("https://github.com/")) v = v.substring(19);
                        if (v.endsWith("/")) v = v.substring(0, v.length() - 1);
                        if (v.split("/").length != 2) {
                            Toast.makeText(this, "格式应为 owner/repo", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        Prefs.setUpdateRepo(v);
                        Toast.makeText(this, "已保存，再点一次检查更新", Toast.LENGTH_SHORT).show();
                    }).show();
            return;
        }
        Toast.makeText(this, "正在检查…", Toast.LENGTH_SHORT).show();
        Updater.check(this, repo, (info, err) -> {
            if (err != null) {
                Toast.makeText(this, "检查失败：" + err, Toast.LENGTH_LONG).show();
                return;
            }
            String local = Updater.localVersion(this);
            if (!Updater.newer(info.version, local)) {
                new AlertDialog.Builder(this)
                        .setTitle("已是最新版本")
                        .setMessage("本机 v" + local + "，远端 v" + info.version)
                        .setPositiveButton("好", null)
                        .show();
                return;
            }
            String size = info.size > 0 ? Util.human(info.size) : "未知大小";
            String notes = info.notes == null ? "" : info.notes.trim();
            if (notes.length() > 600) notes = notes.substring(0, 600) + "…";
            new AlertDialog.Builder(this)
                    .setTitle("发现新版本 v" + info.version)
                    .setMessage("大小：" + size + "\n\n" + (notes.isEmpty() ? "（无更新说明）" : notes))
                    .setNegativeButton("取消", null)
                    .setNeutralButton("浏览器打开", (d, w) -> openPage(info.pageUrl))
                    .setPositiveButton("下载并安装", (d, w) -> {
                        Toast.makeText(this, "开始下载：" + info.name, Toast.LENGTH_SHORT).show();
                        Intent i = new Intent(this, MainActivity.class);
                        i.putExtra("url", info.url);
                        startActivity(i);
                    }).show();
        });
    }

    private void openPage(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
        } catch (Throwable ignored) {
        }
    }

    private void addRow(LinearLayout box, String k, String v) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        row.setPadding(0, 7, 0, 7);

        TextView kt = new TextView(this);
        kt.setText(k);
        kt.setTextSize(12);
        kt.setTextColor(getColor(R.color.fg_dim));
        kt.setWidth((int) (72 * getResources().getDisplayMetrics().density));
        row.addView(kt);

        TextView vt = new TextView(this);
        vt.setText(v);
        vt.setTextSize(12);
        vt.setTextColor(getColor(R.color.fg));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        vt.setLayoutParams(lp);
        row.addView(vt);

        box.addView(row);
    }

    static String sha256(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(data);
            StringBuilder sb = new StringBuilder();
            for (byte x : d) sb.append(String.format("%02x", x));
            String s = sb.toString();
            return s.substring(0, 8) + " " + s.substring(8, 16) + " … " + s.substring(56);
        } catch (NoSuchAlgorithmException e) {
            return "?";
        }
    }

    /** API 级别 → Android 版本名（通用信息，不依赖构建常量）。 */
    private static String sdkName(String api) {
        int n;
        try {
            n = Integer.parseInt(api);
        } catch (Throwable e) {
            return "API " + api;
        }
        String name;
        switch (n) {
            case 26: name = "8.0"; break;
            case 27: name = "8.1"; break;
            case 28: name = "9"; break;
            case 29: name = "10"; break;
            case 30: name = "11"; break;
            case 31: name = "12"; break;
            case 32: name = "12L"; break;
            case 33: name = "13"; break;
            case 34: name = "14"; break;
            case 35: name = "15"; break;
            case 36: name = "16"; break;
            default: return "API " + api;
        }
        return "Android " + name + "（API " + api + "）";
    }
}
