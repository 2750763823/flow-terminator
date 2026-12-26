package cn.paperfly.mtdl;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 通过 HTTP Range 请求读取远端 zip 的中央目录，列出压缩包里的文件。
 * 只读文件末尾一小段，不下载整个压缩包。
 */
public class ZipList {

    private static final String UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/129.0 Mobile Safari/537.36";

    public static class Entry {
        public String name;
        public int method;
        public int flags;
        public long crc;
        public long compSize;
        public long rawSize;
        public long localOffset;

        public boolean encrypted() {
            return (flags & 1) != 0;
        }
    }

    /** 名字/链接像不像 zip。 */
    private static boolean looksZip(Resolver.Out o) {
        String n = o.name == null ? "" : o.name.toLowerCase();
        String u = o.url == null ? "" : o.url.toLowerCase();
        if (n.endsWith(".zip")) return true;
        if (u.contains(".zip?")) return true;
        if (u.endsWith(".zip")) return true;
        if (u.contains(".zip/")) return true;
        // 部分链接把文件名放在 fn= 参数里
        int i = u.indexOf("fn=");
        if (i >= 0) {
            String v = u.substring(i + 3);
            int a = v.indexOf('&');
            if (a >= 0) v = v.substring(0, a);
            if (v.endsWith(".zip")) return true;
        }
        return false;
    }

    /**
     * 不是 zip、服务器不支持 Range、解析失败或文件数 ≤ 1 时返回 null。
     */
    public static List<Entry> list(Resolver.Out o) {
        try {
            if (o == null || o.url == null) return null;
            if (!looksZip(o)) return null;

            long[] totalBox = new long[1];
            byte[] head = fetch(o, 0, 3, totalBox);
            if (head == null || head.length < 4) return null;
            if (!(head[0] == 'P' && head[1] == 'K' && (head[2] == 3 || head[2] == 5 || head[2] == 7))) return null;

            long total = totalBox[0];
            if (total < 22) return null;

            long tailLen = Math.min(total, 65536 + 22);
            byte[] tail = fetch(o, total - tailLen, total - 1, null);
            if (tail == null) return null;

            int eocd = -1;
            for (int i = tail.length - 22; i >= 0; i--) {
                if (u16(tail, i) == 0x4b50 && u16(tail, i + 2) == 0x0605) {
                    eocd = i;
                    break;
                }
            }
            if (eocd < 0) return null;

            int totalEntries = u16(tail, eocd + 10);
            long cdSize = u32(tail, eocd + 12);
            long cdOff = u32(tail, eocd + 16);
            if (totalEntries == 0xFFFF || cdSize == 0xFFFFFFFFL || cdOff == 0xFFFFFFFFL) {
                int loc = eocd - 20;
                if (loc >= 0 && u32(tail, loc) == 0x07064b50) {
                    long z64Off = u64(tail, loc + 8);
                    byte[] z = fetch(o, z64Off, z64Off + 55, null);
                    if (z != null && z.length == 56 && u32(z, 0) == 0x06064b50) {
                        cdSize = u64(z, 40);
                        cdOff = u64(z, 48);
                    }
                }
            }
            if (cdSize <= 0 || cdSize > 64L * 1024 * 1024) return null;

            byte[] cd = fetch(o, cdOff, cdOff + cdSize - 1, null);
            if (cd == null) return null;

            List<Entry> out = new ArrayList<>();
            int p = 0;
            while (p + 46 <= cd.length && u32(cd, p) == 0x02014b50) {
                Entry e = new Entry();
                e.flags = u16(cd, p + 8);
                e.method = u16(cd, p + 10);
                e.crc = u32(cd, p + 16);
                e.compSize = u32(cd, p + 20);
                e.rawSize = u32(cd, p + 24);
                int nameLen = u16(cd, p + 28);
                int extraLen = u16(cd, p + 30);
                int commentLen = u16(cd, p + 32);
                e.localOffset = u32(cd, p + 42);
                int nameStart = p + 46;
                if (nameStart + nameLen > cd.length) break;
                e.name = new String(cd, nameStart, nameLen, StandardCharsets.UTF_8).replace('\\', '/');

                // Zip64 扩展字段
                int ep = nameStart + nameLen;
                int eend = Math.min(cd.length, ep + extraLen);
                while (ep + 4 <= eend) {
                    int id = u16(cd, ep);
                    int sz = u16(cd, ep + 2);
                    int dp = ep + 4;
                    if (id == 0x0001) {
                        int q = dp;
                        if (e.rawSize == 0xFFFFFFFFL && q + 8 <= dp + sz) { e.rawSize = u64(cd, q); q += 8; }
                        if (e.compSize == 0xFFFFFFFFL && q + 8 <= dp + sz) { e.compSize = u64(cd, q); q += 8; }
                        if (e.localOffset == 0xFFFFFFFFL && q + 8 <= dp + sz) { e.localOffset = u64(cd, q); q += 8; }
                    }
                    ep += 4 + sz;
                }
                p = nameStart + nameLen + extraLen + commentLen;

                if (e.name.endsWith("/")) continue;                 // 目录
                if (e.name.startsWith("__MACOSX/")) continue;       // macOS 元数据
                if (e.name.isEmpty()) continue;
                out.add(e);
            }
            if (out.size() <= 1) return null;
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 取 [start, end] 的字节（含端点）；服务器不支持 Range 或返回异常时返回 null。 */
    private static byte[] fetch(Resolver.Out o, long start, long end, long[] totalOut) throws IOException {
        if (end < start) return new byte[0];
        HttpURLConnection c = (HttpURLConnection) new URL(o.url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept-Encoding", "identity");
        c.setRequestProperty("Range", "bytes=" + start + "-" + end);
        if (o.referer != null && !o.referer.isEmpty()) c.setRequestProperty("Referer", o.referer);
        if (o.cookie != null && !o.cookie.isEmpty()) c.setRequestProperty("Cookie", o.cookie);
        c.setInstanceFollowRedirects(true);
        try {
            int code = c.getResponseCode();
            if (code != 206) return null;
            String cr = c.getHeaderField("Content-Range");
            if (cr == null || !cr.contains("/")) return null;
            if (totalOut != null) {
                try {
                    totalOut[0] = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim());
                } catch (Exception e) {
                    totalOut[0] = -1;
                }
            }
            long len = end - start + 1;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[64 * 1024];
            long got = 0;
            while (got < len) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, len - got));
                if (n <= 0) break;
                bos.write(buf, 0, n);
                got += n;
            }
            in.close();
            if (got < len) return null;
            return bos.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    private static int u16(byte[] b, int i) {
        return (b[i] & 0xff) | ((b[i + 1] & 0xff) << 8);
    }

    private static long u32(byte[] b, int i) {
        return (b[i] & 0xffL) | ((b[i + 1] & 0xffL) << 8) | ((b[i + 2] & 0xffL) << 16) | ((b[i + 3] & 0xffL) << 24);
    }

    private static long u64(byte[] b, int i) {
        long v = 0;
        for (int k = 7; k >= 0; k--) v = (v << 8) | (b[i + k] & 0xffL);
        return v;
    }
}
