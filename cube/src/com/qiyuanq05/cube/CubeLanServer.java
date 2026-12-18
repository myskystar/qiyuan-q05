package com.qiyuanq05.cube;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lightweight zero-dependency pure-Java LAN HTTP server embedded inside 启源魔方 (port 15217).
 * Allows phone-side 启源助手 on the same Wi-Fi / hotspot to:
 * - Discover & inspect 启源魔方 status (`GET /api/info`)
 * - List & export all locally retained car logs as a ZIP archive without ADB (`GET /api/logs/export.zip`)
 * - Receive an already-signed APK over Wi-Fi and invoke the standard Android PackageInstaller UI (`POST /api/apk/upload`)
 */
public final class CubeLanServer {

    public static final int PORT = 15217;
    private static final long MAX_APK_UPLOAD_BYTES = 350L * 1024L * 1024L;
    private static final long MAX_AUDIO_UPLOAD_BYTES = 50L * 1024L * 1024L;
    private static final CubeLanServer INSTANCE = new CubeLanServer();

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean tempPushMode = new AtomicBoolean(false);
    private volatile Context appContext;
    private volatile ServerSocket serverSocket;
    private volatile Thread acceptThread;
    private final ExecutorService workers = Executors.newFixedThreadPool(4);

    private static final Object STATUS_LOCK = new Object();
    private static volatile int sLastSessionId = -1;
    private static volatile String sLastStatus = "idle";
    private static volatile String sLastPkg = "";
    private static volatile String sLastMsg = "";

    private CubeLanServer() {
    }

    public static CubeLanServer getInstance() {
        return INSTANCE;
    }

    public boolean isRunning() {
        return running.get();
    }

    public synchronized void start(Context context) {
        if (context == null) return;
        this.appContext = context.getApplicationContext();
        cleanupInstallResidue(this.appContext, -1);
        ToolboxPrefs prefs = new ToolboxPrefs(this.appContext);
        if (!prefs.isLanServerEnabled() && !tempPushMode.get()) {
            stop();
            return;
        }
        startServerInternal();
    }

    /** Temporarily starts HTTP server while「手机推送」sheet is open, even if LAN server pref is off. */
    public synchronized void startTemporaryForPush(Context context) {
        if (context == null) return;
        this.appContext = context.getApplicationContext();
        tempPushMode.set(true);
        cleanupInstallResidue(this.appContext, -1);
        startServerInternal();
    }

    /** Stops server immediately after「手机推送」closes unless user explicitly enabled permanent LAN server. */
    public synchronized void stopIfTemporary() {
        tempPushMode.set(false);
        if (appContext != null) {
            ToolboxPrefs prefs = new ToolboxPrefs(appContext);
            if (!prefs.isLanServerEnabled()) {
                stop();
            }
        }
    }

    private void startServerInternal() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                runAcceptLoop();
            }
        }, "catool-lan-server");
        t.setDaemon(true);
        acceptThread = t;
        t.start();
    }

    public synchronized void stop() {
        running.set(false);
        ServerSocket ss = serverSocket;
        serverSocket = null;
        if (ss != null) {
            try {
                ss.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private void runAcceptLoop() {
        try {
            ServerSocket ss = new ServerSocket(PORT);
            ss.setReuseAddress(true);
            serverSocket = ss;
            while (running.get() && !ss.isClosed()) {
                final Socket client = ss.accept();
                workers.execute(new Runnable() {
                    @Override
                    public void run() {
                        handleClient(client);
                    }
                });
            }
        } catch (Throwable ignored) {
        } finally {
            running.set(false);
            ServerSocket ss = serverSocket;
            serverSocket = null;
            if (ss != null) {
                try {
                    ss.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private void handleClient(Socket socket) {
        try {
            socket.setSoTimeout(30_000);
            BufferedInputStream in = new BufferedInputStream(socket.getInputStream(), 32 * 1024);
            OutputStream out = socket.getOutputStream();

            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) {
                return;
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                sendJson(out, 400, "{\"ok\":false,\"error\":\"bad_request\"}");
                return;
            }
            String method = parts[0].toUpperCase(Locale.US);
            String rawTarget = parts[1];
            String path = rawTarget;
            String query = "";
            int qIdx = rawTarget.indexOf('?');
            if (qIdx >= 0) {
                path = rawTarget.substring(0, qIdx);
                query = rawTarget.substring(qIdx + 1);
            }

            Map<String, String> headers = new HashMap<String, String>();
            String hdrLine;
            while ((hdrLine = readLine(in)) != null && !hdrLine.isEmpty()) {
                int colon = hdrLine.indexOf(':');
                if (colon > 0) {
                    headers.put(
                            hdrLine.substring(0, colon).trim().toLowerCase(Locale.US),
                            hdrLine.substring(colon + 1).trim()
                    );
                }
            }

            if ("GET".equals(method) && ("/api/info".equals(path) || "/".equals(path))) {
                handleInfo(out);
            } else if ("GET".equals(method) && "/api/audio/categories".equals(path)) {
                sendJson(out, 200, SoundLibraryManager.toCategoriesJson());
            } else if ("GET".equals(method) && "/api/logs/list".equals(path)) {
                handleLogsList(out);
            } else if ("GET".equals(method) && "/api/logs/export.zip".equals(path)) {
                handleLogsExportZip(out);
            } else if ("GET".equals(method) && "/api/apk/status".equals(path)) {
                handleApkStatus(out, query);
            } else if ("POST".equals(method) && "/api/clipboard".equals(path)) {
                handleClipboardPost(in, out, headers);
            } else if ("POST".equals(method) && "/api/audio/upload".equals(path)) {
                handleAudioUpload(in, out, headers, query);
            } else if ("POST".equals(method) && ("/api/apk/upload".equals(path) || "/api/apk/stream".equals(path))) {
                handleApkUpload(in, out, headers, query);
            } else {
                sendJson(out, 404, "{\"ok\":false,\"error\":\"not_found\"}");
            }
        } catch (Throwable ignored) {
        } finally {
            try {
                socket.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private void handleInfo(OutputStream out) throws Exception {
        Context ctx = appContext;
        ToolboxPrefs prefs = new ToolboxPrefs(ctx);
        CarFullLogCollector.LocalLogStats stats = CarFullLogCollector.getInstance().getStats(ctx);
        JSONObject j = new JSONObject();
        j.put("ok", true);
        j.put("app", "QiyuanCube");
        j.put("package", ctx.getPackageName());
        j.put("version", AppBuildInfo.APP_VERSION);
        j.put("car_model", AppBuildInfo.detectCarModel());
        j.put("ip", getBestLocalIpv4());
        j.put("port", PORT);
        j.put("read_logs_granted", stats.hasReadLogs);
        j.put("capturing", stats.capturing);
        j.put("log_file_count", stats.fileCount);
        j.put("log_total_bytes", stats.totalBytes);
        j.put("local_log_dir", stats.dirPath);
        j.put("adb_tcp_port", readSystemProp("service.adb.tcp.port"));
        j.put("supports_audio_push", true);
        sendJson(out, 200, j.toString());
    }

    private void handleLogsList(OutputStream out) throws Exception {
        Context ctx = appContext;
        CarFullLogCollector.getInstance().flushNow();
        File dir = CarFullLogCollector.resolveLogDir(ctx);
        List<File> files = CarFullLogCollector.listLogFiles(dir);
        JSONArray arr = new JSONArray();
        long total = 0L;
        for (int i = 0; i < files.size(); i++) {
            File f = files.get(i);
            JSONObject item = new JSONObject();
            item.put("name", f.getName());
            item.put("size_bytes", f.length());
            item.put("last_modified", f.lastModified());
            arr.put(item);
            total += f.length();
        }
        JSONObject j = new JSONObject();
        j.put("ok", true);
        j.put("dir", dir.getAbsolutePath());
        j.put("file_count", files.size());
        j.put("total_bytes", total);
        j.put("files", arr);
        sendJson(out, 200, j.toString());
    }

    private void handleLogsExportZip(OutputStream out) throws Exception {
        Context ctx = appContext;
        File cacheZip = new File(ctx.getCacheDir(), "qiyuan_export_" + System.currentTimeMillis() + ".zip");
        try {
            FileOutputStream fos = new FileOutputStream(cacheZip);
            try {
                CarFullLogCollector.getInstance().writeExportZip(ctx, fos);
            } finally {
                fos.close();
            }
            long zipLen = cacheZip.length();
            String hdr = "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: application/zip\r\n"
                    + "Content-Disposition: attachment; filename=\"qiyuan_car_logs.zip\"\r\n"
                    + "Content-Length: " + zipLen + "\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(hdr.getBytes(StandardCharsets.US_ASCII));
            FileInputStream fis = new FileInputStream(cacheZip);
            try {
                byte[] buf = new byte[32 * 1024];
                int n;
                while ((n = fis.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
                out.flush();
            } finally {
                fis.close();
            }
        } finally {
            cacheZip.delete();
        }
    }

    public static void recordInstallStatus(int sessionId, String status, String pkg, String msg) {
        synchronized (STATUS_LOCK) {
            if (sessionId > 0) sLastSessionId = sessionId;
            sLastStatus = status == null ? "idle" : status;
            sLastPkg = pkg == null ? "" : pkg;
            sLastMsg = msg == null ? "" : msg;
        }
    }

    /** Purges any temporary APK staging files and abandoned PackageInstaller sessions (zero residue). */
    public static void cleanupInstallResidue(Context ctx, int abandonSessionId) {
        if (ctx == null) return;
        try {
            PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
            if (abandonSessionId > 0) {
                try { pi.abandonSession(abandonSessionId); } catch (Throwable ignored) {}
            }
            List<PackageInstaller.SessionInfo> mySessions = pi.getMySessions();
            if (mySessions != null) {
                for (PackageInstaller.SessionInfo info : mySessions) {
                    if (info == null) continue;
                    // Abandon any uncommitted/inactive session owned by us
                    if (!info.isActive() || info.getSessionId() == abandonSessionId) {
                        try { pi.abandonSession(info.getSessionId()); } catch (Throwable ignored) {}
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            File ext = ctx.getExternalFilesDir(null);
            if (ext != null) deleteApkFilesRecursive(new File(ext, "received_apks"));
            deleteApkFilesRecursive(new File(ctx.getCacheDir(), "received_apks"));
            File[] cached = ctx.getCacheDir().listFiles();
            if (cached != null) {
                for (File f : cached) {
                    if (f.isFile() && f.getName().toLowerCase(Locale.US).endsWith(".apk")) {
                        f.delete();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void deleteApkFilesRecursive(File dir) {
        if (dir == null || !dir.exists()) return;
        if (dir.isDirectory()) {
            File[] children = dir.listFiles();
            if (children != null) {
                for (File c : children) deleteApkFilesRecursive(c);
            }
        }
        dir.delete();
    }

    private void handleApkStatus(OutputStream out, String query) throws Exception {
        JSONObject j = new JSONObject();
        synchronized (STATUS_LOCK) {
            j.put("ok", true);
            j.put("session_id", sLastSessionId);
            j.put("status", sLastStatus);
            j.put("package_name", sLastPkg);
            j.put("message", sLastMsg);
        }
        sendJson(out, 200, j.toString());
    }

    private void handleClipboardPost(BufferedInputStream in, OutputStream out, Map<String, String> headers) throws Exception {
        long len = 0L;
        try {
            String cl = headers.get("content-length");
            if (cl != null) len = Long.parseLong(cl);
        } catch (Throwable ignored) {}
        if (len <= 0L || len > 32 * 1024L) {
            sendJson(out, 400, "{\"ok\":false,\"error\":\"invalid_clipboard_size\"}");
            return;
        }
        byte[] raw = new byte[(int) len];
        int off = 0;
        while (off < raw.length) {
            int n = in.read(raw, off, raw.length - off);
            if (n <= 0) break;
            off += n;
        }
        String body = new String(raw, 0, off, StandardCharsets.UTF_8);
        String text = body;
        try {
            JSONObject obj = new JSONObject(body);
            if (obj.has("text")) text = obj.optString("text", "");
        } catch (Throwable ignored) {}
        if (text.isEmpty()) {
            sendJson(out, 400, "{\"ok\":false,\"error\":\"empty_text\"}");
            return;
        }
        BleClipboardReceiver.getInstance().applyIncomingClipboard(appContext, text, "局域网直连");
        sendJson(out, 200, "{\"ok\":true,\"length\":" + text.length() + "}");
    }

    private void handleAudioUpload(BufferedInputStream in, OutputStream out, Map<String, String> headers, String query) throws Exception {
        final Context ctx = appContext;
        String activeToken = P2pPushSessionManager.getInstance().getActiveToken();
        if (!activeToken.isEmpty()) {
            String reqToken = extractQueryParam(query, "token");
            if (reqToken != null && !reqToken.isEmpty() && !activeToken.equals(reqToken)) {
                sendJson(out, 403, "{\"ok\":false,\"error\":\"token_mismatch\"}");
                return;
            }
        }

        long contentLen = -1L;
        try {
            String cl = headers.get("content-length");
            if (cl != null) contentLen = Long.parseLong(cl);
        } catch (Throwable ignored) {}
        if (contentLen <= 0L || contentLen > MAX_AUDIO_UPLOAD_BYTES) {
            sendJson(out, 400, "{\"ok\":false,\"error\":\"invalid_audio_size\"}");
            return;
        }

        String catId = extractQueryParam(query, "cat");
        SoundLibraryManager.CategorySpec spec = SoundLibraryManager.findCategory(catId);
        if (spec == null) {
            sendJson(out, 400, "{\"ok\":false,\"error\":\"unknown_audio_category\"}");
            return;
        }

        String rawName = extractQueryParam(query, "name");
        if (rawName == null || rawName.trim().isEmpty()) {
            rawName = "custom_sound.mp3";
        }
        final String displayName = SoundLibraryManager.sanitizeAudioFileName(rawName);
        if (!SoundLibraryManager.isSupportedAudioFile(displayName)) {
            sendJson(out, 400, "{\"ok\":false,\"error\":\"unsupported_audio_format\"}");
            return;
        }

        try {
            SoundLibraryManager.ensureAllDirectories();
            P2pPushSessionManager.getInstance().notifyTransferProgress(displayName, 0L, contentLen, "receiving_audio");
            File saved = SoundLibraryManager.saveIncomingAudio(
                    spec.id,
                    displayName,
                    in,
                    contentLen,
                    new SoundLibraryManager.ProgressCallback() {
                        @Override
                        public void onProgress(long received, long total) {
                            P2pPushSessionManager.getInstance().notifyTransferProgress(
                                    displayName, received, total, "receiving_audio");
                        }
                    });
            final String msg = "音效已保存：" + saved.getName() + " → /音效/" + spec.relPath;
            new ToolboxPrefs(ctx).addLog("[音效推送] " + msg + " (" + CarFullLogCollector.formatBytes(saved.length()) + ")");
            P2pPushSessionManager.getInstance().notifyInstallOutcome(true, false, "audio:" + spec.id, msg);
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                @Override
                public void run() {
                    try {
                        Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show();
                    } catch (Throwable ignored) {}
                }
            });
            JSONObject resp = new JSONObject();
            resp.put("ok", true);
            resp.put("category", spec.id);
            resp.put("category_title", spec.title);
            resp.put("file_name", saved.getName());
            resp.put("rel_path", spec.relPath);
            resp.put("bytes", saved.length());
            resp.put("message", msg);
            sendJson(out, 200, resp.toString());
        } catch (Throwable t) {
            String err = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            P2pPushSessionManager.getInstance().notifyInstallOutcome(false, false, "audio:" + spec.id, "音效保存失败：" + err);
            JSONObject resp = new JSONObject();
            resp.put("ok", false);
            resp.put("error", err);
            sendJson(out, 500, resp.toString());
        }
    }

    private void handleApkUpload(BufferedInputStream in, OutputStream out, Map<String, String> headers, String query) throws Exception {
        Context ctx = appContext;
        String activeToken = P2pPushSessionManager.getInstance().getActiveToken();
        if (!activeToken.isEmpty()) {
            String reqToken = extractQueryParam(query, "token");
            if (reqToken != null && !reqToken.isEmpty() && !activeToken.equals(reqToken)) {
                sendJson(out, 403, "{\"ok\":false,\"error\":\"token_mismatch\"}");
                return;
            }
        }

        long contentLen = -1L;
        try {
            String cl = headers.get("content-length");
            if (cl != null) contentLen = Long.parseLong(cl);
        } catch (Throwable ignored) {
        }
        if (contentLen <= 0L || contentLen > MAX_APK_UPLOAD_BYTES) {
            sendJson(out, 400, "{\"ok\":false,\"error\":\"invalid_content_length\"}");
            return;
        }

        String rawName = extractQueryParam(query, "name");
        if (rawName == null || rawName.trim().isEmpty()) {
            rawName = "push_app.apk";
        }
        String safeName = rawName.replaceAll("[^A-Za-z0-9._\\-\\u4e00-\\u9fa5]+", "_");
        if (!safeName.toLowerCase(Locale.US).endsWith(".apk")) {
            safeName = safeName + ".apk";
        }

        // Direct zero-copy stream into Android PackageInstaller.Session (no duplicate APK written to storage!)
        PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setSize(contentLen);
        int sessionId = -1;
        PackageInstaller.Session session = null;
        long received = 0L;
        try {
            sessionId = pi.createSession(params);
            session = pi.openSession(sessionId);
            recordInstallStatus(sessionId, "receiving", "", "正在接收 " + safeName);
            P2pPushSessionManager.getInstance().notifyTransferProgress(safeName, 0L, contentLen, "receiving");

            OutputStream os = session.openWrite("stream_apk", 0, contentLen);
            long lastNotify = 0L;
            try {
                byte[] buf = new byte[64 * 1024];
                while (received < contentLen) {
                    int want = (int) Math.min((long) buf.length, contentLen - received);
                    int n = in.read(buf, 0, want);
                    if (n <= 0) break;
                    os.write(buf, 0, n);
                    received += n;
                    long now = System.currentTimeMillis();
                    if (now - lastNotify >= 100L || received == contentLen) {
                        lastNotify = now;
                        P2pPushSessionManager.getInstance().notifyTransferProgress(safeName, received, contentLen, "receiving");
                    }
                }
                if (received != contentLen) {
                    throw new IllegalStateException("incomplete_upload");
                }
                session.fsync(os);
            } finally {
                try { os.close(); } catch (Throwable ignored) {}
            }

            ToolboxPrefs prefs = new ToolboxPrefs(ctx);
            prefs.addLog("[软件推送] 流式接收完成: " + safeName + " (" + CarFullLogCollector.formatBytes(received) + ")");
            P2pPushSessionManager.getInstance().notifyTransferProgress(safeName, received, contentLen, "committing");

            Intent cbIntent = new Intent(ctx, InstallResultReceiver.class);
            cbIntent.setAction(InstallResultReceiver.ACTION_INSTALL_RESULT);
            cbIntent.putExtra(InstallResultReceiver.EXTRA_SESSION_ID, sessionId);
            PendingIntent piCallback = PendingIntent.getBroadcast(
                    ctx,
                    sessionId,
                    cbIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT
            );
            recordInstallStatus(sessionId, "pending", "", "请在车机屏幕点击「安装」或「取消」");
            session.commit(piCallback.getIntentSender());

            JSONObject resp = new JSONObject();
            resp.put("ok", true);
            resp.put("session_id", sessionId);
            resp.put("bytes", received);
            resp.put("message", "接收完成，已在车机弹出「安装 / 取消」窗口");
            sendJson(out, 200, resp.toString());
        } catch (Throwable t) {
            if (sessionId > 0) {
                try { pi.abandonSession(sessionId); } catch (Throwable ignored) {}
            }
            cleanupInstallResidue(ctx, sessionId);
            String err = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            recordInstallStatus(sessionId, "failed", "", "接收/安装失败: " + err);
            P2pPushSessionManager.getInstance().notifyInstallOutcome(false, false, "", "推送失败: " + err);
            JSONObject resp = new JSONObject();
            resp.put("ok", false);
            resp.put("error", err);
            sendJson(out, 500, resp.toString());
        } finally {
            if (session != null) {
                try { session.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private static void sendJson(OutputStream out, int code, String json) throws Exception {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        String reason = (code == 200) ? "OK" : (code == 404 ? "Not Found" : "Error");
        String hdr = "HTTP/1.1 " + code + " " + reason + "\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    private static String readLine(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int b;
        boolean any = false;
        while ((b = in.read()) != -1) {
            any = true;
            if (b == '\n') break;
            if (b != '\r') bos.write(b);
            if (bos.size() > 8192) break;
        }
        if (!any) return null;
        return new String(bos.toByteArray(), StandardCharsets.US_ASCII);
    }

    private static String extractQueryParam(String query, String key) {
        if (query == null || query.isEmpty()) return null;
        String[] pairs = query.split("&");
        for (int i = 0; i < pairs.length; i++) {
            int eq = pairs[i].indexOf('=');
            if (eq > 0 && key.equals(pairs[i].substring(0, eq))) {
                try {
                    return URLDecoder.decode(pairs[i].substring(eq + 1), "UTF-8");
                } catch (Throwable ignored) {
                    return pairs[i].substring(eq + 1);
                }
            }
        }
        return null;
    }

    public static String getBestLocalIpv4() {
        String wlanIp = null;
        String apIp = null;
        String otherIp = null;
        try {
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            while (nis != null && nis.hasMoreElements()) {
                NetworkInterface ni = nis.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName() == null ? "" : ni.getName().toLowerCase(Locale.US);
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress() && addr.isSiteLocalAddress()) {
                        String ip = addr.getHostAddress();
                        if (ip == null) continue;
                        if (name.startsWith("p2p")) {
                            continue;
                        } else if (name.startsWith("wlan")) {
                            wlanIp = ip;
                        } else if (name.startsWith("ap") || name.startsWith("softap") || name.startsWith("swlan")) {
                            apIp = ip;
                        } else if (otherIp == null) {
                            otherIp = ip;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (wlanIp != null) return wlanIp;
        if (apIp != null) return apIp;
        return otherIp != null ? otherIp : "";
    }

    public static String readSystemProp(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Object v = sp.getMethod("get", String.class, String.class).invoke(null, key, "");
            return v != null ? v.toString().trim() : "";
        } catch (Throwable ignored) {
            return "";
        }
    }
}
