package com.qiyuanq05.cube.ai;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.qiyuanq05.cube.CubeUiKit;
import com.qiyuanq05.cube.ToolboxPrefs;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Production Q05 live AutoNavi navigation & multi-source Media bridge to the
 * instrument cluster via verified OEM USB0 0xD01 AI Smart Card protocol.
 */
public final class ClusterLiveProjectionManager {

    public static final String ACTION_AMAP_BROADCAST = "AUTONAVI_STANDARD_BROADCAST_SEND";
    public static final int AMAP_KEY_GUIDE_INFO = 10001;
    public static final int AMAP_KEY_STATE_CHANGE = 10019;

    public static final long NAVI_RENEW_INTERVAL_MS = 8_000L;
    public static final long MEDIA_RENEW_INTERVAL_MS = 8_000L;
    public static final long LYRIC_RENEW_INTERVAL_MS = 8_000L;
    public static final long MAINTENANCE_TICK_MS = 2_000L;
    public static final long LYRIC_MIN_INTERVAL_MS = 450L;
    public static final long NAVI_STALE_TIMEOUT_MS = 45_000L;
    public static final long PHONE_CONFLICT_BACKOFF_MS = 8_000L;
    public static final int NAVI_URGENT_TURN_METERS = 150;
    public static final int NAVI_DING_TURN_METERS = 120;
    public static final int NAVI_DING_CAMERA_METERS = 250;
    private static final long DING_COOLDOWN_MS = 12_000L;

    public static final class NavSnapshot {
        public final boolean active;
        public final int icon;
        public final int roundAboutNum;
        public final int segRemainDis;
        public final int segRemainTime;
        public final int routeRemainDis;
        public final int routeRemainTime;
        public final String curRoad;
        public final String nextRoad;
        public final int cameraDist;
        public final int cameraSpeed;
        public final long updatedAtMs;

        public NavSnapshot(boolean active, int icon, int roundAboutNum, int segRemainDis, int segRemainTime,
                           int routeRemainDis, int routeRemainTime, String curRoad, String nextRoad,
                           int cameraDist, int cameraSpeed, long updatedAtMs) {
            this.active = active;
            this.icon = icon;
            this.roundAboutNum = roundAboutNum;
            this.segRemainDis = segRemainDis;
            this.segRemainTime = segRemainTime;
            this.routeRemainDis = routeRemainDis;
            this.routeRemainTime = routeRemainTime;
            this.curRoad = curRoad == null ? "" : curRoad.trim();
            this.nextRoad = nextRoad == null ? "" : nextRoad.trim();
            this.cameraDist = cameraDist;
            this.cameraSpeed = cameraSpeed;
            this.updatedAtMs = updatedAtMs;
        }
    }

    public static final class MediaSnapshot {
        public final String title;
        public final String artist;
        public final String album;
        public final String sourceApp;
        public final boolean playing;
        public final long updatedAtMs;

        public MediaSnapshot(String title, String artist, String album, String sourceApp,
                             boolean playing, long updatedAtMs) {
            this.title = title == null ? "" : title.trim();
            this.artist = artist == null ? "" : artist.trim();
            this.album = album == null ? "" : album.trim();
            this.sourceApp = sourceApp == null ? "" : sourceApp.trim();
            this.playing = playing;
            this.updatedAtMs = updatedAtMs;
        }
    }

    public static final class CardRender {
        public final String line1;
        public final String line2;
        public final String opt1;
        public final String opt2;
        public final int displaySec;
        public final int iconId;

        public CardRender(String line1, String line2, String opt1, String opt2, int displaySec, int iconId) {
            this.line1 = line1 == null ? "" : line1;
            this.line2 = line2 == null ? "" : line2;
            this.opt1 = opt1;
            this.opt2 = opt2;
            this.displaySec = displaySec;
            this.iconId = iconId;
        }
    }

    public static String mapAmapTurnIcon(int icon, int roundAboutNum) {
        switch (icon) {
            case 2: return "左转";
            case 3: return "右转";
            case 4: return "左前方";
            case 5: return "右前方";
            case 6: return "左后方";
            case 7: return "右后方";
            case 8: return "掉头";
            case 9: return "直行";
            case 10: return "途经点";
            case 11: return roundAboutNum > 0 ? ("环岛" + roundAboutNum + "出口") : "进环岛";
            case 12: return "出环岛";
            case 13: return "服务区";
            case 14: return "收费站";
            case 15: return "目的地";
            case 16: return "进隧道";
            case 17: return "靠左";
            case 18: return "靠右";
            case 19: return "右转掉头";
            case 20: return "顺行";
            default: return "直行";
        }
    }

    public static String formatDistanceCompact(int meters) {
        if (meters < 0) return "";
        if (meters < 10) return "马上";
        if (meters < 1000) return meters + "米";
        if (meters < 10000) return String.format(Locale.US, "%.1f公里", meters / 1000.0);
        return (meters / 1000) + "公里";
    }

    public static String formatDistanceShortPill(int meters) {
        if (meters < 0) return "";
        if (meters < 10) return "马上";
        if (meters < 1000) return meters + "m";
        if (meters < 10000) return String.format(Locale.US, "%.1fkm", meters / 1000.0);
        return (meters / 1000) + "km";
    }

    public static String formatRemainTimeCompact(int seconds) {
        if (seconds <= 0) return "";
        if (seconds < 60) return "1分钟";
        if (seconds < 3600) return ((seconds + 30) / 60) + "分钟";
        int h = seconds / 3600;
        int m = ((seconds % 3600) + 30) / 60;
        if (m >= 60) { h++; m = 0; }
        return m > 0 ? (h + "时" + m + "分") : (h + "小时");
    }

    public static String trimUtf8Chars(String raw, int maxBytes) {
        if (raw == null || maxBytes <= 0) return "";
        String clean = raw.replace('\r', ' ').replace('\n', ' ').trim();
        byte[] all = clean.getBytes(StandardCharsets.UTF_8);
        if (all.length <= maxBytes) return clean;
        StringBuilder sb = new StringBuilder();
        int used = 0;
        for (int i = 0; i < clean.length(); i++) {
            int cp = clean.codePointAt(i);
            int charCount = Character.charCount(cp);
            String piece = clean.substring(i, i + charCount);
            int pb = piece.getBytes(StandardCharsets.UTF_8).length;
            if (used + pb > maxBytes) break;
            sb.append(piece);
            used += pb;
            if (charCount == 2) i++;
        }
        return sb.toString().trim();
    }

    public static boolean isAmapNaviEndState(int extraState) {
        return extraState == 2 || extraState == 9 || extraState == 12 || extraState == 39;
    }

    public static boolean isAmapNaviStartState(int extraState) {
        return extraState == 8 || extraState == 10;
    }

    public static CardRender buildNaviCardContent(NavSnapshot nav, boolean useDualPill, int iconId) {
        if (nav == null) {
            return new CardRender("高德导航待机", "", null, null, 8, iconId);
        }
        String turn = mapAmapTurnIcon(nav.icon, nav.roundAboutNum);
        String segLong = formatDistanceCompact(nav.segRemainDis);
        String segShort = formatDistanceShortPill(nav.segRemainDis);
        String road = !nav.nextRoad.isEmpty() ? nav.nextRoad : (!nav.curRoad.isEmpty() ? nav.curRoad : "前方道路");
        String remDis = formatDistanceCompact(nav.routeRemainDis);
        String remTime = formatRemainTimeCompact(nav.routeRemainTime);
        boolean camAlert = nav.cameraDist > 0 && nav.cameraDist <= NAVI_DING_CAMERA_METERS && nav.cameraSpeed > 0;

        String rawLine1 = (segLong.isEmpty() ? turn : ("前方" + segLong + turn))
                + (road.isEmpty() ? "" : " " + road);
        StringBuilder l2 = new StringBuilder();
        if (camAlert) {
            l2.append("测速").append(nav.cameraSpeed).append(" ").append(nav.cameraDist).append("m");
        }
        if (!remDis.isEmpty()) {
            if (l2.length() > 0) l2.append(" · ");
            l2.append("剩").append(remDis);
        }
        if (!remTime.isEmpty()) {
            if (l2.length() > 0) l2.append(" ");
            l2.append("约").append(remTime);
        }
        String line1 = trimUtf8Chars(rawLine1, 64);
        String line2 = trimUtf8Chars(l2.length() > 0 ? l2.toString() : road, 64);

        String opt1 = null;
        String opt2 = null;
        if (useDualPill) {
            String rawOpt1 = segShort.isEmpty() ? turn : (turn + " " + segShort);
            String rawOpt2 = camAlert ? ("测速" + nav.cameraSpeed + " " + nav.cameraDist + "m") : road;
            opt1 = trimUtf8Chars(rawOpt1, 20);
            opt2 = trimUtf8Chars(rawOpt2, 20);
        }
        return new CardRender(line1, line2, opt1, opt2, 15, iconId);
    }

    public static CardRender buildMediaCardContent(
            MediaSnapshot media, boolean useDualPill, int iconId) {
        String title = (media != null && !media.title.isEmpty()) ? media.title : "未知曲目";
        String artist = (media != null && !media.artist.isEmpty()) ? media.artist
                : ((media != null && !media.sourceApp.isEmpty()) ? media.sourceApp : "");
        boolean playing = media != null && media.playing;
        String status = playing ? "播放中" : "已暂停";

        String line1 = trimUtf8Chars(title, 64);
        String line2 = trimUtf8Chars(artist.isEmpty() ? status : (artist + " · " + status), 64);

        String opt1 = null;
        String opt2 = null;
        if (useDualPill) {
            opt1 = trimUtf8Chars(title, 20);
            opt2 = trimUtf8Chars(artist.isEmpty() ? status : artist, 20);
        }
        return new CardRender(line1, line2, opt1, opt2, 8, iconId);
    }

    /** Renders music card with live rolling lyric line on top (textContent1) and crisp Song/Artist pills below. */
    public static CardRender buildMediaCardWithLyric(
            MediaSnapshot media, String lyricLine, boolean useDualPill, int iconId) {
        CardRender base = buildMediaCardContent(media, useDualPill, iconId);
        String lrc = (lyricLine == null) ? "" : lyricLine.replace('\r', ' ').replace('\n', ' ').trim();
        if (lrc.isEmpty()) return base;
        String top = useDualPill
                ? trimUtf8Chars(lrc, 64)
                : trimUtf8Chars(((media != null && !media.title.isEmpty()) ? (media.title + " · ") : "") + lrc, 64);
        return new CardRender(top, base.line2, base.opt1, base.opt2, 15, iconId);
    }

    /** Pure parser for WT_CarLink (ICCOA) ControlManager live navigation logcat lines. */
    public static NavSnapshot parseCarLinkNavLogLine(String rawLine, long nowMs) {
        if (rawLine == null || rawLine.isEmpty()) return null;
        if (rawLine.contains("ucar navigation is idle")) {
            return new NavSnapshot(false, 9, 0, -1, 0, -1, 0, "", "", 0, 0, nowMs);
        }
        int idx = rawLine.indexOf("navigation info, isNavigating:");
        if (idx < 0) return null;
        String sub = rawLine.substring(idx);
        boolean active = sub.contains("isNavigating: true");
        if (!active) {
            return new NavSnapshot(false, 9, 0, -1, 0, -1, 0, "", "", 0, 0, nowMs);
        }
        String distStr = extractBetween(sub, ", distance:", ", distanceUnit:");
        String unitStr = extractBetween(sub, ", distanceUnit:", ", operation");
        String opStr = "";
        int opIdx = sub.indexOf(", operation");
        if (opIdx >= 0) {
            opStr = sub.substring(opIdx + ", operation".length()).trim();
            if (opStr.startsWith(":")) opStr = opStr.substring(1).trim();
        }
        int meters = parseDistanceMeters(distStr, unitStr);
        int icon = mapCarLinkOperationToIcon(opStr);
        String road = opStr.isEmpty() ? "手机互联导航" : opStr;
        return new NavSnapshot(true, icon, 0, meters, 0, -1, 0, "ICCOA互联", road, 0, 0, nowMs);
    }

    private static String extractBetween(String s, String start, String end) {
        int a = s.indexOf(start);
        if (a < 0) return "";
        a += start.length();
        int b = s.indexOf(end, a);
        return (b > a ? s.substring(a, b) : s.substring(a)).trim();
    }

    private static int parseDistanceMeters(String numStr, String unitStr) {
        if (numStr == null || numStr.isEmpty()) return -1;
        try {
            double v = Double.parseDouble(numStr.replaceAll("[^0-9.]", ""));
            String u = (unitStr == null) ? "" : unitStr.toLowerCase(Locale.US);
            if (u.contains("km") || u.contains("公里") || u.contains("千米")) return (int) Math.round(v * 1000.0);
            return (int) Math.round(v);
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static int mapCarLinkOperationToIcon(String op) {
        if (op == null || op.isEmpty()) return 9;
        if (op.contains("掉头")) return 8;
        if (op.contains("左后")) return 6;
        if (op.contains("右后")) return 7;
        if (op.contains("左前") || op.contains("靠左")) return 4;
        if (op.contains("右前") || op.contains("靠右")) return 5;
        if (op.contains("左转") || op.contains("左")) return 2;
        if (op.contains("右转") || op.contains("右")) return 3;
        if (op.contains("环岛")) return 11;
        if (op.contains("目的地") || op.contains("到达")) return 15;
        return 9;
    }

    public static int distanceBucket(int meters) {
        if (meters <= 0) return 0;
        if (meters <= 100) return meters / 20;
        if (meters <= 300) return 100 + meters / 50;
        if (meters <= 1000) return 200 + meters / 100;
        if (meters <= 5000) return 300 + meters / 500;
        return 400 + meters / 1000;
    }

    public static boolean shouldPushNaviUpdate(NavSnapshot prev, NavSnapshot next, long lastPushMs, long nowMs) {
        if (next == null || !next.active) return false;
        if (prev == null || !prev.active) return true;
        if (lastPushMs <= 0L || (nowMs - lastPushMs) >= NAVI_RENEW_INTERVAL_MS) return true;
        if (prev.icon != next.icon) return true;
        if (!prev.nextRoad.equals(next.nextRoad)) return true;
        boolean prevCam = prev.cameraDist > 0 && prev.cameraDist <= NAVI_DING_CAMERA_METERS;
        boolean nextCam = next.cameraDist > 0 && next.cameraDist <= NAVI_DING_CAMERA_METERS;
        if (!prevCam && nextCam) return true;
        return distanceBucket(prev.segRemainDis) != distanceBucket(next.segRemainDis)
                && (nowMs - lastPushMs) >= 1200L;
    }

    public static boolean shouldTriggerTurnDing(NavSnapshot prev, NavSnapshot next, long lastDingMs, long nowMs) {
        if (next == null || !next.active) return false;
        if (lastDingMs > 0L && (nowMs - lastDingMs) < DING_COOLDOWN_MS) return false;
        boolean enteredTurn = next.segRemainDis > 10 && next.segRemainDis <= NAVI_DING_TURN_METERS
                && (prev == null || prev.segRemainDis > NAVI_DING_TURN_METERS || prev.icon != next.icon);
        boolean enteredCam = next.cameraDist > 10 && next.cameraDist <= NAVI_DING_CAMERA_METERS && next.cameraSpeed > 0
                && (prev == null || prev.cameraDist <= 0 || prev.cameraDist > NAVI_DING_CAMERA_METERS);
        return enteredTurn || enteredCam;
    }

    public interface BridgeStatusListener {
        void onBridgeStatusChanged();
    }

    private static volatile ClusterLiveProjectionManager sInstance;
    public static ClusterLiveProjectionManager getInstance() {
        ClusterLiveProjectionManager cur = sInstance;
        if (cur == null) {
            synchronized (ClusterLiveProjectionManager.class) {
                cur = sInstance;
                if (cur == null) {
                    cur = new ClusterLiveProjectionManager();
                    sInstance = cur;
                }
            }
        }
        return cur;
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService pushExec = Executors.newSingleThreadExecutor();
    private final CopyOnWriteArrayList<BridgeStatusListener> statusListeners =
            new CopyOnWriteArrayList<BridgeStatusListener>();
    private final AtomicBoolean started = new AtomicBoolean(false);

    private volatile Context appCtx;
    private volatile NavSnapshot currentNav;
    private volatile MediaSnapshot currentMedia;
    private volatile long lastNaviPushMs = 0L;
    private volatile long lastDingMs = 0L;
    private volatile long conflictBackoffUntilMs = 0L;
    private volatile long mediaHoldUntilMs = 0L;
    private volatile boolean wasClusterConnected = false;
    private volatile boolean clusterCardShowing = false;
    private volatile long lastShowSentMs = 0L;
    private volatile String lastMediaKey = "";
    private volatile String lastLyricLine = "";
    private volatile long lastLyricPushMs = 0L;
    private volatile long lastLyricCardPushMs = 0L;
    private volatile long lastMediaPushMs = 0L;
    private volatile String pendingLyricLine = "";
    private volatile String pendingLyricSource = "";
    private volatile String lastPushSummary = "待机中（等待高德/ICCOA导航或音乐播报）";
    private volatile int naviPushCount = 0;
    private volatile int mediaPushCount = 0;
    private volatile int lyricPushCount = 0;

    private final List<MediaController> trackedControllers = new ArrayList<MediaController>();
    private MediaSessionManager mediaSessionManager;
    private MediaSessionManager.OnActiveSessionsChangedListener sessionsListener;
    private BroadcastReceiver amapAndMediaReceiver;

    private final Runnable renewCardsRunnable = new Runnable() {
        @Override
        public void run() {
            if (!started.get()) return;
            checkAndRenewActiveCards();
            mainHandler.postDelayed(this, MAINTENANCE_TICK_MS);
        }
    };

    private final Runnable pendingLyricRunnable = new Runnable() {
        @Override
        public void run() {
            String line = pendingLyricLine;
            String src = pendingLyricSource;
            pendingLyricLine = "";
            pendingLyricSource = "";
            if (line != null && !line.isEmpty()) commitLyricLine(src, line);
        }
    };

    private final Runnable restoreNavAfterMediaRunnable = new Runnable() {
        @Override
        public void run() {
            mediaHoldUntilMs = 0L;
            NavSnapshot nav = currentNav;
            if (nav != null && nav.active && (System.currentTimeMillis() - nav.updatedAtMs) < NAVI_STALE_TIMEOUT_MS) {
                pushNavCardAsync(nav, "NAVI_RESTORE");
            }
        }
    };

    private final UsbClusterServer.StatusListener usbStatusListener = new UsbClusterServer.StatusListener() {
        @Override
        public void onStatusChanged() {
            boolean conn = UsbClusterServer.isClusterConnected();
            boolean newlyConnected = conn && !wasClusterConnected;
            wasClusterConnected = conn;
            if (!conn) {
                clusterCardShowing = false;
                lastShowSentMs = 0L;
            }
            if (newlyConnected) {
                mainHandler.postDelayed(new Runnable() {
                    @Override public void run() {
                        NavSnapshot nav = currentNav;
                        if (nav != null && nav.active
                                && (System.currentTimeMillis() - nav.updatedAtMs) < NAVI_STALE_TIMEOUT_MS) {
                            pushNavCardAsync(nav, "NAVI_RECONNECT");
                        }
                    }
                }, 1500L);
            }
            notifyStatusListeners();
        }
    };

    private final UsbClusterServer.SmartCardEventListener smartEventListener =
            new UsbClusterServer.SmartCardEventListener() {
                @Override
                public void onSmartDisplayStatus(int status) {
                    if (status == UsbClusterServer.SMART_STATUS_SHOWING) {
                        clusterCardShowing = true;
                    } else if (status == UsbClusterServer.SMART_STATUS_PHONE_CONFLICT) {
                        clusterCardShowing = false;
                        conflictBackoffUntilMs = System.currentTimeMillis() + PHONE_CONFLICT_BACKOFF_MS;
                        lastPushSummary = "来电优先，已自动退避 8 秒";
                        ClusterProjectionTester.recordExternalProbe(appCtx, "CLUSTER_LIVE",
                                "PHONE_CONFLICT(6) -> backoff " + PHONE_CONFLICT_BACKOFF_MS + "ms");
                        notifyStatusListeners();
                    } else if (status == UsbClusterServer.SMART_STATUS_CLOSED) {
                        clusterCardShowing = false;
                        if (conflictBackoffUntilMs > System.currentTimeMillis()) {
                            conflictBackoffUntilMs = 0L;
                        }
                    }
                }

                @Override
                public void onSmartOptionSelected(int optionIndex) {
                    // Display-only cluster cards; physical steering wheel media buttons control playback directly.
                }
            };

    private ClusterLiveProjectionManager() {}

    public void addStatusListener(BridgeStatusListener l) {
        if (l != null && !statusListeners.contains(l)) statusListeners.add(l);
    }

    public void removeStatusListener(BridgeStatusListener l) {
        statusListeners.remove(l);
    }

    private void notifyStatusListeners() {
        mainHandler.post(new Runnable() {
            @Override public void run() {
                for (BridgeStatusListener l : statusListeners) {
                    try { l.onBridgeStatusChanged(); } catch (Throwable ignored) {}
                }
            }
        });
    }

    public void start(Context context) {
        if (context == null) return;
        this.appCtx = context.getApplicationContext();
        if (!started.compareAndSet(false, true)) {
            bindMediaSessionsSafely();
            return;
        }
        wasClusterConnected = UsbClusterServer.isClusterConnected();
        UsbClusterServer.addStatusListener(usbStatusListener);
        UsbClusterServer.addSmartCardEventListener(smartEventListener);
        registerReceivers();
        ClusterMediaNotificationListener.ensureEnabledWithSecureSettings(appCtx);
        bindMediaSessionsSafely();
        mainHandler.removeCallbacks(renewCardsRunnable);
        mainHandler.postDelayed(renewCardsRunnable, 1500L);
        ClusterProjectionTester.recordExternalProbe(appCtx, "CLUSTER_LIVE",
                "STARTED(notifListenerEnabled=" + ClusterMediaNotificationListener.isEnabledInSettings(appCtx)
                        + ",connected=" + ClusterMediaNotificationListener.isConnected() + ")");
        notifyStatusListeners();
    }

    public void stop() {
        if (!started.compareAndSet(true, false)) return;
        mainHandler.removeCallbacks(renewCardsRunnable);
        mainHandler.removeCallbacks(pendingLyricRunnable);
        mainHandler.removeCallbacks(restoreNavAfterMediaRunnable);
        pendingLyricLine = "";
        pendingLyricSource = "";
        UsbClusterServer.removeStatusListener(usbStatusListener);
        UsbClusterServer.removeSmartCardEventListener(smartEventListener);
        unregisterReceivers();
        unbindMediaSessions();
        notifyStatusListeners();
    }

    public void onNotificationListenerStateChanged(Context ctx, boolean connected) {
        if (ctx != null && appCtx == null) appCtx = ctx.getApplicationContext();
        if (started.get() && connected) {
            mainHandler.post(new Runnable() {
                @Override public void run() { bindMediaSessionsSafely(); }
            });
        }
        notifyStatusListeners();
    }

    private void registerReceivers() {
        if (appCtx == null || amapAndMediaReceiver != null) return;
        amapAndMediaReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || intent.getAction() == null) return;
                String act = intent.getAction();
                if (ACTION_AMAP_BROADCAST.equals(act)) {
                    handleAmapIntent(intent);
                } else {
                    handleLegacyMediaBroadcast(intent);
                }
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(ACTION_AMAP_BROADCAST);
        f.addAction("com.android.music.metachanged");
        f.addAction("com.android.music.playstatechanged");
        f.addAction("com.tencent.qqmusic.action.META_CHANGED");
        f.addAction("cn.kuwo.player.metachanged");
        f.addAction("com.netease.cloudmusic.metachanged");
        f.addAction("com.kugou.android.music.metachanged");
        f.addAction("com.wt.multimedia.action.MEDIA_INFO");
        f.addAction("com.incall.apps.mediacenter.MEDIA_INFO");
        f.addAction("com.android.music.lyricchanged");
        f.addAction("com.tencent.qqmusic.action.LYRIC_CHANGED");
        f.addAction("cn.kuwo.player.lyricchanged");
        f.addAction("com.netease.cloudmusic.lyricchanged");
        f.addAction("com.kugou.android.music.lyricchanged");
        f.addAction("com.wt.multimedia.action.LYRIC_INFO");
        f.addAction("com.incall.apps.mediacenter.LYRIC_INFO");
        try {
            appCtx.registerReceiver(amapAndMediaReceiver, f);
        } catch (Throwable ignored) {}
    }

    private void unregisterReceivers() {
        if (appCtx != null && amapAndMediaReceiver != null) {
            try { appCtx.unregisterReceiver(amapAndMediaReceiver); } catch (Throwable ignored) {}
        }
        amapAndMediaReceiver = null;
    }

    private final MediaController.Callback mediaControllerCallback = new MediaController.Callback() {
        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            extractActiveMediaFromControllers();
        }

        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            extractActiveMediaFromControllers();
        }
    };

    private synchronized void bindMediaSessionsSafely() {
        if (appCtx == null) return;
        try {
            if (mediaSessionManager == null) {
                mediaSessionManager = (MediaSessionManager) appCtx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            }
            if (mediaSessionManager == null) return;
            ComponentName cn = ClusterMediaNotificationListener.componentName(appCtx);
            if (sessionsListener == null) {
                sessionsListener = new MediaSessionManager.OnActiveSessionsChangedListener() {
                    @Override
                    public void onActiveSessionsChanged(List<MediaController> controllers) {
                        attachControllers(controllers);
                    }
                };
                mediaSessionManager.addOnActiveSessionsChangedListener(sessionsListener, cn, mainHandler);
            }
            List<MediaController> active = mediaSessionManager.getActiveSessions(cn);
            attachControllers(active);
        } catch (SecurityException se) {
            // Permission not yet active; fallback broadcast receiver remains active
        } catch (Throwable ignored) {}
    }

    private synchronized void unbindMediaSessions() {
        try {
            if (mediaSessionManager != null && sessionsListener != null) {
                mediaSessionManager.removeOnActiveSessionsChangedListener(sessionsListener);
            }
        } catch (Throwable ignored) {}
        sessionsListener = null;
        for (MediaController c : trackedControllers) {
            try { c.unregisterCallback(mediaControllerCallback); } catch (Throwable ignored) {}
        }
        trackedControllers.clear();
    }

    private synchronized void attachControllers(List<MediaController> controllers) {
        for (MediaController c : trackedControllers) {
            try { c.unregisterCallback(mediaControllerCallback); } catch (Throwable ignored) {}
        }
        trackedControllers.clear();
        if (controllers != null) {
            for (MediaController c : controllers) {
                if (c == null) continue;
                try {
                    c.registerCallback(mediaControllerCallback, mainHandler);
                    trackedControllers.add(c);
                } catch (Throwable ignored) {}
            }
        }
        extractActiveMediaFromControllers();
    }

    private void handleAmapIntent(Intent intent) {
        int keyType = intent.getIntExtra("KEY_TYPE", -1);
        long now = System.currentTimeMillis();
        if (keyType == AMAP_KEY_STATE_CHANGE) {
            int st = intent.getIntExtra("EXTRA_STATE", -1);
            if (isAmapNaviEndState(st)) {
                NavSnapshot prev = currentNav;
                currentNav = null;
                if (prev != null && prev.active) {
                    lastPushSummary = "高德导航已结束";
                    ClusterProjectionTester.recordExternalProbe(appCtx, "CLUSTER_LIVE", "AMAP_END(state=" + st + ")");
                    if (appCtx != null) dismissNavAndResumeMedia(appCtx, "NAVI_END");
                    notifyStatusListeners();
                }
            }
            return;
        }
        if (keyType != AMAP_KEY_GUIDE_INFO) return;

        int icon = intent.getIntExtra("ICON", 0);
        if (icon <= 0) icon = intent.getIntExtra("NEW_ICON", 9);
        int roundAbout = intent.getIntExtra("ROUND_ABOUT_NUM", 0);
        int segDis = intent.getIntExtra("SEG_REMAIN_DIS", -1);
        int segTime = intent.getIntExtra("SEG_REMAIN_TIME", 0);
        int routeDis = intent.getIntExtra("ROUTE_REMAIN_DIS", -1);
        int routeTime = intent.getIntExtra("ROUTE_REMAIN_TIME", 0);
        String curRoad = intent.getStringExtra("CUR_ROAD_NAME");
        String nextRoad = intent.getStringExtra("NEXT_ROAD_NAME");
        int camDist = intent.getIntExtra("CAMERA_DIST", -1);
        int camSpeed = intent.getIntExtra("CAMERA_SPEED", 0);

        NavSnapshot prev = currentNav;
        NavSnapshot next = new NavSnapshot(true, icon, roundAbout, segDis, segTime,
                routeDis, routeTime, curRoad, nextRoad, camDist, camSpeed, now);
        currentNav = next;

        Context ctx = appCtx;
        if (ctx == null) return;
        ToolboxPrefs p = new ToolboxPrefs(ctx);
        if (!p.isClusterNaviLiveEnabled()) return;

        int dingCh = p.getClusterTurnDingChannel();
        if (dingCh >= 1 && dingCh <= 3 && shouldTriggerTurnDing(prev, next, lastDingMs, now)) {
            lastDingMs = now;
            ClusterProjectionTester.triggerCanDingAsync(ctx, dingCh);
            ClusterProjectionTester.recordExternalProbe(ctx, "CLUSTER_LIVE",
                    "TURN_DING(ch=" + dingCh + ",seg=" + segDis + "m,cam=" + camDist + "m)");
        }

        if (now < conflictBackoffUntilMs) return;
        if (now < mediaHoldUntilMs && (segDis <= 0 || segDis > NAVI_URGENT_TURN_METERS)) return;

        if (shouldPushNaviUpdate(prev, next, lastNaviPushMs, now)) {
            pushNavCardAsync(next, "NAVI_LIVE");
        }
    }

    private synchronized void extractActiveMediaFromControllers() {
        MediaController best = null;
        for (MediaController c : trackedControllers) {
            if (c == null) continue;
            PlaybackState st = c.getPlaybackState();
            boolean playing = st != null && st.getState() == PlaybackState.STATE_PLAYING;
            if (playing) {
                best = c;
                break;
            }
            if (best == null && c.getMetadata() != null) best = c;
        }
        if (best == null) return;
        MediaMetadata md = best.getMetadata();
        if (md == null) return;
        String title = md.getString(MediaMetadata.METADATA_KEY_TITLE);
        String artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST);
        if (artist == null || artist.trim().isEmpty()) {
            artist = md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
        }
        String album = md.getString(MediaMetadata.METADATA_KEY_ALBUM);
        PlaybackState st = best.getPlaybackState();
        boolean playing = st != null && st.getState() == PlaybackState.STATE_PLAYING;
        String pkg = best.getPackageName();
        onMediaSnapshotUpdated(new MediaSnapshot(title, artist, album, shortAppLabel(pkg), playing, System.currentTimeMillis()));
    }

    private void handleLegacyMediaBroadcast(Intent intent) {
        String lyric = firstNonEmpty(intent, "lyric", "lrc", "curLyric", "LYRIC", "lyrics", "text");
        String act = intent.getAction();
        if (act != null && act.toLowerCase(Locale.US).contains("lyric") && !lyric.isEmpty()) {
            onLiveLyricLine("broadcast", lyric);
            return;
        }
        String title = firstNonEmpty(intent, "track", "title", "songName", "SONG_NAME", "name");
        String artist = firstNonEmpty(intent, "artist", "singer", "SINGER_NAME", "author");
        String album = firstNonEmpty(intent, "album", "ALBUM_NAME");
        if (!title.isEmpty()) {
            boolean playing = intent.getBooleanExtra("playing", true);
            if (intent.hasExtra("playState")) {
                playing = intent.getIntExtra("playState", 1) == 1;
            }
            onMediaSnapshotUpdated(new MediaSnapshot(title, artist, album, "车机媒体", playing, System.currentTimeMillis()));
        }
        if (!lyric.isEmpty()) {
            onLiveLyricLine("broadcast", lyric);
        }
    }

    /** Called by NotificationListenerService (status-bar lyrics) or lyric broadcasts. */
    public synchronized void onLiveLyricLine(String sourcePkg, String rawLyric) {
        if (rawLyric == null) return;
        String clean = rawLyric.replace('\r', ' ').replace('\n', ' ').trim();
        if (clean.isEmpty() || clean.equals(lastLyricLine)) return;
        Context ctx = appCtx;
        if (ctx == null || !UsbClusterServer.isClusterConnected()) return;
        ToolboxPrefs p = new ToolboxPrefs(ctx);
        if (!p.isClusterMediaLiveEnabled() || !p.isClusterLyricsEnabled()) return;

        long now = System.currentTimeMillis();
        if (now < conflictBackoffUntilMs) return;
        NavSnapshot nav = currentNav;
        if (nav != null && nav.active && (now - nav.updatedAtMs) < NAVI_STALE_TIMEOUT_MS) {
            return; // Active navigation always takes priority over rolling lyrics
        }
        long elapsed = now - lastLyricPushMs;
        if (elapsed < LYRIC_MIN_INTERVAL_MS) {
            // 峰值密集歌词不丢弃：合并为最新一句，间隔到期后立即补推
            pendingLyricLine = clean;
            pendingLyricSource = sourcePkg == null ? "" : sourcePkg;
            mainHandler.removeCallbacks(pendingLyricRunnable);
            mainHandler.postDelayed(pendingLyricRunnable, Math.max(30L, LYRIC_MIN_INTERVAL_MS - elapsed));
            return;
        }
        commitLyricLineLocked(sourcePkg, clean, now);
    }

    private void commitLyricLine(String sourcePkg, String line) {
        if (line == null || line.isEmpty()) return;
        Context ctx = appCtx;
        if (ctx == null || !UsbClusterServer.isClusterConnected()) return;
        ToolboxPrefs p = new ToolboxPrefs(ctx);
        if (!p.isClusterMediaLiveEnabled() || !p.isClusterLyricsEnabled()) return;
        long now = System.currentTimeMillis();
        if (now < conflictBackoffUntilMs) return;
        NavSnapshot nav = currentNav;
        if (nav != null && nav.active && (now - nav.updatedAtMs) < NAVI_STALE_TIMEOUT_MS) return;
        if (line.equals(lastLyricLine)) return;
        commitLyricLineLocked(sourcePkg, line, now);
    }

    private void commitLyricLineLocked(String sourcePkg, String clean, long now) {
        lastLyricLine = clean;
        lastLyricPushMs = now;
        MediaSnapshot snap = currentMedia;
        if (snap == null || snap.title.isEmpty()) {
            snap = new MediaSnapshot("音乐播放中", shortAppLabel(sourcePkg), "", shortAppLabel(sourcePkg), true, now);
        }
        pushMediaLyricCardAsync(snap, clean, "MEDIA_LYRIC");
    }

    /** Called by CarFullLogCollector on WT_CarLink ControlManager live navigation logcat lines. */
    public void onCarLinkLogLine(String rawLine) {
        Context ctx = appCtx;
        if (ctx == null) return;
        ToolboxPrefs p = new ToolboxPrefs(ctx);
        if (!p.isClusterCarLinkNavEnabled()) return;
        long now = System.currentTimeMillis();
        NavSnapshot parsed = parseCarLinkNavLogLine(rawLine, now);
        if (parsed == null) return;
        if (!parsed.active) {
            NavSnapshot prev = currentNav;
            currentNav = null;
            if (prev != null && prev.active && "ICCOA互联".equals(prev.curRoad)) {
                lastPushSummary = "ICCOA 互联导航已结束";
                dismissNavAndResumeMedia(ctx, "CARLINK_NAV_END");
                notifyStatusListeners();
            }
            return;
        }
        NavSnapshot prev = currentNav;
        currentNav = parsed;
        if (now < conflictBackoffUntilMs) return;
        if (shouldPushNaviUpdate(prev, parsed, lastNaviPushMs, now)) {
            pushNavCardAsync(parsed, "CARLINK_NAVI");
        }
    }

    private static String firstNonEmpty(Intent i, String... keys) {
        for (String k : keys) {
            try {
                String v = i.getStringExtra(k);
                if (v != null && !v.trim().isEmpty()) return v.trim();
            } catch (Throwable ignored) {}
        }
        return "";
    }

    private static String shortAppLabel(String pkg) {
        if (pkg == null || pkg.isEmpty()) return "媒体";
        if (pkg.contains("qqmusic")) return "QQ音乐";
        if (pkg.contains("kuwo")) return "酷我音乐";
        if (pkg.contains("netease") || pkg.contains("cloudmusic")) return "网易云";
        if (pkg.contains("kugou")) return "酷狗音乐";
        if (pkg.contains("luna") || pkg.contains("qishui")) return "汽水音乐";
        if (pkg.contains("bluetooth") || pkg.contains("avrcp")) return "蓝牙音乐";
        if (pkg.contains("phonemirror") || pkg.contains("carlink") || pkg.contains("hicar")) return "车机互联";
        return "媒体";
    }

    private void onMediaSnapshotUpdated(MediaSnapshot snap) {
        if (snap == null || snap.title.isEmpty()) return;
        currentMedia = snap;
        Context ctx = appCtx;
        if (ctx == null) return;
        ToolboxPrefs p = new ToolboxPrefs(ctx);
        if (!p.isClusterMediaLiveEnabled()) return;

        String key = snap.title + "|" + snap.artist + "|" + snap.playing;
        if (key.equals(lastMediaKey)) return;
        // Only auto-pop on playing track changes (avoid popping on paused state noise)
        boolean trackChanged = !lastMediaKey.startsWith(snap.title + "|" + snap.artist + "|");
        lastMediaKey = key;
        if (trackChanged) {
            // 新歌允许与上一首相同歌词文本重新推送，并立即刷新续推计时
            lastLyricLine = "";
            lastLyricCardPushMs = 0L;
            lastMediaPushMs = 0L;
        }
        if (!trackChanged || !snap.playing) {
            notifyStatusListeners();
            return;
        }
        long now = System.currentTimeMillis();
        if (now < conflictBackoffUntilMs) return;
        NavSnapshot nav = currentNav;
        if (nav != null && nav.active && (now - nav.updatedAtMs) < NAVI_STALE_TIMEOUT_MS
                && nav.segRemainDis > 0 && nav.segRemainDis <= NAVI_URGENT_TURN_METERS) {
            // Do not cover an imminent turn (<150m)
            return;
        }
        pushMediaCardAsync(snap, "MEDIA_LIVE");
    }

    /**
     * 持续续推：导航 / 媒体卡片 / 歌词卡片都按 8 秒节拍原地刷新（仪表卡片 maxDisplayTime=15s），
     * 保证不因超时被仪表收起，同时续推不再重复发 SHOW，避免弹窗动画闪烁。
     */
    private void checkAndRenewActiveCards() {
        Context ctx = appCtx;
        if (ctx == null || !UsbClusterServer.isClusterConnected()) return;
        long now = System.currentTimeMillis();
        if (now < conflictBackoffUntilMs) return;
        ToolboxPrefs p = new ToolboxPrefs(ctx);
        NavSnapshot nav = currentNav;
        boolean navFresh = nav != null && nav.active && (now - nav.updatedAtMs) < NAVI_STALE_TIMEOUT_MS;
        if (nav != null && nav.active && !navFresh) {
            currentNav = null;
            dismissNavAndResumeMedia(ctx, "NAVI_STALE");
            return;
        }
        if (navFresh) {
            if (!p.isClusterNaviLiveEnabled()) return;
            if (now < mediaHoldUntilMs) return;
            if ((now - lastNaviPushMs) >= NAVI_RENEW_INTERVAL_MS) {
                pushNavCardAsync(nav, "NAVI_RENEW");
            }
            return;
        }
        if (!p.isClusterMediaLiveEnabled()) return;
        MediaSnapshot media = currentMedia;
        if (media == null || media.title.isEmpty() || !media.playing) return;
        boolean lyricsOn = p.isClusterLyricsEnabled();
        String lyric = lastLyricLine;
        if (lyricsOn && lyric != null && !lyric.isEmpty()) {
            if ((now - lastLyricCardPushMs) >= LYRIC_RENEW_INTERVAL_MS) {
                pushMediaLyricCardAsync(media, lyric, "MEDIA_LYRIC_RENEW");
            }
        } else if ((now - lastMediaPushMs) >= MEDIA_RENEW_INTERVAL_MS) {
            pushMediaCardAsync(media, "MEDIA_RENEW");
        }
    }

    /** 导航结束/失效：收起导航卡；若音乐仍在播放则无缝恢复歌词/媒体卡，避免长时间空白间断。 */
    private void dismissNavAndResumeMedia(final Context ctx, final String label) {
        if (ctx == null) return;
        pushExec.execute(new Runnable() {
            @Override public void run() {
                UsbClusterServer.dismissSmartCardOem(ctx, label);
                clusterCardShowing = false;
                lastShowSentMs = 0L;
                lastNaviPushMs = 0L;
                MediaSnapshot media = currentMedia;
                if (media == null || media.title.isEmpty() || !media.playing) return;
                ToolboxPrefs p = new ToolboxPrefs(ctx);
                if (!p.isClusterMediaLiveEnabled()) return;
                String lyric = lastLyricLine;
                if (p.isClusterLyricsEnabled() && lyric != null && !lyric.isEmpty()) {
                    pushMediaLyricCardAsync(media, lyric, "MEDIA_RESUME_LYRIC");
                } else {
                    pushMediaCardAsync(media, "MEDIA_RESUME");
                }
            }
        });
    }

    public static boolean resolveUseDualPill(Context ctx) {
        if (ctx == null) return true;
        ToolboxPrefs p = new ToolboxPrefs(ctx);
        int style = p.getClusterCardStyle();
        if (style == ToolboxPrefs.CLUSTER_STYLE_CLEAN_OPT0) return false;
        if (style == ToolboxPrefs.CLUSTER_STYLE_AUTO_THEME) {
            return !CubeUiKit.isHeadunitDarkMode(ctx); // Daylight -> Dual Pill; Night -> Clean Opt=0
        }
        return true;
    }

    private boolean computeNeedSendShow(long nowMs, boolean forceShow) {
        if (forceShow || !clusterCardShowing || lastShowSentMs <= 0L) {
            lastShowSentMs = nowMs;
            return true;
        }
        return false; // 原地 0xD01 内容刷新：不重复发送 SHOW，避免卡片弹入动画闪烁
    }

    private void pushNavCardAsync(final NavSnapshot nav, final String tag) {
        final Context ctx = appCtx;
        if (ctx == null || !UsbClusterServer.isClusterConnected()) return;
        final ToolboxPrefs p = new ToolboxPrefs(ctx);
        final boolean dual = resolveUseDualPill(ctx);
        final CardRender card = buildNaviCardContent(nav, dual, p.getClusterNaviIconId());
        final long now = System.currentTimeMillis();
        final boolean sendShow = computeNeedSendShow(now, "NAVI_RECONNECT".equals(tag));
        lastNaviPushMs = now;
        pushExec.execute(new Runnable() {
            @Override public void run() {
                boolean ok = UsbClusterServer.pushSmartCardOem(ctx, card.line1, card.line2,
                        card.opt1, card.opt2, card.displaySec, card.iconId,
                        UsbClusterServer.OEM_DEFAULT_ANIM_ID, UsbClusterServer.OEM_DEFAULT_ANIM_TYPE, sendShow, tag);
                if (ok) {
                    naviPushCount++;
                    lastPushSummary = "导航已推仪表：" + (card.opt1 != null ? (card.opt1 + " · " + card.opt2) : card.line1);
                    notifyStatusListeners();
                }
            }
        });
    }

    private void pushMediaCardAsync(final MediaSnapshot media, final String tag) {
        pushMediaLyricCardAsync(media, null, tag);
    }

    private void pushMediaLyricCardAsync(final MediaSnapshot media, final String lyric, final String tag) {
        final Context ctx = appCtx;
        if (ctx == null || !UsbClusterServer.isClusterConnected()) return;
        final ToolboxPrefs p = new ToolboxPrefs(ctx);
        final boolean dual = resolveUseDualPill(ctx);
        final boolean isLyric = lyric != null && !lyric.isEmpty();
        final CardRender card = isLyric
                ? buildMediaCardWithLyric(media, lyric, dual, p.getClusterMediaIconId())
                : buildMediaCardContent(media, dual, p.getClusterMediaIconId());
        final long now = System.currentTimeMillis();
        final boolean forceShow = "MEDIA_LIVE".equals(tag) || (tag != null && tag.startsWith("MEDIA_RESUME"));
        final boolean sendShow = computeNeedSendShow(now, forceShow);
        if (isLyric) lastLyricCardPushMs = now;
        else lastMediaPushMs = now;
        if (!isLyric) {
            long holdMs = 7000L;
            mediaHoldUntilMs = now + holdMs;
            mainHandler.removeCallbacks(restoreNavAfterMediaRunnable);
            mainHandler.postDelayed(restoreNavAfterMediaRunnable, holdMs + 300L);
        }
        pushExec.execute(new Runnable() {
            @Override public void run() {
                boolean ok = UsbClusterServer.pushSmartCardOem(ctx, card.line1, card.line2,
                        card.opt1, card.opt2, card.displaySec, card.iconId,
                        UsbClusterServer.OEM_DEFAULT_ANIM_ID, UsbClusterServer.OEM_DEFAULT_ANIM_TYPE, sendShow, tag);
                if (ok) {
                    if (isLyric) lyricPushCount++;
                    else mediaPushCount++;
                    lastPushSummary = (isLyric ? "实时歌词：" : "媒体切歌：") + card.line1;
                    notifyStatusListeners();
                }
            }
        });
    }

    public String simulateNaviPreview(Context ctx) {
        if (ctx == null || !UsbClusterServer.isClusterConnected()) return "USB0 10001 暂无已连接仪表";
        if (appCtx == null) appCtx = ctx.getApplicationContext();
        NavSnapshot sim = new NavSnapshot(true, 3, 0, 180, 22, 4200, 360,
                "建国路", "人民大道", 0, 0, System.currentTimeMillis());
        ToolboxPrefs p = new ToolboxPrefs(ctx);
        boolean dual = resolveUseDualPill(ctx);
        CardRender c = buildNaviCardContent(sim, dual, p.getClusterNaviIconId());
        boolean ok = UsbClusterServer.pushSmartCardOem(ctx, c.line1, c.line2, c.opt1, c.opt2,
                c.displaySec, c.iconId, UsbClusterServer.OEM_DEFAULT_ANIM_ID,
                UsbClusterServer.OEM_DEFAULT_ANIM_TYPE, true, "SIM_NAVI_PREVIEW");
        if (ok) {
            lastPushSummary = "已推送模拟导航：" + (c.opt1 != null ? (c.opt1 + " / " + c.opt2) : c.line1);
            notifyStatusListeners();
        }
        return ok ? ("已推模拟高德导航（" + (dual ? "双胶囊:" + c.opt1 + " / " + c.opt2 : "纯净Opt=0:" + c.line1) + "）")
                : "推送失败（仪表未握手）";
    }

    public String simulateMediaPreview(Context ctx) {
        if (ctx == null || !UsbClusterServer.isClusterConnected()) return "USB0 10001 暂无已连接仪表";
        if (appCtx == null) appCtx = ctx.getApplicationContext();
        MediaSnapshot snap = currentMedia;
        if (snap == null || snap.title.isEmpty()) {
            snap = new MediaSnapshot("晴天", "周杰伦", "叶惠美", "QQ音乐", true, System.currentTimeMillis());
        }
        ToolboxPrefs p = new ToolboxPrefs(ctx);
        boolean dual = resolveUseDualPill(ctx);
        String demoLyric = p.isClusterLyricsEnabled() ? "刮风这天我试过握着你手" : null;
        CardRender c = buildMediaCardWithLyric(snap, demoLyric, dual, p.getClusterMediaIconId());
        lastShowSentMs = System.currentTimeMillis();
        boolean ok = UsbClusterServer.pushSmartCardOem(ctx, c.line1, c.line2, c.opt1, c.opt2,
                c.displaySec, c.iconId, UsbClusterServer.OEM_DEFAULT_ANIM_ID,
                UsbClusterServer.OEM_DEFAULT_ANIM_TYPE, true, "SIM_MEDIA_PREVIEW");
        if (ok) {
            lastPushSummary = "已推送歌词预览：" + c.line1;
            notifyStatusListeners();
        }
        return ok ? ("已推音乐歌词卡（" + c.line1 + " · " + (dual ? "双胶囊" : "纯净Opt=0") + "）")
                : "推送失败（仪表未握手）";
    }

    public String getLiveBridgeStatus(Context ctx) {
        boolean nls = ClusterMediaNotificationListener.isConnected();
        boolean nlsEn = ClusterMediaNotificationListener.isEnabledInSettings(ctx);
        String mediaSrc = nls ? "MediaSession+通知歌词已就绪"
                : (nlsEn ? "通知监听等待绑定(重启魔方即生效)" : "广播兼容模式");
        return (started.get() ? "联动运行中" : "联动未启动")
                + " · " + mediaSrc
                + " · 导航 " + naviPushCount + " / 切歌 " + mediaPushCount + " / 歌词 " + lyricPushCount
                + "\n" + lastPushSummary;
    }
}
