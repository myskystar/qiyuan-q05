package com.qiyuanq05.cube.ai;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.qiyuanq05.cube.CubeUiKit;

/**
 * Clean, transient car-friendly top-center HUD banner shown ONLY during active AI interaction
 * (wake-word triggered / voice key pressed / executing / brief reply) and auto-hidden afterward.
 * No persistent floating ball or clutter on screen.
 */
public final class AiHudOverlay {

    public interface OnActionListener {
        void onHudTapped();
    }

    private final Context appContext;
    private final WindowManager windowManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private OnActionListener actionListener;

    private LinearLayout hudContainer;
    private TextView tvHudTitle;
    private TextView tvHudBody;
    private View levelBarFill;
    private LinearLayout levelBarTrack;
    private boolean hudAttached = false;

    private final Runnable autoHideRunnable = new Runnable() {
        @Override
        public void run() {
            hideHudInternal();
        }
    };

    public AiHudOverlay(Context context) {
        this.appContext = context.getApplicationContext();
        this.windowManager = (WindowManager) appContext.getSystemService(Context.WINDOW_SERVICE);
    }

    public void setActionListener(OnActionListener listener) {
        this.actionListener = listener;
    }

    public boolean canDrawOverlay() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return true;
        }
        try {
            return Settings.canDrawOverlays(appContext);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public void showListening(final String hint) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                showHudInternal("语音聆听中",
                        hint == null ? "请说出语音指令，停顿后自动识别" : hint,
                        "#0284C7", true, 0L);
            }
        });
    }

    public void updateAudioLevel(final float level) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!hudAttached || levelBarFill == null || levelBarTrack == null) return;
                int maxW = levelBarTrack.getWidth();
                if (maxW <= 0) maxW = dp(320);
                int w = Math.max(dp(10), (int) (maxW * Math.min(1f, Math.max(0.05f, level))));
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) levelBarFill.getLayoutParams();
                lp.width = w;
                levelBarFill.setLayoutParams(lp);
            }
        });
    }

    public void showThinking(final String transcript, final String stage) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                String title = stage == null || stage.isEmpty() ? "正在处理语音指令..." : stage;
                String body = transcript == null || transcript.isEmpty() ? "正在读取车辆状态并执行控制" : "「" + transcript + "」";
                showHudInternal(title, body, "#2563EB", false, 0L);
            }
        });
    }

    public void showResult(final String title, final String reply, final boolean isError, final long autoHideMs) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                String accent = isError ? "#DC2626" : "#15803D";
                String header = (isError ? "执行异常 · " : "") + (title == null ? "启源魔方" : title);
                showHudInternal(header, reply == null ? "" : reply, accent, false, autoHideMs > 0 ? autoHideMs : 4_800L);
            }
        });
    }

    public void hideHud() {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                hideHudInternal();
            }
        });
    }

    private void showHudInternal(String title, String body, String accentHex, boolean showLevelBar, long autoHideMs) {
        mainHandler.removeCallbacks(autoHideRunnable);
        if (!canDrawOverlay() || windowManager == null) {
            if (autoHideMs > 0 || !showLevelBar) {
                try {
                    Toast.makeText(appContext, title + "：" + body, Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {
                }
            }
            return;
        }

        if (hudContainer == null) {
            buildHudView();
        }
        CubeUiKit.CubeTheme theme = CubeUiKit.CubeTheme.resolve(appContext);
        int accentCol = Color.parseColor(accentHex);
        hudContainer.setBackground(CubeUiKit.makeSurfaceDrawable(
                appContext,
                theme.dark ? Color.parseColor("#1A2438") : Color.parseColor("#FFFFFF"),
                theme.dark ? Color.parseColor("#111827") : Color.parseColor("#F3F7FC"),
                accentCol,
                accentCol,
                20,
                dp(2)));
        hudContainer.setElevation(0f);
        tvHudTitle.setTextColor(theme.textPrimary);
        tvHudBody.setTextColor(theme.textSecondary);
        GradientDrawable trackBg = new GradientDrawable();
        trackBg.setColor(theme.dark ? Color.parseColor("#1E293B") : Color.parseColor("#DCE4F0"));
        trackBg.setCornerRadius(dp(4));
        levelBarTrack.setBackground(trackBg);

        tvHudTitle.setText(title);
        tvHudBody.setText(body);
        tvHudBody.setVisibility(body == null || body.isEmpty() ? View.GONE : View.VISIBLE);
        levelBarTrack.setVisibility(showLevelBar ? View.VISIBLE : View.GONE);

        if (!hudAttached) {
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    dp(480),
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    overlayWindowType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.y = dp(24);
            try {
                windowManager.addView(hudContainer, lp);
                hudAttached = true;
            } catch (Throwable ignored) {
                hudAttached = false;
                try {
                    Toast.makeText(appContext, title + " " + body, Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored2) {
                }
            }
        }

        if (autoHideMs > 0) {
            mainHandler.postDelayed(autoHideRunnable, autoHideMs);
        }
    }

    private void hideHudInternal() {
        mainHandler.removeCallbacks(autoHideRunnable);
        if (hudAttached && hudContainer != null && windowManager != null) {
            try {
                windowManager.removeView(hudContainer);
            } catch (Throwable ignored) {
            }
            hudAttached = false;
        }
    }

    private void buildHudView() {
        hudContainer = new LinearLayout(appContext);
        hudContainer.setOrientation(LinearLayout.VERTICAL);
        hudContainer.setPadding(dp(20), dp(14), dp(20), dp(14));
        hudContainer.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (actionListener != null) {
                    actionListener.onHudTapped();
                } else {
                    hideHudInternal();
                }
            }
        });

        tvHudTitle = new TextView(appContext);
        tvHudTitle.setTextColor(Color.parseColor("#F8FAFC"));
        CubeUiKit.setSp(tvHudTitle, 16.5f);
        tvHudTitle.setTypeface(null, Typeface.BOLD);
        hudContainer.addView(tvHudTitle);

        tvHudBody = new TextView(appContext);
        tvHudBody.setTextColor(Color.parseColor("#CBD5E1"));
        CubeUiKit.setSp(tvHudBody, 14.5f);
        tvHudBody.setPadding(0, dp(6), 0, 0);
        tvHudBody.setMaxLines(4);
        hudContainer.addView(tvHudBody);

        levelBarTrack = new LinearLayout(appContext);
        levelBarTrack.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable trackBg = new GradientDrawable();
        trackBg.setColor(Color.parseColor("#1E293B"));
        trackBg.setCornerRadius(dp(4));
        levelBarTrack.setBackground(trackBg);
        LinearLayout.LayoutParams trackLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(6));
        trackLp.topMargin = dp(10);
        hudContainer.addView(levelBarTrack, trackLp);

        levelBarFill = new View(appContext);
        GradientDrawable fillBg = new GradientDrawable();
        fillBg.setColor(Color.parseColor("#22D3EE"));
        fillBg.setCornerRadius(dp(4));
        levelBarFill.setBackground(fillBg);
        levelBarTrack.addView(levelBarFill, new LinearLayout.LayoutParams(dp(24), LinearLayout.LayoutParams.MATCH_PARENT));
    }

    public void destroy() {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                hideHudInternal();
            }
        });
    }

    @SuppressWarnings("deprecation")
    private static int overlayWindowType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private int dp(int v) {
        return (int) (v * appContext.getResources().getDisplayMetrics().density + 0.5f);
    }
}
