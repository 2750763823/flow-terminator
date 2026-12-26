package cn.paperfly.mtdl;

import android.content.Context;
import android.content.SharedPreferences;

/** 全局设置：并发数、默认线程数、仅 Wi-Fi、完成后动作。 */
public class Prefs {

    private static SharedPreferences sp;

    public static void init(Context c) {
        sp = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    private static SharedPreferences s() {
        return sp;
    }

    public static int maxTasks() {
        return s() == null ? 1 : s().getInt("max_tasks", 1);
    }

    public static void setMaxTasks(int v) {
        s().edit().putInt("max_tasks", Math.max(1, Math.min(4, v))).apply();
    }

    public static int defaultThreads() {
        return s() == null ? Task.MAX_THREADS : s().getInt("threads", Task.MAX_THREADS);
    }

    public static void setDefaultThreads(int v) {
        s().edit().putInt("threads", Math.max(1, Math.min(Task.MAX_THREADS, v))).apply();
    }

    /** 外观：0 跟随系统，1 白天，2 黑夜。 */
    public static int theme() {
        return s() == null ? 0 : s().getInt("theme", 0);
    }

    public static int themeOf(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("theme", 0);
    }

    public static void setTheme(int v) {
        s().edit().putInt("theme", Math.max(0, Math.min(2, v))).apply();
    }

    /** 是否显示启动画面（默认显示）。 */
    public static boolean splash() {
        return s() == null || s().getBoolean("splash", true);
    }

    public static void setSplash(boolean v) {
        if (s() == null) return;
        s().edit().putBoolean("splash", v).apply();
    }

    public static boolean wifiOnly() {
        return s() != null && s().getBoolean("wifi_only", false);
    }

    public static void setWifiOnly(boolean v) {
        s().edit().putBoolean("wifi_only", v).apply();
    }

    public static boolean autoInstall() {
        return s() != null && s().getBoolean("auto_install", false);
    }

    public static void setAutoInstall(boolean v) {
        s().edit().putBoolean("auto_install", v).apply();
    }

    /** 自定义解析服务地址（为空则只用内置解析）。 */
    public static String resolver() {
        return s() == null ? "" : s().getString("resolver", "");
    }

    public static void setResolver(String v) {
        s().edit().putString("resolver", v == null ? "" : v.trim()).apply();
    }

    /** 解析服务 / 网盘用的 Cookie（可选）。 */
    public static String updateRepo() {
        return s() == null ? "2750763823/flow-terminator" : s().getString("update_repo", "2750763823/flow-terminator");
    }

    public static void setUpdateRepo(String v) {
        s().edit().putString("update_repo", v == null ? "" : v.trim()).apply();
    }

    public static String cookie() {
        return s() == null ? "" : s().getString("cookie", "");
    }

    public static void setCookie(String v) {
        s().edit().putString("cookie", v == null ? "" : v.trim()).apply();
    }

    /** 各网盘的登录态（cookie / token），键：baidu / quark / ali。 */
    public static String token(String service) {
        return s() == null ? "" : s().getString("tok_" + service, "");
    }

    public static void setToken(String service, String v) {
        s().edit().putString("tok_" + service, v == null ? "" : v.trim()).apply();
    }

    /** 最近一次从远端拿到的更新日志（离线时兜底显示）。 */
    public static String notes() {
        return s() == null ? "" : s().getString("notes", "");
    }

    public static void setNotes(String v) {
        if (s() != null) s().edit().putString("notes", v == null ? "" : v).apply();
    }

    public static String notesVer() {
        return s() == null ? "" : s().getString("notes_ver", "");
    }

    public static void setNotesVer(String v) {
        if (s() != null) s().edit().putString("notes_ver", v == null ? "" : v).apply();
    }

    public static String pan123Cookie() {
        return sp.getString("pan123_cookie", "");
    }

    public static void setPan123Cookie(String v) {
        sp.edit().putString("pan123_cookie", v == null ? "" : v).apply();
    }
}
