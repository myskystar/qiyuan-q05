package com.qiyuanq05.cube.ai;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import com.qiyuanq05.cube.ToolboxPrefs;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Automotive TTS & tone feedback manager with proper transient audio focus ducking.
 * Unified single-key DeepSeek architecture:
 *   1. Official DeepSeek TTS (POST https://api.deepseek.com/v1/tools/tts, voice_id: stella / tide)
 *   2. Automatic offline fallback to installed Android TextToSpeech
 *   3. Crisp ToneGenerator earcons (start listening / action done / error)
 */
public final class AiVoiceSpeaker {

    public static final String OFFICIAL_TTS_URL = "https://api.deepseek.com/v1/tools/tts";

    public interface SpeakingListener {
        void onSpeakingStateChanged(boolean speaking);
    }

    private final Context appContext;
    private final AudioManager audioManager;
    private final AtomicInteger speakGen = new AtomicInteger(0);
    private TextToSpeech tts;
    private volatile boolean ttsReady = false;
    private MediaPlayer activePlayer;
    private Object focusRequestObj;
    private volatile SpeakingListener speakingListener;
    private volatile boolean isSpeakingNow = false;

    public void setSpeakingListener(SpeakingListener listener) {
        this.speakingListener = listener;
    }

    private void notifySpeaking(boolean speaking) {
        if (isSpeakingNow != speaking) {
            isSpeakingNow = speaking;
            SpeakingListener l = speakingListener;
            if (l != null) {
                try {
                    l.onSpeakingStateChanged(speaking);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public AiVoiceSpeaker(Context context) {
        this.appContext = context.getApplicationContext();
        this.audioManager = (AudioManager) appContext.getSystemService(Context.AUDIO_SERVICE);
        initAndroidTts();
    }

    private void initAndroidTts() {
        try {
            tts = new TextToSpeech(appContext, new TextToSpeech.OnInitListener() {
                @Override
                public void onInit(int status) {
                    if (status == TextToSpeech.SUCCESS && tts != null) {
                        try {
                            int langRes = tts.setLanguage(Locale.CHINA);
                            if (langRes != TextToSpeech.LANG_MISSING_DATA && langRes != TextToSpeech.LANG_NOT_SUPPORTED) {
                                tts.setSpeechRate(1.12f);
                                ttsReady = true;
                            } else {
                                // Still usable if engine defaults to Chinese
                                ttsReady = true;
                            }
                            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                                @Override
                                public void onStart(String utteranceId) {
                                    notifySpeaking(true);
                                }

                                @Override
                                public void onDone(String utteranceId) {
                                    notifySpeaking(false);
                                    abandonAudioFocus();
                                }

                                @Override
                                @SuppressWarnings("deprecation")
                                public void onError(String utteranceId) {
                                    notifySpeaking(false);
                                    abandonAudioFocus();
                                }
                            });
                        } catch (Throwable ignored) {
                            ttsReady = false;
                        }
                    }
                }
            });
        } catch (Throwable ignored) {
            ttsReady = false;
        }
    }

    public boolean isLocalTtsReady() {
        return ttsReady && tts != null;
    }

    public void playCue(int toneType, int durationMs) {
        ToneGenerator tg = null;
        try {
            tg = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75);
            tg.startTone(toneType, durationMs);
            final ToneGenerator toRelease = tg;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Thread.sleep(durationMs + 80L);
                    } catch (InterruptedException ignored) {
                    }
                    try {
                        toRelease.release();
                    } catch (Throwable ignored) {
                    }
                }
            }, "AiCueRelease").start();
            tg = null;
        } catch (Throwable ignored) {
            if (tg != null) {
                try {
                    tg.release();
                } catch (Throwable ignored2) {
                }
            }
        }
    }

    public void playListenStartCue() {
        playCue(ToneGenerator.TONE_PROP_BEEP, 110);
    }

    public void playSuccessCue() {
        playCue(ToneGenerator.TONE_PROP_ACK, 120);
    }

    public void playErrorCue() {
        playCue(ToneGenerator.TONE_PROP_NACK, 160);
    }

    public void speakAsync(final String text, final ToolboxPrefs prefs) {
        if (text == null || text.trim().isEmpty()) return;
        final String mode = prefs != null ? prefs.getTtsMode() : ToolboxPrefs.TTS_MODE_DEEPSEEK;
        if (ToolboxPrefs.TTS_MODE_HUD_ONLY.equals(mode)) {
            playSuccessCue();
            return;
        }

        final String clean = text.trim();
        final int myGen = speakGen.incrementAndGet();

        // Priority 1: Official DeepSeek TTS (unified single DeepSeek API Key)
        if (ToolboxPrefs.TTS_MODE_DEEPSEEK.equals(mode) && prefs != null) {
            final String dsKey = prefs.getDeepSeekApiKey();
            if (!dsKey.isEmpty()) {
                final String voiceId = prefs.getDeepSeekTtsVoice();
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        if (speakGen.get() != myGen) return;
                        if (!speakViaDeepSeekTts(dsKey, voiceId, clean, myGen)) {
                            if (speakGen.get() == myGen) {
                                speakViaLocalOrCue(clean);
                            }
                        }
                    }
                }, "DeepSeekOfficialTts").start();
                return;
            }
        }

        // Priority 2 / Local mode / Offline fallback: Local Android TTS or earcon cue
        speakViaLocalOrCue(clean);
    }

    private void speakViaLocalOrCue(String clean) {
        if (ttsReady && tts != null) {
            requestAudioFocus();
            try {
                Bundle params = new Bundle();
                params.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC);
                tts.speak(clean, TextToSpeech.QUEUE_FLUSH, params, "ai_" + UUID.randomUUID().toString());
                return;
            } catch (Throwable ignored) {
                abandonAudioFocus();
            }
        }
        playSuccessCue();
    }

    private boolean speakViaDeepSeekTts(String deepSeekApiKey, String voiceId, String text, int myGen) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(OFFICIAL_TTS_URL);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(6_000);
            conn.setReadTimeout(12_000);
            conn.setDoOutput(true);
            conn.setDoInput(true);
            conn.setUseCaches(false);
            conn.setRequestProperty("Authorization", "Bearer " + deepSeekApiKey);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");

            JSONObject body = new JSONObject();
            body.put("text", text);
            body.put("voice_id", (voiceId == null || voiceId.isEmpty()) ? ToolboxPrefs.DEEPSEEK_TTS_VOICE_STELLA : voiceId);
            body.put("format", "wav");
            body.put("filter_markdown", true);
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
                os.flush();
            }

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                return false;
            }

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try (InputStream is = conn.getInputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) > 0) {
                    if (speakGen.get() != myGen) return true;
                    baos.write(buf, 0, n);
                }
            }
            if (speakGen.get() != myGen) return true;
            byte[] audioBytes = baos.toByteArray();
            if (audioBytes.length < 256) {
                return false;
            }

            File outFile = new File(appContext.getCacheDir(), "ai_tts_reply.wav");
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                fos.write(audioBytes);
            }
            if (speakGen.get() != myGen) return true;
            playMediaFile(outFile);
            return true;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private synchronized void playMediaFile(File file) {
        stopMediaPlayerLocked();
        requestAudioFocus();
        try {
            MediaPlayer mp = new MediaPlayer();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                mp.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build());
            } else {
                @SuppressWarnings("deprecation")
                int stream = AudioManager.STREAM_MUSIC;
                mp.setAudioStreamType(stream);
            }
            mp.setDataSource(file.getAbsolutePath());
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer m) {
                    stopMediaPlayerLocked();
                    notifySpeaking(false);
                    abandonAudioFocus();
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer m, int what, int extra) {
                    stopMediaPlayerLocked();
                    notifySpeaking(false);
                    abandonAudioFocus();
                    return true;
                }
            });
            mp.prepare();
            notifySpeaking(true);
            mp.start();
            activePlayer = mp;
        } catch (Throwable ignored) {
            stopMediaPlayerLocked();
            notifySpeaking(false);
            abandonAudioFocus();
        }
    }

    public synchronized void stopSpeaking() {
        speakGen.incrementAndGet();
        try {
            if (tts != null) {
                tts.stop();
            }
        } catch (Throwable ignored) {
        }
        stopMediaPlayerLocked();
        notifySpeaking(false);
        abandonAudioFocus();
    }

    private synchronized void stopMediaPlayerLocked() {
        if (activePlayer != null) {
            try {
                if (activePlayer.isPlaying()) {
                    activePlayer.stop();
                }
            } catch (Throwable ignored) {
            }
            try {
                activePlayer.release();
            } catch (Throwable ignored) {
            }
            activePlayer = null;
        }
    }

    public synchronized void shutdown() {
        stopSpeaking();
        if (tts != null) {
            try {
                tts.shutdown();
            } catch (Throwable ignored) {
            }
            tts = null;
            ttsReady = false;
        }
    }

    private void requestAudioFocus() {
        if (audioManager == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build();
                AudioFocusRequest req = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                        .setAudioAttributes(attrs)
                        .setWillPauseWhenDucked(false)
                        .build();
                focusRequestObj = req;
                audioManager.requestAudioFocus(req);
            } else {
                @SuppressWarnings("deprecation")
                int ignored = audioManager.requestAudioFocus(
                        null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
            }
        } catch (Throwable ignored) {
        }
    }

    private void abandonAudioFocus() {
        if (audioManager == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focusRequestObj instanceof AudioFocusRequest) {
                audioManager.abandonAudioFocusRequest((AudioFocusRequest) focusRequestObj);
                focusRequestObj = null;
            } else {
                @SuppressWarnings("deprecation")
                int ignored = audioManager.abandonAudioFocus(null);
            }
        } catch (Throwable ignored) {
        }
    }
}
