package com.qiyuanq05.cube.ai;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Process;

import com.qiyuanq05.cube.ToolboxPrefs;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Ultra-low-latency MCU-interrupt-style voice player for Smart Broadcast.
 * Pre-decodes bundled HD MP3 voice clips (assets/voice_alerts/*.mp3) into 16-bit PCM
 * with leading silence trimmed so any new vehicle event cuts off ongoing playback
 * in <5ms and starts speaking immediately with clean AudioFocus ducking.
 */
public final class InterruptVoicePlayer {

    public static final String ASSET_PREFIX = "voice_alerts/";
    private static final int SILENCE_THRESHOLD_PCM16 = 180;
    private static final int WRITE_CHUNK_BYTES = 1536; // ~32ms @ 24kHz mono 16-bit

    public static final class PcmClip {
        public final byte[] pcm;
        public final int sampleRate;
        public final int channels;

        public PcmClip(byte[] pcm, int sampleRate, int channels) {
            this.pcm = pcm;
            this.sampleRate = sampleRate;
            this.channels = channels;
        }
    }

    private static volatile InterruptVoicePlayer sInstance;

    public static InterruptVoicePlayer getInstance() {
        InterruptVoicePlayer cur = sInstance;
        if (cur == null) {
            synchronized (InterruptVoicePlayer.class) {
                cur = sInstance;
                if (cur == null) {
                    cur = new InterruptVoicePlayer();
                    sInstance = cur;
                }
            }
        }
        return cur;
    }

    private final ConcurrentHashMap<String, PcmClip> pcmCache = new ConcurrentHashMap<String, PcmClip>();
    private final ConcurrentHashMap<String, PcmClip> customFilePcmCache = new ConcurrentHashMap<String, PcmClip>();
    private static final long MAX_CUSTOM_PCM_CACHE_BYTES = 1_500_000L;
    private final AtomicInteger playGen = new AtomicInteger(0);
    private final AtomicBoolean preloading = new AtomicBoolean(false);
    private final AtomicInteger totalToLoad = new AtomicInteger(0);
    private final ExecutorService playExec = Executors.newSingleThreadExecutor();
    private final Object trackLock = new Object();

    private volatile AudioTrack activeTrack;
    private volatile int activeRate = 0;
    private volatile int activeCh = 0;
    private volatile int activeAudioChannel = -1;
    private volatile MediaPlayer fallbackPlayer;
    private volatile AudioFocusRequest focusRequestObj;

    private InterruptVoicePlayer() {}

    /** Pure mapper: Android 9 official AudioAttributes usage for selected broadcast channel. */
    public static int resolveUsageForChannel(int ch) {
        switch (ToolboxPrefs.sanitizeAudioChannel(ch)) {
            case ToolboxPrefs.AUDIO_CH_MEDIA: return AudioAttributes.USAGE_MEDIA;
            case ToolboxPrefs.AUDIO_CH_ASSISTANT: return AudioAttributes.USAGE_ASSISTANT;
            case ToolboxPrefs.AUDIO_CH_NOTIFICATION: return AudioAttributes.USAGE_NOTIFICATION;
            case ToolboxPrefs.AUDIO_CH_ALARM: return AudioAttributes.USAGE_ALARM;
            case ToolboxPrefs.AUDIO_CH_RING: return AudioAttributes.USAGE_NOTIFICATION_RINGTONE;
            case ToolboxPrefs.AUDIO_CH_SYSTEM: return AudioAttributes.USAGE_ASSISTANCE_SONIFICATION;
            default: return AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE;
        }
    }

    /** Pure mapper: Android 9 official AudioAttributes content type for selected broadcast channel. */
    public static int resolveContentTypeForChannel(int ch) {
        int c = ToolboxPrefs.sanitizeAudioChannel(ch);
        if (c == ToolboxPrefs.AUDIO_CH_NOTIFICATION || c == ToolboxPrefs.AUDIO_CH_ALARM
                || c == ToolboxPrefs.AUDIO_CH_RING || c == ToolboxPrefs.AUDIO_CH_SYSTEM) {
            return AudioAttributes.CONTENT_TYPE_SONIFICATION;
        }
        return AudioAttributes.CONTENT_TYPE_SPEECH;
    }

    /** Pure mapper: legacy Android AudioManager.STREAM_* fallback for pre-Oreo AudioFocus. */
    public static int resolveLegacyStreamForChannel(int ch) {
        switch (ToolboxPrefs.sanitizeAudioChannel(ch)) {
            case ToolboxPrefs.AUDIO_CH_NOTIFICATION: return AudioManager.STREAM_NOTIFICATION;
            case ToolboxPrefs.AUDIO_CH_ALARM: return AudioManager.STREAM_ALARM;
            case ToolboxPrefs.AUDIO_CH_RING: return AudioManager.STREAM_RING;
            case ToolboxPrefs.AUDIO_CH_SYSTEM: return AudioManager.STREAM_SYSTEM;
            default: return AudioManager.STREAM_MUSIC;
        }
    }

    private static AudioAttributes buildAttributes(int channel) {
        return new AudioAttributes.Builder()
                .setUsage(resolveUsageForChannel(channel))
                .setContentType(resolveContentTypeForChannel(channel))
                .build();
    }

    /** Pure helper: trims leading/trailing near-silence from 16-bit little-endian mono PCM. */
    public static byte[] trimSilencePcm16(byte[] raw, int sampleRate, int channels) {
        if (raw == null || raw.length < 4) return raw == null ? new byte[0] : raw;
        int frameBytes = Math.max(2, channels * 2);
        int totalFrames = raw.length / frameBytes;
        int first = 0;
        while (first < totalFrames && framePeakAbs(raw, first * frameBytes, frameBytes) < SILENCE_THRESHOLD_PCM16) {
            first++;
        }
        int last = totalFrames - 1;
        while (last > first && framePeakAbs(raw, last * frameBytes, frameBytes) < SILENCE_THRESHOLD_PCM16) {
            last--;
        }
        if (first >= last) return raw;
        int padStart = Math.max(0, first - Math.max(1, sampleRate / 125)); // ~8ms clean lead-in
        int padEnd = Math.min(totalFrames, last + Math.max(1, sampleRate / 40)); // ~25ms clean tail
        int outLen = (padEnd - padStart) * frameBytes;
        if (outLen <= 0 || outLen >= raw.length) return raw;
        byte[] out = new byte[outLen];
        System.arraycopy(raw, padStart * frameBytes, out, 0, outLen);
        return out;
    }

    private static int framePeakAbs(byte[] pcm, int offset, int frameBytes) {
        int peak = 0;
        for (int i = 0; i + 1 < frameBytes; i += 2) {
            int lo = pcm[offset + i] & 0xFF;
            int hi = pcm[offset + i + 1];
            int s = (short) ((hi << 8) | lo);
            int a = s < 0 ? -s : s;
            if (a > peak) peak = a;
        }
        return peak;
    }

    public int getLoadedCount() { return pcmCache.size(); }
    public int getTotalClipCount() { return totalToLoad.get(); }

    public void preloadAllAsync(final Context ctx, final String[] clipIds) {
        if (ctx == null || clipIds == null || clipIds.length == 0) return;
        totalToLoad.set(clipIds.length);
        if (!preloading.compareAndSet(false, true)) return;
        final Context app = ctx.getApplicationContext();
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    for (String id : clipIds) {
                        if (id == null || id.isEmpty() || pcmCache.containsKey(id)) continue;
                        PcmClip clip = decodeAssetMp3ToPcm(app, ASSET_PREFIX + id + ".mp3");
                        if (clip != null && clip.pcm.length > 0) {
                            pcmCache.put(id, clip);
                        }
                    }
                } finally {
                    preloading.set(false);
                }
            }
        }, "catool-voice-preload");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        t.start();
    }

    /**
     * MCU-interrupt-style playback: immediately preempts any ongoing clip in <5ms
     * and plays the requested clip from sample 0 with AudioFocus ducking.
     */
    public void playInterrupt(final Context ctx, final String clipId) {
        if (ctx == null || clipId == null || clipId.isEmpty()) return;
        final Context app = ctx.getApplicationContext();
        final int myGen = playGen.incrementAndGet();
        abortActiveImmediate();

        playExec.execute(new Runnable() {
            @Override
            public void run() {
                if (playGen.get() != myGen) return;
                try { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO); } catch (Throwable ignored) {}
                ToolboxPrefs prefs = new ToolboxPrefs(app);
                int audioCh = prefs.getBroadcastAudioChannel();

                // 1. Check user custom audio bound to this clipId first (from `/sdcard/音效/智能播报/...`)
                String customPath = prefs.getCustomBroadcastClipPath(clipId);
                if (!customPath.isEmpty()) {
                    File cf = new File(customPath);
                    if (cf.isFile() && cf.length() > 128L) {
                        if (cf.length() <= MAX_CUSTOM_PCM_CACHE_BYTES) {
                            String cacheKey = customPath + "@" + cf.lastModified();
                            PcmClip customClip = customFilePcmCache.get(cacheKey);
                            if (customClip == null) {
                                customClip = decodeFileToPcm(cf);
                                if (customClip != null && customClip.pcm.length > 0) {
                                    if (customFilePcmCache.size() >= 32) customFilePcmCache.clear();
                                    customFilePcmCache.put(cacheKey, customClip);
                                }
                            }
                            if (playGen.get() != myGen) return;
                            if (customClip != null && customClip.pcm.length > 0) {
                                playPcmStream(app, customClip, audioCh, myGen);
                                return;
                            }
                        }
                        if (playGen.get() != myGen) return;
                        if (playFallbackLocalFile(app, customPath, audioCh, myGen)) {
                            return;
                        }
                    }
                }

                // 2. Built-in HD voice clip (zero-latency pre-decoded PCM)
                PcmClip clip = pcmCache.get(clipId);
                if (clip == null) {
                    clip = decodeAssetMp3ToPcm(app, ASSET_PREFIX + clipId + ".mp3");
                    if (clip != null && clip.pcm.length > 0) {
                        pcmCache.put(clipId, clip);
                    }
                }
                if (playGen.get() != myGen) return;
                if (clip != null && clip.pcm.length > 0) {
                    playPcmStream(app, clip, audioCh, myGen);
                } else {
                    playFallbackAssetMp3(app, ASSET_PREFIX + clipId + ".mp3", audioCh, myGen);
                }
            }
        });
    }

    public void stopImmediately() {
        playGen.incrementAndGet();
        abortActiveImmediate();
    }

    private void abortActiveImmediate() {
        synchronized (trackLock) {
            AudioTrack tr = activeTrack;
            if (tr != null) {
                try {
                    if (tr.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) {
                        tr.pause();
                    }
                    tr.flush();
                } catch (Throwable ignored) {}
            }
            MediaPlayer mp = fallbackPlayer;
            fallbackPlayer = null;
            if (mp != null) {
                try { mp.stop(); } catch (Throwable ignored) {}
                try { mp.release(); } catch (Throwable ignored) {}
            }
        }
    }

    private void playPcmStream(Context ctx, PcmClip clip, int audioChannel, int myGen) {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        requestDuckFocus(am, audioChannel);
        try {
            AudioTrack track = ensureTrack(clip.sampleRate, clip.channels, audioChannel);
            if (track == null || playGen.get() != myGen) return;
            synchronized (trackLock) {
                if (playGen.get() != myGen) return;
                try {
                    track.flush();
                    track.play();
                } catch (Throwable t) {
                    return;
                }
            }
            byte[] data = clip.pcm;
            int off = 0;
            while (off < data.length) {
                if (playGen.get() != myGen) break;
                int chunk = Math.min(WRITE_CHUNK_BYTES, data.length - off);
                int written = track.write(data, off, chunk);
                if (written <= 0) break;
                off += written;
            }
            if (playGen.get() == myGen) {
                // Brief tail drain (~60ms) so final syllable finishes cleanly before focus release
                try { Thread.sleep(65L); } catch (InterruptedException ignored) {}
            }
        } catch (Throwable ignored) {
        } finally {
            if (playGen.get() == myGen) {
                abandonDuckFocus(am);
            }
        }
    }

    private AudioTrack ensureTrack(int sampleRate, int channels, int audioChannel) {
        int cleanCh = ToolboxPrefs.sanitizeAudioChannel(audioChannel);
        synchronized (trackLock) {
            if (activeTrack != null && activeTrack.getState() == AudioTrack.STATE_INITIALIZED
                    && activeRate == sampleRate && activeCh == channels && activeAudioChannel == cleanCh) {
                return activeTrack;
            }
            if (activeTrack != null) {
                try { activeTrack.release(); } catch (Throwable ignored) {}
                activeTrack = null;
            }
            int chMask = (channels >= 2) ? AudioFormat.CHANNEL_OUT_STEREO : AudioFormat.CHANNEL_OUT_MONO;
            int minBuf = AudioTrack.getMinBufferSize(sampleRate, chMask, AudioFormat.ENCODING_PCM_16BIT);
            int bufSize = Math.max(minBuf, 4096);
            AudioAttributes attrs = buildAttributes(cleanCh);
            AudioFormat fmt = new AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setChannelMask(chMask)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build();
            AudioTrack tr = new AudioTrack(attrs, fmt, bufSize, AudioTrack.MODE_STREAM,
                    AudioManager.AUDIO_SESSION_ID_GENERATE);
            if (tr.getState() != AudioTrack.STATE_INITIALIZED) {
                try { tr.release(); } catch (Throwable ignored) {}
                return null;
            }
            activeTrack = tr;
            activeRate = sampleRate;
            activeCh = channels;
            activeAudioChannel = cleanCh;
            return tr;
        }
    }

    @SuppressWarnings("deprecation")
    private void requestDuckFocus(AudioManager am, int audioChannel) {
        if (am == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AudioFocusRequest req = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                        .setAudioAttributes(buildAttributes(audioChannel))
                        .setWillPauseWhenDucked(false)
                        .build();
                focusRequestObj = req;
                am.requestAudioFocus(req);
            } else {
                am.requestAudioFocus(null, resolveLegacyStreamForChannel(audioChannel),
                        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
            }
        } catch (Throwable ignored) {}
    }

    @SuppressWarnings("deprecation")
    private void abandonDuckFocus(AudioManager am) {
        if (am == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focusRequestObj != null) {
                am.abandonAudioFocusRequest(focusRequestObj);
            } else {
                am.abandonAudioFocus(null);
            }
        } catch (Throwable ignored) {}
    }

    private void playFallbackAssetMp3(Context ctx, String assetPath, int audioChannel, final int myGen) {
        final AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        requestDuckFocus(am, audioChannel);
        AssetFileDescriptor afd = null;
        try {
            afd = ctx.getAssets().openFd(assetPath);
            final MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(buildAttributes(audioChannel));
            mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            mp.prepare();
            synchronized (trackLock) {
                if (playGen.get() != myGen) {
                    mp.release();
                    return;
                }
                fallbackPlayer = mp;
            }
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer p) {
                    synchronized (trackLock) {
                        if (fallbackPlayer == p) fallbackPlayer = null;
                    }
                    try { p.release(); } catch (Throwable ignored) {}
                    if (playGen.get() == myGen) abandonDuckFocus(am);
                }
            });
            mp.start();
        } catch (Throwable ignored) {
            if (playGen.get() == myGen) abandonDuckFocus(am);
        } finally {
            if (afd != null) { try { afd.close(); } catch (Throwable ignored) {} }
        }
    }

    private boolean playFallbackLocalFile(Context ctx, String filePath, int audioChannel, final int myGen) {
        final AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        requestDuckFocus(am, audioChannel);
        try {
            final MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(buildAttributes(audioChannel));
            mp.setDataSource(filePath);
            mp.prepare();
            synchronized (trackLock) {
                if (playGen.get() != myGen) {
                    mp.release();
                    return true;
                }
                fallbackPlayer = mp;
            }
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer p) {
                    synchronized (trackLock) {
                        if (fallbackPlayer == p) fallbackPlayer = null;
                    }
                    try { p.release(); } catch (Throwable ignored) {}
                    if (playGen.get() == myGen) abandonDuckFocus(am);
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer p, int what, int extra) {
                    synchronized (trackLock) {
                        if (fallbackPlayer == p) fallbackPlayer = null;
                    }
                    try { p.release(); } catch (Throwable ignored) {}
                    if (playGen.get() == myGen) abandonDuckFocus(am);
                    return true;
                }
            });
            mp.start();
            return true;
        } catch (Throwable ignored) {
            if (playGen.get() == myGen) abandonDuckFocus(am);
            return false;
        }
    }

    /** Hardware-accelerated custom audio file -> 16-bit PCM decoder for <5ms interrupt playback. */
    private static PcmClip decodeFileToPcm(File file) {
        if (file == null || !file.isFile()) return null;
        MediaExtractor extractor = null;
        MediaCodec codec = null;
        try {
            extractor = new MediaExtractor();
            extractor.setDataSource(file.getAbsolutePath());
            return decodeExtractorToPcm(extractor);
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (extractor != null) { try { extractor.release(); } catch (Throwable ignored) {} }
        }
    }

    /** Hardware-accelerated MP3 -> 16-bit PCM decoder using Android MediaExtractor + MediaCodec. */
    private static PcmClip decodeAssetMp3ToPcm(Context ctx, String assetPath) {
        MediaExtractor extractor = null;
        AssetFileDescriptor afd = null;
        try {
            afd = ctx.getAssets().openFd(assetPath);
            extractor = new MediaExtractor();
            extractor.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            return decodeExtractorToPcm(extractor);
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (extractor != null) { try { extractor.release(); } catch (Throwable ignored) {} }
            if (afd != null) { try { afd.close(); } catch (Throwable ignored) {} }
        }
    }

    private static PcmClip decodeExtractorToPcm(MediaExtractor extractor) {
        MediaCodec codec = null;
        try {
            int trackIdx = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat f = extractor.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    trackIdx = i;
                    fmt = f;
                    break;
                }
            }
            if (trackIdx < 0 || fmt == null) return null;
            extractor.selectTrack(trackIdx);
            int sampleRate = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 24000;
            int channels = fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;

            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            codec.configure(fmt, null, null, 0);
            codec.start();

            ByteArrayOutputStream out = new ByteArrayOutputStream(65536);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inDone = false;
            boolean outDone = false;
            final int maxPcmBytes = 3 * 1024 * 1024; // cap ~30s mono 24kHz PCM to protect RAM
            while (!outDone) {
                if (!inDone) {
                    int inIdx = codec.dequeueInputBuffer(5000L);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = codec.getInputBuffer(inIdx);
                        int n = (inBuf != null) ? extractor.readSampleData(inBuf, 0) : -1;
                        if (n < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inDone = true;
                        } else {
                            codec.queueInputBuffer(inIdx, 0, n, extractor.getSampleTime(), 0);
                            extractor.advance();
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(info, 5000L);
                if (outIdx >= 0) {
                    ByteBuffer outBuf = codec.getOutputBuffer(outIdx);
                    if (outBuf != null && info.size > 0) {
                        if (out.size() + info.size > maxPcmBytes) {
                            codec.releaseOutputBuffer(outIdx, false);
                            return null; // Too long for PCM cache; caller falls back to MediaPlayer
                        }
                        byte[] tmp = new byte[info.size];
                        outBuf.position(info.offset);
                        outBuf.get(tmp);
                        out.write(tmp);
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outDone = true;
                    }
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = codec.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    }
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    }
                }
            }
            byte[] trimmed = trimSilencePcm16(out.toByteArray(), sampleRate, channels);
            return new PcmClip(trimmed, sampleRate, channels);
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (codec != null) {
                try { codec.stop(); } catch (Throwable ignored) {}
                try { codec.release(); } catch (Throwable ignored) {}
            }
        }
    }
}
