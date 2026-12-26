package cn.paperfly.mtdl;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.util.Locale;

/** 任务详情：总分片进度、速度、剩余时间，以及暂停 / 继续 / 取消 / 打开。 */
public class TaskDetailActivity extends BaseActivity {

    public static final String EXTRA_ID = "task_id";

    private Task task;
    private TextView name, url, stat, meta, actMain, actDanger;
    private ProgressBar bar;
    private LinearLayout segs;
    private int segCount = -1;
    private ProgressBar[] segBars;
    private TextView[] segTexts;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            render();
            h.postDelayed(this, 400);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_detail);
        TaskStore.init(this);
        Prefs.init(this);

        String id = getIntent().getStringExtra(EXTRA_ID);
        task = TaskStore.find(id);
        if (task == null) {
            finish();
            return;
        }

        name = findViewById(R.id.name);
        url = findViewById(R.id.url);
        stat = findViewById(R.id.stat);
        meta = findViewById(R.id.meta);
        bar = findViewById(R.id.bar);
        segs = findViewById(R.id.segs);
        actMain = findViewById(R.id.actMain);
        actDanger = findViewById(R.id.actDanger);

        findViewById(R.id.back).setOnClickListener(v -> finish());
        actMain.setOnClickListener(v -> onMain());
        actDanger.setOnClickListener(v -> onDanger());

        name.setText(task.name.isEmpty() ? task.url : task.name);
        url.setText(task.url);

        render();
    }

    private void onMain() {
        if (task.state == Task.DONE) {
            openFile();
            return;
        }
        if (task.state == Task.RUNNING || task.state == Task.QUEUED) {
            task.pauseFlag = true;
            task.state = Task.PAUSED;
        } else {
            task.pauseFlag = false;
            task.cancelFlag = false;
            task.state = Task.QUEUED;
            startService(new Intent(this, DownloadService.class));
        }
        TaskStore.save();
        render();
    }

    private void onDanger() {
        new AlertDialog.Builder(this)
                .setTitle("取消这个任务？")
                .setMessage("已下载的部分会被删除。")
                .setNegativeButton("再想想", null)
                .setPositiveButton("取消任务", (d, w) -> {
                    task.cancelFlag = true;
                    task.pauseFlag = false;
                    if (task.state == Task.PAUSED || task.state == Task.ERROR || task.state == Task.QUEUED) {
                        File f = task.file(TaskStore.downloadDir(this));
                        if (f.exists()) f.delete();
                        TaskStore.remove(task);
                    } else {
                        TaskStore.save();
                        startService(new Intent(this, DownloadService.class));
                    }
                    finish();
                })
                .show();
    }

    private void openFile() {
        File f = task.file(TaskStore.downloadDir(this));
        if (!f.exists()) {
            stat.setText("文件不存在，可能已被删除");
            return;
        }
        MainActivity.openLocal(this, f);
    }

    private void buildSegs() {
        segs.removeAllViews();
        int n = Math.max(1, Math.min(task.threads, Task.MAX_THREADS));
        segCount = n;
        segBars = new ProgressBar[n];
        segTexts = new TextView[n];
        for (int i = 0; i < n; i++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, 6, 0, 6);

            TextView idx = new TextView(this);
            idx.setText(String.valueOf(i + 1));
            idx.setTextSize(11);
            idx.setTextColor(getColor(R.color.fg_dim));
            idx.setWidth(dp(22));
            row.addView(idx);

            ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            pb.setMax(1000);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(6), 1f);
            pb.setLayoutParams(lp);
            row.addView(pb);

            TextView tv = new TextView(this);
            tv.setTextSize(11);
            tv.setTextColor(getColor(R.color.fg_dim));
            tv.setGravity(Gravity.END);
            tv.setWidth(dp(58));
            row.addView(tv);

            segs.addView(row);
            segBars[i] = pb;
            segTexts[i] = tv;
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private void render() {
        if (task == null) return;
        if (segCount != Math.max(1, Math.min(task.threads, Task.MAX_THREADS))) buildSegs();

        long done = task.done();
        long total = task.total;
        bar.setProgress(total > 0 ? (int) (1000L * done / total) : 0);

        String stateText;
        switch (task.state) {
            case Task.RUNNING: stateText = "下载中"; break;
            case Task.PAUSED: stateText = "已暂停"; break;
            case Task.DONE: stateText = "已完成"; break;
            case Task.ERROR: stateText = "失败"; break;
            case Task.QUEUED: stateText = "排队中"; break;
            default: stateText = "已取消"; break;
        }
        String speed = Util.human(task.speed) + "/s";
        String remain = "";
        if (task.state == Task.RUNNING && task.speed > 0 && total > done) {
            remain = " · 剩余 " + Util.duration((total - done) / Math.max(1, task.speed));
        }
        stat.setText(String.format(Locale.US, "%s%s　%s / %s（%s）",
                stateText, remain, Util.human(done), Util.human(total), Util.pct(task)));

        String extra = "";
        if (task.state == Task.ERROR && task.error != null && !task.error.isEmpty()) {
            extra = "\n" + task.error;
        }
        meta.setText(String.format(Locale.US, "%d 线程 · %s%s", task.threads, speed, extra));

        if (task.state == Task.DONE) actMain.setText("打开文件");
        else if (task.state == Task.RUNNING || task.state == Task.QUEUED) actMain.setText("暂停");
        else actMain.setText("继续下载");

        long chunk = total > 0 ? total / task.threads : 0;
        for (int i = 0; i < segCount; i++) {
            long segTarget = (i == task.threads - 1 && total > 0) ? total - chunk * i : chunk;
            long d = task.segDone.get(i);
            int p = segTarget > 0 ? (int) Math.min(1000, d * 1000 / segTarget) : 0;
            segBars[i].setProgress(p);
            segTexts[i].setText(segTarget > 0
                    ? String.format(Locale.US, "%d%%", p / 10)
                    : (d > 0 ? Util.human(d) : "—"));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        h.post(poll);
    }

    @Override
    protected void onPause() {
        super.onPause();
        h.removeCallbacks(poll);
    }
}
