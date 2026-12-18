package com.qiyuanq05.cube.ai;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lightweight NotificationListenerService dedicated solely to obtaining Android 9
 * MediaSessionManager.getActiveSessions(ComponentName) access for all music players
 * (QQ Music, Kuwo, NetEase, Kugou, OEM Media, Bluetooth AVRCP, CarPlay/CarLink).
 * Self-enables cleanly using com.qiyuanq05.cube's already-granted WRITE_SECURE_SETTINGS permission.
 */
public class ClusterMediaNotificationListener extends NotificationListenerService {

    private static final String SETTING_KEY = "enabled_notification_listeners";
    private static final AtomicBoolean sConnected = new AtomicBoolean(false);

    public static ComponentName componentName(Context ctx) {
        String pkg = (ctx != null) ? ctx.getPackageName() : "com.qiyuanq05.cube";
        return new ComponentName(pkg, ClusterMediaNotificationListener.class.getName());
    }

    public static boolean isConnected() {
        return sConnected.get();
    }

    public static boolean isEnabledInSettings(Context ctx) {
        if (ctx == null) return false;
        try {
            String raw = Settings.Secure.getString(ctx.getContentResolver(), SETTING_KEY);
            if (raw == null || raw.isEmpty()) return false;
            ComponentName cn = componentName(ctx);
            String full = cn.flattenToString();
            String shortName = cn.flattenToShortString();
            return raw.contains(full) || raw.contains(shortName);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Safely appends this listener to Settings.Secure.enabled_notification_listeners
     * without disturbing any existing system/third-party listeners.
     */
    public static boolean ensureEnabledWithSecureSettings(Context ctx) {
        if (ctx == null) return false;
        if (isEnabledInSettings(ctx)) return true;
        try {
            String existing = Settings.Secure.getString(ctx.getContentResolver(), SETTING_KEY);
            String target = componentName(ctx).flattenToString();
            String merged;
            if (existing == null || existing.trim().isEmpty() || "null".equalsIgnoreCase(existing.trim())) {
                merged = target;
            } else {
                merged = existing.trim() + ":" + target;
            }
            boolean ok = Settings.Secure.putString(ctx.getContentResolver(), SETTING_KEY, merged);
            return ok && isEnabledInSettings(ctx);
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        sConnected.set(true);
        ClusterLiveProjectionManager.getInstance().onNotificationListenerStateChanged(getApplicationContext(), true);
    }

    @Override
    public void onListenerDisconnected() {
        sConnected.set(false);
        ClusterLiveProjectionManager.getInstance().onNotificationListenerStateChanged(getApplicationContext(), false);
        super.onListenerDisconnected();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;
        try {
            String pkg = sbn.getPackageName();
            Notification n = sbn.getNotification();
            if (pkg == null || n == null) return;
            boolean isMediaPkg = isMusicPackage(pkg) || Notification.CATEGORY_TRANSPORT.equals(n.category);
            if (!isMediaPkg) return;
            CharSequence ticker = n.tickerText;
            if (ticker != null) {
                String line = ticker.toString().trim();
                if (!line.isEmpty() && line.length() <= 120) {
                    ClusterLiveProjectionManager.getInstance().onLiveLyricLine(pkg, line);
                }
            }
        } catch (Throwable ignored) {}
    }

    private static boolean isMusicPackage(String pkg) {
        String p = pkg.toLowerCase(Locale.US);
        return p.contains("qqmusic") || p.contains("kuwo") || p.contains("netease")
                || p.contains("cloudmusic") || p.contains("kugou") || p.contains("qishui")
                || p.contains("luna") || p.contains("music") || p.contains("mediacenter")
                || p.contains("multimedia") || p.contains("phonelink") || p.contains("carlink")
                || p.contains("hicar") || p.contains("ximalaya") || p.contains("spotify");
    }
}
