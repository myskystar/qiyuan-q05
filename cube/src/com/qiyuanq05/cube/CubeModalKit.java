package com.qiyuanq05.cube;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Modern frameless floating modal sheets, single-choice pickers, and rounded inputs.
 * Replaces legacy Android 9 AlertDialog chrome with iPadOS / Liquid Glass tactile surfaces.
 */
final class CubeModalKit {

    interface ChoiceCallback {
        void onSelect(int index);
    }

    interface DialogAction {
        void onClick(Dialog dialog);
    }

    private CubeModalKit() {
    }

    private static final class MaxHeightScrollView extends ScrollView {
        private final int maxHeightPx;

        MaxHeightScrollView(Context ctx, int maxHeightPx) {
            super(ctx);
            this.maxHeightPx = maxHeightPx;
            setVerticalScrollBarEnabled(false);
            setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int capped = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST);
            super.onMeasure(widthMeasureSpec, capped);
        }
    }

    static Dialog showModal(final Activity act, CubeUiKit.CubeTheme t, String title,
                            View bodyView,
                            String primaryLabel, final DialogAction primaryAction,
                            String secondaryLabel, final DialogAction secondaryAction,
                            String closeLabel) {
        if (act == null || act.isFinishing()) return null;
        final Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCanceledOnTouchOutside(true);

        DisplayMetrics dm = act.getResources().getDisplayMetrics();
        int maxBodyH = Math.max(CubeUiKit.dp(act, 160), (int) (dm.heightPixels * 0.58f));

        LinearLayout shell = new LinearLayout(act);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackground(CubeUiKit.makeSurfaceDrawable(
                act, t.modalTop, t.modalBottom, t.sidebarRimTop, t.sidebarRimBottom, 24));
        shell.setElevation(0f);

        // Header bar
        LinearLayout header = new LinearLayout(act);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(CubeUiKit.dp(act, 22), CubeUiKit.dp(act, 16),
                CubeUiKit.dp(act, 16), CubeUiKit.dp(act, 14));

        TextView tvTitle = new TextView(act);
        tvTitle.setText(title);
        tvTitle.setTextColor(t.textPrimary);
        CubeUiKit.setSp(tvTitle, 18f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        header.addView(tvTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnX = new TextView(act);
        btnX.setText("✕");
        btnX.setGravity(Gravity.CENTER);
        btnX.setTextColor(t.textSecondary);
        CubeUiKit.setSp(btnX, 14.5f);
        btnX.setTypeface(null, Typeface.BOLD);
        int closeSz = Math.max(28, (CubeUiKit.dp(act, 32) / 2) * 2);
        StateListDrawable xBg = new StateListDrawable();
        xBg.addState(new int[] { android.R.attr.state_pressed },
                CubeUiKit.roundedRect(t.btnPressed, t.btnStroke, CubeUiKit.hairlinePx(act), closeSz / 2));
        xBg.addState(new int[] {},
                CubeUiKit.roundedRect(t.btnTop, t.btnStroke, CubeUiKit.hairlinePx(act), closeSz / 2));
        btnX.setBackground(xBg);
        btnX.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        header.addView(btnX, new LinearLayout.LayoutParams(closeSz, closeSz));
        shell.addView(header);
        View headDiv = new View(act);
        headDiv.setBackgroundColor(t.divider);
        shell.addView(headDiv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, CubeUiKit.hairlinePx(act)));

        // Scrollable body
        MaxHeightScrollView sv = new MaxHeightScrollView(act, maxBodyH);
        sv.addView(bodyView, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        shell.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Footer button bar
        boolean hasPrimary = primaryLabel != null && !primaryLabel.isEmpty() && primaryAction != null;
        boolean hasSecondary = secondaryLabel != null && !secondaryLabel.isEmpty() && secondaryAction != null;
        boolean hasClose = closeLabel != null && !closeLabel.isEmpty();
        if (hasPrimary || hasSecondary || hasClose) {
            View footDiv = new View(act);
            footDiv.setBackgroundColor(t.divider);
            shell.addView(footDiv, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, CubeUiKit.hairlinePx(act)));

            LinearLayout footer = new LinearLayout(act);
            footer.setOrientation(LinearLayout.HORIZONTAL);
            footer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            footer.setPadding(CubeUiKit.dp(act, 20), CubeUiKit.dp(act, 12),
                    CubeUiKit.dp(act, 20), CubeUiKit.dp(act, 14));

            int btnH = CubeUiKit.dp(act, 42);
            int gap = CubeUiKit.dp(act, 10);
            if (hasSecondary) {
                Button bSec = CubeUiKit.makeActionButton(act, t, secondaryLabel, false);
                bSec.setTextColor(t.statusRed);
                bSec.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { secondaryAction.onClick(dlg); }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, btnH);
                lp.rightMargin = gap;
                footer.addView(bSec, lp);
                footer.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1f));
            }
            if (hasClose) {
                Button bClose = CubeUiKit.makeActionButton(act, t, closeLabel, false);
                bClose.setMinWidth(CubeUiKit.dp(act, 92));
                bClose.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { dlg.dismiss(); }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, btnH);
                if (hasPrimary) lp.rightMargin = gap;
                footer.addView(bClose, lp);
            }
            if (hasPrimary) {
                Button bPri = CubeUiKit.makeActionButton(act, t, primaryLabel, true);
                bPri.setMinWidth(CubeUiKit.dp(act, 112));
                bPri.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { primaryAction.onClick(dlg); }
                });
                footer.addView(bPri, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, btnH));
            }
            shell.addView(footer);
        }

        dlg.setContentView(shell);
        final boolean keepFs = new ToolboxPrefs(act).isFullscreenEnabled();
        Window w = dlg.getWindow();
        if (w != null) {
            w.setFormat(PixelFormat.RGBA_8888);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                w.setColorMode(ActivityInfo.COLOR_MODE_DEFAULT);
            }
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int winFlags = WindowManager.LayoutParams.FLAG_DIM_BEHIND;
            if (keepFs) {
                winFlags |= WindowManager.LayoutParams.FLAG_FULLSCREEN | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            }
            w.addFlags(winFlags);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = Math.min((int) (dm.widthPixels * 0.86f), CubeUiKit.dp(act, 620));
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.dimAmount = 0.62f;
            lp.gravity = Gravity.CENTER;
            w.setAttributes(lp);
        }
        try {
            dlg.show();
            if (w != null && keepFs) {
                applyModalImmersive(w);
                w.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
            }
            return dlg;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static void applyModalImmersive(Window w) {
        try {
            int flags = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN;
            w.getDecorView().setSystemUiVisibility(flags);
        } catch (Throwable ignored) {
        }
    }

    static LinearLayout buildChoiceGroup(final Activity act, CubeUiKit.CubeTheme t,
                                         String[] labels, String[] subtitles,
                                         int selectedIdx, final ChoiceCallback cb) {
        LinearLayout card = CubeUiKit.makeGroupedCard(act, t);
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            if (i > 0) card.addView(CubeUiKit.makeInsetDivider(act, t));
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(CubeUiKit.dp(act, 54));
            row.setPadding(CubeUiKit.dp(act, 18), CubeUiKit.dp(act, 10),
                    CubeUiKit.dp(act, 18), CubeUiKit.dp(act, 10));
            row.setBackground(CubeUiKit.makeClickableRowBg(act, t, 0));
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { if (cb != null) cb.onSelect(idx); }
            });

            LinearLayout col = new LinearLayout(act);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView tvL = new TextView(act);
            tvL.setText(labels[i]);
            tvL.setTextColor(idx == selectedIdx ? t.accent : t.textPrimary);
            CubeUiKit.setSp(tvL, 15f);
            tvL.setTypeface(null, idx == selectedIdx ? Typeface.BOLD : Typeface.NORMAL);
            col.addView(tvL);
            if (subtitles != null && i < subtitles.length && subtitles[i] != null && !subtitles[i].isEmpty()) {
                TextView tvS = new TextView(act);
                tvS.setText(subtitles[i]);
                tvS.setTextColor(t.textTertiary);
                CubeUiKit.setSp(tvS, 12f);
                tvS.setPadding(0, CubeUiKit.dp(act, 2), 0, 0);
                col.addView(tvS);
            }
            row.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView badge = new TextView(act);
            badge.setGravity(Gravity.CENTER);
            int sz = Math.max(20, (CubeUiKit.dp(act, 24) / 2) * 2);
            if (idx == selectedIdx) {
                badge.setText("✓");
                badge.setTextColor(Color.WHITE);
                CubeUiKit.setSp(badge, 13.5f);
                badge.setTypeface(null, Typeface.BOLD);
                badge.setBackground(CubeUiKit.roundedRect(t.primaryBtnBg, 0, 0, sz / 2));
            } else {
                badge.setText("");
                badge.setBackground(CubeUiKit.roundedRect(Color.TRANSPARENT, t.inputBorder,
                        Math.max(1, CubeUiKit.hairlinePx(act) * 2), sz / 2));
            }
            row.addView(badge, new LinearLayout.LayoutParams(sz, sz));
            card.addView(row);
        }
        return card;
    }

    static Dialog showSingleChoiceModal(final Activity act, CubeUiKit.CubeTheme t, String title,
                                        String[] labels, String[] subtitles,
                                        int selectedIdx, final ChoiceCallback cb) {
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(CubeUiKit.dp(act, 18), CubeUiKit.dp(act, 14),
                CubeUiKit.dp(act, 18), CubeUiKit.dp(act, 14));
        final Dialog[] holder = new Dialog[1];
        body.addView(buildChoiceGroup(act, t, labels, subtitles, selectedIdx, new ChoiceCallback() {
            @Override
            public void onSelect(int index) {
                if (holder[0] != null) holder[0].dismiss();
                if (cb != null) cb.onSelect(index);
            }
        }));
        holder[0] = showModal(act, t, title, body, null, null, null, null, "取消");
        return holder[0];
    }

    static EditText addStyledInputField(Activity act, CubeUiKit.CubeTheme t, LinearLayout parent,
                                        String label, String value, String hint, boolean secret) {
        TextView tv = new TextView(act);
        tv.setText(label);
        tv.setTextColor(t.textSecondary);
        CubeUiKit.setSp(tv, 13f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(CubeUiKit.dp(act, 4), CubeUiKit.dp(act, 10), CubeUiKit.dp(act, 4), CubeUiKit.dp(act, 5));
        parent.addView(tv);

        EditText et = new EditText(act);
        et.setText(value);
        et.setHint(hint);
        et.setTextColor(t.textPrimary);
        et.setHintTextColor(t.textTertiary);
        CubeUiKit.setSp(et, 14.5f);
        et.setSingleLine(true);
        et.setBackground(CubeUiKit.roundedRect(t.inputBg, t.inputBorder,
                CubeUiKit.hairlinePx(act), CubeUiKit.dp(act, 12)));
        et.setPadding(CubeUiKit.dp(act, 14), CubeUiKit.dp(act, 11),
                CubeUiKit.dp(act, 14), CubeUiKit.dp(act, 11));
        if (secret) {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        }
        parent.addView(et, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return et;
    }
}
