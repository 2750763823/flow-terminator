package cn.paperfly.mtdl;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class TaskAdapter extends BaseAdapter {

    public interface Listener {
        void onToggle(Task t);

        void onOpen(Task t);

        void onDelete(Task t);
    }

    private Listener listener;

    public void setListener(Listener l) {
        listener = l;
    }

    public static final int FILTER_ALL = 0;
    public static final int FILTER_RUNNING = 1;
    public static final int FILTER_DONE = 2;
    public static final int FILTER_PAUSED = 3;

    private final Context ctx;
    private final List<Task> shown = new ArrayList<>();
    private int filter = FILTER_ALL;

    public TaskAdapter(Context c) {
        ctx = c;
        rebuild();
    }

    public void setFilter(int f) {
        filter = f;
        rebuild();
        notifyDataSetChanged();
    }

    public int getFilter() {
        return filter;
    }

    private void rebuild() {
        shown.clear();
        for (Task t : TaskStore.all()) {
            switch (filter) {
                case FILTER_RUNNING:
                    if (t.state == Task.RUNNING || t.state == Task.QUEUED) shown.add(t);
                    break;
                case FILTER_DONE:
                    if (t.state == Task.DONE) shown.add(t);
                    break;
                case FILTER_PAUSED:
                    if (t.state == Task.PAUSED || t.state == Task.ERROR) shown.add(t);
                    break;
                default:
                    shown.add(t);
            }
        }
    }

    public Task getItemAt(int i) {
        rebuild();
        if (i < 0 || i >= shown.size()) return null;
        return shown.get(i);
    }

    @Override
    public int getCount() {
        rebuild();
        return shown.size();
    }

    @Override
    public Object getItem(int i) {
        return getItemAt(i);
    }

    @Override
    public long getItemId(int i) {
        return i;
    }

    // ---- 拖拽排序 ----
    private int dragFrom = -1;

    public boolean isDragging() {
        return dragFrom >= 0;
    }

    public void startDrag(int pos) {
        if (filter != FILTER_ALL) return;
        dragFrom = pos;
    }

    public void dragTo(int pos) {
        if (dragFrom < 0 || pos < 0 || pos >= shown.size() || pos == dragFrom) return;
        Task moved = shown.remove(dragFrom);
        shown.add(pos, moved);
        dragFrom = pos;
        notifyDataSetChanged();
    }

    public void endDrag() {
        if (dragFrom < 0) return;
        dragFrom = -1;
        TaskStore.reorder(new ArrayList<>(shown));
        notifyDataSetChanged();
    }

    public View getView(int pos, View v, ViewGroup parent) {
        if (v == null) {
            v = LayoutInflater.from(ctx).inflate(R.layout.item_task, parent, false);
        }
        rebuild();
        Task t = pos < shown.size() ? shown.get(pos) : null;
        if (t == null) return v;

        TextView name = v.findViewById(R.id.name);
        TextView pct = v.findViewById(R.id.pct);
        ProgressBar bar = v.findViewById(R.id.bar);
        TextView meta = v.findViewById(R.id.meta);
        TextView a1 = v.findViewById(R.id.act1);
        TextView a2 = v.findViewById(R.id.act2);

        name.setText(t.name.isEmpty() ? t.url : t.name);
        pct.setText(Util.pct(t));
        bar.setProgress(t.total > 0 ? (int) (1000L * t.done() / t.total) : 0);
        pct.setTextColor(t.state == Task.DONE ? 0xFF3DDC97 : 0xFF3DDC97);

        String st;
        switch (t.state) {
            case Task.RUNNING: st = "下载中 · " + Util.human(t.speed) + "/s"; break;
            case Task.PAUSED: st = "已暂停"; break;
            case Task.DONE: st = "已完成"; break;
            case Task.ERROR: st = "失败：" + (t.error == null ? "未知错误" : t.error); break;
            case Task.QUEUED: st = "排队中"; break;
            default: st = "已取消"; break;
        }
        String src = t.source == null || t.source.isEmpty() ? "" : " · " + t.source;
        meta.setText(String.format(Locale.US, "%s\n%s / %s%s · %d 线程",
                st, Util.human(t.done()), Util.human(t.total), src, t.threads));

        if (t.state == Task.RUNNING || t.state == Task.QUEUED) a1.setText("暂停");
        else if (t.state == Task.DONE) a1.setText("打开");
        else a1.setText("继续");
        a2.setText(t.state == Task.DONE ? "删除" : "取消");

        final Task ft = t;
        a1.setTag(ft);
        a2.setTag(ft);
        a1.setOnClickListener(x -> {
            if (listener == null) return;
            if (ft.state == Task.DONE) listener.onOpen(ft);
            else listener.onToggle(ft);
        });
        a2.setOnClickListener(x -> {
            if (listener != null) listener.onDelete(ft);
        });
        return v;
    }
}
