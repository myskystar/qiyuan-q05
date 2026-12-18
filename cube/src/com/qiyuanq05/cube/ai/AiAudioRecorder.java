package com.qiyuanq05.cube.ai;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Low-latency car microphone recorder with on-device energy VAD.
 * Targets Q05 headunit voice mic: AudioSource.VOICE_RECOGNITION (6), 16kHz 16-bit mono PCM -> WAV.
 */
public final class AiAudioRecorder {

    public static final int SAMPLE_RATE = 16000;
    public static final int CHANNELS = 1;
    public static final int BITS_PER_SAMPLE = 16;

    private static final long MAX_RECORD_MS = 12_000L;
    private static final long NO_SPEECH_TIMEOUT_MS = 5_000L;
    private static final long SILENCE_END_MS = 1_300L;
    private static final long MIN_SPEECH_MS = 280L;

    public interface RecordCallback {
        void onAudioLevel(float normalizedLevel);
        void onFinished(byte[] wavBytes, long durationMs, boolean speechDetected);
        void onError(String error);
    }

    private final AtomicBoolean recording = new AtomicBoolean(false);
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private Thread workerThread;

    public boolean isRecording() {
        return recording.get();
    }

    public void stopAndCommit() {
        recording.set(false);
    }

    public void cancel() {
        cancelled.set(true);
        recording.set(false);
    }

    public synchronized boolean start(final RecordCallback callback) {
        if (recording.get()) {
            return false;
        }
        cancelled.set(false);
        recording.set(true);

        workerThread = new Thread(new Runnable() {
            @Override
            public void run() {
                runCaptureLoop(callback);
            }
        }, "QiyuanAiRecorder");
        workerThread.start();
        return true;
    }

    private void runCaptureLoop(RecordCallback callback) {
        AudioRecord recorder = null;
        try {
            int minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) {
                minBuf = SAMPLE_RATE * 2 / 5;
            }
            int bufSize = Math.max(minBuf * 2, 6400);

            recorder = openBestAudioRecord(bufSize);
            if (recorder == null || recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                recording.set(false);
                if (callback != null) {
                    callback.onError("无法初始化车机麦克风（请检查录音权限或确认原车语音未占用麦）");
                }
                return;
            }

            recorder.startRecording();
            ByteArrayOutputStream pcmOut = new ByteArrayOutputStream(SAMPLE_RATE * 2 * 4);
            short[] frame = new short[1600]; // 100ms chunks at 16kHz
            byte[] frameBytes = new byte[frame.length * 2];

            long startMs = System.currentTimeMillis();
            long firstSpeechMs = 0L;
            long lastSpeechMs = 0L;
            boolean speechDetected = false;

            // Adaptive noise floor calibration from first 300ms (cabin road noise varies with speed)
            double noiseFloorRms = 260.0;
            int calibFrames = 0;
            double calibSum = 0.0;

            while (recording.get()) {
                int read = recorder.read(frame, 0, frame.length);
                if (read < 0) {
                    break;
                }
                if (read == 0) {
                    continue;
                }

                for (int i = 0; i < read; i++) {
                    short s = frame[i];
                    frameBytes[i * 2] = (byte) (s & 0xFF);
                    frameBytes[i * 2 + 1] = (byte) ((s >> 8) & 0xFF);
                }
                pcmOut.write(frameBytes, 0, read * 2);

                double rms = computeRms(frame, read);
                long now = System.currentTimeMillis();
                long elapsed = now - startMs;

                if (calibFrames < 3) {
                    calibSum += rms;
                    calibFrames++;
                    noiseFloorRms = Math.max(180.0, Math.min(1800.0, calibSum / calibFrames));
                }

                double speechThreshold = Math.max(360.0, noiseFloorRms * 2.15);
                if (rms >= speechThreshold) {
                    if (!speechDetected) {
                        speechDetected = true;
                        firstSpeechMs = now;
                    }
                    lastSpeechMs = now;
                } else if (!speechDetected) {
                    // Gently track road noise before user starts speaking
                    noiseFloorRms = noiseFloorRms * 0.85 + Math.max(150.0, rms) * 0.15;
                }

                if (callback != null) {
                    float norm = (float) Math.min(1.0, Math.max(0.0, (rms - noiseFloorRms * 0.6) / 3000.0));
                    callback.onAudioLevel(norm);
                }

                if (elapsed >= MAX_RECORD_MS) {
                    break;
                }
                if (speechDetected) {
                    if ((now - firstSpeechMs) >= MIN_SPEECH_MS && (now - lastSpeechMs) >= SILENCE_END_MS) {
                        break;
                    }
                } else if (elapsed >= NO_SPEECH_TIMEOUT_MS) {
                    break;
                }
            }

            try {
                recorder.stop();
            } catch (Throwable ignored) {
            }

            long totalMs = System.currentTimeMillis() - startMs;
            recording.set(false);
            if (cancelled.get()) {
                return;
            }

            byte[] pcm = pcmOut.toByteArray();
            if (pcm.length < 3200) {
                if (callback != null) {
                    callback.onError("录音时间过短，未采集到有效语音");
                }
                return;
            }
            byte[] wav = encodePcm16ToWav(pcm, SAMPLE_RATE, CHANNELS);
            if (callback != null) {
                callback.onFinished(wav, totalMs, speechDetected);
            }
        } catch (SecurityException se) {
            recording.set(false);
            if (callback != null && !cancelled.get()) {
                callback.onError("缺少录音权限(RECORD_AUDIO)，请先在启源魔方或启源助手中授权");
            }
        } catch (Throwable t) {
            recording.set(false);
            if (callback != null && !cancelled.get()) {
                callback.onError("录音异常: " + t.getMessage());
            }
        } finally {
            if (recorder != null) {
                try {
                    recorder.release();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private AudioRecord openBestAudioRecord(int bufSize) {
        int[] sources = new int[] {
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.DEFAULT
        };
        for (int src : sources) {
            AudioRecord candidate = null;
            try {
                candidate = new AudioRecord(
                        src,
                        SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufSize);
                if (candidate.getState() == AudioRecord.STATE_INITIALIZED) {
                    return candidate;
                }
                candidate.release();
            } catch (Throwable ignored) {
                if (candidate != null) {
                    try {
                        candidate.release();
                    } catch (Throwable ignored2) {
                    }
                }
            }
        }
        return null;
    }

    public static double computeRms(short[] samples, int count) {
        if (samples == null || count <= 0) return 0.0;
        int n = Math.min(count, samples.length);
        double sumSq = 0.0;
        for (int i = 0; i < n; i++) {
            double v = samples[i];
            sumSq += v * v;
        }
        return Math.sqrt(sumSq / n);
    }

    public static byte[] encodePcm16ToWav(byte[] pcmData, int sampleRate, int channels) {
        int dataLen = pcmData == null ? 0 : pcmData.length;
        int byteRate = sampleRate * channels * 2;
        int blockAlign = channels * 2;
        int chunkSize = 36 + dataLen;
        byte[] wav = new byte[44 + dataLen];

        // RIFF header
        wav[0] = 'R'; wav[1] = 'I'; wav[2] = 'F'; wav[3] = 'F';
        writeLeInt(wav, 4, chunkSize);
        wav[8] = 'W'; wav[9] = 'A'; wav[10] = 'V'; wav[11] = 'E';
        // fmt subchunk
        wav[12] = 'f'; wav[13] = 'm'; wav[14] = 't'; wav[15] = ' ';
        writeLeInt(wav, 16, 16);
        writeLeShort(wav, 20, 1); // PCM
        writeLeShort(wav, 22, channels);
        writeLeInt(wav, 24, sampleRate);
        writeLeInt(wav, 28, byteRate);
        writeLeShort(wav, 32, blockAlign);
        writeLeShort(wav, 34, BITS_PER_SAMPLE);
        // data subchunk
        wav[36] = 'd'; wav[37] = 'a'; wav[38] = 't'; wav[39] = 'a';
        writeLeInt(wav, 40, dataLen);
        if (dataLen > 0) {
            System.arraycopy(pcmData, 0, wav, 44, dataLen);
        }
        return wav;
    }

    private static void writeLeInt(byte[] out, int offset, int v) {
        out[offset] = (byte) (v & 0xFF);
        out[offset + 1] = (byte) ((v >> 8) & 0xFF);
        out[offset + 2] = (byte) ((v >> 16) & 0xFF);
        out[offset + 3] = (byte) ((v >> 24) & 0xFF);
    }

    private static void writeLeShort(byte[] out, int offset, int v) {
        out[offset] = (byte) (v & 0xFF);
        out[offset + 1] = (byte) ((v >> 8) & 0xFF);
    }
}
