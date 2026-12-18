package com.qiyuanq05.cube.ai;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Shader;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

import com.qiyuanq05.cube.ToolboxPrefs;

import java.util.Locale;

/**
 * Full-screen non-touchable diffused edge ambient light overlay supporting 4 independent scenes:
 *   0: ACC 自适应巡航
 *   1: L2 辅助驾驶
 *   2: 跟车距离过近
 *   3: 前车急刹 / 碰撞预警 / 主动刹车 (FCW / AEB)
 * Each scene has independent enable switch, RGB color, diffusion range (15..100), flash speed (10..100),
 * and live preview mode. Displays ONLY when an enabled scene is active or during explicit user preview.
 */
public final class AccEdgeGlowOverlay {

    public static final int SCENE_OFF = -1;
    public static final int SCENE_ACC = ToolboxPrefs.GLOW_SCENE_ACC;
    public static final int SCENE_L2 = ToolboxPrefs.GLOW_SCENE_L2;
    public static final int SCENE_CLOSE_FOLLOW = ToolboxPrefs.GLOW_SCENE_CLOSE_FOLLOW;
    public static final int SCENE_FCW_AEB = ToolboxPrefs.GLOW_SCENE_FCW_AEB;

    private static volatile AccEdgeGlowOverlay sInstance;

    public static AccEdgeGlowOverlay getInstance() {
        AccEdgeGlowOverlay cur = sInstance;
        if (cur == null) {
            synchronized (AccEdgeGlowOverlay.class) {
                cur = sInstance;
                if (cur == null) {
                    cur = new AccEdgeGlowOverlay();
                    sInstance = cur;
                }
            }
        }
        return cur;
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile int activeScene = SCENE_OFF;
    private volatile int previewScene = SCENE_OFF;
    private volatile int lastAccMode = 0;
    private volatile int lastL2Mode = 0;
    private volatile boolean lastCloseFollow = false;
    private volatile boolean lastFcwAeb = false;

    private WindowManager wm;
    private EdgeGlowView glowView;
    private boolean attached = false;

    private AccEdgeGlowOverlay() {}

    public int getActiveScene() { return activeScene; }
    public int getPreviewScene() { return previewScene; }
    public boolean isPreviewActive() { return previewScene != SCENE_OFF; }

    public static String sceneTitle(int scene) {
        switch (scene) {
            case SCENE_ACC: return "ACC 自适应巡航";
            case SCENE_L2: return "L2 辅助驾驶";
            case SCENE_CLOSE_FOLLOW: return "跟车距离过近";
            case SCENE_FCW_AEB: return "前车急刹 / 碰撞预警 / 主动刹车";
            default: return "关闭";
        }
    }

    /** Maps user range slider (15..100) to inward bezel diffusion depth in dp (16dp..110dp). */
    public static float rangeToDepthDp(int range) {
        int r = ToolboxPrefs.sanitizeGlowRange(range);
        return 16f + (r - 15) * (94f / 85f);
    }

    /** Maps user speed slider (10..100) smoothly to cycle period in ms (2600ms slow breath -> 260ms fast strobe). */
    public static long speedToPeriodMs(int speed) {
        int s = ToolboxPrefs.sanitizeGlowSpeed(speed);
        double frac = (s - 10) / 90.0;
        long ms = Math.round(2600.0 * Math.pow(260.0 / 2600.0, frac));
        return Math.max(240L, Math.min(2600L, ms));
    }

    public static String describeSpeed(int speed) {
        int s = ToolboxPrefs.sanitizeGlowSpeed(speed);
        float sec = speedToPeriodMs(s) / 1000f;
        String tag = s >= 75 ? "急闪" : (s >= 50 ? "快闪" : "呼吸");
        return String.format(Locale.US, "%d%% (%.2fs %s)", s, sec, tag);
    }

    /**
     * Pure unit-testable scene priority resolver.
     * Displays ONLY for the 4 requested scenes (FCW/AEB > CloseFollow > L2 > ACC); OFF otherwise!
     */
    public static int resolveDesiredScene(
            int accMode, int l2Mode, boolean closeFollowActive, boolean fcwAebActive,
            boolean accEnabled, boolean l2Enabled, boolean closeFollowEnabled, boolean fcwAebEnabled) {
        if (fcwAebActive && fcwAebEnabled) return SCENE_FCW_AEB;
        if (closeFollowActive && closeFollowEnabled) return SCENE_CLOSE_FOLLOW;
        boolean l2On = SmartBroadcastEngine.isL2ActiveMode(l2Mode);
        boolean accOn = SmartBroadcastEngine.isAccActiveMode(accMode);
        if (l2On) return l2Enabled ? SCENE_L2 : SCENE_OFF;
        if (accOn) return accEnabled ? SCENE_ACC : SCENE_OFF;
        return SCENE_OFF;
    }

    public void onLiveSceneStates(final Context ctx, final int accMode, final int l2Mode,
                                  final boolean closeFollowActive, final boolean fcwAebActive) {
        lastAccMode = accMode;
        lastL2Mode = l2Mode;
        lastCloseFollow = closeFollowActive;
        lastFcwAeb = fcwAebActive;
        if (ctx == null || previewScene != SCENE_OFF) return;
        applyLiveFromCurrentState(ctx.getApplicationContext());
    }

    public void syncFromPrefs(final Context ctx) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        int pv = previewScene;
        if (pv != SCENE_OFF) {
            ToolboxPrefs p = new ToolboxPrefs(app);
            final int rgb = p.getGlowSceneColor(pv);
            final int range = p.getGlowSceneRange(pv);
            final int speed = p.getGlowSceneSpeed(pv);
            mainHandler.post(new Runnable() {
                @Override public void run() { applyStyleOnMain(app, pv, rgb, range, speed); }
            });
            return;
        }
        applyLiveFromCurrentState(app);
    }

    private void applyLiveFromCurrentState(final Context app) {
        ToolboxPrefs p = new ToolboxPrefs(app);
        final int next = resolveDesiredScene(
                lastAccMode, lastL2Mode, lastCloseFollow, lastFcwAeb,
                p.isGlowSceneEnabled(SCENE_ACC),
                p.isGlowSceneEnabled(SCENE_L2),
                p.isGlowSceneEnabled(SCENE_CLOSE_FOLLOW),
                p.isGlowSceneEnabled(SCENE_FCW_AEB));
        if (next == SCENE_OFF) {
            mainHandler.post(new Runnable() {
                @Override public void run() { applyStyleOnMain(app, SCENE_OFF, 0, 45, 40); }
            });
            return;
        }
        final int rgb = p.getGlowSceneColor(next);
        final int range = p.getGlowSceneRange(next);
        final int speed = p.getGlowSceneSpeed(next);
        mainHandler.post(new Runnable() {
            @Override public void run() { applyStyleOnMain(app, next, rgb, range, speed); }
        });
    }

    /** Toggles live visual preview for one of the 4 independent scenes. */
    public String toggleScenePreview(final Context ctx, final int scene) {
        if (ctx == null) return "上下文不可用";
        final Context app = ctx.getApplicationContext();
        final int s = ToolboxPrefs.sanitizeGlowScene(scene);
        if (previewScene == s) {
            stopPreview(app);
            return "已停止「" + sceneTitle(s) + "」光圈试用";
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(app)) {
            return "未获得悬浮窗权限，请先用启源助手一键授权或开启悬浮窗";
        }
        previewScene = s;
        ToolboxPrefs p = new ToolboxPrefs(app);
        final int rgb = p.getGlowSceneColor(s);
        final int range = p.getGlowSceneRange(s);
        final int speed = p.getGlowSceneSpeed(s);
        mainHandler.post(new Runnable() {
            @Override public void run() { applyStyleOnMain(app, s, rgb, range, speed); }
        });
        return "正在试用「" + sceneTitle(s) + "」光圈（拖动滑块或选色即时生效）";
    }

    /** Live-updates preview glow style while dragging range/speed sliders or sliding RGB color wheel. */
    public void updateLivePreviewStyle(final Context ctx, final int scene, final int colorRgb,
                                       final int range, final int speed) {
        if (ctx == null) return;
        final int s = ToolboxPrefs.sanitizeGlowScene(scene);
        if (previewScene != s) return;
        final Context app = ctx.getApplicationContext();
        mainHandler.post(new Runnable() {
            @Override public void run() { applyStyleOnMain(app, s, colorRgb, range, speed); }
        });
    }

    public void stopPreview(final Context ctx) {
        previewScene = SCENE_OFF;
        if (ctx != null) {
            applyLiveFromCurrentState(ctx.getApplicationContext());
        } else {
            mainHandler.post(new Runnable() {
                @Override public void run() { applyStyleOnMain(null, SCENE_OFF, 0, 45, 40); }
            });
        }
    }

    private void applyStyleOnMain(Context appCtx, int scene, int colorRgb, int range, int speed) {
        activeScene = scene;
        if (scene == SCENE_OFF) {
            detachOverlay();
            return;
        }
        if (appCtx == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(appCtx)) return;
        ensureAttached(appCtx);
        if (glowView != null) {
            glowView.setGlowStyle(colorRgb, range, speed);
        }
    }

    @SuppressWarnings("deprecation")
    private void ensureAttached(Context appCtx) {
        if (attached && glowView != null) return;
        try {
            if (wm == null) wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return;
            glowView = new EdgeGlowView(appCtx);
            int type = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                lp.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
            wm.addView(glowView, lp);
            attached = true;
        } catch (Throwable ignored) {
            attached = false;
            glowView = null;
        }
    }

    private void detachOverlay() {
        if (!attached || wm == null || glowView == null) {
            attached = false;
            return;
        }
        try { wm.removeViewImmediate(glowView); } catch (Throwable ignored) {}
        glowView = null;
        attached = false;
    }

    /** Custom diffused ambient bezel halo View with per-scene RGB color, range, and speed. */
    private static final class EdgeGlowView extends View {
        private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float density;
        private int colorRgb = 0xFF00E8C6;
        private int rangePct = 45;
        private int speedPct = 40;
        private int lastW = 0, lastH = 0, lastColor = 0, lastRange = -1;
        private Shader shTop, shBottom, shLeft, shRight;

        EdgeGlowView(Context ctx) {
            super(ctx);
            this.density = ctx.getResources().getDisplayMetrics().density;
            rimPaint.setStyle(Paint.Style.STROKE);
        }

        void setGlowStyle(int rgb, int range, int speed) {
            int cleanRgb = 0xFF000000 | (rgb & 0x00FFFFFF);
            int cleanRange = ToolboxPrefs.sanitizeGlowRange(range);
            int cleanSpeed = ToolboxPrefs.sanitizeGlowSpeed(speed);
            if (this.colorRgb != cleanRgb || this.rangePct != cleanRange) {
                this.colorRgb = cleanRgb;
                this.rangePct = cleanRange;
                this.lastRange = -1; // force shader rebuild
            }
            this.speedPct = cleanSpeed;
            invalidate();
        }

        private float computeDepthPx(int w, int h) {
            float rawPx = rangeToDepthDp(rangePct) * density;
            return Math.min(rawPx, Math.min(w, h) * 0.34f);
        }

        private void rebuildShaders(int w, int h) {
            int r = Color.red(colorRgb), g = Color.green(colorRgb), b = Color.blue(colorRgb);
            int[] cols = new int[] {
                    Color.argb(240, r, g, b),
                    Color.argb(135, r, g, b),
                    Color.argb(46, r, g, b),
                    Color.argb(0, r, g, b)
            };
            float[] pos = new float[] { 0f, 0.30f, 0.65f, 1f };
            float dep = computeDepthPx(w, h);
            shTop = new LinearGradient(0, 0, 0, dep, cols, pos, Shader.TileMode.CLAMP);
            shBottom = new LinearGradient(0, h, 0, h - dep, cols, pos, Shader.TileMode.CLAMP);
            shLeft = new LinearGradient(0, 0, dep, 0, cols, pos, Shader.TileMode.CLAMP);
            shRight = new LinearGradient(w, 0, w - dep, 0, cols, pos, Shader.TileMode.CLAMP);
            rimPaint.setStrokeWidth(Math.max(2.5f, (1.8f + rangePct * 0.032f) * density));
            lastW = w;
            lastH = h;
            lastColor = colorRgb;
            lastRange = rangePct;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (w != lastW || h != lastH || colorRgb != lastColor || rangePct != lastRange) {
                rebuildShaders(w, h);
            }
            long t = SystemClock.uptimeMillis();
            long period = speedToPeriodMs(speedPct);
            double phase = (t % period) * (2.0 * Math.PI / (double) period);
            double wave = 0.5 + 0.5 * Math.sin(phase);
            float pulse;
            if (speedPct > 65) {
                // Crisp urgent flash pulse for high-speed warning modes
                pulse = (float) (0.12 + 0.88 * wave * wave);
            } else {
                // Smooth peripheral-friendly breathing wave
                pulse = (float) (0.30 + 0.70 * wave);
            }
            int alpha = Math.max(0, Math.min(255, Math.round(255f * pulse)));
            float dep = computeDepthPx(w, h);

            edgePaint.setAlpha(alpha);
            edgePaint.setShader(shTop);    canvas.drawRect(0, 0, w, dep, edgePaint);
            edgePaint.setShader(shBottom); canvas.drawRect(0, h - dep, w, h, edgePaint);
            edgePaint.setShader(shLeft);   canvas.drawRect(0, 0, dep, h, edgePaint);
            edgePaint.setShader(shRight);  canvas.drawRect(w - dep, 0, w, h, edgePaint);

            rimPaint.setColor(Color.argb(alpha, Color.red(colorRgb), Color.green(colorRgb), Color.blue(colorRgb)));
            canvas.drawRect(1, 1, w - 1, h - 1, rimPaint);

            postInvalidateDelayed(33L); // smooth ~30 FPS, minimal GPU load
        }
    }
}
