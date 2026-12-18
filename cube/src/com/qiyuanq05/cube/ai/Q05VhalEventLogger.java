package com.qiyuanq05.cube.ai;

import android.content.Context;
import android.os.SystemClock;

import com.qiyuanq05.cube.CarFullLogCollector;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Full-vehicle Q05 VHAL on-change event recorder.
 * Dynamically discovers ALL readable ON_CHANGE properties via CarPropertyManager.getPropertyList()
 * (~525 properties on Q05), excludes pure high-rate streaming/heartbeat/VIN buses, deduplicates
 * unchanged values, and applies an adaptive per-property rate guard so EVERY real vehicle event
 * (doors, trunk, hood, L2 ready/active/exit, ACC, LDW, FCW, AEB, overspeed, warnings, chimes,
 * lights, wipers, charging, HVAC, etc.) is recorded cleanly as [VHAL_EVENT].
 */
public final class Q05VhalEventLogger {

    private static final Map<Integer, String> KNOWN_NAMES = new LinkedHashMap<Integer, String>();
    private static final Set<Integer> EXCLUDED_PROPS = new HashSet<Integer>();
    private static final ConcurrentHashMap<Long, String> LAST_VALUES = new ConcurrentHashMap<Long, String>();
    private static final ConcurrentHashMap<Integer, RateState> RATE_STATES = new ConcurrentHashMap<Integer, RateState>();

    private static final int BURST_WINDOW_MS = 5_000;
    private static final int BURST_LIMIT = 15;
    private static final long THROTTLE_GAP_MS = 3_000L;
    private static volatile String sLastSubscribeDiag = "not_run";

    private static final class RateState {
        long windowStartMs;
        int countInWindow;
        boolean throttled;
        long lastAllowedMs;
    }

    static {
        // High-frequency raw streams, heartbeats, and privacy-sensitive static IDs to skip
        int[] skip = new int[] {
                0x29703449, // MCU_MSG_MCU_TO_SOC (708k raw bus frames)
                0x29703448, // MCU_MSG_SOC_TO_MCU (4k raw bus frames)
                0x214012CE, // ADAS_APA_SLOT_NOTICE_INFO (137k parking slot frames)
                0x11600207, // PERF_VEHICLE_SPEED (60k speed ticks)
                0x11600305, // ENGINE_RPM (continuous RPM)
                0x294034CF, // PHEV_STATUS_FEEDBACK (31k trip stats ticks)
                0x21703442, // ESP_LAT_LONG_ACCEL (25k G-sensor ticks)
                0x214112D7, // ADAS_ACC_PAB_TARGET_SELECTION_STATUS (17k radar frames)
                0x2141F005, // VENDOR_MCU_TIME (1Hz RTC tick)
                0x21403475, // PHEV_SYS_EGY_FLOW (energy flow animation)
                0x11600204, // PERF_ODOMETER
                0x296034D1, // DRV_ENG_CON_SUM
                0x2840191A, // HVAC_IN_OUT_TEMP
                0x21403200, // ENGINE_COOLAN_TEMPERATURE
                0x11600309, // EV_BATTERY_LEVEL
                0x1160030C, // EV_BATTERY_INSTANTANEOUS_CHARGE_RATE
                0x11100100, // INFO_VIN (privacy)
                0x2110F030  // ECU serial/VIN vendor string (privacy)
        };
        for (int id : skip) EXCLUDED_PROPS.add(id);

        // Friendly human-readable labels for priority Q05 signals (unknown IDs log as PROP_0xXXXXXXXX)
        KNOWN_NAMES.put(0x16400B00, "DOOR_POS");
        KNOWN_NAMES.put(0x16200B02, "DOOR_LOCK");
        KNOWN_NAMES.put(0x2140096D, "TRUNK_DOOR_STATE");
        KNOWN_NAMES.put(0x2940F038, "TRUNK_DOOR_POS");
        KNOWN_NAMES.put(0x2140349E, "BCM_HOOD_STATUS");
        KNOWN_NAMES.put(0x21400964, "DOOR_LOCK_STATE");
        KNOWN_NAMES.put(0x2140096A, "DOOR_UNLOCK_STATE");
        KNOWN_NAMES.put(0x11200402, "PARKING_BRAKE_ON");
        KNOWN_NAMES.put(0x11400400, "GEAR_SELECTION");
        KNOWN_NAMES.put(0x11400409, "IGNITION_STATE");
        KNOWN_NAMES.put(0x2140F055, "REVERSE_SIGNAL");
        KNOWN_NAMES.put(0x21400A35, "TURN_LEFT_SIGNAL");
        KNOWN_NAMES.put(0x21400A37, "TURN_RIGHT_SIGNAL");
        KNOWN_NAMES.put(0x21410320, "WARNING_VEH_INDICATE");
        KNOWN_NAMES.put(0x29403431, "WARNING_VEH_INDICATE_NEW");
        KNOWN_NAMES.put(0x21413444, "IP_WARNING_MSG_NUM");
        KNOWN_NAMES.put(0x2140340F, "IP_MSG_ALERT_SOUND");
        KNOWN_NAMES.put(0x21403400, "ADAS_IACC_WORK_MODE");
        KNOWN_NAMES.put(0x21403404, "ADAS_ACC_IACCHWA_MODE");
        KNOWN_NAMES.put(0x21401327, "ADAS_ACC_WORK_MODE");
        KNOWN_NAMES.put(0x21401321, "ADAS_ACC_CRUISE_MODE");
        KNOWN_NAMES.put(0x21401326, "ADAS_ACC_SPEED_VALUE");
        KNOWN_NAMES.put(0x214112D1, "ACC_WARNING_STATE");
        KNOWN_NAMES.put(0x214112D4, "ADAS_TARGET_RANGE");
        KNOWN_NAMES.put(0x214112D6, "ADAS_ACC_TARGET_DETECT");
        KNOWN_NAMES.put(0x21413405, "ADAS_HANDS_EYES_ON_REQ");
        KNOWN_NAMES.put(0x214034A9, "ACC_VEH_START_REMIND");
        KNOWN_NAMES.put(0x21703455, "ADAS_LANE_STATUS");
        KNOWN_NAMES.put(0x2170345B, "LDW_STATUS");
        KNOWN_NAMES.put(0x214015CF, "ADAS_LAS_LDW_STATUS");
        KNOWN_NAMES.put(0x214015D2, "ADAS_LAS_LEFT_WARN");
        KNOWN_NAMES.put(0x214015D3, "ADAS_LAS_RIGHT_WARN");
        KNOWN_NAMES.put(0x214015D4, "ADAS_LAS_LEFT_LANE_STS");
        KNOWN_NAMES.put(0x214015D5, "ADAS_LAS_RIGHT_LANE_STS");
        KNOWN_NAMES.put(0x21401380, "ADAS_LAS_LDW_SHAKE");
        KNOWN_NAMES.put(0x2140132C, "ADAS_ACC_LDW_LAS_MODE");
        KNOWN_NAMES.put(0x214015DF, "ADAS_IACC_LAS_ON");
        KNOWN_NAMES.put(0x214015D8, "DRIVE_LAS_FATIGUE_ON");
        KNOWN_NAMES.put(0x21401323, "ADAS_ACC_ISA_ON");
        KNOWN_NAMES.put(0x214000A4, "AP_NAVI_SPEEDLIMIT_SIGN_ON");
        KNOWN_NAMES.put(0x214000A3, "AP_NAVI_SPEED_LIMIT_VALUE");
        KNOWN_NAMES.put(0x214000A1, "AP_NAVI_SPEED_LIMIT_TYPE");
        KNOWN_NAMES.put(0x214000A0, "AP_NAVI_SPEED_LIMIT_DIST");
        KNOWN_NAMES.put(0x21401322, "ADAS_ACC_FCW_WARN_STATE");
        KNOWN_NAMES.put(0x21401320, "ADAS_ACC_AUTOBRAKE_ON");
        KNOWN_NAMES.put(0x21401324, "ADAS_ACC_OBJENABLE_ON");
        KNOWN_NAMES.put(0x21400A39, "BODY_EMERGENCY_LIGHT");
        KNOWN_NAMES.put(0x214012E5, "APA_LAEB_NOTICE");
        KNOWN_NAMES.put(0x21403430, "ADAS_EMERGENCY_RECORD_REQ");
        KNOWN_NAMES.put(0x2140EE83, "DVR_EMERGENCY_COMMAND");
        KNOWN_NAMES.put(0x2140EE9A, "DVR_EMERGENCY_RECORD");
        KNOWN_NAMES.put(0x21200FD0, "RADAR_CRASH_OUTPUT");
        KNOWN_NAMES.put(0x214112D2, "ADAS_LCDAL_WARN");
        KNOWN_NAMES.put(0x214112D3, "ADAS_LCDAR_WARN");
        KNOWN_NAMES.put(0x2140EEC0, "AVM_OVERSPEED_WARN");
        KNOWN_NAMES.put(0x21401328, "ACC_FCW_OVERSPEED_INFO");
        KNOWN_NAMES.put(0x2140EED1, "AVM_OBJECT_DETECT_ALERT");
        KNOWN_NAMES.put(0x29403484, "BODY_DRIVE_FUNCTION");
        KNOWN_NAMES.put(0x294034C5, "DRV_FUNCTION_INFO");
        KNOWN_NAMES.put(0x29403441, "BODY_MIX_INFO");
        KNOWN_NAMES.put(0x294034D4, "IP_COMMON_FEEDBACK");
        KNOWN_NAMES.put(0x294034C2, "DRIVE_ASSIST_COMMON_SET");
        KNOWN_NAMES.put(0x2940341D, "VEHICLE_SPEED_VALID");
        KNOWN_NAMES.put(0x21403426, "BODY_ALARM_VOLUME_SET");
    }

    private Q05VhalEventLogger() {
    }

    public static boolean isExcludedProperty(int propId) {
        return EXCLUDED_PROPS.contains(propId);
    }

    public static int getKnownNameCount() {
        return KNOWN_NAMES.size();
    }

    public static String getPropertyLabel(int propId) {
        String known = KNOWN_NAMES.get(propId);
        return known != null ? known : String.format(Locale.US, "PROP_0x%08X", propId);
    }

    public static String getLastSubscribeDiag() {
        return sLastSubscribeDiag;
    }

    /**
     * Dynamically discovers ALL readable ON_CHANGE properties on the vehicle via
     * CarPropertyManager.getPropertyList() (compatible with Android 9 CarPropertyConfig
     * which exposes mChangeMode field + getMaxSampleRate() rather than getChangeMode())
     * and subscribes to every non-excluded signal.
     */
    public static int subscribeAllDiscovered(Object pm, Method mRegisterListener, Object listenerProxy) {
        if (pm == null || mRegisterListener == null || listenerProxy == null) {
            sLastSubscribeDiag = "null_args";
            return 0;
        }
        Set<Integer> subscribed = new HashSet<Integer>();
        int totalConfigs = 0;
        int failedReg = 0;
        String firstErr = "none";
        try {
            Method mGetList = pm.getClass().getMethod("getPropertyList");
            Object listObj = mGetList.invoke(pm);
            if (listObj instanceof List) {
                List<?> configs = (List<?>) listObj;
                totalConfigs = configs.size();
                Method mGetId = null;
                Method mGetAccess = null;
                Method mGetMode = null;
                Method mGetMaxRate = null;
                Field fChangeMode = null;
                boolean resolved = false;
                for (int i = 0; i < configs.size(); i++) {
                    Object cfg = configs.get(i);
                    if (cfg == null) continue;
                    if (!resolved) {
                        resolved = true;
                        Class<?> c = cfg.getClass();
                        mGetId = safeMethod(c, "getPropertyId");
                        mGetAccess = safeMethod(c, "getAccess");
                        mGetMode = safeMethod(c, "getChangeMode");
                        mGetMaxRate = safeMethod(c, "getMaxSampleRate");
                        fChangeMode = safeDeclaredField(c, "mChangeMode");
                    }
                    if (mGetId == null) break;
                    int propId = ((Integer) mGetId.invoke(cfg)).intValue();
                    int access = mGetAccess != null ? ((Integer) mGetAccess.invoke(cfg)).intValue() : 1;
                    int mode = resolveChangeMode(cfg, mGetMode, fChangeMode, mGetMaxRate);
                    // access bit 1 = READ (1=READ, 3=READ_WRITE); mode 1 = ON_CHANGE (0=STATIC, 2=CONTINUOUS)
                    if ((access & 1) == 0 || mode == 2 || EXCLUDED_PROPS.contains(propId)) continue;
                    if (subscribed.add(propId)) {
                        String err = invokeRegister(pm, mRegisterListener, listenerProxy, propId);
                        if (err != null) {
                            subscribed.remove(propId);
                            failedReg++;
                            if ("none".equals(firstErr)) firstErr = err;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            firstErr = "list:" + describeThrowable(t);
        }
        // Ensure all priority KNOWN_NAMES (including TSR speed-limit & left/right LDW signals)
        // are subscribed even if their config mode is CONTINUOUS (deduplicated at 2Hz, zero spam)
        for (Integer propIdObj : KNOWN_NAMES.keySet()) {
            int propId = propIdObj.intValue();
            if (EXCLUDED_PROPS.contains(propId) || !subscribed.add(propId)) continue;
            String err = invokeRegister(pm, mRegisterListener, listenerProxy, propId, 0.0f);
            if (err != null) {
                err = invokeRegister(pm, mRegisterListener, listenerProxy, propId, 2.0f);
            }
            if (err != null) {
                subscribed.remove(propId);
                failedReg++;
                if ("none".equals(firstErr)) firstErr = err;
            }
        }
        sLastSubscribeDiag = "configs=" + totalConfigs + ",ok=" + subscribed.size()
                + ",fail=" + failedReg + ",err=" + firstErr;
        return subscribed.size();
    }

    private static Method safeMethod(Class<?> cls, String name) {
        try {
            return cls.getMethod(name);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Field safeDeclaredField(Class<?> cls, String name) {
        try {
            Field f = cls.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int resolveChangeMode(Object cfg, Method mGetMode, Field fChangeMode, Method mGetMaxRate) {
        if (mGetMode != null) {
            try {
                return ((Integer) mGetMode.invoke(cfg)).intValue();
            } catch (Throwable ignored) {
            }
        }
        if (fChangeMode != null) {
            try {
                return fChangeMode.getInt(cfg);
            } catch (Throwable ignored) {
            }
        }
        if (mGetMaxRate != null) {
            try {
                float maxRate = ((Float) mGetMaxRate.invoke(cfg)).floatValue();
                return maxRate > 0.0f ? 2 : 1;
            } catch (Throwable ignored) {
            }
        }
        return 1;
    }

    private static String invokeRegister(Object pm, Method mReg, Object proxy, int propId) {
        return invokeRegister(pm, mReg, proxy, propId, 0.0f);
    }

    private static String invokeRegister(Object pm, Method mReg, Object proxy, int propId, float rate) {
        try {
            Object ret = mReg.invoke(pm, proxy, propId, rate);
            if (ret instanceof Boolean && !((Boolean) ret).booleanValue()) {
                return "ret_false@0x" + Integer.toHexString(propId);
            }
            return null;
        } catch (Throwable t) {
            return describeThrowable(t) + "@0x" + Integer.toHexString(propId);
        }
    }

    private static String describeThrowable(Throwable t) {
        Throwable cur = t;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        String m = cur.getMessage();
        return cur.getClass().getSimpleName() + (m != null && !m.isEmpty() ? ":" + m : "");
    }

    /** Records a deduplicated, rate-guarded [VHAL_EVENT] line whenever any subscribed property changes. */
    public static void onPropertyEvent(Context ctx, int propId, int areaId, Object rawValue) {
        if (rawValue == null || ctx == null || EXCLUDED_PROPS.contains(propId)) return;

        String formatted = formatValue(rawValue);
        long key = (((long) propId) << 32) | (areaId & 0xFFFFFFFFL);
        String prev = LAST_VALUES.put(key, formatted);
        if (formatted.equals(prev)) return;

        // Zero-latency interrupt dispatch to Smart Broadcast & ACC Edge Glow BEFORE log rate-limiter!
        try {
            SmartBroadcastEngine.getInstance().onVhalEvent(ctx, propId, areaId, prev, formatted);
        } catch (Throwable ignored) {
        }

        long now = SystemClock.elapsedRealtime();
        RateState rs = RATE_STATES.get(propId);
        if (rs == null) {
            rs = new RateState();
            rs.windowStartMs = now;
            RATE_STATES.put(propId, rs);
        }
        synchronized (rs) {
            if (rs.throttled) {
                if (now - rs.lastAllowedMs < THROTTLE_GAP_MS) return;
                rs.lastAllowedMs = now;
            } else {
                if (now - rs.windowStartMs > BURST_WINDOW_MS) {
                    rs.windowStartMs = now;
                    rs.countInWindow = 1;
                } else {
                    rs.countInWindow++;
                    if (rs.countInWindow > BURST_LIMIT) {
                        rs.throttled = true;
                        rs.lastAllowedMs = now;
                    }
                }
            }
        }

        String name = getPropertyLabel(propId);
        String hexId = String.format(Locale.US, "0x%08X", propId);
        String transition = (prev == null) ? ("init=" + formatted) : (prev + " -> " + formatted);
        String ts = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
        String line = ts + " [VHAL_EVENT] " + name + "(" + hexId + ") area=" + areaId + ": " + transition;
        CarFullLogCollector.getInstance().appendRawLogLine(ctx, line);
    }

    public static String formatValue(Object val) {
        if (val == null) return "null";
        if (val.getClass().isArray()) {
            int len = Array.getLength(val);
            int limit = Math.min(len, 16);
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < limit; i++) {
                if (i > 0) sb.append(',');
                sb.append(Array.get(val, i));
            }
            if (len > limit) sb.append(",...(").append(len).append(')');
            sb.append(']');
            return sb.toString();
        }
        return String.valueOf(val);
    }
}
