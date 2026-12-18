package com.qiyuanq05.cube;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.qiyuanq05.cube.ai.ClusterProjectionTester;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Multi-dimensional car-screen feedback modal for one-trip instrument cluster verification.
 * Captures Visual, Audio (chime/voice/silent), Display Zone, and Detail chips + optional note,
 * with inline "Resend this step" and 1-tap "No visual & no audio" fast advance.
 */
final class ClusterFeedbackModal {

    interface ResendCallback {
        void onResend(ResultUpdater updater);
    }

    interface ResultUpdater {
        void onUpdated(String newReceipt);
    }

    private static final String[] VISUAL_CHIPS = {
            "正常显字", "显图片", "动图流畅", "切屏/黑屏", "无画面"
    };
    private static final String[] AUDIO_CHIPS = {
            "有提示音/蜂鸣", "有语音/音乐", "无声音"
    };
    private static final String[] ZONE_CHIPS = {
            "中区卡片", "顶栏横幅", "全屏覆盖", "角标/指示灯"
    };
    private static final String[] DETAIL_CHIPS = {
            "一闪即逝", "方向盘可操作", "手动切页可见", "裁切/模糊"
    };

    private ClusterFeedbackModal() {
    }

    static void show(
            final Activity act,
            final CubeUiKit.CubeTheme t,
            final String title,
            final String question,
            final String execResult,
            final String testId,
            final int stepNum,
            final int totalSteps,
            final ResendCallback resendCallback,
            final Runnable onAfterFeedback,
            final Runnable onAbortGuided) {
        if (act == null || act.isFinishing()) return;

        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(act, 20), dp(act, 14), dp(act, 20), dp(act, 10));

        if (totalSteps > 1) {
            TextView tvStep = new TextView(act);
            tvStep.setText("一趟测完全量引导：第 " + stepNum + " / " + totalSteps + " 项");
            tvStep.setTextColor(t.accent);
            CubeUiKit.setSp(tvStep, 12.5f);
            tvStep.setTypeface(null, Typeface.BOLD);
            body.addView(tvStep);
        }

        TextView tvQ = new TextView(act);
        tvQ.setText(question);
        tvQ.setTextColor(t.textPrimary);
        CubeUiKit.setSp(tvQ, 14.5f);
        tvQ.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        qLp.topMargin = dp(act, totalSteps > 1 ? 6 : 0);
        body.addView(tvQ, qLp);

        final TextView tvRes = new TextView(act);
        tvRes.setText("下发回执：" + execResult);
        tvRes.setTextColor(t.textSecondary);
        CubeUiKit.setSp(tvRes, 11.5f);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rLp.topMargin = dp(act, 6);
        body.addView(tvRes, rLp);

        final Set<String> selVisual = new LinkedHashSet<String>();
        final Set<String> selAudio = new LinkedHashSet<String>();
        final Set<String> selZone = new LinkedHashSet<String>();
        final Set<String> selDetail = new LinkedHashSet<String>();

        addChipGroup(act, t, body, "① 画面表现（可多选）", VISUAL_CHIPS, selVisual, "无画面");
        addChipGroup(act, t, body, "② 声音反馈（可多选）", AUDIO_CHIPS, selAudio, "无声音");
        addChipGroup(act, t, body, "③ 显示位置（可选）", ZONE_CHIPS, selZone, null);
        addChipGroup(act, t, body, "④ 细节特征（可选）", DETAIL_CHIPS, selDetail, null);

        final EditText etNote = new EditText(act);
        etNote.setHint("补充说明（可选，如：清晰显示到320x240 / 响了3声）");
        etNote.setTextColor(t.textPrimary);
        etNote.setHintTextColor(t.textTertiary);
        CubeUiKit.setSp(etNote, 12.5f);
        etNote.setSingleLine(true);
        etNote.setPadding(dp(act, 12), dp(act, 8), dp(act, 12), dp(act, 8));
        etNote.setBackground(CubeUiKit.makeSurfaceDrawable(
                act, t.btnTop, t.btnBottom, t.btnStroke, t.btnStroke, 10));
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        noteLp.topMargin = dp(act, 10);
        body.addView(etNote, noteLp);

        final Dialog[] holder = new Dialog[1];
        LinearLayout quickRow = new LinearLayout(act);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams qrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        qrLp.topMargin = dp(act, 10);

        Button btnNoResp = makeActionChipBtn(act, t, "全无反应（无画面且无声音）");
        btnNoResp.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                List<String> vis = new ArrayList<String>();
                vis.add("无画面");
                List<String> aud = new ArrayList<String>();
                aud.add("无声音");
                String msg = ClusterProjectionTester.formatStructuredFeedback(
                        testId, vis, aud, null, null, etNote.getText().toString());
                ClusterProjectionTester.recordExternalProbe(act, "USER_FEEDBACK", msg);
                if (holder[0] != null) holder[0].dismiss();
                if (onAfterFeedback != null) onAfterFeedback.run();
            }
        });
        quickRow.addView(btnNoResp, new LinearLayout.LayoutParams(0, dp(act, 38), 1.25f));

        if (resendCallback != null) {
            final Button btnResend = makeActionChipBtn(act, t, "重发一次本项");
            btnResend.setTextColor(t.accent);
            btnResend.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    btnResend.setEnabled(false);
                    tvRes.setText("正在重新下发，请抬头注视仪表盘...");
                    resendCallback.onResend(new ResultUpdater() {
                        @Override public void onUpdated(String newReceipt) {
                            tvRes.setText("重发回执：" + newReceipt);
                            btnResend.setEnabled(true);
                        }
                    });
                }
            });
            LinearLayout.LayoutParams rsLp = new LinearLayout.LayoutParams(0, dp(act, 38), 0.85f);
            rsLp.leftMargin = dp(act, 8);
            quickRow.addView(btnResend, rsLp);
        }
        body.addView(quickRow, qrLp);

        String primaryLbl = totalSteps > 1 ? "确认记录并下一项" : "确认记录";
        holder[0] = CubeModalKit.showModal(act, t, title, body,
                primaryLbl, new CubeModalKit.DialogAction() {
                    @Override public void onClick(Dialog d) {
                        String note = etNote.getText().toString().trim();
                        if (selVisual.isEmpty() && selAudio.isEmpty() && note.isEmpty()) {
                            Toast.makeText(act, "请点选画面/声音反馈，或点「全无反应」快捷跳过", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        String msg = ClusterProjectionTester.formatStructuredFeedback(
                                testId,
                                new ArrayList<String>(selVisual),
                                new ArrayList<String>(selAudio),
                                new ArrayList<String>(selZone),
                                new ArrayList<String>(selDetail),
                                note);
                        ClusterProjectionTester.recordExternalProbe(act, "USER_FEEDBACK", msg);
                        d.dismiss();
                        if (onAfterFeedback != null) onAfterFeedback.run();
                    }
                },
                totalSteps > 1 ? "停止引导" : null,
                totalSteps > 1 ? new CubeModalKit.DialogAction() {
                    @Override public void onClick(Dialog d) {
                        d.dismiss();
                        if (onAbortGuided != null) onAbortGuided.run();
                    }
                } : null,
                totalSteps > 1 ? null : "跳过");
        if (holder[0] != null) {
            holder[0].setCanceledOnTouchOutside(false);
        }
    }

    private static void addChipGroup(
            final Activity act,
            final CubeUiKit.CubeTheme t,
            LinearLayout parent,
            String groupTitle,
            final String[] labels,
            final Set<String> selected,
            final String exclusiveNoneLabel) {
        TextView tvLabel = new TextView(act);
        tvLabel.setText(groupTitle);
        tvLabel.setTextColor(t.textSecondary);
        CubeUiKit.setSp(tvLabel, 11.5f);
        tvLabel.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lLp.topMargin = dp(act, 10);
        parent.addView(tvLabel, lLp);

        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(act, 5);

        final TextView[] chips = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final String lbl = labels[i];
            TextView chip = new TextView(act);
            chip.setText(lbl);
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
            CubeUiKit.setSp(chip, 12f);
            chip.setPadding(dp(act, 4), 0, dp(act, 4), 0);
            styleChip(act, t, chip, false);
            chips[i] = chip;

            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (selected.contains(lbl)) {
                        selected.remove(lbl);
                    } else {
                        if (exclusiveNoneLabel != null) {
                            if (exclusiveNoneLabel.equals(lbl)) {
                                selected.clear();
                            } else {
                                selected.remove(exclusiveNoneLabel);
                            }
                        }
                        selected.add(lbl);
                    }
                    for (int k = 0; k < labels.length; k++) {
                        styleChip(act, t, chips[k], selected.contains(labels[k]));
                    }
                }
            });

            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, dp(act, 36), 1f);
            if (i > 0) cLp.leftMargin = dp(act, 6);
            row.addView(chip, cLp);
        }
        parent.addView(row, rowLp);
    }

    private static void styleChip(Activity act, CubeUiKit.CubeTheme t, TextView chip, boolean active) {
        if (active) {
            chip.setTextColor(Color.WHITE);
            chip.setTypeface(null, Typeface.BOLD);
            chip.setBackground(CubeUiKit.roundedRect(t.accent, t.accent, CubeUiKit.hairlinePx(act), dp(act, 10)));
        } else {
            chip.setTextColor(t.textPrimary);
            chip.setTypeface(null, Typeface.NORMAL);
            chip.setBackground(CubeUiKit.makeSurfaceDrawable(
                    act, t.btnTop, t.btnBottom, t.btnStroke, t.btnStroke, 10));
        }
    }

    private static Button makeActionChipBtn(Activity act, CubeUiKit.CubeTheme t, String text) {
        Button b = CubeUiKit.makeActionButton(act, t, text, false);
        b.setSingleLine(true);
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        CubeUiKit.setSp(b, 12.5f);
        b.setTypeface(null, Typeface.BOLD);
        b.setPadding(dp(act, 8), 0, dp(act, 8), 0);
        return b;
    }

    private static int dp(Activity act, int v) {
        return CubeUiKit.dp(act, v);
    }
}
