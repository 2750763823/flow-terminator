package cn.paperfly.mtdl;

import android.content.Context;
import android.content.pm.PackageInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 检查更新（GitHub Releases）。
 *
 * 取 https://api.github.com/repos/{owner/repo}/releases/latest，
 * 读 tag_name（v1.2.3 / 1.2.3 都认）与 assets 里第一个 .apk。
 * 版本比较用语义化数字逐段比，比版本号而不是 versionCode（GitHub 上没有后者）。
 */
public class Updater {

    /** GitHub API 多源（国内直连常失败，按顺序兜底）。 */
    private static final String[] API_LIST = {
            "https://api.github.com/repos/%s/releases?per_page=%d",
            "https://gh-proxy.com/https://api.github.com/repos/%s/releases?per_page=%d",
            "https://ghfast.top/https://api.github.com/repos/%s/releases?per_page=%d"
    };

    /** 静态清单兜底：仓库根目录放 update.json（jsDelivr 加速）。 */
    private static final String[] MANIFEST = {
            "https://cdn.jsdelivr.net/gh/%s@main/update.json",
            "https://fastly.jsdelivr.net/gh/%s@main/update.json"
    };

    /** 下载地址镜像前缀。 */
    private static final String[] MIRROR_PREFIX = {
            "",
            "https://gh-proxy.com/",
            "https://ghfast.top/"
    };

    /** 检查结果。 */
    public static class Info {
        public String version = "";   // 远端版本号（去掉 v）
        public String notes = "";   // release 正文
        public String date = "";    // published_at 的日期部分
        public String url = "";       // apk 下载地址
        public String name = "";      // apk 文件名
        public long size;             // 字节，未知为 0
        public String pageUrl = "";   // release 页，供手动下载
        public String webUrl = "";    // github.com 直链（浏览器用）
        public java.util.List<String> urls = new java.util.ArrayList<>(); // 全部候选下载地址
    }

    public interface Cb {
        void done(Info info, String err);
    }


    /** 多版本历史（更新日志用）。 */
    public interface HistCb {
        void done(java.util.List<Info> list, String err);
    }

    /** 后台拉最近 max 个 release，按时间倒序；回调在主线程。 */
    public static void history(Context ctx, String repo, int max, HistCb cb) {
        new Thread(() -> {
            java.util.List<Info> out = new java.util.ArrayList<>();
            String err = null;
            String r = repo == null ? "" : repo.trim();
            if (r.isEmpty()) {
                finish(ctx, cb, out, "没有配置仓库");
                return;
            }
            for (String tmpl : API_LIST) {
                try {
                    String api = String.format(tmpl, r, Math.max(1, Math.min(30, max)));
                    JSONArray arr = new JSONArray(get(api));
                    for (int i = 0; i < arr.length(); i++) {
                        Info it = parse(arr.getJSONObject(i), r);
                        if (it != null) out.add(it);
                    }
                    if (!out.isEmpty()) break;
                } catch (Throwable e) {
                    err = e.getMessage() == null ? e.toString() : e.getMessage();
                }
            }
            if (out.isEmpty()) {
                Info one = null;
                for (String tmpl : MANIFEST) {
                    try {
                        JSONObject o = new JSONObject(get(String.format(tmpl, r)));
                        one = parseManifest(o, r);
                        if (one != null && !one.version.isEmpty()) break;
                    } catch (Throwable e) {
                        err = e.getMessage() == null ? e.toString() : e.getMessage();
                    }
                }
                if (one != null && !one.version.isEmpty()) out.add(one);
            }
            finish(ctx, cb, out, out.isEmpty() ? (err == null ? "拿不到版本信息" : err) : null);
        }).start();
    }

    private static void finish(Context ctx, HistCb cb, java.util.List<Info> list, String err) {
        if (ctx instanceof android.app.Activity) {
            ((android.app.Activity) ctx).runOnUiThread(() -> cb.done(list, err));
        } else {
            cb.done(list, err);
        }
    }

    /** 解析一条 release。 */
    private static Info parse(JSONObject o, String repo) {
        try {
            Info it = new Info();
            it.version = strip(o.optString("tag_name"));
            if (it.version.isEmpty()) return null;
            it.notes = o.optString("body", "");
            String pub = o.optString("published_at", "");
            it.date = pub.length() >= 10 ? pub.substring(0, 10) : "";
            it.pageUrl = o.optString("html_url", "");
            long assetId = 0;
            JSONArray assets = o.optJSONArray("assets");
            if (assets != null) {
                for (int j = 0; j < assets.length(); j++) {
                    JSONObject a = assets.getJSONObject(j);
                    if (a.optString("name").toLowerCase().endsWith(".apk")) {
                        assetId = a.optLong("id");
                        it.size = a.optLong("size");
                        it.name = a.optString("name");
                        it.webUrl = a.optString("browser_download_url");
                        it.url = "https://api.github.com/repos/" + repo + "/releases/assets/" + assetId;
                        break;
                    }
                }
            }
            if (it.url.isEmpty()) it.url = it.webUrl;
            if (!it.url.isEmpty()) it.urls.add(it.url);
            if (!it.webUrl.isEmpty() && !it.webUrl.equals(it.url)) it.urls.add(it.webUrl);
            return it;
        } catch (Throwable e) {
            return null;
        }
    }

    /** 解析 update.json 清单。 */
    private static Info parseManifest(JSONObject o, String repo) {
        try {
            Info it = new Info();
            it.version = strip(o.optString("version"));
            it.notes = o.optString("notes", "");
            it.date = o.optString("date", "");
            it.pageUrl = o.optString("page", "");
            JSONObject apk = o.optJSONObject("apk");
            if (apk != null) {
                it.name = apk.optString("name", "");
                it.size = apk.optLong("size");
                it.url = apk.optString("url", "");
                it.webUrl = it.url;
                JSONArray arr = apk.optJSONArray("urls");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        String u = arr.optString(i, "");
                        if (!u.isEmpty()) it.urls.add(u);
                    }
                }
                if (it.urls.isEmpty() && !it.url.isEmpty()) it.urls.add(it.url);
            }
            return it;
        } catch (Throwable e) {
            return null;
        }
    }

    /** 依次探活候选下载地址（含镜像前缀），返回第一个可用的。 */
    private static String pickUrl(Info info) {
        java.util.List<String> cands = new java.util.ArrayList<>();
        for (String u : info.urls) {
            for (String p : MIRROR_PREFIX) cands.add(p + u);
        }
        if (!info.url.isEmpty() && !info.urls.contains(info.url)) {
            for (String p : MIRROR_PREFIX) cands.add(p + info.url);
        }
        if (!info.webUrl.isEmpty() && !info.webUrl.equals(info.url)) cands.add(info.webUrl);
        for (String u : cands) {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
                c.setConnectTimeout(6000);
                c.setReadTimeout(6000);
                c.setInstanceFollowRedirects(true);
                c.setRequestProperty("Range", "bytes=0-0");
                c.setRequestProperty("Accept", "application/octet-stream");
                c.setRequestProperty("User-Agent", "DLTerminator-Updater");
                int code = c.getResponseCode();
                c.disconnect();
                if (code == 200 || code == 206) return u;
            } catch (Throwable ignored) {
            }
        }
        return info.url;
    }

    /** 后台线程检查；回调在主线程。 */
    public static void check(Context ctx, String repo, Cb cb) {
        history(ctx, repo, 3, (list, err) -> {
            Info info = null;
            if (list != null && !list.isEmpty()) {
                info = list.get(0);
                final Info f = info;
                new Thread(() -> {
                    String u = pickUrl(f);
                    f.url = u;
                    if (ctx instanceof android.app.Activity) {
                        ((android.app.Activity) ctx).runOnUiThread(() -> cb.done(f, null));
                    } else {
                        cb.done(f, null);
                    }
                }).start();
            } else {
                cb.done(null, err);
            }
        });
    }

    public static String localVersion(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionName == null ? "0" : pi.versionName;
        } catch (Throwable e) {
            return "0";
        }
    }

    /** 远端是否比本机新。 */
    public static boolean newer(String remote, String local) {
        int[] r = nums(remote), l = nums(local);
        int n = Math.max(r.length, l.length);
        for (int i = 0; i < n; i++) {
            int a = i < r.length ? r[i] : 0;
            int b = i < l.length ? l[i] : 0;
            if (a != b) return a > b;
        }
        return false;
    }

    private static int[] nums(String v) {
        String s = strip(v);
        String[] parts = s.split("[.\\-+ ]");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                out[i] = Integer.parseInt(parts[i].replaceAll("[^0-9]", "0"));
            } catch (Throwable e) {
                out[i] = 0;
            }
        }
        return out;
    }

    private static String strip(String v) {
        String s = v == null ? "" : v.trim();
        while (s.startsWith("v") || s.startsWith("V")) s = s.substring(1);
        return s;
    }

    private static String get(String url) throws Throwable {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", "DLTerminator-Updater");
        c.setRequestProperty("Accept", "application/vnd.github+json");
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in == null) throw new Exception("HTTP " + code);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        String body = bo.toString("UTF-8");
        if (code >= 400) {
            String msg = "HTTP " + code;
            try {
                msg = new JSONObject(body).optString("message", msg);
            } catch (Throwable ignored) {
            }
            throw new Exception(msg);
        }
        return body;
    }
}
