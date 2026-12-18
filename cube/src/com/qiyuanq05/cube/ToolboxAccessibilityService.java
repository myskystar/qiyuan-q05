package com.qiyuanq05.cube;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Path;
import android.graphics.Rect;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import com.qiyuanq05.cube.ai.AiAgentController;
import com.qiyuanq05.cube.ai.PhoneLinkMonitor;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class ToolboxAccessibilityService extends AccessibilityService {

    // WT_IncallSetting (Renaco 3D)
    public static final String SETTING_PKG = "com.incall.apps.setting";
    public static final String SETTING_DETAIL_CLS = "com.incall.apps.setting.mvp.MvpDetailActivityPage";
    public static final String EXTRA_DEST_PAGE = "destination_page";
    public static final String VAL_SOUND_EFFECT_PAGE = "sound_effect_page";

    private static final String ID_RENACO_AREA_CI = "com.incall.apps.setting:id/renaco_area_ci";
    private static final String ID_RENACO_SUBWOOFER_CI = "com.incall.apps.setting:id/renaco_subwoofer_ci";
    private static final String ID_BALANCER_CI = "com.incall.apps.setting:id/balancer_ci";
    private static final String ID_LEFT_RB = "com.incall.apps.setting:id/left_rb";
    private static final String ID_RIGHT_RB = "com.incall.apps.setting:id/right_rb";
    private static final String ID_COMMON_SWITCH = "com.incall.apps.setting:id/common_switch";

    // WT_IncallAirConditioner shortcut constants (kept for quick-entry button & AI fallback)
    public static final String AC_PKG = "com.incall.apps.airconditioner";
    public static final String AC_MAIN_CLS = "com.incall.apps.airconditioner.MainActivity";

    // Headunit wakeup broadcasts
    private static final String ACTION_CUSTOM_BOOT = "android.intent.action.CUSTOM_BOOT_COMPLETED";
    private static final String ACTION_BOOT_HU = "android.intent.action.ACTION_BOOT_HU";

    // Timing constants (verified against CarAudioService ~13.3s init & CustomItem 250ms lock)
    private static final long COLD_BOOT_MIN_UPTIME_MS = 22_000L;
    private static final long STR_SLEEP_THRESHOLD_MS = 15_000L;
    private static final long COOLDOWN_MS = 30_000L;
    private static final long WATCHDOG_INTERVAL_MS = 3_000L;
    private static final long RENACO_CLICK_GAP_MS = 620L;
    private static final long STAGE_TIMEOUT_MS = 10_000L;

    // UI Agent node snapshot cache (accessed on main thread)
    private static final int MAX_UI_AGENT_NODES = 120;
    private volatile String currentForegroundPkg = "";
    private volatile String currentForegroundActivity = "";

    private static final class CachedNodeEntry {
        final Rect bounds;
        final String viewId;
        final String text;
        final String desc;
        final boolean clickable;
        final boolean editable;
        final boolean scrollable;

        CachedNodeEntry(Rect bounds, String viewId, String text, String desc,
                        boolean clickable, boolean editable, boolean scrollable) {
            this.bounds = bounds;
            this.viewId = viewId;
            this.text = text;
            this.desc = desc;
            this.clickable = clickable;
            this.editable = editable;
            this.scrollable = scrollable;
        }
    }

    private static volatile ToolboxAccessibilityService sInstance;

    public interface StatusListener {
        void onStatusChanged();
    }

    private static volatile StatusListener sStatusListener;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private ToolboxPrefs prefs;

    private boolean receiversRegistered = false;
    private long lastSleepOffsetMs = 0L;
    private long lastScreenOffWallMs = 0L;
    private long lastRepairElapsedMs = -999_999L;
    private int watchdogTickCount = 0;

    // Renaco task state machine (all accessed strictly on main thread)
    private boolean taskActive = false;
    private boolean taskScheduled = false;
    private boolean currentManual = false;
    private String currentReason = "";
    private int deferAttempts = 0;

    private boolean renacoSucceeded = false;
    private String renacoNote = "";
    private String activeTargetPkg = null;

    private int pagePollAttempts = 0;
    private int stepRetryCount = 0;
    private boolean origWasLeft = true;
    private boolean usedSubwooferFallback = false;

    private final List<CachedNodeEntry> cachedUiNodes = new ArrayList<CachedNodeEntry>();

    private final BroadcastReceiver systemReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                lastScreenOffWallMs = System.currentTimeMillis();
                lastSleepOffsetMs = currentSleepOffset();
                AiAgentController.getInstance(ToolboxAccessibilityService.this).onScreenStateChanged(false);
            } else if (Intent.ACTION_SCREEN_ON.equals(action) || Intent.ACTION_USER_PRESENT.equals(action)) {
                AiAgentController.getInstance(ToolboxAccessibilityService.this).onScreenStateChanged(true);
                com.qiyuanq05.cube.ai.OemVoicePgsGuard.getInstance().onBootOrWake(
                        ToolboxAccessibilityService.this, "亮屏唤醒(" + shortAction(action) + ")");
                checkStrSleepDelta("亮屏唤醒(" + shortAction(action) + ")");
                checkOptionalShallowStandby();
            } else if (ACTION_BOOT_HU.equals(action) || ACTION_CUSTOM_BOOT.equals(action)) {
                prefs.addLog("收到动态唤醒广播: " + shortAction(action));
                onSystemBootOrWakeBroadcast(action);
            }
        }
    };

    private final Runnable watchdogTask = new Runnable() {
        @Override
        public void run() {
            checkStrSleepDelta("休眠(STR)唤醒");
            if (PhoneLinkMonitor.checkTransition(ToolboxAccessibilityService.this, prefs)) {
                notifyUi();
            }
            watchdogTickCount++;
            if (watchdogTickCount % 10 == 0) {
                prefs.setLastSeenElapsedMs(SystemClock.elapsedRealtime());
            }
            handler.postDelayed(this, WATCHDOG_INTERVAL_MS);
        }
    };

    private final Runnable stageTimeoutTask = new Runnable() {
        @Override
        public void run() {
            if (!taskActive) return;
            prefs.addLog("[超时] Renaco音效阶段超时(" + currentReason + ")，安全退出");
            final String pkgToClose = activeTargetPkg;
            closeAppIfForeground(pkgToClose, new Runnable() {
                @Override
                public void run() {
                    finalizeRenacoTask();
                }
            });
        }
    };

    public static ToolboxAccessibilityService getInstance() {
        return sInstance;
    }

    public static boolean isRunning() {
        return sInstance != null;
    }

    public static void setStatusListener(StatusListener listener) {
        sStatusListener = listener;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        sInstance = this;
        prefs = new ToolboxPrefs(this);
        lastSleepOffsetMs = currentSleepOffset();
        registerDynamicReceivers();

        handler.removeCallbacks(watchdogTask);
        handler.postDelayed(watchdogTask, WATCHDOG_INTERVAL_MS);

        int bootCount = ToolboxPrefs.readCurrentBootCount(this);
        int lastBoot = prefs.getLastRepairedBootCount();
        long elapsed = SystemClock.elapsedRealtime();
        long lastElapsed = prefs.getLastSeenElapsedMs();
        prefs.setLastSeenElapsedMs(elapsed);
        String pending = prefs.consumePendingBootTrigger();

        prefs.addLog("无障碍守护与 AI 语音键接管已启动 (boot=" + bootCount + ", 运行=" + (elapsed / 1000) + "s)");
        CarLogForegroundService.ensureStarted(this);
        AiAgentController.getInstance(this).onAccessibilityReady();
        com.qiyuanq05.cube.ai.OemVoicePgsGuard.getInstance().startGuard(this, "无障碍启动(boot=" + bootCount + ")");
        notifyUi();

        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (prefs.isFullLogEnabled()) {
                    CarFullLogCollector.getInstance().start(ToolboxAccessibilityService.this);
                }
            }
        }, 12_000L);

        // First-ever enable while headunit has already been running > 90s:
        // Initialize cleanly without interrupting user during permission setup wizard.
        if (lastBoot == -999 && lastElapsed < 0L && elapsed >= 90_000L && pending == null) {
            if (bootCount >= 0) {
                prefs.setLastRepairedBootCount(bootCount);
            }
            prefs.addLog("首次启用初始化完成，下次冷开机/休眠唤醒将自动守护音效");
            notifyUi();
            return;
        }

        boolean isNewColdBoot = (bootCount != -1 && bootCount != lastBoot)
                || (bootCount == -1 && lastElapsed > 0L && elapsed < lastElapsed);

        if (isNewColdBoot) {
            long waitForAudioInit = Math.max(0L, COLD_BOOT_MIN_UPTIME_MS - elapsed);
            long delay = Math.max(4_500L, waitForAudioInit);
            prefs.addLog("检测到冷开机，将在 " + (delay / 1000) + " 秒后自动守护音效");
            scheduleAutoTask("冷开机自动恢复", delay);
        } else if (pending != null) {
            long waitForAudioInit = Math.max(0L, COLD_BOOT_MIN_UPTIME_MS - elapsed);
            long delay = Math.max(4_500L, waitForAudioInit);
            scheduleAutoTask("系统广播(" + pending + ")", delay);
        }
    }

    /**
     * Intercepts steering-wheel / hardware Voice Assist key (KEYCODE_VOICE_ASSIST = 231).
     * Short press: start/stop AI voice command listening.
     * Long press (>= 700ms): instant emergency Sport Mode switch (when enabled).
     */
    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (event != null) {
            int action = event.getAction();
            if ((action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) || action == KeyEvent.ACTION_UP) {
                String actName = (action == KeyEvent.ACTION_DOWN) ? "DOWN" : "UP";
                String ts = new java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new java.util.Date());
                CarFullLogCollector.getInstance().appendRawLogLine(this,
                        ts + " [KEY_EVENT] code=" + event.getKeyCode()
                                + " (" + KeyEvent.keyCodeToString(event.getKeyCode()) + ")"
                                + " scan=" + event.getScanCode()
                                + " action=" + actName);
            }
            if (event.getKeyCode() == KeyEvent.KEYCODE_VOICE_ASSIST) {
                AiAgentController ai = AiAgentController.getInstance(this);
                if (action == KeyEvent.ACTION_DOWN) {
                    if (ai.handleVoiceKeyDown(event.getRepeatCount())) {
                        return true;
                    }
                } else if (action == KeyEvent.ACTION_UP) {
                    if (ai.handleVoiceKeyUp()) {
                        return true;
                    }
                }
            }
        }
        return super.onKeyEvent(event);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && event.getPackageName() != null) {
            String pkg = event.getPackageName().toString();
            PhoneLinkMonitor.onForegroundPackageChanged(pkg);
            com.qiyuanq05.cube.ai.OemVoicePgsGuard.getInstance().onForegroundPackageChanged(this, pkg);
            if (!getPackageName().equals(pkg)) {
                currentForegroundPkg = pkg;
                if (event.getClassName() != null) {
                    currentForegroundActivity = event.getClassName().toString();
                }
            }
        }
        if (!taskActive && !taskScheduled) {
            checkStrSleepDelta("界面唤醒检测");
        }
    }

    @Override
    public void onInterrupt() {
        // Keep alive
    }

    @Override
    public boolean onUnbind(Intent intent) {
        cleanup();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        cleanup();
        super.onDestroy();
    }

    private void cleanup() {
        handler.removeCallbacksAndMessages(null);
        if (receiversRegistered) {
            try {
                unregisterReceiver(systemReceiver);
            } catch (Throwable ignored) {
            }
            receiversRegistered = false;
        }
        try {
            AiAgentController.getInstance(this).shutdown();
        } catch (Throwable ignored) {
        }
        try {
            com.qiyuanq05.cube.ai.OemVoicePgsGuard.getInstance().stopGuard();
        } catch (Throwable ignored) {
        }
        taskActive = false;
        taskScheduled = false;
        activeTargetPkg = null;
        sInstance = null;
        notifyUi();
    }

    private void registerDynamicReceivers() {
        if (receiversRegistered) return;
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        filter.addAction(ACTION_BOOT_HU);
        filter.addAction(ACTION_CUSTOM_BOOT);
        try {
            registerReceiver(systemReceiver, filter);
            receiversRegistered = true;
        } catch (Throwable t) {
            prefs.addLog("注册唤醒监听异常: " + t.getMessage());
        }
    }

    public void onSystemBootOrWakeBroadcast(final String action) {
        com.qiyuanq05.cube.ai.OemVoicePgsGuard.getInstance().onBootOrWake(this, "系统广播(" + shortAction(action) + ")");
        handler.post(new Runnable() {
            @Override
            public void run() {
                long elapsed = SystemClock.elapsedRealtime();
                if (ACTION_CUSTOM_BOOT.equals(action) || ACTION_BOOT_HU.equals(action)) {
                    if (elapsed - lastRepairElapsedMs > 45_000L) {
                        long waitForAudio = Math.max(0L, COLD_BOOT_MIN_UPTIME_MS - elapsed);
                        scheduleAutoTask("车机唤醒(" + shortAction(action) + ")", Math.max(5_000L, waitForAudio));
                    }
                } else {
                    int bootCount = ToolboxPrefs.readCurrentBootCount(ToolboxAccessibilityService.this);
                    if (bootCount == -1 || bootCount != prefs.getLastRepairedBootCount()) {
                        long waitForAudio = Math.max(0L, COLD_BOOT_MIN_UPTIME_MS - elapsed);
                        scheduleAutoTask("开机广播(" + shortAction(action) + ")", Math.max(4_500L, waitForAudio));
                    }
                }
            }
        });
    }

    public void triggerManualRenaco(final String label) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                if (taskActive) {
                    prefs.addLog("正在执行音效恢复中，请稍候...");
                    notifyUi();
                    return;
                }
                prefs.addLog("手动触发: " + label);
                taskScheduled = true;
                currentManual = true;
                currentReason = label;
                deferAttempts = 0;
                handler.removeCallbacks(startTaskRunnable);
                handler.postDelayed(startTaskRunnable, 300L);
                notifyUi();
            }
        });
    }

    private long currentSleepOffset() {
        return SystemClock.elapsedRealtime() - SystemClock.uptimeMillis();
    }

    private void checkStrSleepDelta(String source) {
        long nowOffset = currentSleepOffset();
        long sleepDelta = nowOffset - lastSleepOffsetMs;
        lastSleepOffsetMs = nowOffset;

        if (sleepDelta >= STR_SLEEP_THRESHOLD_MS) {
            long secs = sleepDelta / 1000L;
            prefs.addLog("检测到锁车休眠(STR) " + secs + " 秒 [" + source + "]");
            notifyUi();
            scheduleAutoTask("锁车休眠唤醒(" + secs + "s)", 5_000L);
        }
    }

    private void checkOptionalShallowStandby() {
        if (!prefs.isShallowStandbyEnabled()) return;
        if (lastScreenOffWallMs <= 0L) return;
        long offMs = System.currentTimeMillis() - lastScreenOffWallMs;
        lastScreenOffWallMs = 0L;
        if (offMs >= 180_000L) {
            long mins = offMs / 60_000L;
            prefs.addLog("检测到长熄屏待机 " + mins + " 分钟，触发检测");
            scheduleAutoTask("熄屏待机唤醒(" + mins + "m)", 4_000L);
        }
    }

    private void scheduleAutoTask(final String reason, long delayMs) {
        if (!prefs.isAnyGuardEnabled()) return;
        if (taskActive) return;
        long nowElapsed = SystemClock.elapsedRealtime();
        if ((nowElapsed - lastRepairElapsedMs) < COOLDOWN_MS) return;
        if (taskScheduled) return;

        taskScheduled = true;
        currentManual = false;
        currentReason = reason;
        deferAttempts = 0;

        handler.removeCallbacks(startTaskRunnable);
        handler.postDelayed(startTaskRunnable, delayMs);
        notifyUi();
    }

    private final Runnable startTaskRunnable = new Runnable() {
        @Override
        public void run() {
            taskScheduled = false;
            attemptStartTask();
        }
    };

    private void attemptStartTask() {
        if (taskActive) return;

        int bootCount = ToolboxPrefs.readCurrentBootCount(this);
        int renacoMode = ToolboxPrefs.readSystemRenacoMode(this);

        if (!currentManual) {
            if (!prefs.isRenacoEnabled()) return;
            if (renacoMode == 0) {
                if (bootCount >= 0) {
                    prefs.setLastRepairedBootCount(bootCount);
                }
                lastRepairElapsedMs = SystemClock.elapsedRealtime();
                prefs.recordResult(false, "系统记录 Renaco=关闭(0)，保持原状", bootCount);
                notifyUi();
                return;
            }

            String busyReason = getUnsafeOrBusyReason();
            if (busyReason != null) {
                if (deferAttempts < 12) {
                    deferAttempts++;
                    if (deferAttempts == 1 || deferAttempts == 6) {
                        prefs.addLog("避让[" + busyReason + "]，5秒后重试(" + deferAttempts + "/12)");
                        notifyUi();
                    }
                    taskScheduled = true;
                    handler.postDelayed(startTaskRunnable, 5_000L);
                } else {
                    prefs.addLog("避让超时(" + busyReason + ")，本次放弃");
                    notifyUi();
                }
                return;
            }
        }

        taskActive = true;
        renacoSucceeded = false;
        renacoNote = "";
        startRenacoStage();
    }

    private String getUnsafeOrBusyReason() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null && !pm.isInteractive()) {
                return "屏幕未点亮";
            }
        } catch (Throwable ignored) {
        }

        if (ToolboxPrefs.readGearReverseFlag(this) != 0) {
            return "倒车档(R)";
        }

        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                int mode = am.getMode();
                if (mode == AudioManager.MODE_RINGTONE
                        || mode == AudioManager.MODE_IN_CALL
                        || mode == AudioManager.MODE_IN_COMMUNICATION) {
                    return "正在通话中";
                }
            }
        } catch (Throwable ignored) {
        }

        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root != null && root.getPackageName() != null) {
                String pkg = root.getPackageName().toString();
                if ("com.incall.apps.carcamera".equals(pkg)
                        || "com.incall.dvr".equals(pkg)
                        || "com.incall.apa.dvr".equals(pkg)) {
                    return "360全景/影像";
                }
                if ("com.incall.apps.btphone".equals(pkg)) {
                    return "蓝牙电话";
                }
                if ("com.chinatsp.tfactoryapp".equals(pkg)
                        || "com.changan.evstool".equals(pkg)) {
                    return "工厂/EVS调试";
                }
                if ("com.android.settings".equals(pkg)
                        || SETTING_PKG.equals(pkg)
                        || AC_PKG.equals(pkg)) {
                    return "用户正在操作设置/空调";
                }
            }
        } catch (Throwable ignored) {
        } finally {
            safeRecycle(root);
        }
        return null;
    }

    // =========================================================================
    // Renaco 3D Sound Effect Recovery
    // =========================================================================

    private void startRenacoStage() {
        activeTargetPkg = SETTING_PKG;
        pagePollAttempts = 0;
        stepRetryCount = 0;
        usedSubwooferFallback = false;
        resetStageTimeout();

        try {
            Intent intent = new Intent();
            intent.setComponent(new ComponentName(SETTING_PKG, SETTING_DETAIL_CLS));
            intent.putExtra(EXTRA_DEST_PAGE, VAL_SOUND_EFFECT_PAGE);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(intent);
        } catch (Throwable t) {
            renacoNote = "拉起音效页失败";
            finishRenacoStage();
            return;
        }
        handler.postDelayed(pollRenacoPageRunnable, 500L);
    }

    private final Runnable pollRenacoPageRunnable = new Runnable() {
        @Override
        public void run() {
            if (!taskActive || !SETTING_PKG.equals(activeTargetPkg)) return;

            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) {
                retryPollRenacoPage();
                return;
            }
            try {
                CharSequence pkgCs = root.getPackageName();
                if (pkgCs == null || !SETTING_PKG.equals(pkgCs.toString())) {
                    retryPollRenacoPage();
                    return;
                }

                AccessibilityNodeInfo areaItem = findFirstVisibleById(root, ID_RENACO_AREA_CI);
                if (areaItem != null) {
                    try {
                        AccessibilityNodeInfo leftRb = findFirstVisibleById(areaItem, ID_LEFT_RB);
                        AccessibilityNodeInfo rightRb = findFirstVisibleById(areaItem, ID_RIGHT_RB);
                        if (leftRb != null && rightRb != null) {
                            try {
                                origWasLeft = leftRb.isChecked() || !rightRb.isChecked();
                                Rect targetRect = new Rect();
                                (origWasLeft ? rightRb : leftRb).getBoundsInScreen(targetRect);
                                if (isValidRect(targetRect)) {
                                    dispatchTap(targetRect.centerX(), targetRect.centerY(), new Runnable() {
                                        @Override
                                        public void run() {
                                            handler.postDelayed(step2RestoreAreaRunnable, RENACO_CLICK_GAP_MS);
                                        }
                                    });
                                    return;
                                }
                            } finally {
                                safeRecycle(leftRb);
                                safeRecycle(rightRb);
                            }
                        }
                    } finally {
                        safeRecycle(areaItem);
                    }
                }

                AccessibilityNodeInfo balancer = findFirstVisibleById(root, ID_BALANCER_CI);
                if (balancer != null) {
                    safeRecycle(balancer);
                    renacoNote = "音效当前关闭(保持原状)";
                    finishRenacoStage();
                    return;
                }

                AccessibilityNodeInfo subItem = findFirstVisibleById(root, ID_RENACO_SUBWOOFER_CI);
                if (subItem != null) {
                    try {
                        AccessibilityNodeInfo sw = findFirstVisibleById(subItem, ID_COMMON_SWITCH);
                        if (sw != null) {
                            try {
                                Rect swRect = new Rect();
                                sw.getBoundsInScreen(swRect);
                                if (isValidRect(swRect)) {
                                    usedSubwooferFallback = true;
                                    final float cx = swRect.centerX();
                                    final float cy = swRect.centerY();
                                    dispatchTap(cx, cy, new Runnable() {
                                        @Override
                                        public void run() {
                                            handler.postDelayed(new Runnable() {
                                                @Override
                                                public void run() {
                                                    if (!taskActive) return;
                                                    dispatchTap(cx, cy, new Runnable() {
                                                        @Override
                                                        public void run() {
                                                            handler.postDelayed(renacoSuccessRunnable, 450L);
                                                        }
                                                    });
                                                }
                                            }, RENACO_CLICK_GAP_MS);
                                        }
                                    });
                                    return;
                                }
                            } finally {
                                safeRecycle(sw);
                            }
                        }
                    } finally {
                        safeRecycle(subItem);
                    }
                }

                retryPollRenacoPage();
            } finally {
                safeRecycle(root);
            }
        }
    };

    private void retryPollRenacoPage() {
        pagePollAttempts++;
        if (pagePollAttempts < 14) {
            handler.postDelayed(pollRenacoPageRunnable, 250L);
        } else {
            renacoNote = "未找到Renaco控件";
            finishRenacoStage();
        }
    }

    private final Runnable step2RestoreAreaRunnable = new Runnable() {
        @Override
        public void run() {
            if (!taskActive || !SETTING_PKG.equals(activeTargetPkg)) return;

            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) {
                renacoNote = "音效页已离开";
                finishRenacoStage();
                return;
            }
            try {
                AccessibilityNodeInfo areaItem = findFirstVisibleById(root, ID_RENACO_AREA_CI);
                if (areaItem == null) {
                    renacoNote = "音效控件消失";
                    finishRenacoStage();
                    return;
                }
                try {
                    AccessibilityNodeInfo leftRb = findFirstVisibleById(areaItem, ID_LEFT_RB);
                    AccessibilityNodeInfo rightRb = findFirstVisibleById(areaItem, ID_RIGHT_RB);
                    if (leftRb == null || rightRb == null) {
                        safeRecycle(leftRb);
                        safeRecycle(rightRb);
                        finishRenacoStage();
                        return;
                    }
                    try {
                        AccessibilityNodeInfo otherRb = origWasLeft ? rightRb : leftRb;
                        AccessibilityNodeInfo origRb = origWasLeft ? leftRb : rightRb;

                        if (!otherRb.isChecked() && stepRetryCount < 1) {
                            stepRetryCount++;
                            Rect otherRect = new Rect();
                            otherRb.getBoundsInScreen(otherRect);
                            if (isValidRect(otherRect)) {
                                dispatchTap(otherRect.centerX(), otherRect.centerY(), new Runnable() {
                                    @Override
                                    public void run() {
                                        handler.postDelayed(step2RestoreAreaRunnable, RENACO_CLICK_GAP_MS);
                                    }
                                });
                                return;
                            }
                        }

                        Rect origRect = new Rect();
                        origRb.getBoundsInScreen(origRect);
                        if (isValidRect(origRect)) {
                            stepRetryCount = 0;
                            dispatchTap(origRect.centerX(), origRect.centerY(), new Runnable() {
                                @Override
                                public void run() {
                                    handler.postDelayed(verifyRenacoRestoredRunnable, 480L);
                                }
                            });
                            return;
                        }
                    } finally {
                        safeRecycle(leftRb);
                        safeRecycle(rightRb);
                    }
                } finally {
                    safeRecycle(areaItem);
                }
            } finally {
                safeRecycle(root);
            }
            finishRenacoStage();
        }
    };

    private final Runnable verifyRenacoRestoredRunnable = new Runnable() {
        @Override
        public void run() {
            if (!taskActive || !SETTING_PKG.equals(activeTargetPkg)) return;

            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) {
                try {
                    AccessibilityNodeInfo areaItem = findFirstVisibleById(root, ID_RENACO_AREA_CI);
                    if (areaItem != null) {
                        try {
                            AccessibilityNodeInfo origRb = findFirstVisibleById(areaItem, origWasLeft ? ID_LEFT_RB : ID_RIGHT_RB);
                            if (origRb != null) {
                                try {
                                    if (!origRb.isChecked() && stepRetryCount < 1) {
                                        stepRetryCount++;
                                        Rect r = new Rect();
                                        origRb.getBoundsInScreen(r);
                                        if (isValidRect(r)) {
                                            dispatchTap(r.centerX(), r.centerY(), new Runnable() {
                                                @Override
                                                public void run() {
                                                    handler.postDelayed(renacoSuccessRunnable, 450L);
                                                }
                                            });
                                            return;
                                        }
                                    }
                                } finally {
                                    safeRecycle(origRb);
                                }
                            }
                        } finally {
                            safeRecycle(areaItem);
                        }
                    }
                } finally {
                    safeRecycle(root);
                }
            }
            renacoSuccessRunnable.run();
        }
    };

    private final Runnable renacoSuccessRunnable = new Runnable() {
        @Override
        public void run() {
            if (!taskActive) return;
            renacoSucceeded = true;
            renacoNote = usedSubwooferFallback
                    ? "Renaco已重发(低音炮双切)"
                    : "Renaco已重发(" + (origWasLeft ? "全车→主驾→全车" : "主驾→全车→主驾") + ")";
            finishRenacoStage();
        }
    };

    private void finishRenacoStage() {
        handler.removeCallbacks(stageTimeoutTask);
        handler.removeCallbacks(pollRenacoPageRunnable);
        handler.removeCallbacks(step2RestoreAreaRunnable);
        handler.removeCallbacks(verifyRenacoRestoredRunnable);
        handler.removeCallbacks(renacoSuccessRunnable);

        closeAppIfForeground(SETTING_PKG, new Runnable() {
            @Override
            public void run() {
                finalizeRenacoTask();
            }
        });
    }

    private void finalizeRenacoTask() {
        handler.removeCallbacks(stageTimeoutTask);
        handler.removeCallbacks(pollRenacoPageRunnable);
        handler.removeCallbacks(step2RestoreAreaRunnable);
        handler.removeCallbacks(verifyRenacoRestoredRunnable);
        handler.removeCallbacks(renacoSuccessRunnable);

        int bootCount = ToolboxPrefs.readCurrentBootCount(this);
        long nowElapsed = SystemClock.elapsedRealtime();
        lastRepairElapsedMs = nowElapsed;
        lastSleepOffsetMs = currentSleepOffset();
        prefs.setLastSeenElapsedMs(nowElapsed);

        String summary = (renacoNote != null && !renacoNote.isEmpty() ? renacoNote : "执行结束")
                + " [" + currentReason + "]";
        prefs.recordResult(renacoSucceeded, summary, bootCount);
        activeTargetPkg = null;
        taskActive = false;
        notifyUi();
    }

    // =========================================================================
    // Universal Third-Party App UI Agent Primitives (Safe from Background Threads)
    // =========================================================================

    public String dumpCompactUiTreeJson() {
        return dumpCompactUiTreeJson(null);
    }

    public String dumpCompactUiTreeJson(final String preferredPkg) {
        final String[] result = new String[] { "{\"error\":\"timeout\"}" };
        final CountDownLatch latch = new CountDownLatch(1);
        handler.post(new Runnable() {
            @Override
            public void run() {
                AccessibilityNodeInfo root = null;
                try {
                    cachedUiNodes.clear();
                    root = findBestAppWindowRoot(preferredPkg);
                    if (root == null) {
                        result[0] = "{\"error\":\"当前无法读取窗口节点\"}";
                        return;
                    }
                    String pkg = root.getPackageName() == null ? "" : root.getPackageName().toString();
                    JSONArray arr = new JSONArray();
                    collectNodesRecursive(root, arr, 0);
                    JSONObject out = new JSONObject();
                    out.put("package", pkg);
                    if (pkg.equals(currentForegroundPkg) && !currentForegroundActivity.isEmpty()) {
                        out.put("activity", currentForegroundActivity);
                    }
                    out.put("count", arr.length());
                    out.put("nodes", arr);
                    result[0] = out.toString();
                } catch (Throwable t) {
                    result[0] = "{\"error\":\"" + String.valueOf(t.getMessage()).replace("\"", "'") + "\"}";
                } finally {
                    safeRecycle(root);
                    latch.countDown();
                }
            }
        });
        awaitLatch(latch, 3_500L);
        return result[0];
    }

    /** Picks the real target application window root while ignoring our own floating HUD overlay. */
    private AccessibilityNodeInfo findBestAppWindowRoot(String preferredPkg) {
        String selfPkg = getPackageName();
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows != null && !windows.isEmpty()) {
                AccessibilityNodeInfo bestPreferred = null;
                AccessibilityNodeInfo bestApp = null;
                for (AccessibilityWindowInfo w : windows) {
                    if (w == null || w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                    AccessibilityNodeInfo r = w.getRoot();
                    if (r == null) continue;
                    String pkg = r.getPackageName() == null ? "" : r.getPackageName().toString();
                    if (preferredPkg != null && !preferredPkg.isEmpty() && preferredPkg.equals(pkg)) {
                        if (bestPreferred != null) safeRecycle(bestPreferred);
                        bestPreferred = r;
                        break;
                    }
                    if (!selfPkg.equals(pkg) && bestApp == null) {
                        bestApp = r;
                    } else {
                        safeRecycle(r);
                    }
                }
                if (bestPreferred != null) {
                    safeRecycle(bestApp);
                    return bestPreferred;
                }
                if (bestApp != null) return bestApp;
            }
        } catch (Throwable ignored) {
        }
        return getRootInActiveWindow();
    }

    private void collectNodesRecursive(AccessibilityNodeInfo node, JSONArray arr, int depth) {
        if (node == null || depth > 18 || arr.length() >= MAX_UI_AGENT_NODES) return;
        try {
            if (!node.isVisibleToUser()) return;
            String text = node.getText() == null ? "" : node.getText().toString().trim();
            String desc = node.getContentDescription() == null ? "" : node.getContentDescription().toString().trim();
            String viewId = node.getViewIdResourceName() == null ? "" : node.getViewIdResourceName();
            String shortId = viewId.contains(":id/") ? viewId.substring(viewId.indexOf(":id/") + 4) : viewId;
            boolean clickable = node.isClickable();
            boolean editable = node.isEditable();
            boolean scrollable = node.isScrollable();
            boolean selected = node.isSelected();
            boolean checked = node.isChecked();

            Rect r = new Rect();
            node.getBoundsInScreen(r);
            boolean interesting = isValidRect(r)
                    && (!text.isEmpty() || !desc.isEmpty() || editable
                    || (clickable && (!shortId.isEmpty() || r.width() < 900))
                    || scrollable);

            if (interesting) {
                int idx = cachedUiNodes.size();
                cachedUiNodes.add(new CachedNodeEntry(new Rect(r), viewId, text, desc, clickable, editable, scrollable));
                JSONObject obj = new JSONObject();
                obj.put("i", idx);
                if (!text.isEmpty()) obj.put("t", text.length() > 42 ? text.substring(0, 42) : text);
                if (!desc.isEmpty() && !desc.equals(text)) obj.put("d", desc.length() > 42 ? desc.substring(0, 42) : desc);
                if (!shortId.isEmpty()) obj.put("id", shortId);
                if (clickable) obj.put("c", 1);
                if (editable) obj.put("e", 1);
                if (scrollable) obj.put("s", 1);
                if (selected) obj.put("sel", 1);
                if (checked) obj.put("chk", 1);
                obj.put("x", r.centerX());
                obj.put("y", r.centerY());
                arr.put(obj);
            }

            int childCount = node.getChildCount();
            for (int i = 0; i < childCount && arr.length() < MAX_UI_AGENT_NODES; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    try {
                        collectNodesRecursive(child, arr, depth + 1);
                    } finally {
                        safeRecycle(child);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public String clickCachedNodeByIndexSync(final int index) {
        final String[] result = new String[] { "FAIL:点击超时" };
        final CountDownLatch latch = new CountDownLatch(1);
        handler.post(new Runnable() {
            @Override
            public void run() {
                if (index < 0 || index >= cachedUiNodes.size()) {
                    result[0] = "FAIL:节点索引 " + index + " 越界，请先调用 inspect_screen";
                    latch.countDown();
                    return;
                }
                final CachedNodeEntry entry = cachedUiNodes.get(index);
                dispatchTap(entry.bounds.centerX(), entry.bounds.centerY(), new Runnable() {
                    @Override
                    public void run() {
                        String label = !entry.text.isEmpty() ? entry.text
                                : (!entry.desc.isEmpty() ? entry.desc : entry.viewId);
                        result[0] = "OK:已点击「" + (label.isEmpty() ? ("节点#" + index) : label) + "」";
                        latch.countDown();
                    }
                });
            }
        });
        awaitLatch(latch, 3_000L);
        return result[0];
    }

    public String clickNodeByQuerySync(final String query) {
        final String[] result = new String[] { "FAIL:未找到控件「" + query + "」" };
        final CountDownLatch latch = new CountDownLatch(1);
        handler.post(new Runnable() {
            @Override
            public void run() {
                AccessibilityNodeInfo root = null;
                try {
                    root = findBestAppWindowRoot(null);
                    if (root == null) {
                        result[0] = "FAIL:当前窗口不可读";
                        latch.countDown();
                        return;
                    }
                    AccessibilityNodeInfo target = findBestNodeByQuery(root, query);
                    if (target == null) {
                        latch.countDown();
                        return;
                    }
                    try {
                        Rect r = new Rect();
                        target.getBoundsInScreen(r);
                        if (isValidRect(r)) {
                            dispatchTap(r.centerX(), r.centerY(), new Runnable() {
                                @Override
                                public void run() {
                                    result[0] = "OK:已点击「" + query + "」";
                                    latch.countDown();
                                }
                            });
                            return;
                        }
                        boolean clicked = target.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                        result[0] = clicked ? ("OK:已点击「" + query + "」") : ("FAIL:无法点击「" + query + "」");
                        latch.countDown();
                    } finally {
                        safeRecycle(target);
                    }
                } catch (Throwable t) {
                    result[0] = "FAIL:查找控件异常: " + t.getMessage();
                    latch.countDown();
                } finally {
                    safeRecycle(root);
                }
            }
        });
        awaitLatch(latch, 3_000L);
        return result[0];
    }

    private AccessibilityNodeInfo findBestNodeByQuery(AccessibilityNodeInfo root, String query) {
        if (root == null || query == null || query.isEmpty()) return null;
        if (query.contains(":id/")) {
            AccessibilityNodeInfo byId = findFirstVisibleById(root, query);
            if (byId != null) return byId;
        }
        List<AccessibilityNodeInfo> byText = root.findAccessibilityNodeInfosByText(query);
        if (byText != null && !byText.isEmpty()) {
            AccessibilityNodeInfo chosen = null;
            for (AccessibilityNodeInfo n : byText) {
                if (n == null) continue;
                if (chosen == null && n.isVisibleToUser()) {
                    Rect r = new Rect();
                    n.getBoundsInScreen(r);
                    if (isValidRect(r)) {
                        chosen = n;
                        continue;
                    }
                }
                safeRecycle(n);
            }
            if (chosen != null) return chosen;
        }
        return findRecursiveByDescOrId(root, query.toLowerCase(Locale.ROOT), 0);
    }

    private AccessibilityNodeInfo findRecursiveByDescOrId(AccessibilityNodeInfo node, String lowerQuery, int depth) {
        if (node == null || depth > 14) return null;
        try {
            if (!node.isVisibleToUser()) return null;
            String d = node.getContentDescription() == null ? "" : node.getContentDescription().toString().toLowerCase(Locale.ROOT);
            String id = node.getViewIdResourceName() == null ? "" : node.getViewIdResourceName().toLowerCase(Locale.ROOT);
            if ((!d.isEmpty() && d.contains(lowerQuery)) || (!id.isEmpty() && id.contains(lowerQuery))) {
                Rect r = new Rect();
                node.getBoundsInScreen(r);
                if (isValidRect(r)) {
                    return AccessibilityNodeInfo.obtain(node);
                }
            }
            int c = node.getChildCount();
            for (int i = 0; i < c; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    try {
                        AccessibilityNodeInfo hit = findRecursiveByDescOrId(child, lowerQuery, depth + 1);
                        if (hit != null) return hit;
                    } finally {
                        safeRecycle(child);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public boolean tapScreenSync(final float x, final float y) {
        final boolean[] ok = new boolean[] { false };
        final CountDownLatch latch = new CountDownLatch(1);
        handler.post(new Runnable() {
            @Override
            public void run() {
                dispatchTap(x, y, new Runnable() {
                    @Override
                    public void run() {
                        ok[0] = true;
                        latch.countDown();
                    }
                });
            }
        });
        awaitLatch(latch, 3_000L);
        return ok[0];
    }

    public String inputTextSync(final String text, final Integer nodeIndex) {
        return inputTextSync(text, nodeIndex, false);
    }

    public String inputTextSync(final String text, final Integer nodeIndex, final boolean submit) {
        final String[] result = new String[] { "FAIL:未找到可输入文本框" };
        final CountDownLatch latch = new CountDownLatch(1);
        handler.post(new Runnable() {
            @Override
            public void run() {
                AccessibilityNodeInfo root = null;
                try {
                    root = findBestAppWindowRoot(null);
                    if (root == null) {
                        result[0] = "FAIL:当前窗口不可读";
                        latch.countDown();
                        return;
                    }
                    AccessibilityNodeInfo target = findEditableNode(root, nodeIndex);
                    if (target == null) {
                        latch.countDown();
                        return;
                    }
                    try {
                        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                        target.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                        Bundle args = new Bundle();
                        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
                        boolean ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
                        if (!ok) {
                            result[0] = "FAIL:设置输入框文字失败";
                            latch.countDown();
                            return;
                        }
                        if (!submit) {
                            result[0] = "OK:已输入文字「" + text + "」";
                            latch.countDown();
                            return;
                        }
                        boolean submitted = false;
                        try {
                            submitted = target.performAction(0x01020054); // ACTION_IME_ENTER
                        } catch (Throwable ignored) {}
                        if (submitted) {
                            result[0] = "OK:已输入「" + text + "」并提交搜索";
                            latch.countDown();
                            return;
                        }
                        final AccessibilityNodeInfo freshRoot = findBestAppWindowRoot(null);
                        try {
                            AccessibilityNodeInfo submitBtn = findSubmitButton(freshRoot);
                            if (submitBtn != null) {
                                try {
                                    Rect sr = new Rect();
                                    submitBtn.getBoundsInScreen(sr);
                                    if (isValidRect(sr)) {
                                        dispatchTap(sr.centerX(), sr.centerY(), new Runnable() {
                                            @Override public void run() {
                                                result[0] = "OK:已输入「" + text + "」并点击搜索";
                                                latch.countDown();
                                            }
                                        });
                                        return;
                                    }
                                } finally {
                                    safeRecycle(submitBtn);
                                }
                            }
                        } finally {
                            safeRecycle(freshRoot);
                        }
                        Rect imeRect = findImeWindowBounds();
                        if (imeRect != null && imeRect.width() > 200 && imeRect.height() > 100) {
                            dispatchTap(imeRect.right - imeRect.width() * 0.08f,
                                    imeRect.bottom - imeRect.height() * 0.16f, new Runnable() {
                                        @Override public void run() {
                                            result[0] = "OK:已输入「" + text + "」并触发键盘回车";
                                            latch.countDown();
                                        }
                                    });
                            return;
                        }
                        result[0] = "OK:已输入文字「" + text + "」（未检测到自动搜索键，请结合新屏幕点击搜索）";
                        latch.countDown();
                    } finally {
                        safeRecycle(target);
                    }
                } catch (Throwable t) {
                    result[0] = "FAIL:输入文字异常: " + t.getMessage();
                    latch.countDown();
                } finally {
                    safeRecycle(root);
                }
            }
        });
        awaitLatch(latch, 3_500L);
        return result[0];
    }

    private AccessibilityNodeInfo findSubmitButton(AccessibilityNodeInfo root) {
        if (root == null) return null;
        String[] kws = new String[] { "搜索", "确定", "前往", "Search", "Go" };
        for (String kw : kws) {
            List<AccessibilityNodeInfo> hits = root.findAccessibilityNodeInfosByText(kw);
            if (hits == null) continue;
            AccessibilityNodeInfo chosen = null;
            for (AccessibilityNodeInfo n : hits) {
                if (n == null) continue;
                if (chosen == null && n.isVisibleToUser() && !n.isEditable()) {
                    Rect r = new Rect();
                    n.getBoundsInScreen(r);
                    String txt = n.getText() == null ? "" : n.getText().toString().trim();
                    if (isValidRect(r) && txt.length() <= 6) {
                        chosen = n;
                        continue;
                    }
                }
                safeRecycle(n);
            }
            if (chosen != null) return chosen;
        }
        return null;
    }

    private Rect findImeWindowBounds() {
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows != null) {
                for (AccessibilityWindowInfo w : windows) {
                    if (w != null && w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                        Rect r = new Rect();
                        w.getBoundsInScreen(r);
                        return r;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private AccessibilityNodeInfo findEditableNode(AccessibilityNodeInfo root, Integer nodeIndex) {
        if (nodeIndex != null && nodeIndex >= 0 && nodeIndex < cachedUiNodes.size()) {
            CachedNodeEntry e = cachedUiNodes.get(nodeIndex);
            if (!e.viewId.isEmpty()) {
                AccessibilityNodeInfo byId = findFirstVisibleById(root, e.viewId);
                if (byId != null && byId.isEditable()) return byId;
                safeRecycle(byId);
            }
        }
        AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (focused != null && focused.isEditable()) return focused;
        safeRecycle(focused);
        return findFirstEditableRecursive(root, 0);
    }

    private AccessibilityNodeInfo findFirstEditableRecursive(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 14) return null;
        try {
            if (!node.isVisibleToUser()) return null;
            if (node.isEditable()) return AccessibilityNodeInfo.obtain(node);
            int c = node.getChildCount();
            for (int i = 0; i < c; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    try {
                        AccessibilityNodeInfo hit = findFirstEditableRecursive(child, depth + 1);
                        if (hit != null) return hit;
                    } finally {
                        safeRecycle(child);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public boolean scrollScreenSync(final String direction) {
        final boolean[] ok = new boolean[] { false };
        final CountDownLatch latch = new CountDownLatch(1);
        handler.post(new Runnable() {
            @Override
            public void run() {
                DisplayMetrics dm = getResources().getDisplayMetrics();
                int w = dm.widthPixels;
                int h = dm.heightPixels;
                float x1 = w * 0.5f, y1 = h * 0.65f, x2 = w * 0.5f, y2 = h * 0.30f;
                String d = direction == null ? "up" : direction.toLowerCase(Locale.ROOT);
                if ("down".equals(d)) {
                    y1 = h * 0.30f; y2 = h * 0.70f;
                } else if ("left".equals(d)) {
                    x1 = w * 0.75f; y1 = h * 0.5f; x2 = w * 0.25f; y2 = h * 0.5f;
                } else if ("right".equals(d)) {
                    x1 = w * 0.25f; y1 = h * 0.5f; x2 = w * 0.75f; y2 = h * 0.5f;
                }
                Path path = new Path();
                path.moveTo(x1, y1);
                path.lineTo(x2, y2);
                GestureDescription.StrokeDescription stroke = new GestureDescription.StrokeDescription(path, 0L, 260L);
                GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
                boolean dispatched = dispatchGesture(gesture, new GestureResultCallback() {
                    @Override
                    public void onCompleted(GestureDescription gestureDescription) {
                        ok[0] = true;
                        latch.countDown();
                    }

                    @Override
                    public void onCancelled(GestureDescription gestureDescription) {
                        latch.countDown();
                    }
                }, null);
                if (!dispatched) latch.countDown();
            }
        });
        awaitLatch(latch, 3_000L);
        return ok[0];
    }

    public boolean performBackSync() {
        final boolean[] ok = new boolean[] { false };
        final CountDownLatch latch = new CountDownLatch(1);
        handler.post(new Runnable() {
            @Override
            public void run() {
                ok[0] = performGlobalAction(GLOBAL_ACTION_BACK);
                latch.countDown();
            }
        });
        awaitLatch(latch, 2_000L);
        return ok[0];
    }

    public boolean performHomeSync() {
        final boolean[] ok = new boolean[] { false };
        final CountDownLatch latch = new CountDownLatch(1);
        handler.post(new Runnable() {
            @Override
            public void run() {
                ok[0] = performGlobalAction(GLOBAL_ACTION_HOME);
                latch.countDown();
            }
        });
        awaitLatch(latch, 2_000L);
        return ok[0];
    }

    private static void awaitLatch(CountDownLatch latch, long timeoutMs) {
        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private void resetStageTimeout() {
        handler.removeCallbacks(stageTimeoutTask);
        handler.postDelayed(stageTimeoutTask, STAGE_TIMEOUT_MS);
    }

    private void closeAppIfForeground(final String targetPkg, final Runnable afterClosed) {
        if (targetPkg == null) {
            if (afterClosed != null) afterClosed.run();
            return;
        }
        if (!isPackageForeground(targetPkg)) {
            if (afterClosed != null) afterClosed.run();
            return;
        }
        performGlobalAction(GLOBAL_ACTION_BACK);
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (isPackageForeground(targetPkg)) {
                    performGlobalAction(GLOBAL_ACTION_BACK);
                }
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (afterClosed != null) afterClosed.run();
                    }
                }, 260L);
            }
        }, 380L);
    }

    private boolean isPackageForeground(String pkg) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        try {
            return root != null && pkg.equals(String.valueOf(root.getPackageName()));
        } finally {
            safeRecycle(root);
        }
    }

    private void dispatchTap(float x, float y, final Runnable afterComplete) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float safeX = Math.max(1f, Math.min(x, dm.widthPixels - 1f));
        float safeY = Math.max(1f, Math.min(y, dm.heightPixels - 1f));

        Path path = new Path();
        path.moveTo(safeX, safeY);
        GestureDescription.StrokeDescription stroke = new GestureDescription.StrokeDescription(path, 0L, 65L);
        GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();

        boolean dispatched = dispatchGesture(gesture, new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription gestureDescription) {
                if (afterComplete != null) afterComplete.run();
            }

            @Override
            public void onCancelled(GestureDescription gestureDescription) {
                if (afterComplete != null) afterComplete.run();
            }
        }, null);

        if (!dispatched && afterComplete != null) {
            handler.post(afterComplete);
        }
    }

    private AccessibilityNodeInfo findFirstVisibleById(AccessibilityNodeInfo parent, String viewId) {
        if (parent == null) return null;
        List<AccessibilityNodeInfo> list = parent.findAccessibilityNodeInfosByViewId(viewId);
        if (list == null || list.isEmpty()) return null;
        AccessibilityNodeInfo chosen = null;
        for (AccessibilityNodeInfo node : list) {
            if (node == null) continue;
            if (chosen == null && node.isVisibleToUser()) {
                Rect r = new Rect();
                node.getBoundsInScreen(r);
                if (isValidRect(r)) {
                    chosen = node;
                    continue;
                }
            }
            safeRecycle(node);
        }
        return chosen;
    }

    private boolean isValidRect(Rect r) {
        return r != null && r.width() > 16 && r.height() > 16 && r.left >= 0 && r.top >= 0;
    }

    private static void safeRecycle(AccessibilityNodeInfo node) {
        if (node != null) {
            try {
                node.recycle();
            } catch (Throwable ignored) {
            }
        }
    }

    private static String shortAction(String action) {
        int idx = action.lastIndexOf('.');
        return idx >= 0 ? action.substring(idx + 1) : action;
    }

    public static void notifyUiGlobal() {
        StatusListener cur = sStatusListener;
        if (cur != null) {
            cur.onStatusChanged();
        }
    }

    private void notifyUi() {
        StatusListener l = sStatusListener;
        if (l != null) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    StatusListener cur = sStatusListener;
                    if (cur != null) cur.onStatusChanged();
                }
            });
        }
    }
}
