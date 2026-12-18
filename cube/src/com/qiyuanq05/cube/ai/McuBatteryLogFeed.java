package com.qiyuanq05.cube.ai;

import android.content.Context;

import com.qiyuanq05.cube.LogNoiseFilter;
import com.qiyuanq05.cube.ToolboxPrefs;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * 轻量 MCU 12V 蓄电池电压采集器（与「全车系统日志采集」解耦）。
 *
 * 背景：12V 电压实际来自 Q05 MCU 日志 `no_rmu_bat12v=xxx`，此前只在
 * CarFullLogCollector 的全量日志采集循环里顺带解析；把全量日志默认关闭后，
 * 不写日志就不再产生电压更新，仪表盘「当前电压 / 12V 蓄电池」会一直显示待上报。
 *
 * 本类只订阅单个 MCU tag（McuDataM#2.5.0324:V），只解析电压并更新 VHAL 缓存、
 * 低电压播报规则，不落盘、不上传、不产生任何日志文件。全量日志开启时自动让位。
 */
public final class McuBatteryLogFeed {
    private static final String MCU_TAG_FILTER = "McuDataM#2.5.0324:V";
    private static final McuBatteryLogFeed INSTANCE = new McuBatteryLogFeed();

    private final Object lock = new Object();
    private volatile boolean running = false;
    private volatile Process proc;
    private Context appCtx;
    private Thread thread;

    private McuBatteryLogFeed() {
    }

    public static McuBatteryLogFeed getInstance() {
        return INSTANCE;
    }

    /** 需求触发：全量日志未开启时确保轻量电压采集在跑；全量日志已开启时无需重复启动。 */
    public static void ensureStarted(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        if (new ToolboxPrefs(app).isFullLogEnabled()) {
            INSTANCE.stop();
            return;
        }
        INSTANCE.start(app);
    }

    public boolean isRunning() {
        return running;
    }

    public void stop() {
        running = false;
        Process p = proc;
        if (p != null) {
            try {
                p.destroy();
            } catch (Throwable ignored) {
            }
            proc = null;
        }
        synchronized (lock) {
            Thread t = thread;
            if (t != null) {
                t.interrupt();
                thread = null;
            }
        }
    }

    private void start(Context app) {
        synchronized (lock) {
            if (running && thread != null && thread.isAlive()) return;
            appCtx = app;
            running = true;
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    loop();
                }
            }, "catool-mcu12v-feed");
            t.setDaemon(true);
            thread = t;
            t.start();
        }
    }

    private void loop() {
        long backoffMs = 1000L;
        while (running) {
            Context ctx = appCtx;
            if (ctx == null) break;
            if (new ToolboxPrefs(ctx).isFullLogEnabled()) {
                running = false;
                break;
            }
            Process p = null;
            BufferedReader br = null;
            try {
                p = new ProcessBuilder(
                        "logcat", "-v", "threadtime",
                        "-b", "main", "-b", "system", "-b", "crash",
                        "-s", MCU_TAG_FILTER, "*:S"
                ).redirectErrorStream(true).start();
                proc = p;
                backoffMs = 1000L;
                br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8), 4096);
                String line;
                while (running && (line = br.readLine()) != null) {
                    float v = LogNoiseFilter.extractMcuBat12vVolts(line);
                    if (!Float.isNaN(v)) {
                        Q05VhalBridge.updateMcuLogBattery12v(ctx, v);
                        try {
                            SmartBroadcastEngine.getInstance().on12vVoltageSample(ctx, v);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (br != null) {
                    try {
                        br.close();
                    } catch (Throwable ignored) {
                    }
                }
                if (p != null) {
                    try {
                        p.destroy();
                    } catch (Throwable ignored) {
                    }
                    if (proc == p) proc = null;
                }
            }
            if (!running) break;
            try {
                Thread.sleep(backoffMs);
            } catch (InterruptedException e) {
                // 被 stop() 中断则退出
                if (!running) break;
            }
            backoffMs = Math.min(backoffMs * 2L, 10_000L);
        }
    }
}
