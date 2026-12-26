package cn.paperfly.mtdl;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLongArray;

/** 一个下载任务的模型：分段进度、状态、速度都在这里。 */
public class Task {

    public static final int MAX_THREADS = 64;

    public static final int QUEUED = 0;
    public static final int RUNNING = 1;
    public static final int PAUSED = 2;
    public static final int DONE = 3;
    public static final int ERROR = 4;
    public static final int CANCELLED = 5;

    public String id;
    public String url;
    public String name = "";
    public String fileName = "";
    public int threads = 8;
    public long total = -1;          // -1 未知
    public int state = QUEUED;
    public String error = "";
    public boolean rangeOk = true;
    public String etag = "";
    public String referer = "";      // 网盘解析后下载需要的 Referer
    public String cookie = "";       // 网盘解析后下载需要的 Cookie
    public String source = "";       // 来源网盘（展示用）
    public long createdAt = System.currentTimeMillis();

    // 仅下载压缩包里的某一个文件时使用（空 = 普通整文件下载）
    public String zipEntry = "";
    public int zipMethod = 0;        // 0=存储 8=deflate
    public long zipCrc = 0;
    public long zipSize = 0;         // 压缩后字节数
    public long zipRawSize = 0;      // 解压后字节数
    public long zipOffset = 0;       // 本地文件头在压缩包中的偏移

    public final AtomicLongArray segDone = new AtomicLongArray(MAX_THREADS);
    public volatile long speed;      // B/s
    private long lastBytes;
    private long lastTime;

    public volatile long limitBps = 0;   // >0 时限速（字节/秒）

    public volatile boolean pauseFlag;
    public volatile boolean cancelFlag;

    public Task(String url, int threads) {
        this.id = UUID.randomUUID().toString();
        this.url = url;
        this.threads = Math.max(1, Math.min(MAX_THREADS, threads));
        for (int i = 0; i < MAX_THREADS; i++) segDone.set(i, 0);
    }

    public long done() {
        long s = 0;
        for (int i = 0; i < threads; i++) s += segDone.get(i);
        return s;
    }

    public int percent() {
        if (total <= 0) return state == DONE ? 1000 : 0;
        return (int) Math.min(1000, done() * 1000 / total);
    }

    public void resetSpeedClock() {
        lastBytes = done();
        lastTime = System.currentTimeMillis();
        speed = 0;
    }

    /** 由服务每 500ms 调一次 */
    public void tickSpeed() {
        long now = System.currentTimeMillis();
        long b = done();
        long dt = now - lastTime;
        if (dt >= 400) {
            speed = (b - lastBytes) * 1000 / dt;
            lastBytes = b;
            lastTime = now;
        }
    }

    public File file(File dir) {
        return new File(dir, fileName.isEmpty() ? id + ".bin" : fileName);
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("url", url);
            o.put("name", name);
            o.put("fileName", fileName);
            o.put("threads", threads);
            o.put("total", total);
            o.put("state", state == RUNNING ? PAUSED : state);
            o.put("error", error);
            o.put("etag", etag);
            o.put("referer", referer);
            o.put("cookie", cookie);
            o.put("source", source);
            o.put("createdAt", createdAt);
            if (zipEntry != null && !zipEntry.isEmpty()) {
                o.put("zipEntry", zipEntry);
                o.put("zipMethod", zipMethod);
                o.put("zipCrc", zipCrc);
                o.put("zipSize", zipSize);
                o.put("zipRawSize", zipRawSize);
                o.put("zipOffset", zipOffset);
            }
            JSONArray a = new JSONArray();
            for (int i = 0; i < threads; i++) a.put(segDone.get(i));
            o.put("seg", a);
        } catch (Exception ignored) {
        }
        return o;
    }

    public static Task fromJson(JSONObject o) {
        Task t = new Task(o.optString("url"), o.optInt("threads", 8));
        t.id = o.optString("id", t.id);
        t.name = o.optString("name", "");
        t.fileName = o.optString("fileName", "");
        t.total = o.optLong("total", -1);
        t.state = o.optInt("state", PAUSED);
        t.error = o.optString("error", "");
        t.etag = o.optString("etag", "");
        t.referer = o.optString("referer", "");
        t.cookie = o.optString("cookie", "");
        t.source = o.optString("source", "");
        t.createdAt = o.optLong("createdAt", System.currentTimeMillis());
        t.zipEntry = o.optString("zipEntry", "");
        t.zipMethod = o.optInt("zipMethod", 0);
        t.zipCrc = o.optLong("zipCrc", 0);
        t.zipSize = o.optLong("zipSize", 0);
        t.zipRawSize = o.optLong("zipRawSize", 0);
        t.zipOffset = o.optLong("zipOffset", 0);
        JSONArray a = o.optJSONArray("seg");
        if (a != null) {
            for (int i = 0; i < t.threads && i < a.length(); i++) t.segDone.set(i, a.optLong(i));
        }
        return t;
    }
}
