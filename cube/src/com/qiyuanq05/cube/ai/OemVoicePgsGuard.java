package com.qiyuanq05.cube.ai;

import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;

import com.qiyuanq05.cube.CarFullLogCollector;

/**
 * Zero-UI-switch, automatic synchronization guard for Q05 OEM `PGSWindow`.
 *
 * Verified on Q05 Android 9 VoiceCore bytecode:
 * - Android 9 PackageManager refuses shell component-level disable
 *   (`Shell cannot change component state ...`), so factory voice stays as a running package.
 * - `PGSManager.sendTxt(1, txt)` is gated by Settings.System `com.iflytek.autofly.sr.pgs.enable`;
 *   setting it to 0 already blocks top-left PGS text.
 * - NEVER send `PixieService (operation=GONE)`: GONE flips in-memory `PGSWindow.enable = false`, then
 *   VoiceCore's top_app_window_package observer sees `!getPGSEnable()` when returning to Launcher
 *   and calls `forceShowPixieAvailable() -> operation=VISIBLE`, re-showing hints and creating a
 *   flash loop on every Launcher page switch. Keeping PGSWindow.enable=true avoids that branch.
 *
 * Automatic sync behavior (no extra switch):
 * - Dynamically checks whether OEM factory voice has been disabled (via PackageManager / Settings).
 * - If disabled: only hides the residual status-bar voice icon; never touches PixieService / PGSWindow.
 * - If NOT disabled: stays 100% silent and performs zero actions.
 */
public final class OemVoicePgsGuard {

    private static final String PKG_IFLYTEK_VOICE = "com.iflytek.autofly.voicecoreservice";
    private static final String CLS_AUTOFLY_SERVICE = "com.iflytek.autofly.AutoFlyService";
    private static final String CLS_PIXIE_SERVICE = "com.iflytek.autofly.elf.PixieService";
    private static final String ACTION_PIXIE = "com.iflytek.autofly.pixie";

    private static final String PKG_AI_ASSIST = "com.changan.aiassist";
    private static final String PKG_SYSTEM_UI = "com.android.systemui";
    private static final String CLS_SYSTEM_UI_SERVICE = "com.android.systemui.SystemUIService";

    private static final String KEY_WAKE = "com.iflytek.autofly.IFLY_SPEECH_WAKE";
    private static final String KEY_MVW_TIPS = "com.iflytek.autofly.mvwtips.switch";
    private static final String KEY_PGS_ENABLE = "com.iflytek.autofly.sr.pgs.enable";
    private static final String KEY_TOP_APP_PKG = "top_app_window_package";

    private static final long[] BOOT_WAKE_PULSE_DELAYS_MS = new long[] {
            0L, 2_500L, 7_000L, 15_000L, 28_000L
    };
    private static final long[] LAUNCHER_PULSE_DELAYS_MS = new long[] {
            80L, 450L
    };

    private static volatile OemVoicePgsGuard sInstance;

    public static OemVoicePgsGuard getInstance() {
        OemVoicePgsGuard cur = sInstance;
        if (cur == null) {
            synchronized (OemVoicePgsGuard.class) {
                cur = sInstance;
                if (cur == null) {
                    cur = new OemVoicePgsGuard();
                    sInstance = cur;
                }
            }
        }
        return cur;
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();
    private volatile Context appCtx;
    private boolean observersRegistered = false;
    private long lastPulseElapsedMs = 0L;
    private long lastLogElapsedMs = 0L;
    private Boolean lastDetectedDisabled = null;

    private final ContentObserver topAppObserver = new ContentObserver(mainHandler) {
        @Override
        public void onChange(boolean selfChange) {
            Context c = appCtx;
            if (c == null) return;
            try {
                String topPkg = Settings.Global.getString(c.getContentResolver(), KEY_TOP_APP_PKG);
                if (topPkg != null) {
                    onForegroundPackageChanged(c, topPkg);
                }
            } catch (Throwable ignored) {
            }
        }
    };

    private final ContentObserver voiceSettingsObserver = new ContentObserver(mainHandler) {
        @Override
        public void onChange(boolean selfChange) {
            Context c = appCtx;
            if (c == null) return;
            boolean disabled = isFactoryVoiceDisabled(c);
            recordStateTransitionIfNeeded(c, disabled, "系统语音开关变更");
            if (disabled) {
                schedulePulses(c, new long[] { 120L, 900L }, "语音开关同步");
            } else {
                // Factory voice is active again: immediately cancel any queued suppression pulses
                mainHandler.removeCallbacksAndMessages(PULSE_TOKEN);
            }
        }
    };

    private static final Object PULSE_TOKEN = new Object();

    private OemVoicePgsGuard() {}

    /**
     * Dynamically detects whether OEM factory voice assistant has been disabled on this head-unit.
     * Returns true when component/package disable OR all 3 Iflytek voice/tip switches are 0;
     * returns false on an untouched head-unit or after restoring factory voice.
     */
    public static boolean isFactoryVoiceDisabled(Context ctx) {
        if (ctx == null) return false;
        PackageManager pm = ctx.getPackageManager();
        if (pm != null) {
            try {
                int compState = pm.getComponentEnabledSetting(
                        new ComponentName(PKG_IFLYTEK_VOICE, CLS_AUTOFLY_SERVICE));
                if (compState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                        || compState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                        || compState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
            try {
                int appState = pm.getApplicationEnabledSetting(PKG_AI_ASSIST);
                if (appState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                        || appState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                        || appState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            ContentResolver cr = ctx.getContentResolver();
            int wake = Settings.System.getInt(cr, KEY_WAKE, -1);
            int mvwTips = Settings.System.getInt(cr, KEY_MVW_TIPS, -1);
            int pgs = Settings.System.getInt(cr, KEY_PGS_ENABLE, -1);
            if (wake == 0 && mvwTips == 0 && pgs == 0) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** Starts lightweight observers and runs boot/startup suppression pulses if factory voice is disabled. */
    public void startGuard(Context ctx, String reason) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        this.appCtx = app;
        registerObserversIfNeeded(app);
        boolean disabled = isFactoryVoiceDisabled(app);
        recordStateTransitionIfNeeded(app, disabled, reason);
        if (disabled) {
            schedulePulses(app, BOOT_WAKE_PULSE_DELAYS_MS, reason);
        }
    }

    /** Stops observers and cancels queued pulses (e.g., when AccessibilityService unbinds). */
    public void stopGuard() {
        mainHandler.removeCallbacksAndMessages(PULSE_TOKEN);
        synchronized (lock) {
            if (!observersRegistered || appCtx == null) return;
            try {
                ContentResolver cr = appCtx.getContentResolver();
                cr.unregisterContentObserver(topAppObserver);
                cr.unregisterContentObserver(voiceSettingsObserver);
            } catch (Throwable ignored) {
            }
            observersRegistered = false;
        }
    }

    /** Schedules staggered suppression pulses on cold boot, STR wake, or screen-on when voice is disabled. */
    public void onBootOrWake(Context ctx, String reason) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        this.appCtx = app;
        boolean disabled = isFactoryVoiceDisabled(app);
        recordStateTransitionIfNeeded(app, disabled, reason);
        if (!disabled) return;
        schedulePulses(app, BOOT_WAKE_PULSE_DELAYS_MS, reason);
    }

    /** Re-suppresses PGSWindow immediately when returning to Launcher (which invokes forceShowPixieAvailable). */
    public void onForegroundPackageChanged(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return;
        if (!isLauncherPackage(pkg)) return;
        final Context app = ctx.getApplicationContext();
        this.appCtx = app;
        if (!isFactoryVoiceDisabled(app)) return;
        schedulePulses(app, LAUNCHER_PULSE_DELAYS_MS, "返回桌面(" + pkg + ")");
    }

    private static boolean isLauncherPackage(String pkg) {
        String lower = pkg.toLowerCase(java.util.Locale.US);
        return "com.iflytek.autofly.launcher".equals(pkg)
                || "com.changan.launcher".equals(pkg)
                || lower.contains("launcher");
    }

    private void registerObserversIfNeeded(Context app) {
        synchronized (lock) {
            if (observersRegistered) return;
            try {
                ContentResolver cr = app.getContentResolver();
                cr.registerContentObserver(Settings.Global.getUriFor(KEY_TOP_APP_PKG), false, topAppObserver);
                cr.registerContentObserver(Settings.System.getUriFor(KEY_WAKE), false, voiceSettingsObserver);
                cr.registerContentObserver(Settings.System.getUriFor(KEY_MVW_TIPS), false, voiceSettingsObserver);
                cr.registerContentObserver(Settings.System.getUriFor(KEY_PGS_ENABLE), false, voiceSettingsObserver);
                observersRegistered = true;
            } catch (Throwable ignored) {
            }
        }
    }

    private void schedulePulses(final Context app, long[] delaysMs, final String reason) {
        if (app == null || delaysMs == null || delaysMs.length == 0) return;
        long baseUptime = SystemClock.uptimeMillis();
        for (int i = 0; i < delaysMs.length; i++) {
            final int idx = i;
            final long delay = Math.max(0L, delaysMs[i]);
            Runnable r = new Runnable() {
                @Override
                public void run() {
                    sendSuppressPulseIfDisabled(app, reason + "#" + idx);
                }
            };
            mainHandler.postAtTime(r, PULSE_TOKEN, baseUptime + delay);
        }
    }

    private void sendSuppressPulseIfDisabled(Context app, String tag) {
        // Always re-check live state right before firing so restoring factory voice takes effect immediately
        if (!isFactoryVoiceDisabled(app)) return;

        long now = SystemClock.elapsedRealtime();
        synchronized (lock) {
            if ((now - lastPulseElapsedMs) < 250L) return;
            lastPulseElapsedMs = now;
        }

        // 只同步隐藏顶栏残留语音图标；绝不发送 PixieService operation=GONE：
        // GONE 会把 PGSWindow.enable 置 false，VoiceCore 桌面观察者随即 forceShowPixieAvailable()
        // -> VISIBLE 重新弹字，导致每次点击桌面侧栏板块左上角闪一下文字。
        boolean iconHidden = false;
        try {
            Intent hideIcon = new Intent("SystemUIActionShowVoice");
            hideIcon.setComponent(new ComponentName(PKG_SYSTEM_UI, CLS_SYSTEM_UI_SERVICE));
            hideIcon.putExtra("SystemUIKeyShowOtherIcon", false);
            hideIcon.putExtra("SystemUIKeyPackageName", PKG_IFLYTEK_VOICE);
            app.startService(hideIcon);
            iconHidden = true;
        } catch (Throwable ignored) {
        }

        if ((now - lastLogElapsedMs) >= 10_000L) {
            lastLogElapsedMs = now;
            try {
                CarFullLogCollector.getInstance().appendToolboxEvent(
                        app,
                        "PGS_GUARD tag=" + tag + " iconHidden=" + iconHidden + " (no Pixie GONE)");
            } catch (Throwable ignored) {
            }
        }
    }

    private void recordStateTransitionIfNeeded(Context app, boolean disabled, String reason) {
        Boolean prev;
        synchronized (lock) {
            prev = lastDetectedDisabled;
            if (prev != null && prev.booleanValue() == disabled) return;
            lastDetectedDisabled = Boolean.valueOf(disabled);
        }
        try {
            CarFullLogCollector.getInstance().appendToolboxEvent(
                    app,
                    "PGS_GUARD_SYNC factoryVoiceDisabled=" + disabled + " reason=" + reason);
        } catch (Throwable ignored) {
        }
    }
}
