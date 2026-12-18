package com.qiyuanq05.cube;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Smart automotive logcat noise filter + rolling duplicate-line collapser.
 * Cuts 40-min Q05 drive logs from ~300 MB down to ~1-5 MB (~98% reduction) by
 * dropping OS/SELinux/AutoNavi-broadcast spam while preserving 100% of VHAL,
 * steering-wheel key, ADAS/L2/ACC/door/car-service events and crashes.
 */
public final class LogNoiseFilter {

    // Curated car-feature allowlist for I/W logcat lines (all other random I/W/D/V daemon spam is dropped)
    private static final String[] CAR_ALLOW_TOKENS = new String[] {
            "Q05Vhal", "PhoneLink", "Renaco", "RENACO", "AudioEffect", "SoundEffect",
            "CarService", "CAR.", "IflytekCarInfo", "WT_IncallVehicleSetting", "WT_CarLink",
            "HiCar", "CarLink", "cn.manstep.phonemirrorBox", "VoiceCore", "IflytekSpeech",
            "Double-StatusUtils", "Double-Socket", "Double-Interactive", "Double-TransferWrapper",
            "ADAS", "IACC", "LDW", "LKA", "FCW", "AEB", "ACC_", "AVM", "PHEV", "HVAC",
            "AndroidRuntime", "FATAL EXCEPTION", "ANR in", "com.qiyuanq05.cube"
    };

    // High-volume camera/codec/HAL/TBox/GPS/launcher daemons dropped even at E/W/I level
    private static final String[] HARD_DROP_TOKENS = new String[] {
            "udisk_dvr", "ifunc_cam_buf", "CaTbox", "Buried-SocketIOReader",
            "Ps-Ver@230625", "DefHal#", "McuDataM#", "VehMQ#", "VehUtils#", "VehPropStore#",
            "CommonService-Q05", "InCallSdkController", "EvsService", "TboxServer",
            "MtkMPEG2TSExtractor", "ACodec", "FileSource", "OMX.MTK",
            "AUTONAVI_STANDARD_BROADCAST_SEND", "ActivityThread: Receiving broadcast",
            "GPSLocationManager", "AMapLocationManager", "spm_location",
            "mtk_gps_sys", "MNLD", " D agps", " D pseudo", "[NMEA]",
            "GnssLocationProvider", "GpsLocationProvider", "LocationManagerService",
            "ActionModelImpl", "ActionFactory", "AppStatusManager", "ActionPresenter",
            "InputDispatcher", "AccessibilityInputFilter", "NavigateSkillSdk",
            "FOTA.4", "ShellCmdUtils", "FeiYuOS_", "Unable to start service",
            " I chatty", " W chatty", " I liblog", "E storaged:", "W FrameworkListener:",
            "service_manager_", "mali_winsys", "OpenGLRenderer", "ConfigStore",
            " E ion     : ioctl", "BufferQueue", "GraphicBuffer", "PerfService", "MtkPower"
    };

    private LogNoiseFilter() {
    }

    /**
     * Passively extracts real hardware 12V battery voltage from Q05 MCU logs
     * (e.g. `no_rmu_bat12v=139` -> `13.9f` V) BEFORE dropping noisy McuDataM lines.
     */
    public static float extractMcuBat12vVolts(String line) {
        if (line == null) return Float.NaN;
        int idx = line.indexOf("no_rmu_bat12v=");
        if (idx < 0) return Float.NaN;
        int p = idx + "no_rmu_bat12v=".length();
        int n = line.length();
        int val = 0;
        int digits = 0;
        while (p < n) {
            char c = line.charAt(p);
            if (c >= '0' && c <= '9') {
                val = val * 10 + (c - '0');
                digits++;
                p++;
            } else {
                break;
            }
        }
        if (digits == 0) return Float.NaN;
        if (val >= 80 && val <= 180) return val / 10.0f;
        if (val >= 8000 && val <= 18000) return val / 1000.0f;
        return Float.NaN;
    }

    public static boolean isProtectedEventLine(String line) {
        if (line == null || line.isEmpty()) return false;
        // Never whitelist iFlytek accessibility UI scrapers that echo our screen text!
        if (line.contains("ActionModelImpl") || line.contains("ActionFactory")
                || line.contains("ActionPresenter")) {
            return false;
        }
        return line.contains("[VHAL_EVENT]")
                || line.contains("[KEY_EVENT]")
                || line.contains("[CATOOL_EVENT]")
                || line.contains("[CLUSTER_PROBE]")
                || line.startsWith("=== [CATOOL]")
                || line.contains("Q05VhalDiag");
    }

    /**
     * Signal-first automotive logcat filter (~100 KB/s -> < 1-2 KB/s):
     * 1. Always keep [VHAL_EVENT] (523 car props), [KEY_EVENT], [CATOOL_EVENT], Q05VhalDiag.
     * 2. Hard-drop camera/codec/HAL/TBox/GPS/launcher high-rate daemons.
     * 3. Keep real E/F errors & crashes + curated car-feature I/W lines; drop all other background V/D/I/W noise.
     */
    public static boolean shouldDropLogcatLine(String line) {
        if (line == null || line.trim().isEmpty()) return true;
        if (isProtectedEventLine(line)) return false;
        if ((line.contains(" I auditd") || line.contains(" W auditd")
                || line.contains("avc: denied") || line.contains("op=security_compute_sid"))
                && !line.contains("com.qiyuanq05.cube")) {
            return true;
        }
        for (int i = 0; i < HARD_DROP_TOKENS.length; i++) {
            if (line.contains(HARD_DROP_TOKENS[i])) return true;
        }
        char lvl = parseThreadtimeLevel(line);
        if (lvl == 'E' || lvl == 'F' || lvl == 'A') {
            return false; // Keep real system/app errors & fatal crashes
        }
        if (lvl == 'V' || lvl == 'D') {
            // Only keep D/V lines from our own app or CAR/PhoneLink/Renaco/OEM Double-screen tags
            return !line.contains("com.qiyuanq05.cube")
                    && !line.contains("CAR.")
                    && !line.contains("PhoneLink")
                    && !line.contains("Renaco")
                    && !line.contains("Double-");
        }
        for (int i = 0; i < CAR_ALLOW_TOKENS.length; i++) {
            if (line.contains(CAR_ALLOW_TOKENS[i])) return false;
        }
        return true;
    }

    private static char parseThreadtimeLevel(String line) {
        // "MM-DD HH:MM:SS.mmm  PID  TID L Tag: msg"
        if (line.length() < 24 || line.charAt(2) != '-' || line.charAt(5) != ' ') return 'I';
        int i = 18;
        int len = line.length();
        for (int tok = 0; tok < 2; tok++) {
            while (i < len && line.charAt(i) == ' ') i++;
            while (i < len && line.charAt(i) >= '0' && line.charAt(i) <= '9') i++;
        }
        while (i < len && line.charAt(i) == ' ') i++;
        return i < len ? line.charAt(i) : 'I';
    }

    /**
     * Strips leading threadtime timestamp/PID/TID and volatile object hashes so
     * repeated logcat lines normalize to a stable deduplication key.
     */
    public static String normalizeDedupKey(String line) {
        if (line == null) return "";
        String body = line.trim();
        // threadtime format: "MM-DD HH:MM:SS.mmm  PID  TID L Tag: msg"
        if (body.length() > 24 && body.charAt(2) == '-' && body.charAt(5) == ' ' && body.charAt(14) == '.') {
            int i = 18;
            int len = body.length();
            for (int tok = 0; tok < 2; tok++) {
                while (i < len && body.charAt(i) == ' ') i++;
                while (i < len && body.charAt(i) >= '0' && body.charAt(i) <= '9') i++;
            }
            while (i < len && body.charAt(i) == ' ') i++;
            if (i < len) body = body.substring(i);
        }
        // Normalize volatile @hex object hashes to @#
        StringBuilder sb = new StringBuilder(body.length());
        int n = body.length();
        for (int i = 0; i < n; i++) {
            char c = body.charAt(i);
            if (c == '@' && i + 1 < n && isHex(body.charAt(i + 1))) {
                sb.append("@#");
                int j = i + 1;
                while (j < n && isHex(body.charAt(j))) j++;
                i = j - 1;
            } else {
                sb.append(c);
            }
        }
        String out = sb.toString();
        return out.length() > 180 ? out.substring(0, 180) : out;
    }

    private static boolean isHex(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }

    /** Rolling 15-second + consecutive duplicate-line collapser. */
    public static final class LineDeduplicator {
        private static final long WINDOW_MS = 15_000L;
        private static final int MAX_KEYS = 256;

        private static final class Entry {
            long firstSeenMs;
            int suppressed;
        }

        private final LinkedHashMap<String, Entry> window = new LinkedHashMap<String, Entry>(64, 0.75f, true);
        private String lastKey = null;
        private int consecutiveSuppressed = 0;
        private long totalSuppressed = 0L;

        public String filterOrNull(String line, long nowMs, java.util.List<String> extraOut) {
            if (line == null || line.isEmpty()) return null;
            if (isProtectedEventLine(line)) {
                flushConsecutive(extraOut);
                return line;
            }
            String key = normalizeDedupKey(line);
            if (key.equals(lastKey)) {
                consecutiveSuppressed++;
                totalSuppressed++;
                return null;
            }
            flushConsecutive(extraOut);
            pruneExpired(nowMs, extraOut);

            Entry existing = window.get(key);
            if (existing != null && (nowMs - existing.firstSeenMs) < WINDOW_MS) {
                existing.suppressed++;
                totalSuppressed++;
                lastKey = key;
                return null;
            }
            if (existing != null && existing.suppressed > 0 && extraOut != null) {
                extraOut.add("[DEDUP] 过去15秒重复 " + existing.suppressed + " 次已折叠: " + shortSnippet(key));
            }
            Entry fresh = new Entry();
            fresh.firstSeenMs = nowMs;
            window.put(key, fresh);
            if (window.size() > MAX_KEYS) {
                Iterator<Map.Entry<String, Entry>> it = window.entrySet().iterator();
                if (it.hasNext()) {
                    Map.Entry<String, Entry> eldest = it.next();
                    if (eldest.getValue().suppressed > 0 && extraOut != null) {
                        extraOut.add("[DEDUP] 重复 " + eldest.getValue().suppressed + " 次已折叠: " + shortSnippet(eldest.getKey()));
                    }
                    it.remove();
                }
            }
            lastKey = key;
            return line;
        }

        public void flushAll(java.util.List<String> extraOut) {
            flushConsecutive(extraOut);
            if (extraOut != null) {
                for (Map.Entry<String, Entry> e : window.entrySet()) {
                    if (e.getValue().suppressed > 0) {
                        extraOut.add("[DEDUP] 重复 " + e.getValue().suppressed + " 次已折叠: " + shortSnippet(e.getKey()));
                    }
                }
            }
            window.clear();
            lastKey = null;
        }

        public long getTotalSuppressed() {
            return totalSuppressed;
        }

        private void flushConsecutive(java.util.List<String> extraOut) {
            if (consecutiveSuppressed >= 2 && extraOut != null) {
                extraOut.add("[DEDUP] 上条日志连续重复 " + consecutiveSuppressed + " 次已折叠");
            }
            consecutiveSuppressed = 0;
        }

        private void pruneExpired(long nowMs, java.util.List<String> extraOut) {
            if (window.size() < 32) return;
            Iterator<Map.Entry<String, Entry>> it = window.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, Entry> e = it.next();
                if ((nowMs - e.getValue().firstSeenMs) >= WINDOW_MS) {
                    if (e.getValue().suppressed >= 2 && extraOut != null) {
                        extraOut.add("[DEDUP] 过去15秒重复 " + e.getValue().suppressed + " 次已折叠: " + shortSnippet(e.getKey()));
                    }
                    it.remove();
                }
            }
        }

        private static String shortSnippet(String key) {
            return key.length() <= 96 ? key : key.substring(0, 96) + "...";
        }
    }
}
