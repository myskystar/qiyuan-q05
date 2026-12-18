package com.qiyuanq05.cube.ai;

import android.app.Activity;
import android.app.Presentation;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.qiyuanq05.cube.CarFullLogCollector;

import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

/**
 * Full-channel instrument cluster projection diagnostic & test suite for Q05.
 * Directly exercises CarClusterInteractionManager / CarPropertyManager (bypassing
 * WT_CaDoubleInteractiveService's `isCanType()==false` drop), DisplayManager / Presentation,
 * LVDS signaling, and SVR_MNG_SERVICE Binders, writing structured [CLUSTER_PROBE] logs.
 */
public final class ClusterProjectionTester {

    private static final String TAG = "ClusterProbe";
    private static final int AREA_GLOBAL = 0;

    // Navigation CAN/VHAL properties (verified from CanDataTransfer + vhal_properties_all.csv)
    public static final int PROP_AP_NAVI_STATE = 0x214000A5;
    public static final int PROP_IP_NAVI_BACKGROUND = 0x21403469;
    public static final int PROP_IP_NAVI_TAG_NUM = 0x21403434;
    public static final int PROP_AP_NAVI_NUMBER = 0x21400099;
    public static final int PROP_AP_NAVI_NUMBER_V2 = 0x2140009A;
    public static final int PROP_IP_NEXT_CROSSING_DIST = 0x21403435;
    public static final int PROP_IP_NAVI_DISTANCE = 0x21400098;
    public static final int PROP_IP_NEXT_ROAD_NAME = 0x21703437;
    public static final int PROP_IP_NAVI_LANE = 0x21703436;
    public static final int PROP_IP_FINISH_PERCENT = 0x21403476;
    public static final int PROP_AP_TOTAL_MIL_REM = 0x21703446;
    public static final int PROP_AP_TIME_REM = 0x21703447;
    public static final int PROP_IP_NAVI_COMPASS = 0x21703433;
    public static final int PROP_IP_NAVI_STATE_RO = 0x21400C83;

    // Media CAN/VHAL properties + OEM DoubleMediaConstant source types
    public static final int PROP_AP_PLAYING_SOURCE = 0x21400068;
    public static final int PROP_BODY_CUR_MEDIA_INFO = 0x21403462;
    public static final int PROP_AP_MEDIA_SONG = 0x21700064;
    public static final int PROP_AP_MEDIA_SINGER = 0x21700067;
    public static final int PROP_AP_MEDIA_TOTAL_TIME = 0x21700066;
    public static final int PROP_AP_MEDIA_CUR_TIME = 0x21700061;
    public static final int MEDIA_SRC_FM1 = 1;
    public static final int MEDIA_SRC_LOCAL = 16;
    public static final int MEDIA_SRC_USB = 18;
    public static final int MEDIA_SRC_BT = 20;
    public static final int MEDIA_SRC_NET_MUSIC = 25;

    // Phone CAN/VHAL properties
    public static final int PROP_AP_PHONE_STATE = 0x21700032;
    public static final int PROP_AP_PHONE_CONTACT = 0x21700030;
    public static final int PROP_AP_PHONE_NUMBER = 0x21700031;
    public static final int PROP_AP_TEL_HOLDING_TIME = 0x21703438;

    // LVDS / Display / Theme / Weather / Alert / Version properties
    public static final int PROP_IP_LVDS_SWITCH = 0x21403465;
    public static final int PROP_IP_LVDS_DONE = 0x21403467;
    public static final int PROP_IP_SLIDING_EVENT = 0x21703468;
    public static final int PROP_IP_DISPLAY_REQ = 0x21400C80;
    public static final int PROP_IP_DISPLAY_MODE_SET = 0x21400C81;
    public static final int PROP_IP_DISPLAY_THEME_STATE = 0x21400C82;
    public static final int PROP_IP_DISPLAY_MODE = 0x21400C8E;
    public static final int PROP_IP_DRIVER_MODE_THEME = 0x2940347E;
    public static final int PROP_IP_SET_INFO = 0x2970344C;
    public static final int PROP_IP_MSG_ALERT_SOUND = 0x2140340F;
    public static final int PROP_IP_WELCOME_SOUND = 0x21403410;
    public static final int PROP_IP_ALARM_SOUND = 0x21403411;
    public static final int PROP_IP_WARNING_MSG_NUM = 0x21413444;
    public static final int PROP_IP_TIRED_STATUS = 0x21400C8A;
    public static final int PROP_IP_DISTRACTION_WARN = 0x21400C8B;
    public static final int PROP_IP_VERSION_INFO = 0x21700C87;
    public static final int PROP_VENDOR_OFFLINE_FD01 = 0x2170F003; // READ-ONLY! Never write!

    private static final int MAX_MEM_LOGS = 90;
    private static final List<String> MEM_LOGS = new ArrayList<String>();
    private static volatile Handler sMainHandler = null;

    private static Handler mainHandler() {
        Handler h = sMainHandler;
        if (h == null) {
            h = new Handler(Looper.getMainLooper());
            sMainHandler = h;
        }
        return h;
    }

    private static volatile Presentation sActivePresentation = null;
    private static volatile String sLastTestId = "ENV_PROBE";
    private static volatile Integer sSavedDisplayMode = null;
    private static volatile Integer sSavedTheme = null;
    private static volatile Integer sSavedLvds = null;

    private ClusterProjectionTester() {
    }

    // ---- Pure Static Payload Encoders (100% unit-testable, UTF-8 boundary safe) ----

    /** Truncates UTF-8 string cleanly at character boundaries to fit within maxBytes. */
    public static byte[] toUtf8Bounded(String text, int maxBytes) {
        if (text == null || text.isEmpty() || maxBytes <= 0) return new byte[0];
        byte[] full = text.getBytes(StandardCharsets.UTF_8);
        if (full.length <= maxBytes) return full;
        int len = maxBytes;
        while (len > 0 && (full[len] & 0xC0) == 0x80) {
            len--;
        }
        byte[] out = new byte[len];
        System.arraycopy(full, 0, out, 0, len);
        return out;
    }

    /** IP_NEXT_ROAD_NAME (0x21703437): 64-byte UTF-8 zero-padded buffer. */
    public static byte[] encodeRoadName64(String roadName) {
        byte[] buf = new byte[64];
        byte[] utf8 = toUtf8Bounded(roadName, 64);
        System.arraycopy(utf8, 0, buf, 0, utf8.length);
        return buf;
    }

    /** AP_MEDIA_PLAYING_SOURCE_MESSAGE (0x21700064) / SINGER (0x21700067): [sourceType, 0, <=48B UTF-8]. */
    public static byte[] encodeMediaText50(int sourceType, String text) {
        byte[] buf = new byte[50];
        buf[0] = (byte) sourceType;
        buf[1] = 0;
        byte[] utf8 = toUtf8Bounded(text, 48);
        System.arraycopy(utf8, 0, buf, 2, utf8.length);
        return buf;
    }

    /** AP_MEDIA_PLAYING_CURRENT/TOTAL_TIME (0x21700061/66): [sourceType, 0, hh, mm, ss]. */
    public static byte[] encodeMediaTime5(int sourceType, int totalSeconds) {
        byte[] buf = new byte[5];
        buf[0] = (byte) sourceType;
        buf[1] = 0;
        int s = Math.max(0, totalSeconds);
        buf[2] = (byte) Math.min(99, s / 3600);
        buf[3] = (byte) ((s % 3600) / 60);
        buf[4] = (byte) (s % 60);
        return buf;
    }

    /** AP_PHONE_CONTACT_INFO (0x21700030): [lineStatus, <=48B UTF-8]. */
    public static byte[] encodePhoneContact49(int lineStatus, String contactName) {
        byte[] buf = new byte[49];
        buf[0] = (byte) lineStatus;
        byte[] utf8 = toUtf8Bounded(contactName, 48);
        System.arraycopy(utf8, 0, buf, 1, utf8.length);
        return buf;
    }

    /** AP_PHONE_NUMBER (0x21700031): [lineStatus, <=32B ASCII digits]. */
    public static byte[] encodePhoneNumber33(int lineStatus, String number) {
        byte[] buf = new byte[33];
        buf[0] = (byte) lineStatus;
        byte[] raw = toUtf8Bounded(number, 32);
        System.arraycopy(raw, 0, buf, 1, raw.length);
        return buf;
    }

    /** AP_TEL_HOLDING_TIME (0x21703438): [lineStatus, hh, mm, ss]. */
    public static byte[] encodePhoneTime4(int lineStatus, int totalSeconds) {
        byte[] buf = new byte[4];
        buf[0] = (byte) lineStatus;
        int s = Math.max(0, totalSeconds);
        buf[1] = (byte) Math.min(99, s / 3600);
        buf[2] = (byte) ((s % 3600) / 60);
        buf[3] = (byte) (s % 60);
        return buf;
    }

    /** IP_NAVI_LANE (0x21703436): 8-byte lane guidance array. */
    public static byte[] encodeLaneBytes8(int... lanes) {
        byte[] buf = new byte[8];
        if (lanes != null) {
            int n = Math.min(8, lanes.length);
            for (int i = 0; i < n; i++) buf[i] = (byte) lanes[i];
        }
        return buf;
    }

    public static String bytesToHex(byte[] data, int maxLen) {
        if (data == null) return "null";
        int n = Math.min(data.length, Math.max(0, maxLen));
        StringBuilder sb = new StringBuilder(n * 2 + 8);
        for (int i = 0; i < n; i++) {
            int b = data[i] & 0xFF;
            if (i > 0) sb.append(' ');
            if (b < 16) sb.append('0');
            sb.append(Integer.toHexString(b).toUpperCase(Locale.US));
        }
        if (data.length > n) sb.append("...(").append(data.length).append("B)");
        return sb.toString();
    }

    public static String parseIpVersion(byte[] raw) {
        if (raw == null || raw.length < 6) return "未读取";
        return "SW " + (raw[0] & 0xFF) + "." + (raw[1] & 0xFF) + "." + (raw[2] & 0xFF)
                + " / HW " + (raw[3] & 0xFF) + "." + (raw[4] & 0xFF) + "." + (raw[5] & 0xFF);
    }

    public static String getLastTestId() {
        return sLastTestId;
    }

    public static synchronized List<String> getRecentProbeLogs() {
        return new ArrayList<String>(MEM_LOGS);
    }

    public static synchronized void clearRecentProbeLogs() {
        MEM_LOGS.clear();
    }

    public static void logProbe(Context ctx, String section, String msg) {
        String ts = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date());
        String line = "[CLUSTER_PROBE] " + ts + " | " + section + " | " + msg;
        try {
            Log.i(TAG, section + " | " + msg);
        } catch (Throwable ignored) {
        }
        synchronized (ClusterProjectionTester.class) {
            MEM_LOGS.add(0, line);
            while (MEM_LOGS.size() > MAX_MEM_LOGS) {
                MEM_LOGS.remove(MEM_LOGS.size() - 1);
            }
        }
        if (ctx != null) {
            try {
                CarFullLogCollector.getInstance().appendRawLogLine(ctx, line);
            } catch (Throwable ignored) {
            }
        }
    }

    public static void recordUserFeedback(Context ctx, String testId, String verdict, String note) {
        String id = (testId == null || testId.trim().isEmpty()) ? sLastTestId : testId.trim();
        String extra = (note == null || note.trim().isEmpty()) ? "" : (" note=" + note.trim());
        logProbe(ctx, "USER_FEEDBACK", "test=" + id + " verdict=" + verdict + extra);
    }

    /** Formats multi-dimensional car observation feedback cleanly for D1/cloud logs (unit-testable). */
    public static String formatStructuredFeedback(
            String testId, List<String> visual, List<String> audio,
            List<String> zone, List<String> detail, String note) {
        String id = (testId == null || testId.trim().isEmpty()) ? "UNKNOWN" : testId.trim();
        StringBuilder sb = new StringBuilder();
        sb.append("test=").append(id);
        sb.append(" visual=[").append(joinTags(visual)).append(']');
        sb.append(" audio=[").append(joinTags(audio)).append(']');
        sb.append(" zone=[").append(joinTags(zone)).append(']');
        sb.append(" detail=[").append(joinTags(detail)).append(']');
        if (note != null && !note.trim().isEmpty()) {
            sb.append(" note=").append(note.trim().replace('\n', ' '));
        }
        return sb.toString();
    }

    private static String joinTags(List<String> tags) {
        if (tags == null || tags.isEmpty()) return "未选";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < tags.size(); i++) {
            String s = tags.get(i);
            if (s == null || s.trim().isEmpty()) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(s.trim());
        }
        return sb.length() == 0 ? "未选" : sb.toString();
    }

    private static String writeIntDiag(Q05VhalBridge vhal, int propId, int areaId, int val) {
        Object cm = vhal.getClusterManager();
        if (cm != null) {
            try {
                Method m = cm.getClass().getMethod("setIntProperty", int.class, int.class, int.class);
                m.invoke(cm, propId, areaId, val);
                return "OK(cluster)";
            } catch (Throwable t) {
                // fall through to CarPropertyManager
                boolean ok = vhal.writeInt(propId, areaId, val);
                return ok ? "OK(propMgr)" : ("FAIL(cm:" + shortErr(t) + "|pm:" + vhal.getLastError() + ")");
            }
        }
        boolean ok = vhal.writeInt(propId, areaId, val);
        return ok ? "OK(propMgr)" : ("FAIL(" + vhal.getLastError() + ")");
    }

    private static String writeBytesDiag(Q05VhalBridge vhal, int propId, int areaId, byte[] val) {
        boolean ok = vhal.writeBytes(propId, areaId, val);
        return ok ? "OK" : ("FAIL(" + vhal.getLastError() + ")");
    }

    private static String writeIntArrayDiag(Q05VhalBridge vhal, int propId, int areaId, int[] val) {
        boolean ok = vhal.writeIntArray(propId, areaId, val);
        return ok ? "OK(int[])" : ("FAIL(" + vhal.getLastError() + ")");
    }

    private static String shortErr(Throwable t) {
        Throwable c = t;
        while (c.getCause() != null) c = c.getCause();
        String m = c.getMessage();
        return c.getClass().getSimpleName() + (m != null && !m.isEmpty() ? (":" + m) : "");
    }

    // ---- 1. Full Read-Only Hardware, Display, VHAL, Binder & Network Environment Probe ----

    public static String probeEnvironment(Context ctx) {
        sLastTestId = "ENV_PROBE";
        StringBuilder ui = new StringBuilder();
        Context app = ctx.getApplicationContext();

        // 1A. DisplayManager & Presentation Displays
        String dispSummary = inspectDisplays(app, true);
        ui.append("【显示设备】\n").append(dispSummary).append("\n");

        // 1B. CarService & Cluster VHAL snapshot
        Q05VhalBridge vhal = Q05VhalBridge.getInstance(app);
        boolean ok = vhal.ensureConnected();
        Object cm = vhal.getClusterManager();
        StringBuilder vhalSb = new StringBuilder();
        vhalSb.append("CarService=").append(ok ? "已连接" : "未连接")
                .append(" | ClusterMgr=").append(cm != null ? "可用" : "null");
        if (ok) {
            byte[] ipVer = vhal.readBytes(PROP_IP_VERSION_INFO, AREA_GLOBAL);
            byte[] fd01 = vhal.readBytes(PROP_VENDOR_OFFLINE_FD01, AREA_GLOBAL);
            String fd01B3 = (fd01 != null && fd01.length > 3)
                    ? String.format(Locale.US, "0x%02X(dualBits=%d)", fd01[3] & 0xFF, ((fd01[3] & 0xFF) >> 1) & 7)
                    : "null";
            Integer lvds = vhal.readInt(PROP_IP_LVDS_SWITCH, AREA_GLOBAL);
            Integer ipNavi = vhal.readInt(PROP_IP_NAVI_STATE_RO, AREA_GLOBAL);
            Integer apNavi = vhal.readInt(PROP_AP_NAVI_STATE, AREA_GLOBAL);
            Integer dMode = vhal.readInt(PROP_IP_DISPLAY_MODE, AREA_GLOBAL);
            Integer dModeSet = vhal.readInt(PROP_IP_DISPLAY_MODE_SET, AREA_GLOBAL);
            Integer dTheme = vhal.readInt(PROP_IP_DISPLAY_THEME_STATE, AREA_GLOBAL);
            Integer drvTheme0 = vhal.readInt(PROP_IP_DRIVER_MODE_THEME, 0);
            Integer dReq = vhal.readInt(PROP_IP_DISPLAY_REQ, AREA_GLOBAL);
            byte[] phoneSt = vhal.readBytes(PROP_AP_PHONE_STATE, AREA_GLOBAL);

            vhalSb.append(" | IP_VER=").append(parseIpVersion(ipVer))
                    .append(" | FD01[3]=").append(fd01B3)
                    .append(" | LVDS=").append(lvds)
                    .append(" | IP_NAVI=").append(ipNavi)
                    .append(" | AP_NAVI=").append(apNavi)
                    .append(" | DISP_MODE=").append(dMode)
                    .append(" | MODE_SET=").append(dModeSet)
                    .append(" | REQ=").append(dReq)
                    .append(" | THEME_ST=").append(dTheme)
                    .append(" | DRV_THEME0=").append(drvTheme0)
                    .append(" | PHONE_ST=").append(bytesToHex(phoneSt, 4));
        }
        logProbe(app, "ENV_VHAL", vhalSb.toString());
        ui.append("【VHAL 仪表态】\n").append(vhalSb).append("\n");

        // 1C. WT_CaDoubleInteractiveService Binders via SVR_MNG_SERVICE
        String binderRes = probeDoubleBinders(app);
        ui.append("【双屏服务 Binder】\n").append(binderRes).append("\n");

        // 1D. Network interfaces (check usb0 / 192.168.2.x without blocking)
        String netRes = inspectNetInterfaces(app);
        ui.append("【网络接口】\n").append(netRes);
        return ui.toString();
    }

    public static String inspectDisplays(Context ctx, boolean logIt) {
        StringBuilder sb = new StringBuilder();
        try {
            DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
            Display[] all = dm != null ? dm.getDisplays() : new Display[0];
            Display[] pres = dm != null ? dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION) : new Display[0];
            sb.append("总屏幕数=").append(all.length).append(" | Presentation副屏数=").append(pres.length);
            for (Display d : all) {
                android.graphics.Point sz = new android.graphics.Point();
                d.getRealSize(sz);
                sb.append(" | #").append(d.getDisplayId())
                        .append("(").append(d.getName()).append(" ")
                        .append(sz.x).append("x").append(sz.y)
                        .append("@").append(Math.round(d.getRefreshRate())).append("Hz")
                        .append(" flags=0x").append(Integer.toHexString(d.getFlags()))
                        .append(" st=").append(d.getState()).append(")");
            }
        } catch (Throwable t) {
            sb.append("DisplayManager异常:").append(shortErr(t));
        }
        String res = sb.toString();
        if (logIt) logProbe(ctx, "ENV_DISPLAY", res);
        return res;
    }

    public static String probeDoubleBinders(Context ctx) {
        String[] names = new String[] {
                "com.incall.double.INTERACTIVE_SERVICE",
                "com.incall.double.MEDIA_SERVICE",
                "com.incall.double.PHONE_SERVICE",
                "com.incall.double.AI_SERVICE"
        };
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < names.length; i++) {
            if (i > 0) sb.append(" | ");
            String shortName = names[i].substring(names[i].lastIndexOf('.') + 1);
            IBinder b = Q05VhalBridge.getIncallServerBinder(names[i]);
            if (b == null) {
                sb.append(shortName).append("=null");
            } else {
                String desc = "";
                try { desc = b.getInterfaceDescriptor(); } catch (Throwable ignored) {}
                sb.append(shortName).append("=ALIVE(").append(b.pingBinder()).append(",").append(desc).append(")");
            }
        }
        String res = sb.toString();
        logProbe(ctx, "ENV_BINDERS", res);
        return res;
    }

    private static String inspectNetInterfaces(Context ctx) {
        StringBuilder sb = new StringBuilder();
        boolean hasUsb0 = false;
        try {
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            while (nis != null && nis.hasMoreElements()) {
                NetworkInterface ni = nis.nextElement();
                String n = ni.getName();
                if ("usb0".equals(n) || n.startsWith("eth") || n.startsWith("rndis") || n.startsWith("wlan") || n.startsWith("ap")) {
                    if ("usb0".equals(n) || n.startsWith("rndis")) hasUsb0 = true;
                    StringBuilder ips = new StringBuilder();
                    Enumeration<InetAddress> addrs = ni.getInetAddresses();
                    while (addrs != null && addrs.hasMoreElements()) {
                        InetAddress a = addrs.nextElement();
                        if (!a.isLoopbackAddress() && a.getHostAddress().indexOf(':') < 0) {
                            if (ips.length() > 0) ips.append(',');
                            ips.append(a.getHostAddress());
                        }
                    }
                    if (sb.length() > 0) sb.append(" | ");
                    sb.append(n).append("(up=").append(ni.isUp()).append(",ip=").append(ips.length() > 0 ? ips : "none").append(")");
                }
            }
        } catch (Throwable t) {
            sb.append("ERR:").append(shortErr(t));
        }
        String res = "usb0=" + hasUsb0 + (sb.length() > 0 ? (" | " + sb) : "");
        logProbe(ctx, "ENV_NET", res);
        return res;
    }

    // ---- 2. Secondary Display Presentation & LVDS Signaling Tests ----

    public static String testSecondaryPresentation(final Activity act, final String customText) {
        sLastTestId = "PRESENTATION_DISPLAY1";
        if (act == null || act.isFinishing()) return "Activity 未就绪";
        DisplayManager dm = (DisplayManager) act.getSystemService(Context.DISPLAY_SERVICE);
        Display target = null;
        if (dm != null) {
            Display[] pres = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION);
            if (pres != null && pres.length > 0) target = pres[0];
            if (target == null) {
                for (Display d : dm.getDisplays()) {
                    if (d.getDisplayId() != Display.DEFAULT_DISPLAY && d.isValid()) {
                        target = d;
                        break;
                    }
                }
            }
        }
        if (target == null) {
            String msg = "未发现物理副屏（DisplayManager 仅存在主屏 Display 0）";
            logProbe(act, "PRESENTATION", msg + " | " + inspectDisplays(act, false));
            return msg;
        }
        final Display chosen = target;
        final String label = (customText == null || customText.trim().isEmpty())
                ? "启源魔方 · 仪表副屏投屏测试" : customText.trim();
        mainHandler().post(new Runnable() {
            @Override
            public void run() {
                dismissPresentationInternal();
                try {
                    Presentation p = new Presentation(act, chosen) {
                        @Override
                        protected void onCreate(Bundle savedInstanceState) {
                            super.onCreate(savedInstanceState);
                            LinearLayout root = new LinearLayout(getContext());
                            root.setOrientation(LinearLayout.VERTICAL);
                            root.setGravity(Gravity.CENTER);
                            root.setBackgroundColor(Color.parseColor("#0B1220"));
                            root.setPadding(40, 40, 40, 40);

                            TextView t1 = new TextView(getContext());
                            t1.setText(label);
                            t1.setTextColor(Color.parseColor("#38BDF8"));
                            t1.setTextSize(34f);
                            t1.setTypeface(null, Typeface.BOLD);
                            t1.setGravity(Gravity.CENTER);
                            root.addView(t1);

                            TextView t2 = new TextView(getContext());
                            android.graphics.Point sz = new android.graphics.Point();
                            chosen.getRealSize(sz);
                            t2.setText("Display #" + chosen.getDisplayId() + " (" + chosen.getName()
                                    + ") · " + sz.x + "×" + sz.y + " · 10秒后自动关闭");
                            t2.setTextColor(Color.WHITE);
                            t2.setTextSize(20f);
                            t2.setGravity(Gravity.CENTER);
                            t2.setPadding(0, 20, 0, 20);
                            root.addView(t2);

                            View bar = new View(getContext());
                            bar.setBackgroundColor(Color.parseColor("#34D399"));
                            root.addView(bar, new LinearLayout.LayoutParams(420, 12));
                            setContentView(root);
                        }
                    };
                    p.show();
                    sActivePresentation = p;
                    logProbe(act, "PRESENTATION", "SHOW_OK displayId=" + chosen.getDisplayId()
                            + " name=" + chosen.getName() + " text=" + label);
                    mainHandler().postDelayed(new Runnable() {
                        @Override public void run() { dismissPresentationInternal(); }
                    }, 10_000L);
                } catch (Throwable t) {
                    logProbe(act, "PRESENTATION", "SHOW_FAIL " + shortErr(t));
                }
            }
        });
        return "已向副屏 Display #" + chosen.getDisplayId() + " 发起 Presentation 渲染（10秒自动关闭）";
    }

    public static void dismissPresentationInternal() {
        Presentation p = sActivePresentation;
        sActivePresentation = null;
        if (p != null) {
            try {
                if (p.isShowing()) p.dismiss();
            } catch (Throwable ignored) {
            }
        }
    }

    public static String testLvdsSignaling(final Context ctx) {
        sLastTestId = "LVDS_SIGNAL";
        final Context app = ctx.getApplicationContext();
        Q05VhalBridge vhal = Q05VhalBridge.getInstance(app);
        if (!vhal.ensureConnected()) return "VHAL 未连接";
        Integer before = vhal.readInt(PROP_IP_LVDS_SWITCH, AREA_GLOBAL);
        sSavedLvds = before != null ? before : Integer.valueOf(0);
        String rSlide = writeBytesDiag(vhal, PROP_IP_SLIDING_EVENT, AREA_GLOBAL, new byte[] { 1, 1 });
        String rSw = writeIntDiag(vhal, PROP_IP_LVDS_SWITCH, AREA_GLOBAL, 1);
        String rDone = writeIntDiag(vhal, PROP_IP_LVDS_DONE, AREA_GLOBAL, 1);
        Integer after = vhal.readInt(PROP_IP_LVDS_SWITCH, AREA_GLOBAL);
        String dispDuring = inspectDisplays(app, false);
        String detail = "before=" + before + " slide=" + rSlide + " lvdsSw(1)=" + rSw
                + " done(1)=" + rDone + " after=" + after + " | " + dispDuring;
        logProbe(app, "LVDS_TEST", detail);
        mainHandler().postDelayed(new Runnable() {
            @Override
            public void run() {
                new Thread(new Runnable() {
                    @Override public void run() {
                        Q05VhalBridge v = Q05VhalBridge.getInstance(app);
                        int restore = sSavedLvds != null ? sSavedLvds.intValue() : 0;
                        String r1 = writeIntDiag(v, PROP_IP_LVDS_SWITCH, AREA_GLOBAL, restore);
                        String r2 = writeBytesDiag(v, PROP_IP_SLIDING_EVENT, AREA_GLOBAL, new byte[] { 1, 2 });
                        logProbe(app, "LVDS_RESTORE", "restore=" + restore + " sw=" + r1 + " slideBack=" + r2);
                    }
                }, "catool-lvds-restore").start();
            }
        }, 5_000L);
        return "已发送飞屏/LVDS信令（5秒自动复位）：" + detail;
    }

    // ---- 3. Navigation CAN/VHAL Direct Projection (Turn + Distance + Road Name + Lanes + Progress) ----

    public static String testNaviProjection(Context ctx, String customRoad, int turnIcon, int distMeters) {
        sLastTestId = "NAVI_TBT";
        Context app = ctx.getApplicationContext();
        Q05VhalBridge vhal = Q05VhalBridge.getInstance(app);
        if (!vhal.ensureConnected()) return "VHAL 未连接";

        String road = (customRoad == null || customRoad.trim().isEmpty())
                ? "启源魔方仪表导航测试" : customRoad.trim();
        int dist = Math.max(0, Math.min(0x1FFFF, distMeters));
        byte[] roadBytes = encodeRoadName64(road);
        byte[] laneBytes = encodeLaneBytes8(1, 1, 2, 0, 0, 0, 0, 0);

        String rSt = writeIntDiag(vhal, PROP_AP_NAVI_STATE, AREA_GLOBAL, 2);
        String rBg = writeIntDiag(vhal, PROP_IP_NAVI_BACKGROUND, AREA_GLOBAL, 0);
        String rTag = writeIntDiag(vhal, PROP_IP_NAVI_TAG_NUM, AREA_GLOBAL, turnIcon);
        String rNum = writeIntDiag(vhal, PROP_AP_NAVI_NUMBER, AREA_GLOBAL, turnIcon);
        String rNum2 = writeIntDiag(vhal, PROP_AP_NAVI_NUMBER_V2, AREA_GLOBAL, turnIcon);
        String rDist1 = writeIntDiag(vhal, PROP_IP_NEXT_CROSSING_DIST, AREA_GLOBAL, dist);
        String rDist2 = writeIntDiag(vhal, PROP_IP_NAVI_DISTANCE, AREA_GLOBAL, dist);
        String rRoad = writeBytesDiag(vhal, PROP_IP_NEXT_ROAD_NAME, AREA_GLOBAL, roadBytes);
        String rLane = writeBytesDiag(vhal, PROP_IP_NAVI_LANE, AREA_GLOBAL, laneBytes);
        String rPct = writeIntDiag(vhal, PROP_IP_FINISH_PERCENT, AREA_GLOBAL, 68);
        String rComp = writeBytesDiag(vhal, PROP_IP_NAVI_COMPASS, AREA_GLOBAL, new byte[] { 0, 90 });

        Integer rbSt = vhal.readInt(PROP_AP_NAVI_STATE, AREA_GLOBAL);
        Integer rbIp = vhal.readInt(PROP_IP_NAVI_STATE_RO, AREA_GLOBAL);
        String detail = "road=\"" + road + "\" turn=" + turnIcon + " dist=" + dist
                + " | st=" + rSt + " bg=" + rBg + " tag=" + rTag + " num=" + rNum + " numV2=" + rNum2
                + " d1=" + rDist1 + " d2=" + rDist2 + " roadW=" + rRoad + " laneW=" + rLane
                + " pct=" + rPct + " comp=" + rComp
                + " | readBack(apNavi=" + rbSt + ",ipNavi=" + rbIp + ")"
                + " | roadHex=" + bytesToHex(roadBytes, 24);
        logProbe(app, "NAVI_TBT", detail);
        return "已向仪表发送导航 TBT 与路名「" + road + "」（" + dist + "m）\n"
                + "状态:" + rSt + " · 路名:" + rRoad + " · 转向:" + rTag + " · 车道:" + rLane;
    }

    public static String clearNaviProjection(Context ctx) {
        Context app = ctx.getApplicationContext();
        Q05VhalBridge vhal = Q05VhalBridge.getInstance(app);
        if (!vhal.ensureConnected()) return "VHAL 未连接";
        writeBytesDiag(vhal, PROP_IP_NEXT_ROAD_NAME, AREA_GLOBAL, new byte[64]);
        writeBytesDiag(vhal, PROP_IP_NAVI_LANE, AREA_GLOBAL, new byte[8]);
        writeIntDiag(vhal, PROP_IP_NAVI_TAG_NUM, AREA_GLOBAL, 0);
        writeIntDiag(vhal, PROP_AP_NAVI_NUMBER, AREA_GLOBAL, 0);
        writeIntDiag(vhal, PROP_AP_NAVI_NUMBER_V2, AREA_GLOBAL, 0);
        writeIntDiag(vhal, PROP_IP_NEXT_CROSSING_DIST, AREA_GLOBAL, 0);
        writeIntDiag(vhal, PROP_IP_NAVI_DISTANCE, AREA_GLOBAL, 0);
        writeIntDiag(vhal, PROP_IP_FINISH_PERCENT, AREA_GLOBAL, 0);
        String r1 = writeIntDiag(vhal, PROP_AP_NAVI_STATE, AREA_GLOBAL, 1);
        String r0 = writeIntDiag(vhal, PROP_AP_NAVI_STATE, AREA_GLOBAL, 0);
        logProbe(app, "NAVI_CLEAR", "stop=" + r1 + " idle=" + r0);
        return "已复位清除导航测试状态";
    }

    // ---- 4. Media CAN/VHAL Direct Projection (Bypasses DoubleInteractiveService isCanType()==false) ----

    public static String testMediaProjection(Context ctx, int sourceType, String songTitle, String singerName) {
        sLastTestId = "MEDIA_SRC_" + sourceType;
        Context app = ctx.getApplicationContext();
        Q05VhalBridge vhal = Q05VhalBridge.getInstance(app);
        if (!vhal.ensureConnected()) return "VHAL 未连接";

        String song = (songTitle == null || songTitle.trim().isEmpty())
                ? "启源魔方媒体投放测试" : songTitle.trim();
        String singer = (singerName == null || singerName.trim().isEmpty())
                ? "启源魔方 · Q05" : singerName.trim();

        // Try BOTH int[] (per CanDataTransfer) AND scalar int (per vhal_properties_all.csv INT32) + BODY_CURRENT_MEDIA_INFO
        String rSrcArr = writeIntArrayDiag(vhal, PROP_AP_PLAYING_SOURCE, AREA_GLOBAL, new int[] { sourceType, 1 });
        String rSrcInt = writeIntDiag(vhal, PROP_AP_PLAYING_SOURCE, AREA_GLOBAL, sourceType);
        String rBodyMedia = writeIntDiag(vhal, PROP_BODY_CUR_MEDIA_INFO, AREA_GLOBAL, sourceType);

        byte[] songBuf = encodeMediaText50(sourceType, song);
        byte[] singerBuf = encodeMediaText50(sourceType, singer);
        byte[] totBuf = encodeMediaTime5(sourceType, 260); // 04:20
        byte[] curBuf = encodeMediaTime5(sourceType, 88);  // 01:28

        String rSong = writeBytesDiag(vhal, PROP_AP_MEDIA_SONG, AREA_GLOBAL, songBuf);
        String rSinger = writeBytesDiag(vhal, PROP_AP_MEDIA_SINGER, AREA_GLOBAL, singerBuf);
        String rTot = writeBytesDiag(vhal, PROP_AP_MEDIA_TOTAL_TIME, AREA_GLOBAL, totBuf);
        String rCur = writeBytesDiag(vhal, PROP_AP_MEDIA_CUR_TIME, AREA_GLOBAL, curBuf);

        String detail = "src=" + sourceType + " song=\"" + song + "\" singer=\"" + singer + "\""
                + " | srcArr=" + rSrcArr + " srcInt=" + rSrcInt + " bodyMedia=" + rBodyMedia
                + " | songW=" + rSong + " singerW=" + rSinger + " totW=" + rTot + " curW=" + rCur
                + " | songHex=" + bytesToHex(songBuf, 20);
        logProbe(app, "MEDIA_TEST", detail);
        return "已直写仪表多媒体（源=" + sourceType + " · 曲目「" + song + "」）\n"
                + "源(int[]):" + rSrcArr + " / (int):" + rSrcInt + " · 歌名:" + rSong + " · 歌手:" + rSinger;
    }

    public static String clearMediaProjection(Context ctx) {
        Context app = ctx.getApplicationContext();
        Q05VhalBridge vhal = Q05VhalBridge.getInstance(app);
        if (!vhal.ensureConnected()) return "VHAL 未连接";
        writeBytesDiag(vhal, PROP_AP_MEDIA_SONG, AREA_GLOBAL, encodeMediaText50(0, ""));
        writeBytesDiag(vhal, PROP_AP_MEDIA_SINGER, AREA_GLOBAL, encodeMediaText50(0, ""));
        writeIntDiag(vhal, PROP_AP_PLAYING_SOURCE, AREA_GLOBAL, 0);
        logProbe(app, "MEDIA_CLEAR", "reset media source=0");
        return "已复位清除多媒体测试数据";
    }

    // ---- 5. Phone / Contact Banner Direct Projection (auto-clears after 6s for safety) ----

    public static String testPhoneProjection(final Context ctx, String contactName, String phoneNum, int lineStatus) {
        sLastTestId = "PHONE_BANNER";
        final Context app = ctx.getApplicationContext();
        Q05VhalBridge vhal = Q05VhalBridge.getInstance(app);
        if (!vhal.ensureConnected()) return "VHAL 未连接";

        String name = (contactName == null || contactName.trim().isEmpty())
                ? "启源魔方自定义消息" : contactName.trim();
        String num = (phoneNum == null || phoneNum.trim().isEmpty()) ? "10086" : phoneNum.trim();

        byte[] stBuf = new byte[] { 0, (byte) lineStatus };
        byte[] nameBuf = encodePhoneContact49(lineStatus, name);
        byte[] numBuf = encodePhoneNumber33(lineStatus, num);
        byte[] timeBuf = encodePhoneTime4(lineStatus, 75);

        String rSt = writeBytesDiag(vhal, PROP_AP_PHONE_STATE, AREA_GLOBAL, stBuf);
        String rName = writeBytesDiag(vhal, PROP_AP_PHONE_CONTACT, AREA_GLOBAL, nameBuf);
        String rNum = writeBytesDiag(vhal, PROP_AP_PHONE_NUMBER, AREA_GLOBAL, numBuf);
        String rTime = writeBytesDiag(vhal, PROP_AP_TEL_HOLDING_TIME, AREA_GLOBAL, timeBuf);
        byte[] rb = vhal.readBytes(PROP_AP_PHONE_STATE, AREA_GLOBAL);

        String detail = "lineStatus=" + lineStatus + " contact=\"" + name + "\" num=" + num
                + " | st=" + rSt + " name=" + rName + " num=" + rNum + " time=" + rTime
                + " | readBackSt=" + bytesToHex(rb, 4);
        logProbe(app, "PHONE_TEST", detail);
        mainHandler().postDelayed(new Runnable() {
            @Override public void run() {
                new Thread(new Runnable() {
                    @Override public void run() { clearPhoneProjection(app); }
                }, "catool-phone-clear").start();
            }
        }, 6_000L);
        return "已发送仪表来电/通话自定义文案「" + name + "」（6秒自动挂断清除）\n"
                + "状态:" + rSt + " · 联系人:" + rName + " · 号码:" + rNum;
    }

    public static String clearPhoneProjection(Context ctx) {
        Context app = ctx.getApplicationContext();
        Q05VhalBridge vhal = Q05VhalBridge.getInstance(app);
        if (!vhal.ensureConnected()) return "VHAL 未连接";
        String rSt = writeBytesDiag(vhal, PROP_AP_PHONE_STATE, AREA_GLOBAL, new byte[] { 0, 0 });
        writeBytesDiag(vhal, PROP_AP_PHONE_CONTACT, AREA_GLOBAL, new byte[49]);
        writeBytesDiag(vhal, PROP_AP_PHONE_NUMBER, AREA_GLOBAL, new byte[33]);
        writeBytesDiag(vhal, PROP_AP_TEL_HOLDING_TIME, AREA_GLOBAL, new byte[4]);
        logProbe(app, "PHONE_CLEAR", "hangup/idle=" + rSt);
        return "已复位清除电话弹窗测试状态";
    }

    // ---- 6. Cluster Display Mode, Theme, Weather/Sunrise/Sunset & Alert/Sound Tests ----

    public static String testDisplayModeSwitch(Context ctx, int targetMode) {
        sLastTestId = "DISPLAY_MODE_" + targetMode;
        Context app = ctx.getApplicationContext();
        Q05VhalBridge vhal = Q05VhalBridge.getInstance(app);
        if (!vhal.ensureConnected()) return "VHAL 未连接";

        Integer beforeMode = vhal.readInt(PROP_IP_DISPLAY_MODE, AREA_GLOBAL);
        Integer beforeSet = vhal.readInt(PROP_IP_DISPLAY_MODE_SET, AREA_GLOBAL);
        Integer beforeReq = vhal.readInt(PROP_IP_DISPLAY_REQ, AREA_GLOBAL);
        if (sSavedDisplayMode == null && beforeMode != null) sSavedDisplayMode = beforeMode;

        String rSet = writeIntDiag(vhal, PROP_IP_DISPLAY_MODE_SET, AREA_GLOBAL, targetMode);
        String rMode = writeIntDiag(vhal, PROP_IP_DISPLAY_MODE, AREA_GLOBAL, targetMode);
        String rReq = writeIntDiag(vhal, PROP_IP_DISPLAY_REQ, AREA_GLOBAL, targetMode);
        Integer afterMode = vhal.readInt(PROP_IP_DISPLAY_MODE, AREA_GLOBAL);

        String detail = "target=" + targetMode + " before(mode=" + beforeMode + ",set=" + beforeSet + ",req=" + beforeReq + ")"
                + " | wSet=" + rSet + " wMode=" + rMode + " wReq=" + rReq + " | afterMode=" + afterMode;
        logProbe(app, "DISPLAY_MODE", detail);
        return "已发送仪表切页/显示模式指令（目标=" + targetMode + "）\n"
                + "原值:" + beforeMode + " → 写入后:" + afterMode + "（" + rSet + "/" + rMode + "）";
    }

    public static String testClusterThemeSwitch(Context ctx, int targetTheme) {
        sLastTestId = "CLUSTER_THEME_" + targetTheme;
        Context app = ctx.getApplicationContext();
        Q05VhalBridge vhal = Q05VhalBridge.getInstance(app);
        if (!vhal.ensureConnected()) return "VHAL 未连接";

        Integer beforeSt = vhal.readInt(PROP_IP_DISPLAY_THEME_STATE, AREA_GLOBAL);
        Integer beforeDrv0 = vhal.readInt(PROP_IP_DRIVER_MODE_THEME, 0);
        if (sSavedTheme == null && beforeDrv0 != null) sSavedTheme = beforeDrv0;

        String rW = writeIntDiag(vhal, PROP_IP_DRIVER_MODE_THEME, 0, targetTheme);
        Integer afterSt = vhal.readInt(PROP_IP_DISPLAY_THEME_STATE, AREA_GLOBAL);
        Integer afterDrv0 = vhal.readInt(PROP_IP_DRIVER_MODE_THEME, 0);
        String detail = "target=" + targetTheme + " before(st=" + beforeSt + ",drv0=" + beforeDrv0 + ")"
                + " | write=" + rW + " | after(st=" + afterSt + ",drv0=" + afterDrv0 + ")";
        logProbe(app, "CLUSTER_THEME", detail);
        return "已发送仪表主题联动指令（目标=" + targetTheme + "）\n"
                + "主题态:" + beforeSt + " → " + afterSt + " · 写入:" + rW;
    }

    public static String testWeatherAndTime(Context ctx) {
        sLastTestId = "WEATHER_INFO";
        Context app = ctx.getApplicationContext();
        Q05VhalBridge vhal = Q05VhalBridge.getInstance(app);
        if (!vhal.ensureConnected()) return "VHAL 未连接";

        String rW = writeBytesDiag(vhal, PROP_IP_SET_INFO, 3, new byte[] { 1 });
        String rLoc = writeBytesDiag(vhal, PROP_IP_SET_INFO, 4, new byte[] { 1 });
        String rRise = writeBytesDiag(vhal, PROP_IP_SET_INFO, 17, new byte[] { 6, 30 });
        String rSet = writeBytesDiag(vhal, PROP_IP_SET_INFO, 18, new byte[] { 18, 45 });
        String detail = "weather(a3)=" + rW + " loc(a4)=" + rLoc + " sunrise(a17)=" + rRise + " sunset(a18)=" + rSet;
        logProbe(app, "WEATHER_TIME", detail);
        return "已向仪表发送天气与日出/日落测试包：\n" + detail;
    }

    public static String testAlertsAndSounds(final Context ctx) {
        sLastTestId = "ALERT_SOUND";
        final Context app = ctx.getApplicationContext();
        Q05VhalBridge vhal = Q05VhalBridge.getInstance(app);
        if (!vhal.ensureConnected()) return "VHAL 未连接";

        String rSound = writeIntDiag(vhal, PROP_IP_MSG_ALERT_SOUND, AREA_GLOBAL, 1);
        String rTired = writeIntDiag(vhal, PROP_IP_TIRED_STATUS, AREA_GLOBAL, 1);
        String rDist = writeIntDiag(vhal, PROP_IP_DISTRACTION_WARN, AREA_GLOBAL, 1);
        String detail = "msgSound=" + rSound + " tired=" + rTired + " distract=" + rDist;
        logProbe(app, "ALERT_TEST", detail);
        mainHandler().postDelayed(new Runnable() {
            @Override public void run() {
                new Thread(new Runnable() {
                    @Override public void run() {
                        Q05VhalBridge v = Q05VhalBridge.getInstance(app);
                        writeIntDiag(v, PROP_IP_MSG_ALERT_SOUND, AREA_GLOBAL, 0);
                        writeIntDiag(v, PROP_IP_TIRED_STATUS, AREA_GLOBAL, 0);
                        writeIntDiag(v, PROP_IP_DISTRACTION_WARN, AREA_GLOBAL, 0);
                        logProbe(app, "ALERT_CLEAR", "reset alerts to 0");
                    }
                }, "catool-alert-clear").start();
            }
        }, 4_000L);
        return "已发送仪表提示音与告警弹窗测试（4秒自动复位）：\n" + detail;
    }

    /** Isolates which CAN warning triggers the cluster "ding" chime (Tired 0C8A -> Distract 0C8B -> WarnNum 3444). */
    public static String testCanDingSoundIsolation(final Context ctx) {
        sLastTestId = "CAN_DING_ISOLATION";
        final Context app = ctx.getApplicationContext();
        Q05VhalBridge vhal = Q05VhalBridge.getInstance(app);
        if (!vhal.ensureConnected()) return "VHAL 未连接";

        String rTired = writeIntDiag(vhal, PROP_IP_TIRED_STATUS, AREA_GLOBAL, 1);
        try { Thread.sleep(1600L); } catch (InterruptedException ignored) {}
        writeIntDiag(vhal, PROP_IP_TIRED_STATUS, AREA_GLOBAL, 0);
        try { Thread.sleep(900L); } catch (InterruptedException ignored) {}

        String rDist = writeIntDiag(vhal, PROP_IP_DISTRACTION_WARN, AREA_GLOBAL, 1);
        try { Thread.sleep(1600L); } catch (InterruptedException ignored) {}
        writeIntDiag(vhal, PROP_IP_DISTRACTION_WARN, AREA_GLOBAL, 0);
        try { Thread.sleep(900L); } catch (InterruptedException ignored) {}

        String rWarn = writeIntArrayDiag(vhal, PROP_IP_WARNING_MSG_NUM, AREA_GLOBAL, new int[] { 1 });
        try { Thread.sleep(1400L); } catch (InterruptedException ignored) {}
        writeIntArrayDiag(vhal, PROP_IP_WARNING_MSG_NUM, AREA_GLOBAL, new int[] { 0 });

        String detail = "1.tired(0C8A)=" + rTired + " | 2.distract(0C8B)=" + rDist + " | 3.warnNum(3444)=" + rWarn;
        logProbe(app, "CAN_DING_ISOLATION", detail);
        return "已间隔 2.5 秒依次触发 3 路 CAN 告警（①疲劳 → ②分神 → ③通用告警）并复位：\n" + detail;
    }

    /** Triggers a SINGLE CAN chime candidate (1=0x0C8A Tired, 2=0x0C8B Distract, 3=0x3444 WarnNum) and auto-resets. */
    public static String testCanDingSingle(final Context ctx, int which) {
        final Context app = ctx.getApplicationContext();
        Q05VhalBridge vhal = Q05VhalBridge.getInstance(app);
        if (!vhal.ensureConnected()) return "VHAL 未连接";
        String name;
        String res;
        if (which == 1) {
            sLastTestId = "CAN_DING_1_TIRED_0C8A";
            name = "① 疲劳告警 0x21400C8A";
            res = writeIntDiag(vhal, PROP_IP_TIRED_STATUS, AREA_GLOBAL, 1);
            try { Thread.sleep(1300L); } catch (InterruptedException ignored) {}
            writeIntDiag(vhal, PROP_IP_TIRED_STATUS, AREA_GLOBAL, 0);
        } else if (which == 2) {
            sLastTestId = "CAN_DING_2_DISTRACT_0C8B";
            name = "② 分神告警 0x21400C8B";
            res = writeIntDiag(vhal, PROP_IP_DISTRACTION_WARN, AREA_GLOBAL, 1);
            try { Thread.sleep(1300L); } catch (InterruptedException ignored) {}
            writeIntDiag(vhal, PROP_IP_DISTRACTION_WARN, AREA_GLOBAL, 0);
        } else {
            sLastTestId = "CAN_DING_3_WARNNUM_3444";
            name = "③ 通用告警号 0x21413444";
            res = writeIntArrayDiag(vhal, PROP_IP_WARNING_MSG_NUM, AREA_GLOBAL, new int[] { 1 });
            try { Thread.sleep(1300L); } catch (InterruptedException ignored) {}
            writeIntArrayDiag(vhal, PROP_IP_WARNING_MSG_NUM, AREA_GLOBAL, new int[] { 0 });
        }
        logProbe(app, sLastTestId, name + " write=" + res + " (auto-reset after 1.3s)");
        return "已单独触发 " + name + "（1.3 秒后自动复位）：" + res;
    }

    /** Fires a non-blocking CAN chime pulse (1=0C8A, 2=0C8B, 3=3444) when user enables turn/camera ding alert. */
    public static void triggerCanDingAsync(final Context ctx, final int which) {
        if (ctx == null || which < 1 || which > 3) return;
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                try { testCanDingSingle(app, which); } catch (Throwable ignore) {}
            }
        }, "catool-can-ding").start();
    }

    /** Sequentially triggers all 3 OEM cluster CAN sound channels (Msg / Welcome / Alarm) with 1s spacing. */
    public static String testCanClusterSoundsSequenced(final Context ctx) {
        sLastTestId = "CAN_SOUNDS_3CH";
        final Context app = ctx.getApplicationContext();
        Q05VhalBridge vhal = Q05VhalBridge.getInstance(app);
        if (!vhal.ensureConnected()) return "VHAL 未连接";

        String rMsg = writeIntDiag(vhal, PROP_IP_MSG_ALERT_SOUND, AREA_GLOBAL, 1);
        try { Thread.sleep(1000L); } catch (InterruptedException ignored) {}
        writeIntDiag(vhal, PROP_IP_MSG_ALERT_SOUND, AREA_GLOBAL, 0);

        String rWel = writeIntDiag(vhal, PROP_IP_WELCOME_SOUND, AREA_GLOBAL, 1);
        try { Thread.sleep(1000L); } catch (InterruptedException ignored) {}
        writeIntDiag(vhal, PROP_IP_WELCOME_SOUND, AREA_GLOBAL, 0);

        String rAlm = writeIntDiag(vhal, PROP_IP_ALARM_SOUND, AREA_GLOBAL, 1);
        try { Thread.sleep(1000L); } catch (InterruptedException ignored) {}
        writeIntDiag(vhal, PROP_IP_ALARM_SOUND, AREA_GLOBAL, 0);

        String detail = "msgSound(340F)=" + rMsg + " | welcome(3410)=" + rWel + " | alarm(3411)=" + rAlm;
        logProbe(app, "CAN_SOUNDS_3CH", detail);
        return "已依次间隔 1 秒触发 3 路仪表 CAN 音效并自动复位：\n" + detail;
    }

    /** Probes DisplayManager + SurfaceControl.getBuiltInDisplay(0/1) + EVS/HU sysprops to settle LVDS hardware. */
    public static String probeSecondaryDisplayAndSurfaceControl(Context ctx) {
        Context app = ctx.getApplicationContext();
        String disp = inspectDisplays(app, true);
        String sc0 = "n/a", sc1 = "n/a";
        try {
            Class<?> sc = Class.forName("android.view.SurfaceControl");
            Method m = sc.getMethod("getBuiltInDisplay", int.class);
            sc0 = (m.invoke(null, 0) != null) ? "TOKEN_OK" : "null";
            sc1 = (m.invoke(null, 1) != null) ? "TOKEN_OK" : "null";
        } catch (Throwable t) {
            sc0 = "ERR:" + shortErr(t);
            sc1 = sc0;
        }
        String pScreen = getSysProp("sys.hu.screen");
        String pEvsIp = getSysProp("system.evs.switch.ipShowAvm");
        String pProj = getSysProp("ro.wt.project.name");
        String detail = disp + " | SurfaceControl(builtIn0=" + sc0 + ",builtIn1=" + sc1 + ")"
                + " | sys.hu.screen=" + pScreen + " | evs.ipShowAvm=" + pEvsIp + " | project=" + pProj;
        logProbe(app, "HW_SUBDISPLAY_PROBE", detail);
        return detail;
    }

    private static String getSysProp(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method g = sp.getMethod("get", String.class, String.class);
            Object v = g.invoke(null, key, "");
            return v == null ? "" : String.valueOf(v);
        } catch (Throwable t) {
            return "err";
        }
    }

    public static void recordExternalProbe(Context ctx, String tag, String detail) {
        sLastTestId = tag != null ? tag : "USB0_PROBE";
        logProbe(ctx, tag != null ? tag : "USB0", detail != null ? detail : "");
    }

    /** Directly invokes live OEM IDouInteractiveManager Binder transactions as a parallel control test. */
    public static String testOemBinderPush(Context ctx, String customText) {
        sLastTestId = "OEM_BINDER_PUSH";
        Context app = ctx.getApplicationContext();
        IBinder b = Q05VhalBridge.getIncallServerBinder("com.incall.double.INTERACTIVE_SERVICE");
        if (b == null || !b.pingBinder()) {
            logProbe(app, "OEM_BINDER", "INTERACTIVE_SERVICE unavailable");
            return "原厂 INTERACTIVE_SERVICE Binder 未就绪";
        }
        String text = (customText == null || customText.trim().isEmpty()) ? "启源魔方Binder测试" : customText.trim();
        final String desc = "com.incall.serversdk.interactive.IDouInteractiveManager";
        String rNavSt = transactInt(b, desc, 22, 1); // sendNavigateStatus(1)
        String rTurn = transactTwoInts(b, desc, 24, 3, 120); // sendNavigateTurnInfo(3, 120)
        String rRoad = transactTwoStrings(b, desc, 26, text, "前方120米右转"); // sendNavigateRoadInfo
        String rSlide = transactTwoInts(b, desc, 21, 1, 0); // sendSlidingEvent(1, 0)
        String rAiSt = transactInt(b, desc, 31, 1); // sendAISmartStatus(1)
        String rGetLog = transactNoArgBool(b, desc, 3); // sendGetLogEvent()
        String detail = "navSt=" + rNavSt + " turn=" + rTurn + " road=" + rRoad
                + " slide=" + rSlide + " aiSt=" + rAiSt + " getLog=" + rGetLog;
        logProbe(app, "OEM_BINDER", detail);
        return "已通过原厂 IDouInteractiveManager Binder 直推测试：\n" + detail;
    }

    private static String transactInt(IBinder b, String desc, int code, int v1) {
        android.os.Parcel data = android.os.Parcel.obtain();
        android.os.Parcel reply = android.os.Parcel.obtain();
        try {
            data.writeInterfaceToken(desc);
            data.writeInt(v1);
            boolean ok = b.transact(code, data, reply, 0);
            reply.readException();
            return ok ? "OK" : "FALSE";
        } catch (Throwable t) {
            return "ERR:" + shortErr(t);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static String transactTwoInts(IBinder b, String desc, int code, int v1, int v2) {
        android.os.Parcel data = android.os.Parcel.obtain();
        android.os.Parcel reply = android.os.Parcel.obtain();
        try {
            data.writeInterfaceToken(desc);
            data.writeInt(v1);
            data.writeInt(v2);
            boolean ok = b.transact(code, data, reply, 0);
            reply.readException();
            return ok ? "OK" : "FALSE";
        } catch (Throwable t) {
            return "ERR:" + shortErr(t);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static String transactTwoStrings(IBinder b, String desc, int code, String s1, String s2) {
        android.os.Parcel data = android.os.Parcel.obtain();
        android.os.Parcel reply = android.os.Parcel.obtain();
        try {
            data.writeInterfaceToken(desc);
            data.writeString(s1);
            data.writeString(s2);
            boolean ok = b.transact(code, data, reply, 0);
            reply.readException();
            return ok ? "OK" : "FALSE";
        } catch (Throwable t) {
            return "ERR:" + shortErr(t);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static String transactNoArgBool(IBinder b, String desc, int code) {
        android.os.Parcel data = android.os.Parcel.obtain();
        android.os.Parcel reply = android.os.Parcel.obtain();
        try {
            data.writeInterfaceToken(desc);
            boolean ok = b.transact(code, data, reply, 0);
            reply.readException();
            int res = reply.readInt();
            return ok ? ("OK(" + res + ")") : "FALSE";
        } catch (Throwable t) {
            return "ERR:" + shortErr(t);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static String clearAllActiveTests(Context ctx) {
        Context app = ctx.getApplicationContext();
        if (UsbClusterServer.isClusterConnected()) {
            UsbClusterServer.clearTestAiCard(app);
            UsbClusterServer.clearContextualModel(app);
            UsbClusterServer.clearTestCall(app);
            UsbClusterServer.clearTestNavi(app);
            UsbClusterServer.clearTestLvdsAnd360(app);
        }
        mainHandler().post(new Runnable() {
            @Override public void run() { dismissPresentationInternal(); }
        });
        Q05VhalBridge vhal = Q05VhalBridge.getInstance(app);
        if (vhal.ensureConnected()) {
            clearNaviProjection(app);
            clearMediaProjection(app);
            clearPhoneProjection(app);
            writeIntDiag(vhal, PROP_IP_MSG_ALERT_SOUND, AREA_GLOBAL, 0);
            writeIntDiag(vhal, PROP_IP_WELCOME_SOUND, AREA_GLOBAL, 0);
            writeIntDiag(vhal, PROP_IP_ALARM_SOUND, AREA_GLOBAL, 0);
            writeIntDiag(vhal, PROP_IP_TIRED_STATUS, AREA_GLOBAL, 0);
            writeIntDiag(vhal, PROP_IP_DISTRACTION_WARN, AREA_GLOBAL, 0);
            if (sSavedDisplayMode != null) {
                writeIntDiag(vhal, PROP_IP_DISPLAY_MODE_SET, AREA_GLOBAL, sSavedDisplayMode.intValue());
                writeIntDiag(vhal, PROP_IP_DISPLAY_MODE, AREA_GLOBAL, sSavedDisplayMode.intValue());
            }
            if (sSavedTheme != null) {
                writeIntDiag(vhal, PROP_IP_DRIVER_MODE_THEME, 0, sSavedTheme.intValue());
            }
            if (sSavedLvds != null) {
                writeIntDiag(vhal, PROP_IP_LVDS_SWITCH, AREA_GLOBAL, sSavedLvds.intValue());
            }
        }
        logProbe(app, "RESET_ALL", "All active cluster projection tests cleared & restored");
        return "已全部复位清除所有仪表测试通道";
    }
}
