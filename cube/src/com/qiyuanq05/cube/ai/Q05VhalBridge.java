package com.qiyuanq05.cube.ai;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Native Q05 CarService / VHAL reflection bridge.
 * Package com.qiyuanq05.cube is present in CarServiceConstant.PKG_FOR_CD569 on Q05 headunits,
 * enabling millisecond-latency, zero-UI-flicker direct VHAL reads & writes for:
 *   - Driving Mode (Eco / Normal / Sport / Custom) & PHEV Energy Mode (EV / HEV / Smart / ForceSave)
 *   - Air Conditioning (Power, Temp, Fan, Inner/Outer Circulation, A/C, AUTO, Defrost, WindDir, Seats)
 *   - 360 AVM Panoramic View (Open/Close, 2D/3D, Transparent Chassis)
 *   - Windows, Sunroof, Sunshade, Trunk, Ambient Light, Steering EPS, Screen Brightness
 *   - Real-time Telemetry Snapshot (SOC, Range, Speed, Gear, Drive Mode, AC State)
 *
 * Uses pure reflection over android.car.Car (no compile-time jar dependency) and auto-reconnects
 * after STR sleep/wake cycles.
 */
public final class Q05VhalBridge {

    // ---- Verified Q05 LIVE VHAL Property IDs (cross-checked against dumpsys_car_service & APKs) ----
    // Drive & PHEV Powertrain
    public static final int PROP_PHEV_DRV_MODE_SET = 0x294034B7;       // area 1: 1=ECO,2=NORMAL,3=SPORT,4=CUSTOM; area 2: forcePure 2=ON,1=OFF
    public static final int PROP_DRIVE_ENGINE_POWER_MODE = 0x21400FA0; // area 0: 1=NORMAL,2=ECO,3=SPORT,4=SNOW
    public static final int PROP_PHEV_DRV_MODE = 0x21403474;           // area 0: 1=EV,2=HEV,5=SMART(iEM),6=SPECIAL(ForceSave),7=PHEV
    public static final int PROP_PHEV_COAST_LEVEL_REQ = 0x2140346C;    // area 0: 1=STANDARD,2=STRONG,3=WEAK
    public static final int PROP_PHEV_SAVE_TARGET_SOC = 0x2140346F;    // area 0: target SOC % (20..80)
    public static final int PROP_DRIVE_SWC_EPS_MODE = 0x21401004;      // area 0: 1=NORMAL,2=LIGHT,3=SPORT

    // HVAC / Air Conditioning
    public static final int PROP_HVAC_POWER_ON = 0x15400510;           // area 15 (front): read 2=ON/1=OFF, write 3=REQUEST(toggle)
    public static final int PROP_HVAC_RECIRC_ON = 0x15400508;          // area 15: 0=INNER_LOOP, 1=OUTSIDE_LOOP, 2=AUTO_LOOP, 3=REQUEST
    public static final int PROP_HVAC_TEMP_SET = 0x15600503;           // Float, area 1=driver, 4=passenger, 15=front
    public static final int PROP_HVAC_FAN_SPEED_ADJUST = 0x25401908;   // Int, area 15: 1..8
    public static final int PROP_HVAC_FAN_SPEED_ACK = 0x15400514;      // Int RO, area 15: current fan level
    public static final int PROP_HVAC_AC_ON = 0x15400505;              // area 15: read 2=ON, write 3=REQUEST
    public static final int PROP_HVAC_MAX_AC_ON = 0x15400506;          // area 15: read 2=ON, write 3=REQUEST
    public static final int PROP_HVAC_AUTO_ON = 0x1540050A;            // area 15: read 2=ON, write 3=REQUEST
    public static final int PROP_HVAC_DEFROSTER_ON = 0x13400504;       // area 1=front, 2=rear: 2=ON, 1=OFF
    public static final int PROP_HVAC_FAN_DIRECTION = 0x15400501;      // area 15: 1=FACE,2=FOOT,3=FACE_FOOT,4=DEFROST,5=FOOT_DEFROST
    public static final int PROP_HVAC_SEAT_HEAT = 0x1540050B;          // area 1=driver, 4=passenger: 0..3
    public static final int PROP_HVAC_SEAT_VENT = 0x15400513;          // area 1=driver, 4=passenger: 0..3
    public static final int PROP_HVAC_ION_GENERATOR = 0x21401909;      // area 0: 2=ON, 1=OFF
    public static final int PROP_HVAC_ECO_MODE = 0x294034CA;           // area 0: toggle 3
    public static final int PROP_HVAC_NATURAL_WIND = 0x294034C9;       // area 0: toggle 3
    public static final int PROP_HVAC_IN_OUT_TEMP = 0x2840191A;        // area 1=inside, 2=outside

    // 360 AVM
    public static final int PROP_AVM_DISPLAY_SWITCH = 0x2140EEB4;      // area 0: 1=ON, 0=OFF
    public static final int PROP_AVM_DISPLAY_FORM = 0x2140EEB9;        // area 0
    public static final int PROP_AVM_3D_ENABLE = 0x2140EEBB;           // area 0: 1=3D, 0=2D
    public static final int PROP_AVM_TRANSPARENT_CAR = 0x2140EEC1;     // area 0: 1=ON, 0=OFF

    // Body / Cabin / Display
    public static final int PROP_WINDOW_POS = 0x13400BC0;              // area 16=FL, 64=FR, 256=RL, 1024=RR, 1360=ALL (0..100)
    public static final int PROP_SUNROOF_CONTROL = 0x2140F036;         // area 0: 0=close, 50=half, 100=open, 101=tilt
    public static final int PROP_SUNSHADE_SET = 0x2140F037;            // area 0: 0=close, 50=half, 100=open
    public static final int PROP_TRUNK_DOOR_POS = 0x2940F038;          // area 0
    public static final int PROP_ATMO_BRIGHT = 0x21400A22;             // area 0
    public static final int PROP_ATMO_COLOR = 0x21400A23;              // area 0
    public static final int PROP_DISPLAY_BRIGHTNESS = 0x11400A03;      // area 0 (0..100)

    // Telemetry Read-Only (ALL 100% verified LIVE on Q05 PropertyHalService + APK bytecode)
    public static final int PROP_VEHICLE_SPEED = 0x11600207;           // Float (km/h)
    public static final int PROP_VEHICLE_SPEED_VALID = 0x2940341D;     // Int (area 0: 0=valid)
    public static final int PROP_DRIVE_ASSIST_COMMON_SET = 0x294034C2; // Int (area 0=READY, area 2=AVAS enable 1/0)
    public static final int AREA_AVAS_ENABLE = 2;
    public static final int PROP_BODY_ALARM_VOLUME_SET = 0x21403426;   // Int (0=low, 1=mid, 2=high)
    public static final int PROP_PERF_ODOMETER = 0x11600204;           // Float (km)
    public static final int PROP_GEAR_SELECTION = 0x11400400;          // Int (4=P,2=R,1=N,8=D)
    public static final int PROP_ENGINE_RPM = 0x11600305;              // Float (RPM, fs 0.2..1.0Hz)
    public static final int PROP_ENGINE_COOLANT_TEMP = 0x21403200;     // Int (raw*0.75 - 48.0 ℃, 255=invalid)
    public static final int PROP_DRIVE_ENGINE_STATUS = 0x21400FA3;     // Int (0=熄火,1=启动中,2=运行中,3=停机)
    public static final int PROP_PHEV_DISPLAY_SOC = 0x294034C1;          // Int (%, area=5: IflytekCarInfo getPHEV_Charge_DIS 真实动力电池电量)
    public static final int AREA_PHEV_DISPLAY_SOC = 5;
    public static final int PROP_BCM_SOC = 0x21403424;                 // Int (%, 12V BCM 蓄电池荷电状态)
    public static final int PROP_EV_REMAINING = 0x214034B4;            // Int (km, 当前选定口径的纯电续航)
    public static final int PROP_RANGE_REMAINING = 0x11600308;         // Float (km)
    public static final int PROP_FUEL_LEVEL = 0x11600307;              // Float
    public static final int PROP_FUEL_LEVEL_LOW = 0x11200405;          // Boolean
    public static final int PROP_BODY_FUEL_REMAINING = 0x21400A83;     // Int (WT_IncallCommonService: mFuelLevel)
    public static final int PROP_BATTERY_12V_VOLT = 0x21400A82;        // Int (12V蓄电池电压, BODY_BATTERY_U_BATT_INFO)
    public static final int PROP_CAR_VOLTAGE_STATUS = 0x2140F063;      // Int (整车电压状态, CAR_VOLTAGE_STATUS)
    public static final int PROP_PHEV_SYS_EGY_FLOW = 0x21403475;       // Int (PHEV能量流)
    public static final int PROP_PHEV_STATUS_FEEDBACK = 0x294034CF;    // Int multi-area: 9=本次油耗,10=本次电耗,12=本次里程,13=本次均速,18=长期电耗,19=长期油耗
    public static final int PROP_NIGHT_MODE = 0x11200407;              // Boolean/Int (1=Night, 0=Day)
    public static final int PROP_MCU_VERSION = 0x211015EF;             // String (Q05 MCU version)
    public static final int PROP_DSP_VERSION = 0x21103464;             // String (Q05 DSP version)
    public static final int PROP_HW_VERSION = 0x2110F031;              // String (Q05 HW version)

    // Area Constants
    public static final int AREA_GLOBAL = 0;
    public static final int AREA_SEAT_DRIVER = 1;
    public static final int AREA_SEAT_PASSENGER = 4;
    public static final int AREA_SEAT_FRONT_ROW = 15;
    public static final int AREA_WIN_FRONT_DEFROST = 1;
    public static final int AREA_WIN_REAR_DEFROST = 2;
    public static final int AREA_WIN_FL = 16;
    public static final int AREA_WIN_FR = 64;
    public static final int AREA_WIN_RL = 256;
    public static final int AREA_WIN_RR = 1024;
    public static final int AREA_WIN_ALL = 1360;

    // Enum Constants (verified from WT_IncallVehicleSetting & android.car.jar)
    public static final int PHEV_STYLE_ECO = 1;
    public static final int PHEV_STYLE_NORMAL = 2;
    public static final int PHEV_STYLE_SPORT = 3;
    public static final int PHEV_STYLE_CUSTOM = 4;

    public static final int PHEV_ENERGY_EV = 1;
    public static final int PHEV_ENERGY_HEV = 2;
    public static final int PHEV_ENERGY_SMART = 5;
    public static final int PHEV_ENERGY_FORCE_SAVE = 6;
    public static final int PHEV_ENERGY_PHEV = 7;

    public static final int RECYCLE_STANDARD = 1;
    public static final int RECYCLE_STRONG = 2;
    public static final int RECYCLE_WEAK = 3;

    public static final int HVAC_VAL_OFF = 1;
    public static final int HVAC_VAL_ON = 2;
    public static final int HVAC_VAL_REQUEST = 3;

    public static final int RECIRC_INNER = 0;
    public static final int RECIRC_OUTER = 1;
    public static final int RECIRC_AUTO = 2;
    public static final int RECIRC_REQUEST = 3;

    private static final long CONNECT_TIMEOUT_MS = 3_500L;
    private static final long WRITE_SETTLE_MS = 160L;

    private static volatile Q05VhalBridge sInstance;

    private final Context appContext;
    private final Object lock = new Object();

    private Object carObj;
    private volatile Object propertyMgr;
    private volatile Object sensorMgr;
    private volatile Object clusterMgr;
    private Method mGetProperty;
    private Method mSetProperty;
    private Method mSetInt;
    private Method mSetFloat;
    private Method mSetBool;
    private Method mRegisterListener;
    private Method mGetLatestSensorEvent;
    private volatile String lastError = "";

    public interface TelemetryUpdateListener {
        void onTelemetryChanged();
    }

    private static final CopyOnWriteArraySet<TelemetryUpdateListener> TELEMETRY_LISTENERS =
            new CopyOnWriteArraySet<TelemetryUpdateListener>();

    public static void addTelemetryUpdateListener(TelemetryUpdateListener listener) {
        if (listener != null) TELEMETRY_LISTENERS.add(listener);
    }

    public static void removeTelemetryUpdateListener(TelemetryUpdateListener listener) {
        if (listener != null) TELEMETRY_LISTENERS.remove(listener);
    }

    private static void notifyTelemetryListeners() {
        for (TelemetryUpdateListener l : TELEMETRY_LISTENERS) {
            try {
                l.onTelemetryChanged();
            } catch (Throwable ignored) {
            }
        }
    }

    // Live event-pushed cache (instant <1ms dashboard refresh without blocking Binder IPC)
    private volatile Float cachedSpeedKmh = null;
    private volatile Integer cachedGear = null;
    private volatile Float cachedRpm = null;
    private volatile Integer cachedCoolantRaw = null;
    private volatile Integer cachedEngineStatus = null;
    private volatile Integer cachedPhevSoc = null;
    private volatile Integer cachedBcmSoc = null;
    private volatile Integer cachedEvRange = null;
    private volatile Float cachedTotalRangeKm = null;
    private volatile Float cachedOdometerKm = null;
    private volatile Integer cachedBatt12vRaw = null;
    private volatile Integer cachedVoltStatus = null;
    private volatile Float cachedFuelLevel = null;
    private volatile Integer cachedBodyFuel = null;
    private volatile Boolean cachedFuelLow = null;
    private volatile Float cachedTripFuel = null;
    private volatile Float cachedTripElec = null;
    private volatile Float cachedTripMile = null;
    private volatile Integer cachedDriveStyle = null;
    private volatile Integer cachedEnergyMode = null;
    private volatile Integer cachedAcPower = null;
    private volatile Float cachedDriverTemp = null;
    private volatile Integer cachedAcFan = null;
    private volatile Integer cachedAcRecirc = null;
    private volatile Integer cachedInTempRaw = null;
    private volatile Integer cachedOutTempRaw = null;
    private volatile boolean diagLoggedOnce = false;
    private volatile long cachedEngineOffSinceMs = 0L;
    private volatile boolean mcuLogBootScanDone = false;
    private static final long MCU_BAT_12V_TTL_MS = 60L * 60L * 1000L;
    private static volatile Float sMcuLogBatt12v = null;
    private static volatile long sMcuLogBatt12vMs = 0L;

    /** Feeds real hardware 12V voltage parsed from MCU log (e.g. no_rmu_bat12v=139 -> 13.9V). */
    public static void updateMcuLogBattery12v(float volts) {
        updateMcuLogBattery12v(null, volts);
    }

    public static void updateMcuLogBattery12v(Context ctx, float volts) {
        if (!Float.isNaN(volts) && volts >= 8.0f && volts <= 18.0f) {
            Float prev = sMcuLogBatt12v;
            long now = System.currentTimeMillis();
            sMcuLogBatt12v = volts;
            sMcuLogBatt12vMs = now;
            if (ctx != null && (prev == null || Math.abs(prev - volts) >= 0.1f)) {
                try {
                    new com.qiyuanq05.cube.ToolboxPrefs(ctx).saveLastMcuBattery12v(volts, now);
                } catch (Throwable ignored) {
                }
            }
            if (prev == null || Math.abs(prev - volts) >= 0.05f) {
                notifyTelemetryListeners();
            }
        }
    }

    public static Float getMcuLogBattery12v() {
        Float v = sMcuLogBatt12v;
        if (v == null) return null;
        if (System.currentTimeMillis() - sMcuLogBatt12vMs > MCU_BAT_12V_TTL_MS) return null;
        return v;
    }

    private Float getMcuLogBattery12vWithPersist() {
        Float v = getMcuLogBattery12v();
        if (v != null) return v;
        if (appContext != null) {
            try {
                Float saved = new com.qiyuanq05.cube.ToolboxPrefs(appContext).getSavedMcuBattery12v(MCU_BAT_12V_TTL_MS);
                if (saved != null) {
                    sMcuLogBatt12v = saved;
                    sMcuLogBatt12vMs = System.currentTimeMillis();
                    return saved;
                }
            } catch (Throwable ignored) {
            }
            if (!mcuLogBootScanDone) {
                mcuLogBootScanDone = true;
                scanLogcatForMcuBatt12vAsync();
            }
        }
        return null;
    }

    private void scanLogcatForMcuBatt12vAsync() {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                Process proc = null;
                java.io.BufferedReader br = null;
                try {
                    proc = new ProcessBuilder("logcat", "-d", "-t", "600", "-s", "McuDataM#2.5.0324:V", "*:S")
                            .redirectErrorStream(true).start();
                    br = new java.io.BufferedReader(new java.io.InputStreamReader(proc.getInputStream()));
                    String line;
                    float latest = Float.NaN;
                    while ((line = br.readLine()) != null) {
                        float v = com.qiyuanq05.cube.LogNoiseFilter.extractMcuBat12vVolts(line);
                        if (!Float.isNaN(v)) latest = v;
                    }
                    if (!Float.isNaN(latest)) {
                        updateMcuLogBattery12v(appContext, latest);
                    }
                } catch (Throwable ignored) {
                } finally {
                    try { if (br != null) br.close(); } catch (Throwable ignored) {}
                    try { if (proc != null) proc.destroy(); } catch (Throwable ignored) {}
                }
            }
        }, "catool-mcu12v-scan");
        t.setDaemon(true);
        t.start();
    }

    private Q05VhalBridge(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public static Q05VhalBridge getInstance(Context context) {
        if (sInstance == null) {
            synchronized (Q05VhalBridge.class) {
                if (sInstance == null) {
                    sInstance = new Q05VhalBridge(context);
                }
            }
        }
        return sInstance;
    }

    public boolean isConnected() {
        return propertyMgr != null;
    }

    public String getLastError() {
        return lastError;
    }

    public boolean ensureConnected() {
        // 轻量 12V 电压日志订阅（与全量日志开关解耦，不落盘不上传）
        try {
            McuBatteryLogFeed.ensureStarted(appContext);
        } catch (Throwable ignored) {
        }
        if (propertyMgr != null) {
            return true;
        }
        synchronized (lock) {
            if (propertyMgr != null) {
                return true;
            }
            return connectLocked();
        }
    }

    public boolean reconnect() {
        synchronized (lock) {
            disconnectLocked();
            return connectLocked();
        }
    }

    private void disconnectLocked() {
        if (carObj != null) {
            try {
                Method disc = carObj.getClass().getMethod("disconnect");
                disc.invoke(carObj);
            } catch (Throwable ignored) {
            }
            carObj = null;
        }
        propertyMgr = null;
        sensorMgr = null;
        clusterMgr = null;
        mGetProperty = null;
        mSetProperty = null;
        mSetInt = null;
        mSetFloat = null;
        mSetBool = null;
        mRegisterListener = null;
        mGetLatestSensorEvent = null;
    }

    private boolean connectLocked() {
        try {
            Class<?> carClass = Class.forName("android.car.Car");
            Method createCar = carClass.getMethod("createCar", Context.class, ServiceConnection.class);
            Method connect = carClass.getMethod("connect");
            final Method getCarManager = carClass.getMethod("getCarManager", String.class);

            final Object[] holder = new Object[1];
            ServiceConnection conn = new ServiceConnection() {
                @Override
                public void onServiceConnected(ComponentName name, IBinder service) {
                    try {
                        Object c = holder[0];
                        if (c != null) {
                            Object pm = getCarManager.invoke(c, "property");
                            if (pm != null) {
                                resolveMethods(pm.getClass());
                                propertyMgr = pm;
                                subscribeLiveTelemetryLocked(pm);
                            }
                            try {
                                Object sm = getCarManager.invoke(c, "sensor");
                                if (sm != null) {
                                    sensorMgr = sm;
                                    mGetLatestSensorEvent = sm.getClass().getMethod("getLatestSensorEvent", int.class);
                                }
                            } catch (Throwable ignored) {
                            }
                            try {
                                Object cm = getCarManager.invoke(c, "instrument_panel");
                                if (cm != null) {
                                    clusterMgr = cm;
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    } catch (Throwable t) {
                        lastError = "获取 CarPropertyManager 失败: " + rootCauseMsg(t);
                    }
                }

                @Override
                public void onServiceDisconnected(ComponentName name) {
                    propertyMgr = null;
                }
            };

            Object c = createCar.invoke(null, appContext, conn);
            holder[0] = c;
            carObj = c;
            connect.invoke(c);

            long deadline = System.currentTimeMillis() + CONNECT_TIMEOUT_MS;
            while (propertyMgr == null && System.currentTimeMillis() < deadline) {
                try {
                    Thread.sleep(50L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            if (propertyMgr == null) {
                lastError = "CarService 连接超时（请确认本机运行于启源车机且包名为 com.qiyuanq05.cube）";
                return false;
            }
            lastError = "";
            return true;
        } catch (Throwable t) {
            lastError = "CarService 不可用: " + rootCauseMsg(t);
            return false;
        }
    }

    private void resolveMethods(Class<?> cls) {
        for (Method m : cls.getMethods()) {
            String n = m.getName();
            int pc = m.getParameterTypes().length;
            if ("getProperty".equals(n) && pc == 2) {
                mGetProperty = m;
            } else if ("setProperty".equals(n) && pc == 4) {
                mSetProperty = m;
            } else if ("setIntProperty".equals(n) && pc == 3) {
                mSetInt = m;
            } else if ("setFloatProperty".equals(n) && pc == 3) {
                mSetFloat = m;
            } else if ("setBooleanProperty".equals(n) && pc == 3) {
                mSetBool = m;
            } else if ("registerListener".equals(n) && pc == 3) {
                mRegisterListener = m;
            }
        }
    }

    private void subscribeLiveTelemetryLocked(Object pm) {
        if (pm == null || mRegisterListener == null) return;
        try {
            Class<?> listenerIface = mRegisterListener.getParameterTypes()[0];
            if (!listenerIface.isInterface()) return;
            Object proxy = Proxy.newProxyInstance(
                    listenerIface.getClassLoader(),
                    new Class<?>[] { listenerIface },
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object p, Method method, Object[] args) {
                            String mName = method.getName();
                            if ("hashCode".equals(mName)) {
                                return Integer.valueOf(System.identityHashCode(p));
                            }
                            if ("equals".equals(mName)) {
                                return Boolean.valueOf(args != null && args.length == 1 && p == args[0]);
                            }
                            if ("toString".equals(mName)) {
                                return "Q05VhalListenerProxy@" + Integer.toHexString(System.identityHashCode(p));
                            }
                            if ("onChangeEvent".equals(mName) && args != null && args.length >= 1 && args[0] != null) {
                                handleLivePropertyEvent(args[0]);
                            }
                            return null;
                        }
                    });
            // Subscribe live dashboard telemetry so speed/RPM/gear/mode/powertrain push in real time
            safeSubscribe(pm, proxy, PROP_VEHICLE_SPEED, 4.0f);
            safeSubscribe(pm, proxy, PROP_VEHICLE_SPEED_VALID, 0.0f);
            safeSubscribe(pm, proxy, PROP_ENGINE_RPM, 1.0f);
            safeSubscribe(pm, proxy, PROP_GEAR_SELECTION, 0.0f);
            safeSubscribe(pm, proxy, PROP_ENGINE_COOLANT_TEMP, 0.0f);
            safeSubscribe(pm, proxy, PROP_DRIVE_ENGINE_STATUS, 0.0f);
            safeSubscribe(pm, proxy, PROP_PHEV_DISPLAY_SOC, 0.0f);
            safeSubscribe(pm, proxy, PROP_EV_REMAINING, 0.0f);
            safeSubscribe(pm, proxy, PROP_BCM_SOC, 0.0f);
            safeSubscribe(pm, proxy, PROP_BATTERY_12V_VOLT, 0.0f);
            safeSubscribe(pm, proxy, PROP_CAR_VOLTAGE_STATUS, 0.0f);
            safeSubscribe(pm, proxy, PROP_FUEL_LEVEL, 0.0f);
            safeSubscribe(pm, proxy, PROP_BODY_FUEL_REMAINING, 0.0f);
            safeSubscribe(pm, proxy, PROP_PHEV_DRV_MODE_SET, 0.0f);
            safeSubscribe(pm, proxy, PROP_PHEV_DRV_MODE, 0.0f);
            safeSubscribe(pm, proxy, PROP_HVAC_IN_OUT_TEMP, 0.0f);
            final Object pmRef = pm;
            final Method regRef = mRegisterListener;
            final Object proxyRef = proxy;
            Thread subThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    int evtCount = Q05VhalEventLogger.subscribeAllDiscovered(pmRef, regRef, proxyRef);
                    com.qiyuanq05.cube.CarFullLogCollector.getInstance().appendRawLogLine(
                            appContext, "[VHAL_EVENT] Full-vehicle auto-discovery subscribed "
                                    + evtCount + " ON_CHANGE VHAL properties ("
                                    + Q05VhalEventLogger.getLastSubscribeDiag() + ")");
                }
            }, "catool-vhal-sub-all");
            subThread.setDaemon(true);
            subThread.start();
        } catch (Throwable ignored) {
        }
    }

    private void safeSubscribe(Object pm, Object proxy, int propId, float rate) {
        try {
            mRegisterListener.invoke(pm, proxy, propId, rate);
        } catch (Throwable ignored) {
        }
    }

    private void handleLivePropertyEvent(Object carPropValue) {
        try {
            Method mId = carPropValue.getClass().getMethod("getPropertyId");
            Method mVal = carPropValue.getClass().getMethod("getValue");
            int propId = ((Integer) mId.invoke(carPropValue)).intValue();
            int areaId = 0;
            try {
                Method mArea = carPropValue.getClass().getMethod("getAreaId");
                areaId = ((Integer) mArea.invoke(carPropValue)).intValue();
            } catch (Throwable ignored) {
            }
            Object val = mVal.invoke(carPropValue);
            if (val == null) return;
            Q05VhalEventLogger.onPropertyEvent(appContext, propId, areaId, val);
            if (propId == PROP_VEHICLE_SPEED || propId == PROP_DRIVE_ENGINE_STATUS
                    || propId == PROP_GEAR_SELECTION || propId == PROP_VEHICLE_SPEED_VALID) {
                try {
                    ExteriorAudioEngine.getInstance().onVhalVehicleSignal(appContext, propId, areaId, val);
                } catch (Throwable ignored) {
                }
            }
            boolean dashboardChanged = false;
            switch (propId) {
                case PROP_VEHICLE_SPEED:
                    if (val instanceof Number) { cachedSpeedKmh = ((Number) val).floatValue(); dashboardChanged = true; }
                    break;
                case PROP_GEAR_SELECTION:
                    if (val instanceof Number) { cachedGear = ((Number) val).intValue(); dashboardChanged = true; }
                    break;
                case PROP_ENGINE_RPM:
                    if (val instanceof Number) {
                        float r = ((Number) val).floatValue();
                        Integer st = cachedEngineStatus;
                        if (st != null && (st == 0 || st == 3) && r < 450f) {
                            r = 0f;
                        }
                        cachedRpm = r;
                        dashboardChanged = true;
                    }
                    break;
                case PROP_ENGINE_COOLANT_TEMP:
                    if (val instanceof Number) { cachedCoolantRaw = ((Number) val).intValue(); dashboardChanged = true; }
                    break;
                case PROP_DRIVE_ENGINE_STATUS:
                    if (val instanceof Number) {
                        int engSt = ((Number) val).intValue();
                        cachedEngineStatus = engSt;
                        if (engSt == 0 || engSt == 3) {
                            if (cachedEngineOffSinceMs == 0L) {
                                cachedEngineOffSinceMs = System.currentTimeMillis();
                            }
                            if (cachedRpm != null && cachedRpm < 450f) {
                                cachedRpm = 0f;
                            }
                        } else {
                            cachedEngineOffSinceMs = 0L;
                        }
                        dashboardChanged = true;
                    }
                    break;
                case PROP_PHEV_DISPLAY_SOC:
                    if (val instanceof Number && areaId == AREA_PHEV_DISPLAY_SOC) {
                        int sv = ((Number) val).intValue();
                        if (sv >= 0 && sv <= 100) { cachedPhevSoc = sv; dashboardChanged = true; }
                    }
                    break;
                case PROP_EV_REMAINING:
                    if (val instanceof Number) { cachedEvRange = ((Number) val).intValue(); dashboardChanged = true; }
                    break;
                case PROP_BCM_SOC:
                    if (val instanceof Number) {
                        int b = ((Number) val).intValue();
                        if (b >= 0 && b <= 100) { cachedBcmSoc = b; dashboardChanged = true; }
                    }
                    break;
                case PROP_BATTERY_12V_VOLT:
                    if (val instanceof Number) { cachedBatt12vRaw = ((Number) val).intValue(); dashboardChanged = true; }
                    break;
                case PROP_CAR_VOLTAGE_STATUS:
                    if (val instanceof Number) { cachedVoltStatus = ((Number) val).intValue(); dashboardChanged = true; }
                    break;
                case PROP_FUEL_LEVEL:
                    if (val instanceof Number) cachedFuelLevel = ((Number) val).floatValue();
                    break;
                case PROP_BODY_FUEL_REMAINING:
                    if (val instanceof Number) cachedBodyFuel = ((Number) val).intValue();
                    break;
                case PROP_PHEV_DRV_MODE_SET:
                    if (val instanceof Number && areaId == 1) { cachedDriveStyle = ((Number) val).intValue(); dashboardChanged = true; }
                    break;
                case PROP_PHEV_DRV_MODE:
                    if (val instanceof Number) { cachedEnergyMode = ((Number) val).intValue(); dashboardChanged = true; }
                    break;
                case PROP_HVAC_IN_OUT_TEMP:
                    if (val instanceof Number) {
                        if (areaId == 1) { cachedInTempRaw = ((Number) val).intValue(); dashboardChanged = true; }
                        else if (areaId == 2) { cachedOutTempRaw = ((Number) val).intValue(); dashboardChanged = true; }
                    }
                    break;
                default:
                    break;
            }
            if (dashboardChanged) {
                notifyTelemetryListeners();
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Resolves an InCall server IBinder via Q05's live com.incall.SVR_MNG_SERVICE (ISvrManager).
     * Transaction 6 = getServer(String name) : IBinder (verified from IflytekSpeechClient).
     */
    public static IBinder getIncallServerBinder(String serverName) {
        if (serverName == null || serverName.isEmpty()) return null;
        Parcel data = null;
        Parcel reply = null;
        try {
            Class<?> smClass = Class.forName("android.os.ServiceManager");
            Method getSvc = smClass.getMethod("getService", String.class);
            IBinder svrMgr = (IBinder) getSvc.invoke(null, "com.incall.SVR_MNG_SERVICE");
            if (svrMgr == null) return null;
            data = Parcel.obtain();
            reply = Parcel.obtain();
            data.writeInterfaceToken("com.incall.serversdk.server.ISvrManager");
            data.writeString(serverName);
            if (!svrMgr.transact(6, data, reply, 0)) return null;
            reply.readException();
            return reply.readStrongBinder();
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (reply != null) try { reply.recycle(); } catch (Throwable ignored) {}
            if (data != null) try { data.recycle(); } catch (Throwable ignored) {}
        }
    }

    /** Queries IUpgradeManager.getBatteryVoltage() (transaction 9 on com.incall.update.server). */
    private Float readUpgradeManagerBatteryVoltage() {
        Parcel data = null;
        Parcel reply = null;
        try {
            IBinder upd = getIncallServerBinder("com.incall.update.server");
            if (upd == null) return null;
            data = Parcel.obtain();
            reply = Parcel.obtain();
            data.writeInterfaceToken("com.incall.serversdk.ota.IUpgradeManager");
            if (!upd.transact(9, data, reply, 0)) return null;
            reply.readException();
            float raw = reply.readFloat();
            return Float.isNaN(raw) ? null : raw;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (reply != null) try { reply.recycle(); } catch (Throwable ignored) {}
            if (data != null) try { data.recycle(); } catch (Throwable ignored) {}
        }
    }

    private Object readSensorFallback(int sensorType, boolean wantFloat) {
        Object sm = sensorMgr;
        Method m = mGetLatestSensorEvent;
        if (sm == null || m == null) return null;
        try {
            Object evt = m.invoke(sm, sensorType);
            if (evt == null) return null;
            if (wantFloat) {
                Object fv = evt.getClass().getField("floatValues").get(evt);
                if (fv instanceof float[] && ((float[]) fv).length > 0) {
                    return ((float[]) fv)[0];
                }
            } else {
                Object iv = evt.getClass().getField("intValues").get(evt);
                if (iv instanceof int[] && ((int[]) iv).length > 0) {
                    return ((int[]) iv)[0];
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public int[] readIntArray(int propId, int areaId) {
        return toIntArray(readRaw(propId, areaId));
    }

    public Boolean readBoolean(int propId, int areaId) {
        Object v = readRaw(propId, areaId);
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).intValue() != 0;
        return null;
    }

    public String readString(int propId, int areaId) {
        Object v = readRaw(propId, areaId);
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }

    public Boolean isVehicleNightMode() {
        if (!isConnected()) return null;
        return readBoolean(PROP_NIGHT_MODE, AREA_GLOBAL);
    }

    private static int[] toIntArray(Object v) {
        if (v == null) return null;
        if (v instanceof int[]) return (int[]) v;
        if (v instanceof Integer[]) {
            Integer[] src = (Integer[]) v;
            int[] out = new int[src.length];
            for (int i = 0; i < src.length; i++) {
                out[i] = src[i] == null ? 0 : src[i].intValue();
            }
            return out;
        }
        if (v instanceof Object[]) {
            Object[] src = (Object[]) v;
            int[] out = new int[src.length];
            for (int i = 0; i < src.length; i++) {
                out[i] = (src[i] instanceof Number) ? ((Number) src[i]).intValue() : 0;
            }
            return out;
        }
        return null;
    }

    // ---- Low-level Read / Write with automatic single-retry reconnect after STR sleep ----

    public Object readRaw(int propId, int areaId) {
        if (!ensureConnected() || mGetProperty == null) return null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Object valObj = mGetProperty.invoke(propertyMgr, propId, areaId);
                if (valObj == null) return null;
                Method gv = valObj.getClass().getMethod("getValue");
                return gv.invoke(valObj);
            } catch (Throwable t) {
                lastError = rootCauseMsg(t);
                if (attempt == 0) {
                    if (!reconnect()) return null;
                }
            }
        }
        return null;
    }

    public Integer readInt(int propId, int areaId) {
        Object v = readRaw(propId, areaId);
        if (v instanceof Integer) return (Integer) v;
        if (v instanceof Number) return ((Number) v).intValue();
        return null;
    }

    public Float readFloat(int propId, int areaId) {
        Object v = readRaw(propId, areaId);
        if (v instanceof Float) return (Float) v;
        if (v instanceof Number) return ((Number) v).floatValue();
        return null;
    }

    public boolean writeInt(int propId, int areaId, int value) {
        if (!ensureConnected() || mSetInt == null) return false;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                mSetInt.invoke(propertyMgr, propId, areaId, value);
                return true;
            } catch (Throwable t) {
                lastError = rootCauseMsg(t);
                if (attempt == 0) {
                    if (!reconnect()) return false;
                }
            }
        }
        return false;
    }

    public boolean writeFloat(int propId, int areaId, float value) {
        if (!ensureConnected() || mSetFloat == null) return false;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                mSetFloat.invoke(propertyMgr, propId, areaId, value);
                return true;
            } catch (Throwable t) {
                lastError = rootCauseMsg(t);
                if (attempt == 0) {
                    if (!reconnect()) return false;
                }
            }
        }
        return false;
    }

    public Object getClusterManager() {
        ensureConnected();
        return clusterMgr;
    }

    public Object getPropertyManager() {
        ensureConnected();
        return propertyMgr;
    }

    public byte[] readBytes(int propId, int areaId) {
        Object v = readRaw(propId, areaId);
        if (v instanceof byte[]) return (byte[]) v;
        if (v instanceof Byte[]) {
            Byte[] src = (Byte[]) v;
            byte[] out = new byte[src.length];
            for (int i = 0; i < src.length; i++) out[i] = src[i] == null ? 0 : src[i].byteValue();
            return out;
        }
        return null;
    }

    public boolean writeBytes(int propId, int areaId, byte[] value) {
        if (!ensureConnected() || value == null) return false;
        if (clusterMgr != null) {
            try {
                Method m = clusterMgr.getClass().getMethod("setBytesProperty", int.class, int.class, byte[].class);
                m.invoke(clusterMgr, propId, areaId, value);
                return true;
            } catch (Throwable t) {
                lastError = "cluster.setBytes: " + rootCauseMsg(t);
            }
        }
        if (mSetProperty != null && propertyMgr != null) {
            try {
                mSetProperty.invoke(propertyMgr, byte[].class, propId, areaId, value);
                return true;
            } catch (Throwable t) {
                lastError = "prop.setBytes: " + rootCauseMsg(t);
            }
        }
        return false;
    }

    public boolean writeIntArray(int propId, int areaId, int[] value) {
        if (!ensureConnected() || value == null) return false;
        if (clusterMgr != null) {
            try {
                Method m = clusterMgr.getClass().getMethod("setIntArrayProperty", int.class, int.class, int[].class);
                m.invoke(clusterMgr, propId, areaId, value);
                return true;
            } catch (Throwable t) {
                lastError = "cluster.setIntArray: " + rootCauseMsg(t);
            }
        }
        if (mSetProperty != null && propertyMgr != null) {
            try {
                Integer[] boxed = new Integer[value.length];
                for (int i = 0; i < value.length; i++) boxed[i] = Integer.valueOf(value[i]);
                mSetProperty.invoke(propertyMgr, Integer[].class, propId, areaId, boxed);
                return true;
            } catch (Throwable t) {
                lastError = "prop.setIntArray: " + rootCauseMsg(t);
            }
        }
        return false;
    }

    public boolean writeBoolean(int propId, int areaId, boolean value) {
        if (!ensureConnected() || mSetBool == null) return false;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                mSetBool.invoke(propertyMgr, propId, areaId, value);
                return true;
            } catch (Throwable t) {
                lastError = rootCauseMsg(t);
                if (attempt == 0) {
                    if (!reconnect()) return false;
                }
            }
        }
        return false;
    }

    // ---- High-level Verified Q05 Car Control Operations ----

    /**
     * Switch driving mode (Eco / Normal / Sport / Custom).
     * Allowed at any driving speed and gear per user requirement (critical when low SOC drops power).
     */
    public String setDriveMode(String mode) {
        String m = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        int phevStyle;
        int enginePowerMode;
        String cnName;
        if (m.contains("sport") || m.contains("运动")) {
            phevStyle = PHEV_STYLE_SPORT;
            enginePowerMode = 3;
            cnName = "运动风格";
        } else if (m.contains("eco") || m.contains("经济") || m.contains("节能")) {
            phevStyle = PHEV_STYLE_ECO;
            enginePowerMode = 2;
            cnName = "经济风格";
        } else if (m.contains("custom") || m.contains("自定义") || m.contains("个性化")) {
            phevStyle = PHEV_STYLE_CUSTOM;
            enginePowerMode = 1;
            cnName = "个性化风格";
        } else {
            phevStyle = PHEV_STYLE_NORMAL;
            enginePowerMode = 1;
            cnName = "舒适风格";
        }

        if (!ensureConnected()) {
            return "FAIL:CarService未就绪(" + lastError + ")";
        }

        // Primary Q05 PHEV property: 0x294034B7 area=1
        boolean ok = writeInt(PROP_PHEV_DRV_MODE_SET, 1, phevStyle);
        sleepQuiet(WRITE_SETTLE_MS);
        Integer readBack = readInt(PROP_PHEV_DRV_MODE_SET, 1);

        if (readBack != null && readBack == phevStyle) {
            return "OK:已切换为" + cnName + "（VHAL回读已确认）";
        }

        // Also sync non-PHEV drive power mode property as secondary path (0x21400FA0 area=0)
        boolean ok2 = writeInt(PROP_DRIVE_ENGINE_POWER_MODE, AREA_GLOBAL, enginePowerMode);
        if (ok || ok2) {
            return "OK:已发送切换" + cnName + "指令" + (readBack != null ? "（回读值=" + readBack + "）" : "");
        }
        return "FAIL:切换" + cnName + "失败(" + lastError + ")";
    }

    public String setEnergyMode(String mode, Integer targetSoc) {
        if (!ensureConnected()) {
            return "FAIL:CarService未就绪(" + lastError + ")";
        }
        String m = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder();
        boolean anyOk = false;

        if (!m.isEmpty()) {
            if (m.contains("force_pure") || m.contains("强制纯电")) {
                boolean ok = writeInt(PROP_PHEV_DRV_MODE_SET, 2, 2);
                anyOk |= ok;
                sb.append(ok ? "已开启强制纯电" : "强制纯电设置失败");
            } else if (m.contains("cancel_force_pure") || m.contains("关闭强制纯电")) {
                boolean ok = writeInt(PROP_PHEV_DRV_MODE_SET, 2, 1);
                anyOk |= ok;
                sb.append(ok ? "已关闭强制纯电" : "关闭强制纯电失败");
            } else {
                int val;
                String cn;
                if (m.equals("ev") || m.contains("纯电")) {
                    val = PHEV_ENERGY_EV;
                    cn = "纯电模式";
                } else if (m.contains("smart") || m.contains("智能") || m.contains("iem")) {
                    val = PHEV_ENERGY_SMART;
                    cn = "智能模式";
                } else if (m.contains("force") || m.contains("强制保电") || m.contains("保电")) {
                    val = PHEV_ENERGY_FORCE_SAVE;
                    cn = "强制保电";
                } else if (m.equals("phev") || m.contains("增程")) {
                    val = PHEV_ENERGY_PHEV;
                    cn = "增程模式";
                } else {
                    val = PHEV_ENERGY_HEV;
                    cn = "混动模式";
                }
                boolean ok = writeInt(PROP_PHEV_DRV_MODE, AREA_GLOBAL, val);
                anyOk |= ok;
                sb.append(ok ? "已切换为" + cn : "切换" + cn + "失败");
            }
        }

        if (targetSoc != null) {
            int clamped = Math.max(20, Math.min(80, targetSoc));
            boolean okSoc = writeInt(PROP_PHEV_SAVE_TARGET_SOC, AREA_GLOBAL, clamped);
            anyOk |= okSoc;
            if (sb.length() > 0) sb.append("，");
            sb.append(okSoc ? "保电目标电量已设为 " + clamped + "%" : "保电目标电量设置失败");
        }

        return (anyOk ? "OK:" : "FAIL:") + sb.toString();
    }

    public String setEnergyRecovery(String level) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        String l = level == null ? "" : level.trim().toLowerCase(Locale.ROOT);
        int val;
        String cn;
        if (l.contains("strong") || l.contains("high") || l.contains("强") || l.contains("高")) {
            val = RECYCLE_STRONG;
            cn = "强";
        } else if (l.contains("weak") || l.contains("low") || l.contains("弱") || l.contains("低")) {
            val = RECYCLE_WEAK;
            cn = "弱";
        } else {
            val = RECYCLE_STANDARD;
            cn = "标准";
        }
        boolean ok = writeInt(PROP_PHEV_COAST_LEVEL_REQ, AREA_GLOBAL, val);
        return (ok ? "OK:能量回收已设为" : "FAIL:设置能量回收失败:") + cn;
    }

    public String setSteeringMode(String level) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        String l = level == null ? "" : level.trim().toLowerCase(Locale.ROOT);
        int val;
        String cn;
        if (l.contains("light") || l.contains("comfort") || l.contains("轻") || l.contains("舒适")) {
            val = 2;
            cn = "轻盈";
        } else if (l.contains("sport") || l.contains("heavy") || l.contains("运动") || l.contains("沉")) {
            val = 3;
            cn = "运动";
        } else {
            val = 1;
            cn = "标准";
        }
        boolean ok = writeInt(PROP_DRIVE_SWC_EPS_MODE, AREA_GLOBAL, val);
        return (ok ? "OK:转向助力已设为" : "FAIL:转向助力设置失败:") + cn;
    }

    // ---- HVAC / AC Control (Direct Q05 VHAL) ----

    public boolean setHvacToggle(int propId, int areaId, boolean targetOn) {
        Integer cur = readInt(propId, areaId);
        boolean isCurrentlyOn = (cur != null && cur == HVAC_VAL_ON);
        if (cur != null && isCurrentlyOn == targetOn) {
            return true;
        }
        return writeInt(propId, areaId, HVAC_VAL_REQUEST);
    }

    public String setAcPower(boolean on) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        boolean ok = setHvacToggle(PROP_HVAC_POWER_ON, AREA_SEAT_FRONT_ROW, on);
        return ok ? ("OK:空调已" + (on ? "打开" : "关闭")) : "FAIL:空调开关失败";
    }

    public String setAcTemperature(float tempC, String zone) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        float clamped = Math.round(Math.max(17.0f, Math.min(32.0f, tempC)) * 2f) / 2f;
        // Ensure AC power is ON first
        setHvacToggle(PROP_HVAC_POWER_ON, AREA_SEAT_FRONT_ROW, true);
        String z = zone == null ? "" : zone.trim().toLowerCase(Locale.ROOT);
        boolean ok;
        String zoneCn;
        if (z.contains("driver") || z.contains("主驾") || z.contains("左")) {
            ok = writeFloat(PROP_HVAC_TEMP_SET, AREA_SEAT_DRIVER, clamped);
            zoneCn = "主驾";
        } else if (z.contains("pass") || z.contains("副驾") || z.contains("右")) {
            ok = writeFloat(PROP_HVAC_TEMP_SET, AREA_SEAT_PASSENGER, clamped);
            zoneCn = "副驾";
        } else {
            boolean ok1 = writeFloat(PROP_HVAC_TEMP_SET, AREA_SEAT_DRIVER, clamped);
            boolean ok2 = writeFloat(PROP_HVAC_TEMP_SET, AREA_SEAT_PASSENGER, clamped);
            ok = ok1 || ok2;
            zoneCn = "前排";
        }
        return ok ? String.format(Locale.CHINA, "OK:%s空调温度已设为 %.1f℃", zoneCn, clamped) : "FAIL:设置空调温度失败";
    }

    public String adjustAcTemperature(float deltaC, String zone) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        int area = (zone != null && (zone.contains("副驾") || zone.toLowerCase(Locale.ROOT).contains("pass")))
                ? AREA_SEAT_PASSENGER : AREA_SEAT_DRIVER;
        Float cur = readFloat(PROP_HVAC_TEMP_SET, area);
        float base = (cur != null && cur >= 16f && cur <= 33f) ? cur : 24.0f;
        return setAcTemperature(base + deltaC, zone);
    }

    public String setAcFanSpeed(int level) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        int clamped = Math.max(1, Math.min(8, level));
        setHvacToggle(PROP_HVAC_POWER_ON, AREA_SEAT_FRONT_ROW, true);
        boolean ok = writeInt(PROP_HVAC_FAN_SPEED_ADJUST, AREA_SEAT_FRONT_ROW, clamped);
        return ok ? ("OK:空调风量已设为 " + clamped + " 档") : "FAIL:调节风量失败";
    }

    public String adjustAcFanSpeed(int delta) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        Integer cur = readInt(PROP_HVAC_FAN_SPEED_ACK, AREA_SEAT_FRONT_ROW);
        int base = (cur != null && cur >= 1 && cur <= 8) ? cur : 3;
        return setAcFanSpeed(base + delta);
    }

    /**
     * Directly controls AC circulation (Inner / Outer / Auto) with readback verification
     * and automatic toggle fallback. Replaces the old standalone accessibility auto-AC guard.
     */
    public String setAcCirculation(String mode) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        String m = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        int target;
        String cn;
        if (m.contains("out") || m.contains("外")) {
            target = RECIRC_OUTER;
            cn = "外循环";
        } else if (m.contains("auto") || m.contains("自动")) {
            target = RECIRC_AUTO;
            cn = "自动循环";
        } else {
            target = RECIRC_INNER;
            cn = "内循环";
        }
        // Direct write matching WT_IncallCommonService CanManager.setHvacRecircMode
        boolean ok = writeInt(PROP_HVAC_RECIRC_ON, AREA_SEAT_FRONT_ROW, target);
        sleepQuiet(WRITE_SETTLE_MS);
        Integer after = readInt(PROP_HVAC_RECIRC_ON, AREA_SEAT_FRONT_ROW);
        if (after != null && after == target) {
            return "OK:空调已切换为" + cn + "（回读已确认）";
        }
        // Fallback: if ECU expects REQUEST(3) toggle button press and current != target
        if (after != null && after != target && (target == RECIRC_INNER || target == RECIRC_OUTER)) {
            boolean okToggle = writeInt(PROP_HVAC_RECIRC_ON, AREA_SEAT_FRONT_ROW, RECIRC_REQUEST);
            sleepQuiet(WRITE_SETTLE_MS);
            Integer after2 = readInt(PROP_HVAC_RECIRC_ON, AREA_SEAT_FRONT_ROW);
            if (after2 != null && after2 == target) {
                return "OK:空调已切换为" + cn + "（切换回读已确认）";
            }
            if (okToggle) {
                return "OK:已发送" + cn + "切换指令";
            }
        }
        return ok ? ("OK:已发送切换" + cn + "指令") : ("FAIL:切换" + cn + "失败");
    }

    public String setAcCompressor(boolean on) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        if (on) setHvacToggle(PROP_HVAC_POWER_ON, AREA_SEAT_FRONT_ROW, true);
        boolean ok = setHvacToggle(PROP_HVAC_AC_ON, AREA_SEAT_FRONT_ROW, on);
        return ok ? ("OK:A/C制冷已" + (on ? "开启" : "关闭")) : "FAIL:A/C控制失败";
    }

    public String setAcAuto(boolean on) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        boolean ok = setHvacToggle(PROP_HVAC_AUTO_ON, AREA_SEAT_FRONT_ROW, on);
        return ok ? ("OK:自动空调(AUTO)已" + (on ? "开启" : "关闭")) : "FAIL:自动空调控制失败";
    }

    public String setAcMax(boolean on) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        boolean ok = setHvacToggle(PROP_HVAC_MAX_AC_ON, AREA_SEAT_FRONT_ROW, on);
        return ok ? ("OK:最大制冷(MAX A/C)已" + (on ? "开启" : "关闭")) : "FAIL:MAX A/C控制失败";
    }

    public String setDefrost(boolean front, boolean on) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        int area = front ? AREA_WIN_FRONT_DEFROST : AREA_WIN_REAR_DEFROST;
        boolean ok = writeInt(PROP_HVAC_DEFROSTER_ON, area, on ? HVAC_VAL_ON : HVAC_VAL_OFF);
        return ok ? ("OK:" + (front ? "前挡风除雾" : "后挡风/后视镜除霜") + "已" + (on ? "开启" : "关闭"))
                : "FAIL:除雾控制失败";
    }

    public String setFanDirection(String dir) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        String d = dir == null ? "" : dir.trim().toLowerCase(Locale.ROOT);
        int val;
        String cn;
        if ((d.contains("face") || d.contains("面")) && (d.contains("foot") || d.contains("脚"))) {
            val = 3; cn = "吹面+吹脚";
        } else if ((d.contains("foot") || d.contains("脚")) && (d.contains("defrost") || d.contains("窗") || d.contains("除霜"))) {
            val = 5; cn = "吹脚+除霜";
        } else if (d.contains("foot") || d.contains("脚")) {
            val = 2; cn = "吹脚";
        } else if (d.contains("defrost") || d.contains("窗") || d.contains("除霜")) {
            val = 4; cn = "吹前窗除霜";
        } else {
            val = 1; cn = "吹面";
        }
        boolean ok = writeInt(PROP_HVAC_FAN_DIRECTION, AREA_SEAT_FRONT_ROW, val);
        return ok ? ("OK:出风模式已设为" + cn) : "FAIL:出风模式设置失败";
    }

    public String setSeatClimate(boolean heat, String seat, int level) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        int clamped = Math.max(0, Math.min(3, level));
        int propId = heat ? PROP_HVAC_SEAT_HEAT : PROP_HVAC_SEAT_VENT;
        String act = heat ? "座椅加热" : "座椅通风";
        String s = seat == null ? "" : seat.trim().toLowerCase(Locale.ROOT);
        boolean ok;
        String seatCn;
        if (s.contains("pass") || s.contains("副驾")) {
            ok = writeInt(propId, AREA_SEAT_PASSENGER, clamped);
            seatCn = "副驾";
        } else if (s.contains("all") || s.contains("both") || s.contains("全")) {
            boolean o1 = writeInt(propId, AREA_SEAT_DRIVER, clamped);
            boolean o2 = writeInt(propId, AREA_SEAT_PASSENGER, clamped);
            ok = o1 || o2;
            seatCn = "前排";
        } else {
            ok = writeInt(propId, AREA_SEAT_DRIVER, clamped);
            seatCn = "主驾";
        }
        return ok ? ("OK:" + seatCn + act + (clamped == 0 ? "已关闭" : "已设为 " + clamped + " 档"))
                : ("FAIL:" + act + "控制失败");
    }

    public String setIonizer(boolean on) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        boolean ok = writeInt(PROP_HVAC_ION_GENERATOR, AREA_GLOBAL, on ? HVAC_VAL_ON : HVAC_VAL_OFF);
        return ok ? ("OK:负离子空气净化已" + (on ? "开启" : "关闭")) : "FAIL:负离子控制失败";
    }

    // ---- 360 AVM Control ----

    public String control360Avm(String action) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        String a = action == null ? "" : action.trim().toLowerCase(Locale.ROOT);
        if (a.contains("close") || a.contains("off") || a.contains("关") || a.contains("退")) {
            boolean ok = writeInt(PROP_AVM_DISPLAY_SWITCH, AREA_GLOBAL, 0);
            return ok ? "OK:已关闭360全景影像" : "FAIL:关闭360失败";
        } else if (a.contains("3d")) {
            writeInt(PROP_AVM_DISPLAY_SWITCH, AREA_GLOBAL, 1);
            boolean ok = writeInt(PROP_AVM_3D_ENABLE, AREA_GLOBAL, 1);
            return ok ? "OK:已打开360全景并切换为3D视角" : "FAIL:切换3D视角失败";
        } else if (a.contains("2d")) {
            writeInt(PROP_AVM_DISPLAY_SWITCH, AREA_GLOBAL, 1);
            boolean ok = writeInt(PROP_AVM_3D_ENABLE, AREA_GLOBAL, 0);
            return ok ? "OK:已打开360全景并切换为2D视角" : "FAIL:切换2D视角失败";
        } else if (a.contains("transparent_off") || a.contains("关闭透明")) {
            boolean ok = writeInt(PROP_AVM_TRANSPARENT_CAR, AREA_GLOBAL, 0);
            return ok ? "OK:已关闭透明底盘" : "FAIL:关闭透明底盘失败";
        } else if (a.contains("transparent") || a.contains("透明")) {
            writeInt(PROP_AVM_DISPLAY_SWITCH, AREA_GLOBAL, 1);
            boolean ok = writeInt(PROP_AVM_TRANSPARENT_CAR, AREA_GLOBAL, 1);
            return ok ? "OK:已打开透明底盘" : "FAIL:打开透明底盘失败";
        } else {
            boolean ok = writeInt(PROP_AVM_DISPLAY_SWITCH, AREA_GLOBAL, 1);
            return ok ? "OK:已打开360全景影像" : "FAIL:打开360失败";
        }
    }

    // ---- Windows / Sunroof / Sunshade / Trunk / Lights / Screen ----

    public String controlWindow(String target, int percentOpen) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        int pct = Math.max(0, Math.min(100, percentOpen));
        String t = target == null ? "" : target.trim().toLowerCase(Locale.ROOT);
        int area;
        String cn;
        if (t.contains("driver") || t.contains("fl") || t.contains("主驾") || t.contains("左前")) {
            area = AREA_WIN_FL; cn = "主驾车窗";
        } else if (t.contains("pass") || t.contains("fr") || t.contains("副驾") || t.contains("右前")) {
            area = AREA_WIN_FR; cn = "副驾车窗";
        } else if (t.contains("rl") || t.contains("左后")) {
            area = AREA_WIN_RL; cn = "左后车窗";
        } else if (t.contains("rr") || t.contains("右后")) {
            area = AREA_WIN_RR; cn = "右后车窗";
        } else {
            area = AREA_WIN_ALL; cn = "全部车窗";
        }
        boolean ok = writeInt(PROP_WINDOW_POS, area, pct);
        String desc = pct == 0 ? "关闭" : (pct == 100 ? "全开" : "开至 " + pct + "%");
        return ok ? ("OK:" + cn + "已" + desc) : ("FAIL:控制" + cn + "失败");
    }

    public String controlSunroof(String action) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        String a = action == null ? "" : action.trim().toLowerCase(Locale.ROOT);
        int val;
        String cn;
        if (a.contains("close") || a.contains("关")) {
            val = 0; cn = "关闭天窗";
        } else if (a.contains("tilt") || a.contains("wind") || a.contains("翘") || a.contains("通风")) {
            val = 101; cn = "天窗翘起通风";
        } else if (a.contains("half") || a.contains("半")) {
            val = 50; cn = "天窗半开";
        } else {
            val = 100; cn = "打开天窗";
        }
        boolean ok = writeInt(PROP_SUNROOF_CONTROL, AREA_GLOBAL, val);
        return ok ? ("OK:已执行" + cn) : ("FAIL:" + cn + "失败");
    }

    public String controlSunshade(String action) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        String a = action == null ? "" : action.trim().toLowerCase(Locale.ROOT);
        int val;
        String cn;
        if (a.contains("close") || a.contains("关")) {
            val = 0; cn = "关闭遮阳帘";
        } else if (a.contains("half") || a.contains("半")) {
            val = 50; cn = "遮阳帘半开";
        } else {
            val = 100; cn = "打开遮阳帘";
        }
        boolean ok = writeInt(PROP_SUNSHADE_SET, AREA_GLOBAL, val);
        return ok ? ("OK:已执行" + cn) : ("FAIL:" + cn + "失败");
    }

    public String controlTrunk(boolean open) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        // Safety guard: never pop trunk while driving!
        Float speed = readFloat(PROP_VEHICLE_SPEED, AREA_GLOBAL);
        if (speed != null && speed > 1.0f) {
            return "FAIL:当前车辆正在行驶中，为确保安全已拒绝操作尾门";
        }
        boolean ok = writeInt(PROP_TRUNK_DOOR_POS, AREA_GLOBAL, open ? 1 : 0);
        return ok ? ("OK:已发送" + (open ? "打开" : "关闭") + "尾门指令") : "FAIL:尾门控制失败";
    }

    public String setScreenBrightness(int percent) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        int clamped = Math.max(0, Math.min(100, percent));
        boolean ok = writeInt(PROP_DISPLAY_BRIGHTNESS, AREA_GLOBAL, clamped);
        if (!ok) {
            ok = writeInt(PROP_DISPLAY_BRIGHTNESS, 0x01000000, clamped);
        }
        return ok ? (clamped == 0 ? "OK:屏幕已息屏" : "OK:屏幕亮度已设为 " + clamped + "%")
                : "FAIL:调节屏幕亮度失败";
    }

    public String setAmbientLight(Integer brightness, Integer colorIndex) {
        if (!ensureConnected()) return "FAIL:CarService未就绪";
        boolean anyOk = false;
        StringBuilder sb = new StringBuilder();
        if (brightness != null) {
            int b = Math.max(0, Math.min(100, brightness));
            boolean ok = writeInt(PROP_ATMO_BRIGHT, AREA_GLOBAL, b);
            anyOk |= ok;
            sb.append(b == 0 ? "氛围灯已调暗/关闭" : "氛围灯亮度已设为 " + b);
        }
        if (colorIndex != null) {
            boolean ok = writeInt(PROP_ATMO_COLOR, AREA_GLOBAL, colorIndex);
            anyOk |= ok;
            if (sb.length() > 0) sb.append("，");
            sb.append("氛围灯颜色已切换");
        }
        return (anyOk ? "OK:" : "FAIL:") + (sb.length() > 0 ? sb.toString() : "未指定氛围灯参数");
    }

    // ---- Verified Q05 Telemetry Conversions & Live Snapshot ----

    /** Verified from IflytekSystemUI.apk: coolantTempC = raw * 0.75 - 48.0 (255 = invalid). */
    public static float convertCoolantTempC(int raw) {
        if (raw < 0 || raw >= 255) return Float.NaN;
        return raw * 0.75f - 48.0f;
    }

    /** Verified from WT_IncallCommonService.apk: tempC = raw * 0.5 - 40.0 (255 = invalid). */
    public static float convertCabinTempC(int raw) {
        if (raw < 0 || raw >= 255) return Float.NaN;
        return raw * 0.5f - 40.0f;
    }

    /**
     * Normalizes scaled 12V battery reading: mV (8000..18000), 0.1V (80..180), or 0.05V/bit CAN (201..360).
     * Intentionally rejects small enum codes (< 80), because Q05 0x21400A82 reports state enums (5=idle, 6=ready),
     * NOT volts!
     */
    public static float normalizeBattery12v(int raw) {
        if (raw == 255 || raw == 65535 || raw < 80) return Float.NaN;
        if (raw >= 8000 && raw <= 18000) return raw / 1000.0f;
        if (raw >= 80 && raw <= 180) return raw / 10.0f;
        if (raw >= 201 && raw <= 360) return raw * 0.05f;
        return Float.NaN;
    }

    /** Normalizes float 12V voltage from IUpgradeManager (rejects < 8.0V enum codes such as 5.0 / 6.0). */
    public static float normalizeBattery12vFloat(float raw) {
        if (Float.isNaN(raw) || raw < 8.0f) return Float.NaN;
        if (raw >= 8.0f && raw <= 18.0f) return raw;
        return normalizeBattery12v(Math.round(raw));
    }

    /**
     * Clamps stale VHAL RPM residuals (e.g. 11 rpm frozen in VehPropStore after engine stops)
     * back to 0 rpm whenever DRIVE_ENGINE_STATUS (0x21400FA3) indicates engine OFF/standby (0 or 3).
     */
    public static Float resolveEffectiveEngineRpm(Float rawRpm, Integer engineStatus, long engineOffDurationMs) {
        boolean engineOff = (engineStatus != null && (engineStatus == 0 || engineStatus == 3));
        if (rawRpm == null || Float.isNaN(rawRpm) || rawRpm < 0f || rawRpm >= 12000f) {
            return engineOff ? Float.valueOf(0f) : null;
        }
        if (engineOff && (rawRpm < 450f || engineOffDurationMs >= 2000L)) {
            return Float.valueOf(0f);
        }
        return rawRpm;
    }

    /** Verified from WT_IncallVehicleSetting (CarBinManager.isEngineRunning: value == 2). */
    public static String describeEngineStatus(int val) {
        switch (val) {
            case 0: return "熄火/纯电";
            case 1: return "启动中";
            case 2: return "运行中";
            case 3: return "停机待机";
            default: return "状态" + val;
        }
    }

    public static final class TelemetrySnapshot {
        public boolean connected;
        public Float speedKmh;
        public Integer gear;
        public Float engineRpm;
        public Float coolantTempC;
        public Integer engineStatus;
        public Integer socPercent;
        public Integer evRangeKm;
        public Float totalRangeKm;
        public Float odometerKm;
        public Float battery12v;
        public Integer bcm12vSocPercent;
        public Integer voltageStatus;
        public Float fuelLevel;
        public Boolean fuelLow;
        public Float tripFuelL100;
        public Float tripElecKwh100;
        public Float tripMileageKm;
        public Integer driveStyle;
        public Integer energyMode;
        public Integer acPower;
        public Float driverTempSet;
        public Integer acFan;
        public Integer acRecirc;
        public Float inTempC;
        public Float outTempC;
    }

    // ---- Real-Time Telemetry Snapshot & Summary for DeepSeek / Dashboard ----

    public TelemetrySnapshot readTelemetrySnapshot() {
        TelemetrySnapshot snap = new TelemetrySnapshot();
        if (!ensureConnected()) {
            snap.connected = false;
            return snap;
        }
        snap.connected = true;

        Float spd = readFloat(PROP_VEHICLE_SPEED, AREA_GLOBAL);
        if (spd != null && spd >= 0f && spd < 350f) snap.speedKmh = spd;

        snap.gear = readInt(PROP_GEAR_SELECTION, AREA_GLOBAL);

        Integer engSt = readInt(PROP_DRIVE_ENGINE_STATUS, AREA_GLOBAL);
        if (engSt == null) engSt = cachedEngineStatus;
        snap.engineStatus = engSt;
        if (engSt != null && (engSt == 0 || engSt == 3)) {
            if (cachedEngineOffSinceMs == 0L) cachedEngineOffSinceMs = System.currentTimeMillis();
        } else if (engSt != null) {
            cachedEngineOffSinceMs = 0L;
        }
        long offDurMs = cachedEngineOffSinceMs > 0L ? (System.currentTimeMillis() - cachedEngineOffSinceMs) : 0L;

        Float rpm = readFloat(PROP_ENGINE_RPM, AREA_GLOBAL);
        if (rpm == null) {
            Object fb = readSensorFallback(PROP_ENGINE_RPM, true);
            if (fb instanceof Float) rpm = (Float) fb;
        }
        if (rpm == null) rpm = cachedRpm;
        snap.engineRpm = resolveEffectiveEngineRpm(rpm, engSt, offDurMs);

        Integer coolRaw = readInt(PROP_ENGINE_COOLANT_TEMP, AREA_GLOBAL);
        if (coolRaw == null) {
            Object fb = readSensorFallback(PROP_ENGINE_COOLANT_TEMP, false);
            if (fb instanceof Integer) coolRaw = (Integer) fb;
        }
        if (coolRaw == null) coolRaw = cachedCoolantRaw;
        if (coolRaw != null) {
            float c = convertCoolantTempC(coolRaw);
            if (!Float.isNaN(c)) snap.coolantTempC = c;
        }

        // Primary high-voltage traction battery SOC (0x294034C1 area=5, verified from IflytekCarInfo)
        Integer phevSoc = readInt(PROP_PHEV_DISPLAY_SOC, AREA_PHEV_DISPLAY_SOC);
        if (phevSoc == null || phevSoc < 0 || phevSoc > 100) phevSoc = cachedPhevSoc;

        // 12V BCM auxiliary battery SOC (0x21403424)
        Integer bcmSoc = readInt(PROP_BCM_SOC, AREA_GLOBAL);
        if (bcmSoc == null) {
            Object fb = readSensorFallback(PROP_BCM_SOC, false);
            if (fb instanceof Integer) bcmSoc = (Integer) fb;
        }
        if (bcmSoc == null) bcmSoc = cachedBcmSoc;
        if (bcmSoc != null && bcmSoc >= 0 && bcmSoc <= 100) snap.bcm12vSocPercent = bcmSoc;

        if (phevSoc != null && phevSoc >= 0 && phevSoc <= 100) {
            snap.socPercent = phevSoc;
        } else if (snap.bcm12vSocPercent != null) {
            snap.socPercent = snap.bcm12vSocPercent;
        }

        Integer evKm = readInt(PROP_EV_REMAINING, AREA_GLOBAL);
        if (evKm == null) {
            Object fb = readSensorFallback(PROP_EV_REMAINING, false);
            if (fb instanceof Integer) evKm = (Integer) fb;
        }
        if (evKm == null) evKm = cachedEvRange;
        if (evKm != null && evKm >= 0 && evKm < 2000) snap.evRangeKm = evKm;

        Float totKm = readFloat(PROP_RANGE_REMAINING, AREA_GLOBAL);
        if (totKm != null && totKm >= 0f && totKm < 3000f) snap.totalRangeKm = totKm;

        Float odo = readFloat(PROP_PERF_ODOMETER, AREA_GLOBAL);
        if (odo != null && odo >= 0f && odo < 2_000_000f) snap.odometerKm = odo;

        // 1. Prefer verified real MCU ADC voltage (no_rmu_bat12v=149 -> 14.9V) FIRST!
        Float mcuV = getMcuLogBattery12vWithPersist();
        if (mcuV != null) {
            snap.battery12v = mcuV;
        }
        Integer bvRaw = readInt(PROP_BATTERY_12V_VOLT, AREA_GLOBAL);
        if (bvRaw == null) {
            Object fb = readSensorFallback(PROP_BATTERY_12V_VOLT, false);
            if (fb instanceof Integer) bvRaw = (Integer) fb;
        }
        if (bvRaw == null) bvRaw = cachedBatt12vRaw;
        if (snap.battery12v == null && bvRaw != null) {
            float v = normalizeBattery12v(bvRaw);
            if (!Float.isNaN(v)) snap.battery12v = v;
        }
        Float updVolt = null;
        if (snap.battery12v == null) {
            updVolt = readUpgradeManagerBatteryVoltage();
            if (updVolt != null) {
                float v = normalizeBattery12vFloat(updVolt);
                if (!Float.isNaN(v)) snap.battery12v = v;
            }
        }
        Integer vStat = readInt(PROP_CAR_VOLTAGE_STATUS, AREA_GLOBAL);
        if (vStat == null) {
            Object fb = readSensorFallback(PROP_CAR_VOLTAGE_STATUS, false);
            if (fb instanceof Integer) vStat = (Integer) fb;
        }
        if (vStat == null) vStat = cachedVoltStatus;
        snap.voltageStatus = vStat;

        if (!diagLoggedOnce) {
            diagLoggedOnce = true;
            Log.i("Q05VhalDiag", "TelemetryDiag phevSoc=" + phevSoc + " bcmSoc=" + bcmSoc
                    + " evKm=" + evKm + " bvRaw=" + bvRaw + " updVolt=" + updVolt
                    + " vStat=" + vStat + " resolved12v=" + snap.battery12v);
        }

        Float fl = readFloat(PROP_FUEL_LEVEL, AREA_GLOBAL);
        if (fl == null) fl = cachedFuelLevel;
        if (fl != null && fl >= 0f && fl < 200f) {
            snap.fuelLevel = fl;
        } else {
            Integer bf = readInt(PROP_BODY_FUEL_REMAINING, AREA_GLOBAL);
            if (bf == null) bf = cachedBodyFuel;
            if (bf != null && bf >= 0 && bf <= 100) snap.fuelLevel = bf.floatValue();
        }
        snap.fuelLow = readBoolean(PROP_FUEL_LEVEL_LOW, AREA_GLOBAL);

        Integer tOil = readInt(PROP_PHEV_STATUS_FEEDBACK, 9);
        if (tOil != null && tOil >= 0 && tOil < 255) snap.tripFuelL100 = tOil * 0.1f;
        Integer tElec = readInt(PROP_PHEV_STATUS_FEEDBACK, 10);
        if (tElec != null && tElec >= 0 && tElec < 511) snap.tripElecKwh100 = tElec * 0.1f - 20f;
        Integer tMile = readInt(PROP_PHEV_STATUS_FEEDBACK, 12);
        if (tMile != null && tMile >= 0 && tMile < 16383) snap.tripMileageKm = tMile * 0.1f;

        snap.driveStyle = readInt(PROP_PHEV_DRV_MODE_SET, 1);
        snap.energyMode = readInt(PROP_PHEV_DRV_MODE, AREA_GLOBAL);
        snap.acPower = readInt(PROP_HVAC_POWER_ON, AREA_SEAT_FRONT_ROW);
        Float dt = readFloat(PROP_HVAC_TEMP_SET, AREA_SEAT_DRIVER);
        if (dt != null && dt >= 16f && dt <= 33f) snap.driverTempSet = dt;
        Integer fan = readInt(PROP_HVAC_FAN_SPEED_ACK, AREA_SEAT_FRONT_ROW);
        if (fan != null && fan >= 0 && fan <= 8) snap.acFan = fan;
        snap.acRecirc = readInt(PROP_HVAC_RECIRC_ON, AREA_SEAT_FRONT_ROW);

        Integer inRaw = readInt(PROP_HVAC_IN_OUT_TEMP, 1);
        if (inRaw != null) {
            float tc = convertCabinTempC(inRaw);
            if (!Float.isNaN(tc)) snap.inTempC = tc;
        }
        Integer outRaw = readInt(PROP_HVAC_IN_OUT_TEMP, 2);
        if (outRaw != null) {
            float tc = convertCabinTempC(outRaw);
            if (!Float.isNaN(tc)) snap.outTempC = tc;
        }
        cacheSnapshotFields(snap, inRaw, outRaw);
        return snap;
    }

    private void cacheSnapshotFields(TelemetrySnapshot s, Integer inRaw, Integer outRaw) {
        if (s.speedKmh != null) cachedSpeedKmh = s.speedKmh;
        if (s.gear != null) cachedGear = s.gear;
        if (s.engineRpm != null) cachedRpm = s.engineRpm;
        if (s.engineStatus != null) cachedEngineStatus = s.engineStatus;
        if (s.socPercent != null) cachedPhevSoc = s.socPercent;
        if (s.bcm12vSocPercent != null) cachedBcmSoc = s.bcm12vSocPercent;
        if (s.evRangeKm != null) cachedEvRange = s.evRangeKm;
        if (s.totalRangeKm != null) cachedTotalRangeKm = s.totalRangeKm;
        if (s.odometerKm != null) cachedOdometerKm = s.odometerKm;
        if (s.voltageStatus != null) cachedVoltStatus = s.voltageStatus;
        if (s.fuelLow != null) cachedFuelLow = s.fuelLow;
        if (s.tripFuelL100 != null) cachedTripFuel = s.tripFuelL100;
        if (s.tripElecKwh100 != null) cachedTripElec = s.tripElecKwh100;
        if (s.tripMileageKm != null) cachedTripMile = s.tripMileageKm;
        if (s.driveStyle != null) cachedDriveStyle = s.driveStyle;
        if (s.energyMode != null) cachedEnergyMode = s.energyMode;
        if (s.acPower != null) cachedAcPower = s.acPower;
        if (s.driverTempSet != null) cachedDriverTemp = s.driverTempSet;
        if (s.acFan != null) cachedAcFan = s.acFan;
        if (s.acRecirc != null) cachedAcRecirc = s.acRecirc;
        if (inRaw != null) cachedInTempRaw = inRaw;
        if (outRaw != null) cachedOutTempRaw = outRaw;
    }

    /** Zero-IPC, <0.1ms instant snapshot built strictly from live pushed VHAL & MCU caches. */
    public TelemetrySnapshot buildCachedTelemetrySnapshot() {
        TelemetrySnapshot snap = new TelemetrySnapshot();
        snap.connected = (propertyMgr != null);
        if (!snap.connected) return snap;
        Float spd = cachedSpeedKmh;
        if (spd != null && spd >= 0f && spd < 350f) snap.speedKmh = spd;
        snap.gear = cachedGear;
        snap.engineStatus = cachedEngineStatus;
        long offDurMs = cachedEngineOffSinceMs > 0L ? (System.currentTimeMillis() - cachedEngineOffSinceMs) : 0L;
        snap.engineRpm = resolveEffectiveEngineRpm(cachedRpm, cachedEngineStatus, offDurMs);
        Integer cool = cachedCoolantRaw;
        if (cool != null) {
            float c = convertCoolantTempC(cool);
            if (!Float.isNaN(c)) snap.coolantTempC = c;
        }
        Integer bcm = cachedBcmSoc;
        if (bcm != null && bcm >= 0 && bcm <= 100) snap.bcm12vSocPercent = bcm;
        Integer ps = cachedPhevSoc;
        snap.socPercent = (ps != null && ps >= 0 && ps <= 100) ? ps : snap.bcm12vSocPercent;
        Integer ev = cachedEvRange;
        if (ev != null && ev >= 0 && ev < 2000) snap.evRangeKm = ev;
        snap.totalRangeKm = cachedTotalRangeKm;
        snap.odometerKm = cachedOdometerKm;
        snap.battery12v = getMcuLogBattery12vWithPersist();
        Integer bv = cachedBatt12vRaw;
        if (snap.battery12v == null && bv != null) {
            float v = normalizeBattery12v(bv);
            if (!Float.isNaN(v)) snap.battery12v = v;
        }
        snap.voltageStatus = cachedVoltStatus;
        snap.fuelLevel = cachedFuelLevel;
        snap.fuelLow = cachedFuelLow;
        snap.tripFuelL100 = cachedTripFuel;
        snap.tripElecKwh100 = cachedTripElec;
        snap.tripMileageKm = cachedTripMile;
        snap.driveStyle = cachedDriveStyle;
        snap.energyMode = cachedEnergyMode;
        snap.acPower = cachedAcPower;
        snap.driverTempSet = cachedDriverTemp;
        snap.acFan = cachedAcFan;
        snap.acRecirc = cachedAcRecirc;
        Integer inR = cachedInTempRaw;
        if (inR != null) { float tc = convertCabinTempC(inR); if (!Float.isNaN(tc)) snap.inTempC = tc; }
        Integer outR = cachedOutTempRaw;
        if (outR != null) { float tc = convertCabinTempC(outR); if (!Float.isNaN(tc)) snap.outTempC = tc; }
        return snap;
    }

    public String readVehicleTelemetrySummary() {
        return readFocusedTelemetrySummary("all");
    }

    public String readFocusedTelemetrySummary(String focus) {
        TelemetrySnapshot s = readTelemetrySnapshot();
        if (!s.connected) {
            return "车机VHAL未连接（可使用应用/导航/媒体/无障碍UI控制）";
        }
        String f = focus == null ? "all" : focus.trim().toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder();

        if ("engine".equals(f)) {
            if (s.engineStatus != null) {
                sb.append("发动机:").append(describeEngineStatus(s.engineStatus));
            }
            if (s.engineRpm != null) {
                appendSep(sb);
                sb.append(String.format(Locale.CHINA, "转速:%.0f转", s.engineRpm));
            }
            if (s.coolantTempC != null) {
                appendSep(sb);
                sb.append(String.format(Locale.CHINA, "水温:%.1f℃", s.coolantTempC));
            }
            if (s.battery12v != null) {
                appendSep(sb);
                sb.append(String.format(Locale.CHINA, "当前电压:%.1fV", s.battery12v));
            }
            if (s.odometerKm != null) {
                appendSep(sb);
                sb.append(String.format(Locale.CHINA, "总里程:%.0fkm", s.odometerKm));
            }
            return sb.length() > 0 ? sb.toString() : "已连接VHAL，暂未收到发动机转速/水温数据（发动机启动后实时更新）";
        }

        if (s.speedKmh != null) sb.append(String.format(Locale.CHINA, "车速:%.0fkm/h", s.speedKmh));
        if (s.gear != null) { appendSep(sb); sb.append("档位:").append(describeGear(s.gear)); }
        if (s.engineStatus != null) { appendSep(sb); sb.append("发动机:").append(describeEngineStatus(s.engineStatus)); }
        if (s.engineRpm != null) { appendSep(sb); sb.append(String.format(Locale.CHINA, "转速:%.0frpm", s.engineRpm)); }
        if (s.coolantTempC != null) { appendSep(sb); sb.append(String.format(Locale.CHINA, "水温:%.1f℃", s.coolantTempC)); }
        if (s.socPercent != null) { appendSep(sb); sb.append("电量:").append(s.socPercent).append("%"); }
        if (s.evRangeKm != null) { appendSep(sb); sb.append("纯电续航:").append(s.evRangeKm).append("km"); }
        if (s.totalRangeKm != null) { appendSep(sb); sb.append(String.format(Locale.CHINA, "综合续航:%.0fkm", s.totalRangeKm)); }
        if (s.odometerKm != null) { appendSep(sb); sb.append(String.format(Locale.CHINA, "总里程:%.0fkm", s.odometerKm)); }
        if (s.battery12v != null) { appendSep(sb); sb.append(String.format(Locale.CHINA, "12V:%.1fV", s.battery12v)); }
        if (s.tripFuelL100 != null) { appendSep(sb); sb.append(String.format(Locale.CHINA, "本次油耗:%.1fL", s.tripFuelL100)); }
        if (s.tripElecKwh100 != null) { appendSep(sb); sb.append(String.format(Locale.CHINA, "本次电耗:%.1fkWh", s.tripElecKwh100)); }
        if (s.energyMode != null) { appendSep(sb); sb.append("动力模式:").append(describeEnergyMode(s.energyMode)); }
        if (s.driveStyle != null) { appendSep(sb); sb.append("驾驶风格:").append(describeDriveStyle(s.driveStyle)); }
        if (s.acPower != null || s.driverTempSet != null) {
            appendSep(sb);
            sb.append("空调:").append(s.acPower != null && s.acPower == HVAC_VAL_ON ? "开" : "关");
            if (s.driverTempSet != null) sb.append(String.format(Locale.CHINA, " %.1f℃", s.driverTempSet));
            if (s.acFan != null) sb.append(" 风量").append(s.acFan);
            if (s.acRecirc != null) {
                sb.append(s.acRecirc == RECIRC_INNER ? " 内循环" : (s.acRecirc == RECIRC_OUTER ? " 外循环" : " 自动循环"));
            }
        }
        if (s.inTempC != null) { appendSep(sb); sb.append(String.format(Locale.CHINA, "车内:%.1f℃", s.inTempC)); }
        if (s.outTempC != null) { appendSep(sb); sb.append(String.format(Locale.CHINA, "车外:%.1f℃", s.outTempC)); }
        return sb.length() > 0 ? sb.toString() : "VHAL已连接";
    }

    public static String formatDashboardLines(TelemetrySnapshot s) {
        if (s == null || !s.connected) {
            return "VHAL 待连接（仅启源车机端 com.qiyuanq05.cube 实时读取）";
        }
        String rpmStr = s.engineRpm != null ? String.format(Locale.CHINA, "%.0f rpm", s.engineRpm) : "--";
        String coolStr = s.coolantTempC != null ? String.format(Locale.CHINA, "%.1f℃", s.coolantTempC) : "--";
        String engStr = s.engineStatus != null ? describeEngineStatus(s.engineStatus) : "--";
        String spdStr = s.speedKmh != null ? String.format(Locale.CHINA, "%.0f km/h", s.speedKmh) : "--";
        String gearStr = s.gear != null ? describeGear(s.gear) : "--";
        String socStr = s.socPercent != null ? (s.socPercent + "%") : "--";
        String evStr = s.evRangeKm != null ? (s.evRangeKm + "km") : "--";
        String odoStr = s.odometerKm != null ? String.format(Locale.CHINA, "%.0fkm", s.odometerKm) : "--";
        String bvStr = s.battery12v != null ? String.format(Locale.CHINA, "%.1fV", s.battery12v) : "--";
        String energyStr = s.energyMode != null ? describeEnergyMode(s.energyMode) : "--";
        String styleStr = s.driveStyle != null ? describeDriveStyle(s.driveStyle) : "--";
        String inStr = s.inTempC != null ? String.format(Locale.CHINA, "%.1f℃", s.inTempC) : "--";
        String outStr = s.outTempC != null ? String.format(Locale.CHINA, "%.1f℃", s.outTempC) : "--";
        String oilStr = s.tripFuelL100 != null ? String.format(Locale.CHINA, "%.1fL", s.tripFuelL100) : "--";

        return "动力：转速 " + rpmStr + " · 水温 " + coolStr + " · 发动机 " + engStr + " · 动力模式 " + energyStr + "（风格 " + styleStr + "）\n"
                + "行车：车速 " + spdStr + " (" + gearStr + "档) · 电量 " + socStr + " · 纯电 " + evStr + " · 总里程 " + odoStr + "\n"
                + "状态：车内 " + inStr + " / 车外 " + outStr + " · 当前电压 " + bvStr + " · 油耗 " + oilStr;
    }

    /** 驾驶风格（运动 / 经济 / 舒适 / 个性化），对应 PROP_PHEV_DRV_MODE_SET area 1。 */
    public static String describeDriveStyle(int v) {
        switch (v) {
            case PHEV_STYLE_ECO: return "经济";
            case PHEV_STYLE_NORMAL: return "舒适";
            case PHEV_STYLE_SPORT: return "运动";
            case PHEV_STYLE_CUSTOM: return "个性化";
            default: return "风格" + v;
        }
    }

    /** 动力模式（纯电 / 混动 / 智能 / 增程 / 强制保电），对应 PROP_PHEV_DRV_MODE。 */
    public static String describeEnergyMode(int v) {
        switch (v) {
            case PHEV_ENERGY_EV: return "纯电模式";
            case PHEV_ENERGY_HEV: return "混动模式";
            case PHEV_ENERGY_SMART: return "智能模式";
            case PHEV_ENERGY_FORCE_SAVE: return "强制保电";
            case PHEV_ENERGY_PHEV: return "增程模式";
            default: return "模式" + v;
        }
    }

    public static String describeGearPublic(int g) {
        return describeGear(g);
    }

    private static String describeGear(int g) {
        switch (g) {
            case 4: return "P";
            case 2: return "R";
            case 1: return "N";
            case 8: return "D";
            default: return String.valueOf(g);
        }
    }

    private static void appendSep(StringBuilder sb) {
        if (sb.length() > 0) sb.append(" | ");
    }

    private static void sleepQuiet(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private static String rootCauseMsg(Throwable t) {
        Throwable cur = t;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        String m = cur.getMessage();
        return (m == null || m.isEmpty()) ? cur.getClass().getSimpleName() : m;
    }
}
