package cn.paperfly.mtdl;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 下载记录：成一条落一条，和任务列表分开（任务被删了记录还在）。 */
public class HistoryStore {

    /** 一条记录。 */
    public static class Item {
        public String name = "";
        public long size;
        public long time;
        public String source = "";
        public String path = "";
    }

    private static final List<Item> ITEMS = new ArrayList<>();
    private static File store;
    private static final int MAX = 300;

    public static void init(Context c) {
        store = new File(c.getFilesDir(), "history.json");
        if (!ITEMS.isEmpty() || !store.exists()) return;
        try {
            byte[] buf = new byte[(int) store.length()];
            FileInputStream in = new FileInputStream(store);
            int n = in.read(buf);
            in.close();
            JSONArray arr = new JSONArray(new String(buf, 0, Math.max(n, 0), StandardCharsets.UTF_8));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Item it = new Item();
                it.name = o.optString("name");
                it.size = o.optLong("size");
                it.time = o.optLong("time");
                it.source = o.optString("source");
                it.path = o.optString("path");
                ITEMS.add(it);
            }
        } catch (Exception ignored) {
        }
    }

    public static List<Item> all() {
        return new ArrayList<>(ITEMS);
    }

    public static void add(String name, long size, String source, String path) {
        Item it = new Item();
        it.name = name;
        it.size = size;
        it.time = System.currentTimeMillis();
        it.source = source == null ? "" : source;
        it.path = path == null ? "" : path;
        ITEMS.add(0, it);
        while (ITEMS.size() > MAX) ITEMS.remove(ITEMS.size() - 1);
        save();
    }

    public static void remove(Item it) {
        ITEMS.remove(it);
        save();
    }

    public static void clear() {
        ITEMS.clear();
        save();
    }

    /** 「今天 / 昨天 / 12-03」这种短日期。 */
    public static String when(long t) {
        if (t <= 0) return "";
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.US);
        SimpleDateFormat md = new SimpleDateFormat("MM-dd", Locale.US);
        long now = System.currentTimeMillis();
        long day = 24L * 3600 * 1000;
        if (now - t < day && isToday(t)) return "今天 " + hm.format(new Date(t));
        if (isToday(t - day) || (now - t < 2 * day)) return "昨天 " + hm.format(new Date(t));
        return md.format(new Date(t)) + " " + hm.format(new Date(t));
    }

    private static boolean isToday(long t) {
        SimpleDateFormat d = new SimpleDateFormat("yyyyMMdd", Locale.US);
        return d.format(new Date(t)).equals(d.format(new Date()));
    }

    public static synchronized void save() {
        if (store == null) return;
        try {
            JSONArray arr = new JSONArray();
            for (Item it : ITEMS) {
                JSONObject o = new JSONObject();
                o.put("name", it.name);
                o.put("size", it.size);
                o.put("time", it.time);
                o.put("source", it.source);
                o.put("path", it.path);
                arr.put(o);
            }
            FileOutputStream out = new FileOutputStream(store);
            out.write(arr.toString().getBytes(StandardCharsets.UTF_8));
            out.close();
        } catch (Exception ignored) {
        }
    }
}
