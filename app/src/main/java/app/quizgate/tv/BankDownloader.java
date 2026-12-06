package app.quizgate.tv;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 官方题库下载：清单与题库包都放在**在线升级同一个根地址**下（{@link BuildCfg#UPGRADE_BASE}），
 * 不引入第二个出网点。只做三件事：
 * <ol>
 *   <li>GET {base}banks/manifest.json</li>
 *   <li>GET 清单里的 zip 包</li>
 *   <li>校验 sha256、解压、交给 {@link BankStore#installOfficial}</li>
 * </ol>
 *
 * <p>安全边界：
 * <ul>
 *   <li>只接受 http/https，且只拼在升级源下面；清单里的绝对地址也必须是同一 host；</li>
 *   <li>zip 条目只允许 {@code meta.json} 和 {@code q_*.json}，不允许路径分隔符；</li>
 *   <li>解压总量与单包大小都有硬顶，防止配置写错塞满电视存储；</li>
 *   <li>sha256 只防传输损坏，防篡改靠 HTTPS + 升级源本身的控制。</li>
 * </ul>
 */
public final class BankDownloader {
    private static final String TAG = "QuizGate";
    private static final int CONNECT_MS = 8000;
    private static final int READ_MS = 30000;
    private static final long MAX_ZIP = 80L * 1024 * 1024;
    private static final long MAX_RAW = 160L * 1024 * 1024;

    private BankDownloader() {}

    public static final class Entry {
        public String id = "";
        public String name = "";
        public String desc = "";
        public String url = "";
        public String sha256 = "";
        public long bytes = 0L;
        public int count = 0;
    }

    public interface ManifestCb {
        void on(List<Entry> banks, String error);
    }

    public interface Progress {
        void on(long done, long total);
    }

    public interface Done {
        void on(boolean ok, String msg, String bankId, String bankName);
    }

    private static List<Entry> cache;
    private static long cacheAt;

    public static boolean enabled() {
        return BuildCfg.UPGRADE_BASE != null && BuildCfg.UPGRADE_BASE.startsWith("http");
    }

    private static String base() {
        String b = BuildCfg.UPGRADE_BASE;
        if (b == null) return "";
        return b.endsWith("/") ? b : b + "/";
    }

    public static void fetchManifest(boolean force, ManifestCb cb) {
        if (!enabled()) {
            cb.on(null, "未配置在线题库地址");
            return;
        }
        synchronized (BankDownloader.class) {
            if (!force && cache != null && System.currentTimeMillis() - cacheAt < 10 * 60_000L) {
                cb.on(cache, null);
                return;
            }
        }
        new Thread(() -> {
            try {
                String url = base() + "banks/manifest.json";
                JSONObject root = new JSONObject(new String(get(url, 256 * 1024), StandardCharsets.UTF_8));
                JSONArray arr = root.optJSONArray("banks");
                List<Entry> out = new ArrayList<>();
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o == null) continue;
                        Entry e = new Entry();
                        e.id = o.optString("id", "").trim();
                        e.name = o.optString("name", "").trim();
                        e.desc = o.optString("desc", "").trim();
                        e.url = o.optString("url", "").trim();
                        e.sha256 = o.optString("sha256", "").trim().toLowerCase(Locale.US);
                        e.bytes = o.optLong("bytes", 0L);
                        e.count = o.optInt("count", 0);
                        if (!e.id.matches("[a-z0-9][a-z0-9_-]{5,39}")) continue;
                        if (!e.sha256.matches("[0-9a-f]{64}")) continue;
                        if (!safeUrl(e.url)) continue;
                        out.add(e);
                    }
                }
                synchronized (BankDownloader.class) {
                    cache = out;
                    cacheAt = System.currentTimeMillis();
                }
                cb.on(out, null);
            } catch (Exception e) {
                Log.w(TAG, "bank_manifest_fail " + e.getClass().getSimpleName());
                cb.on(null, "读取官方题库清单失败（" + e.getClass().getSimpleName() + "）");
            }
        }, "bank-manifest").start();
    }

    /** 只允许相对路径，或与升级源同 host 的 http(s) 地址。 */
    private static boolean safeUrl(String u) {
        if (u == null || u.isEmpty()) return false;
        if (u.contains("..") || u.contains("\\")) return false;
        try {
            URL baseUrl = new URL(base());
            if (!u.startsWith("http://") && !u.startsWith("https://")) return true;
            URL target = new URL(u);
            return target.getHost() != null && target.getHost().equalsIgnoreCase(baseUrl.getHost());
        } catch (Exception e) {
            return false;
        }
    }

    public static void downloadAndInstall(Context ctx, Entry e, BankStore store,
                                          Progress progress, Done done) {
        final Context app = ctx.getApplicationContext();
        new Thread(() -> {
            File zip = new File(app.getCacheDir(), "bank-" + e.id + ".zip");
            File tmp = new File(app.getFilesDir(), "banks-tmp-" + e.id);
            try {
                delete(zip);
                delete(tmp);
                String url = e.url.startsWith("http://") || e.url.startsWith("https://")
                        ? e.url : base() + "banks/" + e.url;
                long total = e.bytes > 0 ? e.bytes : -1;
                download(url, zip, total, progress);
                if (zip.length() > MAX_ZIP) throw new IOException("题库包过大");
                String sha = sha256(zip);
                if (!sha.equalsIgnoreCase(e.sha256)) throw new IOException("校验失败，下载不完整");
                unzip(zip, tmp);
                BankStore.ImportResult r = store.installOfficial(tmp, e.id, e.name);
                delete(tmp);
                if (!r.ok) {
                    done.on(false, r.message, "", "");
                    return;
                }
                done.on(true, r.message, r.bankId, r.bankName);
            } catch (Exception ex) {
                delete(tmp);
                Log.w(TAG, "bank_download_fail " + e.id + " " + ex.getClass().getSimpleName());
                done.on(false, friendly(ex), "", "");
            } finally {
                delete(zip);
            }
        }, "bank-download").start();
    }

    private static String friendly(Exception e) {
        String s = e.getMessage();
        if (s == null || s.isEmpty()) s = e.getClass().getSimpleName();
        return "下载失败：" + s;
    }

    private static byte[] get(String url, int max) throws IOException {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(CONNECT_MS);
            c.setReadTimeout(READ_MS);
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("User-Agent", "QuizGate");
            c.setInstanceFollowRedirects(true);
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                    if (bos.size() > max) throw new IOException("清单过大");
                }
                return bos.toByteArray();
            }
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static void download(String url, File out, long total, Progress p) throws IOException {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(CONNECT_MS);
            c.setReadTimeout(READ_MS);
            c.setRequestProperty("User-Agent", "QuizGate");
            c.setInstanceFollowRedirects(true);
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            long len = c.getContentLengthLong();
            if (len > 0) total = len;
            if (total > MAX_ZIP) throw new IOException("题库包过大");
            try (InputStream in = c.getInputStream();
                 FileOutputStream fos = new FileOutputStream(out)) {
                byte[] buf = new byte[32 * 1024];
                long done = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    fos.write(buf, 0, n);
                    done += n;
                    if (done > MAX_ZIP) throw new IOException("题库包过大");
                    if (p != null) p.on(done, total);
                }
            }
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static void unzip(File zip, File dir) throws IOException {
        if (!dir.mkdirs() && !dir.isDirectory()) throw new IOException("无法创建临时目录");
        long raw = 0;
        try (ZipInputStream zin = new ZipInputStream(new FileInputStream(zip))) {
            ZipEntry e;
            byte[] buf = new byte[32 * 1024];
            while ((e = zin.getNextEntry()) != null) {
                String name = e.getName();
                if (e.isDirectory()) continue;
                boolean meta = "meta.json".equals(name);
                boolean shard = name.matches("q_(chinese|math|english)_[1-9]\\.json");
                if (!meta && !shard) throw new IOException("题库包内有未知文件：" + name);
                File f = new File(dir, name);
                try (FileOutputStream fos = new FileOutputStream(f)) {
                    int n;
                    while ((n = zin.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                        raw += n;
                        if (raw > MAX_RAW) throw new IOException("解压后过大");
                    }
                }
            }
        }
    }

    private static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[32 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder(64);
        for (byte b : md.digest()) sb.append(String.format(Locale.US, "%02x", b));
        return sb.toString();
    }

    private static void delete(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] fs = f.listFiles();
            if (fs != null) for (File c : fs) delete(c);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
