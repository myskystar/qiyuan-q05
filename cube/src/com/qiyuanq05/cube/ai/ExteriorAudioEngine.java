package com.qiyuanq05.cube.ai;

import android.content.ContentResolver;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.database.ContentObserver;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.LoudnessEnhancer;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import com.qiyuanq05.cube.CarFullLogCollector;
import com.qiyuanq05.cube.ExteriorAudioPrefs;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Single-owner exterior speaker audio arbiter for Qiyuan Q05.
 *
 * Hardware path verified on Q05 firmware & outdoor acoustic recording:
 *   - Android Audio Bus: USAGE_ALARM (4) + CONTENT_TYPE_MUSIC (2) -> CarAudioService bus6 (dspChannel=1),
 *     directly routed to exterior speaker at full volume even at 0 km/h in P gear (+25.8 dB over cabin leak).
 *   - MCU VHAL 0x294034C2[area=2]: MUST stay 0 for parked megaphone / preview / direct pass-through
 *     (writing 1 puts MCU into speed-gated AVAS mode which mutes the exterior amp at 0 km/h!).
 *   - OEM Low-Speed Suppression: Official Binder `SettingGlobalService` / `SettingDataInterface.setSpeedTone(0)`
 */
public final class ExteriorAudioEngine {

    public static final int SAMPLE_RATE_48K = 48000;

    private static final int PRIO_NONE = 0;
    private static final int PRIO_AVAS = 1;
    private static final int PRIO_MEGAPHONE = 2;

    private static final long FADER_TICK_MS = 25L; // 40 Hz smooth gain envelope
    private static final float FADE_IN_STEP = 1.0f / 14.0f;  // ~350 ms natural fade-in
    private static final float FADE_OUT_STEP = 1.0f / 14.0f; // ~350 ms fast natural fade-out
    private static final float SPEED_GAIN_EMA = 0.20f;       // ~115 ms smooth speed tracking
    private static final float SPEED_MIN_FACTOR = 0.22f;     // gentle starting volume at 0+ km/h

    public interface StateListener {
        void onExteriorAudioStateChanged();
    }

    public static final class StatusSnapshot {
        public final float speedKmh;
        public final int gear;
        public final int engineStatus;
        public final int oemLowSeepKey;
        public final boolean avasGateOn;
        public final String lastGateWrite;
        public final boolean avasPlaying;
        public final boolean megaphoneActive;
        public final boolean micRecording;
        public final int currentGainPct;
        public final String activeDesc;

        StatusSnapshot(float speedKmh, int gear, int engineStatus, int oemLowSeepKey,
                       boolean avasGateOn, String lastGateWrite, boolean avasPlaying,
                       boolean megaphoneActive, boolean micRecording, int currentGainPct,
                       String activeDesc) {
            this.speedKmh = speedKmh;
            this.gear = gear;
            this.engineStatus = engineStatus;
            this.oemLowSeepKey = oemLowSeepKey;
            this.avasGateOn = avasGateOn;
            this.lastGateWrite = lastGateWrite;
            this.avasPlaying = avasPlaying;
            this.megaphoneActive = megaphoneActive;
            this.micRecording = micRecording;
            this.currentGainPct = currentGainPct;
            this.activeDesc = activeDesc;
        }
    }

    private static volatile ExteriorAudioEngine sInstance;

    public static ExteriorAudioEngine getInstance() {
        if (sInstance == null) {
            synchronized (ExteriorAudioEngine.class) {
                if (sInstance == null) {
                    sInstance = new ExteriorAudioEngine();
                }
            }
        }
        return sInstance;
    }

    private final Object stateLock = new Object();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService audioExec = Executors.newSingleThreadExecutor();
    private final CopyOnWriteArraySet<StateListener> listeners = new CopyOnWriteArraySet<StateListener>();
    private final Set<MediaPlayer> trackedPlayers =
            Collections.newSetFromMap(new IdentityHashMap<MediaPlayer, Boolean>());
    private volatile long lastOemErrLogMs = 0L;
    private volatile long lastOemOkLogMs = 0L;

    private volatile Context appCtx;
    private volatile boolean oemObserverRegistered = false;
    private volatile int currentPriority = PRIO_NONE;
    private volatile boolean tempOemSuppressed = false;
    private volatile boolean avasGateActive = false;
    private volatile String lastGateWriteInfo = "待触发";
    private volatile String activeDescription = "待机中";

    // Vehicle telemetry state
    private volatile float liveSpeedKmh = 0f;
    private volatile int liveSpeedValid = 0; // 0 = valid
    private volatile int liveEngineStatus = 0; // 2 = running
    private volatile int liveGear = 4; // 4=P, 2=R, 1=N, 8=D

    // Active AVAS player + smooth 40Hz fader state (guarded by stateLock)
    private MediaPlayer avasPlayer;
    private LoudnessEnhancer avasEnhancer;
    private String avasLoadedKey = "";
    private boolean avasReverseMode = false;
    private volatile boolean avasPlayingFlag = false;
    private boolean avasFadeInActive = false;
    private float avasFadeInProgress = 0f;
    private boolean avasFadingOut = false;
    private float avasFadeOutProgress = 0f;
    private float avasFadeOutStartGain = 0f;
    private float avasCurrentGain = 0f;
    private volatile int avasCurrentGainPct = 0;
    private volatile int lastNotifiedGainPct = -1;
    private volatile long lastGainNotifyMs = 0L;
    private float avasCachedUserGain = 1.0f;
    private int avasCachedMaxSpeed = 30;
    private boolean avasCachedFollowSpeed = true;
    private boolean avasFaderScheduled = false;
    private Handler faderHandler;

    // Active Megaphone player / mic
    private MediaPlayer megaPlayer;
    private LoudnessEnhancer megaEnhancer;
    private boolean megaUsesAvasVol = false;
    private final AtomicInteger megaGen = new AtomicInteger(0);
    private final AtomicBoolean micActive = new AtomicBoolean(false);
    private final AtomicBoolean micRecordingFlag = new AtomicBoolean(false);
    private volatile long micStartMs = 0L;
    private volatile AudioTrack activeMicTrack;
    private Thread micThread;

    // Preview stop runnable
    private Runnable previewStopTask;

    // Lazy Android TTS for user custom text phrases
    private volatile TextToSpeech localTts;
    private volatile boolean localTtsReady = false;

    private final ContentObserver oemLowSeepObserver = new ContentObserver(mainHandler) {
        @Override
        public void onChange(boolean selfChange) {
            final Context c = appCtx;
            if (c == null) return;
            ExteriorAudioPrefs p = new ExteriorAudioPrefs(c);
            if (p.isAvasTakeoverEnabled() && p.isSuppressOemAvasEnabled()) {
                int cur = readOemLowSeepKey(c);
                if (cur > 0) {
                    p.setSavedOemAvasLevel(cur);
                    audioExec.execute(new Runnable() {
                        @Override
                        public void run() {
                            suppressOemAvasInternal(c, "IGN上电自动压制");
                            evaluateAvasLocked(c);
                            notifyListeners();
                        }
                    });
                }
            }
        }
    };

    private ExteriorAudioEngine() {
    }

    public void addStateListener(StateListener l) {
        if (l != null) listeners.add(l);
    }

    public void removeStateListener(StateListener l) {
        if (l != null) listeners.remove(l);
    }

    private void notifyListeners() {
        if (listeners.isEmpty()) return;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                for (StateListener l : listeners) {
                    try {
                        l.onExteriorAudioStateChanged();
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
    }

    /** Synchronizes OEM AVAS ContentObserver and initial suppression with saved prefs. */
    public void syncServiceState(Context ctx) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        this.appCtx = app;
        OemLowSpeedBinder.getInstance().warmupAsync(app);
        ExteriorAudioPrefs prefs = new ExteriorAudioPrefs(app);
        final boolean takeover = prefs.isAvasTakeoverEnabled();
        final boolean suppress = takeover && prefs.isSuppressOemAvasEnabled();

        if (suppress) {
            registerOemObserver(app);
        } else {
            unregisterOemObserver(app);
        }
        audioExec.execute(new Runnable() {
            @Override
            public void run() {
                ExteriorAudioPrefs p = new ExteriorAudioPrefs(app);
                if (suppress) {
                    int cur = readOemLowSeepKey(app);
                    if (cur != 0) {
                        if (cur > 0) p.setSavedOemAvasLevel(cur);
                        suppressOemAvasInternal(app, "自定义接管启用");
                    }
                } else if (!takeover) {
                    synchronized (stateLock) {
                        stopAvasInternalLocked(app, true);
                    }
                }
                evaluateAvasLocked(app);
                notifyListeners();
            }
        });
    }

    /** Called when user toggles custom AVAS takeover OFF so OEM low-speed tones resume cleanly. */
    public void onTakeoverToggled(Context ctx, final boolean enabled) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        this.appCtx = app;
        OemLowSpeedBinder.getInstance().warmupAsync(app);
        ExteriorAudioPrefs prefs = new ExteriorAudioPrefs(app);
        prefs.setAvasTakeoverEnabled(enabled);
        if (enabled && prefs.isSuppressOemAvasEnabled()) {
            registerOemObserver(app);
        } else if (!enabled) {
            unregisterOemObserver(app);
        }
        audioExec.execute(new Runnable() {
            @Override
            public void run() {
                ExteriorAudioPrefs p = new ExteriorAudioPrefs(app);
                if (enabled) {
                    if (p.isSuppressOemAvasEnabled()) {
                        int cur = readOemLowSeepKey(app);
                        if (cur > 0) p.setSavedOemAvasLevel(cur);
                        suppressOemAvasInternal(app, "开启自定义行人音");
                    }
                    evaluateAvasLocked(app);
                } else {
                    synchronized (stateLock) {
                        stopAvasInternalLocked(app, true);
                    }
                    if (p.isSuppressOemAvasEnabled()) {
                        restoreOemAvasInternal(app, p.getSavedOemAvasLevel(), "关闭自定义行人音恢复原厂");
                    }
                }
                notifyListeners();
            }
        });
    }

    /**
     * Called when user confirms AVAS or Reverse audio selection inside SoundPickerModal.
     * - If custom AVAS is currently active in motion/reverse: seamlessly hot-switches the single
     *   `avasPlayer` without overlapping players.
     * - If stationary / takeover OFF: silently applies selection without blasting outside.
     */
    public void onAvasSelectionConfirmed(Context ctx) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        this.appCtx = app;
        audioExec.execute(new Runnable() {
            @Override
            public void run() {
                ExteriorAudioPrefs p = new ExteriorAudioPrefs(app);
                boolean liveAvasShouldPlay;
                synchronized (stateLock) {
                    liveAvasShouldPlay = p.isAvasTakeoverEnabled() && computeShouldPlayAvas(p);
                    if (liveAvasShouldPlay && currentPriority <= PRIO_MEGAPHONE) {
                        megaGen.incrementAndGet();
                        forceStopAllMediaPlayersLocked();
                        currentPriority = PRIO_NONE;
                    }
                }
                if (liveAvasShouldPlay) {
                    evaluateAvasLocked(app);
                }
                notifyListeners();
            }
        });
    }

    public void onAvasPresetChanged(Context ctx) {
        onAvasSelectionConfirmed(ctx);
    }

    /** Called immediately when user adjusts AVAS volume, speed limit, or speed-follow toggle. */
    public void onAvasSettingsChanged(Context ctx) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        this.appCtx = app;
        ExteriorAudioPrefs prefs = new ExteriorAudioPrefs(app);
        float userGain = prefs.getAvasVolumePct() / 100f;
        int maxSpd = prefs.getAvasMaxSpeedKmh();
        boolean follow = prefs.isAvasVolumeFollowSpeedEnabled();
        synchronized (stateLock) {
            avasCachedUserGain = userGain;
            avasCachedMaxSpeed = maxSpd;
            avasCachedFollowSpeed = follow;
            if (megaPlayer != null && megaUsesAvasVol) {
                applyPlayerGain(megaPlayer, megaEnhancer, userGain);
            }
        }
        evaluateAvasAsync(app);
    }

    /** Called immediately when user drags the exterior megaphone output volume slider (50%~150%). */
    public void onMegaphoneVolumeChanged(Context ctx) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        this.appCtx = app;
        ExteriorAudioPrefs prefs = new ExteriorAudioPrefs(app);
        float megaGain = prefs.getMegaphoneVolumePct() / 100f;
        synchronized (stateLock) {
            if (megaPlayer != null && !megaUsesAvasVol) {
                applyPlayerGain(megaPlayer, megaEnhancer, megaGain);
            }
        }
    }

    /** Called from Q05VhalBridge on every live telemetry event (speed / engine / gear / speedValid). */
    public void onVhalVehicleSignal(Context ctx, int propId, int areaId, Object val) {
        if (ctx == null || !(val instanceof Number)) return;
        this.appCtx = ctx.getApplicationContext();
        boolean changed = false;
        switch (propId) {
            case Q05VhalBridge.PROP_VEHICLE_SPEED: {
                float spd = ((Number) val).floatValue();
                if (Math.abs(spd - liveSpeedKmh) >= 0.15f || (spd <= 0.1f && liveSpeedKmh > 0.1f)) {
                    liveSpeedKmh = spd;
                    changed = true;
                }
                break;
            }
            case Q05VhalBridge.PROP_DRIVE_ENGINE_STATUS: {
                int st = ((Number) val).intValue();
                if (st != liveEngineStatus) {
                    liveEngineStatus = st;
                    changed = true;
                }
                break;
            }
            case Q05VhalBridge.PROP_GEAR_SELECTION: {
                int g = ((Number) val).intValue();
                if (g != liveGear) {
                    liveGear = g;
                    changed = true;
                }
                break;
            }
            case Q05VhalBridge.PROP_VEHICLE_SPEED_VALID: {
                if (areaId == 0) {
                    int sv = ((Number) val).intValue();
                    if (sv != liveSpeedValid) {
                        liveSpeedValid = sv;
                        changed = true;
                    }
                }
                break;
            }
            default:
                return;
        }
        if (changed) {
            evaluateAvasAsync(appCtx);
        }
    }

    public StatusSnapshot getStatusSnapshot(Context ctx) {
        Context c = ctx != null ? ctx.getApplicationContext() : appCtx;
        int oemKey = c != null ? readOemLowSeepKey(c) : -1;
        return new StatusSnapshot(
                liveSpeedKmh,
                liveGear,
                liveEngineStatus,
                oemKey,
                avasGateActive,
                lastGateWriteInfo,
                avasPlayingFlag,
                currentPriority == PRIO_MEGAPHONE,
                micRecordingFlag.get(),
                avasPlayingFlag ? avasCurrentGainPct : 0,
                activeDescription);
    }

    public int readOemLowSeepKey(Context ctx) {
        if (ctx == null) return -1;
        try {
            int val = Settings.System.getInt(ctx.getContentResolver(), "low_seep_key", -1);
            if (val >= 0) return val;
        } catch (Throwable ignored) {
        }
        if (Looper.myLooper() != Looper.getMainLooper()) {
            return OemLowSpeedBinder.getInstance().getSpeedTone(ctx);
        }
        return -1;
    }

    private void registerOemObserver(Context ctx) {
        if (oemObserverRegistered || ctx == null) return;
        try {
            ctx.getContentResolver().registerContentObserver(
                    Settings.System.getUriFor("low_seep_key"), false, oemLowSeepObserver);
            oemObserverRegistered = true;
        } catch (Throwable ignored) {
        }
    }

    private void unregisterOemObserver(Context ctx) {
        if (!oemObserverRegistered || ctx == null) return;
        try {
            ctx.getContentResolver().unregisterContentObserver(oemLowSeepObserver);
        } catch (Throwable ignored) {
        }
        oemObserverRegistered = false;
    }

    public boolean suppressOemAvasInternal(Context ctx, String reason) {
        if (ctx == null) return false;
        OemLowSpeedBinder binder = OemLowSpeedBinder.getInstance();
        if (binder.setSpeedTone(ctx, 0)) {
            long now = System.currentTimeMillis();
            if ((now - lastOemOkLogMs) >= 6_000L) {
                lastOemOkLogMs = now;
                logEvent(ctx, "OEM_SUPPRESS(" + reason + ") via SettingGlobalService.setSpeedTone(0) -> ok");
            }
            // OEM `setSpeedTone(0)` stops its MediaPlayer and writes 0x294034C2[a=2]=0 asynchronously;
            // wait briefly so our subsequent `0x294034C2[a=2]=1` write always wins cleanly.
            try { Thread.sleep(80L); } catch (InterruptedException ignored) {}
            return true;
        }
        String binderErr = binder.getLastError();
        try {
            ContentResolver cr = ctx.getContentResolver();
            Settings.System.putInt(cr, "firstLowSeep", 0);
            Settings.System.putInt(cr, "low_seep_key", 0);
            logEvent(ctx, "OEM_SUPPRESS(" + reason + ") fallback Settings.System -> ok");
            return true;
        } catch (Throwable t) {
            long now = System.currentTimeMillis();
            if ((now - lastOemErrLogMs) >= 10_000L) {
                lastOemErrLogMs = now;
                logEvent(ctx, "OEM_SUPPRESS failed(" + reason + ") binder=" + binderErr + " fallback=" + t.getMessage());
            }
            return false;
        }
    }

    public boolean restoreOemAvasInternal(Context ctx, int level, String reason) {
        if (ctx == null) return false;
        int lv = (level >= 1 && level <= 3) ? level : 1;
        OemLowSpeedBinder binder = OemLowSpeedBinder.getInstance();
        if (binder.setSpeedTone(ctx, lv)) {
            logEvent(ctx, "OEM_RESTORE(" + reason + ") via SettingGlobalService.setSpeedTone(" + lv + ") -> ok");
            return true;
        }
        String binderErr = binder.getLastError();
        try {
            ContentResolver cr = ctx.getContentResolver();
            Settings.System.putInt(cr, "firstLowSeep", lv);
            Settings.System.putInt(cr, "low_seep_key", lv);
            logEvent(ctx, "OEM_RESTORE(" + reason + ") fallback Settings.System=" + lv + " -> ok");
            return true;
        } catch (Throwable t) {
            long now = System.currentTimeMillis();
            if ((now - lastOemErrLogMs) >= 10_000L) {
                lastOemErrLogMs = now;
                logEvent(ctx, "OEM_RESTORE failed(" + reason + ") binder=" + binderErr + " fallback=" + t.getMessage());
            }
            return false;
        }
    }

    /** Writes VHAL 0x294034C2 areaId=2 (AVAS external speaker amplifier enable). */
    public boolean setAvasGateSync(Context ctx, boolean enable, String reason) {
        if (ctx == null) return false;
        int val = enable ? 1 : 0;
        Q05VhalBridge bridge = Q05VhalBridge.getInstance(ctx);
        boolean ok = bridge.writeInt(
                Q05VhalBridge.PROP_DRIVE_ASSIST_COMMON_SET,
                Q05VhalBridge.AREA_AVAS_ENABLE,
                val);
        Integer rb = null;
        try {
            rb = bridge.readInt(
                    Q05VhalBridge.PROP_DRIVE_ASSIST_COMMON_SET,
                    Q05VhalBridge.AREA_AVAS_ENABLE);
        } catch (Throwable ignored) {
        }
        avasGateActive = enable && ok;
        lastGateWriteInfo = (ok ? "成功" : "失败") + "(" + val + ",回读=" + (rb == null ? "null" : rb) + ")";
        logEvent(ctx, "AVAS_GATE(" + reason + ") write 0x294034C2[a=2]=" + val
                + " ok=" + ok + " readback=" + rb
                + (ok ? "" : " err=" + bridge.getLastError()));
        notifyListeners();
        return ok;
    }

    public static AudioAttributes buildExteriorAttributes(int usage, int contentType) {
        return new AudioAttributes.Builder()
                .setUsage(usage)
                .setContentType(contentType)
                .build();
    }

    // =========================================================================
    // Priority 3: Custom Low-Speed Pedestrian Warning (AVAS Takeover)
    // =========================================================================

    private void evaluateAvasAsync(final Context ctx) {
        if (ctx == null) return;
        audioExec.execute(new Runnable() {
            @Override
            public void run() {
                evaluateAvasLocked(ctx);
            }
        });
    }

    private boolean computeShouldPlayAvas(ExteriorAudioPrefs prefs) {
        boolean isReverse = (liveGear == 2);
        boolean useReverseSeparate = isReverse && prefs.isReverseSeparateEnabled();
        boolean speedOk = (liveSpeedValid == 0)
                && (liveSpeedKmh > 0.3f)
                && (liveSpeedKmh <= (float) prefs.getAvasMaxSpeedKmh());
        boolean evOk = !prefs.isAvasOnlyEv() || (liveEngineStatus != 2);
        return useReverseSeparate || (speedOk && evOk);
    }

    private void evaluateAvasLocked(Context ctx) {
        ExteriorAudioPrefs prefs = new ExteriorAudioPrefs(ctx);
        boolean suppressNow = false;
        boolean needPlay;
        boolean useReverseSeparate;
        float userGain = prefs.getAvasVolumePct() / 100f;
        int maxSpd = prefs.getAvasMaxSpeedKmh();
        boolean followSpeed = prefs.isAvasVolumeFollowSpeedEnabled();
        synchronized (stateLock) {
            avasCachedUserGain = userGain;
            avasCachedMaxSpeed = maxSpd;
            avasCachedFollowSpeed = followSpeed;
            if (currentPriority > PRIO_AVAS) return;
            if (!prefs.isAvasTakeoverEnabled()) {
                if (avasPlayingFlag || !trackedPlayers.isEmpty()) stopAvasInternalLocked(ctx, true);
                return;
            }
            useReverseSeparate = (liveGear == 2) && prefs.isReverseSeparateEnabled();
            needPlay = computeShouldPlayAvas(prefs);
            if (!needPlay) {
                if (avasPlayingFlag && avasPlayer != null) {
                    if (!avasFadingOut) {
                        beginAvasFadeOutLocked(liveSpeedKmh > (float) maxSpd ? "超速快速淡出" : "停稳自然淡出");
                    }
                } else if (!trackedPlayers.isEmpty()) {
                    stopAvasInternalLocked(ctx, true);
                }
                return;
            }
            suppressNow = prefs.isSuppressOemAvasEnabled();
        }

        // Run OEM suppression strictly BEFORE opening VHAL gate (0x294034C2[a=2]=1)
        // because `setSpeedTone(0)` itself writes `0x294034C2[a=2]=0` inside WT_IncallCommonService.
        boolean oemReSuppressed = false;
        if (suppressNow && readOemLowSeepKey(ctx) != 0) {
            oemReSuppressed = suppressOemAvasInternal(ctx, "行车防叠音");
        }

        synchronized (stateLock) {
            if (currentPriority > PRIO_AVAS) return;
            if (!prefs.isAvasTakeoverEnabled()) {
                if (avasPlayingFlag || !trackedPlayers.isEmpty()) stopAvasInternalLocked(ctx, true);
                return;
            }
            if (!computeShouldPlayAvas(prefs)) {
                if (avasPlayingFlag && avasPlayer != null) {
                    if (!avasFadingOut) {
                        beginAvasFadeOutLocked("条件不满足快速淡出");
                    }
                } else if (!trackedPlayers.isEmpty()) {
                    stopAvasInternalLocked(ctx, true);
                }
                return;
            }

            String targetKey;
            String assetPath = null;
            String localPath = null;
            if (useReverseSeparate) {
                String revKey = prefs.getReverseSelectionKey();
                if (ExteriorAudioPrefs.REV_KEY_CHIME.equals(revKey)) {
                    assetPath = ExteriorAudioPrefs.REV_CHIME_ASSET;
                    targetKey = "rev_asset:" + assetPath;
                } else if (!revKey.isEmpty() && new File(revKey).isFile()) {
                    localPath = revKey;
                    targetKey = "rev_file:" + localPath;
                } else {
                    assetPath = ExteriorAudioPrefs.REV_VOICE_ASSET;
                    targetKey = "rev_asset:" + assetPath;
                }
            } else {
                String avasKey = prefs.getAvasSelectionKey();
                if (!avasKey.isEmpty() && new File(avasKey).isFile()) {
                    localPath = avasKey;
                    targetKey = "avas_file:" + localPath;
                } else {
                    assetPath = ExteriorAudioPrefs.AVAS_DEFAULT_ASSET;
                    targetKey = "avas_asset:" + assetPath;
                }
            }

            boolean alreadyRunning = avasPlayingFlag && avasPlayer != null
                    && trackedPlayers.size() == 1 && targetKey.equals(avasLoadedKey);
            if (!alreadyRunning) {
                startAvasPlayerLocked(ctx, prefs, targetKey, assetPath, localPath, useReverseSeparate);
            } else {
                avasReverseMode = useReverseSeparate;
                if (avasFadingOut) {
                    // Vehicle returned into trigger speed range mid-fade-out: resume smoothly without restart!
                    avasFadingOut = false;
                    avasFadeInActive = false;
                    activeDescription = useReverseSeparate ? "倒车提示音播报中" : "自定义行人提示音运行中";
                    notifyListeners();
                }
                if (oemReSuppressed && prefs.isVhalGateEnabled() && !useReverseSeparate && liveSpeedKmh > 0.5f) {
                    setAvasGateSync(ctx, true, "原厂静音后补开行车闸门");
                }
                ensureAvasFaderRunningLocked();
            }
        }
    }

    private void startAvasPlayerLocked(Context ctx, ExteriorAudioPrefs prefs, String targetKey,
                                       String assetPath, String localPath, boolean reverseMode) {
        // Strict single-player invariant: stop & release EVERY tracked MediaPlayer before creating a new one
        forceStopAllMediaPlayersLocked();
        MediaPlayer mp = null;
        try {
            mp = new MediaPlayer();
            trackedPlayers.add(mp);
            avasPlayer = mp;
            mp.setAudioAttributes(buildExteriorAttributes(
                    AudioAttributes.USAGE_ALARM, prefs.getAlarmContentType()));
            if (localPath != null && new File(localPath).isFile()) {
                mp.setDataSource(localPath);
            } else {
                String fallback = (assetPath != null) ? assetPath : ExteriorAudioPrefs.AVAS_DEFAULT_ASSET;
                AssetFileDescriptor afd = ctx.getAssets().openFd(fallback);
                try {
                    mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
                } finally {
                    afd.close();
                }
            }
            mp.setLooping(true);
            mp.prepare();
            avasEnhancer = attachEnhancer(mp);
            // Always start at 0 gain so our 40Hz fader ramps up cleanly with zero startup click/pop
            avasCurrentGain = 0f;
            avasCurrentGainPct = 0;
            avasFadeInActive = true;
            avasFadeInProgress = 0f;
            avasFadingOut = false;
            avasFadeOutProgress = 0f;
            avasReverseMode = reverseMode;
            applyPlayerGain(mp, avasEnhancer, 0f);

            // Real-car recording proved 0x294034C2[a=2]=0 is direct full-volume pass-through on bus6.
            if (prefs.isVhalGateEnabled() && !reverseMode && liveSpeedKmh > 0.5f) {
                setAvasGateSync(ctx, true, "自定义低速行人音(行车闸门)");
            } else if (avasGateActive) {
                setAvasGateSync(ctx, false, reverseMode ? "R挡直通外放" : "低速直通外放");
            }
            mp.start();
            avasLoadedKey = targetKey;
            avasPlayingFlag = true;
            currentPriority = PRIO_AVAS;
            activeDescription = reverseMode ? "倒车提示音播报中" : "自定义行人提示音运行中";
            ensureAvasFaderRunningLocked();
            logEvent(ctx, "AVAS_START fadeIn singleTrack key=" + targetKey + " maxSpd=" + avasCachedMaxSpeed
                    + " vol=" + Math.round(avasCachedUserGain * 100f) + "% follow=" + avasCachedFollowSpeed);
            notifyListeners();
        } catch (Throwable t) {
            logEvent(ctx, "AVAS_START failed(" + targetKey + "): " + t.getMessage());
            forceStopAllMediaPlayersLocked();
        }
    }

    private void beginAvasFadeOutLocked(String reason) {
        if (avasPlayer == null || !avasPlayingFlag) return;
        avasFadingOut = true;
        avasFadeInActive = false;
        avasFadeOutProgress = 0f;
        avasFadeOutStartGain = Math.max(avasCurrentGain, 0.04f);
        activeDescription = "低速提示音自然淡出中";
        ensureAvasFaderRunningLocked();
        logEvent(appCtx, "AVAS_FADEOUT_START(" + reason + ") fromGain=" + Math.round(avasCurrentGain * 100f) + "%");
    }

    private float computeAvasTargetGainLocked() {
        float userGain = Math.max(0.5f, Math.min(1.5f, avasCachedUserGain));
        if (avasReverseMode || !avasCachedFollowSpeed) {
            return userGain;
        }
        float maxSpd = Math.max(10f, (float) avasCachedMaxSpeed);
        float span = Math.max(5f, maxSpd - 0.3f);
        float ratio = Math.max(0f, Math.min(1f, (liveSpeedKmh - 0.3f) / span));
        float speedFactor = SPEED_MIN_FACTOR + (1.0f - SPEED_MIN_FACTOR) * ratio;
        return userGain * speedFactor;
    }

    private Handler getFaderHandlerLocked() {
        if (faderHandler == null) {
            HandlerThread ht = new HandlerThread("ext-audio-fader");
            ht.start();
            faderHandler = new Handler(ht.getLooper());
        }
        return faderHandler;
    }

    private void ensureAvasFaderRunningLocked() {
        if (avasFaderScheduled || avasPlayer == null) return;
        avasFaderScheduled = true;
        getFaderHandlerLocked().postDelayed(avasFaderTick, FADER_TICK_MS);
    }

    private void cancelAvasFaderLocked() {
        avasFaderScheduled = false;
        if (faderHandler != null) {
            faderHandler.removeCallbacks(avasFaderTick);
        }
    }

    private final Runnable avasFaderTick = new Runnable() {
        @Override
        public void run() {
            boolean finishedFadeOut = false;
            synchronized (stateLock) {
                avasFaderScheduled = false;
                if (!avasPlayingFlag || avasPlayer == null || currentPriority != PRIO_AVAS) {
                    avasCurrentGain = 0f;
                    avasCurrentGainPct = 0;
                    return;
                }
                if (avasFadingOut) {
                    avasFadeOutProgress = Math.min(1.0f, avasFadeOutProgress + FADE_OUT_STEP);
                    float rem = 1.0f - avasFadeOutProgress;
                    // Quadratic fast decay: immediately drops perceptibly on crossing max speed,
                    // then tapers smoothly to exact 0.0f with zero abrupt click or cut.
                    avasCurrentGain = avasFadeOutStartGain * rem * rem;
                    avasCurrentGainPct = Math.round(avasCurrentGain * 100f);
                    applyPlayerGain(avasPlayer, avasEnhancer, avasCurrentGain);
                    if (avasFadeOutProgress >= 1.0f || avasCurrentGain <= 0.002f) {
                        releaseAvasPlayerLocked();
                        if (currentPriority == PRIO_AVAS) {
                            currentPriority = PRIO_NONE;
                            activeDescription = "待机中";
                        }
                        finishedFadeOut = true;
                    } else {
                        avasFaderScheduled = true;
                        getFaderHandlerLocked().postDelayed(this, FADER_TICK_MS);
                    }
                } else {
                    float target = computeAvasTargetGainLocked();
                    if (avasFadeInActive) {
                        avasFadeInProgress = Math.min(1.0f, avasFadeInProgress + FADE_IN_STEP);
                        float p = avasFadeInProgress;
                        float eased = p * p * (3.0f - 2.0f * p); // smoothstep fade-in
                        avasCurrentGain = target * eased;
                        if (avasFadeInProgress >= 1.0f) {
                            avasFadeInActive = false;
                        }
                    } else {
                        avasCurrentGain += (target - avasCurrentGain) * SPEED_GAIN_EMA;
                        if (Math.abs(target - avasCurrentGain) < 0.003f) {
                            avasCurrentGain = target;
                        }
                    }
                    avasCurrentGainPct = Math.round(avasCurrentGain * 100f);
                    applyPlayerGain(avasPlayer, avasEnhancer, avasCurrentGain);
                    avasFaderScheduled = true;
                    getFaderHandlerLocked().postDelayed(this, FADER_TICK_MS);
                }
            }
            if (finishedFadeOut) {
                lastNotifiedGainPct = -1;
                final Context app = appCtx;
                if (app != null && avasGateActive) {
                    audioExec.execute(new Runnable() {
                        @Override public void run() { setAvasGateSync(app, false, "行人音淡出停止"); }
                    });
                }
                notifyListeners();
            } else if (!listeners.isEmpty()) {
                int curPct = avasCurrentGainPct;
                long now = System.currentTimeMillis();
                if (Math.abs(curPct - lastNotifiedGainPct) >= 4 && (now - lastGainNotifyMs) >= 220L) {
                    lastNotifiedGainPct = curPct;
                    lastGainNotifyMs = now;
                    notifyListeners();
                }
            }
        }
    };

    private static LoudnessEnhancer attachEnhancer(MediaPlayer mp) {
        if (mp == null) return null;
        try {
            int sid = mp.getAudioSessionId();
            if (sid <= 0) return null;
            LoudnessEnhancer le = new LoudnessEnhancer(sid);
            le.setTargetGain(0);
            le.setEnabled(true);
            return le;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void releaseEnhancerQuietly(LoudnessEnhancer le) {
        if (le == null) return;
        try { le.setEnabled(false); } catch (Throwable ignored) {}
        try { le.release(); } catch (Throwable ignored) {}
    }

    /**
     * Applies smooth linear-to-boost gain in [0.0 .. 1.5]:
     *   - [0.0 .. 1.0]: MediaPlayer.setVolume(g, g) + LoudnessEnhancer 0 mB
     *   - (1.0 .. 1.5]: MediaPlayer.setVolume(1.0, 1.0) + LoudnessEnhancer (0 .. +600 mB / +6 dB)
     */
    private static void applyPlayerGain(MediaPlayer mp, LoudnessEnhancer le, float gainFactor) {
        if (mp == null) return;
        float g = Math.max(0.0f, Math.min(1.5f, gainFactor));
        try {
            if (g <= 1.0f) {
                mp.setVolume(g, g);
                if (le != null) {
                    try { le.setTargetGain(0); } catch (Throwable ignored) {}
                }
            } else {
                mp.setVolume(1.0f, 1.0f);
                if (le != null) {
                    int gainMb = Math.round((g - 1.0f) * 1200f); // 1.0 -> 0 mB, 1.5 -> +600 mB (+6 dB)
                    try { le.setTargetGain(gainMb); } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void stopAvasInternalLocked(Context ctx, boolean closeGate) {
        releaseAvasPlayerLocked();
        if (currentPriority == PRIO_AVAS) {
            currentPriority = PRIO_NONE;
            activeDescription = "待机中";
        }
        if (closeGate && avasGateActive) {
            setAvasGateSync(ctx, false, "行人音停止");
        }
        notifyListeners();
    }

    private static void stopAndReleasePlayerQuietly(MediaPlayer mp) {
        if (mp == null) return;
        try { mp.setLooping(false); } catch (Throwable ignored) {}
        try { mp.setVolume(0f, 0f); } catch (Throwable ignored) {}
        try { if (mp.isPlaying()) mp.pause(); } catch (Throwable ignored) {}
        try { mp.stop(); } catch (Throwable ignored) {}
        try { mp.reset(); } catch (Throwable ignored) {}
        try { mp.release(); } catch (Throwable ignored) {}
    }

    /** Enforces strict single-player invariant across AVAS, preview, and megaphone players. */
    private void forceStopAllMediaPlayersLocked() {
        cancelAvasFaderLocked();
        if (previewStopTask != null) {
            mainHandler.removeCallbacks(previewStopTask);
            previewStopTask = null;
        }
        avasPlayingFlag = false;
        avasLoadedKey = "";
        avasFadeInActive = false;
        avasFadingOut = false;
        avasCurrentGain = 0f;
        avasCurrentGainPct = 0;
        releaseEnhancerQuietly(avasEnhancer);
        avasEnhancer = null;
        releaseEnhancerQuietly(megaEnhancer);
        megaEnhancer = null;
        megaUsesAvasVol = false;
        Set<MediaPlayer> toRelease = Collections.newSetFromMap(new IdentityHashMap<MediaPlayer, Boolean>());
        toRelease.addAll(trackedPlayers);
        if (avasPlayer != null) toRelease.add(avasPlayer);
        if (megaPlayer != null) toRelease.add(megaPlayer);
        trackedPlayers.clear();
        avasPlayer = null;
        megaPlayer = null;
        for (MediaPlayer mp : toRelease) {
            stopAndReleasePlayerQuietly(mp);
        }
    }

    private void releaseAvasPlayerLocked() {
        cancelAvasFaderLocked();
        avasPlayingFlag = false;
        avasLoadedKey = "";
        avasFadeInActive = false;
        avasFadingOut = false;
        avasCurrentGain = 0f;
        avasCurrentGainPct = 0;
        releaseEnhancerQuietly(avasEnhancer);
        avasEnhancer = null;
        if (avasPlayer != null) {
            MediaPlayer mp = avasPlayer;
            avasPlayer = null;
            trackedPlayers.remove(mp);
            stopAndReleasePlayerQuietly(mp);
        }
    }

    // =========================================================================
    // Priority 2: Exterior Megaphone (Presets / Custom Phrases / AVAS Preview / Mic)
    // =========================================================================

    public void playPresetPhrase(Context ctx, int presetIndex) {
        if (ctx == null) return;
        if (presetIndex < 0 || presetIndex >= ExteriorAudioPrefs.BUILTIN_PHRASES.length) return;
        ExteriorAudioPrefs.PresetPhrase ph = ExteriorAudioPrefs.BUILTIN_PHRASES[presetIndex];
        playMegaphoneSource(ctx, ph.assetName, null, "车外喊话：" + ph.label, 0L, false);
    }

    public void previewCurrentAvas(Context ctx) {
        if (ctx == null) return;
        ExteriorAudioPrefs prefs = new ExteriorAudioPrefs(ctx);
        String key = prefs.getAvasSelectionKey();
        if (!key.isEmpty() && new File(key).isFile()) {
            playMegaphoneSource(ctx, null, key, "车外试听自定义行人音（5秒）", 5000L, true);
        } else {
            playMegaphoneSource(ctx, ExteriorAudioPrefs.AVAS_DEFAULT_ASSET, null,
                    "车外试听：" + ExteriorAudioPrefs.AVAS_DEFAULT_TITLE, 4500L, true);
        }
    }

    /** Plays any scanned custom audio file from `/sdcard/音效/车外喊话/` directly outside the car. */
    public void playExteriorFile(Context ctx, File file, String label) {
        if (ctx == null || file == null || !file.isFile()) return;
        String desc = (label == null || label.trim().isEmpty()) ? file.getName() : label.trim();
        playMegaphoneSource(ctx, null, file.getAbsolutePath(), "车外播报：" + desc, 0L, false);
    }

    public void playCustomPhrase(final Context ctx, final ExteriorAudioPrefs.CustomPhrase phrase) {
        if (ctx == null || phrase == null) return;
        if (phrase.audioPath != null && !phrase.audioPath.isEmpty() && new File(phrase.audioPath).isFile()) {
            playMegaphoneSource(ctx, null, phrase.audioPath, "自定义车外音频：" + phrase.label, 0L, false);
            return;
        }
        final String text = (phrase.text != null && !phrase.text.trim().isEmpty()) ? phrase.text.trim() : phrase.label;
        if (text == null || text.isEmpty()) return;
        final Context app = ctx.getApplicationContext();
        audioExec.execute(new Runnable() {
            @Override
            public void run() {
                File wav = synthesizeTextToCacheWav(app, text);
                if (wav != null && wav.isFile() && wav.length() > 64) {
                    playMegaphoneSource(app, null, wav.getAbsolutePath(), "自定义喊话：" + phrase.label, 0L, false);
                } else {
                    logEvent(app, "CUSTOM_TTS failed for: " + text);
                    activeDescription = "系统 TTS 未就绪，建议改用本地音频文件";
                    notifyListeners();
                }
            }
        });
    }

    private void playMegaphoneSource(final Context ctx, final String assetPath, final String localPath,
                                     final String desc, final long autoStopMs, final boolean useAvasVol) {
        final Context app = ctx.getApplicationContext();
        this.appCtx = app;
        stopMicInternal(app, false);
        final int gen = megaGen.incrementAndGet();
        audioExec.execute(new Runnable() {
            @Override
            public void run() {
                ExteriorAudioPrefs prefs = new ExteriorAudioPrefs(app);
                synchronized (stateLock) {
                    if (gen != megaGen.get()) return;
                    forceStopAllMediaPlayersLocked();
                    currentPriority = PRIO_MEGAPHONE;
                    activeDescription = desc;
                }
                temporarilySuppressOemIfNeeded(app, prefs);
                // Real-car acoustic test proved 0x294034C2[a=2]=1 MUTES the exterior speaker at 0 km/h!
                // Always keep 0x294034C2[a=2]=0 for megaphone / preset speech / AVAS preview direct pass-through.
                if (avasGateActive) {
                    setAvasGateSync(app, false, desc + "(直通解静音)");
                }
                notifyListeners();
                MediaPlayer mp = null;
                LoudnessEnhancer le = null;
                try {
                    mp = new MediaPlayer();
                    mp.setAudioAttributes(buildExteriorAttributes(
                            AudioAttributes.USAGE_ALARM, prefs.getAlarmContentType()));
                    if (localPath != null && new File(localPath).isFile()) {
                        mp.setDataSource(localPath);
                    } else if (assetPath != null) {
                        AssetFileDescriptor afd = app.getAssets().openFd(assetPath);
                        try {
                            mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
                        } finally {
                            afd.close();
                        }
                    } else {
                        stopAndReleasePlayerQuietly(mp);
                        finishMegaphone(app, gen);
                        return;
                    }
                    mp.setLooping(autoStopMs > 0L);
                    mp.prepare();
                    le = attachEnhancer(mp);
                    float gain = (useAvasVol ? prefs.getAvasVolumePct() : prefs.getMegaphoneVolumePct()) / 100f;
                    applyPlayerGain(mp, le, gain);
                    mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                        @Override
                        public void onCompletion(MediaPlayer player) {
                            if (autoStopMs <= 0L) {
                                audioExec.execute(new Runnable() {
                                    @Override public void run() { finishMegaphone(app, gen); }
                                });
                            }
                        }
                    });
                    mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                        @Override
                        public boolean onError(MediaPlayer player, int what, int extra) {
                            logEvent(app, "MEGA_PLAYER error what=" + what + " extra=" + extra);
                            audioExec.execute(new Runnable() {
                                @Override public void run() { finishMegaphone(app, gen); }
                            });
                            return true;
                        }
                    });
                    synchronized (stateLock) {
                        if (gen != megaGen.get()) {
                            releaseEnhancerQuietly(le);
                            stopAndReleasePlayerQuietly(mp);
                            return;
                        }
                        forceStopAllMediaPlayersLocked();
                        trackedPlayers.add(mp);
                        megaPlayer = mp;
                        megaEnhancer = le;
                        megaUsesAvasVol = useAvasVol;
                        mp.start();
                        if (autoStopMs > 0L) {
                            Runnable stopTask = new Runnable() {
                                @Override
                                public void run() {
                                    audioExec.execute(new Runnable() {
                                        @Override public void run() { finishMegaphone(app, gen); }
                                    });
                                }
                            };
                            previewStopTask = stopTask;
                            mainHandler.postDelayed(stopTask, autoStopMs);
                        }
                    }
                    logEvent(app, "MEGAPHONE_PLAY " + desc + " vol=" + Math.round(gain * 100f) + "%");
                } catch (Throwable t) {
                    releaseEnhancerQuietly(le);
                    stopAndReleasePlayerQuietly(mp);
                    logEvent(app, "MEGAPHONE_PLAY failed(" + desc + "): " + t.getMessage());
                    finishMegaphone(app, gen);
                }
            }
        });
    }

    private void finishMegaphone(Context ctx, int gen) {
        boolean shouldResumeAvas = false;
        synchronized (stateLock) {
            if (gen != megaGen.get()) return;
            releaseMegaPlayerLocked();
            if (currentPriority == PRIO_MEGAPHONE) {
                currentPriority = PRIO_NONE;
                activeDescription = "待机中";
                shouldResumeAvas = true;
            }
        }
        if (shouldResumeAvas) {
            ExteriorAudioPrefs prefs = new ExteriorAudioPrefs(ctx);
            if (!prefs.isAvasTakeoverEnabled()) {
                setAvasGateSync(ctx, false, "喊话结束");
                restoreTempOemIfNeeded(ctx, prefs);
            } else {
                evaluateAvasLocked(ctx);
                if (!avasPlayingFlag) {
                    setAvasGateSync(ctx, false, "喊话结束且无低速需求");
                }
            }
        }
        notifyListeners();
    }

    private void releaseMegaPlayerLocked() {
        if (previewStopTask != null) {
            mainHandler.removeCallbacks(previewStopTask);
            previewStopTask = null;
        }
        releaseEnhancerQuietly(megaEnhancer);
        megaEnhancer = null;
        megaUsesAvasVol = false;
        if (megaPlayer != null) {
            MediaPlayer mp = megaPlayer;
            megaPlayer = null;
            trackedPlayers.remove(mp);
            stopAndReleasePlayerQuietly(mp);
        }
    }

    // =========================================================================
    // Priority 2B: Hold-to-Talk Exterior Microphone Megaphone
    // =========================================================================

    public void startMicBroadcast(final Context ctx) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        this.appCtx = app;
        if (micActive.getAndSet(true)) return;
        final int gen = megaGen.incrementAndGet();
        final ExteriorAudioPrefs prefs = new ExteriorAudioPrefs(app);
        final int mode = prefs.getMicMode();
        micStartMs = System.currentTimeMillis();
        micRecordingFlag.set(true);

        synchronized (stateLock) {
            forceStopAllMediaPlayersLocked();
            currentPriority = PRIO_MEGAPHONE;
            activeDescription = (mode == ExteriorAudioPrefs.MIC_MODE_LIVE_PASSTHROUGH)
                    ? "实时车外喊话中（松手停止）"
                    : "车外语音录制中（松手立即播报）";
        }
        notifyListeners();

        micThread = new Thread(new Runnable() {
            @Override
            public void run() {
                if (mode == ExteriorAudioPrefs.MIC_MODE_LIVE_PASSTHROUGH) {
                    runLiveMicPassthrough(app, prefs, gen);
                } else {
                    runRecordThenBroadcast(app, prefs, gen);
                }
            }
        }, "ext-mic-megaphone");
        micThread.start();
    }

    public void stopMicBroadcast(Context ctx) {
        Context app = ctx != null ? ctx.getApplicationContext() : appCtx;
        stopMicInternal(app, true);
    }

    private void stopMicInternal(Context app, boolean allowPlayback) {
        if (!micActive.getAndSet(false)) return;
        micRecordingFlag.set(false);
        if (!allowPlayback) {
            megaGen.incrementAndGet();
            AudioTrack t = activeMicTrack;
            if (t != null) {
                try { t.pause(); t.flush(); t.stop(); } catch (Throwable ignored) {}
            }
        }
        notifyListeners();
    }

    private void runRecordThenBroadcast(Context app, ExteriorAudioPrefs prefs, int gen) {
        int minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_48K, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int bufBytes = Math.max(minBuf * 2, 8192);
        AudioRecord rec = null;
        NoiseSuppressor ns = null;
        ByteArrayOutputStream pcmOut = new ByteArrayOutputStream(SAMPLE_RATE_48K * 4);
        int maxBytes = SAMPLE_RATE_48K * 2 * 15; // max 15s
        try {
            rec = new AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE_48K,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufBytes);
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                logEvent(app, "MIC_RECORD init failed");
                finishMegaphone(app, gen);
                return;
            }
            if (NoiseSuppressor.isAvailable()) {
                try {
                    ns = NoiseSuppressor.create(rec.getAudioSessionId());
                    if (ns != null) ns.setEnabled(true);
                } catch (Throwable ignored) {}
            }
            rec.startRecording();
            byte[] chunk = new byte[2048];
            while (micActive.get() && gen == megaGen.get() && pcmOut.size() < maxBytes) {
                int r = rec.read(chunk, 0, chunk.length);
                if (r > 0) pcmOut.write(chunk, 0, r);
            }
        } catch (Throwable t) {
            logEvent(app, "MIC_RECORD error: " + t.getMessage());
        } finally {
            micRecordingFlag.set(false);
            if (ns != null) try { ns.release(); } catch (Throwable ignored) {}
            if (rec != null) {
                try { rec.stop(); } catch (Throwable ignored) {}
                try { rec.release(); } catch (Throwable ignored) {}
            }
        }

        byte[] raw = pcmOut.toByteArray();
        // Require at least ~180ms of recorded audio
        if (gen != megaGen.get() || raw.length < SAMPLE_RATE_48K * 2 / 5) {
            activeDescription = "录音过短已取消";
            finishMegaphone(app, gen);
            return;
        }

        // Peak-normalize & soft-clip boost so outdoor megaphone speech is loud & crisp
        float gain = prefs.getMicGainPct() / 100f;
        byte[] boosted = normalizeAndBoostPcm16(raw, gain);

        activeDescription = "正在向车外播报录制语音...";
        notifyListeners();
        temporarilySuppressOemIfNeeded(app, prefs);
        // Keep 0x294034C2[a=2]=0 (direct full-volume exterior pass-through even while parked at 0 km/h!)
        if (avasGateActive) {
            setAvasGateSync(app, false, "麦克风松手播报(直通)");
        }
        // Prefer MediaPlayer over a temporary 48kHz WAV file (same proven bus6 path as Test #01,
        // avoiding AudioTrack STATE_UNINITIALIZED on MTK bus6); fall back to stereo AudioTrack if needed.
        File wavFile = writeMonoPcm16ToCacheWav(app, boosted, SAMPLE_RATE_48K);
        float megaVol = prefs.getMegaphoneVolumePct() / 100f;
        if (wavFile != null && wavFile.isFile()) {
            playWavFileBlockingForMic(app, wavFile, AudioAttributes.USAGE_ALARM, prefs.getAlarmContentType(), megaVol, gen);
            //noinspection ResultOfMethodCallIgnored
            wavFile.delete();
        } else {
            playPcm16ViaAudioTrack(app, boosted, AudioAttributes.USAGE_ALARM, prefs.getAlarmContentType(), megaVol, gen);
        }
        logEvent(app, "MIC_BROADCAST_DONE bytes=" + boosted.length + " gain=" + prefs.getMicGainPct()
                + "% vol=" + prefs.getMegaphoneVolumePct() + "%");
        finishMegaphone(app, gen);
    }

    private void runLiveMicPassthrough(Context app, ExteriorAudioPrefs prefs, int gen) {
        int minRec = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_48K, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int recBuf = Math.max(minRec * 2, 4096);

        temporarilySuppressOemIfNeeded(app, prefs);
        // Keep 0x294034C2[a=2]=0 so parked live megaphone works at full exterior volume!
        if (avasGateActive) {
            setAvasGateSync(app, false, "麦克风实时直通(直通)");
        }

        AudioRecord rec = null;
        AudioTrack trk = null;
        boolean stereoOut = false;
        AcousticEchoCanceler aec = null;
        NoiseSuppressor ns = null;
        try {
            rec = new AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    SAMPLE_RATE_48K,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    recBuf);
            TrackResult tr = createExteriorStreamAudioTrack(
                    AudioAttributes.USAGE_ALARM, prefs.getAlarmContentType(), 4096);
            trk = tr.track;
            stereoOut = tr.stereo;
            if (rec.getState() != AudioRecord.STATE_INITIALIZED || trk == null
                    || trk.getState() != AudioTrack.STATE_INITIALIZED) {
                logEvent(app, "MIC_LIVE init failed rec=" + (rec != null ? rec.getState() : -1)
                        + " trk=" + (trk != null ? trk.getState() : -1));
                finishMegaphone(app, gen);
                return;
            }
            if (AcousticEchoCanceler.isAvailable()) {
                try {
                    aec = AcousticEchoCanceler.create(rec.getAudioSessionId());
                    if (aec != null) aec.setEnabled(true);
                } catch (Throwable ignored) {}
            }
            if (NoiseSuppressor.isAvailable()) {
                try {
                    ns = NoiseSuppressor.create(rec.getAudioSessionId());
                    if (ns != null) ns.setEnabled(true);
                } catch (Throwable ignored) {}
            }
            activeMicTrack = trk;
            rec.startRecording();
            trk.play();
            short[] sBuf = new short[1024];
            short[] stBuf = stereoOut ? new short[2048] : null;
            while (micActive.get() && gen == megaGen.get()) {
                int read = rec.read(sBuf, 0, sBuf.length);
                if (read > 0) {
                    float megaVol = prefs.getMegaphoneVolumePct() / 100f;
                    float gain = (prefs.getMicGainPct() / 100f) * megaVol;
                    applySoftClipGainInPlace(sBuf, read, gain);
                    try {
                        float trackVol = Math.min(1.0f, megaVol);
                        trk.setVolume(trackVol);
                    } catch (Throwable ignored) {}
                    if (stereoOut && stBuf != null) {
                        for (int i = 0; i < read; i++) {
                            short v = sBuf[i];
                            stBuf[2 * i] = v;
                            stBuf[2 * i + 1] = v;
                        }
                        trk.write(stBuf, 0, read * 2);
                    } else {
                        trk.write(sBuf, 0, read);
                    }
                }
            }
        } catch (Throwable t) {
            logEvent(app, "MIC_LIVE error: " + t.getMessage());
        } finally {
            micRecordingFlag.set(false);
            activeMicTrack = null;
            if (aec != null) try { aec.release(); } catch (Throwable ignored) {}
            if (ns != null) try { ns.release(); } catch (Throwable ignored) {}
            if (rec != null) {
                try { rec.stop(); } catch (Throwable ignored) {}
                try { rec.release(); } catch (Throwable ignored) {}
            }
            if (trk != null) {
                try { trk.pause(); trk.flush(); trk.stop(); } catch (Throwable ignored) {}
                try { trk.release(); } catch (Throwable ignored) {}
            }
            finishMegaphone(app, gen);
        }
    }

    private static final class TrackResult {
        final AudioTrack track;
        final boolean stereo;
        TrackResult(AudioTrack track, boolean stereo) {
            this.track = track;
            this.stereo = stereo;
        }
    }

    /** Creates a MODE_STREAM 48kHz AudioTrack for bus6, trying stereo first (MTK bus6 native format) then mono. */
    private TrackResult createExteriorStreamAudioTrack(int usage, int contentType, int floorBytes) {
        int[] masks = new int[] { AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.CHANNEL_OUT_MONO };
        for (int mask : masks) {
            AudioTrack trk = null;
            try {
                int minB = AudioTrack.getMinBufferSize(SAMPLE_RATE_48K, mask, AudioFormat.ENCODING_PCM_16BIT);
                if (minB <= 0) continue;
                int bufB = Math.max(minB * 2, floorBytes);
                trk = new AudioTrack.Builder()
                        .setAudioAttributes(buildExteriorAttributes(usage, contentType))
                        .setAudioFormat(new AudioFormat.Builder()
                                .setSampleRate(SAMPLE_RATE_48K)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setChannelMask(mask)
                                .build())
                        .setBufferSizeInBytes(bufB)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build();
                if (trk.getState() == AudioTrack.STATE_INITIALIZED) {
                    return new TrackResult(trk, mask == AudioFormat.CHANNEL_OUT_STEREO);
                }
                try { trk.release(); } catch (Throwable ignored) {}
            } catch (Throwable ignored) {
                if (trk != null) {
                    try { trk.release(); } catch (Throwable ignored2) {}
                }
            }
        }
        return new TrackResult(null, false);
    }

    private static File writeMonoPcm16ToCacheWav(Context app, byte[] pcmBytes, int sampleRate) {
        if (app == null || pcmBytes == null || pcmBytes.length == 0) return null;
        File out = new File(app.getCacheDir(), "ext_mic_last.wav");
        FileOutputStream fos = null;
        try {
            int dataLen = pcmBytes.length;
            int riffLen = 36 + dataLen;
            int byteRate = sampleRate * 2;
            byte[] hdr = new byte[44];
            hdr[0] = 'R'; hdr[1] = 'I'; hdr[2] = 'F'; hdr[3] = 'F';
            hdr[4] = (byte) (riffLen & 0xFF); hdr[5] = (byte) ((riffLen >> 8) & 0xFF);
            hdr[6] = (byte) ((riffLen >> 16) & 0xFF); hdr[7] = (byte) ((riffLen >> 24) & 0xFF);
            hdr[8] = 'W'; hdr[9] = 'A'; hdr[10] = 'V'; hdr[11] = 'E';
            hdr[12] = 'f'; hdr[13] = 'm'; hdr[14] = 't'; hdr[15] = ' ';
            hdr[16] = 16; hdr[17] = 0; hdr[18] = 0; hdr[19] = 0; // PCM chunk size
            hdr[20] = 1; hdr[21] = 0; // PCM format
            hdr[22] = 1; hdr[23] = 0; // mono
            hdr[24] = (byte) (sampleRate & 0xFF); hdr[25] = (byte) ((sampleRate >> 8) & 0xFF);
            hdr[26] = (byte) ((sampleRate >> 16) & 0xFF); hdr[27] = (byte) ((sampleRate >> 24) & 0xFF);
            hdr[28] = (byte) (byteRate & 0xFF); hdr[29] = (byte) ((byteRate >> 8) & 0xFF);
            hdr[30] = (byte) ((byteRate >> 16) & 0xFF); hdr[31] = (byte) ((byteRate >> 24) & 0xFF);
            hdr[32] = 2; hdr[33] = 0; // block align
            hdr[34] = 16; hdr[35] = 0; // bits per sample
            hdr[36] = 'd'; hdr[37] = 'a'; hdr[38] = 't'; hdr[39] = 'a';
            hdr[40] = (byte) (dataLen & 0xFF); hdr[41] = (byte) ((dataLen >> 8) & 0xFF);
            hdr[42] = (byte) ((dataLen >> 16) & 0xFF); hdr[43] = (byte) ((dataLen >> 24) & 0xFF);
            fos = new FileOutputStream(out);
            fos.write(hdr);
            fos.write(pcmBytes);
            fos.flush();
            return out;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (fos != null) try { fos.close(); } catch (Throwable ignored) {}
        }
    }

    private void playWavFileBlockingForMic(Context app, File wavFile, int usage, int contentType,
                                           float megaVol, int gen) {
        MediaPlayer mp = null;
        LoudnessEnhancer le = null;
        try {
            mp = new MediaPlayer();
            mp.setAudioAttributes(buildExteriorAttributes(usage, contentType));
            mp.setDataSource(wavFile.getAbsolutePath());
            mp.prepare();
            le = attachEnhancer(mp);
            applyPlayerGain(mp, le, megaVol);
            final CountDownLatch done = new CountDownLatch(1);
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer player) { done.countDown(); }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer player, int what, int extra) {
                    done.countDown();
                    return true;
                }
            });
            synchronized (stateLock) {
                if (gen != megaGen.get()) {
                    releaseEnhancerQuietly(le);
                    stopAndReleasePlayerQuietly(mp);
                    return;
                }
                forceStopAllMediaPlayersLocked();
                trackedPlayers.add(mp);
                megaPlayer = mp;
                megaEnhancer = le;
                megaUsesAvasVol = false;
                mp.start();
            }
            long deadline = System.currentTimeMillis() + Math.max(2000L, mp.getDuration() + 1500L);
            while (System.currentTimeMillis() < deadline && gen == megaGen.get()) {
                if (done.await(80L, TimeUnit.MILLISECONDS)) break;
            }
        } catch (Throwable t) {
            logEvent(app, "MIC_WAV_PLAY error: " + t.getMessage());
        } finally {
            synchronized (stateLock) {
                if (mp != null) {
                    trackedPlayers.remove(mp);
                    if (megaPlayer == mp) {
                        megaPlayer = null;
                        megaEnhancer = null;
                    }
                }
            }
            releaseEnhancerQuietly(le);
            stopAndReleasePlayerQuietly(mp);
        }
    }

    private void playPcm16ViaAudioTrack(Context app, byte[] pcmBytes, int usage, int contentType,
                                        float megaVol, int gen) {
        TrackResult tr = createExteriorStreamAudioTrack(usage, contentType, 8192);
        AudioTrack trk = tr.track;
        if (trk == null || trk.getState() != AudioTrack.STATE_INITIALIZED) {
            logEvent(app, "AUDIOTRACK_PLAY init failed");
            return;
        }
        LoudnessEnhancer le = null;
        try {
            activeMicTrack = trk;
            try { trk.setVolume(Math.min(1.0f, Math.max(0.0f, megaVol))); } catch (Throwable ignored) {}
            if (megaVol > 1.0f) {
                try {
                    int sid = trk.getAudioSessionId();
                    if (sid > 0) {
                        le = new LoudnessEnhancer(sid);
                        le.setTargetGain(Math.round((megaVol - 1.0f) * 1200f));
                        le.setEnabled(true);
                    }
                } catch (Throwable ignored) {}
            }
            trk.play();
            byte[] outBytes = tr.stereo ? monoPcm16ToStereo(pcmBytes) : pcmBytes;
            int off = 0;
            while (off < outBytes.length && gen == megaGen.get()) {
                int len = Math.min(4096, outBytes.length - off);
                int w = trk.write(outBytes, off, len);
                if (w <= 0) break;
                off += w;
            }
            // Allow tail buffer to drain cleanly
            if (gen == megaGen.get()) {
                try { Thread.sleep(220L); } catch (InterruptedException ignored) {}
            }
        } catch (Throwable t) {
            logEvent(app, "AUDIOTRACK_PLAY error: " + t.getMessage());
        } finally {
            activeMicTrack = null;
            releaseEnhancerQuietly(le);
            try { trk.stop(); } catch (Throwable ignored) {}
            try { trk.release(); } catch (Throwable ignored) {}
        }
    }

    private static byte[] monoPcm16ToStereo(byte[] mono) {
        int samples = mono.length / 2;
        byte[] stereo = new byte[samples * 4];
        for (int i = 0; i < samples; i++) {
            byte lo = mono[2 * i];
            byte hi = mono[2 * i + 1];
            stereo[4 * i] = lo;
            stereo[4 * i + 1] = hi;
            stereo[4 * i + 2] = lo;
            stereo[4 * i + 3] = hi;
        }
        return stereo;
    }

    private static byte[] normalizeAndBoostPcm16(byte[] src, float extraGain) {
        int n = src.length / 2;
        if (n <= 0) return src;
        int peak = 1;
        for (int i = 0; i < n; i++) {
            int lo = src[2 * i] & 0xFF;
            int hi = src[2 * i + 1];
            int s = (hi << 8) | lo;
            int a = Math.abs(s);
            if (a > peak) peak = a;
        }
        float normScale = Math.min(4.5f, (26000f / (float) peak)) * Math.max(1.0f, extraGain * 0.7f);
        byte[] dst = new byte[n * 2];
        for (int i = 0; i < n; i++) {
            int lo = src[2 * i] & 0xFF;
            int hi = src[2 * i + 1];
            short raw = (short) ((hi << 8) | lo);
            double x = (raw / 32768.0) * normScale;
            double y = Math.tanh(x) * 30500.0;
            int iv = (int) Math.round(y);
            if (iv > 32767) iv = 32767;
            if (iv < -32768) iv = -32768;
            dst[2 * i] = (byte) (iv & 0xFF);
            dst[2 * i + 1] = (byte) ((iv >> 8) & 0xFF);
        }
        return dst;
    }

    private static void applySoftClipGainInPlace(short[] buf, int count, float gain) {
        for (int i = 0; i < count; i++) {
            double x = (buf[i] / 32768.0) * gain;
            double y = Math.tanh(x) * 30500.0;
            int iv = (int) Math.round(y);
            if (iv > 32767) iv = 32767;
            if (iv < -32768) iv = -32768;
            buf[i] = (short) iv;
        }
    }

    private File synthesizeTextToCacheWav(Context app, String text) {
        File cacheDir = new File(app.getCacheDir(), "ext_tts");
        if (!cacheDir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            cacheDir.mkdirs();
        }
        File out = new File(cacheDir, "tts_" + Integer.toHexString(text.hashCode()) + ".wav");
        if (out.isFile() && out.length() > 128) return out;

        if (localTts == null || !localTtsReady) {
            final CountDownLatch initLatch = new CountDownLatch(1);
            localTts = new TextToSpeech(app, new TextToSpeech.OnInitListener() {
                @Override
                public void onInit(int status) {
                    if (status == TextToSpeech.SUCCESS && localTts != null) {
                        try { localTts.setLanguage(Locale.CHINA); } catch (Throwable ignored) {}
                        localTtsReady = true;
                    }
                    initLatch.countDown();
                }
            });
            try { initLatch.await(3000L, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
        }
        if (!localTtsReady || localTts == null) return null;

        final String uttId = "ext_" + System.currentTimeMillis();
        final CountDownLatch synthLatch = new CountDownLatch(1);
        final AtomicBoolean synthOk = new AtomicBoolean(false);
        localTts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String utteranceId) {}
            @Override public void onDone(String utteranceId) {
                if (uttId.equals(utteranceId)) {
                    synthOk.set(true);
                    synthLatch.countDown();
                }
            }
            @Override @SuppressWarnings("deprecation") public void onError(String utteranceId) {
                if (uttId.equals(utteranceId)) synthLatch.countDown();
            }
        });
        int r = localTts.synthesizeToFile(text, null, out, uttId);
        if (r != TextToSpeech.SUCCESS) return null;
        try { synthLatch.await(6000L, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
        return (synthOk.get() && out.isFile() && out.length() > 128) ? out : null;
    }

    /** Emergency mute: immediately stops mic, megaphone, preview, and AVAS. */
    public void stopAll(Context ctx) {
        final Context app = ctx != null ? ctx.getApplicationContext() : appCtx;
        stopMicInternal(app, false);
        megaGen.incrementAndGet();
        synchronized (stateLock) {
            forceStopAllMediaPlayersLocked();
            currentPriority = PRIO_NONE;
            activeDescription = "已全部静音停止";
        }
        if (app != null) {
            audioExec.execute(new Runnable() {
                @Override
                public void run() {
                    setAvasGateSync(app, false, "一键静音停止");
                    ExteriorAudioPrefs prefs = new ExteriorAudioPrefs(app);
                    if (!prefs.isAvasTakeoverEnabled()) {
                        restoreTempOemIfNeeded(app, prefs);
                    }
                }
            });
        }
        notifyListeners();
    }

    private void temporarilySuppressOemIfNeeded(Context ctx, ExteriorAudioPrefs prefs) {
        if (prefs.isAvasTakeoverEnabled() && prefs.isSuppressOemAvasEnabled()) {
            if (readOemLowSeepKey(ctx) != 0) {
                suppressOemAvasInternal(ctx, "播报防叠音");
            }
            return;
        }
        int cur = readOemLowSeepKey(ctx);
        if (cur != 0) {
            if (cur > 0) prefs.setSavedOemAvasLevel(cur);
            tempOemSuppressed = true;
            suppressOemAvasInternal(ctx, "临时压制原厂音");
        }
    }

    private void restoreTempOemIfNeeded(Context ctx, ExteriorAudioPrefs prefs) {
        if (!tempOemSuppressed) return;
        tempOemSuppressed = false;
        restoreOemAvasInternal(ctx, prefs.getSavedOemAvasLevel(), "临时播报结束恢复原厂");
    }

    public void logEvent(Context ctx, String msg) {
        Context c = ctx != null ? ctx : appCtx;
        if (c == null) return;
        String line = "[EXT_AUDIO] " + msg;
        try {
            CarFullLogCollector.getInstance().appendRawLogLine(c, line);
        } catch (Throwable ignored) {
        }
    }

    public float getLiveSpeedKmh() { return liveSpeedKmh; }
    public int getLiveGear() { return liveGear; }
    public int getLiveEngineStatus() { return liveEngineStatus; }
    public long getMicElapsedMs() { return micRecordingFlag.get() ? Math.max(0L, System.currentTimeMillis() - micStartMs) : 0L; }
}
