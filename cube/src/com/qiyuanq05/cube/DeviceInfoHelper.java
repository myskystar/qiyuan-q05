package com.qiyuanq05.cube;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;

import com.qiyuanq05.cube.ai.Q05VhalBridge;

import java.io.BufferedReader;
import java.io.FileReader;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Privacy-safe hardware, Android OS, Linux kernel, and Q05 firmware diagnostics collector.
 * Strictly excludes sensitive identifiers (no IMEI, VIN, ICCID, MAC, or serial numbers).
 */
final class DeviceInfoHelper {

    static final class InfoItem {
        final String label;
        final String value;

        InfoItem(String label, String value) {
            this.label = label;
            this.value = value == null || value.trim().isEmpty() ? "--" : value.trim();
        }
    }

    static final class Snapshot {
        final List<InfoItem> hardware = new ArrayList<InfoItem>();
        final List<InfoItem> system = new ArrayList<InfoItem>();
        final List<InfoItem> vehicle = new ArrayList<InfoItem>();
    }

    private DeviceInfoHelper() {
    }

    static Snapshot collect(Context ctx, boolean includeVhal) {
        Snapshot s = new Snapshot();
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();

        String platform = getSysProp("ro.board.platform");
        String socInfo = Build.BOARD + " / " + Build.HARDWARE;
        if (!platform.isEmpty() && !socInfo.contains(platform)) {
            socInfo = socInfo + " (" + platform + ")";
        }

        s.hardware.add(new InfoItem("设备型号", Build.MODEL));
        s.hardware.add(new InfoItem("品牌与制造商", Build.BRAND + " / " + Build.MANUFACTURER));
        s.hardware.add(new InfoItem("主板与平台", socInfo));
        s.hardware.add(new InfoItem("处理器架构", buildCpuSummary()));
        s.hardware.add(new InfoItem("运行内存", readRamSummary(ctx)));
        s.hardware.add(new InfoItem("内部存储", readStorageSummary()));
        float widthDp = dm.widthPixels / Math.max(0.01f, dm.density);
        float heightDp = dm.heightPixels / Math.max(0.01f, dm.density);
        float fontScale = dm.scaledDensity / Math.max(0.01f, dm.density);
        s.hardware.add(new InfoItem("屏幕分辨率",
                dm.widthPixels + " × " + dm.heightPixels + " px（"
                        + String.format(Locale.CHINA, "%.0f × %.0f dp", widthDp, heightDp) + "）"));
        int uiPct = new ToolboxPrefs(ctx).getUiScalePercent();
        float uiScale = CubeUiKit.resolveUiScale(ctx);
        s.hardware.add(new InfoItem("DPI 与缩放比例",
                dm.densityDpi + " dpi · 系统 "
                        + String.format(Locale.CHINA, "%.2fx", dm.density)
                        + "（" + describeDensityBucket(dm.densityDpi)
                        + " · 界面 " + uiPct + "% / "
                        + String.format(Locale.CHINA, "%.2fx", uiScale) + "）"));

        s.system.add(new InfoItem("Android 版本",
                "Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")"));
        String patch = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? Build.VERSION.SECURITY_PATCH : "--";
        s.system.add(new InfoItem("安全补丁级别", patch));
        s.system.add(new InfoItem("系统版本号", Build.DISPLAY));
        s.system.add(new InfoItem("编译标识", Build.ID + " (" + Build.TYPE + ")"));
        s.system.add(new InfoItem("内核版本", readKernelVersion()));
        s.system.add(new InfoItem("系统运行时长", formatUptime(SystemClock.elapsedRealtime())));

        if (includeVhal) {
            Q05VhalBridge vhal = Q05VhalBridge.getInstance(ctx);
            boolean ok = vhal.isConnected() || vhal.ensureConnected();
            s.vehicle.add(new InfoItem("VHAL 服务", ok ? "已连接" : "未连接"));
            s.vehicle.add(new InfoItem("MCU 版本", safeReadVhalString(vhal, ok, Q05VhalBridge.PROP_MCU_VERSION)));
            s.vehicle.add(new InfoItem("DSP 版本", safeReadVhalString(vhal, ok, Q05VhalBridge.PROP_DSP_VERSION)));
            s.vehicle.add(new InfoItem("硬件版本", safeReadVhalString(vhal, ok, Q05VhalBridge.PROP_HW_VERSION)));
        } else {
            s.vehicle.add(new InfoItem("VHAL 服务", "读取中..."));
        }
        s.vehicle.add(new InfoItem("车机主题状态", describeThemeState(ctx)));
        s.vehicle.add(new InfoItem("应用版本", readAppVersion(ctx) + " · " + ctx.getPackageName()));
        return s;
    }
    private static String buildCpuSummary() {
        String abi = (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0)
                ? Build.SUPPORTED_ABIS[0] : Build.CPU_ABI;
        int cores = Runtime.getRuntime().availableProcessors();
        String hw = readCpuHardwareName();
        String base = abi + " · " + cores + " 核心";
        return hw.isEmpty() ? base : (hw + " (" + base + ")");
    }

    private static String readCpuHardwareName() {
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader("/proc/cpuinfo"));
            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("Hardware") || line.startsWith("model name")) {
                    int idx = line.indexOf(':');
                    if (idx > 0 && idx + 1 < line.length()) {
                        return line.substring(idx + 1).trim();
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            closeQuiet(br);
        }
        return "";
    }

    private static String readRamSummary(Context ctx) {
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return "--";
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return "可用 " + formatGiB(mi.availMem) + " / 总计 " + formatGiB(mi.totalMem);
        } catch (Throwable ignored) {
            return "--";
        }
    }

    private static String readStorageSummary() {
        try {
            StatFs sf = new StatFs(Environment.getDataDirectory().getPath());
            long total = sf.getTotalBytes();
            long avail = sf.getAvailableBytes();
            return "可用 " + formatGiB(avail) + " / 总计 " + formatGiB(total);
        } catch (Throwable ignored) {
            return "--";
        }
    }

    private static String readKernelVersion() {
        try {
            android.system.StructUtsname u = android.system.Os.uname();
            if (u != null && u.release != null && !u.release.trim().isEmpty()) {
                String rel = u.release.trim();
                String ver = u.version == null ? "" : u.version.trim();
                return ver.isEmpty() ? rel : (rel + " " + ver);
            }
        } catch (Throwable ignored) {
        }
        String prop = System.getProperty("os.version");
        return prop == null ? "--" : prop;
    }

    private static String describeThemeState(Context ctx) {
        boolean dark = CubeUiKit.isDarkMode(ctx);
        int prefMode = new ToolboxPrefs(ctx).getThemeMode();
        if (prefMode == ToolboxPrefs.THEME_LIGHT) {
            return "浅色模式（主题设置：白天）";
        }
        if (prefMode == ToolboxPrefs.THEME_DARK) {
            return "深色模式（主题设置：夜晚）";
        }
        int uiMode = -1;
        try {
            uiMode = Settings.System.getInt(ctx.getContentResolver(), "ui_mode", -1);
        } catch (Throwable ignored) {
        }
        String modeName = uiMode == 0 ? "自动" : (uiMode == 1 ? "日间" : (uiMode == 2 ? "夜间" : "跟随系统"));
        return (dark ? "深色模式" : "浅色模式") + "（主题设置：自动 · 车机" + modeName + "）";
    }

    private static String safeReadVhalString(Q05VhalBridge vhal, boolean ok, int propId) {
        if (!ok) return "--";
        String val = vhal.readString(propId, Q05VhalBridge.AREA_GLOBAL);
        return val == null ? "--" : LogSanitizer.sanitizeLine(val);
    }

    private static String readAppVersion(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return "v" + pi.versionName + " (" + pi.versionCode + ")";
        } catch (Throwable ignored) {
            return "v1.6.0";
        }
    }

    private static String describeDensityBucket(int dpi) {
        if (dpi <= 120) return "ldpi";
        if (dpi <= 160) return "mdpi";
        if (dpi <= 213) return "tvdpi";
        if (dpi <= 240) return "hdpi";
        if (dpi <= 320) return "xhdpi";
        if (dpi <= 480) return "xxhdpi";
        return "xxxhdpi";
    }

    private static String formatGiB(long bytes) {
        return String.format(Locale.CHINA, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    private static String formatUptime(long ms) {
        long sec = Math.max(0L, ms / 1000L);
        long hours = sec / 3600L;
        long mins = (sec % 3600L) / 60L;
        return hours + " 小时 " + mins + " 分钟";
    }

    private static String getSysProp(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method get = sp.getMethod("get", String.class, String.class);
            Object v = get.invoke(null, key, "");
            return v == null ? "" : String.valueOf(v).trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static void closeQuiet(BufferedReader br) {
        if (br != null) {
            try { br.close(); } catch (Throwable ignored) {}
        }
    }
}
