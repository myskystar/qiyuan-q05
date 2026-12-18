package com.qiyuanq05.cube.ai;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.qiyuanq05.cube.CarFullLogCollector;
import com.qiyuanq05.cube.ToolboxPrefs;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Full-vehicle 26-rule Smart Voice Broadcast engine for Qiyuan Q05.
 * Driven directly by real-time VHAL on-change transitions with MCU-interrupt-style
 * voice preemption via InterruptVoicePlayer. All 26 rules default to OFF.
 */
public final class SmartBroadcastEngine {

    public static final String CAT_DOOR = "车门与安全";
    public static final String CAT_ADAS = "智能辅助驾驶";
    public static final String CAT_DRIVE = "挡位与动力";
    public static final String CAT_LIGHT = "灯光空调与告警";

    public static final class ClipSlot {
        public final String clipId;
        public final String label;

        public ClipSlot(String clipId, String label) {
            this.clipId = clipId;
            this.label = label;
        }
    }

    public static final class RuleSpec {
        public final int number;
        public final String id;
        public final String category;
        public final String title;
        public final String subtitle;
        public final String previewClipId;
        public final ClipSlot[] clips;

        public RuleSpec(int number, String id, String category, String title, String subtitle,
                        String previewClipId, ClipSlot... clips) {
            this.number = number;
            this.id = id;
            this.category = category;
            this.title = title;
            this.subtitle = subtitle;
            this.previewClipId = previewClipId;
            this.clips = (clips != null && clips.length > 0)
                    ? clips
                    : new ClipSlot[] { new ClipSlot(previewClipId, title) };
        }
    }

    public static final RuleSpec[] RULES = new RuleSpec[] {
            new RuleSpec(1, "door_fl", CAT_DOOR, "主驾车门开合", "主驾门打开 / 关闭即时打断播报", "v01_open",
                    new ClipSlot("v01_open", "主驾门打开"), new ClipSlot("v01_close", "主驾门关闭")),
            new RuleSpec(2, "door_fr", CAT_DOOR, "副驾车门开合", "副驾门打开 / 关闭即时打断播报", "v02_open",
                    new ClipSlot("v02_open", "副驾门打开"), new ClipSlot("v02_close", "副驾门关闭")),
            new RuleSpec(3, "door_rear", CAT_DOOR, "后排车门开合", "左后 / 右后门打开关闭播报", "v03_rl_open",
                    new ClipSlot("v03_rl_open", "左后门打开"), new ClipSlot("v03_rl_close", "左后门关闭"),
                    new ClipSlot("v03_rr_open", "右后门打开"), new ClipSlot("v03_rr_close", "右后门关闭")),
            new RuleSpec(4, "trunk", CAT_DOOR, "后备箱尾门开合", "后备箱打开 / 关闭播报", "v04_open",
                    new ClipSlot("v04_open", "后备箱打开"), new ClipSlot("v04_close", "后备箱关闭")),
            new RuleSpec(5, "door_lock", CAT_DOOR, "车门落锁与解锁", "全车上锁 / 解锁即时提醒", "v05_lock",
                    new ClipSlot("v05_lock", "车门落锁"), new ClipSlot("v05_unlock", "车门解锁")),
            new RuleSpec(6, "seatbelt", CAT_DOOR, "主副驾安全带状态", "行车上电状态下安全带系上 / 解开", "v06_drv_off",
                    new ClipSlot("v06_drv_off", "主驾解开"), new ClipSlot("v06_drv_on", "主驾系好"),
                    new ClipSlot("v06_pas_off", "副驾解开"), new ClipSlot("v06_pas_on", "副驾系好")),
            new RuleSpec(7, "window_open", CAT_DOOR, "下电未关车窗提醒", "熄火或锁车时检测到车窗未全关", "v07_win_open",
                    new ClipSlot("v07_win_open", "未关车窗提醒")),

            new RuleSpec(8, "adas_l2", CAT_ADAS, "L2 辅助驾驶启停", "IACC/L2 激活与退出（优先于 ACC，防重叠播报）", "v08_on",
                    new ClipSlot("v08_on", "L2 启动"), new ClipSlot("v08_off", "L2 退出")),
            new RuleSpec(9, "adas_acc", CAT_ADAS, "ACC 自适应巡航启停", "纯 ACC 巡航启动 / 退出（已屏蔽踩刹车待机误报）", "v09_on",
                    new ClipSlot("v09_on", "ACC 启动"), new ClipSlot("v09_off", "ACC 退出")),
            new RuleSpec(10, "lane_depart", CAT_ADAS, "左右压线偏离报警", "左压线 / 右压线即时警示", "v10_left",
                    new ClipSlot("v10_left", "左侧压线"), new ClipSlot("v10_right", "右侧压线")),
            new RuleSpec(11, "lane_ready", CAT_ADAS, "L2 辅助驾驶准许激活", "仪表白色小方向盘图标持续就绪（IACC STANDBY）时播报", "v08_ready",
                    new ClipSlot("v08_ready", "L2 准许激活")),
            new RuleSpec(12, "hands_on", CAT_ADAS, "脱手接管方向盘提醒", "ACC/L2 激活期间提示接管方向盘", "v12_hands",
                    new ClipSlot("v12_hands", "请握紧方向盘")),
            new RuleSpec(13, "front_start", CAT_ADAS, "前车起步提醒", "红灯跟停期间前车起步实时提醒", "v13_go",
                    new ClipSlot("v13_go", "前车起步")),
            new RuleSpec(14, "fcw_aeb", CAT_ADAS, "碰撞预警与紧急制动", "实时碰撞预警 / 低速 AEB 介入提醒", "v14_fcw",
                    new ClipSlot("v14_fcw", "前方碰撞预警"), new ClipSlot("v14_aeb", "紧急制动介入")),
            new RuleSpec(15, "hdc_esc", CAT_ADAS, "陡坡缓降与车身稳定", "HDC 陡坡缓降开关 / ESC 关闭提醒", "v15_hdc_on",
                    new ClipSlot("v15_hdc_on", "陡坡缓降开启"), new ClipSlot("v15_hdc_off", "陡坡缓降关闭"),
                    new ClipSlot("v15_esc_off", "ESC 关闭")),

            new RuleSpec(16, "gear_shift", CAT_DRIVE, "换挡提醒（P/R/D）", "挂倒挡、驻车挡、前进挡播报", "v16_r",
                    new ClipSlot("v16_r", "挂倒挡 R"), new ClipSlot("v16_p", "挂驻车挡 P"), new ClipSlot("v16_d", "挂前进挡 D")),
            new RuleSpec(17, "epb", CAT_DRIVE, "电子手刹状态", "仅响应真实电子手刹（已屏蔽脚刹误报）", "v17_on",
                    new ClipSlot("v17_on", "手刹拉起"), new ClipSlot("v17_off", "手刹解除")),
            new RuleSpec(18, "auto_hold", CAT_DRIVE, "自动驻车介入", "行车停稳 AutoHold 自动驻车生效播报", "v18_on",
                    new ClipSlot("v18_on", "自动驻车生效")),
            new RuleSpec(19, "engine_state", CAT_DRIVE, "混动发动机启停", "默认关闭 · 触发播报后 30 秒内不再重复播报（防频繁启停轰炸）", "v19_on",
                    new ClipSlot("v19_on", "发动机启动"), new ClipSlot("v19_off", "发动机熄火")),
            new RuleSpec(20, "drive_mode", CAT_DRIVE, "动力模式切换", "智能 / 增程 / 混动 / 纯电 模式切换播报（不播报运动/经济/个性化风格）", "v20_smart",
                    new ClipSlot("v20_ev", "纯电模式"), new ClipSlot("v20_hev", "混动模式"),
                    new ClipSlot("v20_smart", "智能模式"), new ClipSlot("v20_range", "增程模式"),
                    new ClipSlot("v20_save", "强制保电")),
            new RuleSpec(21, "ignition", CAT_DRIVE, "车辆上电就绪与下电", "READY 上电迎宾 / 下电防遗落", "v21_ready",
                    new ClipSlot("v21_ready", "上电就绪"), new ClipSlot("v21_off", "车辆下电")),
            new RuleSpec(22, "low_power", CAT_DRIVE, "低续航与小电瓶低压", "纯电续航 ≤20km 或 12V <11.8V", "v22_ev_low",
                    new ClipSlot("v22_ev_low", "纯电续航偏低"), new ClipSlot("v22_12v_low", "小电瓶低压")),

            new RuleSpec(23, "hazard", CAT_LIGHT, "双闪警示灯开关", "连续同步双闪识别（已过滤锁车单闪）", "v23_on",
                    new ClipSlot("v23_on", "双闪开启"), new ClipSlot("v23_off", "双闪关闭")),
            new RuleSpec(24, "lights", CAT_LIGHT, "远近光灯与夜间模式", "行车中远光、近光开启及夜间切换", "v24_high_on",
                    new ClipSlot("v24_high_on", "远光灯开启"), new ClipSlot("v24_low_on", "近光灯开启"),
                    new ClipSlot("v24_night", "夜间模式")),
            new RuleSpec(25, "hvac_recirc", CAT_LIGHT, "空调内外循环切换", "内循环 / 外循环切换即时播报", "v25_in",
                    new ClipSlot("v25_in", "空调内循环"), new ClipSlot("v25_out", "空调外循环")),
            new RuleSpec(26, "veh_warning", CAT_LIGHT, "车辆综合异常告警", "仪表真实系统故障告警（过滤常规提示）", "v26_warn",
                    new ClipSlot("v26_warn", "车辆综合告警")),
    };

    public static int countCustomClips(ToolboxPrefs prefs, RuleSpec rule) {
        if (prefs == null || rule == null || rule.clips == null) return 0;
        int n = 0;
        for (ClipSlot cs : rule.clips) {
            if (!prefs.getCustomBroadcastClipPath(cs.clipId).isEmpty()) n++;
        }
        return n;
    }

    public static final String[] ALL_CLIP_IDS = new String[] {
            "v01_open", "v01_close", "v02_open", "v02_close",
            "v03_rl_open", "v03_rl_close", "v03_rr_open", "v03_rr_close",
            "v04_open", "v04_close", "v05_lock", "v05_unlock",
            "v06_drv_off", "v06_drv_on", "v06_pas_off", "v06_pas_on",
            "v07_win_open",
            "v08_on", "v08_off", "v08_ready", "v09_on", "v09_off",
            "v10_left", "v10_right", "v11_ready", "v12_hands", "v13_go",
            "v14_fcw", "v14_aeb", "v15_hdc_on", "v15_hdc_off", "v15_esc_off",
            "v16_r", "v16_p", "v16_d", "v17_on", "v17_off", "v18_on",
            "v19_on", "v19_off", "v20_ev", "v20_hev", "v20_smart", "v20_range", "v20_save",
            "v21_ready", "v21_off", "v22_ev_low", "v22_12v_low",
            "v23_on", "v23_off", "v24_high_on", "v24_low_on", "v24_night",
            "v25_in", "v25_out", "v26_warn"
    };

    public static String[] allRuleIds() {
        String[] ids = new String[RULES.length];
        for (int i = 0; i < RULES.length; i++) ids[i] = RULES[i].id;
        return ids;
    }

    /** Batch-enable rule list excluding `engine_state` (PHEV engine start/stop stays default OFF unless manually enabled). */
    public static String[] recommendedBatchRuleIds() {
        String[] ids = new String[RULES.length - 1];
        int k = 0;
        for (int i = 0; i < RULES.length; i++) {
            if (!"engine_state".equals(RULES[i].id)) {
                ids[k++] = RULES[i].id;
            }
        }
        return ids;
    }

    public static final class TriggerResult {
        public final String ruleId;
        public final String clipId;
        public final String label;

        public TriggerResult(String ruleId, String clipId, String label) {
            this.ruleId = ruleId;
            this.clipId = clipId;
            this.label = label;
        }
    }

    public static final long ACC_L2_ARBITER_DELAY_MS = 220L;
    public static final long L2_READY_STABLE_MS = 2_500L;
    public static final long L2_READY_COOLDOWN_MS = 180_000L;
    public static final long ENGINE_STATE_DEBOUNCE_MS = 30_000L;

    /**
     * Q05 ADAS_ACC_IACCHWA_MODE (0x21403404, VirtualCarAssisFunction$IACCHWAWorkMode):
     * 0=OFF, 1=STANDBY (white steering wheel icon = L2 ready), 2=PASSIVE (not ready),
     * 3=ACTIVE (green steering wheel), 4=SUSPEND, 5=PROHIBITION, 6=RESERVED, 7=FAILURE.
     */
    public static boolean isL2ActiveMode(int mode) {
        return mode == 3 || mode == 4;
    }

    /**
     * CarService AccWorkMode (0x21401327, VirtualCarAssisFunction$AccWorkMode):
     * 0=OFF, 1=PASSIVE(brake), 2=STANDBY, 3=ACTIVE_CONTROL, 4=BRAKE_ONLY, 5=OVERRIDE, 6=FAILURE_MODE.
     */
    public static boolean isAccActiveMode(int mode) {
        return mode >= 3 && mode <= 5;
    }

    public static final class StateTracker {
        public int ignitionState = 4; // default ON until updated
        public boolean wasIgnOn = true;
        public long lastIgnOnMs = -30_000L;
        public int gear = -1; // -1=unknown, 4=P, 2=R, 1=N, 8=D
        public int l2Mode = 0;
        public int accMode = 0;
        public boolean closeFollowActive = false;
        public long closeFollowUntilMs = 0L;
        public boolean fcwAebActive = false;
        public long fcwAebUntilMs = 0L;
        public long lastL2ExitMs = -60_000L;
        public long lastL2StandbyExitMs = -60_000L;
        public boolean pendingL2Ready = false;
        public long pendingL2ReadyAtMs = 0L;
        public TriggerResult pendingAccTrigger = null;
        public long pendingAccReadyAtMs = 0L;
        public long lastDoorLockChangeMs = -10_000L;
        public boolean turnLeftOn = false;
        public boolean turnRightOn = false;
        public long turnLeftOnMs = 0L;
        public long turnRightOnMs = 0L;
        public int hazardSyncCycles = 0;
        public long lastHazardSyncMs = 0L;
        public boolean hazardActive = false;
        public final Map<Integer, Integer> windowPos = new HashMap<Integer, Integer>();
        public final Map<String, Long> lastFireMs = new HashMap<String, Long>();

        public boolean allowCooldown(String key, long cooldownMs, long nowMs) {
            if (cooldownMs <= 0L) return true;
            Long prev = lastFireMs.get(key);
            if (prev != null && (nowMs - prev.longValue()) < cooldownMs) return false;
            lastFireMs.put(key, Long.valueOf(nowMs));
            return true;
        }

        public boolean hasAnyWindowOpen() {
            for (Integer pos : windowPos.values()) {
                if (pos != null && pos.intValue() > 0 && pos.intValue() < 255) return true;
            }
            return false;
        }
    }

    private static boolean hasAnyNonZero(int[] arr) {
        if (arr == null) return false;
        for (int v : arr) {
            if (v > 0) return true;
        }
        return false;
    }

    private static int maxPositive(int[] arr) {
        if (arr == null) return 0;
        int m = 0;
        for (int v : arr) {
            if (v > m) m = v;
        }
        return m;
    }

    /** True once >= 2.5s have elapsed after ignition ON (filters 1s BCM power-on sensor glitches). */
    private static boolean isIgnitionSettled(StateTracker st, long nowMs) {
        return st.ignitionState >= 4 && (nowMs - st.lastIgnOnMs) >= 2500L;
    }

    /** Auto-clears timed close-follow / FCW-AEB glow states once their hold window expires. */
    public static boolean decayTimedGlowAlerts(StateTracker st, long nowMs) {
        if (st == null) return false;
        boolean changed = false;
        if (st.closeFollowActive && st.closeFollowUntilMs > 0L && nowMs >= st.closeFollowUntilMs) {
            st.closeFollowActive = false;
            st.closeFollowUntilMs = 0L;
            changed = true;
        }
        if (st.fcwAebActive && st.fcwAebUntilMs > 0L && nowMs >= st.fcwAebUntilMs) {
            st.fcwAebActive = false;
            st.fcwAebUntilMs = 0L;
            changed = true;
        }
        return changed;
    }

    /** Evaluates deferred ACC enter/exit once the 220ms L2-priority arbitration window has elapsed. */
    public static TriggerResult pollPendingDeferred(StateTracker st, long nowMs) {
        if (st == null || st.pendingAccTrigger == null || nowMs < st.pendingAccReadyAtMs) return null;
        TriggerResult res = st.pendingAccTrigger;
        st.pendingAccTrigger = null;
        st.pendingAccReadyAtMs = 0L;
        if ("v09_on".equals(res.clipId) && isL2ActiveMode(st.l2Mode)) return null;
        if ("v09_off".equals(res.clipId) && (isL2ActiveMode(st.l2Mode) || (nowMs - st.lastL2ExitMs) <= 600L)) {
            return null;
        }
        return res;
    }

    /**
     * Evaluates deferred L2-ready ("辅助驾驶准许激活") once `0x21403404` (white steering wheel)
     * has remained continuously in `1 = STANDBY` for `L2_READY_STABLE_MS` (2.5s) in D gear.
     */
    public static TriggerResult pollPendingL2Ready(StateTracker st, long nowMs) {
        if (st == null || !st.pendingL2Ready || nowMs < st.pendingL2ReadyAtMs) return null;
        st.pendingL2Ready = false;
        st.pendingL2ReadyAtMs = 0L;
        if (st.l2Mode != 1) return null;
        if (st.ignitionState < 4) return null;
        if (st.gear != 8 && st.gear != -1) return null;
        if ((nowMs - st.lastL2ExitMs) < 15_000L) return null;
        if (!st.allowCooldown("lane_ready", L2_READY_COOLDOWN_MS, nowMs)) return null;
        return new TriggerResult("lane_ready", "v08_ready", "L2 辅助驾驶准许激活");
    }

    /** Evaluates hazard-off timeout when both turn signals remain dark >= 1.4s after active dual-blinking. */
    public static TriggerResult pollHazardOff(StateTracker st, long nowMs) {
        if (st == null || !st.hazardActive || st.turnLeftOn || st.turnRightOn) return null;
        long lastOn = Math.max(st.turnLeftOnMs, st.turnRightOnMs);
        if ((nowMs - lastOn) < 1400L) return null;
        st.hazardActive = false;
        st.hazardSyncCycles = 0;
        if (st.allowCooldown("hazard_off", 3000L, nowMs)) {
            return new TriggerResult("hazard", "v23_off", "双闪警示灯关闭");
        }
        return null;
    }

    public static int[] parseIntArrayString(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (!t.startsWith("[")) return null;
        int end = t.indexOf(']');
        if (end > 1) t = t.substring(1, end);
        else t = t.substring(1);
        String[] parts = t.split(",");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                out[i] = Integer.parseInt(parts[i].trim());
            } catch (Throwable ignored) {
                out[i] = 0;
            }
        }
        return out;
    }

    public static int parseIntSafe(String s, int def) {
        if (s == null) return def;
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable ignored) {
            try {
                return (int) Math.round(Double.parseDouble(s.trim()));
            } catch (Throwable ignored2) {
                return def;
            }
        }
    }

    /** Pure unit-testable resolver for all 26 Q05 vehicle rules. prevVal == null means initial value. */
    public static TriggerResult resolveVhalTransition(
            int propId, int areaId, String prevVal, String newVal, StateTracker st, long nowMs) {
        if (newVal == null || st == null) return null;

        // Track background states even on initial snapshot (prevVal == null)
        if (propId == 0x11400409) { // IGNITION_STATE (1=LOCK, 2=OFF, 3=ACC, 4=ON, 5=START)
            int nv = parseIntSafe(newVal, st.ignitionState);
            int pv = (prevVal == null) ? nv : parseIntSafe(prevVal, nv);
            st.ignitionState = nv;
            if (nv >= 4) {
                if (prevVal == null || pv < 4) st.lastIgnOnMs = nowMs;
            }
            if (prevVal == null) {
                st.wasIgnOn = (nv >= 4);
                return null;
            }
            if (pv < 4 && nv >= 4) {
                st.wasIgnOn = true;
                if (st.allowCooldown("ign_on", 5000L, nowMs)) {
                    return new TriggerResult("ignition", "v21_ready", "车辆上电就绪");
                }
                return null;
            }
            // Q05 powers off in two steps: 4 -> 3 (ACC) -> 2 (OFF), so track wasIgnOn!
            if (nv < 4) {
                st.closeFollowActive = false;
                st.fcwAebActive = false;
                st.pendingL2Ready = false;
                st.pendingL2ReadyAtMs = 0L;
            }
            if (st.wasIgnOn && nv <= 2) {
                st.wasIgnOn = false;
                if (st.hasAnyWindowOpen() && st.allowCooldown("win_open", 5000L, nowMs)) {
                    return new TriggerResult("window_open", "v07_win_open", "下电未关车窗");
                }
                if (st.allowCooldown("ign_off", 5000L, nowMs)) {
                    return new TriggerResult("ignition", "v21_off", "车辆下电");
                }
            }
            return null;
        }
        if (propId == 0x13400BC0) { // WINDOW_POS (areas 16/64/256/1024)
            int nv = parseIntSafe(newVal, 0);
            if (nv >= 0 && nv < 255) st.windowPos.put(Integer.valueOf(areaId), Integer.valueOf(nv));
            return null;
        }
        if (propId == 0x11400400) { // GEAR_SELECTION (4=P, 2=R, 1=N, 8=D; ignore 0 transient)
            int nv = parseIntSafe(newVal, 0);
            int pv = (prevVal == null) ? nv : parseIntSafe(prevVal, nv);
            if (nv > 0) {
                st.gear = nv;
                if (nv != 8) {
                    st.pendingL2Ready = false;
                    st.pendingL2ReadyAtMs = 0L;
                }
            }
            if (prevVal == null || nv == pv || nv == 0) return null;
            if (nv == 2) return new TriggerResult("gear_shift", "v16_r", "挂入倒挡");
            if (nv == 4) return new TriggerResult("gear_shift", "v16_p", "挂入驻车挡");
            if (nv == 8) return new TriggerResult("gear_shift", "v16_d", "挂入前进挡");
            return null;
        }
        if (propId == 0x21403404) { // ADAS_ACC_IACCHWA_MODE (0=OFF, 1=STANDBY[white wheel], 2=PASSIVE, 3=ACTIVE, 4=SUSPEND)
            int nv = parseIntSafe(newVal, 0);
            int pv = (prevVal == null) ? nv : parseIntSafe(prevVal, nv);
            st.l2Mode = nv;
            if (prevVal == null) {
                st.pendingL2Ready = false;
                st.pendingL2ReadyAtMs = 0L;
                return null;
            }
            if (pv == 1 && (nv == 2 || nv == 0)) {
                st.lastL2StandbyExitMs = nowMs;
            }
            if (nv != 1) {
                st.pendingL2Ready = false;
                st.pendingL2ReadyAtMs = 0L;
            }
            boolean wasActive = isL2ActiveMode(pv);
            boolean nowActive = isL2ActiveMode(nv);
            if (!wasActive && nowActive) {
                st.pendingAccTrigger = null;
                st.pendingAccReadyAtMs = 0L;
                st.pendingL2Ready = false;
                st.pendingL2ReadyAtMs = 0L;
                return new TriggerResult("adas_l2", "v08_on", "L2 辅助驾驶已启动");
            }
            if (wasActive && !nowActive) {
                st.pendingAccTrigger = null;
                st.pendingAccReadyAtMs = 0L;
                st.pendingL2Ready = false;
                st.pendingL2ReadyAtMs = 0L;
                st.lastL2ExitMs = nowMs;
                return new TriggerResult("adas_l2", "v08_off", "L2 辅助驾驶已退出");
            }
            // True L2 Ready = white steering wheel icon ON (0=OFF or 2=PASSIVE -> 1=STANDBY).
            // Never trigger on L2 exit (3/4 -> 1), never in P/R/N gear, never after brief <6s brake-tap drop,
            // and require continuous 2.5s stability in STANDBY before speaking.
            boolean enteredStandby = (pv == 0 || pv == 2) && nv == 1;
            boolean gearOk = (st.gear == 8 || st.gear == -1);
            boolean awayFromL2Exit = (nowMs - st.lastL2ExitMs) >= 15_000L;
            boolean awayFromBriefDrop = (nowMs - st.lastL2StandbyExitMs) >= 6_000L;
            if (enteredStandby
                    && st.ignitionState >= 4
                    && (nowMs - st.lastIgnOnMs) >= 5_000L
                    && gearOk
                    && awayFromL2Exit
                    && awayFromBriefDrop) {
                st.pendingL2Ready = true;
                st.pendingL2ReadyAtMs = nowMs + L2_READY_STABLE_MS;
            }
            return null;
        }
        if (propId == 0x21401327) { // ADAS_ACC_WORK_MODE (0=OFF, 1=PASSIVE/brake, 2=STANDBY, 3..5=ACC ACTIVE, 6=FAILURE)
            int nv = parseIntSafe(newVal, 0);
            int pv = (prevVal == null) ? nv : parseIntSafe(prevVal, nv);
            st.accMode = nv;
            if (prevVal == null) return null;
            boolean wasActive = isAccActiveMode(pv);
            boolean nowActive = isAccActiveMode(nv);
            if (!wasActive && nowActive) {
                if (isL2ActiveMode(st.l2Mode)) return null;
                st.pendingAccTrigger = new TriggerResult("adas_acc", "v09_on", "ACC 自适应巡航已启动");
                st.pendingAccReadyAtMs = nowMs + ACC_L2_ARBITER_DELAY_MS;
                return null;
            }
            if (wasActive && !nowActive) {
                if ((nowMs - st.lastL2ExitMs) <= 450L) return null;
                st.pendingAccTrigger = new TriggerResult("adas_acc", "v09_off", "ACC 自适应巡航已退出");
                st.pendingAccReadyAtMs = nowMs + ACC_L2_ARBITER_DELAY_MS;
                return null;
            }
            return null;
        }
        if (prevVal == null) return null;

        // ---- Doors, Trunk, Lock, Seatbelt ----
        if (propId == 0x16400B00) { // DOOR_POS (1=closed, 2=open; Q05 VehicleAreaDoor.REAR = 0x2000)
            int pv = parseIntSafe(prevVal, -1);
            int nv = parseIntSafe(newVal, -1);
            if (pv == nv || (nv != 1 && nv != 2)) return null;
            boolean open = (nv == 2);
            if (areaId == 1) return new TriggerResult("door_fl", open ? "v01_open" : "v01_close", open ? "主驾门打开" : "主驾门关闭");
            if (areaId == 4) return new TriggerResult("door_fr", open ? "v02_open" : "v02_close", open ? "副驾门打开" : "副驾门关闭");
            if (areaId == 16) return new TriggerResult("door_rear", open ? "v03_rl_open" : "v03_rl_close", open ? "左后门打开" : "左后门关闭");
            if (areaId == 64) return new TriggerResult("door_rear", open ? "v03_rr_open" : "v03_rr_close", open ? "右后门打开" : "右后门关闭");
            if (areaId == 0x2000 || areaId == 0x20000000) {
                return new TriggerResult("trunk", open ? "v04_open" : "v04_close", open ? "后备箱打开" : "后备箱关闭");
            }
            return null;
        }
        if (propId == 0x16200B02) { // DOOR_LOCK (false=unlocked, true=locked)
            if (areaId != 1 && areaId != 4) return null;
            boolean locked = "true".equalsIgnoreCase(newVal.trim());
            boolean wasLocked = "true".equalsIgnoreCase(prevVal.trim());
            if (locked == wasLocked) return null;
            st.lastDoorLockChangeMs = nowMs;
            st.hazardSyncCycles = 0;
            if (locked && st.hasAnyWindowOpen() && st.allowCooldown("win_lock", 4000L, nowMs)) {
                return new TriggerResult("window_open", "v07_win_open", "锁车未关车窗");
            }
            if (!st.allowCooldown("door_lock_" + locked, 900L, nowMs)) return null;
            return new TriggerResult("door_lock", locked ? "v05_lock" : "v05_unlock", locked ? "车门已落锁" : "车门已解锁");
        }
        if (propId == 0x29403429) { // BODY_BUCKLE_SWITCH_STATUS (0=buckled, 1=unbuckled; filter 2.5s ign-on glitch!)
            if (!isIgnitionSettled(st, nowMs)) return null;
            int pv = parseIntSafe(prevVal, -1);
            int nv = parseIntSafe(newVal, -1);
            if (pv == nv || (nv != 0 && nv != 1)) return null;
            boolean unbuckled = (nv == 1);
            if (areaId == 0) {
                return new TriggerResult("seatbelt", unbuckled ? "v06_drv_off" : "v06_drv_on",
                        unbuckled ? "主驾安全带解开" : "主驾安全带系好");
            }
            if (areaId == 1) {
                return new TriggerResult("seatbelt", unbuckled ? "v06_pas_off" : "v06_pas_on",
                        unbuckled ? "副驾安全带解开" : "副驾安全带系好");
            }
            return null;
        }

        // ---- ADAS: Lane Depart, Hands-On, Front Start, Close-Follow, FCW/AEB, HDC/ESC ----
        if (propId == 0x21703455) { // ADAS_LANE_STATUS [b0,b1, leftLane, rightLane, b4, b5] — LDW only (L2 ready uses 0x21403404 == 1)
            int[] p = parseIntArrayString(prevVal);
            int[] n = parseIntArrayString(newVal);
            if (p == null || n == null || p.length < 4 || n.length < 4) return null;
            if (st.ignitionState >= 4 && p[2] != 3 && n[2] == 3 && st.allowCooldown("ldw_l", 3500L, nowMs)) {
                return new TriggerResult("lane_depart", "v10_left", "左侧压线报警");
            }
            if (st.ignitionState >= 4 && p[3] != 3 && n[3] == 3 && st.allowCooldown("ldw_r", 3500L, nowMs)) {
                return new TriggerResult("lane_depart", "v10_right", "右侧压线报警");
            }
            return null;
        }
        if (propId == 0x21413405) { // ADAS_HANDS_EYES_ON_REQ: OEM HandEyesSoffNotify checks arr[5] == 1 || 2 while ACC/L2 on!
            int[] p = parseIntArrayString(prevVal);
            int[] n = parseIntArrayString(newVal);
            if (p != null && n != null && p.length >= 6 && n.length >= 6
                    && (isL2ActiveMode(st.l2Mode) || isAccActiveMode(st.accMode))
                    && p[5] == 0 && (n[5] == 1 || n[5] == 2)) {
                if (st.allowCooldown("hands_on", 6000L, nowMs)) {
                    return new TriggerResult("hands_on", "v12_hands", "请握紧方向盘");
                }
            }
            return null;
        }
        if (propId == 0x214034A9) { // ACC_VEHICLE_START_REMIND_STS: OEM VehicleStartWarning checks val == 3 (2=stopped standby!)
            if (st.ignitionState >= 4 && parseIntSafe(prevVal, 0) != 3 && parseIntSafe(newVal, 0) == 3
                    && st.allowCooldown("front_start", 5000L, nowMs)) {
                return new TriggerResult("front_start", "v13_go", "前车已起步");
            }
            return null;
        }
        if (propId == 0x214112D1) { // ACC_WARNING_STATE (int[5]: level 1=close follow, level>=2 or [3]/[4]>0=FCW/AEB!)
            int[] p = parseIntArrayString(prevVal);
            int[] n = parseIntArrayString(newVal);
            int maxN = maxPositive(n);
            boolean urgentFcw = (maxN >= 2) || (n != null && ((n.length >= 4 && n[3] > 0) || (n.length >= 5 && n[4] > 0)));
            if (st.ignitionState >= 4 && urgentFcw) {
                st.fcwAebActive = true;
                st.fcwAebUntilMs = nowMs + 2800L;
                st.closeFollowActive = false;
                if (!hasAnyNonZero(p) && st.allowCooldown("fcw", 4000L, nowMs)) {
                    return new TriggerResult("fcw_aeb", "v14_fcw", "前方碰撞预警");
                }
            } else if (st.ignitionState >= 4 && maxN == 1) {
                st.closeFollowActive = true;
                st.closeFollowUntilMs = nowMs + 3500L;
                st.fcwAebActive = false;
            } else if (maxN == 0) {
                st.closeFollowActive = false;
                st.fcwAebActive = false;
            }
            return null;
        }
        if (propId == 0x214112D4) { // ADAS_TARGET_RANGE (int[2]: >0 && <=12m -> close follow!)
            int[] n = parseIntArrayString(newVal);
            if (st.ignitionState >= 4 && n != null && n.length >= 1) {
                if (n[0] > 0 && n[0] <= 12) {
                    st.closeFollowActive = true;
                    st.closeFollowUntilMs = nowMs + 3000L;
                } else if (n[0] <= 0 || n[0] > 15) {
                    st.closeFollowActive = false;
                }
            }
            return null;
        }
        if (propId == 0x214012E5 || propId == 0x21403430 || propId == 0x21200FD0) {
            // APA_LAEB_NOTICE / ADAS_EMERGENCY_RECORD_REQ / DRIVE_RADAR_CRASH_OUTPUT_STATE
            boolean active = (propId == 0x21200FD0)
                    ? "true".equalsIgnoreCase(newVal.trim())
                    : (parseIntSafe(newVal, 0) > 0);
            boolean wasActive = (propId == 0x21200FD0)
                    ? "true".equalsIgnoreCase(prevVal.trim())
                    : (parseIntSafe(prevVal, 0) > 0);
            if (st.ignitionState >= 4 && active) {
                st.fcwAebActive = true;
                st.fcwAebUntilMs = nowMs + 3000L;
                if (!wasActive && st.allowCooldown("aeb", 4000L, nowMs)) {
                    return new TriggerResult("fcw_aeb", "v14_aeb", "紧急制动介入");
                }
            }
            return null;
        }
        if (propId == 0x214012F0) { // ADAS_HDC_CONTROL_ON: OEM DrivePresenterImpl -> 2=ON, 1=OFF (ignore 0 boot glitch!)
            int pv = parseIntSafe(prevVal, 0);
            int nv = parseIntSafe(newVal, 0);
            if (!isIgnitionSettled(st, nowMs) || pv == 0 || nv == 0) return null;
            if (pv == 1 && nv == 2 && st.allowCooldown("hdc_on", 2000L, nowMs)) {
                return new TriggerResult("hdc_esc", "v15_hdc_on", "陡坡缓降开启");
            }
            if (pv == 2 && nv == 1 && st.allowCooldown("hdc_off", 2000L, nowMs)) {
                return new TriggerResult("hdc_esc", "v15_hdc_off", "陡坡缓降关闭");
            }
            return null;
        }
        if (propId == 0x21401000) { // DRIVE_ESC_ON: OEM DrivePresenterImpl -> 2=ESC ON, 1=ESC OFF!
            int pv = parseIntSafe(prevVal, 0);
            int nv = parseIntSafe(newVal, 0);
            if (st.ignitionState >= 4 && (nowMs - st.lastIgnOnMs) >= 5000L
                    && pv == 2 && nv == 1 && st.allowCooldown("esc_off", 3000L, nowMs)) {
                return new TriggerResult("hdc_esc", "v15_esc_off", "车身稳定系统关闭");
            }
            return null;
        }

        // ---- EPB, AutoHold, Engine, Drive Mode, Low Power (gear 0x11400400 handled above) ----
        if (propId == 0x11200403) { // PARKING_BRAKE_AUTO_APPLY (0x11200402 on Q05 is FOOT BRAKE PEDAL — strictly excluded!)
            boolean on = "true".equalsIgnoreCase(newVal.trim());
            boolean wasOn = "true".equalsIgnoreCase(prevVal.trim());
            if (on == wasOn) return null;
            return new TriggerResult("epb", on ? "v17_on" : "v17_off", on ? "电子手刹拉起" : "电子手刹解除");
        }
        if (propId == 0x21413457) { // DRIVE_AUTO_HOLD ([0,1,0]=standby -> [1,0,0]=HOLD ACTIVE while ign>=4!)
            int[] p = parseIntArrayString(prevVal);
            int[] n = parseIntArrayString(newVal);
            if (st.ignitionState >= 4 && p != null && n != null && p.length >= 2 && n.length >= 1
                    && p[0] == 0 && p[1] == 1 && n[0] == 1) {
                if (st.allowCooldown("auto_hold", 3000L, nowMs)) {
                    return new TriggerResult("auto_hold", "v18_on", "自动驻车生效");
                }
            }
            return null;
        }
        if (propId == 0x21400FA3) { // DRIVE_ENGINE_STATUS (0=off, 1=cranking, 2=running)
            if (!isIgnitionSettled(st, nowMs)) return null;
            int pv = parseIntSafe(prevVal, 0);
            int nv = parseIntSafe(newVal, 0);
            // Shared 30s debounce across BOTH engine start and stop to prevent PHEV cycling voice spam
            if (pv != 2 && nv == 2 && st.allowCooldown("engine_state_any", ENGINE_STATE_DEBOUNCE_MS, nowMs)) {
                return new TriggerResult("engine_state", "v19_on", "发动机已启动");
            }
            if (pv == 2 && nv == 0 && st.allowCooldown("engine_state_any", ENGINE_STATE_DEBOUNCE_MS, nowMs)) {
                return new TriggerResult("engine_state", "v19_off", "发动机熄火纯电行驶");
            }
            return null;
        }
        if (propId == 0x21403474) { // PHEV_DRV_MODE 动力模式：1=纯电EV, 2=混动HEV, 5=智能SMART, 6=强制保电, 7=增程PHEV
            int pv = parseIntSafe(prevVal, 0);
            int nv = parseIntSafe(newVal, 0);
            if (st.ignitionState < 4 || pv <= 0 || nv == pv) return null;
            if (nv == Q05VhalBridge.PHEV_ENERGY_EV) return new TriggerResult("drive_mode", "v20_ev", "纯电模式");
            if (nv == Q05VhalBridge.PHEV_ENERGY_HEV) return new TriggerResult("drive_mode", "v20_hev", "混动模式");
            if (nv == Q05VhalBridge.PHEV_ENERGY_SMART) return new TriggerResult("drive_mode", "v20_smart", "智能模式");
            if (nv == Q05VhalBridge.PHEV_ENERGY_PHEV) return new TriggerResult("drive_mode", "v20_range", "增程模式");
            if (nv == Q05VhalBridge.PHEV_ENERGY_FORCE_SAVE) return new TriggerResult("drive_mode", "v20_save", "强制保电");
            return null;
        }
        if (propId == 0x214034B4) { // EV_REMAINING (km)
            int pv = parseIntSafe(prevVal, 99);
            int nv = parseIntSafe(newVal, 99);
            if (st.ignitionState >= 4 && pv > 20 && nv > 0 && nv <= 20 && st.allowCooldown("ev_low", 300_000L, nowMs)) {
                return new TriggerResult("low_power", "v22_ev_low", "纯电续航偏低");
            }
            return null;
        }

        // ---- Hazard, Lights, HVAC Recirc, General Vehicle Warning ----
        if (propId == 0x21400A35 || propId == 0x21400A37) { // TURN_LEFT / TURN_RIGHT -> dual hazard (require >=2 sync cycles!)
            boolean on = parseIntSafe(newVal, 0) == 1;
            if (propId == 0x21400A35) {
                st.turnLeftOn = on;
                if (on) st.turnLeftOnMs = nowMs;
            } else {
                st.turnRightOn = on;
                if (on) st.turnRightOnMs = nowMs;
            }
            // Suppress single lock/unlock flash within 2.5s of door lock/unlock
            if (st.turnLeftOn && st.turnRightOn && Math.abs(st.turnLeftOnMs - st.turnRightOnMs) <= 220L) {
                if ((nowMs - st.lastDoorLockChangeMs) > 2500L) {
                    if (st.lastHazardSyncMs > 0L && (nowMs - st.lastHazardSyncMs) <= 2200L) {
                        st.hazardSyncCycles++;
                    } else {
                        st.hazardSyncCycles = 1;
                    }
                    st.lastHazardSyncMs = nowMs;
                    if (st.hazardSyncCycles >= 2 && !st.hazardActive && st.allowCooldown("hazard_on", 4000L, nowMs)) {
                        st.hazardActive = true;
                        return new TriggerResult("hazard", "v23_on", "双闪警示灯开启");
                    }
                }
            } else if (!st.turnLeftOn && !st.turnRightOn && st.hazardActive
                    && (nowMs - Math.max(st.turnLeftOnMs, st.turnRightOnMs)) >= 1400L) {
                st.hazardActive = false;
                st.hazardSyncCycles = 0;
                if (st.allowCooldown("hazard_off", 3000L, nowMs)) {
                    return new TriggerResult("hazard", "v23_off", "双闪警示灯关闭");
                }
            }
            return null;
        }
        if (propId == 0x11400E11 && isIgnitionSettled(st, nowMs) && parseIntSafe(prevVal, 0) == 0 && parseIntSafe(newVal, 0) == 1) {
            if (st.allowCooldown("high_beam", 3000L, nowMs)) return new TriggerResult("lights", "v24_high_on", "远光灯开启");
        }
        if (propId == 0x11400E10 && isIgnitionSettled(st, nowMs) && parseIntSafe(prevVal, 0) == 0 && parseIntSafe(newVal, 0) == 1) {
            if (st.allowCooldown("low_beam", 3000L, nowMs)) return new TriggerResult("lights", "v24_low_on", "近光灯开启");
        }
        if (propId == 0x11200407 && isIgnitionSettled(st, nowMs) && "false".equalsIgnoreCase(prevVal.trim()) && "true".equalsIgnoreCase(newVal.trim())) {
            if (st.allowCooldown("night_mode", 5000L, nowMs)) return new TriggerResult("lights", "v24_night", "夜间灯光模式");
        }
        if (propId == 0x15400508 && isIgnitionSettled(st, nowMs)) { // HVAC_RECIRC_ON: OEM RecircMode 0/5=INNER, 1/4=OUTSIDE!
            int pv = parseIntSafe(prevVal, -1);
            int nv = parseIntSafe(newVal, -1);
            boolean prevIn = (pv == 0 || pv == 5);
            boolean prevOut = (pv == 1 || pv == 4);
            boolean nowIn = (nv == 0 || nv == 5);
            boolean nowOut = (nv == 1 || nv == 4);
            if (!prevIn && nowIn && st.allowCooldown("recirc_in", 800L, nowMs)) {
                return new TriggerResult("hvac_recirc", "v25_in", "空调内循环");
            }
            if (!prevOut && nowOut && st.allowCooldown("recirc_out", 800L, nowMs)) {
                return new TriggerResult("hvac_recirc", "v25_out", "空调外循环");
            }
            return null;
        }
        if (propId == 0x21413444 && st.ignitionState >= 4) { // IP_WARNING_MSG_NUM (true cluster warning!)
            int[] p = parseIntArrayString(prevVal);
            int[] n = parseIntArrayString(newVal);
            if (!hasAnyNonZero(p) && hasAnyNonZero(n) && st.allowCooldown("veh_warn", 10_000L, nowMs)) {
                return new TriggerResult("veh_warning", "v26_warn", "车辆综合异常告警");
            }
            return null;
        }
        if (propId == 0x29403432 && st.ignitionState >= 4 && (nowMs - st.lastIgnOnMs) >= 15_000L) {
            // FAULT_SYSTEM_CODE_INFO_NEW: genuine VehicleFaultInfo areas only (exclude area=16 L2 indicator & boot areas 4/6/8)
            boolean realFaultArea = (areaId == 3 || areaId == 5 || areaId == 7 || areaId == 9
                    || (areaId >= 0xF0 && areaId <= 0xF7));
            if (realFaultArea && parseIntSafe(prevVal, 0) == 0 && parseIntSafe(newVal, 0) > 0
                    && st.allowCooldown("veh_warn", 10_000L, nowMs)) {
                return new TriggerResult("veh_warning", "v26_warn", "车辆综合异常告警");
            }
        }
        return null;
    }

    private static volatile SmartBroadcastEngine sInstance;

    public static SmartBroadcastEngine getInstance() {
        SmartBroadcastEngine cur = sInstance;
        if (cur == null) {
            synchronized (SmartBroadcastEngine.class) {
                cur = sInstance;
                if (cur == null) {
                    cur = new SmartBroadcastEngine();
                    sInstance = cur;
                }
            }
        }
        return cur;
    }

    private final StateTracker state = new StateTracker();
    private final Handler arbiterHandler = new Handler(Looper.getMainLooper());
    private volatile Context lastAppCtx = null;
    private volatile String lastTriggerInfo = "等待触发（所有规则默认关闭）";
    private volatile int triggerCount = 0;

    private final Runnable pendingAccFlushTask = new Runnable() {
        @Override
        public void run() {
            Context app = lastAppCtx;
            if (app == null) return;
            TriggerResult deferred;
            int snapAcc, snapL2;
            boolean snapFollow, snapFcw;
            synchronized (SmartBroadcastEngine.this) {
                long now = System.currentTimeMillis();
                decayTimedGlowAlerts(state, now);
                deferred = pollPendingDeferred(state, now);
                snapAcc = state.accMode;
                snapL2 = state.l2Mode;
                snapFollow = state.closeFollowActive;
                snapFcw = state.fcwAebActive;
            }
            AccEdgeGlowOverlay.getInstance().onLiveSceneStates(app, snapAcc, snapL2, snapFollow, snapFcw);
            if (deferred != null) {
                dispatchTrigger(app, deferred, 0x21401327, "deferred", "acc=" + snapAcc + ",l2=" + snapL2);
            }
        }
    };

    private final Runnable glowAlertDecayTask = new Runnable() {
        @Override
        public void run() {
            Context app = lastAppCtx;
            if (app == null) return;
            int snapAcc, snapL2;
            boolean snapFollow, snapFcw;
            synchronized (SmartBroadcastEngine.this) {
                decayTimedGlowAlerts(state, System.currentTimeMillis());
                snapAcc = state.accMode;
                snapL2 = state.l2Mode;
                snapFollow = state.closeFollowActive;
                snapFcw = state.fcwAebActive;
            }
            AccEdgeGlowOverlay.getInstance().onLiveSceneStates(app, snapAcc, snapL2, snapFollow, snapFcw);
        }
    };

    private final Runnable hazardOffCheckTask = new Runnable() {
        @Override
        public void run() {
            Context app = lastAppCtx;
            if (app == null) return;
            TriggerResult offRes;
            synchronized (SmartBroadcastEngine.this) {
                offRes = pollHazardOff(state, System.currentTimeMillis());
            }
            if (offRes != null) {
                dispatchTrigger(app, offRes, 0x21400A35, "hazard_on", "hazard_off");
            }
        }
    };

    private final Runnable pendingL2ReadyTask = new Runnable() {
        @Override
        public void run() {
            Context app = lastAppCtx;
            if (app == null) return;
            TriggerResult readyRes;
            synchronized (SmartBroadcastEngine.this) {
                readyRes = pollPendingL2Ready(state, System.currentTimeMillis());
            }
            if (readyRes != null) {
                dispatchTrigger(app, readyRes, 0x21403404, "passive", "standby_white_wheel");
            }
        }
    };

    private SmartBroadcastEngine() {}

    public void warmupAudio(Context ctx) {
        if (ctx == null) return;
        InterruptVoicePlayer.getInstance().preloadAllAsync(ctx, ALL_CLIP_IDS);
    }

    public synchronized void onVhalEvent(Context ctx, int propId, int areaId, String prevVal, String newVal) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        lastAppCtx = app;
        long now = System.currentTimeMillis();
        decayTimedGlowAlerts(state, now);
        TriggerResult res = resolveVhalTransition(propId, areaId, prevVal, newVal, state, now);

        // Sync 4-scene edge glow (ACC, L2, CloseFollow, FCW/AEB) cleanly without flicker!
        if (propId == 0x21403404) {
            arbiterHandler.removeCallbacks(pendingAccFlushTask);
            arbiterHandler.removeCallbacks(pendingL2ReadyTask);
            if (state.pendingL2Ready && state.pendingL2ReadyAtMs > now) {
                arbiterHandler.postDelayed(pendingL2ReadyTask, (state.pendingL2ReadyAtMs - now) + 30L);
            }
            if (!isL2ActiveMode(state.l2Mode) && isAccActiveMode(state.accMode)) {
                arbiterHandler.postDelayed(pendingAccFlushTask, ACC_L2_ARBITER_DELAY_MS + 10L);
            } else {
                AccEdgeGlowOverlay.getInstance().onLiveSceneStates(
                        app, state.accMode, state.l2Mode, state.closeFollowActive, state.fcwAebActive);
            }
        } else if (propId == 0x11400400) {
            if (!state.pendingL2Ready) {
                arbiterHandler.removeCallbacks(pendingL2ReadyTask);
            }
        } else if (propId == 0x21401327) {
            if (state.pendingAccTrigger != null) {
                arbiterHandler.removeCallbacks(pendingAccFlushTask);
                arbiterHandler.postDelayed(pendingAccFlushTask, ACC_L2_ARBITER_DELAY_MS + 10L);
            } else {
                arbiterHandler.removeCallbacks(pendingAccFlushTask);
                AccEdgeGlowOverlay.getInstance().onLiveSceneStates(
                        app, state.accMode, state.l2Mode, state.closeFollowActive, state.fcwAebActive);
            }
        } else if (propId == 0x214112D1 || propId == 0x214112D4
                || propId == 0x214012E5 || propId == 0x21403430 || propId == 0x21200FD0
                || propId == 0x11400409) {
            if (propId == 0x11400409 && !state.pendingL2Ready) {
                arbiterHandler.removeCallbacks(pendingL2ReadyTask);
            }
            AccEdgeGlowOverlay.getInstance().onLiveSceneStates(
                    app, state.accMode, state.l2Mode, state.closeFollowActive, state.fcwAebActive);
            arbiterHandler.removeCallbacks(glowAlertDecayTask);
            long nextExpiry = Math.max(state.closeFollowUntilMs, state.fcwAebUntilMs);
            if ((state.closeFollowActive || state.fcwAebActive) && nextExpiry > now) {
                arbiterHandler.postDelayed(glowAlertDecayTask, (nextExpiry - now) + 60L);
            }
        } else if (propId == 0x21400A35 || propId == 0x21400A37) {
            arbiterHandler.removeCallbacks(hazardOffCheckTask);
            if (state.hazardActive && !state.turnLeftOn && !state.turnRightOn) {
                arbiterHandler.postDelayed(hazardOffCheckTask, 1500L);
            }
        }

        if (res != null) {
            dispatchTrigger(app, res, propId, prevVal, newVal);
        }
    }

    private void dispatchTrigger(Context ctx, TriggerResult res, int propId, String prevVal, String newVal) {
        ToolboxPrefs prefs = new ToolboxPrefs(ctx);
        if (!prefs.isBroadcastRuleEnabled(res.ruleId)) {
            if ("engine_state".equals(res.ruleId)) {
                synchronized (this) {
                    state.lastFireMs.remove("engine_state_any");
                }
            } else if ("lane_ready".equals(res.ruleId)) {
                synchronized (this) {
                    state.lastFireMs.remove("lane_ready");
                }
            }
            return;
        }

        triggerCount++;
        lastTriggerInfo = "已播报：" + res.label + "（" + res.clipId + "）";
        InterruptVoicePlayer.getInstance().playInterrupt(ctx, res.clipId);
        try {
            String hex = String.format(Locale.US, "0x%08X", propId);
            CarFullLogCollector.getInstance().appendToolboxEvent(ctx,
                    "SMART_BCAST rule=" + res.ruleId + " clip=" + res.clipId + " prop=" + hex
                            + " " + prevVal + "->" + newVal);
        } catch (Throwable ignored) {
        }
    }

    public synchronized void on12vVoltageSample(Context ctx, float volts) {
        if (ctx == null || volts <= 4.0f || volts >= 11.8f) return;
        long now = System.currentTimeMillis();
        if (!state.allowCooldown("bat_12v_low", 300_000L, now)) return;
        ToolboxPrefs prefs = new ToolboxPrefs(ctx);
        if (!prefs.isBroadcastRuleEnabled("low_power")) return;
        triggerCount++;
        lastTriggerInfo = String.format(java.util.Locale.US, "已播报：12V 电压偏低 (%.1fV)", volts);
        InterruptVoicePlayer.getInstance().playInterrupt(ctx, "v22_12v_low");
    }

    public void previewClip(Context ctx, String clipId, String label) {
        if (ctx == null || clipId == null) return;
        lastTriggerInfo = "试听：" + label;
        InterruptVoicePlayer.getInstance().playInterrupt(ctx, clipId);
    }

    public String getStatusSummary(Context ctx) {
        ToolboxPrefs p = new ToolboxPrefs(ctx);
        int enabled = p.countEnabledBroadcastRules(allRuleIds());
        InterruptVoicePlayer vp = InterruptVoicePlayer.getInstance();
        String cache = vp.getLoadedCount() >= ALL_CLIP_IDS.length
                ? ("语音包已就绪 (" + ALL_CLIP_IDS.length + "条零延迟)")
                : ("语音预热 " + vp.getLoadedCount() + "/" + ALL_CLIP_IDS.length);
        return "已启用 " + enabled + "/" + RULES.length + " 项 · " + cache
                + " · 累计触发 " + triggerCount + " 次\n" + lastTriggerInfo;
    }
}
