package cn.paperfly.mtdl;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends BaseActivity {

    private static final int LANZOU_WEB = 1001;
    private int pendingThreads = 16;
    private String pendingPwd = "";
    private static final int PWD_FIELD = 7;
    private android.app.Dialog pendingSheet;

    private TaskAdapter adapter;
    private ListView list;
    private TextView subtitle, empty, statusText, statusSpeed, btnAllPause;
    private View dot;
    private TextView[] chips;
    private final Handler h = new Handler(Looper.getMainLooper());

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            refresh();
            h.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LogStore.init(this);
        LogStore.installCrashHandler(this);
        LogStore.d("Main", "onCreate");
        setContentView(R.layout.activity_main);
        TaskStore.init(this);
        Prefs.init(this);
        HistoryStore.init(this);

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }

        list = findViewById(R.id.list);
        subtitle = findViewById(R.id.subtitle);
        empty = findViewById(R.id.empty);
        statusText = findViewById(R.id.statusText);
        statusSpeed = findViewById(R.id.statusSpeed);
        btnAllPause = findViewById(R.id.btnAllPause);
        dot = findViewById(R.id.dot);

        chips = new TextView[]{
                findViewById(R.id.chipAll),
                findViewById(R.id.chipRunning),
                findViewById(R.id.chipDone),
                findViewById(R.id.chipPaused)
        };
        for (int i = 0; i < chips.length; i++) {
            final int f = i;
            chips[i].setOnClickListener(v -> {
                adapter.setFilter(f);
                refresh();
            });
        }

        adapter = new TaskAdapter(this);
        list.setAdapter(adapter);

        // 长按进入拖拽排序（仅「全部」筛选下可用）
        list.setOnItemLongClickListener((parent, view, pos, id) -> {
            if (adapter.getFilter() != TaskAdapter.FILTER_ALL) {
                Toast.makeText(this, "切到「全部」后才能拖动排序", Toast.LENGTH_SHORT).show();
                return true;
            }
            adapter.startDrag(pos);
            view.setAlpha(0.55f);
            Toast.makeText(this, "上下拖动调整顺序", Toast.LENGTH_SHORT).show();
            return true;
        });
        list.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_MOVE:
                    if (adapter.isDragging()) {
                        int pos = list.pointToPosition((int) e.getX(), (int) e.getY());
                        if (pos >= 0) adapter.dragTo(pos);
                        return true;
                    }
                    break;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    if (adapter.isDragging()) {
                        adapter.endDrag();
                        return true;
                    }
                    break;
                default:
                    break;
            }
            return false;
        });

        findViewById(R.id.btnAdd).setOnClickListener(v -> showAdd());
        findViewById(R.id.btnSettings).setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));
        list.setOnItemClickListener((p, v, pos, id) -> openDetail(adapter.getItemAt(pos)));
        adapter.setListener(new TaskAdapter.Listener() {
            public void onToggle(Task t) {
                toggle(t);
            }

            public void onOpen(Task t) {
                File f = t.file(TaskStore.downloadDir(MainActivity.this));
                openLocal(MainActivity.this, f);
            }

            public void onDelete(Task t) {
                more(t);
            }
        });
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            more(adapter.getItemAt(pos));
            return true;
        });
        btnAllPause.setOnClickListener(v -> pauseAllOrResume());

        bindTabs();
        findViewById(R.id.btnOpenDir).setOnClickListener(v -> {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(SimpleFileProvider.uriFor(this, TaskStore.downloadDir(this)), "resource/folder");
                startActivity(i);
            } catch (Throwable e) {
                Toast.makeText(this, "下载目录：" + TaskStore.downloadDir(this).getAbsolutePath(),
                        Toast.LENGTH_LONG).show();
            }
        });
        findViewById(R.id.btnClearHistory).setOnClickListener(v -> {
            if (HistoryStore.all().isEmpty()) {
                Toast.makeText(this, "还没有记录", Toast.LENGTH_SHORT).show();
                return;
            }
            new AlertDialog.Builder(this)
                    .setTitle("清空下载记录")
                    .setMessage("只清记录，不删已下载的文件。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("清空", (d, w) -> {
                        HistoryStore.clear();
                        refreshHistory();
                    }).show();
        });
        findViewById(R.id.mineSettings).setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));
        findViewById(R.id.mineLog).setOnClickListener(x -> startActivity(new android.content.Intent(this, LogActivity.class)));
        findViewById(R.id.mineAbout).setOnClickListener(v ->
                startActivity(new Intent(this, AboutActivity.class)));

        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    // ================================================================ 底部导航

    private View[] pages;
    private TextView[] tabs;
    private int page;

    private void bindTabs() {
        pages = new View[]{findViewById(R.id.pageDownloads), findViewById(R.id.pageBrowse),
                findViewById(R.id.pageHistory), findViewById(R.id.pageMine)};
        tabs = new TextView[]{(TextView) findViewById(R.id.tabDownloads),
                (TextView) findViewById(R.id.tabBrowse),
                (TextView) findViewById(R.id.tabHistory),
                (TextView) findViewById(R.id.tabMine)};
        for (int i = 0; i < tabs.length; i++) {
            final int idx = i;
            tabs[i].setOnClickListener(v -> switchPage(idx));
        }
        switchPage(0);
    }

    private void switchPage(int i) {
        if (pages == null) return;
        page = i;
        for (int k = 0; k < pages.length; k++) {
            pages[k].setVisibility(k == i ? View.VISIBLE : View.GONE);
            tabs[k].setTextColor(getColor(k == i ? R.color.accent : R.color.fg_dim));
        }
        ((TextView) findViewById(R.id.title)).setText(
                i == 0 ? getString(R.string.app_name) : i == 1 ? "浏览" : i == 2 ? "记录" : "我的");
        if (i == 0) refresh();
        else if (i == 1) refreshFiles();
        else if (i == 2) refreshHistory();
        else refreshMine();
    }

    @Override
    public void onBackPressed() {
        if (page != 0) {
            switchPage(0);
            return;
        }
        super.onBackPressed();
    }

    // ---------------------------------------------------------------- 浏览

    private final java.util.List<File> files = new ArrayList<>();

    private void refreshFiles() {
        File dir = TaskStore.downloadDir(this);
        File[] arr = dir.listFiles();
        files.clear();
        if (arr != null) {
            for (File f : arr) if (f.isFile()) files.add(f);
            files.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        }
        long total = 0;
        for (File f : files) total += f.length();
        ((TextView) findViewById(R.id.browseInfo)).setText(
                "下载目录 · " + files.size() + " 个文件 · " + Util.human(total));

        ListView lv = findViewById(R.id.fileList);
        if (lv.getAdapter() == null) {
            lv.setAdapter(new BaseAdapter() {
                @Override
                public int getCount() {
                    return files.size();
                }

                @Override
                public Object getItem(int i) {
                    return files.get(i);
                }

                @Override
                public long getItemId(int i) {
                    return i;
                }

                @Override
                public View getView(int i, View v, ViewGroup parent) {
                    if (v == null)
                        v = getLayoutInflater().inflate(R.layout.item_file, parent, false);
                    File f = files.get(i);
                    ((TextView) v.findViewById(R.id.fName)).setText(f.getName());
                    ((TextView) v.findViewById(R.id.fMeta)).setText(Util.human(f.length())
                            + " · " + new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US)
                            .format(new java.util.Date(f.lastModified())));
                    return v;
                }
            });
            lv.setOnItemClickListener((p, v, pos, id) -> {
                if (pos >= 0 && pos < files.size()) openLocal(MainActivity.this, files.get(pos));
            });
            lv.setOnItemLongClickListener((p, v, pos, id) -> {
                if (pos < 0 || pos >= files.size()) return true;
                File f = files.get(pos);
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("删除文件")
                        .setMessage(f.getName() + "\n" + Util.human(f.length()))
                        .setNegativeButton("取消", null)
                        .setPositiveButton("删除", (d, w) -> {
                            if (f.delete()) {
                                HistoryStore.add("（已删除）" + f.getName(), 0, "删除", "");
                                refreshFiles();
                            } else {
                                Toast.makeText(MainActivity.this, "删除失败", Toast.LENGTH_SHORT).show();
                            }
                        }).show();
                return true;
            });
        }
        ((BaseAdapter) lv.getAdapter()).notifyDataSetChanged();
        findViewById(R.id.browseEmpty).setVisibility(files.isEmpty() ? View.VISIBLE : View.GONE);
        lv.setVisibility(files.isEmpty() ? View.GONE : View.VISIBLE);
    }

    // ---------------------------------------------------------------- 记录

    private final java.util.List<HistoryStore.Item> his = new ArrayList<>();

    private void refreshHistory() {
        his.clear();
        his.addAll(HistoryStore.all());
        long total = 0;
        for (HistoryStore.Item it : his) total += it.size;
        ((TextView) findViewById(R.id.historyInfo)).setText("共 " + his.size() + " 条 · 累计 " + Util.human(total));

        ListView lv = findViewById(R.id.historyList);
        if (lv.getAdapter() == null) {
            lv.setAdapter(new BaseAdapter() {
                @Override
                public int getCount() {
                    return his.size();
                }

                @Override
                public Object getItem(int i) {
                    return his.get(i);
                }

                @Override
                public long getItemId(int i) {
                    return i;
                }

                @Override
                public View getView(int i, View v, ViewGroup parent) {
                    if (v == null)
                        v = getLayoutInflater().inflate(R.layout.item_history, parent, false);
                    HistoryStore.Item it = his.get(i);
                    ((TextView) v.findViewById(R.id.hName)).setText(it.name);
                    String src = it.source == null || it.source.isEmpty() ? "直链" : it.source;
                    ((TextView) v.findViewById(R.id.hMeta)).setText(Util.human(it.size) + " · " + src);
                    ((TextView) v.findViewById(R.id.hTime)).setText(HistoryStore.when(it.time));
                    return v;
                }
            });
            lv.setOnItemClickListener((p, v, pos, id) -> {
                if (pos < 0 || pos >= his.size()) return;
                String path = his.get(pos).path;
                if (path != null && !path.isEmpty()) {
                    File f = new File(path);
                    if (f.exists()) {
                        openLocal(MainActivity.this, f);
                        return;
                    }
                }
                Toast.makeText(MainActivity.this, "文件已不在了", Toast.LENGTH_SHORT).show();
            });
            lv.setOnItemLongClickListener((p, v, pos, id) -> {
                if (pos < 0 || pos >= his.size()) return true;
                HistoryStore.Item it = his.get(pos);
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("删除这条记录")
                        .setMessage(it.name)
                        .setNegativeButton("取消", null)
                        .setPositiveButton("删除", (d, w) -> {
                            HistoryStore.remove(it);
                            refreshHistory();
                        }).show();
                return true;
            });
        }
        ((BaseAdapter) lv.getAdapter()).notifyDataSetChanged();
        findViewById(R.id.historyEmpty).setVisibility(his.isEmpty() ? View.VISIBLE : View.GONE);
        lv.setVisibility(his.isEmpty() ? View.GONE : View.VISIBLE);
    }

    // ---------------------------------------------------------------- 我的

    private void refreshMine() {
        int done = 0;
        long total = 0;
        for (HistoryStore.Item it : HistoryStore.all()) {
            done++;
            total += it.size;
        }
        ((TextView) findViewById(R.id.mineStat)).setText(
                "下载目录\n" + TaskStore.downloadDir(this).getAbsolutePath()
                        + "\n\n已完成 " + done + " 个任务 · 累计 " + Util.human(total));
    }

    private void refresh() {
        List<Task> all = TaskStore.all();
        int run = 0;
        long speed = 0, remain = 0;
        for (Task t : all) {
            if (t.state == Task.RUNNING) {
                run++;
                speed += t.speed;
                if (t.total > 0) remain += Math.max(0, t.total - t.done());
            }
        }

        // 状态条
        if (run > 0) {
            StringBuilder sb = new StringBuilder();
            if (speed > 0 && remain > 0) {
                long sec = remain / Math.max(1, speed);
                sb.append("剩余 ").append(Util.duration(sec));
            } else {
                sb.append("正在连接…");
            }
            statusText.setText(run + " 个任务下载中");
            statusSpeed.setText("· " + Util.human(speed) + "/s · " + sb);
            dot.setBackgroundResource(R.drawable.bg_dot);
            btnAllPause.setText("全部暂停");
        } else {
            statusText.setText(all.isEmpty() ? "空闲" : "没有进行中的任务");
            statusSpeed.setText(all.isEmpty() ? "点右上角 ＋ 新建下载" : "点任务卡继续或长按管理");
            btnAllPause.setText("全部开始");
        }

        // 剩余空间
        subtitle.setText("剩余空间 " + freeSpace());

        // 筛选项
        int nAll = all.size(), nRun = 0, nDone = 0, nPause = 0;
        for (Task t : all) {
            if (t.state == Task.RUNNING || t.state == Task.QUEUED) nRun++;
            else if (t.state == Task.DONE) nDone++;
            else nPause++;
        }
        chips[0].setText("全部 " + nAll);
        chips[1].setText("下载中 " + nRun);
        chips[2].setText("已完成 " + nDone);
        chips[3].setText("已暂停 " + nPause);
        for (int i = 0; i < chips.length; i++) {
            boolean sel = i == adapter.getFilter();
            chips[i].setTextColor(getColor(sel ? R.color.on_accent : R.color.fg_dim));
            chips[i].setBackgroundResource(sel ? R.drawable.bg_chip_sel : R.drawable.bg_chip);
        }

        adapter.notifyDataSetChanged();
        boolean showEmpty = adapter.getCount() == 0;
        empty.setVisibility(showEmpty ? View.VISIBLE : View.GONE);
        list.setVisibility(showEmpty ? View.GONE : View.VISIBLE);
        empty.setText(adapter.getFilter() == 0
                ? "还没有下载任务\n粘贴一个直链，选好线程数就开始"
                : "这个分类下没有任务");
    }

    private String freeSpace() {
        try {
            File dir = TaskStore.downloadDir(this);
            StatFs sf = new StatFs(dir.getAbsolutePath());
            return Util.human(sf.getAvailableBytes());
        } catch (Throwable e) {
            return "—";
        }
    }

    private void pauseAllOrResume() {
        boolean anyRunning = false;
        for (Task t : TaskStore.all()) {
            if (t.state == Task.RUNNING || t.state == Task.QUEUED) {
                anyRunning = true;
                break;
            }
        }
        for (Task x : TaskStore.all()) {
            if (anyRunning) {
                if (x.state == Task.RUNNING || x.state == Task.QUEUED) {
                    x.pauseFlag = true;
                    x.state = Task.PAUSED;
                }
            } else if (x.state == Task.PAUSED || x.state == Task.ERROR) {
                x.pauseFlag = false;
                x.cancelFlag = false;
                x.state = Task.QUEUED;
            }
        }
        TaskStore.save();
        if (!anyRunning) startService(new Intent(this, DownloadService.class));
        refresh();
    }

    private void showAdd() {
        showAdd(null);
    }

    private void showAdd(String prefill) {
        android.app.Dialog d = new android.app.Dialog(this);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        View v = getLayoutInflater().inflate(R.layout.dialog_new_task, null);
        android.view.Window w = d.getWindow();
        w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
        w.setDimAmount(0.45f);
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.setGravity(android.view.Gravity.BOTTOM);
        w.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        d.setContentView(v);

        EditText url = v.findViewById(R.id.url);
        if (prefill != null && !prefill.isEmpty()) {
            url.setText(prefill);
            final EditText pf = v.findViewById(R.id.pwd);
            if (pf != null) pf.setVisibility(android.view.View.VISIBLE);
            url.setSelection(prefill.length());
        }
        TextView threadVal = v.findViewById(R.id.threadVal);
        android.widget.SeekBar bar = v.findViewById(R.id.threadBar);
        TextView savePath = v.findViewById(R.id.savePath);
        savePath.setText(TaskStore.downloadDir(this).getAbsolutePath().replace("/storage/emulated/0/", ""));

        String clip = clipText();
        if (clip != null && clip.startsWith("http")) url.setText(clip);

        final int[] threads = {Prefs.defaultThreads()};
        bar.setMax(Task.MAX_THREADS - 1);
        bar.setProgress(threads[0] - 1);
        threadVal.setText(String.valueOf(threads[0]));
        bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(android.widget.SeekBar sb, int p, boolean fromUser) {
                threads[0] = p + 1;
                threadVal.setText(String.valueOf(threads[0]));
            }
            public void onStartTrackingTouch(android.widget.SeekBar sb) {}
            public void onStopTrackingTouch(android.widget.SeekBar sb) {}
        });
        v.findViewById(R.id.btnMinus).setOnClickListener(x -> {
            if (threads[0] > 1) {
                threads[0]--;
                bar.setProgress(threads[0] - 1);
            }
        });
        v.findViewById(R.id.btnPlus).setOnClickListener(x -> {
            if (threads[0] < Task.MAX_THREADS) {
                threads[0]++;
                bar.setProgress(threads[0] - 1);
            }
        });
        v.findViewById(R.id.btnPaste).setOnClickListener(x -> {
            String c = clipText();
            if (c != null) url.setText(c);
        });
        TextView hint = v.findViewById(R.id.hint);
        final EditText pwdField = v.findViewById(R.id.pwd);
        url.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void afterTextChanged(android.text.Editable e) {
                        String u = e == null ? "" : e.toString().trim();
                if (u.startsWith("http") && Resolver.isCloudUrl(u)) {
                    hint.setVisibility(View.VISIBLE);
                    hint.setText("识别为 " + Resolver.kindOfUrl(u) + " · 会自动解析成直链");
                } else {
                    hint.setVisibility(View.GONE);
                }
            }
            public void beforeTextChanged(CharSequence c, int a, int b, int d2) {}
            public void onTextChanged(CharSequence c, int a, int b, int d2) {}
        });

        v.findViewById(R.id.btnStart).setOnClickListener(x -> {
            String u = url.getText().toString().trim();
            if (!u.startsWith("http")) {
                Toast.makeText(this, "请填写 http(s) 链接", Toast.LENGTH_SHORT).show();
                return;
            }
            submit(d, u, threads[0], true);
        });
        if (d.getWindow() != null) d.getWindow().setWindowAnimations(R.style.Anim_Sheet);
        d.show();
    }

    private void openDetail(Task t) {
        if (t == null) return;
        Intent i = new Intent(this, TaskDetailActivity.class);
        i.putExtra(TaskDetailActivity.EXTRA_ID, t.id);
        startActivity(i);
    }

    /** 用系统查看器打开已下载的文件；APK 会走安装流程。 */
    public static void openLocal(Activity a, File f) {
        if (f == null || !f.exists()) {
            Toast.makeText(a, "文件不存在", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            android.net.Uri u = SimpleFileProvider.uriFor(a, f);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(u, a.getContentResolver().getType(u));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
        } catch (Throwable e) {
            Toast.makeText(a, "打不开这个文件：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** 处理从别的应用分享 / 打开链接过来的 Intent。 */
    private void handleIntent(Intent in) {
        if (in == null) return;
        String extra = in.getStringExtra("url");
        if (extra != null && !extra.isEmpty()) {
            in.removeExtra("url");
            showAdd(extra);
            return;
        }
        String url = null;
        if (Intent.ACTION_SEND.equals(in.getAction())) {
            CharSequence cs = in.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (cs != null) url = cs.toString().trim();
        } else if (Intent.ACTION_VIEW.equals(in.getAction()) && in.getData() != null) {
            url = in.getData().toString();
        }
        if (url == null) return;
        int sp = url.indexOf(' ');
        if (sp > 0) url = url.substring(0, sp);
        if (!url.startsWith("http")) return;
        addFromUrl(url);
    }

    private void addFromUrl(String url) {
        // 不自动建任务、不自动起下载：统一进「新建下载」弹窗，由用户确认线程与开始
        if (url == null || !url.trim().startsWith("http")) return;
        showAdd(url.trim());
    }

    /** 当前是否在 Wi-Fi 上。 */
    private boolean onWifi() {
        try {
            android.net.ConnectivityManager cm =
                    (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            android.net.NetworkInfo ni = cm.getActiveNetworkInfo();
            return ni != null && ni.getType() == android.net.ConnectivityManager.TYPE_WIFI;
        } catch (Throwable e) {
            return false;
        }
    }

    /** 解析成功后的任务对象。 */
    private Task makeTask(Resolver.Out o, int threads) {
        Task t = new Task(o.url, threads);
        if (o.name != null && !o.name.isEmpty()) {
            t.name = o.name;
            t.fileName = Util.safeName(o.name);
        }
        t.referer = o.referer == null ? "" : o.referer;
        t.cookie = o.cookie == null ? "" : o.cookie;
        t.source = o.kind == null ? "" : o.kind;
        return t;
    }

    /** 提交任务：网盘链接先解析，需要提取码时弹框。 */
    private void submit(android.app.Dialog d, String url, int threads, boolean closeOnDone) {
        String pwd = pwdOf(d);
        if (Prefs.wifiOnly() && !onWifi()) {
            Toast.makeText(this, "已开启「仅 Wi-Fi」，连上 Wi-Fi 后自动开始", Toast.LENGTH_SHORT).show();
        }
        boolean cloud = Resolver.isCloudUrl(url);
        Toast.makeText(this, cloud ? "正在解析 " + Resolver.kindOfUrl(url) + "…" : "正在检查链接…",
                Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                Resolver.Out o = Resolver.resolve(this, url, pwd);
                java.util.List<ZipList.Entry> zip = ZipList.list(o);
                runOnUiThread(() -> {
                    if (zip != null && zip.size() > 1) {
                        showZipPicker(o, zip, threads, closeOnDone ? d : null);
                        return;
                    }
                    TaskStore.add(makeTask(o, threads));
                    startService(new Intent(this, DownloadService.class));
                    if (closeOnDone) d.dismiss();
                    refresh();
                });
            } catch (Throwable e) {
                final String pp = pwd;
                runOnUiThread(() -> handleResolveError(url, pp, e, d, threads));
            }
        }).start();
    }

    /** 压缩包含多个文件时，弹出可多选的清单；选中后按条目创建下载任务。 */
    private void showZipPicker(Resolver.Out o, java.util.List<ZipList.Entry> entries, int threads,
                               android.app.Dialog sheet) {
        final boolean[] checked = new boolean[entries.size()];
        final CharSequence[] items = new CharSequence[entries.size()];
        for (int i = 0; i < entries.size(); i++) {
            ZipList.Entry e = entries.get(i);
            String size = e.encrypted() ? "已加密" : Util.human(e.rawSize);
            items[i] = e.name + "\n" + size;
        }
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(this)
                .setTitle("压缩包里有 " + entries.size() + " 个文件，选择要下载的")
                .setMultiChoiceItems(items, checked, (dd, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("下载所选", null)
                .setNeutralButton("全选", null)
                .setNegativeButton("只下整个压缩包", null);
        final android.app.AlertDialog dlg = b.create();
        dlg.show();
        dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int n = 0;
            for (boolean c : checked) if (c) n++;
            if (n == 0) {
                Toast.makeText(this, "请先勾选要下载的文件", Toast.LENGTH_SHORT).show();
                return;
            }
            addZipEntries(o, entries, checked, threads);
            if (sheet != null) sheet.dismiss();
            dlg.dismiss();
        });
        final boolean[] allOn = {false};
        dlg.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            allOn[0] = !allOn[0];
            for (int i = 0; i < checked.length; i++) {
                checked[i] = allOn[0];
                dlg.getListView().setItemChecked(i, allOn[0]);
            }
            ((android.widget.Button) v).setText(allOn[0] ? "清空" : "全选");
        });
        dlg.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
            TaskStore.add(makeTask(o, threads));
            startService(new Intent(this, DownloadService.class));
            if (sheet != null) sheet.dismiss();
            dlg.dismiss();
            refresh();
        });
    }

    private void addZipEntries(Resolver.Out o, java.util.List<ZipList.Entry> entries,
                               boolean[] checked, int threads) {
        File dir = TaskStore.downloadDir(this);
        java.util.Set<String> used = new java.util.HashSet<>();
        for (Task x : TaskStore.all()) if (x.fileName != null) used.add(x.fileName);
        int added = 0;
        for (int i = 0; i < entries.size(); i++) {
            if (!checked[i]) continue;
            ZipList.Entry e = entries.get(i);
            if (e.encrypted()) {
                Toast.makeText(this, "跳过加密文件：" + e.name, Toast.LENGTH_SHORT).show();
                continue;
            }
            Task t = makeTask(o, threads);
            String base = e.name;
            int slash = base.lastIndexOf('/');
            if (slash >= 0) base = base.substring(slash + 1);
            if (base.isEmpty()) base = "file";
            String fn = Util.safeName(base);
            if (fn.isEmpty()) fn = "file";
            if (used.contains(fn) || new File(dir, fn).exists()) {
                fn = Util.safeName(e.name.replace('/', '_'));
                int k = 2;
                String stem = fn;
                while (used.contains(fn) || new File(dir, fn).exists()) fn = k++ + "_" + stem;
            }
            used.add(fn);
            t.name = base;
            t.fileName = fn;
            t.zipEntry = e.name;
            t.zipMethod = e.method;
            t.zipCrc = e.crc;
            t.zipSize = e.compSize;
            t.zipRawSize = e.rawSize;
            t.zipOffset = e.localOffset;
            TaskStore.add(t);
            added++;
        }
        if (added > 0) startService(new Intent(this, DownloadService.class));
        Toast.makeText(this, added > 0 ? "已添加 " + added + " 个下载" : "没有可下载的文件",
                Toast.LENGTH_SHORT).show();
        refresh();
    }

    private String pwdOf(android.app.Dialog d) {
        try {
            EditText et = d.findViewById(R.id.pwd);
            return et == null ? "" : et.getText().toString().trim();
        } catch (Throwable t) {
            return "";
        }
    }

    /** 解析失败：按原因给不同处理。 */
    private void handleResolveError(String url, String pwd, Throwable e, android.app.Dialog sheet, int threads) {
        if (!(e instanceof Resolver.Err)) {
            Toast.makeText(this, "解析失败：" + e, Toast.LENGTH_LONG).show();
            return;
        }
        Resolver.Err err = (Resolver.Err) e;
        LogStore.e("Resolve", "kind=" + err.kind + " url=" + url + " msg=" + err.getMessage());
        LogStore.e("Resolve", "kind=" + err.kind + " url=" + url + " msg=" + err.getMessage());
        if (Resolver.isLanzou(url) && err.kind != Resolver.Err.NEED_PWD) {
            pendingThreads = threads;
            pendingSheet = sheet;
            Toast.makeText(this, "蓝奏云需要浏览器校验，正在解析…", Toast.LENGTH_SHORT).show();
            pendingPwd = pwd == null ? "" : pwd;
            startActivityForResult(new Intent(this, LanzouWebActivity.class)
                    .putExtra("url", url).putExtra("pwd", pendingPwd), LANZOU_WEB);
            return;
        }
        if (err.kind == Resolver.Err.NEED_PWD) {
            EditText et = new EditText(this);
            et.setHint("提取码 / 密码");
            new android.app.AlertDialog.Builder(this)
                    .setTitle(Resolver.kindOfUrl(url) + " 需要提取码")
                    .setView(et)
                    .setNegativeButton("取消", null)
                    .setPositiveButton("确定", (dd, w) -> {
                        String p2 = et.getText().toString().trim();
                        new Thread(() -> {
                            try {
                                Resolver.Out o = Resolver.resolve(this, url, p2);
                                java.util.List<ZipList.Entry> zip = ZipList.list(o);
                                runOnUiThread(() -> {
                                    if (zip != null && zip.size() > 1) {
                                        showZipPicker(o, zip, threads, sheet);
                                        return;
                                    }
                                    TaskStore.add(makeTask(o, threads));
                                    startService(new Intent(this, DownloadService.class));
                                    if (sheet != null) sheet.dismiss();
                                    refresh();
                                });
                            } catch (Throwable e2) {
                                runOnUiThread(() -> Toast.makeText(this,
                                        e2.getMessage(), Toast.LENGTH_LONG).show());
                            }
                        }).start();
                    })
                    .show();
            return;
        }
        if (err.kind == Resolver.Err.NEED_SERVICE || err.kind == Resolver.Err.NEED_LOGIN) {
            new android.app.AlertDialog.Builder(this)
                    .setTitle(err.kind == Resolver.Err.NEED_LOGIN ? "需要登录态" : "需要解析服务")
                    .setMessage(err.getMessage())
                    .setNegativeButton("取消", null)
                    .setPositiveButton("去设置", (dd, w) -> startActivity(
                            new Intent(this, SettingsActivity.class)))
                    .show();
            return;
        }
        if (err.kind == Resolver.Err.QUOTA) {
            new android.app.AlertDialog.Builder(this)
                    .setTitle("分享方没有下载额度")
                    .setMessage(err.getMessage()
                            + "\n\n这个限制在分享方那边，客户端绕不过去。可以：\n"
                            + "1. 把文件转存到你自己的 123 云盘，再从「我的」里分享给自己；\n"
                            + "2. 换个分享链接；\n"
                            + "3. 过一段时间再试。")
                    .setPositiveButton("知道了", null)
                    .show();
            return;
        }
        Toast.makeText(this, err.getMessage(), Toast.LENGTH_LONG).show();
    }

    private String clipText() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            ClipData c = cm.getPrimaryClip();
            if (c != null && c.getItemCount() > 0) {
                CharSequence s = c.getItemAt(0).coerceToText(this);
                return s == null ? null : s.toString().trim();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private void toggle(Task t) {
        if (t == null) return;
        if (t.state == Task.RUNNING) {
            t.pauseFlag = true;
            t.state = Task.PAUSED;
            TaskStore.save();
        } else if (t.state == Task.PAUSED || t.state == Task.ERROR || t.state == Task.QUEUED) {
            t.pauseFlag = false;
            t.cancelFlag = false;
            t.state = Task.QUEUED;
            TaskStore.save();
            startService(new Intent(this, DownloadService.class));
        } else if (t.state == Task.DONE) {
            openLocal(this, t.file(TaskStore.downloadDir(this)));
        }
        refresh();
    }

    private void more(Task t) {
        if (t == null) return;
        String[] items = {"取消并删除", "复制链接"};
        new AlertDialog.Builder(this).setItems(items, (d, w) -> {
            if (w == 0) {
                new AlertDialog.Builder(this)
                        .setTitle("删除任务")
                        .setMessage(t.name + "\n记录和已下载的文件都会删掉")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("删除", (d2, w2) -> deleteTask(t))
                        .show();
            } else {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("url", t.url));
                Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show();
            }
        }).show();
    }

    /** 真正删掉：停掉/取消任务、移出任务列表、删文件与压缩包临时文件。 */
    private void deleteTask(Task t) {
        t.cancelFlag = true;
        t.pauseFlag = true;
        if (t.state == Task.QUEUED || t.state == Task.RUNNING) t.state = Task.CANCELLED;
        TaskStore.remove(t);
        File dir = TaskStore.downloadDir(this);
        File f = t.file(dir);
        if (f.exists()) f.delete();
        new File(dir, t.id + ".zpart").delete();
        new File(dir, t.id + ".ztmp").delete();
        refresh();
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

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != LANZOU_WEB) return;
        if (res == RESULT_OK && data != null && data.getStringExtra("url") != null) {
            final String direct = data.getStringExtra("url");
            final int th = pendingThreads;
            final android.app.Dialog sheet = pendingSheet;
            Toast.makeText(this, "已解析到直链，正在检查文件…", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                Resolver.Out o = new Resolver.Out();
                o.url = direct;
                o.kind = "蓝奏云";
                java.util.List<ZipList.Entry> zip = ZipList.list(o);
                runOnUiThread(() -> {
                    if (zip != null && zip.size() > 1) {
                        showZipPicker(o, zip, th, sheet);
                        return;
                    }
                    TaskStore.add(new Task(direct, th));
                    startService(new Intent(this, DownloadService.class));
                    if (sheet != null) sheet.dismiss();
                    refresh();
                });
            }).start();
        } else {
            String err = data != null ? data.getStringExtra("err") : null;
            new android.app.AlertDialog.Builder(this)
                    .setTitle("蓝奏云解析失败")
                    .setMessage(err == null ? "没有拿到直链，请稍后重试" : err)
                    .setPositiveButton("知道了", null)
                    .show();
        }
    }
}
