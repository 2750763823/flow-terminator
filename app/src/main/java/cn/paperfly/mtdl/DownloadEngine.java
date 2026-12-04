package cn.paperfly.mtdl;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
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
        c.disconnect();

        t.etag = et == null ? "" : et;
        t.rangeOk = (code == 206 && cr != null && cr.contains("/"))
                || (code == 200 && ar != null && ar.toLowerCase().contains("bytes"));
        if (t.rangeOk) {
            try {
                t.total = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim());
            } catch (Exception e) {
                t.total = -1;
            }
        } else {
            t.total = cl == null ? -1 : Long.parseLong(cl.trim());
        }
        if (t.fileName == null || t.fileName.isEmpty()) {
            String n = null;
            if (cd != null) {
                int i = cd.toLowerCase().indexOf("filename=");
                if (i >= 0) n = cd.substring(i + 9).replace("\"", "").trim();
            }
            if (n == null || n.isEmpty()) {
                String p = t.url.substring(t.url.lastIndexOf('/') + 1);
                int q = p.indexOf('?');
                if (q > 0) p = p.substring(0, q);
                if (p.isEmpty()) p = t.id + ".bin";
                if (!p.contains(".") && ct != null) {
                    if (ct.contains("apk")) p += ".apk";
                    else if (ct.contains("zip")) p += ".zip";
                }
                n = p;
            }
            t.fileName = n.replaceAll("[/\\\\:*?\"<>|]", "_");
        }
        if (t.name == null || t.name.isEmpty()) t.name = t.fileName;
        if (t.total <= 0 || !t.rangeOk) t.threads = 1;   // 服务器不支持 Range 就单线程
    }

    /** 跑完整个任务（会阻塞当前线程） */
    public static void run(Task t, File dir) throws Exception {
        File out = t.file(dir);
        boolean hadProgress = t.done() > 0;
        String oldEtag = t.etag;
        long oldTotal = t.total;
        probe(t);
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
                if (c.getResponseCode() >= 400) throw new IOException("HTTP " + c.getResponseCode());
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
