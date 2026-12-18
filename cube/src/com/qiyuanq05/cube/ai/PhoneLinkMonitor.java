package com.qiyuanq05.cube.ai;

import android.accessibilityservice.AccessibilityService;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;

import com.qiyuanq05.cube.ToolboxPrefs;

/**
 * Detects live Q05 Phone-Link (ICCOA CarLink / Huawei HiCar / CarPlay / CarLife) connection state.
 * Queries WT_CarLink's official IHiCarManager.isConnected() (transact 1 on com.incall.hicar.service
 * via com.incall.SVR_MNG_SERVICE) which covers BOTH ICCOA CarLink (vivo/OPPO/Xiaomi) and HiCar,
 * plus foreground package detection for third-party CarPlay/CarLife projection apps.
 */
public final class PhoneLinkMonitor {

    private static final String HICAR_SERVER_NAME = "com.incall.hicar.service";
    private static final String HICAR_DESCRIPTOR = "com.incall.serversdk.hicar.IHiCarManager";
    private static final int TRANSACTION_IS_CONNECTED = 1;
    private static final long CACHE_TTL_MS = 600L;

    private static final String[] THIRD_PARTY_LINK_PKGS = new String[] {
            "com.incall.apps.carplay",
            "com.baidu.carlife",
            "com.baidu.carlifevehicle",
            "com.carbit.link",
            "net.easyconn",
            "cn.manstep.phonemirrorBox"
    };

    private static volatile IBinder sHiCarBinder;
    private static volatile boolean sCachedConnected = false;
    private static volatile String sCachedReason = "";
    private static volatile long sLastCheckMs = 0L;
    private static volatile String sLastForegroundPkg = "";
    private static volatile Boolean sLastLoggedConnected = null;

    private PhoneLinkMonitor() {
    }

    public static void onForegroundPackageChanged(String pkg) {
        if (pkg != null && !pkg.isEmpty()) {
            sLastForegroundPkg = pkg;
        }
    }

    public static String getActiveReason() {
        return sCachedConnected ? sCachedReason : "";
    }

    public static boolean isThirdPartyLinkPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        for (int i = 0; i < THIRD_PARTY_LINK_PKGS.length; i++) {
            if (THIRD_PARTY_LINK_PKGS[i].equals(pkg)) return true;
        }
        return false;
    }

    /**
     * Checks live foreground window package via AccessibilityService (instant, catches
     * cn.manstep.phonemirrorBox / CarPlay / CarLife in foreground) plus Q05 WT_CarLink Binder
     * (catches ICCOA CarLink & Huawei HiCar even when running in background).
     */
    public static boolean isPhoneLinkConnected(AccessibilityService svc, boolean forceRefresh) {
        String liveFg = readLiveForegroundPackage(svc);
        if (!liveFg.isEmpty()) {
            sLastForegroundPkg = liveFg;
        }
        String fg = !liveFg.isEmpty() ? liveFg : sLastForegroundPkg;
        if (isThirdPartyLinkPackage(fg)) {
            sCachedConnected = true;
            sCachedReason = "cn.manstep.phonemirrorBox".equals(fg) ? "CarPlay 盒子前台运行" : "互联应用前台运行";
            sLastCheckMs = SystemClock.elapsedRealtime();
            return true;
        }
        long now = SystemClock.elapsedRealtime();
        if (!forceRefresh && (now - sLastCheckMs) < CACHE_TTL_MS) {
            return sCachedConnected;
        }
        boolean binderConn = queryHiCarOrCarLinkBinder();
        sCachedConnected = binderConn;
        sCachedReason = binderConn ? "原车手机互联已连接" : "";
        sLastCheckMs = now;
        return binderConn;
    }

    public static boolean isPhoneLinkConnected(boolean forceRefresh) {
        return isPhoneLinkConnected(null, forceRefresh);
    }

    private static String readLiveForegroundPackage(AccessibilityService svc) {
        if (svc == null) return "";
        AccessibilityNodeInfo root = null;
        try {
            root = svc.getRootInActiveWindow();
            if (root != null && root.getPackageName() != null) {
                return root.getPackageName().toString();
            }
        } catch (Throwable ignored) {
        } finally {
            if (root != null) {
                try { root.recycle(); } catch (Throwable ignored) {}
            }
        }
        return "";
    }

    public static boolean checkTransition(AccessibilityService svc, ToolboxPrefs prefs) {
        boolean connected = isPhoneLinkConnected(svc, true);
        Boolean prev = sLastLoggedConnected;
        if (prev == null || prev.booleanValue() != connected) {
            sLastLoggedConnected = connected;
            if (prev != null && prefs != null && prefs.isPhoneLinkVoiceYieldEnabled()) {
                prefs.addLog(connected
                        ? ("车机互联激活（" + sCachedReason + "），方向盘语音键已临时让权")
                        : "车机互联已退出/断开，方向盘语音键已恢复由启源魔方接管");
            }
            return prev != null;
        }
        return false;
    }

    private static boolean queryHiCarOrCarLinkBinder() {
        Parcel data = null;
        Parcel reply = null;
        try {
            IBinder binder = sHiCarBinder;
            if (binder == null || !binder.isBinderAlive()) {
                binder = Q05VhalBridge.getIncallServerBinder(HICAR_SERVER_NAME);
                sHiCarBinder = binder;
            }
            if (binder == null) return false;
            data = Parcel.obtain();
            reply = Parcel.obtain();
            data.writeInterfaceToken(HICAR_DESCRIPTOR);
            if (!binder.transact(TRANSACTION_IS_CONNECTED, data, reply, 0)) return false;
            reply.readException();
            return reply.readInt() != 0;
        } catch (Throwable ignored) {
            sHiCarBinder = null;
            return false;
        } finally {
            if (reply != null) try { reply.recycle(); } catch (Throwable ignored) {}
            if (data != null) try { data.recycle(); } catch (Throwable ignored) {}
        }
    }
}
