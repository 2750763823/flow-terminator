package cn.paperfly.mtdl;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 任务列表：内存里一份，落盘一份（tasks.json），进程被杀也不丢。 */
public class TaskStore {

    private static final List<Task> TASKS = new ArrayList<>();
    private static File store;

    public static File downloadDir(Context c) {
        File d = c.getExternalFilesDir("downloads");
        if (d == null) d = new File(c.getFilesDir(), "downloads");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public static void init(Context c) {
        store = new File(c.getFilesDir(), "tasks.json");
        if (!TASKS.isEmpty()) return;
        try {
            if (!store.exists()) return;
            byte[] buf = new byte[(int) store.length()];
            FileInputStream in = new FileInputStream(store);
            int n = in.read(buf);
            in.close();
            JSONArray arr = new JSONArray(new String(buf, 0, Math.max(n, 0), StandardCharsets.UTF_8));
            for (int i = 0; i < arr.length(); i++) TASKS.add(Task.fromJson(arr.getJSONObject(i)));
        } catch (Exception ignored) {
        }
    }

    public static List<Task> all() {
        return TASKS;
    }

    public static Task find(String id) {
        for (Task t : TASKS) if (t.id.equals(id)) return t;
        return null;
    }

    public static synchronized void add(Task t) {
        TASKS.add(0, t);
        save();
    }

    public static synchronized void remove(Task t) {
        TASKS.remove(t);
        save();
    }

    /** 按给定顺序重排（拖拽排序用）。 */
    public static void reorder(List<Task> order) {
        if (order == null || order.isEmpty()) return;
        List<Task> rest = new ArrayList<>(TASKS);
        rest.removeAll(order);
        TASKS.clear();
        TASKS.addAll(order);
        TASKS.addAll(rest);
        save();
    }

    public static synchronized void save() {
        if (store == null) return;
        try {
            JSONArray arr = new JSONArray();
            for (Task t : TASKS) arr.put(t.toJson());
            FileOutputStream out = new FileOutputStream(store);
            out.write(arr.toString().getBytes(StandardCharsets.UTF_8));
            out.close();
        } catch (Exception ignored) {
        }
    }
}
