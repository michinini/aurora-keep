package com.local.aurorakeep;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Checks GitHub Releases for newer Aurora Keep APKs, saves downloads strictly inside app cache,
 * validates host and ZIP magic bytes, and commits installation via PackageInstaller.
 */
public final class AppUpdater {
    public static final String REPO = "michinini/aurora-keep";
    public static final String ACTION_INSTALL_RESULT = "com.local.aurorakeep.action.UPDATE_INSTALL_RESULT";
    public static final String BROADCAST_INSTALL_STATUS = "com.local.aurorakeep.action.UPDATE_INSTALL_STATUS";
    public static final String EXTRA_OK = "ok";
    public static final String EXTRA_MESSAGE = "message";

    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 12000;
    private static final int MAX_REDIRECTS = 5;
    private static final long MAX_APK_BYTES = 32L * 1024L * 1024L;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "aurora-keep-updater");
        t.setDaemon(true);
        return t;
    });
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);
    private static volatile String dismissedTag = null;
    private static volatile WeakReference<Activity> foregroundActivity = new WeakReference<>(null);

    public static final class ReleaseInfo {
        public final String tag;
        public final String version;
        public final String notes;
        public final String downloadUrl;
        public final long sizeBytes;

        ReleaseInfo(String tag, String version, String notes, String downloadUrl, long sizeBytes) {
            this.tag = tag;
            this.version = version;
            this.notes = notes;
            this.downloadUrl = downloadUrl;
            this.sizeBytes = sizeBytes;
        }
    }

    public interface CheckCallback {
        void onUpdateAvailable(ReleaseInfo info);
        void onUpToDate(String currentVersion);
        void onError(String reason);
    }

    public interface ProgressCallback {
        void onProgress(int percent, long downloadedBytes, long totalBytes);
        void onInstalling();
        void onError(String reason);
    }

    private AppUpdater() {}

    public static boolean isDownloading() { return BUSY.get(); }
    public static void dismissTag(String tag) { dismissedTag = tag; }
    public static void setForegroundActivity(Activity a) { foregroundActivity = new WeakReference<>(a); }

    static boolean dispatchConfirmIntent(Intent confirm) {
        Activity act = foregroundActivity.get();
        if (act == null || act.isFinishing() || act.isDestroyed()) return false;
        MAIN.post(() -> {
            if (!act.isFinishing() && !act.isDestroyed()) {
                try { act.startActivity(confirm); } catch (Throwable ignored) {}
            }
        });
        return true;
    }

    static void notifyInstallFinished(Context ctx, boolean ok, String message) {
        BUSY.set(false);
        Intent i = new Intent(BROADCAST_INSTALL_STATUS);
        i.setPackage(ctx.getPackageName());
        i.putExtra(EXTRA_OK, ok);
        if (message != null) i.putExtra(EXTRA_MESSAGE, message);
        ctx.sendBroadcast(i);
    }

    public static String getCurrentVersion(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName != null ? pi.versionName : "0.0.0";
        } catch (Throwable t) {
            return "0.0.0";
        }
    }

    public static void checkLatest(Context ctx, boolean manual, CheckCallback cb) {
        final String current = getCurrentVersion(ctx);
        if (REPO.isEmpty() || !REPO.contains("/")) {
            MAIN.post(() -> cb.onUpToDate(current));
            return;
        }
        final String apiUrl = "https://api.github.com/repos/" + REPO + "/releases/latest";
        EXEC.execute(() -> {
            HttpURLConnection conn = null;
            try {
                conn = openGet(apiUrl, "application/vnd.github+json", current);
                int code = conn.getResponseCode();
                if (code == 404) {
                    MAIN.post(() -> cb.onUpToDate(current));
                    return;
                }
                if (code != 200) {
                    MAIN.post(() -> cb.onError("HTTP " + code));
                    return;
                }
                JSONObject obj = new JSONObject(readText(conn.getInputStream(), 256 * 1024));
                if (obj.optBoolean("draft", false) || obj.optBoolean("prerelease", false)) {
                    MAIN.post(() -> cb.onUpToDate(current));
                    return;
                }
                String tag = obj.optString("tag_name", "").trim();
                String version = (tag.startsWith("v") || tag.startsWith("V")) ? tag.substring(1).trim() : tag;
                if (version.isEmpty() || compareVersions(version, current) <= 0) {
                    MAIN.post(() -> cb.onUpToDate(current));
                    return;
                }
                if (!manual && tag.equals(dismissedTag)) {
                    MAIN.post(() -> cb.onUpToDate(current));
                    return;
                }
                JSONObject asset = pickApkAsset(obj.optJSONArray("assets"));
                if (asset == null) {
                    MAIN.post(() -> cb.onUpToDate(current));
                    return;
                }
                String url = asset.optString("browser_download_url", "").trim();
                if (!isTrustedApkUrl(url)) {
                    MAIN.post(() -> cb.onError("Untrusted download host"));
                    return;
                }
                String notes = obj.optString("body", "").trim().replace("\r\n", "\n");
                if (notes.length() > 700) notes = notes.substring(0, 697).trim() + "...";
                ReleaseInfo info = new ReleaseInfo(tag, version, notes, url, asset.optLong("size", -1L));
                MAIN.post(() -> cb.onUpdateAvailable(info));
            } catch (Throwable t) {
                MAIN.post(() -> cb.onError("Could not reach GitHub"));
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    public static void downloadAndInstall(Context ctx, ReleaseInfo info, ProgressCallback cb) {
        if (info == null || !isTrustedApkUrl(info.downloadUrl)) {
            MAIN.post(() -> cb.onError("Invalid update URL."));
            return;
        }
        if (!BUSY.compareAndSet(false, true)) return;
        final Context appCtx = ctx.getApplicationContext();
        final String current = getCurrentVersion(appCtx);

        EXEC.execute(() -> {
            HttpURLConnection conn = null;
            File outFile = null;
            boolean committed = false;
            try {
                File dir = new File(appCtx.getCacheDir(), "updates");
                if (!dir.exists()) dir.mkdirs();
                outFile = new File(dir, "AuroraKeep-update.apk");
                if (outFile.exists()) outFile.delete();

                conn = openFollowingRedirects(info.downloadUrl, current);
                int code = conn.getResponseCode();
                if (code != 200) throw new IOException("Download failed (HTTP " + code + ").");
                long total = conn.getContentLengthLong();
                if (total <= 0 && info.sizeBytes > 0) total = info.sizeBytes;
                if (total > MAX_APK_BYTES) throw new IOException("Update package is too large.");

                long read = 0;
                int lastPct = -1;
                byte[] buf = new byte[16384];
                byte[] magic = new byte[4];
                int magicLen = 0;
                try (InputStream in = new BufferedInputStream(conn.getInputStream());
                     OutputStream out = new FileOutputStream(outFile)) {
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if (magicLen < 4) {
                            int take = Math.min(4 - magicLen, n);
                            System.arraycopy(buf, 0, magic, magicLen, take);
                            magicLen += take;
                        }
                        read += n;
                        if (read > MAX_APK_BYTES) throw new IOException("Update package exceeded size limit.");
                        out.write(buf, 0, n);
                        int pct = total > 0 ? (int) Math.min(100L, (read * 100L) / total) : -1;
                        if (pct != lastPct || (pct < 0 && (read & 0xFFFF) == 0)) {
                            lastPct = pct;
                            final int fp = pct;
                            final long fr = read;
                            final long ft = total;
                            MAIN.post(() -> cb.onProgress(fp, fr, ft));
                        }
                    }
                    out.flush();
                }
                if (magicLen < 4 || magic[0] != 'P' || magic[1] != 'K' || magic[2] != 3 || magic[3] != 4) {
                    throw new IOException("Downloaded file is not a valid APK.");
                }
                if (total > 0 && read != total) {
                    throw new IOException("Download interrupted.");
                }
                MAIN.post(cb::onInstalling);
                commitSession(appCtx, outFile);
                committed = true;
            } catch (Throwable t) {
                if (outFile != null && outFile.exists()) outFile.delete();
                String msg = t.getMessage();
                MAIN.post(() -> cb.onError((msg != null && !msg.isEmpty()) ? msg : "Update failed."));
            } finally {
                if (conn != null) conn.disconnect();
                if (!committed) BUSY.set(false);
            }
        });
    }

    private static void commitSession(Context appCtx, File apkFile) throws IOException {
        PackageInstaller pi = appCtx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(appCtx.getPackageName());
        params.setSize(apkFile.length());
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        }
        int id = pi.createSession(params);
        PackageInstaller.Session session = null;
        try {
            session = pi.openSession(id);
            byte[] buf = new byte[32768];
            try (InputStream in = new FileInputStream(apkFile);
                 OutputStream out = session.openWrite("base.apk", 0, apkFile.length())) {
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                session.fsync(out);
            }
            Intent cb = new Intent(appCtx, UpdateInstallReceiver.class);
            cb.setAction(ACTION_INSTALL_RESULT);
            cb.setPackage(appCtx.getPackageName());
            int flags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            session.commit(PendingIntent.getBroadcast(appCtx, id, cb, flags).getIntentSender());
        } catch (IOException | RuntimeException e) {
            if (session != null) { try { session.abandon(); } catch (Throwable ignored) {} }
            else { try { pi.abandonSession(id); } catch (Throwable ignored) {} }
            throw e;
        } finally {
            if (session != null) { try { session.close(); } catch (Throwable ignored) {} }
        }
    }

    public static void clearCache(Context ctx) {
        try {
            File[] files = new File(ctx.getApplicationContext().getCacheDir(), "updates").listFiles();
            if (files != null) for (File f : files) f.delete();
        } catch (Throwable ignored) {}
    }

    public static String formatBytes(long b) {
        if (b <= 0) return "";
        if (b < 1024 * 1024) return String.format(Locale.US, "%.0f KB", Math.max(1.0, b / 1024.0));
        return String.format(Locale.US, "%.2f MB", b / (1024.0 * 1024.0));
    }

    private static HttpURLConnection openGet(String urlStr, String accept, String ver) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        c.setRequestMethod("GET");
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(CONNECT_TIMEOUT_MS);
        c.setReadTimeout(READ_TIMEOUT_MS);
        c.setRequestProperty("User-Agent", "AuroraKeep/" + ver);
        if (accept != null) c.setRequestProperty("Accept", accept);
        c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        return c;
    }

    private static HttpURLConnection openFollowingRedirects(String start, String ver) throws IOException {
        String cur = start;
        for (int i = 0; i <= MAX_REDIRECTS; i++) {
            if (!isTrustedHost(cur)) throw new IOException("Blocked redirect to untrusted host.");
            HttpURLConnection c = openGet(cur, "application/octet-stream", ver);
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null || loc.isEmpty()) throw new IOException("Empty redirect.");
                cur = new URL(new URL(cur), loc).toString();
                continue;
            }
            return c;
        }
        throw new IOException("Too many redirects.");
    }

    private static JSONObject pickApkAsset(JSONArray assets) {
        if (assets == null) return null;
        JSONObject fallback = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.optJSONObject(i);
            if (a == null) continue;
            String n = a.optString("name", "").toLowerCase(Locale.US);
            if (!n.endsWith(".apk")) continue;
            if (n.contains("aurora")) return a;
            if (fallback == null) fallback = a;
        }
        return fallback;
    }

    private static boolean isTrustedApkUrl(String url) {
        if (!isTrustedHost(url)) return false;
        String path = Uri.parse(url).getPath();
        return path != null && path.toLowerCase(Locale.US).endsWith(".apk");
    }

    private static boolean isTrustedHost(String url) {
        if (url == null || !url.startsWith("https://")) return false;
        String host = Uri.parse(url).getHost();
        if (host == null) return false;
        String h = host.toLowerCase(Locale.US);
        return h.equals("github.com") || h.equals("api.github.com") || h.endsWith(".githubusercontent.com");
    }

    private static int compareVersions(String a, String b) {
        int[] pa = parseParts(a);
        int[] pb = parseParts(b);
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int va = i < pa.length ? pa[i] : 0;
            int vb = i < pb.length ? pb[i] : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }

    private static int[] parseParts(String raw) {
        int dash = raw.indexOf('-');
        String[] toks = (dash >= 0 ? raw.substring(0, dash) : raw).split("\\.");
        int[] out = new int[toks.length];
        for (int i = 0; i < toks.length; i++) {
            String d = toks[i].replaceAll("[^0-9]", "");
            try { out[i] = d.isEmpty() ? 0 : Integer.parseInt(d); } catch (NumberFormatException e) { out[i] = 0; }
        }
        return out;
    }

    private static String readText(InputStream in, int max) throws IOException {
        try (InputStream src = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int total = 0, n;
            while ((n = src.read(buf)) != -1) {
                total += n;
                if (total > max) throw new IOException("Response too large.");
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
