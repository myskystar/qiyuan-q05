package com.qiyuanq05.cube;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/**
 * Lightweight low-priority foreground service that keeps full car logcat capture,
 * 1-minute incremental server upload, and LAN sync server alive reliably on Android 9.
 */
public class CarLogForegroundService extends Service {

    private static final String CHANNEL_ID = "catool_log_service_channel";
    private static final int NOTIF_ID = 15217;

    public static void ensureStarted(Context context) {
        if (context == null) return;
        ToolboxPrefs prefs = new ToolboxPrefs(context);
        boolean needCluster = prefs.isClusterAutoStartEnabled()
                || prefs.isClusterNaviLiveEnabled()
                || prefs.isClusterCarLinkNavEnabled()
                || prefs.isClusterMediaLiveEnabled();
        boolean needExterior = new ExteriorAudioPrefs(context).isAvasTakeoverEnabled();
        boolean needVhalVoice = prefs.isAccEdgeGlowEnabled()
                || needExterior
                || prefs.countEnabledBroadcastRules(com.qiyuanq05.cube.ai.SmartBroadcastEngine.allRuleIds()) > 0;
        if (!prefs.isFullLogEnabled() && !prefs.isLanServerEnabled() && !needCluster && !needVhalVoice) {
            try {
                context.stopService(new Intent(context, CarLogForegroundService.class));
            } catch (Throwable ignored) {
            }
            CarFullLogCollector.getInstance().stop();
            CubeLanServer.getInstance().stop();
            com.qiyuanq05.cube.ai.ClusterLiveProjectionManager.getInstance().stop();
            com.qiyuanq05.cube.ai.UsbClusterServer.stopServer(context);
            return;
        }
        Intent i = new Intent(context, CarLogForegroundService.class);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(i);
            } else {
                context.startService(i);
            }
        } catch (Throwable ignored) {
            // Fallback: start singletons in-process even if FGS start was blocked in locked state
            if (prefs.isFullLogEnabled()) CarFullLogCollector.getInstance().start(context);
            if (prefs.isLanServerEnabled()) CubeLanServer.getInstance().start(context);
            if (needCluster) startClusterBridgeAsync(context);
            if (needVhalVoice) warmupVhalAndVoicesAsync(context);
        }
    }

    private static void warmupVhalAndVoicesAsync(Context ctx) {
        final Context appCtx = ctx.getApplicationContext();
        com.qiyuanq05.cube.ai.SmartBroadcastEngine.getInstance().warmupAudio(appCtx);
        com.qiyuanq05.cube.ai.ExteriorAudioEngine.getInstance().syncServiceState(appCtx);
        new Thread(new Runnable() {
            @Override public void run() {
                com.qiyuanq05.cube.ai.Q05VhalBridge.getInstance(appCtx).ensureConnected();
            }
        }, "catool-vhal-warmup").start();
    }

    private static void startClusterBridgeAsync(Context ctx) {
        final Context appCtx = ctx.getApplicationContext();
        com.qiyuanq05.cube.ai.ClusterLiveProjectionManager.getInstance().start(appCtx);
        if (!com.qiyuanq05.cube.ai.UsbClusterServer.isRunning()) {
            new Thread(new Runnable() {
                @Override public void run() {
                    com.qiyuanq05.cube.ai.UsbClusterServer.startServer(appCtx);
                }
            }, "catool-usb-cluster-autostart").start();
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        promoteForeground();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        promoteForeground();
        ToolboxPrefs prefs = new ToolboxPrefs(this);
        boolean needExterior = new ExteriorAudioPrefs(this).isAvasTakeoverEnabled();
        boolean needVhalVoice = prefs.isAccEdgeGlowEnabled()
                || needExterior
                || prefs.countEnabledBroadcastRules(com.qiyuanq05.cube.ai.SmartBroadcastEngine.allRuleIds()) > 0;
        com.qiyuanq05.cube.ai.ExteriorAudioEngine.getInstance().syncServiceState(this);
        com.qiyuanq05.cube.ai.OemVoicePgsGuard.getInstance().startGuard(this, "前台守护服务启动");
        if (prefs.isFullLogEnabled()) {
            CarFullLogCollector.getInstance().start(this);
        } else {
            CarFullLogCollector.getInstance().stop();
        }
        if (prefs.isFullLogEnabled() || needVhalVoice) {
            warmupVhalAndVoicesAsync(this);
        }
        if (prefs.isLanServerEnabled()) {
            CubeLanServer.getInstance().start(this);
        } else {
            CubeLanServer.getInstance().stop();
        }
        boolean needCluster = prefs.isClusterAutoStartEnabled()
                || prefs.isClusterNaviLiveEnabled()
                || prefs.isClusterCarLinkNavEnabled()
                || prefs.isClusterMediaLiveEnabled();
        if (needCluster) {
            startClusterBridgeAsync(this);
        } else {
            com.qiyuanq05.cube.ai.ClusterLiveProjectionManager.getInstance().stop();
            com.qiyuanq05.cube.ai.UsbClusterServer.stopServer(this);
        }
        if (!prefs.isFullLogEnabled() && !prefs.isLanServerEnabled() && !needCluster && !needVhalVoice) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void promoteForeground() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm != null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID,
                        "启源魔方全量日志与局域网服务",
                        NotificationManager.IMPORTANCE_LOW
                );
                ch.setDescription("保持车机全量日志本地采集与局域网直连在线（仅本地存储）");
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
            Intent openIntent = new Intent(this, MainActivity.class);
            openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT);

            Notification.Builder b = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    ? new Notification.Builder(this, CHANNEL_ID)
                    : new Notification.Builder(this);
            String ip = CubeLanServer.getBestLocalIpv4();
            String text = "全量日志本地采集中" + (ip.isEmpty() ? "" : " · Wi-Fi " + ip + ":" + CubeLanServer.PORT);
            Notification notif = b
                    .setContentTitle("启源魔方守护运行中")
                    .setContentText(text)
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentIntent(pi)
                    .setOngoing(true)
                    .build();
            startForeground(NOTIF_ID, notif);
        } catch (Throwable ignored) {
        }
    }
}
