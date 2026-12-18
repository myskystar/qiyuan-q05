package com.qiyuanq05.cube;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Locale;

/**
 * Interactive 2D HSV + RGB visual color wheel / picker modal in iPadOS / Liquid Glass style.
 * Supports touch-draggable Saturation/Brightness board, Rainbow Hue bar, synchronized R/G/B
 * sliders (0-255), quick presets, and real-time edge-glow preview callback.
 */
final class RgbColorPickerModal {

    interface Callback {
        void onLivePreview(int rgb);
        void onConfirm(int rgb);
    }

    private static final int[] PRESET_COLORS = new int[] {
            0xFF00E8C6, // 科技青绿
            0xFF2094FF, // 智驾电光蓝
            0xFF8B5CF6, // 极光紫
            0xFF30D158, // 护眼翠绿
            0xFFFFD60A, // 柠檬黄
            0xFFFF9F0A, // 警示琥珀橙
            0xFFFF3B30, // 紧急警示红
            0xFFE5F2FF  // 冰川白
    };

    private RgbColorPickerModal() {}

    static void show(final Activity act, final CubeUiKit.CubeTheme t, String title,
                     final int initialRgb, final Callback cb) {
        if (act == null || act.isFinishing()) return;
        final int origColor = 0xFF000000 | (initialRgb & 0x00FFFFFF);
        final float[] hsv = new float[3];
        Color.colorToHSV(origColor, hsv);
        final int[] current = new int[] { origColor };
        final boolean[] confirmed = new boolean[] { false };
        final boolean[] syncing = new boolean[] { false };

        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setPadding(dp(act, 20), dp(act, 16), dp(act, 20), dp(act, 16));

        // ---- Left column: 2D Saturation/Value Color Board + Rainbow Hue Strip ----
        LinearLayout leftCol = new LinearLayout(act);
        leftCol.setOrientation(LinearLayout.VERTICAL);

        final SatValBoardView svBoard = new SatValBoardView(act);
        svBoard.setHsv(hsv[0], hsv[1], hsv[2]);
        leftCol.addView(svBoard, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(act, 188)));

        final HueBarView hueBar = new HueBarView(act);
        hueBar.setHue(hsv[0]);
        LinearLayout.LayoutParams hueLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(act, 30));
        hueLp.topMargin = dp(act, 12);
        leftCol.addView(hueBar, hueLp);

        // Quick Preset Swatches row
        LinearLayout presetRow = new LinearLayout(act);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        presetRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams preLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        preLp.topMargin = dp(act, 12);
        leftCol.addView(presetRow, preLp);

        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.08f);
        leftLp.rightMargin = dp(act, 18);
        root.addView(leftCol, leftLp);

        // ---- Right column: Preview Swatch + HEX + R/G/B Sliders ----
        LinearLayout rightCol = new LinearLayout(act);
        rightCol.setOrientation(LinearLayout.VERTICAL);

        LinearLayout previewBox = new LinearLayout(act);
        previewBox.setOrientation(LinearLayout.HORIZONTAL);
        previewBox.setGravity(Gravity.CENTER_VERTICAL);
        previewBox.setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10));
        previewBox.setBackground(CubeUiKit.roundedRect(t.btnTop, t.btnStroke, CubeUiKit.hairlinePx(act), dp(act, 12)));

        final View swatch = new View(act);
        int swSz = dp(act, 42);
        previewBox.addView(swatch, new LinearLayout.LayoutParams(swSz, swSz));

        LinearLayout codeCol = new LinearLayout(act);
        codeCol.setOrientation(LinearLayout.VERTICAL);
        codeCol.setPadding(dp(act, 12), 0, 0, 0);
        final TextView tvHex = new TextView(act);
        tvHex.setTextColor(t.textPrimary);
        CubeUiKit.setSp(tvHex, 16f);
        tvHex.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        codeCol.addView(tvHex);

        final TextView tvRgb = new TextView(act);
        tvRgb.setTextColor(t.textSecondary);
        CubeUiKit.setSp(tvRgb, 12.5f);
        codeCol.addView(tvRgb);
        previewBox.addView(codeCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        rightCol.addView(previewBox, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        final SeekBar[] rgbBars = new SeekBar[3];
        final TextView[] rgbVals = new TextView[3];
        final String[] chNames = new String[] { "R 红", "G 绿", "B 蓝" };
        final int[] chTints = new int[] { 0xFFFF3B30, 0xFF30D158, 0xFF0A84FF };

        final Runnable refreshVisuals = new Runnable() {
            @Override
            public void run() {
                int c = current[0];
                int r = Color.red(c), g = Color.green(c), b = Color.blue(c);
                GradientDrawable gd = new GradientDrawable();
                gd.setShape(GradientDrawable.RECTANGLE);
                gd.setCornerRadius(dp(act, 10));
                gd.setColor(c);
                gd.setStroke(CubeUiKit.hairlinePx(act), t.btnStroke);
                swatch.setBackground(gd);
                tvHex.setText(String.format(Locale.US, "#%02X%02X%02X", r, g, b));
                tvRgb.setText(String.format(Locale.US, "R:%d  G:%d  B:%d", r, g, b));
                syncing[0] = true;
                try {
                    if (rgbBars[0] != null) { rgbBars[0].setProgress(r); rgbVals[0].setText(String.valueOf(r)); }
                    if (rgbBars[1] != null) { rgbBars[1].setProgress(g); rgbVals[1].setText(String.valueOf(g)); }
                    if (rgbBars[2] != null) { rgbBars[2].setProgress(b); rgbVals[2].setText(String.valueOf(b)); }
                } finally {
                    syncing[0] = false;
                }
                if (cb != null) cb.onLivePreview(c);
            }
        };

        for (int i = 0; i < 3; i++) {
            final int chIdx = i;
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(act, 12);

            LinearLayout hdr = new LinearLayout(act);
            hdr.setOrientation(LinearLayout.HORIZONTAL);
            TextView lbl = new TextView(act);
            lbl.setText(chNames[i]);
            lbl.setTextColor(chTints[i]);
            CubeUiKit.setSp(lbl, 13f);
            lbl.setTypeface(null, Typeface.BOLD);
            hdr.addView(lbl, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView val = new TextView(act);
            val.setTextColor(t.textPrimary);
            CubeUiKit.setSp(val, 13f);
            val.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            hdr.addView(val);
            rgbVals[i] = val;
            row.addView(hdr);

            SeekBar sb = new SeekBar(act);
            sb.setMax(255);
            sb.getProgressDrawable().setTint(chTints[i]);
            sb.getThumb().setTint(chTints[i]);
            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (syncing[0]) return;
                    int r = (chIdx == 0) ? progress : Color.red(current[0]);
                    int g = (chIdx == 1) ? progress : Color.green(current[0]);
                    int b = (chIdx == 2) ? progress : Color.blue(current[0]);
                    current[0] = Color.rgb(r, g, b);
                    Color.colorToHSV(current[0], hsv);
                    hueBar.setHue(hsv[0]);
                    svBoard.setHsv(hsv[0], hsv[1], hsv[2]);
                    refreshVisuals.run();
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
            rgbBars[i] = sb;
            row.addView(sb, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            rightCol.addView(row, rlp);
        }

        root.addView(rightCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // Bind 2D Saturation/Value board & Hue bar listeners
        svBoard.setListener(new SatValBoardView.OnSvChangeListener() {
            @Override public void onChange(float s, float v) {
                hsv[1] = s;
                hsv[2] = v;
                current[0] = Color.HSVToColor(hsv);
                refreshVisuals.run();
            }
        });
        hueBar.setListener(new HueBarView.OnHueChangeListener() {
            @Override public void onChange(float h) {
                hsv[0] = h;
                svBoard.setHsv(hsv[0], hsv[1], hsv[2]);
                current[0] = Color.HSVToColor(hsv);
                refreshVisuals.run();
            }
        });

        // Populate 8 preset color dots
        int dotSz = dp(act, 28);
        for (int i = 0; i < PRESET_COLORS.length; i++) {
            final int pc = PRESET_COLORS[i];
            View dot = new View(act);
            GradientDrawable gd = new GradientDrawable();
            gd.setShape(GradientDrawable.OVAL);
            gd.setColor(pc);
            gd.setStroke(CubeUiKit.hairlinePx(act), t.btnStroke);
            dot.setBackground(gd);
            dot.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    current[0] = pc;
                    Color.colorToHSV(pc, hsv);
                    hueBar.setHue(hsv[0]);
                    svBoard.setHsv(hsv[0], hsv[1], hsv[2]);
                    refreshVisuals.run();
                }
            });
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dotSz, dotSz);
            if (i > 0) dlp.leftMargin = dp(act, 8);
            presetRow.addView(dot, dlp);
        }

        refreshVisuals.run();
        Dialog dlg = CubeModalKit.showModal(act, t, title, root,
                "确定", new CubeModalKit.DialogAction() {
                    @Override public void onClick(Dialog d) {
                        confirmed[0] = true;
                        if (cb != null) cb.onConfirm(current[0]);
                        d.dismiss();
                    }
                },
                null, null, "取消");
        if (dlg != null) {
            dlg.setOnDismissListener(new DialogInterface.OnDismissListener() {
                @Override public void onDismiss(DialogInterface dialog) {
                    if (!confirmed[0] && cb != null) {
                        cb.onLivePreview(origColor);
                    }
                }
            });
        }
    }

    private static int dp(Activity act, int v) { return CubeUiKit.dp(act, v); }

    /** 2D Saturation (X) x Brightness/Value (Y) interactive touch color board. */
    private static final class SatValBoardView extends View {
        interface OnSvChangeListener { void onChange(float sat, float val); }

        private final Paint huePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint valPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringOuter = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringInner = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final float radiusPx;
        private float hue = 180f, sat = 1f, val = 1f;
        private int lastW = 0, lastH = 0;
        private float lastHue = -1f;
        private OnSvChangeListener listener;

        SatValBoardView(Context ctx) {
            super(ctx);
            float d = ctx.getResources().getDisplayMetrics().density;
            radiusPx = 12f * d;
            ringOuter.setStyle(Paint.Style.STROKE);
            ringOuter.setStrokeWidth(3f * d);
            ringOuter.setColor(Color.WHITE);
            ringInner.setStyle(Paint.Style.STROKE);
            ringInner.setStrokeWidth(1.4f * d);
            ringInner.setColor(0xBB000000);
        }

        void setListener(OnSvChangeListener l) { this.listener = l; }

        void setHsv(float h, float s, float v) {
            this.hue = Math.max(0f, Math.min(360f, h));
            this.sat = Math.max(0f, Math.min(1f, s));
            this.val = Math.max(0f, Math.min(1f, v));
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            rect.set(0, 0, w, h);
            if (w != lastW || h != lastH || hue != lastHue) {
                int pureHue = Color.HSVToColor(new float[] { hue, 1f, 1f });
                huePaint.setShader(new LinearGradient(0, 0, w, 0, Color.WHITE, pureHue, Shader.TileMode.CLAMP));
                valPaint.setShader(new LinearGradient(0, 0, 0, h, 0x00000000, Color.BLACK, Shader.TileMode.CLAMP));
                lastW = w; lastH = h; lastHue = hue;
            }
            canvas.drawRoundRect(rect, radiusPx, radiusPx, huePaint);
            canvas.drawRoundRect(rect, radiusPx, radiusPx, valPaint);

            float cx = sat * w;
            float cy = (1f - val) * h;
            float r = Math.max(8f, radiusPx * 0.72f);
            canvas.drawCircle(cx, cy, r, ringOuter);
            canvas.drawCircle(cx, cy, r + 1.8f, ringInner);
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE) {
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                int w = Math.max(1, getWidth()), h = Math.max(1, getHeight());
                sat = Math.max(0f, Math.min(1f, ev.getX() / w));
                val = Math.max(0f, Math.min(1f, 1f - (ev.getY() / h)));
                invalidate();
                if (listener != null) listener.onChange(sat, val);
                return true;
            }
            return super.onTouchEvent(ev);
        }
    }

    /** Horizontal Rainbow Hue Spectrum Strip (0..360 deg) with draggable thumb. */
    private static final class HueBarView extends View {
        interface OnHueChangeListener { void onChange(float hue); }

        private static final int[] RAINBOW = new int[] {
                0xFFFF0000, 0xFFFFFF00, 0xFF00FF00, 0xFF00FFFF, 0xFF0000FF, 0xFFFF00FF, 0xFFFF0000
        };
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private float hue = 180f;
        private int lastW = 0;
        private OnHueChangeListener listener;

        HueBarView(Context ctx) {
            super(ctx);
            float d = ctx.getResources().getDisplayMetrics().density;
            thumbFill.setColor(Color.WHITE);
            thumbStroke.setStyle(Paint.Style.STROKE);
            thumbStroke.setStrokeWidth(2f * d);
            thumbStroke.setColor(0x99000000);
        }

        void setListener(OnHueChangeListener l) { this.listener = l; }

        void setHue(float h) {
            this.hue = Math.max(0f, Math.min(360f, h));
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (w != lastW) {
                barPaint.setShader(new LinearGradient(0, 0, w, 0, RAINBOW, null, Shader.TileMode.CLAMP));
                lastW = w;
            }
            float pad = h * 0.22f;
            rect.set(0, pad, w, h - pad);
            float r = (h - 2f * pad) * 0.5f;
            canvas.drawRoundRect(rect, r, r, barPaint);

            float cx = Math.max(h * 0.45f, Math.min(w - h * 0.45f, (hue / 360f) * w));
            float cy = h * 0.5f;
            float tr = h * 0.44f;
            canvas.drawCircle(cx, cy, tr, thumbFill);
            canvas.drawCircle(cx, cy, tr, thumbStroke);
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE) {
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                int w = Math.max(1, getWidth());
                hue = Math.max(0f, Math.min(359.5f, (ev.getX() / w) * 360f));
                invalidate();
                if (listener != null) listener.onChange(hue);
                return true;
            }
            return super.onTouchEvent(ev);
        }
    }
}
