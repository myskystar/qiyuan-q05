package com.qiyuanq05.cube;

import android.app.UiModeManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import com.qiyuanq05.cube.ai.Q05VhalBridge;

import java.lang.reflect.Method;

/**
 * Tactile dual-theme automotive HMI component system inspired by iPadOS / Liquid Glass.
 * Automatically tracks Q05 headunit day/night state (Settings.System ui_mode_real / ui_mode,
 * VHAL NIGHT_MODE 0x11200407, UiModeManager, Configuration, and persist.evs.theme.type).
 *
 * Themes:
 *   - Dark ("星曜钛灰" / Obsidian Layered Glass): deep slate ambient gradient + top-lit bevel cards
 *   - Light ("晨雾云瓷" / Alabaster Ceramic Glass): cool mist canvas + porcelain elevated surfaces
 */
public final class CubeUiKit {

    public static final class CubeTheme {
        public final boolean dark;
        public final int canvasTop, canvasMid, canvasBottom;
        public final int sidebarTop, sidebarBottom, sidebarRimTop, sidebarRimBottom;
        public final int cardTop, cardBottom, cardRimTop, cardRimBottom;
        public final int tileTop, tileBottom;
        public final int btnTop, btnBottom, btnPressed, btnStroke;
        public final int rowPressed, divider;
        public final int textPrimary, textSecondary, textTertiary;
        public final int accent, accentSoftTop, accentSoftBottom, accentBorder;
        public final int statusGreen, statusAmber, statusRed, statusCyan, statusIndigo;
        public final int pillBg, pillBorder;
        public final int switchTrackOn, switchTrackOff, switchThumbOff;
        public final int modalTop, modalBottom, inputBg, inputBorder;
        public final int primaryBtnBg, primaryBtnPressed;
        public final int dialogThemeRes;

        private CubeTheme(boolean dark) {
            this.dark = dark;
            if (dark) {
                // Calibrated strictly for standard sRGB (IEC 61966-2-1 / BT.709) automotive IPS LCD
                canvasTop = Color.parseColor("#0D1117");
                canvasMid = Color.parseColor("#101620");
                canvasBottom = Color.parseColor("#0D1117");
                sidebarTop = Color.parseColor("#141C28");
                sidebarBottom = Color.parseColor("#111823");
                sidebarRimTop = Color.parseColor("#35465E");
                sidebarRimBottom = Color.parseColor("#233042");
                cardTop = Color.parseColor("#172130");
                cardBottom = Color.parseColor("#141D2A");
                cardRimTop = Color.parseColor("#34455E");
                cardRimBottom = Color.parseColor("#233044");
                tileTop = Color.parseColor("#192434");
                tileBottom = Color.parseColor("#151E2C");
                btnTop = Color.parseColor("#1F2D42");
                btnBottom = Color.parseColor("#192537");
                btnPressed = Color.parseColor("#2A3C57");
                btnStroke = Color.parseColor("#384B66");
                rowPressed = Color.parseColor("#22324A");
                divider = Color.parseColor("#243247");
                textPrimary = Color.parseColor("#F8FAFC");
                textSecondary = Color.parseColor("#B0C0D4");
                textTertiary = Color.parseColor("#7E91AB");
                accent = Color.parseColor("#2B9AF3");
                accentSoftTop = Color.parseColor("#17324F");
                accentSoftBottom = Color.parseColor("#132942");
                accentBorder = Color.parseColor("#2B7FD1");
                statusGreen = Color.parseColor("#22C55E");
                statusAmber = Color.parseColor("#F59E0B");
                statusRed = Color.parseColor("#EF4444");
                statusCyan = Color.parseColor("#0EA5E9");
                statusIndigo = Color.parseColor("#6366F1");
                pillBg = Color.parseColor("#151F2E");
                pillBorder = Color.parseColor("#2F4058");
                switchTrackOn = Color.parseColor("#1A56DB");
                switchTrackOff = Color.parseColor("#475569");
                switchThumbOff = Color.parseColor("#E2E8F0");
                modalTop = Color.parseColor("#162030");
                modalBottom = Color.parseColor("#121B28");
                inputBg = Color.parseColor("#0D1420");
                inputBorder = Color.parseColor("#364863");
                primaryBtnBg = Color.parseColor("#1A56DB");
                primaryBtnPressed = Color.parseColor("#1E40AF");
                dialogThemeRes = android.R.style.Theme_Material_Dialog_Alert;
            } else {
                // Standard sRGB daylight palette with crisp 1px opaque borders
                canvasTop = Color.parseColor("#EDF2F7");
                canvasMid = Color.parseColor("#E7EEF6");
                canvasBottom = Color.parseColor("#EDF2F7");
                sidebarTop = Color.parseColor("#FFFFFF");
                sidebarBottom = Color.parseColor("#F8FAFD");
                sidebarRimTop = Color.parseColor("#D4DFEC");
                sidebarRimBottom = Color.parseColor("#BCCAD9");
                cardTop = Color.parseColor("#FFFFFF");
                cardBottom = Color.parseColor("#FAFCFF");
                cardRimTop = Color.parseColor("#D4DFEC");
                cardRimBottom = Color.parseColor("#BDCBDA");
                tileTop = Color.parseColor("#FFFFFF");
                tileBottom = Color.parseColor("#F9FBFE");
                btnTop = Color.parseColor("#FFFFFF");
                btnBottom = Color.parseColor("#F1F5FA");
                btnPressed = Color.parseColor("#E2EAF4");
                btnStroke = Color.parseColor("#B8C7DA");
                rowPressed = Color.parseColor("#E8EFF8");
                divider = Color.parseColor("#D8E2EE");
                textPrimary = Color.parseColor("#0F172A");
                textSecondary = Color.parseColor("#475569");
                textTertiary = Color.parseColor("#64748B");
                accent = Color.parseColor("#0066CC");
                accentSoftTop = Color.parseColor("#E8F2FC");
                accentSoftBottom = Color.parseColor("#DDEBFB");
                accentBorder = Color.parseColor("#7AB3EC");
                statusGreen = Color.parseColor("#15803D");
                statusAmber = Color.parseColor("#B45309");
                statusRed = Color.parseColor("#DC2626");
                statusCyan = Color.parseColor("#0284C7");
                statusIndigo = Color.parseColor("#4338CA");
                pillBg = Color.parseColor("#FFFFFF");
                pillBorder = Color.parseColor("#C2CFE0");
                switchTrackOn = Color.parseColor("#1A56DB");
                switchTrackOff = Color.parseColor("#94A3B8");
                switchThumbOff = Color.parseColor("#FFFFFF");
                modalTop = Color.parseColor("#FFFFFF");
                modalBottom = Color.parseColor("#F4F7FB");
                inputBg = Color.parseColor("#FFFFFF");
                inputBorder = Color.parseColor("#B4C4D8");
                primaryBtnBg = Color.parseColor("#1A56DB");
                primaryBtnPressed = Color.parseColor("#1E40AF");
                dialogThemeRes = android.R.style.Theme_Material_Light_Dialog_Alert;
            }
        }

        private static final CubeTheme DARK = new CubeTheme(true);
        private static final CubeTheme LIGHT = new CubeTheme(false);

        public static CubeTheme resolve(Context ctx) {
            return isDarkMode(ctx) ? DARK : LIGHT;
        }
    }
    private CubeUiKit() {
    }

    /**
     * Resolves Q05 headunit day/night state with verified priority:
     *   1. Settings.System "ui_mode_real" (1=day, 2=night — written by WT_IncallSetting)
     *   2. Settings.System "ui_mode" (1=day, 2=night, 0=auto -> fall through)
     *   3. VHAL NIGHT_MODE (0x11200407) when connected
     *   4. UiModeManager.getNightMode() (MODE_NIGHT_NO=1, MODE_NIGHT_YES=2)
     *   5. Configuration.UI_MODE_NIGHT_MASK & persist.evs.theme.type
     */
    public static boolean isDarkMode(Context ctx) {
        if (ctx == null) return true;
        try {
            int prefMode = new ToolboxPrefs(ctx).getThemeMode();
            if (prefMode == ToolboxPrefs.THEME_LIGHT) return false;
            if (prefMode == ToolboxPrefs.THEME_DARK) return true;
        } catch (Throwable ignored) {
        }
        return isHeadunitDarkMode(ctx);
    }

    public static boolean isHeadunitDarkMode(Context ctx) {
        if (ctx == null) return true;
        try {
            int realMode = Settings.System.getInt(ctx.getContentResolver(), "ui_mode_real", -1);
            if (realMode == 1) return false;
            if (realMode == 2) return true;
        } catch (Throwable ignored) {
        }
        try {
            int uiMode = Settings.System.getInt(ctx.getContentResolver(), "ui_mode", -1);
            if (uiMode == 1) return false;
            if (uiMode == 2) return true;
        } catch (Throwable ignored) {
        }
        try {
            Boolean vhalNight = Q05VhalBridge.getInstance(ctx).isVehicleNightMode();
            if (vhalNight != null) return vhalNight.booleanValue();
        } catch (Throwable ignored) {
        }
        try {
            UiModeManager umm = (UiModeManager) ctx.getSystemService(Context.UI_MODE_SERVICE);
            if (umm != null) {
                int nm = umm.getNightMode();
                if (nm == UiModeManager.MODE_NIGHT_NO) return false;
                if (nm == UiModeManager.MODE_NIGHT_YES) return true;
            }
        } catch (Throwable ignored) {
        }
        try {
            int cfg = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            if (cfg == Configuration.UI_MODE_NIGHT_NO) return false;
            if (cfg == Configuration.UI_MODE_NIGHT_YES) return true;
        } catch (Throwable ignored) {
        }
        String evsTheme = readSystemProp("persist.evs.theme.type");
        if ("light".equalsIgnoreCase(evsTheme)) return false;
        if ("dark".equalsIgnoreCase(evsTheme)) return true;
        return true;
    }

    private static String readSystemProp(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method get = sp.getMethod("get", String.class, String.class);
            Object v = get.invoke(null, key, "");
            return v == null ? "" : String.valueOf(v).trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** Baseline physical scale factor corresponding to user-facing 100% (calibrated to prior 150%). */
    public static final float BASE_UI_SCALE = 1.50f;

    private static volatile int sCachedScalePref = -1;

    public static void invalidateScaleCache() {
        sCachedScalePref = -1;
    }

    public static float scaleFactorForPercent(int percent) {
        int clean = ToolboxPrefs.sanitizeUiScalePercent(percent);
        return BASE_UI_SCALE * (clean / 100.0f);
    }

    public static float resolveUiScale(Context ctx) {
        if (ctx == null) return BASE_UI_SCALE;
        int pref = sCachedScalePref;
        if (pref < 0) {
            try {
                pref = new ToolboxPrefs(ctx).getUiScalePercent();
            } catch (Throwable ignored) {
                pref = ToolboxPrefs.UI_SCALE_100;
            }
            sCachedScalePref = pref;
        }
        return scaleFactorForPercent(pref);
    }

    /** Exact physical 1-dp hairline (strictly 1 physical px on Q05 160dpi, never blurred by UI scale). */
    public static int hairlinePx(Context ctx) {
        if (ctx == null) return 1;
        return Math.max(1, Math.round(ctx.getResources().getDisplayMetrics().density));
    }

    public static int dp(Context ctx, int v) {
        float d = ctx.getResources().getDisplayMetrics().density * resolveUiScale(ctx);
        return (int) (v * d + (v >= 0 ? 0.5f : -0.5f));
    }

    /** Snaps font size to exact integer physical pixels with FreeType pixel-grid hinting enabled. */
    public static void setSp(TextView tv, float baseSp) {
        Context ctx = tv.getContext();
        float px = Math.max(10f, (float) Math.round(
                baseSp * ctx.getResources().getDisplayMetrics().scaledDensity * resolveUiScale(ctx)));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
        tv.getPaint().setHinting(Paint.HINTING_ON);
        tv.setPaintFlags((tv.getPaintFlags() | Paint.ANTI_ALIAS_FLAG) & ~Paint.LINEAR_TEXT_FLAG);
    }

    static Drawable makeCanvasBackground(CubeTheme t) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { t.canvasTop, t.canvasMid, t.canvasBottom });
        d.setDither(true);
        return d;
    }

    /**
     * Pixel-snapped rounded surface: integer stroke width centered on +0.5px physical grid so
     * 1px borders land cleanly on a single pixel row (zero 2px anti-aliasing blur on 160dpi panels).
     */
    private static final class TactileSurfaceDrawable extends Drawable {
        private final int fillTop, fillBottom, strokeTop, strokeBottom;
        private final float radiusPx, strokeWidthPx;
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF fillRect = new RectF();
        private final RectF strokeRect = new RectF();

        TactileSurfaceDrawable(int fillTop, int fillBottom, int strokeTop, int strokeBottom,
                               float radiusPx, float strokeWidthPx) {
            this.fillTop = fillTop;
            this.fillBottom = fillBottom;
            this.strokeTop = strokeTop;
            this.strokeBottom = strokeBottom;
            this.radiusPx = Math.max(0f, (float) Math.round(radiusPx));
            this.strokeWidthPx = strokeWidthPx > 0f ? Math.max(1f, (float) Math.round(strokeWidthPx)) : 0f;
            this.fillPaint.setStyle(Paint.Style.FILL);
            this.strokePaint.setStyle(Paint.Style.STROKE);
            this.strokePaint.setStrokeWidth(this.strokeWidthPx);
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            if (bounds.width() <= 0 || bounds.height() <= 0) return;
            fillRect.set(bounds.left, bounds.top, bounds.right, bounds.bottom);
            float half = strokeWidthPx * 0.5f;
            strokeRect.set(bounds.left + half, bounds.top + half, bounds.right - half, bounds.bottom - half);
            fillPaint.setShader(new LinearGradient(
                    0f, bounds.top, 0f, bounds.bottom, fillTop, fillBottom, Shader.TileMode.CLAMP));
            if (strokeWidthPx > 0f && (strokeTop != 0 || strokeBottom != 0)) {
                strokePaint.setShader(new LinearGradient(
                        0f, bounds.top, 0f, bounds.bottom, strokeTop, strokeBottom, Shader.TileMode.CLAMP));
            }
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            float r = Math.min(radiusPx, Math.min(b.width(), b.height()) * 0.5f);
            canvas.drawRoundRect(fillRect, r, r, fillPaint);
            if (strokeWidthPx > 0f && (strokeTop != 0 || strokeBottom != 0)) {
                float sr = Math.max(0f, r - strokeWidthPx * 0.5f);
                canvas.drawRoundRect(strokeRect, sr, sr, strokePaint);
            }
        }

        @Override
        public void getOutline(Outline outline) {
            Rect b = getBounds();
            if (!b.isEmpty()) {
                float r = Math.min(radiusPx, Math.min(b.width(), b.height()) * 0.5f);
                outline.setRoundRect(b, r);
            }
        }

        @Override public void setAlpha(int alpha) { fillPaint.setAlpha(alpha); strokePaint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter cf) { fillPaint.setColorFilter(cf); strokePaint.setColorFilter(cf); invalidateSelf(); }
        @Override @SuppressWarnings("deprecation") public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    public static Drawable makeSurfaceDrawable(Context ctx, int fillTop, int fillBottom,
                                               int strokeTop, int strokeBottom, int radiusDp, float strokePx) {
        return new TactileSurfaceDrawable(fillTop, fillBottom, strokeTop, strokeBottom, dp(ctx, radiusDp), strokePx);
    }

    static Drawable makeSurfaceDrawable(Context ctx, int fillTop, int fillBottom,
                                        int strokeTop, int strokeBottom, int radiusDp) {
        float strokePx = (float) hairlinePx(ctx);
        return new TactileSurfaceDrawable(fillTop, fillBottom, strokeTop, strokeBottom, dp(ctx, radiusDp), strokePx);
    }

    private static void applyRoundedClip(View view, final int radiusPx) {
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                int w = v.getWidth();
                int h = v.getHeight();
                if (w > 0 && h > 0) {
                    outline.setRoundRect(0, 0, w, h, Math.min(radiusPx, Math.min(w, h) * 0.5f));
                }
            }
        });
        view.setClipToOutline(true);
    }
    static GradientDrawable roundedRect(int fillColor, int strokeColor, int strokePx, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(radiusPx);
        if (strokePx > 0 && strokeColor != 0) {
            d.setStroke(strokePx, strokeColor);
        }
        return d;
    }

    static Drawable makeClickableRowBg(Context ctx, CubeTheme t, int radiusDp) {
        StateListDrawable sld = new StateListDrawable();
        Drawable pressed = radiusDp > 0
                ? roundedRect(t.rowPressed, 0, 0, dp(ctx, radiusDp))
                : new ColorDrawable(t.rowPressed);
        sld.addState(new int[] { android.R.attr.state_pressed }, pressed);
        sld.addState(new int[] {}, new ColorDrawable(Color.TRANSPARENT));
        return sld;
    }

    static LinearLayout makeGlassSidebar(Context ctx, CubeTheme t) {
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackground(makeSurfaceDrawable(
                ctx, t.sidebarTop, t.sidebarBottom, t.sidebarRimTop, t.sidebarRimBottom, 24));
        bar.setPadding(dp(ctx, 14), dp(ctx, 18), dp(ctx, 14), dp(ctx, 16));
        return bar;
    }

    static LinearLayout makeGroupedCard(Context ctx, CubeTheme t) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(makeSurfaceDrawable(
                ctx, t.cardTop, t.cardBottom, t.cardRimTop, t.cardRimBottom, 20));
        applyRoundedClip(card, dp(ctx, 20));
        return card;
    }

    static TextView makeSectionHeader(Context ctx, CubeTheme t, String text, int topMarginDp) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(t.textSecondary);
        setSp(tv, 12.5f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setLetterSpacing(0.03f);
        tv.setPadding(dp(ctx, 14), dp(ctx, topMarginDp), dp(ctx, 14), dp(ctx, 7));
        return tv;
    }

    static View makeInsetDivider(Context ctx, CubeTheme t) {
        View v = new View(ctx);
        v.setBackgroundColor(t.divider);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, hairlinePx(ctx));
        lp.leftMargin = dp(ctx, 18);
        v.setLayoutParams(lp);
        return v;
    }

    static final class SidebarItemHolder {
        final LinearLayout root;
        final View indicator;
        final TextView label;

        SidebarItemHolder(LinearLayout root, View indicator, TextView label) {
            this.root = root;
            this.indicator = indicator;
            this.label = label;
        }
    }

    static SidebarItemHolder makeSidebarNavItem(Context ctx, CubeTheme t, String text, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(ctx, 10), 0, dp(ctx, 14), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 48));
        lp.bottomMargin = dp(ctx, 6);
        row.setLayoutParams(lp);
        row.setOnClickListener(click);

        View ind = new View(ctx);
        ind.setBackground(roundedRect(t.accent, 0, 0, dp(ctx, 3)));
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(ctx, 4), dp(ctx, 18));
        iLp.rightMargin = dp(ctx, 10);
        row.addView(ind, iLp);

        TextView tv = new TextView(ctx);
        tv.setText(text);
        setSp(tv, 15.5f);
        row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return new SidebarItemHolder(row, ind, tv);
    }
    static void styleSidebarItem(Context ctx, CubeTheme t, SidebarItemHolder item, boolean active) {
        if (active) {
            item.root.setBackground(makeSurfaceDrawable(
                    ctx, t.accentSoftTop, t.accentSoftBottom, t.accentBorder, t.accentBorder, 14));
            item.indicator.setVisibility(View.VISIBLE);
            item.label.setTextColor(t.accent);
            item.label.setTypeface(null, Typeface.BOLD);
        } else {
            item.root.setBackground(makeClickableRowBg(ctx, t, 14));
            item.indicator.setVisibility(View.INVISIBLE);
            item.label.setTextColor(t.textPrimary);
            item.label.setTypeface(null, Typeface.NORMAL);
        }
    }

    static final class MetricHolder {
        final LinearLayout root;
        final TextView tvValue;
        final TextView tvSub;

        MetricHolder(LinearLayout root, TextView tvValue, TextView tvSub) {
            this.root = root;
            this.tvValue = tvValue;
            this.tvSub = tvSub;
        }
    }

    static MetricHolder makeMetricTile(Context ctx, CubeTheme t, String title, String unit, int dotColor) {
        LinearLayout tile = new LinearLayout(ctx);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setBackground(makeSurfaceDrawable(
                ctx, t.tileTop, t.tileBottom, t.cardRimTop, t.cardRimBottom, 20));
        tile.setPadding(dp(ctx, 16), dp(ctx, 14), dp(ctx, 16), dp(ctx, 14));

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        int dotSz = Math.max(6, (dp(ctx, 7) / 2) * 2);
        View dot = new View(ctx);
        dot.setBackground(roundedRect(dotColor, 0, 0, dotSz / 2));
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dotSz, dotSz);
        dLp.rightMargin = dp(ctx, 7);
        header.addView(dot, dLp);

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText(title);
        tvTitle.setTextColor(t.textSecondary);
        setSp(tvTitle, 12.5f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        header.addView(tvTitle);
        tile.addView(header);

        TextView tvVal = new TextView(ctx);
        tvVal.setText("--");
        tvVal.setTextColor(t.textPrimary);
        setSp(tvVal, 25f);
        tvVal.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvVal.setPadding(0, dp(ctx, 8), 0, dp(ctx, 3));
        tile.addView(tvVal);

        TextView tvSub = new TextView(ctx);
        tvSub.setText(unit);
        tvSub.setTextColor(t.textTertiary);
        setSp(tvSub, 12f);
        tile.addView(tvSub);

        return new MetricHolder(tile, tvVal, tvSub);
    }

    static final class NavRowHolder {
        final LinearLayout root;
        final TextView tvTitle;
        final TextView tvValue;

        NavRowHolder(LinearLayout root, TextView tvTitle, TextView tvValue) {
            this.root = root;
            this.tvTitle = tvTitle;
            this.tvValue = tvValue;
        }
    }
    static void styleSwitch(Context ctx, Switch sw, CubeTheme t) {
        sw.setShowText(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            sw.setThumbTintList(null);
            sw.setTrackTintList(null);
        }
        int trackH = Math.max(24, (dp(ctx, 28) / 2) * 2);
        int trackW = Math.max(trackH + 14, (dp(ctx, 48) / 2) * 2);
        int radius = trackH / 2;

        GradientDrawable trackOn = new GradientDrawable();
        trackOn.setShape(GradientDrawable.RECTANGLE);
        trackOn.setCornerRadius(radius);
        trackOn.setSize(trackW, trackH);
        trackOn.setColor(t.switchTrackOn);

        GradientDrawable trackOff = new GradientDrawable();
        trackOff.setShape(GradientDrawable.RECTANGLE);
        trackOff.setCornerRadius(radius);
        trackOff.setSize(trackW, trackH);
        trackOff.setColor(t.switchTrackOff);

        StateListDrawable track = new StateListDrawable();
        track.addState(new int[] { android.R.attr.state_checked }, trackOn);
        track.addState(new int[] {}, trackOff);
        sw.setTrackDrawable(track);

        int inset = Math.max(2, dp(ctx, 3));
        int thumbSize = Math.max(16, trackH - inset * 2);

        GradientDrawable thumbOn = new GradientDrawable();
        thumbOn.setShape(GradientDrawable.OVAL);
        thumbOn.setSize(thumbSize, thumbSize);
        thumbOn.setColor(Color.WHITE);

        GradientDrawable thumbOff = new GradientDrawable();
        thumbOff.setShape(GradientDrawable.OVAL);
        thumbOff.setSize(thumbSize, thumbSize);
        thumbOff.setColor(t.switchThumbOff);

        StateListDrawable thumb = new StateListDrawable();
        thumb.addState(new int[] { android.R.attr.state_checked }, new InsetDrawable(thumbOn, inset));
        thumb.addState(new int[] {}, new InsetDrawable(thumbOff, inset));
        sw.setThumbDrawable(thumb);
    }

    static Switch addSwitchRow(Context ctx, CubeTheme t, LinearLayout group, String label, boolean checked,
                               boolean addDividerAbove, CompoundButton.OnCheckedChangeListener listener) {
        if (addDividerAbove) group.addView(makeInsetDivider(ctx, t));
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(ctx, 56));
        row.setPadding(dp(ctx, 18), dp(ctx, 8), dp(ctx, 18), dp(ctx, 8));

        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextColor(t.textPrimary);
        setSp(tv, 15.5f);
        row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = new Switch(ctx);
        sw.setChecked(checked);
        styleSwitch(ctx, sw, t);
        sw.setOnCheckedChangeListener(listener);
        row.addView(sw);

        group.addView(row);
        return sw;
    }

    static NavRowHolder addNavRow(Context ctx, CubeTheme t, LinearLayout group, String label, String initialVal,
                                  boolean addDividerAbove, View.OnClickListener click) {
        if (addDividerAbove) group.addView(makeInsetDivider(ctx, t));
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(ctx, 56));
        row.setPadding(dp(ctx, 18), dp(ctx, 10), dp(ctx, 16), dp(ctx, 10));
        if (click != null) {
            row.setBackground(makeClickableRowBg(ctx, t, 0));
            row.setOnClickListener(click);
        }

        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextColor(t.textPrimary);
        setSp(tv, 15.5f);
        row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvVal = new TextView(ctx);
        tvVal.setText(initialVal);
        tvVal.setTextColor(t.textSecondary);
        setSp(tvVal, 14f);
        tvVal.setMaxLines(1);
        tvVal.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tvVal.setPadding(dp(ctx, 10), 0, dp(ctx, 6), 0);
        LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vLp.gravity = Gravity.CENTER_VERTICAL;
        row.addView(tvVal, vLp);

        if (click != null) {
            TextView chevron = new TextView(ctx);
            chevron.setText("›");
            chevron.setTextColor(t.textTertiary);
            setSp(chevron, 20f);
            row.addView(chevron);
        }
        group.addView(row);
        return new NavRowHolder(row, tv, tvVal);
    }

    static void addKeyValueRow(Context ctx, CubeTheme t, LinearLayout group, String label, String value,
                               boolean addDividerAbove) {
        if (addDividerAbove) group.addView(makeInsetDivider(ctx, t));
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(ctx, 46));
        row.setPadding(dp(ctx, 16), dp(ctx, 9), dp(ctx, 16), dp(ctx, 9));

        TextView tvK = new TextView(ctx);
        tvK.setText(label);
        tvK.setTextColor(t.textSecondary);
        setSp(tvK, 13.5f);
        row.addView(tvK, new LinearLayout.LayoutParams(dp(ctx, 126), LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView tvV = new TextView(ctx);
        tvV.setText(value == null || value.isEmpty() ? "--" : value);
        tvV.setTextColor(t.textPrimary);
        setSp(tvV, 13.5f);
        tvV.setGravity(Gravity.END);
        row.addView(tvV, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        group.addView(row);
    }

    static Button makeActionButton(Context ctx, CubeTheme t, String text, boolean prominent) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER);
        setSp(b, 14.5f);
        b.setTypeface(null, prominent ? Typeface.BOLD : Typeface.NORMAL);
        b.setTextColor(prominent ? Color.WHITE : t.textPrimary);
        b.setPadding(dp(ctx, 14), 0, dp(ctx, 14), 0);
        b.setElevation(0f);
        b.setStateListAnimator(null);

        StateListDrawable sld = new StateListDrawable();
        if (prominent) {
            sld.addState(new int[] { android.R.attr.state_pressed },
                    roundedRect(t.primaryBtnPressed, 0, 0, dp(ctx, 14)));
            sld.addState(new int[] {},
                    roundedRect(t.primaryBtnBg, 0, 0, dp(ctx, 14)));
        } else {
            sld.addState(new int[] { android.R.attr.state_pressed },
                    makeSurfaceDrawable(ctx, t.btnPressed, t.btnPressed, t.btnStroke, t.btnStroke, 14));
            sld.addState(new int[] {},
                    makeSurfaceDrawable(ctx, t.btnTop, t.btnBottom, t.cardRimTop, t.btnStroke, 14));
        }
        b.setBackground(sld);
        return b;
    }

    static TextView makeStatusBadge(Context ctx, String text, int fgColor, int bgColor) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(fgColor);
        setSp(tv, 11.5f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setBackground(roundedRect(bgColor, 0, 0, dp(ctx, 8)));
        tv.setPadding(dp(ctx, 8), dp(ctx, 3), dp(ctx, 8), dp(ctx, 3));
        return tv;
    }
}
