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
            try {
                if (repo == null || repo.trim().isEmpty()) throw new Exception("没有配置仓库");
                String api = "https://api.github.com/repos/" + repo.trim()
                        + "/releases?per_page=" + Math.max(1, Math.min(30, max));
                JSONArray arr = new JSONArray(get(api));
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    Info it = new Info();
                    it.version = strip(o.optString("tag_name"));
                    it.notes = o.optString("body", "");
                    String pub = o.optString("published_at", "");
                    it.date = pub.length() >= 10 ? pub.substring(0, 10) : "";
                    it.pageUrl = o.optString("html_url", "");
                    JSONArray assets = o.optJSONArray("assets");
                    if (assets != null) {
                        for (int j = 0; j < assets.length(); j++) {
                            JSONObject a = assets.getJSONObject(j);
                            if (a.optString("name").toLowerCase().endsWith(".apk")) {
                                it.size = a.optLong("size");
                                it.name = a.optString("name");
                                it.webUrl = a.optString("browser_download_url");
                                it.url = "https://api.github.com/repos/" + repo.trim()
                                        + "/releases/assets/" + a.optLong("id");
                                break;
                            }
                        }
                    }
                    out.add(it);
                }
            } catch (Throwable e) {
                err = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            final java.util.List<Info> res = out;
            final String e2 = err;
            if (ctx instanceof android.app.Activity) {
                ((android.app.Activity) ctx).runOnUiThread(() -> cb.done(res, e2));
            } else {
                cb.done(res, e2);
            }
        }).start();
    }

    /** 后台线程检查；回调在主线程。 */
    public static void check(Context ctx, String repo, Cb cb) {
        new Thread(() -> {
            Info info = null;
            String err = null;
            try {
                if (repo == null || repo.trim().isEmpty()) throw new Exception("没有配置仓库");
                String api = "https://api.github.com/repos/" + repo.trim() + "/releases/latest";
                JSONObject o = new JSONObject(get(api));
                info = new Info();
                info.version = strip(o.optString("tag_name"));
                info.notes = o.optString("body", "");
                String pub = o.optString("published_at", "");
                info.date = pub.length() >= 10 ? pub.substring(0, 10) : "";
                info.pageUrl = o.optString("html_url", "");
                JSONArray assets = o.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.getJSONObject(i);
                        String n = a.optString("name");
                        if (n.toLowerCase().endsWith(".apk")) {
                            info.webUrl = a.optString("browser_download_url");
                            long id = a.optLong("id");
                            info.url = id > 0
                                    ? "https://api.github.com/repos/" + repo.trim()
                                        + "/releases/assets/" + id
                                    : info.webUrl;
                            info.name = n;
                            info.size = a.optLong("size");
                            break;
                        }
                    }
                }
                if (info.url.isEmpty()) throw new Exception("这个 release 里没有 APK 资源");
            } catch (Throwable t) {
                err = t.getMessage() == null ? t.toString() : t.getMessage();
            }
            final Info fInfo = info;
            final String fErr = err;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> cb.done(fInfo, fErr));
        }).start();
    }

    /** 本机版本号（versionName）。 */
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
