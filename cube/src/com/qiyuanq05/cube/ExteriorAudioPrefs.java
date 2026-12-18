package com.qiyuanq05.cube;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.Environment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Persistent configuration store for the Exterior Sound subsystem:
 *   1. Custom Low-Speed Pedestrian Warning (AVAS takeover, replacing OEM 3 tones)
 *   2. Dedicated R-Gear exterior sound
 *   3. Exterior Megaphone (8 built-in presets, user custom phrases, hold-to-talk mic)
 *   4. Hardware channel overrides & diagnostic tuning
 */
public final class ExteriorAudioPrefs {

    private static final String PREF_NAME = "qiyuan_exterior_audio_prefs";

    private static final String KEY_AVAS_TAKEOVER = "ext_avas_takeover";
    private static final String KEY_AVAS_SUPPRESS_OEM = "ext_avas_suppress_oem";
    private static final String KEY_AVAS_SAVED_OEM_LEVEL = "ext_avas_saved_oem_level";
    private static final String KEY_AVAS_PRESET = "ext_avas_preset";
    private static final String KEY_AVAS_CUSTOM_PATH = "ext_avas_custom_path";
    private static final String KEY_AVAS_MAX_SPEED = "ext_avas_max_speed";
    private static final String KEY_AVAS_ONLY_EV = "ext_avas_only_ev";
    private static final String KEY_AVAS_VOL_FOLLOW_SPEED = "ext_avas_pitch_follow";
    private static final String KEY_AVAS_VOLUME_PCT = "ext_avas_volume_pct";
    private static final String KEY_MEGA_VOLUME_PCT = "ext_mega_volume_pct";

    private static final String KEY_REV_SEPARATE = "ext_rev_separate";
    private static final String KEY_REV_PRESET = "ext_rev_preset";
    private static final String KEY_REV_CUSTOM_PATH = "ext_rev_custom_path";

    private static final String KEY_GATE_ENABLE = "ext_gate_0x294034c2_avas_v2";
    private static final String KEY_CONTENT_TYPE = "ext_alarm_content_type";
    private static final String KEY_MIC_MODE = "ext_mic_mode";
    private static final String KEY_MIC_GAIN_PCT = "ext_mic_gain_pct";
    private static final String KEY_CUSTOM_PHRASES = "ext_custom_phrases_json";

    public static final String AVAS_DEFAULT_ASSET = "exterior_audio/ext_avas_04.wav";
    public static final String AVAS_DEFAULT_TITLE = "晨光风铃（柔和小区提醒）";
    public static final String AVAS_DEFAULT_SUBTITLE = "48kHz 原生无缝循环，轻柔五声风铃，进小区不扰民";

    public static final String REV_VOICE_ASSET = "exterior_audio/ext_say_04.mp3";
    public static final String REV_CHIME_ASSET = "exterior_audio/ext_rev_chime.wav";
    public static final String REV_KEY_VOICE = "";
    public static final String REV_KEY_CHIME = "builtin:chime";

    public static final int AVAS_PRESET_DEFAULT = 0;
    public static final int AVAS_PRESET_LOCAL_CUSTOM = 1;

    public static final int REV_PRESET_VOICE = 0;
    public static final int REV_PRESET_CHIME = 1;
    public static final int REV_PRESET_LOCAL_CUSTOM = 2;

    public static final int MIC_MODE_RECORD_THEN_PLAY = 0; // Anti-howling recommended
    public static final int MIC_MODE_LIVE_PASSTHROUGH = 1; // Real-time stream

    public static final class PresetPhrase {
        public final int index;
        public final String label;
        public final String speechText;
        public final String assetName;

        public PresetPhrase(int index, String label, String speechText, String assetName) {
            this.index = index;
            this.label = label;
            this.speechText = speechText;
            this.assetName = assetName;
        }
    }

    public static final PresetPhrase[] BUILTIN_PHRASES = new PresetPhrase[] {
            new PresetPhrase(0, "请您先过", "您好，请您先过。", "exterior_audio/ext_say_01.mp3"),
            new PresetPhrase(1, "谢谢让行", "谢谢让行，祝您一路平安。", "exterior_audio/ext_say_02.mp3"),
            new PresetPhrase(2, "车辆起步", "请注意，车辆即将起步。", "exterior_audio/ext_say_03.mp3"),
            new PresetPhrase(3, "车辆倒车", "请注意，车辆正在倒车，请保持安全距离。", "exterior_audio/ext_say_04.mp3"),
            new PresetPhrase(4, "麻烦借过", "您好，麻烦稍微让一下，谢谢。", "exterior_audio/ext_say_05.mp3"),
            new PresetPhrase(5, "注意盲区", "请注意车辆盲区，注意安全。", "exterior_audio/ext_say_06.mp3"),
            new PresetPhrase(6, "临时停靠", "临时停靠，马上驶离，请多包涵。", "exterior_audio/ext_say_07.mp3"),
            new PresetPhrase(7, "礼貌提醒", "前方行人请注意，安全第一。", "exterior_audio/ext_say_08.mp3")
    };

    public static final String[] REV_PRESET_LABELS = new String[] {
            "倒车语音提醒（请注意，车辆正在倒车）",
            "清脆倒车双音铃（48kHz 循环）"
    };

    public static final class CustomPhrase {
        public final String id;
        public final String label;
        public final String text;
        public final String audioPath;

        public CustomPhrase(String id, String label, String text, String audioPath) {
            this.id = id == null ? "" : id;
            this.label = label == null ? "" : label;
            this.text = text == null ? "" : text;
            this.audioPath = audioPath == null ? "" : audioPath;
        }
    }

    private final SharedPreferences prefs;

    public ExteriorAudioPrefs(Context context) {
        Context appCtx = context.getApplicationContext();
        Context storageCtx = appCtx;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            storageCtx = appCtx.createDeviceProtectedStorageContext();
        }
        this.prefs = storageCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public boolean isAvasTakeoverEnabled() { return prefs.getBoolean(KEY_AVAS_TAKEOVER, false); }
    public void setAvasTakeoverEnabled(boolean on) { prefs.edit().putBoolean(KEY_AVAS_TAKEOVER, on).apply(); }

    public boolean isSuppressOemAvasEnabled() { return prefs.getBoolean(KEY_AVAS_SUPPRESS_OEM, true); }
    public void setSuppressOemAvasEnabled(boolean on) { prefs.edit().putBoolean(KEY_AVAS_SUPPRESS_OEM, on).apply(); }

    public int getSavedOemAvasLevel() {
        int v = prefs.getInt(KEY_AVAS_SAVED_OEM_LEVEL, 1);
        return (v >= 1 && v <= 3) ? v : 1;
    }

    public void setSavedOemAvasLevel(int level) {
        if (level >= 1 && level <= 3) {
            prefs.edit().putInt(KEY_AVAS_SAVED_OEM_LEVEL, level).apply();
        }
    }

    /** Returns "" for built-in default 晨光风铃, or an existing custom audio file path. */
    public String getAvasSelectionKey() {
        int legacyPreset = prefs.getInt(KEY_AVAS_PRESET, AVAS_PRESET_DEFAULT);
        String p = prefs.getString(KEY_AVAS_CUSTOM_PATH, "").trim();
        // Respect custom path if it exists and either preset is custom (legacy 4 or new 1)
        if (!p.isEmpty() && (legacyPreset == AVAS_PRESET_LOCAL_CUSTOM || legacyPreset == 4) && new File(p).isFile()) {
            return p;
        }
        return "";
    }

    public void setAvasSelectionKey(String key) {
        String clean = key == null ? "" : key.trim();
        if (clean.isEmpty()) {
            prefs.edit()
                    .putInt(KEY_AVAS_PRESET, AVAS_PRESET_DEFAULT)
                    .putString(KEY_AVAS_CUSTOM_PATH, "")
                    .apply();
        } else {
            prefs.edit()
                    .putInt(KEY_AVAS_PRESET, AVAS_PRESET_LOCAL_CUSTOM)
                    .putString(KEY_AVAS_CUSTOM_PATH, clean)
                    .apply();
        }
    }

    public String getAvasCustomPath() { return getAvasSelectionKey(); }
    public void setAvasCustomPath(String path) { setAvasSelectionKey(path); }

    public int getAvasMaxSpeedKmh() {
        int v = prefs.getInt(KEY_AVAS_MAX_SPEED, 30);
        if (v < 15) return 15;
        if (v > 40) return 40;
        return v;
    }

    public void setAvasMaxSpeedKmh(int kmh) {
        int c = Math.max(15, Math.min(40, kmh));
        prefs.edit().putInt(KEY_AVAS_MAX_SPEED, c).apply();
    }

    public boolean isAvasOnlyEv() { return prefs.getBoolean(KEY_AVAS_ONLY_EV, true); }
    public void setAvasOnlyEv(boolean on) { prefs.edit().putBoolean(KEY_AVAS_ONLY_EV, on).apply(); }

    public boolean isAvasVolumeFollowSpeedEnabled() { return prefs.getBoolean(KEY_AVAS_VOL_FOLLOW_SPEED, true); }
    public void setAvasVolumeFollowSpeedEnabled(boolean on) { prefs.edit().putBoolean(KEY_AVAS_VOL_FOLLOW_SPEED, on).apply(); }

    public int getAvasVolumePct() {
        int v = prefs.getInt(KEY_AVAS_VOLUME_PCT, 100);
        return Math.max(50, Math.min(150, v));
    }

    public void setAvasVolumePct(int pct) {
        prefs.edit().putInt(KEY_AVAS_VOLUME_PCT, Math.max(50, Math.min(150, pct))).apply();
    }

    public int getMegaphoneVolumePct() {
        int v = prefs.getInt(KEY_MEGA_VOLUME_PCT, 100);
        return Math.max(50, Math.min(150, v));
    }

    public void setMegaphoneVolumePct(int pct) {
        prefs.edit().putInt(KEY_MEGA_VOLUME_PCT, Math.max(50, Math.min(150, pct))).apply();
    }

    public boolean isReverseSeparateEnabled() { return prefs.getBoolean(KEY_REV_SEPARATE, false); }
    public void setReverseSeparateEnabled(boolean on) { prefs.edit().putBoolean(KEY_REV_SEPARATE, on).apply(); }

    /** Returns "" (built-in voice), REV_KEY_CHIME (built-in chime), or an existing custom file path. */
    public String getReverseSelectionKey() {
        int p = prefs.getInt(KEY_REV_PRESET, REV_PRESET_VOICE);
        if (p == REV_PRESET_LOCAL_CUSTOM) {
            String cp = prefs.getString(KEY_REV_CUSTOM_PATH, "").trim();
            if (!cp.isEmpty() && new File(cp).isFile()) return cp;
            return REV_KEY_VOICE;
        }
        return (p == REV_PRESET_CHIME) ? REV_KEY_CHIME : REV_KEY_VOICE;
    }

    public void setReverseSelectionKey(String key) {
        String clean = key == null ? "" : key.trim();
        if (clean.isEmpty()) {
            prefs.edit().putInt(KEY_REV_PRESET, REV_PRESET_VOICE).putString(KEY_REV_CUSTOM_PATH, "").apply();
        } else if (REV_KEY_CHIME.equals(clean)) {
            prefs.edit().putInt(KEY_REV_PRESET, REV_PRESET_CHIME).putString(KEY_REV_CUSTOM_PATH, "").apply();
        } else {
            prefs.edit().putInt(KEY_REV_PRESET, REV_PRESET_LOCAL_CUSTOM).putString(KEY_REV_CUSTOM_PATH, clean).apply();
        }
    }

    public String getReverseCustomPath() {
        String k = getReverseSelectionKey();
        return (!k.isEmpty() && !REV_KEY_CHIME.equals(k)) ? k : "";
    }

    /** Real-car acoustic test proved 0x294034C2[a=2]=0 is full-volume direct pass-through; writing 1 mutes at 0 km/h! */
    public boolean isVhalGateEnabled() { return prefs.getBoolean(KEY_GATE_ENABLE, false); }
    public void setVhalGateEnabled(boolean on) { prefs.edit().putBoolean(KEY_GATE_ENABLE, on).apply(); }

    public int getAlarmContentType() {
        int v = prefs.getInt(KEY_CONTENT_TYPE, AudioAttributes.CONTENT_TYPE_MUSIC);
        return (v >= 0 && v <= 4) ? v : AudioAttributes.CONTENT_TYPE_MUSIC;
    }

    public void setAlarmContentType(int ct) {
        int c = (ct >= 0 && ct <= 4) ? ct : AudioAttributes.CONTENT_TYPE_MUSIC;
        prefs.edit().putInt(KEY_CONTENT_TYPE, c).apply();
    }

    public int getMicMode() {
        int v = prefs.getInt(KEY_MIC_MODE, MIC_MODE_RECORD_THEN_PLAY);
        return (v == MIC_MODE_LIVE_PASSTHROUGH) ? MIC_MODE_LIVE_PASSTHROUGH : MIC_MODE_RECORD_THEN_PLAY;
    }

    public void setMicMode(int mode) {
        int c = (mode == MIC_MODE_LIVE_PASSTHROUGH) ? MIC_MODE_LIVE_PASSTHROUGH : MIC_MODE_RECORD_THEN_PLAY;
        prefs.edit().putInt(KEY_MIC_MODE, c).apply();
    }

    public int getMicGainPct() {
        int v = prefs.getInt(KEY_MIC_GAIN_PCT, 180);
        return Math.max(100, Math.min(300, v));
    }

    public void setMicGainPct(int pct) {
        prefs.edit().putInt(KEY_MIC_GAIN_PCT, Math.max(100, Math.min(300, pct))).apply();
    }

    public List<CustomPhrase> getCustomPhrases() {
        List<CustomPhrase> list = new ArrayList<CustomPhrase>();
        String raw = prefs.getString(KEY_CUSTOM_PHRASES, "");
        if (raw == null || raw.isEmpty()) return list;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                list.add(new CustomPhrase(
                        o.optString("id", ""),
                        o.optString("label", ""),
                        o.optString("text", ""),
                        o.optString("audioPath", "")));
            }
        } catch (Throwable ignored) {
        }
        return list;
    }

    public void saveCustomPhrases(List<CustomPhrase> list) {
        JSONArray arr = new JSONArray();
        if (list != null) {
            for (CustomPhrase p : list) {
                if (p == null) continue;
                try {
                    JSONObject o = new JSONObject();
                    o.put("id", p.id);
                    o.put("label", p.label);
                    o.put("text", p.text);
                    o.put("audioPath", p.audioPath);
                    arr.put(o);
                } catch (Throwable ignored) {
                }
            }
        }
        prefs.edit().putString(KEY_CUSTOM_PHRASES, arr.toString()).apply();
    }

    public void addCustomPhrase(String label, String text, String audioPath) {
        List<CustomPhrase> list = getCustomPhrases();
        String id = "cp_" + System.currentTimeMillis();
        list.add(new CustomPhrase(id, label, text, audioPath));
        saveCustomPhrases(list);
    }

    public void removeCustomPhrase(String id) {
        if (id == null || id.isEmpty()) return;
        List<CustomPhrase> list = getCustomPhrases();
        List<CustomPhrase> kept = new ArrayList<CustomPhrase>();
        for (CustomPhrase p : list) {
            if (!id.equals(p.id)) kept.add(p);
        }
        saveCustomPhrases(kept);
    }

    public String describeAvasPresetSelection() {
        String key = getAvasSelectionKey();
        if (!key.isEmpty()) {
            return "自定义 · " + SoundLibraryManager.stripExtension(new File(key).getName());
        }
        return AVAS_DEFAULT_TITLE;
    }

    public String describeReversePresetSelection() {
        String key = getReverseSelectionKey();
        if (REV_KEY_CHIME.equals(key)) {
            return REV_PRESET_LABELS[1];
        }
        if (!key.isEmpty()) {
            return "自定义 · " + SoundLibraryManager.stripExtension(new File(key).getName());
        }
        return REV_PRESET_LABELS[0];
    }

    public static String describeContentType(int ct) {
        switch (ct) {
            case AudioAttributes.CONTENT_TYPE_UNKNOWN: return "0 · UNKNOWN (leida / dspCh=2)";
            case AudioAttributes.CONTENT_TYPE_SPEECH: return "1 · SPEECH (warning / dspCh=1)";
            case AudioAttributes.CONTENT_TYPE_MUSIC: return "2 · MUSIC（原厂默认 / tips）";
            case AudioAttributes.CONTENT_TYPE_MOVIE: return "3 · MOVIE (turning / bus6)";
            case AudioAttributes.CONTENT_TYPE_SONIFICATION: return "4 · SONIFICATION (alarm4)";
            default: return "2 · MUSIC（原厂默认）";
        }
    }

    public static File ensureLocalAudioDirectory() {
        SoundLibraryManager.ensureAllDirectories();
        return SoundLibraryManager.getCategoryDir(SoundLibraryManager.CAT_AVAS);
    }

    public static List<File> scanLocalAudioFiles() {
        return SoundLibraryManager.scanCategoryFiles(SoundLibraryManager.CAT_AVAS);
    }

    public static boolean isSupportedAudioFile(String name) {
        return SoundLibraryManager.isSupportedAudioFile(name);
    }
}
