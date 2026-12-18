package com.qiyuanq05.cube.ai;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.PowerManager;

import com.qiyuanq05.cube.ToolboxPrefs;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Pure-Java custom wake-word listener engineered to coexist seamlessly with the steering-wheel Voice Key.
 *
 * Design:
 *   1. On-device Layer 1 (zero network): Continuous low-overhead 16kHz AudioRecord with adaptive road-noise
 *      floor tracking + speech-band energy/ZCR gate. Automatically suspends during phone calls, screen off,
 *      own TTS playback, or steering-wheel button takeover.
 *   2. Verification Layer 2: Short speech bursts (0.35s..2.8s) are sent as tiny WAV (~30-55KB) to the
 *      configured ASR endpoint and verified against user's custom wake words via WakeWordMatcher.
 *   3. Button Priority Guarantee: pauseForPriority() immediately stops and releases AudioRecord within
 *      <=120ms so steering-wheel Voice Key (KEYCODE_VOICE_ASSIST 231) NEVER suffers mic contention.
 */
public final class AiWakeWordEngine {

    public interface WakeCallback {
        void onWakeWordDetected(String wakeWord, String trailingCommand);
    }

    private static final int SAMPLE_RATE = AiAudioRecorder.SAMPLE_RATE;
    private static final int FRAME_SAMPLES = 1280; // 80ms frame at 16kHz (fast release <=80ms)
    private static final long MIN_UTTERANCE_MS = 320L;
    private static final long MAX_UTTERANCE_MS = 2_900L;
    private static final long END_SILENCE_MS = 480L;
    private static final long VERIFY_COOLDOWN_MS = 1_500L;
    private static final int PRE_ROLL_FRAMES = 4; // ~320ms pre-roll before trigger

    private final Context appContext;
    private final ToolboxPrefs prefs;
    private final WakeCallback callback;
    private final ExecutorService verifyExec = Executors.newSingleThreadExecutor();

    private final Object stateLock = new Object();
    private final AtomicBoolean desiredEnabled = new AtomicBoolean(false);
    private final AtomicInteger priorityPauseCount = new AtomicInteger(0);
    private final AtomicBoolean screenInteractive = new AtomicBoolean(true);
    private final AtomicBoolean verifyInFlight = new AtomicBoolean(false);
    private volatile boolean loopActive = false;
    private volatile long lastVerifyAtMs = 0L;
    private volatile String statusText = "未启动";

    private Thread listenerThread;
    private AudioRecord activeAudioRecord;

    public AiWakeWordEngine(Context context, ToolboxPrefs prefs, WakeCallback callback) {
        this.appContext = context.getApplicationContext();
        this.prefs = prefs;
        this.callback = callback;
        refreshScreenState();
    }

    public String getStatusText() {
        return statusText;
    }

    public boolean isActivelyListening() {
        return loopActive && priorityPauseCount.get() == 0;
    }

    public void syncState() {
        boolean shouldRun = prefs.isAiEnabled()
                && prefs.isWakeWordEnabled()
                && !prefs.getDeepSeekApiKey().isEmpty()
                && hasMicPermission();
        desiredEnabled.set(shouldRun);
        if (!shouldRun) {
            if (!prefs.isWakeWordEnabled()) statusText = "已关闭";
            else if (prefs.getDeepSeekApiKey().isEmpty()) statusText = "未配置 DeepSeek 密钥";
            else if (!hasMicPermission()) statusText = "未授予录音权限";
            else statusText = "已暂停";
            stopLoopAndJoin(140L);
            return;
        }
        evaluateRunState();
    }

    /**
     * Immediately yields the microphone to steering-wheel Voice Key / TTS / manual voice input.
     * Waits up to 120ms for AudioRecord.release() so mic handoff has zero contention.
     */
    public void pauseForPriority() {
        priorityPauseCount.incrementAndGet();
        stopLoopAndJoin(120L);
        statusText = "音频占用暂停";
    }

    public void resumeFromPriority() {
        int remaining = priorityPauseCount.decrementAndGet();
        if (remaining < 0) {
            priorityPauseCount.set(0);
            remaining = 0;
        }
        if (remaining == 0) {
            evaluateRunState();
        }
    }

    public void onScreenStateChanged(boolean interactive) {
        screenInteractive.set(interactive);
        if (!interactive) {
            stopLoopAndJoin(140L);
            statusText = "休眠暂停";
        } else {
            evaluateRunState();
        }
    }

    public void shutdown() {
        desiredEnabled.set(false);
        stopLoopAndJoin(200L);
        statusText = "已停止";
    }

    private void evaluateRunState() {
        synchronized (stateLock) {
            if (!desiredEnabled.get() || priorityPauseCount.get() > 0 || !screenInteractive.get()) {
                return;
            }
            if (loopActive) {
                return;
            }
            loopActive = true;
            listenerThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    runWakeListenLoop();
                }
            }, "QiyuanWakeWord");
            listenerThread.start();
        }
    }

    private void stopLoopAndJoin(long maxWaitMs) {
        Thread toJoin;
        AudioRecord arToStop;
        synchronized (stateLock) {
            loopActive = false;
            toJoin = listenerThread;
            arToStop = activeAudioRecord;
        }
        if (arToStop != null) {
            try {
                arToStop.stop();
            } catch (Throwable ignored) {
            }
        }
        if (toJoin != null && toJoin != Thread.currentThread()) {
            try {
                toJoin.join(maxWaitMs);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void runWakeListenLoop() {
        AudioRecord rec = null;
        try {
            if (isPhoneCallActive()) {
                statusText = "通话避让中";
                sleepQuiet(1_200L);
                return;
            }
            int minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            int bufSize = Math.max(minBuf * 2, FRAME_SAMPLES * 4);
            rec = openAudioRecord(bufSize);
            if (rec == null || rec.getState() != AudioRecord.STATE_INITIALIZED) {
                statusText = "麦克风占用(稍后重试)";
                sleepQuiet(2_000L);
                return;
            }
            synchronized (stateLock) {
                activeAudioRecord = rec;
            }
            rec.startRecording();
            statusText = "唤醒词待命中";

            short[] frame = new short[FRAME_SAMPLES];
            byte[][] preRoll = new byte[PRE_ROLL_FRAMES][];
            int preRollIdx = 0;
            int preRollCount = 0;

            ByteArrayOutputStream speechBuf = null;
            boolean inSpeech = false;
            long speechStartMs = 0L;
            long lastSpeechMs = 0L;
            double noiseFloor = 280.0;
            int idleFrames = 0;

            while (loopActive && desiredEnabled.get() && priorityPauseCount.get() == 0 && screenInteractive.get()) {
                int read = rec.read(frame, 0, frame.length);
                if (read <= 0) {
                    if (read < 0) break;
                    continue;
                }
                if (isPhoneCallActive()) {
                    statusText = "通话避让中";
                    break;
                }

                byte[] frameBytes = shortsToLittleEndian(frame, read);
                double rms = AiAudioRecorder.computeRms(frame, read);
                double zcr = computeZeroCrossingRate(frame, read);
                long now = System.currentTimeMillis();

                // Sensitivity multiplier: LOW(1)=3.2x, MEDIUM(2)=2.45x, HIGH(3)=1.95x
                int sens = prefs.getWakeSensitivity();
                double mult = (sens == ToolboxPrefs.WAKE_SENSITIVITY_LOW) ? 3.2
                        : (sens == ToolboxPrefs.WAKE_SENSITIVITY_HIGH ? 1.95 : 2.45);
                double minFloor = (sens == ToolboxPrefs.WAKE_SENSITIVITY_LOW) ? 580.0
                        : (sens == ToolboxPrefs.WAKE_SENSITIVITY_HIGH ? 320.0 : 440.0);
                double thresh = Math.max(minFloor, noiseFloor * mult);
                // Human speech typically has ZCR between 0.02 and 0.42 (filters pure low-freq road rumble & hiss)
                boolean isVoiceLike = rms >= thresh && zcr >= 0.015 && zcr <= 0.48;

                if (!inSpeech) {
                    preRoll[preRollIdx] = frameBytes;
                    preRollIdx = (preRollIdx + 1) % PRE_ROLL_FRAMES;
                    if (preRollCount < PRE_ROLL_FRAMES) preRollCount++;

                    if (isVoiceLike) {
                        inSpeech = true;
                        speechStartMs = now;
                        lastSpeechMs = now;
                        speechBuf = new ByteArrayOutputStream(SAMPLE_RATE * 2 * 3);
                        int startSlot = (preRollIdx - preRollCount + PRE_ROLL_FRAMES) % PRE_ROLL_FRAMES;
                        for (int k = 0; k < preRollCount; k++) {
                            byte[] b = preRoll[(startSlot + k) % PRE_ROLL_FRAMES];
                            if (b != null) speechBuf.write(b, 0, b.length);
                        }
                    } else {
                        idleFrames++;
                        double clampedRms = Math.max(160.0, Math.min(2200.0, rms));
                        noiseFloor = (idleFrames < 5)
                                ? (noiseFloor * 0.6 + clampedRms * 0.4)
                                : (noiseFloor * 0.92 + clampedRms * 0.08);
                    }
                } else {
                    speechBuf.write(frameBytes, 0, frameBytes.length);
                    if (rms >= thresh * 0.72) {
                        lastSpeechMs = now;
                    }
                    long dur = now - speechStartMs;
                    boolean silenceDone = (now - lastSpeechMs) >= END_SILENCE_MS;
                    if (silenceDone || dur >= MAX_UTTERANCE_MS) {
                        byte[] pcm = speechBuf.toByteArray();
                        inSpeech = false;
                        speechBuf = null;
                        preRollCount = 0;
                        if (dur >= MIN_UTTERANCE_MS && pcm.length >= 6400) {
                            submitWakeVerifyAsync(pcm);
                        }
                    }
                }
            }
        } catch (SecurityException se) {
            statusText = "缺录音权限";
            desiredEnabled.set(false);
        } catch (Throwable ignored) {
            statusText = "监听异常(待重试)";
        } finally {
            synchronized (stateLock) {
                activeAudioRecord = null;
                loopActive = false;
            }
            if (rec != null) {
                try {
                    rec.stop();
                } catch (Throwable ignored) {
                }
                try {
                    rec.release();
                } catch (Throwable ignored) {
                }
            }
            // Auto-recover cleanly if exited due to transient phone call or temporary mic handoff
            if (desiredEnabled.get() && priorityPauseCount.get() == 0 && screenInteractive.get()) {
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        sleepQuiet(2_500L);
                        evaluateRunState();
                    }
                }, "QiyuanWakeRetry").start();
            }
        }
    }

    private void submitWakeVerifyAsync(final byte[] pcm) {
        long now = System.currentTimeMillis();
        if (now - lastVerifyAtMs < VERIFY_COOLDOWN_MS) return;
        if (!verifyInFlight.compareAndSet(false, true)) return;
        lastVerifyAtMs = now;

        verifyExec.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!desiredEnabled.get() || priorityPauseCount.get() > 0) return;
                    String dsKey = prefs.getDeepSeekApiKey();
                    if (dsKey.isEmpty()) return;

                    byte[] wav = AiAudioRecorder.encodePcm16ToWav(pcm, SAMPLE_RATE, 1);
                    AiAsrClient.AsrResult res = AiAsrClient.transcribeWav(dsKey, wav);
                    if (!res.ok || res.text == null || res.text.trim().isEmpty()) return;
                    if (!desiredEnabled.get() || priorityPauseCount.get() > 0) return;

                    WakeWordMatcher.MatchResult m = WakeWordMatcher.match(res.text, prefs.getWakeWords());
                    if (m.matched && callback != null) {
                        callback.onWakeWordDetected(m.matchedWakeWord, m.trailingCommand);
                    }
                } catch (Throwable ignored) {
                } finally {
                    verifyInFlight.set(false);
                }
            }
        });
    }

    private AudioRecord openAudioRecord(int bufSize) {
        int[] sources = new int[] {
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.DEFAULT
        };
        for (int src : sources) {
            AudioRecord ar = null;
            try {
                ar = new AudioRecord(src, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
                if (ar.getState() == AudioRecord.STATE_INITIALIZED) return ar;
                ar.release();
            } catch (Throwable ignored) {
                if (ar != null) {
                    try { ar.release(); } catch (Throwable ignored2) {}
                }
            }
        }
        return null;
    }

    private boolean isPhoneCallActive() {
        try {
            AudioManager am = (AudioManager) appContext.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return false;
            int mode = am.getMode();
            return mode == AudioManager.MODE_RINGTONE
                    || mode == AudioManager.MODE_IN_CALL
                    || mode == AudioManager.MODE_IN_COMMUNICATION;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean hasMicPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        try {
            return appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void refreshScreenState() {
        try {
            PowerManager pm = (PowerManager) appContext.getSystemService(Context.POWER_SERVICE);
            if (pm != null) screenInteractive.set(pm.isInteractive());
        } catch (Throwable ignored) {
        }
    }

    private static byte[] shortsToLittleEndian(short[] frame, int count) {
        byte[] out = new byte[count * 2];
        for (int i = 0; i < count; i++) {
            short s = frame[i];
            out[i * 2] = (byte) (s & 0xFF);
            out[i * 2 + 1] = (byte) ((s >> 8) & 0xFF);
        }
        return out;
    }

    static double computeZeroCrossingRate(short[] samples, int count) {
        if (samples == null || count <= 1) return 0.0;
        int n = Math.min(count, samples.length);
        int crossings = 0;
        for (int i = 1; i < n; i++) {
            if ((samples[i - 1] >= 0 && samples[i] < 0) || (samples[i - 1] < 0 && samples[i] >= 0)) {
                crossings++;
            }
        }
        return (double) crossings / (n - 1);
    }

    private static void sleepQuiet(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }
}
