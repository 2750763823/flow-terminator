package cn.paperfly.mtdl;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 网盘分享链接 → 直链解析。
 *
 * 支持：
 *   直链（含 302 跳转）            直接交给引擎
 *   123 云盘（www.123pan.com/s/…） 分享 API 匿名解析（含提取码、流量包不足识别）
 *   蓝奏云 / 蓝奏优享（lanzou*）    分享页 → ajaxm 接口
 *   自定义解析服务（设置里填地址）   POST {"url":…,"pwd":…} 期望 {"url":…,"name":…,"referer":…,"cookie":…}
 *
 * 需要登录态才能拿直链的（百度/夸克/天翼/115/阿里）走自定义解析服务，避免内置 cookie 泄露风险。
 */
public class Resolver {

    /** 解析失败原因分类，UI 按类型给不同提示。 */
    public static class Err extends Exception {
        public static final int NEED_PWD = 1;
        public static final int NEED_SERVICE = 2;
        public static final int QUOTA = 3;
        public static final int FAIL = 4;
        public static final int NEED_LOGIN = 5;
        public final int kind;

        public Err(int kind, String msg) {
            super(msg);
            this.kind = kind;
        }
    }

    /** 解析结果。 */
    public static class Out {
        public String url;        // 直链
        public String name;       // 建议文件名
        public String referer;    // 下载时要带的 Referer（可为空）
        public String cookie;     // 下载时要带的 Cookie（可为空）
        public String kind;       // 展示用名称
        public String note;       // 补充提示（可为空）
    }

    /** 123 云盘可用域名（主域名会 404，镜像域名正常）。 */
    private static final String[] PAN123_HOSTS = {
            "https://www.123865.com", "https://www.123684.com",
            "https://www.123912.com", "https://www.123pan.com"};

    private static final String UA =
            "Mozilla/5.0 (Linux; Android 14; Tablet) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/124.0 Mobile Safari/537.36";

    // ---------------------------------------------------------------- 入口

    public static Out resolve(Context ctx, String raw, String pwd) throws Err {
        String u = raw == null ? "" : raw.trim();
        if (u.isEmpty()) throw new Err(Err.FAIL, "链接为空");
        String host = hostOf(u);

        if (is123(u, host)) {
            LOGIN123 = Prefs.pan123Cookie();
            return pan123(u, pwd);
        }
        if (isLanzou(host)) return lanzou(u, pwd);
        if (host.contains("alipan.com") || host.contains("aliyundrive.com")) return ali(u, pwd);
        if (host.contains("quark.cn") || host.contains("pan.uc.cn") || host.contains("drive.uc.cn"))
            return quark(u, pwd);
        if (host.contains("pan.baidu.com")) return baidu(u, pwd);
        if (isNeedLogin(host)) {
            String svc = Prefs.resolver();
            if (svc.isEmpty()) {
                throw new Err(Err.NEED_SERVICE, "「" + kindOf(host) + "」：" + hintOf(host));
            }
        }
        String svc = Prefs.resolver();
        if (!svc.isEmpty()) {
            try {
                return custom(svc, u, pwd);
            } catch (Err e) {
                throw e;
            } catch (Throwable t) {
                throw new Err(Err.FAIL, "解析服务调用失败：" + t.getMessage());
            }
        }
        // 未知站点：可能是网页而不是文件，尝试在网页里找下载链接
        try {
            return pageOrDirect(u);
        } catch (Err e) {
            throw e;
        } catch (Throwable t) {
            Out o = new Out();
            o.url = u;
            o.kind = isCloud(host) ? kindOf(host) + "（直连）" : "直链";
            return o;
        }
    }

    // ---------------------------------------------------------------- 普通网页

    private static final Pattern LINK = Pattern.compile(
            "<a\\b([^>]*)>([\\s\\S]*?)</a>", Pattern.CASE_INSENSITIVE);
    private static final Pattern HREF = Pattern.compile(
            "href\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern META = Pattern.compile(
            "content\\s*=\\s*[\"'][^\"']*?url\\s*=\\s*([^\"';]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern JSURL = Pattern.compile(
            "(?:location\\.href|location|url|download_url|file_url)\\s*[:=]\\s*[\"'](https?://[^\"']+)[\"']",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern FILEEXT = Pattern.compile(
            "\\.(apk|zip|rar|7z|tar|gz|xz|bz2|exe|msi|dmg|iso|pdf|epub|mobi|mp4|mkv|avi|mov|flv|webm|"
                    + "mp3|flac|wav|ape|jpg|jpeg|png|bmp|webp|gif|txt|json|xml|csv|bin|docx?|xlsx?|pptx?|"
                    + "torrent|ipa|xapk)$", Pattern.CASE_INSENSITIVE);

    private static boolean isFileUrl(String u) {
        try {
            String p = new URL(u).getPath();
            if (p == null) return false;
            p = URLDecoder.decode(p, "UTF-8");
            return FILEEXT.matcher(p).find();
        } catch (Throwable e) {
            return false;
        }
    }

    /** 网页里没找到文件链接就原样返回交给引擎（引擎会提示“返回的是网页”）。 */
    private static Out pageOrDirect(String u) throws Throwable {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(15000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "*/*");
        int code = c.getResponseCode();
        String ct = c.getContentType();
        String ctL = ct == null ? "" : ct.toLowerCase();
        boolean html = ctL.contains("text/html") || ctL.contains("application/xhtml")
                || ctL.contains("text/plain") && false;
        if (code >= 400 || !html) {
            c.disconnect();
            Out o = new Out();
            o.url = c.getURL() == null ? u : c.getURL().toString();
            o.kind = "直链";
            return o;
        }
        String finalUrl = c.getURL() == null ? u : c.getURL().toString();
        InputStream in = c.getInputStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n, total = 0;
        while ((n = in.read(buf)) > 0) {
            bo.write(buf, 0, n);
            total += n;
            if (total > 600 * 1024) break;
        }
        in.close();
        c.disconnect();
        String page = bo.toString("UTF-8");

        List<String> cands = new ArrayList<>();
        try {
            Matcher m = META.matcher(page);
            while (m.find()) cands.add(m.group(1).trim());
            m = LINK.matcher(page);
            while (m.find()) {
                String attrs = m.group(1);
                Matcher hm = HREF.matcher(attrs);
                if (!hm.find()) continue;
                String href = hm.group(1).trim();
                String text = m.group(2).replaceAll("<[^>]+>", "").trim();
                String plain = attrs + " " + text;
                if (attrs.toLowerCase().contains(" download") || attrs.toLowerCase().startsWith("download")
                        || isFileUrl(href) || FILEEXT.matcher(text).find()
                        || plain.toLowerCase().contains("下载") && isFileUrl(href)) {
                    cands.add(href);
                }
            }
            m = JSURL.matcher(page);
            while (m.find()) cands.add(m.group(1).trim());
        } catch (Throwable ignored) {
        }
        String best = null;
        for (String x : cands) {
            if (x == null || x.isEmpty() || x.startsWith("#") || x.startsWith("javascript:")
                    || x.startsWith("mailto:")) continue;
            String abs;
            try {
                abs = new URL(new URL(finalUrl), x.replace("&amp;", "&")).toString();
            } catch (Throwable e) {
                continue;
            }
            if (!abs.startsWith("http")) continue;
            if (best == null) best = abs;
            if (isFileUrl(abs)) {
                best = abs;
                break;
            }
        }
        if (best == null) {
            Out o = new Out();
            o.url = u;
            o.kind = "直链";
            return o;
        }
        Out o = new Out();
        o.url = best;
        o.referer = finalUrl;
        o.kind = "网页解析";
        return o;
    }

    /** 是否需要走解析（给 UI 提示用）。 */
    public static boolean isCloudUrl(String u) {
        String h = hostOf(u);
        return is123(u, h) || isLanzou(h) || isNeedLogin(h) || isCloud(h);
    }

    public static String kindOfUrl(String u) {
        String h = hostOf(u);
        if (is123(u, h)) return "123 云盘";
        if (isLanzou(h)) return "蓝奏云";
        return kindOf(h);
    }

    // ---------------------------------------------------------------- 识别

    private static String hostOf(String u) {
        try {
            String h = new URL(u).getHost();
            return h == null ? "" : h.toLowerCase();
        } catch (Throwable e) {
            return "";
        }
    }

    private static boolean is123(String u, String host) {
        return host.contains("123pan.com") || host.contains("123pan.cn")
                || host.contains("123684.com") || host.contains("123865.com")
                || host.contains("123912.com") || host.contains("123pan.cc");
    }

    static boolean isLanzou(String host) {
        return host.contains("lanzou") || host.contains("lanzoum") || host.contains("lan.zou")
                || host.contains("lanzn.com") || host.contains("lanzn.cn") || host.contains("lanzoux")
                || host.contains("lanzoui") || host.contains("lanzouw") || host.contains("lanzouy")
                || host.contains("lanzouf") || host.contains("lanzoup") || host.contains("lanzoux");
    }

    /** 必须带登录态/会员才能拿直链的网盘。 */
    private static boolean isNeedLogin(String host) {
        return host.contains("pan.baidu.com") || host.contains("pan.quark.cn")
                || host.contains("pan.xunlei.com") || host.contains("cloud.189.cn")
                || host.contains("115.com") || host.contains("115cdn.com")
                || host.contains("alipan.com") || host.contains("aliyundrive.com")
                || host.contains("pan.uc.cn") || host.contains("drive.uc.cn")
                || host.contains("139.com") || host.contains("weiyun.com")
                || host.contains("pan.wo.cn");
    }

    /** 针对每个网盘给一句最具体的提示，避免只丢一句「需要登录态」。 */
    private static String hintOf(String host) {
        if (host.contains("pan.xunlei.com"))
            return "迅雷云盘分享页要靠登录态换直链：到设置里填解析服务地址，或直接粘贴迅雷给的下载链接";
        if (host.contains("cloud.189.cn"))
            return "天翼云盘需要登录 Cookie：设置 → 网盘解析 → 解析服务，或在服务端适配";
        if (host.contains("115"))
            return "115 网盘分享需要登录态，建议用解析服务（服务端带 Cookie 换取直链）";
        if (host.contains("139.com"))
            return "移动云盘需要登录态，填入解析服务地址即可自动交给服务端处理";
        if (host.contains("weiyun"))
            return "微云需要登录态，填入解析服务地址后由服务端解析";
        if (host.contains("pan.wo.cn"))
            return "联通云盘需要登录态，填入解析服务地址后由服务端解析";
        if (host.contains("baidu"))
            return "百度网盘需要含 BDUSS 的 Cookie：设置 → 网盘解析 → 百度 Cookie";
        if (host.contains("quark") || host.contains("uc.cn"))
            return "夸克/UC 网盘需要 Cookie：设置 → 网盘解析 → 夸克 / UC Cookie";
        if (host.contains("alipan") || host.contains("aliyundrive"))
            return "阿里云盘匿名分享接口已关闭：设置里填阿里云盘 refresh_token，或改用解析服务";
        return "该网盘需要登录态，请到设置里填解析服务地址";
    }

    private static boolean isCloud(String host) {
        return isNeedLogin(host) || host.contains("weiyun.com") || host.contains("caiyun.139.com")
                || host.contains("drive.uc.cn") || host.contains("pan.wo.cn");
    }

    private static String kindOf(String host) {
        if (host.contains("baidu")) return "百度网盘";
        if (host.contains("quark") || host.contains("uc.cn")) return "夸克网盘";
        if (host.contains("xunlei")) return "迅雷云盘";
        if (host.contains("189.cn")) return "天翼云盘";
        if (host.contains("115.com")) return "115 网盘";
        if (host.contains("alipan") || host.contains("aliyundrive")) return "阿里云盘";
        if (host.contains("weiyun")) return "腾讯微云";
        if (host.contains("139.com")) return "移动云盘";
        if (host.contains("wo.cn")) return "联通云盘";
        return "网盘";
    }

    // ---------------------------------------------------------------- 123 云盘

    private static volatile String LOGIN123 = null;

    private static final String B62 = "Tvd3hHA9QEkom14xpfaBJwgFYGPXn2sWCNORDr80KuUSl7bZcetizL5q6yVj";

    private static long base62(String s) {
        long v = 0, mul = 1;
        for (int i = 0; i < s.length(); i++) {
            int d = B62.indexOf(s.charAt(i));
            if (d < 0) return -1;
            v += d * mul;
            mul *= 62;
        }
        return v;
    }

    private static Out pan123(String u, String pwd) throws Err {
        try {
            String key = shareKeyOf(u);
            if (key == null) throw new Err(Err.FAIL, "不是有效的 123 云盘分享链接");
            long uid = uidOf(u, key);
            String referer = "https://www.123pan.com/s/" + key + ".html";

            if (uid <= 0) {
                // 网关兜底查一次
                JSONObject g = new JSONObject(get(PAN123_HOSTS[0] + "/gsb/s/share-key?shareKey="
                        + enc(key), referer, LOGIN123));
                uid = g.optJSONObject("info") == null ? 0
                        : g.getJSONObject("info").optJSONObject("data") == null ? 0
                        : g.getJSONObject("info").getJSONObject("data").optLong("UserID", 0);
            }

            String q = "/api/share/get?limit=100&next=0"
                    + "&orderBy=file_name&orderDirection=asc&shareKey=" + enc(key)
                    + "&ParentFileId=0&Page=1&event=HomeSharePc&operateType=0"
                    + (pwd == null || pwd.isEmpty() ? "" : "&SharePwd=" + enc(pwd));
            JSONObject r = null;
            String host = PAN123_HOSTS[0];
            for (String h : PAN123_HOSTS) {
                try {
                    JSONObject t = new JSONObject(getStrict(h + q, h + "/s/" + key + ".html", LOGIN123));
                    host = h;
                    r = t;
                    if (t.optInt("code", -1) != 404) break;
                } catch (Throwable ignored) {
                    // 该域名不可用，换下一个
                }
            }
            if (r == null) throw new Err(Err.FAIL, "123 云盘接口都不可达（已试 "
                    + PAN123_HOSTS.length + " 个域名）");
            int code = r.optInt("code", -1);
            if (code != 0) {
                String m = r.optString("message", "");
                if (code == 5103 || m.contains("提取码") || m.contains("密码")) {
                    throw new Err(Err.NEED_PWD, m.isEmpty() ? "需要提取码" : m);
                }
                throw new Err(Err.FAIL, "分享列表获取失败（" + code + "）" + m);
            }
            JSONObject data = r.optJSONObject("data");
            JSONArray arr = data == null ? null : data.optJSONArray("InfoList");
            if (arr == null || arr.length() == 0) throw new Err(Err.FAIL, "分享里没有文件");
            JSONObject f = arr.getJSONObject(0);
            for (int i = 0; i < arr.length(); i++) {
                if (arr.getJSONObject(i).optInt("Type", 0) == 0) {
                    f = arr.getJSONObject(i);
                    break;
                }
            }
            long fileId = f.optLong("FileId");
            long size = f.optLong("Size");
            String etag = f.optString("Etag");
            String name = f.optString("FileName", "file");

            JSONObject body = new JSONObject();
            body.put("fileId", fileId);
            body.put("size", size);
            body.put("etag", etag);
            body.put("shareKey", key);
            if (pwd != null && !pwd.isEmpty()) body.put("SharePwd", pwd);
            JSONObject d = new JSONObject(post(host + "/api/v2/share/download/info",
                    body.toString(), host + "/s/" + key + ".html", LOGIN123));
            int dc = d.optInt("code", -1);
            if (dc != 0) {
                String m = d.optString("message", "");
                if (dc == 5112 || m.contains("流量")) {
                    throw new Err(Err.QUOTA, m.isEmpty() ? "分享方提取流量包不足" : m);
                }
                if (dc == 5103) throw new Err(Err.NEED_PWD, "需要提取码");
                if (m.contains("登录") || m.contains("注册") || dc == 401)
                    throw new Err(Err.NEED_LOGIN, m.isEmpty() ? "该分享需要登录 123 云盘账号" : m);
                throw new Err(Err.FAIL, "直链获取失败（" + dc + "）" + m);
            }
            JSONObject dd = d.optJSONObject("data");
            String direct = dd == null ? "" : dd.optString("DownloadUrl", "");
            if (direct.isEmpty()) throw new Err(Err.FAIL, "没有拿到直链");

            Out o = new Out();
            o.url = direct;
            o.name = name;
            o.referer = referer;
            o.kind = "123 云盘";
            return o;
        } catch (Err e) {
            throw e;
        } catch (Throwable t) {
            throw new Err(Err.FAIL, "123 云盘解析失败：" + t.getMessage());
        }
    }

    private static String shareKeyOf(String u) {
        Matcher m = Pattern.compile("/s/([A-Za-z0-9_-]{5,40})").matcher(u);
        if (m.find()) return m.group(1).replace(".html", "");
        m = Pattern.compile("/123pan/([A-Za-z0-9_-]{5,40})").matcher(u);
        if (m.find()) return m.group(1);
        return null;
    }

    private static long uidOf(String u, String key) {
        try {
            String h = hostOf(u);
            int dot = h.indexOf('.');
            if (dot > 0) {
                String sub = h.substring(0, dot);
                if (sub.matches("\\d{5,12}")) return Long.parseLong(sub);
            }
        } catch (Throwable ignored) {
        }
        int dash = key.indexOf('-');
        if (dash > 0) {
            long v = base62(key.substring(0, dash));
            if (v > 0) return v;
        }
        return 0;
    }

    // ---------------------------------------------------------------- 蓝奏云

    private static Out lanzou(String u, String pwd) throws Err {
        try {
            String page = get(u, u, Prefs.token("lanzou"));
            // 有 iframe 时进内层
            Matcher f = Pattern.compile("src=\"([^\"]*?lanzou[^\"]*?)\"").matcher(page);
            if (page.length() < 4000 && f.find()) {
                String inner = f.group(1);
                if (inner.startsWith("/")) inner = "https://" + hostOf(u) + inner;
                page = get(inner, u, Prefs.token("lanzou"));
            }
            // 新版分享页：JS 把下载按钮改成 /tp/<id>?webtp=… 入口，需再进一层
            Matcher lk = Pattern.compile("link\\.href\\s*=\\s*'([^']+)'").matcher(page);
            if (lk.find()) {
                String tp = lk.group(1);
                String tpUrl = tp.startsWith("http") ? tp
                        : "https://" + hostOf(u) + (tp.startsWith("/") ? tp : "/" + tp);
                page = get(tpUrl, u, Prefs.token("lanzou"));
            }
            // 新版提取码页：sign 藏在 vidksek 里，接口是 apifile2.woozooo.com/ajaxfile.php
            Matcher ns = Pattern.compile("vidksek\\s*=\\s*'([^']+)'").matcher(page);
            Matcher nf = Pattern.compile("ajaxfile\\.php\\?file=(\\d+)").matcher(page);
            if (ns.find() && nf.find()) {
                String sign = ns.group(1);
                String fileId = nf.group(1);
                String api = "https://apifile2.woozooo.com/ajaxfile.php?file=" + fileId;
                String body = "action=downprocess&sign=" + enc(sign) + "&kd=1";
                if (pwd != null && !pwd.isEmpty()) body += "&p=" + enc(pwd);
                JSONObject r = new JSONObject(postForm(api, body, u, Prefs.token("lanzou")));
                int code = r.optInt("zt", -1);
                if (code != 1) {
                    String m = r.optString("inf", "");
                    if (pwd == null || pwd.isEmpty() || m.contains("密码") || m.contains("提取码")) {
                        throw new Err(Err.NEED_PWD, m.isEmpty() ? "需要提取码" : m);
                    }
                    throw new Err(Err.FAIL, "蓝奏云解析失败：" + m);
                }
                String dom = r.optString("dom", "");
                String url = r.optString("url", "");
                if (url.isEmpty() || "0".equals(url)) throw new Err(Err.FAIL, "蓝奏云未返回直链");
                String direct = url.startsWith("http") ? url
                        : (dom + "/file/" + (url.startsWith("?") ? url : url.replaceAll("^/+", "")));
                direct = lanzouFinal(direct, u);
                Out o = new Out();
                o.url = direct;
                o.referer = u;
                o.kind = "蓝奏云";
                return o;
            }
            Matcher s = Pattern.compile("sign\\s*=\\s*'([^']+)'").matcher(page);
            Matcher a = Pattern.compile("ajaxdata\\s*=\\s*'([^']+)'").matcher(page);
            Matcher v = Pattern.compile("websignkey\\s*=\\s*'([^']+)'").matcher(page);
            if (!s.find()) throw new Err(Err.NEED_SERVICE,
                    "蓝奏云页面需要人机校验或已改版，建议配置解析服务");
            String sign = s.group(1);
            String ajaxdata = a.find() ? a.group(1) : "";
            String websignkey = v.find() ? v.group(1) : "";

            Matcher fm = Pattern.compile("ajaxm\\.php\\?file=(\\d+)").matcher(page);
            if (!fm.find()) throw new Err(Err.FAIL, "识别不到文件编号");
            String fileId = fm.group(1);

            String body = "action=downprocess&sign=" + enc(sign) + "&ves=1";
            if (!websignkey.isEmpty()) body += "&websignkey=" + enc(websignkey);
            if (!ajaxdata.isEmpty()) body += "&ajaxdata=" + enc(ajaxdata);
            if (pwd != null && !pwd.isEmpty()) body += "&p=" + enc(pwd);
            Matcher hd = Pattern.compile("https?://[^/]+").matcher(u);
            String origin = hd.find() ? hd.group() : "https://www.lanzoui.com";
            JSONObject r = new JSONObject(postForm(origin + "/ajaxm.php?file=" + fileId, body, u, Prefs.token("lanzou")));
            int code = r.optInt("zt", -1);
            if (code != 1) {
                String m = r.optString("inf", "");
                if (m.contains("密码") || m.contains("提取码")) throw new Err(Err.NEED_PWD, m);
                throw new Err(Err.FAIL, "蓝奏云解析失败：" + m);
            }
            String dom = r.optString("dom", "");
            String url = r.optString("url", "");
            if (url.isEmpty()) throw new Err(Err.FAIL, "蓝奏云未返回直链");
            String direct = url.startsWith("http") ? url : (dom + "/file/" + url).replace("//file", "/file");
            direct = lanzouFinal(direct, u);

            Out o = new Out();
            o.url = direct;
            o.referer = u;
            o.kind = "蓝奏云";
            return o;
        } catch (Err e) {
            throw e;
        } catch (Throwable t) {
            throw new Err(Err.FAIL, "蓝奏云解析失败：" + t.getMessage());
        }
    }

    /** 计算阿里云 WAF 的 acw_sc__v2 cookie：arg1 按固定表重排后与固定串异或 */
    private static String acwScV2(String html) {
        Matcher m = Pattern.compile("arg1='([0-9A-Z]+)'").matcher(html);
        if (!m.find()) return null;
        String arg1 = m.group(1);
        int[] box = {6, 28, 34, 31, 33, 18, 30, 23, 9, 8, 19, 38, 17, 24, 0, 5, 32, 21, 10, 22, 25, 14, 15, 3, 16, 27, 13, 35, 2, 29, 11, 26, 4, 36, 1, 39, 37, 7, 20, 12};
        char[] nb = new char[arg1.length()];
        for (int i = 0; i < box.length && i < arg1.length(); i++) {
            if (box[i] < nb.length) nb[box[i]] = arg1.charAt(i);
        }
        String mask = "3000176000856006061501533003690027800375";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i + 1 < nb.length && i + 1 < mask.length(); i += 2) {
            int a = Integer.parseInt(new String(nb, i, 2), 16);
            int b = Integer.parseInt(mask.substring(i, i + 2), 16);
            sb.append(String.format("%02x", a ^ b));
        }
        return sb.toString();
    }

    /** 蓝奏云直链会先返回 WAF 挑战页/人机验证页，这里跟到底拿到真实文件地址 */
    private static String lanzouFinal(String direct, String referer) throws Throwable {
        String cur = direct;
        Map<String, String> jar = new LinkedHashMap<>();
        for (int round = 0; round < 6; round++) {
            HttpURLConnection c = (HttpURLConnection) new URL(cur).openConnection();
            c.setConnectTimeout(12000);
            c.setReadTimeout(15000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8");
            c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
            c.setRequestProperty("Referer", referer);
            if (!jar.isEmpty()) {
                StringBuilder ck = new StringBuilder();
                for (Map.Entry<String, String> e : jar.entrySet()) {
                    if (ck.length() > 0) ck.append("; ");
                    ck.append(e.getKey()).append("=").append(e.getValue());
                }
                c.setRequestProperty("Cookie", ck.toString());
            }
            int code = c.getResponseCode();
            Map<String, List<String>> hf = c.getHeaderFields();
            if (hf != null) {
                for (Map.Entry<String, List<String>> e : hf.entrySet()) {
                    if (e.getKey() != null && e.getKey().equalsIgnoreCase("Set-Cookie") && e.getValue() != null) {
                        for (String sc : e.getValue()) {
                            int semi = sc.indexOf(';');
                            String kv = semi > 0 ? sc.substring(0, semi) : sc;
                            int eq = kv.indexOf('=');
                            if (eq > 0) jar.put(kv.substring(0, eq).trim(), kv.substring(eq + 1).trim());
                        }
                    }
                }
            }
            if (code >= 300 && code < 400) {
                String loc = c.getHeaderField("Location");
                if (loc != null) {
                    cur = new URL(new URL(cur), loc).toString();
                    continue;
                }
            }
            String ct = c.getContentType();
            String body = read(c);
            if (body.contains("arg1='") && body.contains("acw_sc__v2")) {
                String v = acwScV2(body);
                if (v != null) {
                    jar.put("acw_sc__v2", v);
                    continue;
                }
            }
            if (body.contains("'file'") && body.contains("'sign'")) {
                Matcher mf = Pattern.compile("'file'\\s*:\\s*'([^']+)'").matcher(body);
                Matcher ms = Pattern.compile("'sign'\\s*:\\s*'([^']+)'").matcher(body);
                if (mf.find() && ms.find()) {
                    String base = cur;
                    int sp = base.indexOf("/", base.indexOf("://") + 3);
                    if (sp > 0) base = base.substring(0, sp);
                    String ajax = base + "/ajax.php";
                    String param = "file=" + URLEncoder.encode(mf.group(1), "UTF-8")
                            + "&el=2&sign=" + URLEncoder.encode(ms.group(1), "UTF-8");
                    Thread.sleep(2000);
                    HttpURLConnection c2 = (HttpURLConnection) new URL(ajax).openConnection();
                    c2.setConnectTimeout(12000);
                    c2.setReadTimeout(15000);
                    c2.setRequestMethod("POST");
                    c2.setDoOutput(true);
                    c2.setRequestProperty("User-Agent", UA);
                    c2.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
                    c2.setRequestProperty("Referer", cur);
                    c2.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
                    if (!jar.isEmpty()) {
                        StringBuilder ck = new StringBuilder();
                        for (Map.Entry<String, String> e : jar.entrySet()) {
                            if (ck.length() > 0) ck.append("; ");
                            ck.append(e.getKey()).append("=").append(e.getValue());
                        }
                        c2.setRequestProperty("Cookie", ck.toString());
                    }
                    OutputStream os = c2.getOutputStream();
                    os.write(param.getBytes("UTF-8"));
                    os.flush();
                    os.close();
                    String rj = read(c2);
                    if (rj.contains("acw_sc__v2")) {
                        String v = acwScV2(rj);
                        if (v != null) {
                            jar.put("acw_sc__v2", v);
                            continue;
                        }
                    }
                    try {
                        JSONObject jo = new JSONObject(rj);
                        String u2 = jo.optString("url", "");
                        if (!u2.isEmpty() && !"0".equals(u2)) return u2;
                    } catch (Throwable ignored) {
                    }
                }
            }
            Matcher href = Pattern.compile("href=\"(https?://[^\"]+)\"[^>]*id=\"ding\"").matcher(body);
            if (href.find()) return href.group(1);
            Matcher jump = Pattern.compile("window\\.location\\.href\\s*=\\s*\"(https?://[^\"]+)\"").matcher(body);
            if (jump.find()) return jump.group(1);
            if (ct != null && !ct.toLowerCase().contains("html")) return cur;
            return cur;
        }
        return cur;
    }

    // ---------------------------------------------------------------- 阿里云盘

    private static Out ali(String u, String pwd) throws Err {
        String id = firstMatch(u, "/s/([A-Za-z0-9]{6,})");
        if (id == null) throw new Err(Err.FAIL, "识别不到阿里云盘分享 ID");
        try {
            // 阿里把 share_link 匿名接口收口了：v1/v2 都试一遍，都 404 就明确告知走解析服务
            JSONObject tk = null;
            String pwdJson = "{\"share_id\":\"" + id + "\",\"share_pwd\":\""
                    + (pwd == null ? "" : pwd) + "\"}";
            for (String p2 : new String[]{"/adrive/v1/share_link/get_share_token",
                    "/adrive/v2/share_link/get_share_token"}) {
                try {
                    JSONObject t = new JSONObject(post("https://api.alipan.com" + p2, pwdJson, null, null));
                    if (!"NotFound".equals(t.optString("code"))) {
                        tk = t;
                        break;
                    }
                } catch (Throwable ignored) {
                }
            }
            if (tk == null) {
                throw new Err(Err.NEED_SERVICE,
                        "阿里云盘已关闭匿名分享接口，请到设置里填解析服务地址");
            }
            String shareToken = tk.optString("share_token", "");
            if (shareToken.isEmpty()) {
                throw new Err(Err.NEED_PWD, tk.optString("message", "需要提取码或分享已失效"));
            }
            Map<String, String> h = headers(null, null);
            h.put("x-share-token", shareToken);
            h.put("Content-Type", "application/json");
            JSONObject lst = new JSONObject(postH("https://api.alipan.com/adrive/v2/file/list",
                    "{\"share_id\":\"" + id + "\",\"parent_file_id\":\"root\",\"limit\":50,"
                            + "\"order_by\":\"name\",\"order_direction\":\"ASC\"}",
                    h, false));
            JSONArray items = lst.optJSONArray("items");
            if (items == null || items.length() == 0) {
                throw new Err(Err.FAIL, lst.optString("message", "分享里没有文件"));
            }
            JSONObject f = items.getJSONObject(0);
            for (int i = 0; i < items.length(); i++) {
                if (items.getJSONObject(i).optBoolean("file", true)) {
                    f = items.getJSONObject(i);
                    break;
                }
            }
            String dl = postH("https://api.alipan.com/adrive/v2/file/get_download_url",
                    "{\"drive_id\":\"" + f.optString("drive_id") + "\",\"file_id\":\""
                            + f.optString("file_id") + "\",\"expire_sec\":14400}", h, false);
            String direct = new JSONObject(dl).optString("url", "");
            if (direct.isEmpty()) {
                String msg = new JSONObject(dl).optString("message", "");
                throw new Err(Err.FAIL, msg.isEmpty() ? "阿里云盘没返回直链" : msg);
            }
            Out o = new Out();
            o.url = direct;
            o.name = f.optString("name", "");
            o.kind = "阿里云盘";
            return o;
        } catch (Err e) {
            throw e;
        } catch (Throwable t) {
            throw new Err(Err.FAIL, "阿里云盘解析失败：" + t.getMessage());
        }
    }

    // ---------------------------------------------------------------- 夸克 / UC

    private static Out quark(String u, String pwd) throws Err {
        String id = firstMatch(u, "/s/([A-Za-z0-9]{6,})");
        if (id == null) throw new Err(Err.FAIL, "识别不到夸克分享 ID");
        String ck = Prefs.token("quark");
        if (ck.isEmpty()) {
            throw new Err(Err.NEED_LOGIN, "夸克网盘需要登录态：请到设置里填夸克 Cookie");
        }
        String base = "https://drive-pc.quark.cn";
        try {
            JSONObject t = new JSONObject(postH(base + "/1/clouddrive/share/sharepage/token"
                            + "?pr=ucpro&fr=pc&uc_param_str=",
                    "{\"pwd_id\":\"" + id + "\",\"passcode\":\"" + (pwd == null ? "" : pwd) + "\"}",
                    headers(null, ck), false));
            String stoken = t.optJSONObject("data") == null ? ""
                    : t.getJSONObject("data").optString("stoken", "");
            if (stoken.isEmpty()) throw new Err(Err.NEED_PWD, t.optString("message", "提取码错误或分享失效"));

            String q = "/1/clouddrive/share/sharepage/detail?pr=ucpro&fr=pc&pwd_id=" + enc(id)
                    + "&stoken=" + enc(stoken) + "&pdir_fid=0&force=0&_page=1&_size=50"
                    + "&_fetch_banner=0&_fetch_share=0&_fetch_total=1";
            JSONObject d = new JSONObject(get(u.isEmpty() ? base + q : base + q, null, ck));
            JSONArray list = d.optJSONObject("data") == null ? null
                    : d.getJSONObject("data").optJSONArray("list");
            if (list == null || list.length() == 0) throw new Err(Err.FAIL, "夸克分享里没有文件");
            JSONObject f = list.getJSONObject(0);
            String fid = f.optString("fid");
            String name = f.optString("file_name", "");

            JSONObject dl = new JSONObject(postH(base + "/1/clouddrive/share/sharepage/download"
                            + "?pr=ucpro&fr=pc&uc_param_str=",
                    "{\"fids\":[\"" + fid + "\"],\"pwd_id\":\"" + id + "\",\"stoken\":\""
                            + stoken + "\"}", headers(null, ck), false));
            JSONArray arr = dl.optJSONArray("data");
            String direct = arr == null || arr.length() == 0 ? ""
                    : arr.optJSONObject(0) == null ? "" : arr.getJSONObject(0).optString("download_url", "");
            if (direct.isEmpty()) throw new Err(Err.FAIL, dl.optString("message", "夸克未返回直链"));
            Out o = new Out();
            o.url = direct;
            o.name = name;
            o.cookie = ck;
            o.referer = "https://pan.quark.cn/";
            o.kind = "夸克网盘";
            return o;
        } catch (Err e) {
            throw e;
        } catch (Throwable t) {
            throw new Err(Err.FAIL, "夸克解析失败：" + t.getMessage());
        }
    }

    // ---------------------------------------------------------------- 百度网盘

    private static Out baidu(String u, String pwd) throws Err {
        String ck = Prefs.token("baidu");
        if (ck.isEmpty()) {
            throw new Err(Err.NEED_LOGIN, "百度网盘需要登录态：请到设置里填百度 Cookie（含 BDUSS）");
        }
        String surl = firstMatch(u, "(/s/1[A-Za-z0-9_-]{5,})");
        if (surl == null) throw new Err(Err.FAIL, "识别不到百度分享 ID");
        try {
            String page = get("https://pan.baidu.com" + surl
                    + (pwd == null || pwd.isEmpty() ? "" : "?pwd=" + enc(pwd)), null, ck);
            String json = firstMatch(page, "setData\\((\\{.*?\\})\\);");
            if (json == null) throw new Err(Err.NEED_PWD, "需要提取码，或该分享已失效");
            JSONObject data = new JSONObject(json);
            String shareid = data.optString("shareid");
            String uk = data.optString("share_uk", data.optString("uk"));
            String sign = data.optString("sign");
            String ts = data.optString("timestamp");
            JSONArray fl = data.optJSONArray("file_list");
            if (fl == null || fl.length() == 0) throw new Err(Err.FAIL, "分享里没有文件");
            JSONObject f = fl.getJSONObject(0);
            String fsId = f.optString("fs_id");
            String name = f.optString("server_filename", "file");

            String body = "encrypt=0&product=share&uk=" + uk + "&primaryid=" + shareid
                    + "&fid_list=[" + fsId + "]";
            JSONObject r = new JSONObject(postForm(
                    "https://pan.baidu.com/api/sharedownload?sign=" + enc(sign) + "&timestamp=" + ts
                            + "&channel=chunlei&web=1&clienttype=0&app_id=250528",
                    body, "https://pan.baidu.com" + surl, ck));
            String errno = r.optString("errno", "0");
            if (!"0".equals(errno)) {
                throw new Err(Err.FAIL, "百度返回 errno=" + errno + " " + r.optString("show_msg", ""));
            }
            JSONArray li = r.optJSONArray("list");
            String direct = li == null || li.length() == 0 ? ""
                    : li.getJSONObject(0).optString("dlink", "");
            if (direct.isEmpty()) throw new Err(Err.FAIL, "百度未返回直链（可能超出会员限额）");
            Out o = new Out();
            o.url = direct.replace("\\/", "/");
            o.name = name;
            o.cookie = ck;
            o.referer = "https://pan.baidu.com/";
            o.kind = "百度网盘";
            return o;
        } catch (Err e) {
            throw e;
        } catch (Throwable t) {
            throw new Err(Err.FAIL, "百度解析失败：" + t.getMessage());
        }
    }

    private static String firstMatch(String s, String re) {
        Matcher m = Pattern.compile(re).matcher(s == null ? "" : s);
        return m.find() ? m.group(1) : null;
    }

    /** 带自定义头的 POST（JSON body）。 */
    private static String postH(String url, String body, Map<String, String> h, boolean jsonType) throws Throwable {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(15000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        for (Map.Entry<String, String> e : h.entrySet()) c.setRequestProperty(e.getKey(), e.getValue());
        c.setRequestProperty("Content-Type", jsonType ? "application/json;charset=UTF-8"
                : "application/json;charset=UTF-8");
        OutputStream os = c.getOutputStream();
        os.write(body.getBytes("UTF-8"));
        os.flush();
        os.close();
        return read(c);
    }

    /** 表单 POST（百度用）。 */
    private static String postForm(String url, String body, String referer, String cookie) throws Throwable {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(15000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        if (referer != null) c.setRequestProperty("Referer", referer);
        if (cookie != null && !cookie.isEmpty()) c.setRequestProperty("Cookie", cookie);
        OutputStream os = c.getOutputStream();
        os.write(body.getBytes("UTF-8"));
        os.flush();
        os.close();
        return read(c);
    }

    // ---------------------------------------------------------------- 自定义解析服务

    private static Out custom(String svc, String u, String pwd) throws Throwable {
        JSONObject body = new JSONObject();
        body.put("url", u);
        if (pwd != null) body.put("pwd", pwd);
        body.put("app", "流量终结者");
        // 解析服务常用 Bearer 鉴权：把设置里的「解析服务 Cookie」同时当 token 发出去
        String tok = Prefs.cookie();
        JSONObject r = new JSONObject(postAuth(svc, body.toString(), tok));
        String direct = r.optString("url", r.optString("download", ""));
        if (direct.isEmpty()) {
            String m = r.optString("message", r.optString("msg", "解析服务没有返回 url"));
            throw new Err(Err.FAIL, m);
        }
        Out o = new Out();
        o.url = direct;
        o.name = r.optString("name", "");
        o.referer = r.optString("referer", "");
        o.cookie = r.optString("cookie", "");
        o.kind = r.optString("kind", "解析服务");
        o.note = r.optString("note", "");
        return o;
    }

    /** 测试解析服务：先试 /health，再退回 POST /resolve 一个已知直链。 */
    public static String test(String svc, String token) {
        if (svc == null || svc.trim().isEmpty()) return "先填解析服务地址";
        String base = svc.trim();
        if (!base.startsWith("http")) return "地址要以 http:// 或 https:// 开头";
        try {
            String health = base.replaceAll("/resolve/?$", "/health");
            if (!health.equals(base)) {
                try {
                    String h = get(health, null, null).trim();
                    if (h.contains("ok") || h.startsWith("{")) return "连接正常（/health 有响应）";
                } catch (Throwable ignored) {
                }
            }
            JSONObject body = new JSONObject();
            body.put("url", "https://download.docker.com/linux/static/stable/aarch64/docker-27.3.1.tgz");
            body.put("app", "流量终结者-自检");
            JSONObject r = new JSONObject(postAuth(base, body.toString(), token));
            if (r.optString("url", "").isEmpty()) {
                return "有响应但不返回 url：" + r.optString("message", r.toString());
            }
            return "连接正常，返回直链：" + shorten(r.optString("url"));
        } catch (Throwable e) {
            return "连接失败：" + e.getMessage();
        }
    }

    private static String shorten(String s) {
        return s.length() <= 48 ? s : s.substring(0, 45) + "…";
    }

    // ---------------------------------------------------------------- HTTP

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Throwable e) {
            return s;
        }
    }

    private static Map<String, String> headers(String referer, String cookie) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("User-Agent", UA);
        m.put("Accept", "application/json, text/plain, */*");
        m.put("Accept-Language", "zh-CN,zh;q=0.9");
        if (referer != null && !referer.isEmpty()) m.put("Referer", referer);
        if (cookie != null && !cookie.isEmpty()) m.put("Cookie", cookie);
        return m;
    }

    private static String get(String url, String referer, String cookie) throws Throwable {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(15000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", UA);
        if (referer != null && !referer.isEmpty()) c.setRequestProperty("Referer", referer);
        if (cookie != null && !cookie.isEmpty()) c.setRequestProperty("Cookie", cookie);
        return read(c);
    }

    /** POST 并带上 Bearer（若有）。 */
    private static String postAuth(String url, String body, String token) throws Throwable {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(20000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Content-Type", "application/json;charset=UTF-8");
        if (token != null && !token.isEmpty()) {
            c.setRequestProperty("Authorization", "Bearer " + token);
            c.setRequestProperty("Cookie", token);
        }
        OutputStream os = c.getOutputStream();
        os.write(body.getBytes("UTF-8"));
        os.flush();
        os.close();
        return read(c);
    }

    private static String getPost(String url, String body, String referer, String cookie) throws Throwable {
        return post(url, body, referer, cookie);
    }
    private static String post(String url, String body, String referer, String cookie) throws Throwable {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(15000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setInstanceFollowRedirects(true);
        for (Map.Entry<String, String> e : headers(referer, cookie).entrySet()) {
            c.setRequestProperty(e.getKey(), e.getValue());
        }
        c.setRequestProperty("Content-Type", "application/json;charset=UTF-8");
        OutputStream os = c.getOutputStream();
        os.write(body.getBytes("UTF-8"));
        os.flush();
        os.close();
        return read(c);
    }

    /** 只接受 JSON 响应，HTML（404 页 / 反爬页）视为该域名不可用。 */
    private static String getStrict(String url, String referer, String cookie) throws Throwable {
        String body = get(url, referer, cookie).trim();
        if (!body.startsWith("{")) throw new Err(Err.FAIL, "not-json");
        return body;
    }

    private static String read(HttpURLConnection c) throws Throwable {
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in == null) throw new Err(Err.FAIL, "HTTP " + code);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }
}
