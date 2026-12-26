package cn.paperfly.mtdl;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 前台服务：管理并发任务队列。
 * 同时运行的任务数由 Prefs.maxTasks() 决定，每个任务内部再开 N 个分段线程。
 */
public class DownloadService extends Service {

    public static final String CH = "downloads";
    private static final int NID = 1001;

    private ExecutorService pool;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private NotificationManager nm;
    private PowerManager.WakeLock wake;
    private final AtomicInteger active = new AtomicInteger();
    private final List<Task> running = new ArrayList<>();
    private boolean ticking;

    @Override
    public void onCreate() {
        super.onCreate();
        Prefs.init(this);
        TaskStore.init(this);
        nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        NotificationChannel ch = new NotificationChannel(CH, "下载", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        pool = Executors.newFixedThreadPool(Math.max(1, Prefs.maxTasks()));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(NID, buildNotif("准备中…"));
        if (intent != null && intent.getBooleanExtra("stop", false)) {
            stopAll();
            return START_NOT_STICKY;
        }
        schedule();
        return START_STICKY;
    }

    /** 把队列里所有 QUEUED 任务丢给线程池 */
    private synchronized void schedule() {
        if (Prefs.wifiOnly() && !onWifi()) {
            for (Task t : TaskStore.all()) {
                if (t.state == Task.QUEUED) {
                    t.state = Task.PAUSED;
                    t.error = "等待 Wi-Fi";
                }
            }
            TaskStore.save();
            stopIfIdle();
            return;
        }
        for (final Task t : new ArrayList<>(TaskStore.all())) {
            if (t.state != Task.QUEUED) continue;
            t.state = Task.RUNNING;
            t.pauseFlag = false;
            t.cancelFlag = false;
            t.error = "";
            t.resetSpeedClock();
            active.incrementAndGet();
            synchronized (running) {
                running.add(t);
            }
            pool.submit(() -> {
                runTask(t);
                synchronized (running) {
                    running.remove(t);
                }
                active.decrementAndGet();
                schedule();
                stopIfIdle();
            });
        }
        TaskStore.save();
        acquireWake();
        startTicker();
    }

    private void runTask(Task t) {
        File dir = TaskStore.downloadDir(this);
        try {
            DownloadEngine.run(t, dir);
            if (t.state != Task.DONE && t.done() >= t.total && t.total > 0
                    && (t.zipEntry == null || t.zipEntry.isEmpty())) t.state = Task.DONE;
        } catch (Exception e) {
            if (!t.cancelFlag && !t.pauseFlag) {
                t.state = Task.ERROR;
                t.error = String.valueOf(e.getMessage());
            }
        }
        if (t.cancelFlag) {
            File f = t.file(dir);
            if (f.exists()) f.delete();
            TaskStore.remove(t);
        } else if (t.pauseFlag) {
            t.state = Task.PAUSED;
        } else if (t.state != Task.DONE && !t.error.isEmpty()) {
            t.state = Task.ERROR;
        }
        t.speed = 0;
        TaskStore.save();
        if (t.state == Task.DONE) onFinished(t);
    }

    /** 完成通知：普通文件可直接打开，APK 在开了「自动安装」时直接调起安装器。 */
    private void onFinished(Task t) {
        File f = t.file(TaskStore.downloadDir(this));
        if (!f.exists()) return;
        android.net.Uri u = SimpleFileProvider.uriFor(this, f);
        Intent v = new Intent(Intent.ACTION_VIEW);
        v.setDataAndType(u, getContentResolver().getType(u));
        v.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(this, 200, v,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        HistoryStore.add(t.name.isEmpty() ? t.fileName : t.name, t.total, t.source, f.getAbsolutePath());

        String title = "下载完成";
        String name = t.name.isEmpty() ? t.fileName : t.name;
        String meta = Util.human(t.done()) + " · " + (t.source == null || t.source.isEmpty() ? "直链" : t.source);

        android.widget.RemoteViews rv = new android.widget.RemoteViews(getPackageName(), R.layout.notif_done);
        rv.setTextViewText(R.id.nTitle, title);
        rv.setTextViewText(R.id.nName, name);
        rv.setTextViewText(R.id.nMeta, meta);

        Notification n = new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(title)
                .setContentText(name)
                .setCustomContentView(rv)
                .setStyle(new Notification.DecoratedCustomViewStyle())
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        nm.notify(t.id.hashCode(), n);

        if (Prefs.autoInstall() && f.getName().toLowerCase().endsWith(".apk")) {
            try {
                startActivity(v);
            } catch (Throwable ignored) {
                // 后台启动 Activity 被限制时，交给上面的通知手动点开
            }
        }
    }

    private void stopAll() {
        for (Task t : TaskStore.all()) {
            if (t.state == Task.RUNNING) {
                t.pauseFlag = true;
                t.state = Task.PAUSED;
            }
        }
        TaskStore.save();
        stopIfIdle();
    }

    private synchronized void stopIfIdle() {
        boolean busy = active.get() > 0;
        if (!busy) {
            for (Task t : TaskStore.all()) {
                if (t.state == Task.QUEUED) {
                    busy = true;
                    break;
                }
            }
        }
        if (busy) return;
        TaskStore.save();
        stopTicker();
        releaseWake();
        ui.post(() -> {
            stopForeground(true);
            stopSelf();
        });
    }

    private boolean onWifi() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm.getActiveNetworkInfo();
            return ni != null && ni.getType() == ConnectivityManager.TYPE_WIFI;
        } catch (Throwable e) {
            return true;
        }
    }

    private void acquireWake() {
        if (wake != null && wake.isHeld()) return;
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mtdl:download");
        wake.setReferenceCounted(false);
        wake.acquire(3600_000L);
    }

    private void releaseWake() {
        if (wake != null && wake.isHeld()) wake.release();
    }

    // ---------- 通知 ----------

    private Runnable tick;

    private void startTicker() {
        if (ticking) return;
        ticking = true;
        tick = new Runnable() {
            @Override
            public void run() {
                long speed = 0;
                int n = 0;
                for (Task t : TaskStore.all()) {
                    if (t.state == Task.RUNNING) {
                        t.tickSpeed();
                        speed += t.speed;
                        n++;
                    }
                }
                if (n > 0) {
                    nm.notify(NID, buildNotif(n + " 个任务下载中 · " + Util.human(speed) + "/s"));
                    TaskStore.save();      // 定期落盘进度
                }
                ui.postDelayed(this, 1000);
            }
        };
        ui.post(tick);
    }

    private void stopTicker() {
        ticking = false;
        if (tick != null) ui.removeCallbacks(tick);
    }

    private Notification buildNotif(String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String speed = "";
        int k = text.lastIndexOf("·");
        if (k > 0 && k + 1 < text.length()) speed = text.substring(k + 1).trim();

        android.widget.RemoteViews rv = new android.widget.RemoteViews(getPackageName(), R.layout.notif_progress);
        rv.setTextViewText(R.id.pTitle, "流量终结者");
        rv.setTextViewText(R.id.pText, text);
        rv.setTextViewText(R.id.pSpeed, speed);

        return new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("流量终结者")
                .setContentText(text)
                .setCustomContentView(rv)
                .setStyle(new Notification.DecoratedCustomViewStyle())
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    @Override
    public void onDestroy() {
        stopTicker();
        releaseWake();
        if (pool != null) pool.shutdownNow();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
