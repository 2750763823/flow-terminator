package cn.paperfly.mtdl;

import java.util.Locale;

public class Util {
    public static String human(long b) {
        if (b < 0) return "?";
        if (b < 1024) return b + "B";
        double k = b / 1024.0;
        if (k < 1024) return String.format(Locale.US, "%.0fKB", k);
        double m = k / 1024;
        if (m < 1024) return String.format(Locale.US, "%.1fMB", m);
        return String.format(Locale.US, "%.2fGB", m / 1024);
    }

    public static String duration(long sec) {
        if (sec < 60) return sec + " 秒";
        if (sec < 3600) return (sec / 60) + " 分 " + (sec % 60) + " 秒";
        return (sec / 3600) + " 小时 " + ((sec % 3600) / 60) + " 分";
    }

    public static String pct(Task t) {
        return String.format(Locale.US, "%.1f%%", t.percent() / 10.0);
    }

    /** 把建议文件名清洗成可落盘的名字。 */
    public static String safeName(String name) {
        if (name == null) return "";
        String n = name.replaceAll("[\\\\/:*?\"<>|\r\n\t]", "_").trim();
        if (n.isEmpty()) return "";
        if (n.length() > 120) n = n.substring(n.length() - 120);
        return n;
    }
}
