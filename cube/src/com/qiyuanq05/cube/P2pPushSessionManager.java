package com.qiyuanq05.cube;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.wifi.p2p.WifiP2pGroup;
import android.net.wifi.p2p.WifiP2pInfo;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Temporary, on-demand Wi-Fi Direct Group Owner (p2p0) + UDP discovery (15218) session manager.
 * Strictly "start on open, tear down immediately on close" so p2p0 / Wi-Fi / BT radios
 * are NEVER held in the background or allowed to interfere with CarLink / HiCar / system apps.
 */
public final class P2pPushSessionManager {

    public static final int UDP_DISCOVER_PORT = 15218;
    public static final String UDP_PROBE_MAGIC = "QYCUBE_DISCOVER_V1";
    private static final String DEFAULT_P2P_GO_IP = "192.168.49.1";

    public static final class SessionSnapshot {
        public final boolean active;
        public final boolean p2pReady;
        public final boolean p2pBusyOrUnavailable;
        public final String p2pSsid;
        public final String p2pPassphrase;
        public final String p2pIp;
        public final String lanIp;
        public final String token;
        public final String qrPayload;
        public final String statusText;

        SessionSnapshot(boolean active, boolean p2pReady, boolean p2pBusyOrUnavailable,
                        String p2pSsid, String p2pPassphrase, String p2pIp,
                        String lanIp, String token, String qrPayload, String statusText) {
            this.active = active;
            this.p2pReady = p2pReady;
            this.p2pBusyOrUnavailable = p2pBusyOrUnavailable;
            this.p2pSsid = p2pSsid == null ? "" : p2pSsid;
            this.p2pPassphrase = p2pPassphrase == null ? "" : p2pPassphrase;
            this.p2pIp = (p2pIp == null || p2pIp.isEmpty()) ? DEFAULT_P2P_GO_IP : p2pIp;
            this.lanIp = lanIp == null ? "" : lanIp;
            this.token = token == null ? "" : token;
            this.qrPayload = qrPayload == null ? "" : qrPayload;
            this.statusText = statusText == null ? "" : statusText;
        }
    }

    public interface SessionListener {
        void onSessionUpdated(SessionSnapshot snapshot);
        void onTransferProgress(String fileName, long receivedBytes, long totalBytes, String phase);
        void onInstallOutcome(boolean success, boolean aborted, String packageName, String message);
    }

    private static final P2pPushSessionManager INSTANCE = new P2pPushSessionManager();

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean active = new AtomicBoolean(false);
    private volatile Context appContext;
    private volatile SessionListener listener;

    private volatile String sessionToken = "";
    private volatile String lanIp = "";
    private volatile String p2pSsid = "";
    private volatile String p2pPass = "";
    private volatile String p2pIp = DEFAULT_P2P_GO_IP;
    private volatile boolean p2pReady = false;
    private volatile boolean p2pUnavailable = false;
    private volatile String statusText = "未启动";

    private WifiP2pManager p2pManager;
    private WifiP2pManager.Channel p2pChannel;
    private BroadcastReceiver p2pReceiver;
    private volatile DatagramSocket udpSocket;
    private volatile Thread udpThread;

    private P2pPushSessionManager() {
    }

    public static P2pPushSessionManager getInstance() {
        return INSTANCE;
    }

    public boolean isActive() {
        return active.get();
    }

    public String getActiveToken() {
        return active.get() ? sessionToken : "";
    }

    public synchronized void startSession(Context context, SessionListener sessionListener) {
        if (context == null) return;
        stopSession();
        this.appContext = context.getApplicationContext();
        this.listener = sessionListener;
        this.sessionToken = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        this.lanIp = CubeLanServer.getBestLocalIpv4();
        this.p2pSsid = "";
        this.p2pPass = "";
        this.p2pIp = DEFAULT_P2P_GO_IP;
        this.p2pReady = false;
        this.p2pUnavailable = false;
        this.statusText = "正在建立临时直连通道…";
        this.active.set(true);

        CubeLanServer.getInstance().startTemporaryForPush(this.appContext);
        startUdpDiscoveryResponder();
        startWifiDirectGroup();
        emitSnapshot();
    }

    /** Immediately releases P2P group, UDP socket, and temporary push server. Zero lingering radio hold. */
    public synchronized void stopSession() {
        boolean wasActive = active.getAndSet(false);
        listener = null;
        sessionToken = "";
        p2pReady = false;
        p2pUnavailable = false;
        p2pSsid = "";
        p2pPass = "";
        statusText = "已关闭";
        mainHandler.removeCallbacksAndMessages(null);

        stopUdpDiscoveryResponder();
        teardownWifiDirectGroup();

        if (wasActive && appContext != null) {
            CubeLanServer.getInstance().stopIfTemporary();
            new ToolboxPrefs(appContext).addLog("[软件推送] 推送页面已关闭，已立即释放 P2P 与临时通道");
        }
    }

    public void notifyTransferProgress(final String fileName, final long received, final long total, final String phase) {
        final SessionListener l = listener;
        if (l == null) return;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                SessionListener cur = listener;
                if (cur != null) cur.onTransferProgress(fileName, received, total, phase);
            }
        });
    }

    public void notifyInstallOutcome(final boolean success, final boolean aborted, final String pkg, final String message) {
        final SessionListener l = listener;
        if (l == null) return;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                SessionListener cur = listener;
                if (cur != null) cur.onInstallOutcome(success, aborted, pkg, message);
            }
        });
    }

    private void startWifiDirectGroup() {
        try {
            p2pManager = (WifiP2pManager) appContext.getSystemService(Context.WIFI_P2P_SERVICE);
            if (p2pManager == null) {
                markP2pFallback("当前设备不支持 Wi-Fi 直连，已启用局域网推送");
                return;
            }
            p2pChannel = p2pManager.initialize(appContext, Looper.getMainLooper(), null);
            if (p2pChannel == null) {
                markP2pFallback("Wi-Fi 直连初始化失败，已启用局域网推送");
                return;
            }

            p2pReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (!active.get() || intent == null) return;
                    if (WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION.equals(intent.getAction())) {
                        queryP2pGroupInfo();
                    }
                }
            };
            IntentFilter f = new IntentFilter();
            f.addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION);
            f.addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION);
            appContext.registerReceiver(p2pReceiver, f);

            // First remove any stale P2P group left by prior crash, then create fresh Autonomous GO
            final WifiP2pManager mgr = p2pManager;
            final WifiP2pManager.Channel ch = p2pChannel;
            mgr.removeGroup(ch, new WifiP2pManager.ActionListener() {
                @Override public void onSuccess() { createFreshGroup(mgr, ch); }
                @Override public void onFailure(int reason) { createFreshGroup(mgr, ch); }
            });
        } catch (SecurityException se) {
            markP2pFallback("缺少定位权限，已切换局域网直连（同 Wi-Fi/热点可用）");
        } catch (Throwable t) {
            markP2pFallback("P2P 暂不可用，已切换局域网直连");
        }
    }

    private void createFreshGroup(final WifiP2pManager mgr, final WifiP2pManager.Channel ch) {
        if (!active.get()) return;
        try {
            mgr.createGroup(ch, new WifiP2pManager.ActionListener() {
                @Override
                public void onSuccess() {
                    if (!active.get()) {
                        safeRemoveGroup(mgr, ch);
                        return;
                    }
                    scheduleGroupInfoPoll(250L);
                    scheduleGroupInfoPoll(900L);
                    scheduleGroupInfoPoll(1800L);
                }

                @Override
                public void onFailure(int reason) {
                    if (!active.get()) return;
                    if (reason == WifiP2pManager.BUSY) {
                        markP2pFallback("无线互联正在占用 P2P 通道，已切换局域网直连");
                    } else if (reason == WifiP2pManager.P2P_UNSUPPORTED) {
                        markP2pFallback("P2P 未启用，已切换局域网直连");
                    } else {
                        markP2pFallback("P2P 启动受限(code=" + reason + ")，已切换局域网直连");
                    }
                }
            });
        } catch (Throwable t) {
            markP2pFallback("P2P 启动异常，已切换局域网直连");
        }
    }

    private void scheduleGroupInfoPoll(long delayMs) {
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (active.get() && !p2pReady) {
                    queryP2pGroupInfo();
                }
            }
        }, delayMs);
    }

    private void queryP2pGroupInfo() {
        if (!active.get() || p2pManager == null || p2pChannel == null) return;
        try {
            p2pManager.requestGroupInfo(p2pChannel, new WifiP2pManager.GroupInfoListener() {
                @Override
                public void onGroupInfoAvailable(WifiP2pGroup group) {
                    if (!active.get() || group == null) return;
                    String ssid = group.getNetworkName();
                    String pass = group.getPassphrase();
                    if (ssid != null && !ssid.isEmpty() && pass != null && !pass.isEmpty()) {
                        p2pSsid = ssid;
                        p2pPass = pass;
                        p2pReady = true;
                        p2pUnavailable = false;
                        lanIp = CubeLanServer.getBestLocalIpv4();
                        statusText = "P2P 直连已就绪 · 请使用启源助手扫码推送";
                        queryP2pOwnerIp();
                        emitSnapshot();
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private void queryP2pOwnerIp() {
        if (!active.get() || p2pManager == null || p2pChannel == null) return;
        try {
            p2pManager.requestConnectionInfo(p2pChannel, new WifiP2pManager.ConnectionInfoListener() {
                @Override
                public void onConnectionInfoAvailable(WifiP2pInfo info) {
                    if (!active.get() || info == null) return;
                    if (info.groupOwnerAddress != null && info.groupOwnerAddress.getHostAddress() != null) {
                        p2pIp = info.groupOwnerAddress.getHostAddress();
                        emitSnapshot();
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private void markP2pFallback(String msg) {
        p2pReady = false;
        p2pUnavailable = true;
        lanIp = CubeLanServer.getBestLocalIpv4();
        statusText = lanIp.isEmpty() ? (msg + "（请连接同一 Wi-Fi 或手机热点）") : (msg + " · " + lanIp);
        emitSnapshot();
    }

    private void teardownWifiDirectGroup() {
        BroadcastReceiver r = p2pReceiver;
        p2pReceiver = null;
        if (r != null && appContext != null) {
            try { appContext.unregisterReceiver(r); } catch (Throwable ignored) {}
        }
        final WifiP2pManager mgr = p2pManager;
        final WifiP2pManager.Channel ch = p2pChannel;
        p2pManager = null;
        p2pChannel = null;
        safeRemoveGroup(mgr, ch);
    }

    private static void safeRemoveGroup(final WifiP2pManager mgr, final WifiP2pManager.Channel ch) {
        if (mgr == null || ch == null) return;
        try {
            mgr.removeGroup(ch, new WifiP2pManager.ActionListener() {
                @Override public void onSuccess() { closeChannel(ch); }
                @Override public void onFailure(int reason) { closeChannel(ch); }
            });
        } catch (Throwable ignored) {
            closeChannel(ch);
        }
    }

    private static void closeChannel(WifiP2pManager.Channel ch) {
        if (ch == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            try { ch.close(); } catch (Throwable ignored) {}
        }
    }

    private void startUdpDiscoveryResponder() {
        stopUdpDiscoveryResponder();
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                DatagramSocket ds = null;
                try {
                    ds = new DatagramSocket(UDP_DISCOVER_PORT);
                    ds.setBroadcast(true);
                    ds.setReuseAddress(true);
                    udpSocket = ds;
                    byte[] buf = new byte[512];
                    while (active.get() && !ds.isClosed()) {
                        DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                        ds.receive(pkt);
                        String msg = new String(pkt.getData(), pkt.getOffset(), pkt.getLength(), StandardCharsets.UTF_8).trim();
                        if (!msg.startsWith(UDP_PROBE_MAGIC)) continue;

                        JSONObject resp = new JSONObject();
                        resp.put("ok", true);
                        resp.put("app", "QiyuanCube");
                        resp.put("model", AppBuildInfo.detectCarModel());
                        resp.put("version", AppBuildInfo.APP_VERSION);
                        resp.put("ip", CubeLanServer.getBestLocalIpv4());
                        resp.put("port", CubeLanServer.PORT);
                        resp.put("token", sessionToken);
                        if (p2pReady) {
                            resp.put("p2p_ip", p2pIp);
                        }
                        byte[] out = resp.toString().getBytes(StandardCharsets.UTF_8);
                        InetAddress addr = pkt.getAddress();
                        ds.send(new DatagramPacket(out, out.length, addr, pkt.getPort()));
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (ds != null) {
                        try { ds.close(); } catch (Throwable ignored) {}
                    }
                }
            }
        }, "catool-udp-discover");
        t.setDaemon(true);
        udpThread = t;
        t.start();
    }

    private void stopUdpDiscoveryResponder() {
        DatagramSocket ds = udpSocket;
        udpSocket = null;
        if (ds != null) {
            try { ds.close(); } catch (Throwable ignored) {}
        }
        udpThread = null;
    }

    private String buildQrPayload() {
        StringBuilder sb = new StringBuilder("qycube://push?v=2&p=").append(CubeLanServer.PORT);
        if (!sessionToken.isEmpty()) sb.append("&t=").append(urlEnc(sessionToken));
        String curLan = CubeLanServer.getBestLocalIpv4();
        if (!curLan.isEmpty()) sb.append("&lan=").append(urlEnc(curLan));
        if (p2pReady && !p2pSsid.isEmpty() && !p2pPass.isEmpty()) {
            sb.append("&ssid=").append(urlEnc(p2pSsid));
            sb.append("&pw=").append(urlEnc(p2pPass));
            sb.append("&p2p=").append(urlEnc(p2pIp));
        }
        return sb.toString();
    }

    private static String urlEnc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Throwable ignored) { return s; }
    }

    private void emitSnapshot() {
        final SessionSnapshot snap = new SessionSnapshot(
                active.get(), p2pReady, p2pUnavailable, p2pSsid, p2pPass, p2pIp,
                CubeLanServer.getBestLocalIpv4(), sessionToken, buildQrPayload(), statusText);
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                SessionListener l = listener;
                if (l != null) l.onSessionUpdated(snap);
            }
        });
    }

    public static String formatSpeed(long bytesPerSec) {
        if (bytesPerSec >= 1024L * 1024L) {
            return String.format(Locale.US, "%.1f MB/s", bytesPerSec / (1024.0 * 1024.0));
        }
        return String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1024.0);
    }
}
