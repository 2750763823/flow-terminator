package cn.paperfly.mtdl;

import android.content.Context;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** 轻量日志：写文件 + 内存缓存，供「诊断日志」页查看/复制。 */
public final class LogStore {
    private static final int MAX_LINES = 800;
    private static final LinkedList<String> MEM = new LinkedList<>();
    private static File file;
    private static final SimpleDateFormat F = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US);

    public static synchronized void init(Context c) {
        if (file != null) return;
        try {
            file = new File(c.getFilesDir(), "app.log");
            load();
        } catch (Throwable ignored) {}
    }

    private static void load() {
        if (file == null || !file.exists()) return;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"))) {
            String l;
            while ((l = r.readLine()) != null) { MEM.add(l); if (MEM.size() > MAX_LINES) MEM.removeFirst(); }
        } catch (Throwable ignored) {}
    }

    public static void d(String tag, String msg) { add("I/" + tag, msg); }
    public static void e(String tag, String msg) { add("E/" + tag, msg); }
    public static void t(String tag, Throwable th) {
        StringWriter sw = new StringWriter();
        if (th != null) th.printStackTrace(new PrintWriter(sw));
        add("E/" + tag, sw.toString());
    }

    private static synchronized void add(String tag, String msg) {
        String line = F.format(new Date()) + " " + tag + " " + (msg == null ? "" : msg);
        MEM.add(line);
        while (MEM.size() > MAX_LINES) MEM.removeFirst();
        if (file != null) {
            try (Writer w = new OutputStreamWriter(new FileOutputStream(file, true), "UTF-8")) {
                w.write(line + "\n");
            } catch (Throwable ignored) {}
        }
    }

    public static synchronized String text() {
        StringBuilder sb = new StringBuilder();
        for (String l : MEM) sb.append(l).append('\n');
        return sb.length() == 0 ? "（暂无日志）" : sb.toString();
    }

    public static synchronized void clear() {
        MEM.clear();
        if (file != null) { try { new FileOutputStream(file).close(); } catch (Throwable ignored) {} }
    }

    public static File file() { return file; }

    /** 装全局异常捕获，崩溃也能留痕。 */
    public static void installCrashHandler(final Context c) {
        final Thread.UncaughtExceptionHandler old = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((th, ex) -> {
            t("CRASH", ex);
            if (old != null) old.uncaughtException(th, ex);
        });
    }
}
