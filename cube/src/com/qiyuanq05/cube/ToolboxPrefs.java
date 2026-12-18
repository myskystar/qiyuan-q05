package com.qiyuanq05.cube;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;

import com.qiyuanq05.cube.ai.WakeWordMatcher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public final class ToolboxPrefs {
    private static final String PREF_NAME = "qiyuan_cube_prefs";
    private static final String KEY_RENACO_ENABLED = "renaco_guard_enabled";
    private static final String KEY_SHALLOW_STANDBY = "shallow_standby_enabled";
    private static final String KEY_LAST_BOOT_COUNT = "last_repaired_boot_count";
    private static final String KEY_LAST_SEEN_ELAPSED = "last_seen_elapsed_ms";
    private static final String KEY_REPAIR_COUNT = "repair_count";
    private static final String KEY_LAST_RESULT = "last_result";
    private static final String KEY_LAST_TIME = "last_time";
    private static final String KEY_PENDING_BOOT = "pending_boot_trigger";
    private static final String KEY_LOGS = "recent_logs";
    private static final String KEY_SETUP_DIALOG_SHOWN = "setup_dialog_shown";
    private static final String KEY_FULL_LOG_ENABLED = "full_car_log_capture_enabled";
    private static final String KEY_LAN_SERVER_ENABLED = "lan_sync_server_enabled";
    private static final String KEY_THEME_MODE = "ui_theme_mode";
    private static final String KEY_FULLSCREEN_ENABLED = "ui_fullscreen_enabled";
    public static final int THEME_AUTO = 0;
    public static final int THEME_LIGHT = 1;
    public static final int THEME_DARK = 2;
    private static final String KEY_UI_SCALE_V2 = "ui_scale_v2_percent";
    public static final int UI_SCALE_80 = 80;
    public static final int UI_SCALE_90 = 90;
    public static final int UI_SCALE_100 = 100;
    public static final int UI_SCALE_110 = 110;
    public static final int UI_SCALE_120 = 120;
    public static final int UI_SCALE_130 = 130;
    public static final int UI_SCALE_140 = 140;
    public static final int UI_SCALE_150 = 150;
    public static final int[] UI_SCALE_OPTIONS = new int[] {
            UI_SCALE_80, UI_SCALE_90, UI_SCALE_100, UI_SCALE_110,
            UI_SCALE_120, UI_SCALE_130, UI_SCALE_140, UI_SCALE_150
    };
    private static final String KEY_LAST_MCU_12V = "last_mcu_bat_12v";
    private static final String KEY_LAST_MCU_12V_MS = "last_mcu_bat_12v_ms";
    private static final String KEY_SPEED_SCALE_PCT = "speed_comp_scale_pct";
    private static final String KEY_SPEED_OFFSET_KMH = "speed_comp_offset_kmh";

    // AI Car Control (DeepSeek + Voice Key 231 + Custom Wake-Word + ASR + TTS)
    private static final String KEY_AI_ENABLED = "ai_control_enabled";
    private static final String KEY_AI_VOICE_KEY_TAKEOVER = "ai_voice_key_takeover";
    private static final String KEY_AI_PHONELINK_YIELD = "ai_phonelink_voice_yield";
    private static final String KEY_AI_WAKE_WORD_ENABLED = "ai_wake_word_enabled";
    private static final String KEY_AI_WAKE_WORDS = "ai_wake_words";
    private static final String KEY_AI_WAKE_SENSITIVITY = "ai_wake_sensitivity";
    private static final String KEY_AI_OFFLINE_FAST_PATH = "ai_offline_fast_path";
    private static final String KEY_AI_DEEPSEEK_KEY = "ai_deepseek_api_key";
    private static final String KEY_AI_DEEPSEEK_URL = "ai_deepseek_base_url";
    private static final String KEY_AI_DEEPSEEK_MODEL = "ai_deepseek_model";
    private static final String KEY_AI_DEEPSEEK_REASONING = "ai_deepseek_reasoning_effort";
    private static final String KEY_AI_DEEPSEEK_MODELS_CACHE = "ai_deepseek_models_cache";
    private static final String KEY_BLE_CLIPBOARD_ENABLED = "ble_clipboard_sync_enabled";
    private static final String KEY_AI_ASR_PROVIDER = "ai_asr_provider";
    private static final String KEY_AI_ASR_URL = "ai_asr_url";
    private static final String KEY_AI_ASR_KEY = "ai_asr_api_key";
    private static final String KEY_AI_ASR_MODEL = "ai_asr_model";
    private static final String KEY_AI_TTS_MODE = "ai_tts_mode";
    private static final String KEY_AI_TTS_URL = "ai_tts_url";
    private static final String KEY_AI_TTS_KEY = "ai_tts_api_key";
    private static final String KEY_AI_TTS_MODEL = "ai_tts_model";
    private static final String KEY_AI_TTS_VOICE = "ai_tts_voice";
    private static final String KEY_AI_LAST_CMD = "ai_last_command";
    private static final String KEY_AI_LAST_REPLY = "ai_last_reply";
    private static final String KEY_AI_COUNT = "ai_command_count";
    private static final String KEY_AI_HISTORY = "ai_interaction_history";
    private static final int MAX_AI_HISTORY = 10;

    public static final class AiHistoryItem {
        public final String time;
        public final String command;
        public final String reply;
        public final boolean success;
        public final String source;

        public AiHistoryItem(String time, String command, String reply, boolean success, String source) {
            this.time = time == null ? "--" : time;
            this.command = command == null ? "" : command;
            this.reply = reply == null ? "" : reply;
            this.success = success;
            this.source = source == null ? "系统" : source;
        }
    }

    public static final String DEFAULT_DEEPSEEK_URL = "https://api.deepseek.com";
    public static final String DEFAULT_DEEPSEEK_ASR_URL = "https://api.deepseek.com/v1/tools/asr";
    public static final String DEFAULT_DEEPSEEK_TTS_URL = "https://api.deepseek.com/v1/tools/tts";
    public static final String DEFAULT_DEEPSEEK_MODEL = "deepseek-flash";
    public static final String DEFAULT_DEEPSEEK_REASONING = "none";
    public static final String[] DEEPSEEK_REASONING_VALUES = new String[] { "none", "low", "high", "max" };
    public static final String DEEPSEEK_TTS_VOICE_STELLA = "stella";
    public static final String DEEPSEEK_TTS_VOICE_TIDE = "tide";
    public static final String TTS_MODE_DEEPSEEK = "deepseek";
    public static final String TTS_MODE_LOCAL = "local";
    public static final String TTS_MODE_HUD_ONLY = "hud_only";

    public static final String DEFAULT_WAKE_WORDS = "你好启源 小魔方";
    public static final int WAKE_SENSITIVITY_LOW = 1;
    public static final int WAKE_SENSITIVITY_MEDIUM = 2;
    public static final int WAKE_SENSITIVITY_HIGH = 3;

    // Q05 Cluster Live Projection (USB0 0xD01 Navi + Media)
    private static final String KEY_CLUSTER_AUTO_START = "cluster_usb_auto_start";
    private static final String KEY_CLUSTER_NAVI_LIVE = "cluster_navi_live_enabled";
    private static final String KEY_CLUSTER_MEDIA_LIVE = "cluster_media_live_enabled";
    private static final String KEY_CLUSTER_CARD_STYLE = "cluster_card_style";
    private static final String KEY_CLUSTER_NAVI_ICON = "cluster_navi_icon_id";
    private static final String KEY_CLUSTER_MEDIA_ICON = "cluster_media_icon_id";
    private static final String KEY_CLUSTER_TURN_DING = "cluster_turn_ding_channel";

    public static final int CLUSTER_STYLE_DUAL_PILL = 0;
    public static final int CLUSTER_STYLE_CLEAN_OPT0 = 1;
    public static final int CLUSTER_STYLE_AUTO_THEME = 2;

    // Smart Broadcast (26 rules, default ALL OFF) + 4-Scene Independent Edge Glow + Lyrics/CarLink
    private static final String KEY_BCAST_RULE_PREFIX = "smart_bcast_rule_";
    private static final String KEY_BCAST_CLIP_PATH_PREFIX = "smart_bcast_clip_path_";
    private static final String KEY_BCAST_AUDIO_CHANNEL = "smart_bcast_audio_channel";
    private static final String KEY_ACC_EDGE_GLOW = "acc_edge_glow_enabled";
    private static final String KEY_GLOW_SCENE_PREFIX = "edge_glow_scene_";
    private static final String KEY_CLUSTER_LYRICS = "cluster_media_lyrics_enabled";
    private static final String KEY_CLUSTER_CARLINK_NAV = "cluster_carlink_nav_enabled";

    public static final int GLOW_SCENE_ACC = 0;
    public static final int GLOW_SCENE_L2 = 1;
    public static final int GLOW_SCENE_CLOSE_FOLLOW = 2;
    public static final int GLOW_SCENE_FCW_AEB = 3;
    public static final int GLOW_SCENE_COUNT = 4;

    private static final String[] GLOW_SCENE_KEYS = new String[] {
            "acc", "l2", "close_follow", "fcw_aeb"
    };
    private static final int[] GLOW_DEFAULT_COLORS = new int[] {
            0xFF00E8C6, // ACC 科技青绿
            0xFF2094FF, // L2 智驾电光蓝
            0xFFFF9F0A, // 跟车过近 琥珀橙
            0xFFFF3B30  // 碰撞预警/急刹 警示红
    };
    private static final int[] GLOW_DEFAULT_RANGES = new int[] { 45, 50, 65, 85 };
    private static final int[] GLOW_DEFAULT_SPEEDS = new int[] { 40, 45, 72, 92 };

    public static final int AUDIO_CH_NAVI = 0;         // USAGE_ASSISTANCE_NAVIGATION_GUIDANCE (默认)
    public static final int AUDIO_CH_MEDIA = 1;        // USAGE_MEDIA
    public static final int AUDIO_CH_ASSISTANT = 2;    // USAGE_ASSISTANT
    public static final int AUDIO_CH_NOTIFICATION = 3; // USAGE_NOTIFICATION
    public static final int AUDIO_CH_ALARM = 4;        // USAGE_ALARM
    public static final int AUDIO_CH_RING = 5;         // USAGE_NOTIFICATION_RINGTONE
    public static final int AUDIO_CH_SYSTEM = 6;       // USAGE_ASSISTANCE_SONIFICATION

    private static final String KEY_SCHEMA_VERSION = "toolbox_schema_version";
    private static final int CURRENT_SCHEMA_VERSION = 4;
    private static final int MIN_COMPATIBLE_SCHEMA = 1;
    private static final int MAX_LOG_LINES = 30;
    private static volatile boolean sSchemaChecked = false;

    private final Context appContext;
    private final SharedPreferences prefs;

    public ToolboxPrefs(Context context) {
        this.appContext = context.getApplicationContext();
        Context storageCtx = this.appContext;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            storageCtx = storageCtx.createDeviceProtectedStorageContext();
        }
        this.prefs = storageCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        ensureCompatibleStorage(this.appContext, this.prefs);
    }

    private static void ensureCompatibleStorage(Context appCtx, SharedPreferences p) {
        if (sSchemaChecked) return;
        synchronized (ToolboxPrefs.class) {
            if (sSchemaChecked) return;
            int stored = p.getInt(KEY_SCHEMA_VERSION, -1);
            boolean hasExisting = !p.getAll().isEmpty();
            if (!hasExisting) {
                p.edit().putInt(KEY_SCHEMA_VERSION, CURRENT_SCHEMA_VERSION).apply();
            } else if (stored > CURRENT_SCHEMA_VERSION || (stored != -1 && stored < MIN_COMPATIBLE_SCHEMA)) {
                // Incompatible downgrade or legacy schema: wipe old prefs & stale caches for a clean start
                p.edit().clear().putInt(KEY_SCHEMA_VERSION, CURRENT_SCHEMA_VERSION).commit();
                cleanTempFiles(appCtx, true);
            } else if (stored != CURRENT_SCHEMA_VERSION) {
                // Cross-version upgrade: keep user switches, clean stale temporary cache files
                cleanTempFiles(appCtx, false);
                p.edit().putInt(KEY_SCHEMA_VERSION, CURRENT_SCHEMA_VERSION).apply();
            }
            sSchemaChecked = true;
        }
    }

    private static void cleanTempFiles(Context appCtx, boolean includeSpool) {
        try {
            File cacheDir = appCtx.getCacheDir();
            if (cacheDir != null && cacheDir.isDirectory()) {
                File[] files = cacheDir.listFiles();
                if (files != null) {
                    for (File f : files) {
                        if (f.isFile() && f.getName().endsWith(".apk")) {
                            f.delete();
                        }
                    }
                }
            }
            if (includeSpool) {
                File spool = new File(appCtx.getFilesDir(), "catool_pending_logs.txt");
                if (spool.exists()) spool.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    public boolean isRenacoEnabled() {
        return prefs.getBoolean(KEY_RENACO_ENABLED, true);
    }

    public void setRenacoEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_RENACO_ENABLED, enabled).apply();
    }

    public boolean isShallowStandbyEnabled() {
        return prefs.getBoolean(KEY_SHALLOW_STANDBY, false);
    }

    public void setShallowStandbyEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_SHALLOW_STANDBY, enabled).apply();
    }

    public boolean isAnyGuardEnabled() {
        return isRenacoEnabled();
    }

    public boolean isFullscreenEnabled() {
        return prefs.getBoolean(KEY_FULLSCREEN_ENABLED, true);
    }

    public void setFullscreenEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_FULLSCREEN_ENABLED, enabled).apply();
    }

    public int getThemeMode() {
        int m = prefs.getInt(KEY_THEME_MODE, THEME_AUTO);
        return (m == THEME_LIGHT || m == THEME_DARK) ? m : THEME_AUTO;
    }

    public void setThemeMode(int mode) {
        int clean = (mode == THEME_LIGHT || mode == THEME_DARK) ? mode : THEME_AUTO;
        prefs.edit().putInt(KEY_THEME_MODE, clean).apply();
    }

    public static String describeThemeMode(int mode) {
        switch (mode) {
            case THEME_LIGHT: return "白天";
            case THEME_DARK: return "夜晚";
            default: return "自动";
        }
    }

    public static int sanitizeUiScalePercent(int percent) {
        for (int opt : UI_SCALE_OPTIONS) {
            if (opt == percent) return opt;
        }
        return UI_SCALE_100;
    }

    public int getUiScalePercent() {
        return sanitizeUiScalePercent(prefs.getInt(KEY_UI_SCALE_V2, UI_SCALE_100));
    }

    public void setUiScalePercent(int percent) {
        prefs.edit().putInt(KEY_UI_SCALE_V2, sanitizeUiScalePercent(percent)).apply();
    }

    public static String describeUiScale(int percent) {
        int clean = sanitizeUiScalePercent(percent);
        if (clean == UI_SCALE_100) return "100%（默认）";
        return clean + "%";
    }

    public void saveLastMcuBattery12v(float volts, long tsMs) {
        if (Float.isNaN(volts) || volts < 8.0f || volts > 18.0f) return;
        prefs.edit().putFloat(KEY_LAST_MCU_12V, volts).putLong(KEY_LAST_MCU_12V_MS, tsMs).apply();
    }

    public Float getSavedMcuBattery12v(long maxAgeMs) {
        long ts = prefs.getLong(KEY_LAST_MCU_12V_MS, 0L);
        if (ts <= 0L || (System.currentTimeMillis() - ts) > maxAgeMs) return null;
        float v = prefs.getFloat(KEY_LAST_MCU_12V, -1f);
        return (v >= 8.0f && v <= 18.0f) ? v : null;
    }

    public boolean isPhoneLinkVoiceYieldEnabled() {
        return prefs.getBoolean(KEY_AI_PHONELINK_YIELD, true);
    }

    public void setPhoneLinkVoiceYieldEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_AI_PHONELINK_YIELD, enabled).apply();
    }

    // ---- Speed Compensation (aligns true ESP wheel speed with GB 15082 cluster display) ----

    public int getSpeedScalePct() {
        int v = prefs.getInt(KEY_SPEED_SCALE_PCT, 100);
        return Math.max(90, Math.min(115, v));
    }

    public void setSpeedScalePct(int pct) {
        prefs.edit().putInt(KEY_SPEED_SCALE_PCT, Math.max(90, Math.min(115, pct))).apply();
    }

    public int getSpeedOffsetKmh() {
        int v = prefs.getInt(KEY_SPEED_OFFSET_KMH, 0);
        return Math.max(-15, Math.min(15, v));
    }

    public void setSpeedOffsetKmh(int offsetKmh) {
        prefs.edit().putInt(KEY_SPEED_OFFSET_KMH, Math.max(-15, Math.min(15, offsetKmh))).apply();
    }

    public boolean isSpeedCompActive() {
        return getSpeedScalePct() != 100 || getSpeedOffsetKmh() != 0;
    }

    /** Applies optional scale + offset while keeping parked speed (< 0.8 km/h) strictly at 0. */
    public static float applySpeedCompensation(float rawKmh, int scalePct, int offsetKmh) {
        if (Float.isNaN(rawKmh) || rawKmh < 0.8f) return 0f;
        int pct = Math.max(90, Math.min(115, scalePct));
        int off = Math.max(-15, Math.min(15, offsetKmh));
        float res = rawKmh * (pct / 100.0f) + off;
        return res < 0f ? 0f : res;
    }

    public static String describeSpeedComp(int scalePct, int offsetKmh) {
        if (scalePct == 100 && offsetKmh == 0) return "关闭（原始真实轮速）";
        StringBuilder sb = new StringBuilder();
        if (scalePct != 100) {
            int diff = scalePct - 100;
            sb.append(diff > 0 ? "+" : "").append(diff).append("%");
        }
        if (offsetKmh != 0) {
            if (sb.length() > 0) sb.append(" ");
            sb.append(offsetKmh > 0 ? "+" : "").append(offsetKmh).append(" km/h");
        }
        return sb.toString();
    }

    // ---- AI Car Control Preferences ----

    public boolean isAiEnabled() {
        return prefs.getBoolean(KEY_AI_ENABLED, true);
    }

    public void setAiEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_AI_ENABLED, enabled).apply();
    }

    public boolean isVoiceKeyTakeoverEnabled() {
        return prefs.getBoolean(KEY_AI_VOICE_KEY_TAKEOVER, true);
    }

    public void setVoiceKeyTakeoverEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_AI_VOICE_KEY_TAKEOVER, enabled).apply();
    }

    public boolean isWakeWordEnabled() {
        return prefs.getBoolean(KEY_AI_WAKE_WORD_ENABLED, true);
    }

    public void setWakeWordEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_AI_WAKE_WORD_ENABLED, enabled).apply();
    }

    public String getWakeWords() {
        String w = prefs.getString(KEY_AI_WAKE_WORDS, DEFAULT_WAKE_WORDS);
        String formatted = WakeWordMatcher.formatWakeWordsSpaceSeparated(w);
        return formatted.isEmpty() ? DEFAULT_WAKE_WORDS : formatted;
    }

    public void setWakeWords(String wakeWords) {
        String formatted = WakeWordMatcher.formatWakeWordsSpaceSeparated(wakeWords);
        prefs.edit().putString(KEY_AI_WAKE_WORDS, formatted.isEmpty() ? DEFAULT_WAKE_WORDS : formatted).apply();
    }

    public int getWakeSensitivity() {
        int v = prefs.getInt(KEY_AI_WAKE_SENSITIVITY, WAKE_SENSITIVITY_MEDIUM);
        if (v < WAKE_SENSITIVITY_LOW || v > WAKE_SENSITIVITY_HIGH) {
            return WAKE_SENSITIVITY_MEDIUM;
        }
        return v;
    }

    public void setWakeSensitivity(int sensitivity) {
        int clamped = Math.max(WAKE_SENSITIVITY_LOW, Math.min(WAKE_SENSITIVITY_HIGH, sensitivity));
        prefs.edit().putInt(KEY_AI_WAKE_SENSITIVITY, clamped).apply();
    }

    public static String describeWakeSensitivity(int sensitivity) {
        switch (sensitivity) {
            case WAKE_SENSITIVITY_LOW: return "低（高速及高噪环境）";
            case WAKE_SENSITIVITY_HIGH: return "高（安静座舱环境）";
            default: return "中（标准平衡）";
        }
    }

    public boolean isOfflineFastPathEnabled() {
        return prefs.getBoolean(KEY_AI_OFFLINE_FAST_PATH, true);
    }

    public void setOfflineFastPathEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_AI_OFFLINE_FAST_PATH, enabled).apply();
    }

    public String getDeepSeekApiKey() {
        return prefs.getString(KEY_AI_DEEPSEEK_KEY, "").trim();
    }

    public void setDeepSeekApiKey(String key) {
        prefs.edit().putString(KEY_AI_DEEPSEEK_KEY, key == null ? "" : key.trim()).apply();
    }

    public String getDeepSeekBaseUrl() {
        return DEFAULT_DEEPSEEK_URL;
    }

    public void setDeepSeekBaseUrl(String url) {
        prefs.edit().putString(KEY_AI_DEEPSEEK_URL, DEFAULT_DEEPSEEK_URL).apply();
    }

    public String getDeepSeekModel() {
        String m = prefs.getString(KEY_AI_DEEPSEEK_MODEL, DEFAULT_DEEPSEEK_MODEL).trim();
        if (m.isEmpty() || "deepseek-chat".equalsIgnoreCase(m)) {
            return DEFAULT_DEEPSEEK_MODEL;
        }
        if ("deepseek-reasoner".equalsIgnoreCase(m)) {
            return "deepseek-v4-pro";
        }
        return m;
    }

    public void setDeepSeekModel(String model) {
        String m = model == null ? "" : model.trim();
        prefs.edit().putString(KEY_AI_DEEPSEEK_MODEL, m.isEmpty() ? DEFAULT_DEEPSEEK_MODEL : m).apply();
    }

    public String getDeepSeekReasoningEffort() {
        String v = prefs.getString(KEY_AI_DEEPSEEK_REASONING, DEFAULT_DEEPSEEK_REASONING).trim().toLowerCase(Locale.US);
        for (String opt : DEEPSEEK_REASONING_VALUES) {
            if (opt.equals(v)) return opt;
        }
        return DEFAULT_DEEPSEEK_REASONING;
    }

    public void setDeepSeekReasoningEffort(String effort) {
        String v = effort == null ? DEFAULT_DEEPSEEK_REASONING : effort.trim().toLowerCase(Locale.US);
        String valid = DEFAULT_DEEPSEEK_REASONING;
        for (String opt : DEEPSEEK_REASONING_VALUES) {
            if (opt.equals(v)) { valid = opt; break; }
        }
        prefs.edit().putString(KEY_AI_DEEPSEEK_REASONING, valid).apply();
    }

    public static String describeReasoningEffort(String effort) {
        if ("low".equalsIgnoreCase(effort)) return "轻度思考";
        if ("high".equalsIgnoreCase(effort)) return "深度思考";
        if ("max".equalsIgnoreCase(effort)) return "极致思考";
        return "关闭思考（极速）";
    }

    public List<String> getCachedDeepSeekModels() {
        List<String> list = new ArrayList<String>();
        String raw = prefs.getString(KEY_AI_DEEPSEEK_MODELS_CACHE, "");
        if (raw != null && !raw.isEmpty()) {
            try {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    String id = arr.optString(i, "").trim();
                    if (!id.isEmpty() && !list.contains(id)) list.add(id);
                }
            } catch (Throwable ignored) {}
        }
        if (list.isEmpty()) {
            list.add("deepseek-flash");
            list.add("deepseek-v4-pro");
        }
        return list;
    }

    public void setCachedDeepSeekModels(List<String> models) {
        JSONArray arr = new JSONArray();
        if (models != null) {
            for (String m : models) {
                if (m != null && !m.trim().isEmpty()) arr.put(m.trim());
            }
        }
        prefs.edit().putString(KEY_AI_DEEPSEEK_MODELS_CACHE, arr.toString()).apply();
    }

    public boolean isBleClipboardEnabled() {
        return prefs.getBoolean(KEY_BLE_CLIPBOARD_ENABLED, true);
    }

    public void setBleClipboardEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_BLE_CLIPBOARD_ENABLED, enabled).apply();
    }

    public String getTtsMode() {
        String m = prefs.getString(KEY_AI_TTS_MODE, TTS_MODE_DEEPSEEK);
        if (TTS_MODE_HUD_ONLY.equals(m) || TTS_MODE_LOCAL.equals(m)) return m;
        return TTS_MODE_DEEPSEEK;
    }

    public void setTtsMode(String mode) {
        String clean = (TTS_MODE_HUD_ONLY.equals(mode) || TTS_MODE_LOCAL.equals(mode))
                ? mode : TTS_MODE_DEEPSEEK;
        prefs.edit().putString(KEY_AI_TTS_MODE, clean).apply();
    }

    public String getDeepSeekTtsVoice() {
        String v = prefs.getString(KEY_AI_TTS_VOICE, DEEPSEEK_TTS_VOICE_STELLA).trim();
        return DEEPSEEK_TTS_VOICE_TIDE.equalsIgnoreCase(v)
                ? DEEPSEEK_TTS_VOICE_TIDE : DEEPSEEK_TTS_VOICE_STELLA;
    }

    public void setDeepSeekTtsVoice(String voiceId) {
        String clean = DEEPSEEK_TTS_VOICE_TIDE.equalsIgnoreCase(voiceId)
                ? DEEPSEEK_TTS_VOICE_TIDE : DEEPSEEK_TTS_VOICE_STELLA;
        prefs.edit().putString(KEY_AI_TTS_VOICE, clean).apply();
    }

    public String describeVoiceReplyOption() {
        String mode = getTtsMode();
        if (TTS_MODE_HUD_ONLY.equals(mode)) return "静音（仅界面卡片）";
        if (TTS_MODE_LOCAL.equals(mode)) return "本地离线语音";
        return DEEPSEEK_TTS_VOICE_TIDE.equals(getDeepSeekTtsVoice())
                ? "DeepSeek 男声（tide）"
                : "DeepSeek 女声（stella）";
    }

    public String getLastAiCommand() {
        return prefs.getString(KEY_AI_LAST_CMD, "暂无语音指令记录");
    }

    public String getLastAiReply() {
        return prefs.getString(KEY_AI_LAST_REPLY, "--");
    }

    public int getAiCommandCount() {
        return prefs.getInt(KEY_AI_COUNT, 0);
    }

    public void recordAiInteraction(String command, String reply) {
        recordAiInteraction(command, reply, true, "系统");
    }

    public synchronized void recordAiInteraction(String command, String reply, boolean success, String source) {
        String safeCmd = LogSanitizer.sanitizeLine(command == null ? "" : command);
        String safeReply = LogSanitizer.sanitizeLine(reply == null ? "" : reply);
        String safeSrc = (source == null || source.trim().isEmpty()) ? "系统" : source.trim();
        String time = nowTime();
        JSONArray updated = new JSONArray();
        try {
            JSONObject entry = new JSONObject();
            entry.put("time", time);
            entry.put("command", safeCmd);
            entry.put("reply", safeReply);
            entry.put("success", success);
            entry.put("source", safeSrc);
            updated.put(entry);

            String existingRaw = prefs.getString(KEY_AI_HISTORY, "");
            if (existingRaw != null && !existingRaw.isEmpty()) {
                JSONArray prev = new JSONArray(existingRaw);
                for (int i = 0; i < prev.length() && updated.length() < MAX_AI_HISTORY; i++) {
                    JSONObject obj = prev.optJSONObject(i);
                    if (obj != null) updated.put(obj);
                }
            }
        } catch (Throwable ignored) {
        }
        prefs.edit()
                .putString(KEY_AI_LAST_CMD, safeCmd)
                .putString(KEY_AI_LAST_REPLY, safeReply)
                .putInt(KEY_AI_COUNT, getAiCommandCount() + 1)
                .putString(KEY_AI_HISTORY, updated.toString())
                .apply();
        addLog("[AI|" + (success ? "成功" : "失败") + "|" + safeSrc + "] " + safeCmd + " -> " + safeReply);
    }

    public synchronized List<AiHistoryItem> getAiHistory() {
        List<AiHistoryItem> list = new ArrayList<AiHistoryItem>();
        String raw = prefs.getString(KEY_AI_HISTORY, "");
        if (raw == null || raw.isEmpty()) {
            return list;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length() && list.size() < MAX_AI_HISTORY; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                list.add(new AiHistoryItem(
                        o.optString("time", "--"),
                        o.optString("command", ""),
                        o.optString("reply", ""),
                        o.optBoolean("success", true),
                        o.optString("source", "系统")));
            }
        } catch (Throwable ignored) {
        }
        return list;
    }

    public boolean isSetupDialogShown() {
        return prefs.getBoolean(KEY_SETUP_DIALOG_SHOWN, false);
    }

    public void setSetupDialogShown(boolean shown) {
        prefs.edit().putBoolean(KEY_SETUP_DIALOG_SHOWN, shown).apply();
    }

    public boolean isFullLogEnabled() {
        return prefs.getBoolean(KEY_FULL_LOG_ENABLED, false);
    }

    public void setFullLogEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_FULL_LOG_ENABLED, enabled).apply();
    }

    public boolean isLanServerEnabled() {
        return prefs.getBoolean(KEY_LAN_SERVER_ENABLED, true);
    }

    public void setLanServerEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_LAN_SERVER_ENABLED, enabled).apply();
    }

    public int getLastRepairedBootCount() {
        return prefs.getInt(KEY_LAST_BOOT_COUNT, -999);
    }

    public void setLastRepairedBootCount(int bootCount) {
        prefs.edit().putInt(KEY_LAST_BOOT_COUNT, bootCount).apply();
    }

    public long getLastSeenElapsedMs() {
        return prefs.getLong(KEY_LAST_SEEN_ELAPSED, -1L);
    }

    public void setLastSeenElapsedMs(long elapsedMs) {
        prefs.edit().putLong(KEY_LAST_SEEN_ELAPSED, elapsedMs).apply();
    }

    public int getRepairCount() {
        return prefs.getInt(KEY_REPAIR_COUNT, 0);
    }

    public String getLastResult() {
        return prefs.getString(KEY_LAST_RESULT, "尚未执行");
    }

    public String getLastTime() {
        return prefs.getString(KEY_LAST_TIME, "--");
    }

    public void recordResult(boolean renacoOk, String summary, int bootCount) {
        String now = nowTime();
        SharedPreferences.Editor ed = prefs.edit();
        ed.putString(KEY_LAST_RESULT, summary);
        ed.putString(KEY_LAST_TIME, now);
        if (renacoOk) {
            ed.putInt(KEY_REPAIR_COUNT, getRepairCount() + 1);
        }
        if (bootCount >= 0) {
            ed.putInt(KEY_LAST_BOOT_COUNT, bootCount);
        }
        ed.apply();
        addLog((renacoOk ? "[完成] " : "[提示] ") + summary);
    }

    public void markPendingBootTrigger(String reason) {
        prefs.edit().putString(KEY_PENDING_BOOT, reason).apply();
    }

    public String consumePendingBootTrigger() {
        String v = prefs.getString(KEY_PENDING_BOOT, null);
        if (v != null) {
            prefs.edit().remove(KEY_PENDING_BOOT).apply();
        }
        return v;
    }

    public synchronized void addLog(String line) {
        String entry = nowTime() + " " + line;
        String old = prefs.getString(KEY_LOGS, "");
        String[] parts = old.isEmpty() ? new String[0] : old.split("\n");
        StringBuilder sb = new StringBuilder();
        sb.append(entry);
        int keep = Math.min(parts.length, MAX_LOG_LINES - 1);
        for (int i = 0; i < keep; i++) {
            sb.append('\n').append(parts[i]);
        }
        prefs.edit().putString(KEY_LOGS, sb.toString()).apply();
        CarFullLogCollector.getInstance().appendToolboxEvent(appContext, entry);
    }

    public String getLogs() {
        String s = prefs.getString(KEY_LOGS, "");
        return s.isEmpty() ? "暂无运行日志" : s;
    }

    public boolean isClusterAutoStartEnabled() { return prefs.getBoolean(KEY_CLUSTER_AUTO_START, true); }
    public void setClusterAutoStartEnabled(boolean v) { prefs.edit().putBoolean(KEY_CLUSTER_AUTO_START, v).apply(); }
    public boolean isClusterNaviLiveEnabled() { return prefs.getBoolean(KEY_CLUSTER_NAVI_LIVE, true); }
    public void setClusterNaviLiveEnabled(boolean v) { prefs.edit().putBoolean(KEY_CLUSTER_NAVI_LIVE, v).apply(); }
    public boolean isClusterMediaLiveEnabled() { return prefs.getBoolean(KEY_CLUSTER_MEDIA_LIVE, true); }
    public void setClusterMediaLiveEnabled(boolean v) { prefs.edit().putBoolean(KEY_CLUSTER_MEDIA_LIVE, v).apply(); }

    public int getClusterCardStyle() {
        int v = prefs.getInt(KEY_CLUSTER_CARD_STYLE, CLUSTER_STYLE_AUTO_THEME);
        return (v >= CLUSTER_STYLE_DUAL_PILL && v <= CLUSTER_STYLE_AUTO_THEME) ? v : CLUSTER_STYLE_AUTO_THEME;
    }
    public void setClusterCardStyle(int v) {
        int c = (v >= CLUSTER_STYLE_DUAL_PILL && v <= CLUSTER_STYLE_AUTO_THEME) ? v : CLUSTER_STYLE_AUTO_THEME;
        prefs.edit().putInt(KEY_CLUSTER_CARD_STYLE, c).apply();
    }
    public int getClusterNaviIconId() { return prefs.getInt(KEY_CLUSTER_NAVI_ICON, 5); }
    public void setClusterNaviIconId(int id) { prefs.edit().putInt(KEY_CLUSTER_NAVI_ICON, id).apply(); }
    public int getClusterMediaIconId() { return prefs.getInt(KEY_CLUSTER_MEDIA_ICON, 7); }
    public void setClusterMediaIconId(int id) { prefs.edit().putInt(KEY_CLUSTER_MEDIA_ICON, id).apply(); }
    public int getClusterTurnDingChannel() {
        int v = prefs.getInt(KEY_CLUSTER_TURN_DING, 0);
        return (v >= 0 && v <= 3) ? v : 0;
    }
    public void setClusterTurnDingChannel(int ch) {
        int c = (ch >= 0 && ch <= 3) ? ch : 0;
        prefs.edit().putInt(KEY_CLUSTER_TURN_DING, c).apply();
    }
    public static String describeClusterCardStyle(int style) {
        switch (style) {
            case CLUSTER_STYLE_CLEAN_OPT0: return "夜间纯净无灰条 (Opt=0)";
            case CLUSTER_STYLE_AUTO_THEME: return "自动随车机昼夜切换";
            default: return "白天高对比双胶囊 (Opt=2)";
        }
    }
    public static String describeClusterTurnDing(int ch) {
        switch (ch) {
            case 1: return "① 疲劳告警 0C8A";
            case 2: return "② 分神告警 0C8B（已验证）";
            case 3: return "③ 通用告警 3444";
            default: return "关闭";
        }
    }

    public boolean isBroadcastRuleEnabled(String ruleId) {
        if (ruleId == null || ruleId.isEmpty()) return false;
        return prefs.getBoolean(KEY_BCAST_RULE_PREFIX + ruleId, false);
    }

    public void setBroadcastRuleEnabled(String ruleId, boolean enabled) {
        if (ruleId == null || ruleId.isEmpty()) return;
        prefs.edit().putBoolean(KEY_BCAST_RULE_PREFIX + ruleId, enabled).apply();
    }

    public void setAllBroadcastRulesEnabled(String[] ruleIds, boolean enabled) {
        if (ruleIds == null) return;
        SharedPreferences.Editor ed = prefs.edit();
        for (String id : ruleIds) {
            if (id != null && !id.isEmpty()) {
                ed.putBoolean(KEY_BCAST_RULE_PREFIX + id, enabled);
            }
        }
        ed.apply();
    }

    public int countEnabledBroadcastRules(String[] ruleIds) {
        if (ruleIds == null) return 0;
        int n = 0;
        for (String id : ruleIds) {
            if (isBroadcastRuleEnabled(id)) n++;
        }
        return n;
    }

    /** Returns custom user audio file path bound to a Smart Broadcast clipId, or "" if using built-in HD voice. */
    public String getCustomBroadcastClipPath(String clipId) {
        if (clipId == null || clipId.isEmpty()) return "";
        String p = prefs.getString(KEY_BCAST_CLIP_PATH_PREFIX + clipId, "").trim();
        if (p.isEmpty()) return "";
        if (!new File(p).isFile()) return "";
        return p;
    }

    public void setCustomBroadcastClipPath(String clipId, String absPath) {
        if (clipId == null || clipId.isEmpty()) return;
        String clean = absPath == null ? "" : absPath.trim();
        if (clean.isEmpty()) {
            prefs.edit().remove(KEY_BCAST_CLIP_PATH_PREFIX + clipId).apply();
        } else {
            prefs.edit().putString(KEY_BCAST_CLIP_PATH_PREFIX + clipId, clean).apply();
        }
    }

    public void clearCustomBroadcastPathsMatching(String absPath, String[] allClipIds) {
        if (absPath == null || absPath.isEmpty() || allClipIds == null) return;
        SharedPreferences.Editor ed = prefs.edit();
        boolean changed = false;
        for (String id : allClipIds) {
            if (id == null || id.isEmpty()) continue;
            String stored = prefs.getString(KEY_BCAST_CLIP_PATH_PREFIX + id, "");
            if (absPath.equals(stored)) {
                ed.remove(KEY_BCAST_CLIP_PATH_PREFIX + id);
                changed = true;
            }
        }
        if (changed) ed.apply();
    }

    public static int sanitizeGlowScene(int scene) {
        return (scene >= 0 && scene < GLOW_SCENE_COUNT) ? scene : GLOW_SCENE_ACC;
    }

    public static int sanitizeGlowRange(int range) {
        return Math.max(15, Math.min(100, range));
    }

    public static int sanitizeGlowSpeed(int speed) {
        return Math.max(10, Math.min(100, speed));
    }

    public static int defaultGlowColor(int scene) {
        return GLOW_DEFAULT_COLORS[sanitizeGlowScene(scene)];
    }

    public static int defaultGlowRange(int scene) {
        return GLOW_DEFAULT_RANGES[sanitizeGlowScene(scene)];
    }

    public static int defaultGlowSpeed(int scene) {
        return GLOW_DEFAULT_SPEEDS[sanitizeGlowScene(scene)];
    }

    public boolean isGlowSceneEnabled(int scene) {
        int s = sanitizeGlowScene(scene);
        return prefs.getBoolean(KEY_GLOW_SCENE_PREFIX + GLOW_SCENE_KEYS[s] + "_en", false);
    }

    public void setGlowSceneEnabled(int scene, boolean enabled) {
        int s = sanitizeGlowScene(scene);
        prefs.edit().putBoolean(KEY_GLOW_SCENE_PREFIX + GLOW_SCENE_KEYS[s] + "_en", enabled).apply();
    }

    public int getGlowSceneColor(int scene) {
        int s = sanitizeGlowScene(scene);
        int raw = prefs.getInt(KEY_GLOW_SCENE_PREFIX + GLOW_SCENE_KEYS[s] + "_rgb", GLOW_DEFAULT_COLORS[s]);
        return 0xFF000000 | (raw & 0x00FFFFFF);
    }

    public void setGlowSceneColor(int scene, int rgb) {
        int s = sanitizeGlowScene(scene);
        prefs.edit().putInt(KEY_GLOW_SCENE_PREFIX + GLOW_SCENE_KEYS[s] + "_rgb", 0xFF000000 | (rgb & 0x00FFFFFF)).apply();
    }

    public int getGlowSceneRange(int scene) {
        int s = sanitizeGlowScene(scene);
        return sanitizeGlowRange(prefs.getInt(
                KEY_GLOW_SCENE_PREFIX + GLOW_SCENE_KEYS[s] + "_range", GLOW_DEFAULT_RANGES[s]));
    }

    public void setGlowSceneRange(int scene, int range) {
        int s = sanitizeGlowScene(scene);
        prefs.edit().putInt(KEY_GLOW_SCENE_PREFIX + GLOW_SCENE_KEYS[s] + "_range", sanitizeGlowRange(range)).apply();
    }

    public int getGlowSceneSpeed(int scene) {
        int s = sanitizeGlowScene(scene);
        return sanitizeGlowSpeed(prefs.getInt(
                KEY_GLOW_SCENE_PREFIX + GLOW_SCENE_KEYS[s] + "_speed", GLOW_DEFAULT_SPEEDS[s]));
    }

    public void setGlowSceneSpeed(int scene, int speed) {
        int s = sanitizeGlowScene(scene);
        prefs.edit().putInt(KEY_GLOW_SCENE_PREFIX + GLOW_SCENE_KEYS[s] + "_speed", sanitizeGlowSpeed(speed)).apply();
    }

    public boolean hasAnyGlowSceneEnabled() {
        for (int i = 0; i < GLOW_SCENE_COUNT; i++) {
            if (isGlowSceneEnabled(i)) return true;
        }
        return false;
    }

    public void resetAllGlowSceneParams() {
        SharedPreferences.Editor ed = prefs.edit();
        for (int i = 0; i < GLOW_SCENE_COUNT; i++) {
            String pfx = KEY_GLOW_SCENE_PREFIX + GLOW_SCENE_KEYS[i];
            ed.putInt(pfx + "_rgb", GLOW_DEFAULT_COLORS[i]);
            ed.putInt(pfx + "_range", GLOW_DEFAULT_RANGES[i]);
            ed.putInt(pfx + "_speed", GLOW_DEFAULT_SPEEDS[i]);
        }
        ed.apply();
    }

    public boolean isAccEdgeGlowEnabled() { return hasAnyGlowSceneEnabled(); }
    public void setAccEdgeGlowEnabled(boolean v) {
        prefs.edit().putBoolean(KEY_ACC_EDGE_GLOW, v).apply();
        setGlowSceneEnabled(GLOW_SCENE_ACC, v);
        setGlowSceneEnabled(GLOW_SCENE_L2, v);
    }
    public boolean isClusterLyricsEnabled() { return prefs.getBoolean(KEY_CLUSTER_LYRICS, true); }
    public void setClusterLyricsEnabled(boolean v) { prefs.edit().putBoolean(KEY_CLUSTER_LYRICS, v).apply(); }
    public boolean isClusterCarLinkNavEnabled() { return prefs.getBoolean(KEY_CLUSTER_CARLINK_NAV, true); }
    public void setClusterCarLinkNavEnabled(boolean v) { prefs.edit().putBoolean(KEY_CLUSTER_CARLINK_NAV, v).apply(); }

    public int getBroadcastAudioChannel() {
        return sanitizeAudioChannel(prefs.getInt(KEY_BCAST_AUDIO_CHANNEL, AUDIO_CH_NAVI));
    }

    public void setBroadcastAudioChannel(int ch) {
        prefs.edit().putInt(KEY_BCAST_AUDIO_CHANNEL, sanitizeAudioChannel(ch)).apply();
    }

    public static int sanitizeAudioChannel(int ch) {
        return (ch >= AUDIO_CH_NAVI && ch <= AUDIO_CH_SYSTEM) ? ch : AUDIO_CH_NAVI;
    }

    public static String describeAudioChannel(int ch) {
        switch (sanitizeAudioChannel(ch)) {
            case AUDIO_CH_MEDIA: return "媒体音乐通道 (USAGE_MEDIA)";
            case AUDIO_CH_ASSISTANT: return "语音助手通道 (USAGE_ASSISTANT)";
            case AUDIO_CH_NOTIFICATION: return "系统通知通道 (USAGE_NOTIFICATION)";
            case AUDIO_CH_ALARM: return "闹钟提醒通道 (USAGE_ALARM)";
            case AUDIO_CH_RING: return "来电铃声通道 (USAGE_RINGTONE)";
            case AUDIO_CH_SYSTEM: return "系统提示音通道 (USAGE_SONIFICATION)";
            default: return "导航播报通道（默认）";
        }
    }

    public static boolean hasReadLogsPermission(Context ctx) {
        try {
            return ctx.checkSelfPermission("android.permission.READ_LOGS")
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static int readCurrentBootCount(Context ctx) {
        try {
            return Settings.Global.getInt(ctx.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        } catch (Throwable t) {
            return -1;
        }
    }

    public static int readSystemRenacoMode(Context ctx) {
        try {
            return Settings.Global.getInt(ctx.getContentResolver(), "android.car.renaco.effects.mode", -1);
        } catch (Throwable t) {
            return -1;
        }
    }

    public static int readGearReverseFlag(Context ctx) {
        try {
            return Settings.System.getInt(ctx.getContentResolver(), "sys.gear.r", 0);
        } catch (Throwable t) {
            return 0;
        }
    }

    public static boolean isIgnoringBatteryOptimizations(Context ctx) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                return pm != null && pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isAccessibilityEnabledInSettings(Context ctx) {
        try {
            String enabled = Settings.Secure.getString(
                    ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null) return false;
            String pkg = ctx.getPackageName();
            return enabled.contains(pkg + "/.ToolboxAccessibilityService")
                    || enabled.contains(pkg + "/" + pkg + ".ToolboxAccessibilityService");
        } catch (Throwable t) {
            return false;
        }
    }

    public static String describeRenacoMode(int mode) {
        switch (mode) {
            case 0: return "0（已关闭）";
            case 1: return "1（全车 · 标准）";
            case 2: return "2（全车 · 虚拟低音炮）";
            case 3: return "3（主驾 · 标准）";
            case 4: return "4（主驾 · 虚拟低音炮）";
            default: return "未知（" + mode + "）";
        }
    }

    private static String nowTime() {
        return new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(new Date());
    }
}
