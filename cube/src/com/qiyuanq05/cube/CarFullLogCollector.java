package com.qiyuanq05.cube;

import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 启源魔方本地全车日志采集器（仅本地滚动存储，不向任何网络服务上报）。
 * - 仅在用户主动开启「全车日志采集」且已授予 READ_LOGS 时捕获车机日志；
 * - 日志按 10MB 分卷保存在应用私有/外部目录，供本机查看或通过局域网导出；
 * - 所有内容只保存在车机本地。
 */
public final class CarFullLogCollector {

    public static final String LOG_DIR_NAME = "car_logs";
    public static final String FALLBACK_PUBLIC_DIR_NAME = "QiyuanCubeLogs";
    public static final long MAX_SINGLE_FILE_BYTES = 10L * 1024L * 1024L;     // 10 MB per volume
    public static final long MAX_LOCAL_TOTAL_BYTES = 128L * 1024L * 1024L;    // 128 MB local archive cap (weeks of filtered logs)
    private static final long FLUSH_INTERVAL_MS = 2_000L;

    private static final CarFullLogCollector INSTANCE = new CarFullLogCollector();

    public static final class LocalLogStats {
        public final String dirPath;
        public final int fileCount;
        public final long totalBytes;
        public final boolean capturing;
        public final boolean hasReadLogs;
        public final long sessionLines;
        public final boolean hasCrossProcessLogs;

        public LocalLogStats(String dirPath, int fileCount, long totalBytes,
                             boolean capturing, boolean hasReadLogs, long sessionLines,
                             boolean hasCrossProcessLogs) {
            this.dirPath = dirPath;
            this.fileCount = fileCount;
            this.totalBytes = totalBytes;
            this.capturing = capturing;
            this.hasReadLogs = hasReadLogs;
            this.sessionLines = sessionLines;
            this.hasCrossProcessLogs = hasCrossProcessLogs;
        }
    }

    private final Object writeLock = new Object();
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile Context appContext;
    private volatile Process logcatProcess;
    private volatile Thread captureThread;
    private volatile boolean startedWithReadLogs = false;
    private volatile long sessionCapturedLines = 0L;
    private volatile long otherPidLines = 0L;
    private static volatile File sCachedExternalLogDir = null;
    private static volatile long sLastDirProbeMs = 0L;
    private static final AtomicBoolean sExternalBootstrapped = new AtomicBoolean(false);
    private static final AtomicBoolean sLegacyPrivateCleaned = new AtomicBoolean(false);
    private static final int LOG_FILTER_EPOCH = 3; // v1.7.3 signal-first filter epoch
    private final LogNoiseFilter.LineDeduplicator logDeduplicator = new LogNoiseFilter.LineDeduplicator();
    private volatile float lastLoggedMcuBat12v = Float.NaN;

    private File activeLogDir;
    private File activeFile;
    private BufferedOutputStream activeStream;
    private long activeFileBytes = 0L;
    private long lastFlushMs = 0L;

    private CarFullLogCollector() {
    }

    public static CarFullLogCollector getInstance() {
        return INSTANCE;
    }

    public static boolean isInternalEmulatedStoragePath(File f) {
        return f != null && isInternalEmulatedPathString(f.getAbsolutePath());
    }

    public static boolean isInternalEmulatedPathString(String rawPath) {
        if (rawPath == null || rawPath.isEmpty()) return false;
        String p = rawPath.replace('\\', '/').toLowerCase(Locale.US);
        // Strictly reject external DVR SD/USB volumes which unmount when Q05 enters ADB mode
        if (p.contains("udisk") || p.contains("media_rw") || p.contains("/usb")
                || p.contains("ext_sd") || p.contains("sdcard1") || p.contains("dvr")) {
            return false;
        }
        return p.startsWith("/storage/emulated/0") || p.startsWith("/sdcard");
    }

    public static File resolveLogDir(Context context) {
        File cached = sCachedExternalLogDir;
        if (cached != null && cached.isDirectory()) {
            return cached;
        }
        Context app = context.getApplicationContext();
        long now = System.currentTimeMillis();
        if (now - sLastDirProbeMs >= 15_000L) {
            sLastDirProbeMs = now;
            try {
                // Bootstrap app-private internal eMMC external dir ONCE per process so Android 9
                // creates /storage/emulated/0/Android/data/com.qiyuanq05.cube/files without recurring udisk_dvr probes.
                if (sExternalBootstrapped.compareAndSet(false, true)) {
                    try {
                        File extFiles = app.getExternalFilesDir(null);
                        if (isInternalEmulatedStoragePath(extFiles)) {
                            File dir = new File(extFiles, LOG_DIR_NAME);
                            if ((dir.exists() || dir.mkdirs()) && dir.canWrite()) {
                                sCachedExternalLogDir = dir;
                                cleanupLegacyPrivateFallbackLogs(app);
                                return dir;
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
                if (Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState())) {
                    File primary = Environment.getExternalStorageDirectory();
                    if (isInternalEmulatedStoragePath(primary)) {
                        File appDir = new File(new File(primary, "Android/data/" + app.getPackageName() + "/files"), LOG_DIR_NAME);
                        if ((appDir.exists() || appDir.mkdirs()) && appDir.canWrite()) {
                            sCachedExternalLogDir = appDir;
                            cleanupLegacyPrivateFallbackLogs(app);
                            return appDir;
                        }
                        File pubDir = new File(new File(primary, Environment.DIRECTORY_DOWNLOADS), FALLBACK_PUBLIC_DIR_NAME);
                        if ((pubDir.exists() || pubDir.mkdirs()) && pubDir.canWrite()) {
                            sCachedExternalLogDir = pubDir;
                            cleanupLegacyPrivateFallbackLogs(app);
                            return pubDir;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        Context storage = app;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            storage = app.createDeviceProtectedStorageContext();
        }
        File fallback = new File(storage.getFilesDir(), LOG_DIR_NAME);
        if (!fallback.exists()) {
            fallback.mkdirs();
        }
        return fallback;
    }

    /** One-time cleanup on upgrade to signal-first filter so old 100KB/s camera/TBox backlog stops uploading. */
    private void resetLegacyBloatedLogsIfEpochChanged(Context ctx) {
        try {
            Context spCtx = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                    ? ctx.createDeviceProtectedStorageContext() : ctx;
            android.content.SharedPreferences sp = spCtx.getSharedPreferences("catool_log_meta", Context.MODE_PRIVATE);
            if (sp.getInt("filter_epoch", 0) >= LOG_FILTER_EPOCH) return;
            sp.edit().putInt("filter_epoch", LOG_FILTER_EPOCH).apply();
            synchronized (writeLock) {
                closeActiveStreamLocked();
                File dir = resolveLogDir(ctx);
                List<File> oldFiles = listLogFiles(dir);
                for (int i = 0; i < oldFiles.size(); i++) {
                    oldFiles.get(i).delete();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** Reclaims old bloated private fallback logs once internal eMMC emulated storage is active. */
    private static void cleanupLegacyPrivateFallbackLogs(Context app) {
        if (!sLegacyPrivateCleaned.compareAndSet(false, true)) return;
        try {
            Context storage = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                    ? app.createDeviceProtectedStorageContext() : app;
            File legacyDir = new File(storage.getFilesDir(), LOG_DIR_NAME);
            List<File> oldFiles = listLogFiles(legacyDir);
            for (int i = 0; i < oldFiles.size(); i++) {
                oldFiles.get(i).delete();
            }
        } catch (Throwable ignored) {
        }
    }

    public synchronized void start(Context context) {
        if (context == null) return;
        this.appContext = context.getApplicationContext();
        ToolboxPrefs prefs = new ToolboxPrefs(this.appContext);
        if (!prefs.isFullLogEnabled()) {
            stop();
            return;
        }

        if (running.compareAndSet(false, true)) {
            // 全量日志采集已接管 MCU 电压解析，停掉轻量订阅避免双 logcat
            try {
                com.qiyuanq05.cube.ai.McuBatteryLogFeed.getInstance().stop();
            } catch (Throwable ignored) {
            }
            resetLegacyBloatedLogsIfEpochChanged(this.appContext);
            startedWithReadLogs = ToolboxPrefs.hasReadLogsPermission(this.appContext);
            startCaptureThread(false);
            notifyStatusChanged();
        } else {
            // If READ_LOGS was newly granted while running, restart logcat to immediately capture full car buffers
            boolean nowReadLogs = ToolboxPrefs.hasReadLogsPermission(this.appContext);
            if (nowReadLogs && !startedWithReadLogs) {
                restartLogcatSubprocess(true);
            }
        }
    }

    public synchronized void stop() {
        running.set(false);
        destroyLogcatProcess();
        synchronized (writeLock) {
            closeActiveStreamLocked();
        }
        notifyStatusChanged();
    }

    public boolean isRunning() {
        return running.get();
    }

    public void appendToolboxEvent(Context context, String formattedEvent) {
        if (context == null || formattedEvent == null || formattedEvent.trim().isEmpty()) return;
        String line = "[CATOOL_EVENT] " + formattedEvent.replace('\r', ' ').replace('\n', ' ').trim();
        appendRawLogLine(context, line);
    }

    public void appendRawLogLine(Context context, String rawLine) {
        if (context == null || rawLine == null || rawLine.trim().isEmpty()) return;
        if (this.appContext == null) {
            this.appContext = context.getApplicationContext();
        }
        ToolboxPrefs prefs = new ToolboxPrefs(this.appContext);
        if (!prefs.isFullLogEnabled()) return;

        String clean = rawLine.replace('\r', ' ').replace('\n', ' ').trim();
        synchronized (writeLock) {
            writeLineLocked(clean);
            sessionCapturedLines++;
            long now = System.currentTimeMillis();
            if (now - lastFlushMs >= FLUSH_INTERVAL_MS || clean.contains("[VHAL_EVENT]") || clean.contains("[CATOOL_EVENT]")) {
                flushLocked(true);
            }
        }
    }

    public void flushNow() {
        synchronized (writeLock) {
            flushLocked(true);
        }
    }

    private void startCaptureThread(final boolean tailOnly) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                runCaptureLoop(tailOnly);
            }
        }, "catool-full-logcat");
        t.setDaemon(true);
        captureThread = t;
        t.start();
    }

    private void restartLogcatSubprocess(boolean nowHasReadLogs) {
        startedWithReadLogs = nowHasReadLogs;
        destroyLogcatProcess();
    }

    private void destroyLogcatProcess() {
        Process p = logcatProcess;
        logcatProcess = null;
        if (p != null) {
            try {
                p.destroy();
            } catch (Throwable ignored) {
            }
        }
    }

    private void runCaptureLoop(boolean initialTailOnly) {
        boolean tailOnly = initialTailOnly;
        int consecutiveFailures = 0;

        while (running.get()) {
            Context ctx = appContext;
            if (ctx == null) break;

            boolean hasPerm = ToolboxPrefs.hasReadLogsPermission(ctx);
            startedWithReadLogs = hasPerm;

            String header = "=== [CATOOL] Full Car Log Capture Start | model="
                    + AppBuildInfo.detectCarModel()
                    + " | READ_LOGS=" + (hasPerm ? "GRANTED" : "NOT_GRANTED")
                    + " | time=" + fullNow() + " ===";
            synchronized (writeLock) {
                writeLineLocked(header);
                flushLocked(true);
            }

            long startMs = System.currentTimeMillis();
            Process proc = null;
            BufferedReader br = null;
            try {
                String[] cmd = buildLogcatCmd(tailOnly, consecutiveFailures > 0);
                proc = new ProcessBuilder(cmd).redirectErrorStream(true).start();
                logcatProcess = proc;
                br = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8), 16 * 1024);

                String line;
                final int myPid = android.os.Process.myPid();
                final List<String> dedupSummaries = new ArrayList<String>(4);
                while (running.get() && (line = br.readLine()) != null) {
                    float mcuV = LogNoiseFilter.extractMcuBat12vVolts(line);
                    if (!Float.isNaN(mcuV)) {
                        com.qiyuanq05.cube.ai.Q05VhalBridge.updateMcuLogBattery12v(ctx, mcuV);
                        com.qiyuanq05.cube.ai.SmartBroadcastEngine.getInstance().on12vVoltageSample(ctx, mcuV);
                        if (Float.isNaN(lastLoggedMcuBat12v) || Math.abs(mcuV - lastLoggedMcuBat12v) >= 0.2f) {
                            lastLoggedMcuBat12v = mcuV;
                            synchronized (writeLock) {
                                writeLineLocked(String.format(Locale.US, "[VHAL_EVENT] MCU_BAT_12V(no_rmu_bat12v): %.1fV", mcuV));
                            }
                        }
                    }
                    if (line.contains("navigation info, isNavigating:") || line.contains("ucar navigation is idle")) {
                        com.qiyuanq05.cube.ai.ClusterLiveProjectionManager.getInstance().onCarLinkLogLine(line);
                    }
                    if (LogNoiseFilter.shouldDropLogcatLine(line)) continue;
                    if (isOtherPidLogcatLine(line, myPid)) {
                        otherPidLines++;
                    }
                    dedupSummaries.clear();
                    long now = System.currentTimeMillis();
                    String kept = logDeduplicator.filterOrNull(line, now, dedupSummaries);
                    if (kept == null && dedupSummaries.isEmpty()) continue;
                    synchronized (writeLock) {
                        for (int i = 0; i < dedupSummaries.size(); i++) {
                            writeLineLocked(dedupSummaries.get(i));
                        }
                        if (kept != null) {
                            writeLineLocked(kept);
                            sessionCapturedLines++;
                        }
                        if (now - lastFlushMs >= FLUSH_INTERVAL_MS) {
                            flushLocked(false);
                        }
                    }
                }
                dedupSummaries.clear();
                logDeduplicator.flushAll(dedupSummaries);
                if (!dedupSummaries.isEmpty()) {
                    synchronized (writeLock) {
                        for (int i = 0; i < dedupSummaries.size(); i++) {
                            writeLineLocked(dedupSummaries.get(i));
                        }
                    }
                }
            } catch (Throwable t) {
                if (running.get()) {
                    synchronized (writeLock) {
                        writeLineLocked("=== [CATOOL] logcat reader interrupted: " + t.getMessage() + " ===");
                        flushLocked(true);
                    }
                }
            } finally {
                if (br != null) {
                    try {
                        br.close();
                    } catch (Throwable ignored) {
                    }
                }
                if (proc != null) {
                    try {
                        proc.destroy();
                    } catch (Throwable ignored) {
                    }
                }
                if (logcatProcess == proc) {
                    logcatProcess = null;
                }
                synchronized (writeLock) {
                    flushLocked(true);
                }
            }

            if (!running.get()) break;

            long livedMs = System.currentTimeMillis() - startMs;
            if (livedMs < 3_000L) {
                consecutiveFailures++;
            } else {
                consecutiveFailures = 0;
                tailOnly = true;
            }
            long sleepMs = Math.min(10_000L, 2_000L * Math.max(1, consecutiveFailures));
            try {
                Thread.sleep(sleepMs);
            } catch (InterruptedException ie) {
                break;
            }
        }
    }

    private static String[] buildLogcatCmd(boolean tailOnly, boolean simpleFallback) {
        if (simpleFallback) {
            return tailOnly
                    ? new String[]{"logcat", "-v", "threadtime", "-T", "50"}
                    : new String[]{"logcat", "-v", "threadtime"};
        }
        // Omit "-b events" (high-volume am_pss/am_on_*/service_manager_stats spam);
        // keep main, system, crash buffers alongside direct [VHAL_EVENT] / [KEY_EVENT] hooks.
        return tailOnly
                ? new String[]{"logcat", "-v", "threadtime", "-b", "main", "-b", "system", "-b", "crash", "-T", "50"}
                : new String[]{"logcat", "-v", "threadtime", "-b", "main", "-b", "system", "-b", "crash"};
    }

    private void writeLineLocked(String line) {
        if (appContext == null) return;
        try {
            ensureActiveFileLocked();
            if (activeStream == null) return;
            String safeLine = LogSanitizer.sanitizeLine(line);
            byte[] bytes = (safeLine + "\n").getBytes(StandardCharsets.UTF_8);
            if (activeFileBytes > 0 && activeFileBytes + bytes.length > MAX_SINGLE_FILE_BYTES) {
                rotateFileLocked();
            }
            activeStream.write(bytes);
            activeFileBytes += bytes.length;
        } catch (Throwable ignored) {
            closeActiveStreamLocked();
        }
    }

    private static boolean isSelfNoiseLine(String line) {
        return line.contains("/mnt/media_rw/udisk_dvr")
                || (line.contains("Failed to ensure") && line.contains("udisk_dvr"));
    }

    private static boolean isOtherPidLogcatLine(String line, int myPid) {
        // threadtime format: "MM-DD HH:MM:SS.mmm  PID  TID L Tag: msg"
        if (line.length() < 24 || line.charAt(2) != '-' || line.charAt(5) != ' ') return false;
        int i = 18;
        int len = line.length();
        while (i < len && line.charAt(i) == ' ') i++;
        int start = i;
        while (i < len && line.charAt(i) >= '0' && line.charAt(i) <= '9') i++;
        if (i <= start) return false;
        try {
            int pid = Integer.parseInt(line.substring(start, i));
            return pid > 0 && pid != myPid;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void ensureActiveFileLocked() {
        if (activeStream != null && activeFile != null && sCachedExternalLogDir != null
                && sCachedExternalLogDir.equals(activeLogDir)) {
            return;
        }
        File targetDir = resolveLogDir(appContext);
        if (activeLogDir != null && !targetDir.equals(activeLogDir)) {
            // Storage mounted after direct boot -> switch cleanly to external car_logs
            closeActiveStreamLocked();
        }
        activeLogDir = targetDir;
        if (activeStream != null && activeFile != null && activeFile.exists()) {
            return;
        }

        // Reuse latest file if under 80% of MAX_SINGLE_FILE_BYTES; otherwise create new timestamped file
        List<File> existing = listLogFiles(targetDir);
        File chosen = null;
        if (!existing.isEmpty()) {
            File latest = existing.get(existing.size() - 1);
            if (latest.length() < (MAX_SINGLE_FILE_BYTES * 8L) / 10L) {
                chosen = latest;
            }
        }
        if (chosen == null) {
            chosen = createNewLogFile(targetDir);
        }
        try {
            activeFile = chosen;
            activeFileBytes = chosen.exists() ? chosen.length() : 0L;
            activeStream = new BufferedOutputStream(new FileOutputStream(chosen, true), 16 * 1024);
            lastFlushMs = System.currentTimeMillis();
            pruneOldFilesLocked(targetDir);
        } catch (Throwable ignored) {
            closeActiveStreamLocked();
        }
    }

    private void rotateFileLocked() {
        closeActiveStreamLocked();
        if (activeLogDir == null && appContext != null) {
            activeLogDir = resolveLogDir(appContext);
        }
        if (activeLogDir == null) return;
        pruneOldFilesLocked(activeLogDir);
        File next = createNewLogFile(activeLogDir);
        try {
            activeFile = next;
            activeFileBytes = 0L;
            activeStream = new BufferedOutputStream(new FileOutputStream(next, true), 16 * 1024);
            lastFlushMs = System.currentTimeMillis();
        } catch (Throwable ignored) {
            closeActiveStreamLocked();
        }
    }

    private File createNewLogFile(File dir) {
        String base = "car_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        File candidate = new File(dir, base + ".log");
        int seq = 1;
        while (candidate.exists()) {
            candidate = new File(dir, base + "_" + seq + ".log");
            seq++;
        }
        return candidate;
    }

    private void pruneOldFilesLocked(File dir) {
        List<File> files = listLogFiles(dir);
        long total = 0L;
        for (int i = 0; i < files.size(); i++) {
            total += files.get(i).length();
        }
        int idx = 0;
        while (total > MAX_LOCAL_TOTAL_BYTES && idx < files.size() - 1) {
            File oldest = files.get(idx);
            if (activeFile != null && oldest.equals(activeFile)) {
                break;
            }
            long len = oldest.length();
            if (oldest.delete()) {
                total -= len;
            }
            idx++;
        }
    }

    private void flushLocked(boolean force) {
        if (activeStream == null) return;
        long now = System.currentTimeMillis();
        if (!force && (now - lastFlushMs) < FLUSH_INTERVAL_MS) return;
        try {
            activeStream.flush();
            lastFlushMs = now;
        } catch (Throwable ignored) {
        }
    }

    private void closeActiveStreamLocked() {
        if (activeStream != null) {
            try {
                activeStream.flush();
                activeStream.close();
            } catch (Throwable ignored) {
            }
            activeStream = null;
        }
        activeFile = null;
        activeFileBytes = 0L;
    }

    public static List<File> listLogFiles(File dir) {
        List<File> result = new ArrayList<File>();
        if (dir == null || !dir.exists() || !dir.isDirectory()) return result;
        File[] raw = dir.listFiles();
        if (raw == null) return result;
        Arrays.sort(raw, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return a.getName().compareTo(b.getName());
            }
        });
        for (int i = 0; i < raw.length; i++) {
            File f = raw[i];
            if (f.isFile() && f.getName().startsWith("car_") && f.getName().endsWith(".log")) {
                result.add(f);
            }
        }
        return result;
    }

    public LocalLogStats getStats(Context context) {
        flushNow();
        File dir = resolveLogDir(context);
        List<File> files = listLogFiles(dir);
        long totalBytes = 0L;
        for (int i = 0; i < files.size(); i++) {
            totalBytes += files.get(i).length();
        }
        return new LocalLogStats(
                dir.getAbsolutePath(),
                files.size(),
                totalBytes,
                running.get(),
                ToolboxPrefs.hasReadLogsPermission(context),
                sessionCapturedLines,
                otherPidLines > 0L
        );
    }

    public void clearLocalLogs(Context context) {
        synchronized (writeLock) {
            closeActiveStreamLocked();
            File dir = resolveLogDir(context);
            List<File> files = listLogFiles(dir);
            for (int i = 0; i < files.size(); i++) {
                files.get(i).delete();
            }
            sessionCapturedLines = 0L;
        }
        notifyStatusChanged();
    }

    /**
     * Streams all locally retained car_logs/*.log files plus a summary report into a ZIP output stream.
     * Uses per-file length snapshots so live concurrent logcat writes never corrupt the archive.
     */
    public void writeExportZip(Context context, OutputStream out) throws Exception {
        flushNow();
        File dir = resolveLogDir(context);
        List<File> files = listLogFiles(dir);
        LocalLogStats stats = getStats(context);

        ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(out, 32 * 1024));
        try {
            // 1. Summary file
            StringBuilder summary = new StringBuilder();
            summary.append("QiyuanCube (com.qiyuanq05.cube) Full Car Log Export\n");
            summary.append("Export Time   : ").append(fullNow()).append("\n");
            summary.append("Car Model     : ").append(AppBuildInfo.detectCarModel()).append("\n");
            summary.append("App Version   : ").append(AppBuildInfo.APP_VERSION).append("\n");
            summary.append("READ_LOGS     : ").append(stats.hasReadLogs ? "GRANTED (Full System Logs)" : "NOT_GRANTED (Self Process Only)").append("\n");
            summary.append("Local Dir     : ").append(stats.dirPath).append("\n");
            summary.append("Files / Size  : ").append(stats.fileCount).append(" files / ").append(formatBytes(stats.totalBytes)).append("\n");
            summary.append("Renaco Mode   : ").append(ToolboxPrefs.describeRenacoMode(ToolboxPrefs.readSystemRenacoMode(context))).append("\n");
            summary.append("\n=== Recent Toolbox Events ===\n");
            summary.append(new ToolboxPrefs(context).getLogs()).append("\n");

            zos.putNextEntry(new ZipEntry("toolbox_summary.txt"));
            zos.write(summary.toString().getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            // 2. All car_*.log files (snapshot length per file)
            byte[] buf = new byte[32 * 1024];
            for (int i = 0; i < files.size(); i++) {
                File f = files.get(i);
                long snapLen = f.length();
                if (snapLen <= 0L) continue;
                zos.putNextEntry(new ZipEntry("car_logs/" + f.getName()));
                FileInputStream fis = new FileInputStream(f);
                try {
                    long remain = snapLen;
                    while (remain > 0L) {
                        int want = (int) Math.min((long) buf.length, remain);
                        int n = fis.read(buf, 0, want);
                        if (n <= 0) break;
                        zos.write(buf, 0, n);
                        remain -= n;
                    }
                } finally {
                    fis.close();
                }
                zos.closeEntry();
            }
            zos.finish();
            zos.flush();
        } finally {
            try {
                zos.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void notifyStatusChanged() {
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                ToolboxAccessibilityService.notifyUiGlobal();
            }
        });
    }

    public static String formatBytes(long bytes) {
        if (bytes >= 1024L * 1024L) {
            return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
        } else if (bytes >= 1024L) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        }
        return bytes + " B";
    }

    private static String shortNow() {
        return new SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(new Date());
    }

    private static String fullNow() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date());
    }
}
