package cn.paperfly.mtdl;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.List;

/**
 * 多线程分段下载引擎。
 * 先把文件按线程数切成 N 段，每段一个线程、一个 Range 请求，直接写进同一个文件的不同偏移，
 * 所以不需要合并、也天然支持断点续传（segDone[] 就是每段已写字节）。
 */
public class DownloadEngine {

    private static final String UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/129.0 Mobile Safari/537.36";
    private static final int BUF = 256 * 1024;

    /** 探测文件大小 / 是否支持 Range / 文件名 */
    public static void probe(Task t) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(t.url).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept-Encoding", "identity");
        c.setRequestProperty("Connection", "keep-alive");
        applyAuth(c, t);
        c.setRequestProperty("Range", "bytes=0-0");
        c.setInstanceFollowRedirects(true);
        int code = c.getResponseCode();
        String cr = c.getHeaderField("Content-Range");     // bytes 0-0/12345
        String cl = c.getHeaderField("Content-Length");
        String cd = c.getHeaderField("Content-Disposition");
        String et = c.getHeaderField("ETag");
        String ar = c.getHeaderField("Accept-Ranges");
        String ct = c.getContentType();
        String finalUrl = c.getURL() == null ? t.url : c.getURL().toString();
        c.disconnect();

        if (code >= 400) throw new IOException("HTTP " + code);
        t.etag = et == null ? "" : et;
        // 只有真正返回 206 且带完整区间信息时才走多线程，避免服务器忽略 Range 时把整页内容写进分片
        t.rangeOk = (code == 206 && cr != null && cr.contains("/"));
        if (t.rangeOk) {
            try {
                t.total = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim());
            } catch (Exception e) {
                t.total = -1;
            }
        } else {
            try {
                t.total = cl == null ? -1 : Long.parseLong(cl.trim());
            } catch (Exception e) {
                t.total = -1;
            }
        }
        if (t.total <= 0 || !t.rangeOk) t.threads = 1;   // 服务器不支持 Range 就单线程

        String ctype = ct == null ? "" : ct.toLowerCase();
        boolean htmlType = ctype.contains("text/html") || ctype.contains("application/xhtml");
        if (t.fileName == null || t.fileName.isEmpty()) {
            String n = nameFromDisposition(cd);
            if (n == null || n.isEmpty()) n = nameFromUrl(finalUrl);
            if (n == null || n.isEmpty()) n = nameFromUrl(t.url);
            if (n == null || n.isEmpty()) {
                n = "file_" + t.id.substring(0, 8) + extOf(ctype);
            } else if (!n.contains(".")) {
                String ex = extOf(ctype);
                if (!ex.isEmpty()) n = n + ex;
            }
            t.fileName = Util.safeName(n);
            if (t.fileName.isEmpty()) t.fileName = t.id + ".bin";
        } else if (!t.fileName.contains(".")) {
            String ex = extOf(ctype);
            if (!ex.isEmpty()) t.fileName = Util.safeName(t.fileName + ex);
        }
        if (t.name == null || t.name.isEmpty()) t.name = t.fileName;
        if (htmlType && !isHtmlName(t.fileName)) {
            throw new IOException("链接返回的是网页而不是文件（可能链接失效或需要登录/防盗链）");
        }
    }

    private static boolean isHtmlName(String n) {
        String s = n == null ? "" : n.toLowerCase();
        return s.endsWith(".html") || s.endsWith(".htm");
    }

    /** RFC 5987 filename* 与普通 filename 都尽量解析出来。 */
    private static String nameFromDisposition(String cd) {
        if (cd == null || cd.isEmpty()) return null;
        try {
            Matcher m = Pattern.compile("filename\\*\\s*=\\s*([^']*)'[^']*'([^;]+)", Pattern.CASE_INSENSITIVE).matcher(cd);
            if (m.find()) {
                String v = m.group(2).trim().replace("\"", "");
                return URLDecoder.decode(v, "UTF-8");
            }
            m = Pattern.compile("filename\\s*=\\s*\"([^\"]+)\"", Pattern.CASE_INSENSITIVE).matcher(cd);
            if (m.find()) return m.group(1).trim();
            m = Pattern.compile("filename\\s*=\\s*([^;]+)", Pattern.CASE_INSENSITIVE).matcher(cd);
            if (m.find()) return m.group(1).trim().replace("\"", "");
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String nameFromUrl(String u) {
        try {
            if (u == null) return null;
            String p = new URL(u).getPath();
            if (p == null) return null;
            int i = p.lastIndexOf('/');
            String n = i >= 0 ? p.substring(i + 1) : p;
            if (n.isEmpty()) return null;
            return URLDecoder.decode(n, "UTF-8");
        } catch (Throwable e) {
            return null;
        }
    }

    private static String extOf(String ct) {
        if (ct == null) return "";
        String c = ct.toLowerCase();
        if (c.contains("android.package") || c.contains("vnd.android.package-archive")) return ".apk";
        if (c.contains("zip")) return ".zip";
        if (c.contains("rar")) return ".rar";
        if (c.contains("7z")) return ".7z";
        if (c.contains("pdf")) return ".pdf";
        if (c.contains("mpeg")) return ".mp3";
        if (c.contains("mp4")) return ".mp4";
        if (c.contains("jpeg")) return ".jpg";
        if (c.contains("png")) return ".png";
        if (c.contains("webp")) return ".webp";
        if (c.contains("gif")) return ".gif";
        if (c.contains("json")) return ".json";
        if (c.contains("html")) return ".html";
        if (c.contains("text/plain")) return ".txt";
        if (c.contains("epub")) return ".epub";
        if (c.contains("x-msdownload")) return ".exe";
        if (c.contains("octet-stream")) return ".bin";
        return "";
    }

    /** 跑完整个任务（会阻塞当前线程） */
    public static void run(Task t, File dir) throws Exception {
        if (t.zipEntry != null && !t.zipEntry.isEmpty()) {
            runZipEntry(t, dir);
            return;
        }
        boolean hadProgress = t.done() > 0;
        String oldEtag = t.etag;
        long oldTotal = t.total;
        probe(t);                      // 先探测，拿到真实文件名后再决定落盘路径
        File out = t.file(dir);
        if (hadProgress && oldTotal > 0
                && (t.total != oldTotal
                    || (!oldEtag.isEmpty() && !t.etag.isEmpty() && !oldEtag.equals(t.etag)))) {
            // 服务器内容变了，之前的分片作废
            for (int i = 0; i < 32; i++) t.segDone.set(i, 0);
            if (out.exists()) out.delete();
            t.error = "文件已变更，重新开始";
        }

        if (t.threads <= 1 || !t.rangeOk) {
            single(t, out);
            return;
        }
        RandomAccessFile raf = new RandomAccessFile(out, "rw");
        raf.setLength(t.total);
        raf.close();

        long chunk = t.total / t.threads;
        List<Thread> ts = new ArrayList<>();
        final Exception[] err = new Exception[1];
        for (int i = 0; i < t.threads; i++) {
            final int idx = i;
            final long start = i * chunk;
            final long end = (i == t.threads - 1) ? t.total - 1 : (start + chunk - 1);
            Thread th = new Thread(() -> {
                try {
                    segment(t, out, idx, start, end);
                } catch (Exception e) {
                    synchronized (err) {
                        if (err[0] == null) err[0] = e;
                    }
                }
            }, "seg-" + i);
            ts.add(th);
            th.start();
        }
        for (Thread th : ts) th.join();
        if (err[0] != null) throw err[0];
        if (t.cancelFlag) return;
        if (t.done() >= t.total) {
            t.state = Task.DONE;
            t.speed = 0;
        }
    }

    private static void segment(Task t, File f, int i, long start, long end) throws IOException {
        int tries = 0;
        while (true) {
            long pos = start + t.segDone.get(i);
            if (pos > end) return;
            if (t.cancelFlag) return;
            if (t.pauseFlag) return;
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(t.url).openConnection();
                c.setConnectTimeout(20000);
                c.setReadTimeout(30000);
                c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept-Encoding", "identity");
        c.setRequestProperty("Connection", "keep-alive");
        applyAuth(c, t);
                c.setRequestProperty("Range", "bytes=" + pos + "-" + end);
                int code = c.getResponseCode();
                if (code != 206 && code != 200) throw new IOException("HTTP " + code);
                InputStream in = c.getInputStream();
                if (code == 200) {
                    // 服务器忽略了 Range：自行跳过已写过的前缀，避免把开头写进分片造成花屏
                    long skip = pos;
                    byte[] sb = new byte[64 * 1024];
                    while (skip > 0) {
                        int k = in.read(sb, 0, (int) Math.min(sb.length, skip));
                        if (k <= 0) break;
                        skip -= k;
                    }
                }
                RandomAccessFile raf = new RandomAccessFile(f, "rw");
                raf.seek(pos);
                byte[] buf = new byte[BUF];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (t.cancelFlag || t.pauseFlag) {
                        raf.close();
                        in.close();
                        return;
                    }
                    if (pos + n > end + 1) n = (int) (end + 1 - pos);
                    raf.write(buf, 0, n);
                    pos += n;
                    t.segDone.set(i, pos - start);
                    throttle(t, n);
                    if (pos > end) break;
                }
                raf.close();
                in.close();
                tries = 0;
                if (pos > end) return;
            } catch (Exception e) {
                tries++;
                t.error = e.toString();
                if (tries > 6) throw new IOException(t.error);
                try {
                    Thread.sleep(500L * tries);
                } catch (InterruptedException ignored) {
                }
            } finally {
                if (c != null) c.disconnect();
            }
        }
    }

    /** 简单限速：按写入字节数算应睡多久（每秒预算 = limitBps） */
    private static void throttle(Task t, int bytes) {
        long limit = t.limitBps;
        if (limit <= 0) return;
        long sleep = bytes * 1000L / limit;
        if (sleep > 0) {
            try {
                Thread.sleep(Math.min(sleep, 200));
            } catch (InterruptedException ignored) {
            }
        }
    }

    private static void single(Task t, File out) throws IOException {
        int tries = 0;
        while (tries <= 6) {
            if (t.cancelFlag || t.pauseFlag) return;
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(t.url).openConnection();
                c.setConnectTimeout(20000);
                c.setReadTimeout(30000);
                c.setRequestProperty("User-Agent", UA);
                c.setRequestProperty("Accept-Encoding", "identity");
                c.setRequestProperty("Connection", "keep-alive");
                applyAuth(c, t);
                long pos = t.segDone.get(0);
                if (pos > 0) c.setRequestProperty("Range", "bytes=" + pos + "-");
                int sc = c.getResponseCode();
                if (sc >= 400) throw new IOException("HTTP " + sc);
                if (pos > 0 && sc == 200) {          // 不支持续传：从头覆盖
                    pos = 0;
                    t.segDone.set(0, 0);
                }
                InputStream in = c.getInputStream();
                FileOutputStream fos = new FileOutputStream(out, pos > 0);
                byte[] buf = new byte[BUF];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (t.cancelFlag || t.pauseFlag) {
                        fos.close();
                        in.close();
                        return;
                    }
                    fos.write(buf, 0, n);
                    pos += n;
                    t.segDone.set(0, pos);
                    throttle(t, n);
                }
                fos.close();
                in.close();
                if (t.total > 0 && pos < t.total) {
                    t.segDone.set(0, pos);
                    throw new IOException("连接提前断开，已下载 " + pos + "/" + t.total + " 字节");
                }
                t.total = pos;
                t.state = Task.DONE;
                return;
            } catch (Exception e) {
                tries++;
                t.error = e.toString();
                try {
                    Thread.sleep(700L * tries);
                } catch (InterruptedException ignored) {
                }
            } finally {
                if (c != null) c.disconnect();
            }
        }
        throw new IOException(t.error);
    }

    // ---------- 压缩包内单个文件 ----------

    /** 读取本地文件头，得到压缩数据的起始偏移。 */
    private static long localDataOffset(Task t) throws IOException {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(t.url).openConnection();
            c.setConnectTimeout(20000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept-Encoding", "identity");
            applyAuth(c, t);
            c.setRequestProperty("Range", "bytes=" + t.zipOffset + "-" + (t.zipOffset + 29));
            int code = c.getResponseCode();
            if (code != 206) throw new IOException("服务器不支持分段下载（HTTP " + code + "），无法单独下载压缩包内文件");
            byte[] b = new byte[30];
            InputStream in = c.getInputStream();
            int got = 0;
            while (got < 30) {
                int n = in.read(b, got, 30 - got);
                if (n <= 0) break;
                got += n;
            }
            in.close();
            if (got < 30 || (b[0] & 0xff) != 0x50 || (b[1] & 0xff) != 0x4b
                    || (b[2] & 0xff) != 3 || (b[3] & 0xff) != 4)
                throw new IOException("压缩包头损坏");
            int nameLen = (b[26] & 0xff) | ((b[27] & 0xff) << 8);
            int extraLen = (b[28] & 0xff) | ((b[29] & 0xff) << 8);
            return t.zipOffset + 30 + nameLen + extraLen;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** 只下载 zip 里的一个条目：Range 拉取压缩数据 → 解压 → 校验 CRC。 */
    private static void runZipEntry(Task t, File dir) throws Exception {
        File out = t.file(dir);
        File part = new File(dir, t.id + ".zpart");
        t.threads = 1;
        t.rangeOk = false;
        // 进度按解压后大小展示，进度计数先用压缩后字节数
        t.total = t.zipRawSize > 0 ? t.zipRawSize : t.zipSize;
        long have = part.exists() ? part.length() : 0;
        long done0 = t.segDone.get(0);
        if (have != done0) {
            if (part.exists()) part.delete();
            done0 = 0;
            t.segDone.set(0, 0);
        }
        long data = localDataOffset(t);
        downloadZipPart(t, part, data, done0);
        if (t.cancelFlag) {
            if (part.exists()) part.delete();
            if (out.exists()) out.delete();
            return;
        }
        if (t.pauseFlag) return;
        if (t.done() < t.zipSize) return;

        File tmp = new File(dir, t.id + ".ztmp");
        try {
            long gotCrc;
            if (t.zipMethod == 0) {
                copyFile(part, tmp);
                gotCrc = t.zipCrc;
            } else if (t.zipMethod == 8) {
                gotCrc = inflateRaw(part, tmp);
            } else {
                throw new IOException("不支持的压缩方式：" + t.zipMethod);
            }
            if (t.zipCrc != 0 && gotCrc != t.zipCrc) throw new IOException("解压校验失败（CRC 不匹配）");
            if (t.zipRawSize > 0 && tmp.length() != t.zipRawSize)
                throw new IOException("解压后大小与目录记录不符");
            if (out.exists()) out.delete();
            if (!tmp.renameTo(out)) {
                copyFile(tmp, out);
                tmp.delete();
            }
            part.delete();
        } catch (Exception e) {
            if (tmp.exists()) tmp.delete();
            throw e;
        }
        t.segDone.set(0, t.total);
        t.state = Task.DONE;
        t.speed = 0;
    }

    private static void downloadZipPart(Task t, File part, long data, long done0) throws IOException {
        RandomAccessFile raf = new RandomAccessFile(part, "rw");
        try {
            raf.seek(done0);
            int tries = 0;
            while (done0 < t.zipSize) {
                if (t.cancelFlag || t.pauseFlag) return;
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL(t.url).openConnection();
                    c.setConnectTimeout(20000);
                    c.setReadTimeout(30000);
                    c.setRequestProperty("User-Agent", UA);
                    c.setRequestProperty("Accept-Encoding", "identity");
                    c.setRequestProperty("Connection", "keep-alive");
                    applyAuth(c, t);
                    long from = data + done0;
                    long to = data + t.zipSize - 1;
                    c.setRequestProperty("Range", "bytes=" + from + "-" + to);
                    int code = c.getResponseCode();
                    if (code != 206) throw new IOException("服务器不支持分段下载（HTTP " + code + "）");
                    InputStream in = c.getInputStream();
                    byte[] buf = new byte[BUF];
                    int n;
                    while (done0 < t.zipSize && (n = in.read(buf)) > 0) {
                        if (t.cancelFlag || t.pauseFlag) break;
                        if (done0 + n > t.zipSize) n = (int) (t.zipSize - done0);
                        raf.write(buf, 0, n);
                        done0 += n;
                        t.segDone.set(0, done0);
                        throttle(t, n);
                    }
                    in.close();
                    tries = 0;
                    if (done0 < t.zipSize) {
                        if (t.cancelFlag || t.pauseFlag) return;
                        throw new IOException("连接提前断开，已下载 " + done0 + "/" + t.zipSize + " 字节");
                    }
                } catch (Exception e) {
                    if (t.cancelFlag || t.pauseFlag) return;
                    tries++;
                    t.error = e.toString();
                    if (tries > 6) throw new IOException(t.error);
                    try {
                        Thread.sleep(700L * tries);
                    } catch (InterruptedException ignored) {
                    }
                } finally {
                    if (c != null) c.disconnect();
                }
            }
        } finally {
            raf.close();
        }
    }

    private static void copyFile(File from, File to) throws IOException {
        InputStream in = new java.io.FileInputStream(from);
        FileOutputStream fos = new FileOutputStream(to);
        try {
            byte[] buf = new byte[BUF];
            int n;
            while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
        } finally {
            in.close();
            fos.close();
        }
    }

    /** 原始 deflate 解压（zip 的 method 8），返回解压后数据的 CRC32。 */
    private static long inflateRaw(File part, File out) throws IOException {
        java.io.BufferedInputStream in = new java.io.BufferedInputStream(new java.io.FileInputStream(part));
        FileOutputStream fos = new FileOutputStream(out);
        java.util.zip.Inflater inf = new java.util.zip.Inflater(true);
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        byte[] ib = new byte[64 * 1024];
        byte[] ob = new byte[BUF];
        try {
            int n;
            while ((n = in.read(ib)) > 0) {
                inf.setInput(ib, 0, n);
                while (true) {
                    int k;
                    try {
                        k = inf.inflate(ob);
                    } catch (java.util.zip.DataFormatException de) {
                        throw new IOException("压缩数据损坏：" + de.getMessage());
                    }
                    if (k > 0) {
                        fos.write(ob, 0, k);
                        crc.update(ob, 0, k);
                    } else if (inf.finished() || inf.needsInput()) {
                        break;
                    }
                }
                if (inf.finished()) break;
            }
            if (!inf.finished()) throw new IOException("压缩数据不完整");
        } finally {
            inf.end();
            in.close();
            fos.close();
        }
        return crc.getValue();
    }

    /** 网盘解析出来的直链通常需要原站 Referer / Cookie。 */
    private static void applyAuth(java.net.HttpURLConnection c, Task t) {
        try {
            if (t.referer != null && !t.referer.isEmpty()) c.setRequestProperty("Referer", t.referer);
            if (t.cookie != null && !t.cookie.isEmpty()) c.setRequestProperty("Cookie", t.cookie);
            String u = c.getURL().toString();
            if (u.startsWith("https://api.github.com/repos/")) {
                c.setRequestProperty("Accept", "application/octet-stream");
            }
        } catch (Throwable ignored) {
        }
    }
}
