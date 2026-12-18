package com.qiyuanq05.cube;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.qiyuanq05.cube.ai.AiAgentController;
import com.qiyuanq05.cube.ai.DeepSeekClient;

import java.util.List;

/**
 * Dual-theme modal sheets and system launchers for Qiyuan Cube.
 * Covers: Recent Voice History (10 items), Device Hardware/OS Info, Audio Guard,
 * Wake Words (space-separated), Sensitivity, AI Engine Config, and Logging.
 */
final class CubeSheets {

    private CubeSheets() {
    }

    /** Displays up to 10 recent voice commands with status, engine source, timestamp, and result. */
    static void showVoiceHistorySheet(final Activity act, final CubeUiKit.CubeTheme t, final ToolboxPrefs prefs) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 18), dp(act, 14), dp(act, 18), dp(act, 14));

        List<ToolboxPrefs.AiHistoryItem> items = prefs.getAiHistory();
        if (items.isEmpty()) {
            LinearLayout empty = CubeUiKit.makeGroupedCard(act, t);
            empty.setPadding(dp(act, 20), dp(act, 26), dp(act, 20), dp(act, 26));
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView tv = new TextView(act);
            tv.setText("暂无语音交互记录");
            tv.setTextColor(t.textSecondary);
            CubeUiKit.setSp(tv, 14.5f);
            empty.addView(tv);
            box.addView(empty);
        } else {
            for (int i = 0; i < items.size(); i++) {
                ToolboxPrefs.AiHistoryItem item = items.get(i);
                LinearLayout card = CubeUiKit.makeGroupedCard(act, t);
                card.setPadding(dp(act, 16), dp(act, 12), dp(act, 16), dp(act, 12));
                LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                if (i > 0) cLp.topMargin = dp(act, 10);
                card.setLayoutParams(cLp);

                LinearLayout top = new LinearLayout(act);
                top.setOrientation(LinearLayout.HORIZONTAL);
                top.setGravity(Gravity.CENTER_VERTICAL);

                int fg = item.success ? t.statusGreen : t.statusRed;
                int bg = item.success
                        ? (t.dark ? Color.parseColor("#2434D399") : Color.parseColor("#1A15803D"))
                        : (t.dark ? Color.parseColor("#24F87171") : Color.parseColor("#1ADC2626"));
                top.addView(CubeUiKit.makeStatusBadge(act, item.success ? "执行成功" : "执行失败", fg, bg));

                TextView src = CubeUiKit.makeStatusBadge(act, item.source, t.accent, t.accentSoftTop);
                LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                sLp.leftMargin = dp(act, 8);
                top.addView(src, sLp);

                TextView tm = new TextView(act);
                tm.setText(item.time);
                tm.setTextColor(t.textTertiary);
                CubeUiKit.setSp(tm, 11.5f);
                tm.setGravity(Gravity.END);
                top.addView(tm, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                card.addView(top);
                TextView tvCmd = new TextView(act);
                tvCmd.setText("指令：" + (item.command.isEmpty() ? "--" : item.command));
                tvCmd.setTextColor(t.textPrimary);
                CubeUiKit.setSp(tvCmd, 14.5f);
                tvCmd.setTypeface(null, Typeface.BOLD);
                tvCmd.setPadding(0, dp(act, 8), 0, dp(act, 3));
                card.addView(tvCmd);

                TextView tvRes = new TextView(act);
                tvRes.setText("结果：" + (item.reply.isEmpty() ? "--" : item.reply));
                tvRes.setTextColor(t.textSecondary);
                CubeUiKit.setSp(tvRes, 13f);
                card.addView(tvRes);
                box.addView(card);
            }
        }

        CubeModalKit.showModal(act, t, "最近语音执行记录（近 10 条）", box,
                null, null, null, null, "关闭");
    }

    /** Displays hardware parameters, Android/kernel details, and Q05 firmware info. */
    static void showDeviceInfoSheet(final Activity act, final CubeUiKit.CubeTheme t) {
        final LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 18), dp(act, 12), dp(act, 18), dp(act, 14));

        DeviceInfoHelper.Snapshot snap = DeviceInfoHelper.collect(act, false);

        box.addView(CubeUiKit.makeSectionHeader(act, t, "硬件配置", 0));
        LinearLayout hwCard = CubeUiKit.makeGroupedCard(act, t);
        fillInfoCard(act, t, hwCard, snap.hardware);
        box.addView(hwCard);

        box.addView(CubeUiKit.makeSectionHeader(act, t, "系统与内核参数", 14));
        LinearLayout sysCard = CubeUiKit.makeGroupedCard(act, t);
        fillInfoCard(act, t, sysCard, snap.system);
        box.addView(sysCard);

        box.addView(CubeUiKit.makeSectionHeader(act, t, "车机固件与运行环境", 14));
        final LinearLayout vehCard = CubeUiKit.makeGroupedCard(act, t);
        fillInfoCard(act, t, vehCard, snap.vehicle);
        box.addView(vehCard);

        final Dialog dlg = CubeModalKit.showModal(act, t, "本机信息", box,
                null, null, null, null, "关闭");

        new Thread(new Runnable() {
            @Override
            public void run() {
                final DeviceInfoHelper.Snapshot full = DeviceInfoHelper.collect(act, true);
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        if (dlg == null || !dlg.isShowing() || act.isFinishing()) return;
                        vehCard.removeAllViews();
                        fillInfoCard(act, t, vehCard, full.vehicle);
                    }
                });
            }
        }, "CubeDeviceInfo").start();
    }

    private static void fillInfoCard(Activity act, CubeUiKit.CubeTheme t, LinearLayout card,
                                     List<DeviceInfoHelper.InfoItem> items) {
        for (int i = 0; i < items.size(); i++) {
            DeviceInfoHelper.InfoItem it = items.get(i);
            CubeUiKit.addKeyValueRow(act, t, card, it.label, it.value, i > 0);
        }
    }
    static void showAudioGuardSheet(final Activity act, final CubeUiKit.CubeTheme t,
                                    final ToolboxPrefs prefs, final Runnable onRefresh) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 18), dp(act, 14), dp(act, 18), dp(act, 14));

        int mode = ToolboxPrefs.readSystemRenacoMode(act);
        TextView tvMode = new TextView(act);
        tvMode.setText("当前音效状态：" + ToolboxPrefs.describeRenacoMode(mode)
                + " · 累计恢复 " + prefs.getRepairCount() + " 次");
        tvMode.setTextColor(t.textSecondary);
        CubeUiKit.setSp(tvMode, 13.5f);
        tvMode.setPadding(dp(act, 4), 0, dp(act, 4), dp(act, 12));
        box.addView(tvMode);

        final TextView tvLogs = new TextView(act);
        LinearLayout card = CubeUiKit.makeGroupedCard(act, t);
        CubeUiKit.addSwitchRow(act, t, card, "冷启动与休眠自动恢复", prefs.isRenacoEnabled(), false,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        prefs.setRenacoEnabled(isChecked);
                        prefs.addLog("音效守护状态变更：" + (isChecked ? "已开启" : "已关闭"));
                        tvLogs.setText(prefs.getLogs());
                        onRefresh.run();
                    }
                });
        CubeUiKit.addSwitchRow(act, t, card, "长时熄屏唤醒检测（超过 3 分钟）", prefs.isShallowStandbyEnabled(), true,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        prefs.setShallowStandbyEnabled(isChecked);
                        prefs.addLog("长时熄屏检测状态变更：" + (isChecked ? "已开启" : "已关闭"));
                        tvLogs.setText(prefs.getLogs());
                        onRefresh.run();
                    }
                });
        box.addView(card);

        box.addView(CubeUiKit.makeSectionHeader(act, t, "近期运行日志", 12));
        tvLogs.setText(prefs.getLogs());
        tvLogs.setTextColor(t.textSecondary);
        CubeUiKit.setSp(tvLogs, 11.5f);
        tvLogs.setBackground(CubeUiKit.makeSurfaceDrawable(act, t.cardTop, t.cardBottom, t.cardRimTop, t.cardRimBottom, 14));
        tvLogs.setPadding(dp(act, 14), dp(act, 12), dp(act, 14), dp(act, 12));
        box.addView(tvLogs);

        CubeModalKit.showModal(act, t, "音效守护设置", box,
                "立即执行恢复", new CubeModalKit.DialogAction() {
                    @Override
                    public void onClick(Dialog dialog) {
                        dialog.dismiss();
                        ToolboxAccessibilityService svc = ToolboxAccessibilityService.getInstance();
                        if (svc == null) {
                            Toast.makeText(act, "请先在系统设置中启用无障碍服务", Toast.LENGTH_LONG).show();
                            openAccessibilitySettings(act);
                            return;
                        }
                        svc.triggerManualRenaco("手动恢复音效");
                    }
                }, null, null, "关闭");
    }

    static void showWakeWordsDialog(final Activity act, final CubeUiKit.CubeTheme t,
                                    final ToolboxPrefs prefs, final Runnable onRefresh) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 18), dp(act, 12), dp(act, 18), dp(act, 14));

        final EditText et = CubeModalKit.addStyledInputField(act, t, box,
                "多个唤醒词请使用空格分隔（例如：你好启源 小魔方）",
                prefs.getWakeWords(), ToolboxPrefs.DEFAULT_WAKE_WORDS, false);

        CubeModalKit.showModal(act, t, "自定义唤醒词", box,
                "保存", new CubeModalKit.DialogAction() {
                    @Override
                    public void onClick(Dialog dialog) {
                        prefs.setWakeWords(et.getText().toString());
                        AiAgentController.getInstance(act).syncWakeWordListening();
                        prefs.addLog("[AI] 唤醒词已更新：" + prefs.getWakeWords());
                        Toast.makeText(act, "唤醒词配置已保存", Toast.LENGTH_SHORT).show();
                        dialog.dismiss();
                        onRefresh.run();
                    }
                }, null, null, "取消");
    }

    static void showThemeModePicker(final Activity act, final CubeUiKit.CubeTheme t,
                                    final ToolboxPrefs prefs, final Runnable onChanged) {
        final String[] themeLabels = new String[] { "白天", "夜晚", "自动" };
        final String[] themeSubs = new String[] { "浅色模式 · 日间高对比度", "深色模式 · 夜间柔和护眼", "跟随车机日夜间模式自动切换" };
        final int[] modes = new int[] { ToolboxPrefs.THEME_LIGHT, ToolboxPrefs.THEME_DARK, ToolboxPrefs.THEME_AUTO };
        int curMode = prefs.getThemeMode();
        int curThemeIdx = 2;
        for (int i = 0; i < modes.length; i++) {
            if (modes[i] == curMode) { curThemeIdx = i; break; }
        }

        final int[] scales = ToolboxPrefs.UI_SCALE_OPTIONS;
        final String[] scaleLabels = new String[] {
                "80%", "90%", "100%（默认）", "110%",
                "120%", "130%", "140%", "150%"
        };
        final String[] scaleSubs = new String[] {
                "紧凑版面，同屏展示更多信息",
                "略小于默认基准比例",
                "车机大字基准默认比例",
                "适度放大文字与按钮",
                "较大文字与触控区域",
                "大号高可读显示比例",
                "特大文字，适合远距阅览",
                "最大缩放比例（默认 1.5 倍）"
        };
        int curScale = prefs.getUiScalePercent();
        int curScaleIdx = 2;
        for (int i = 0; i < scales.length; i++) {
            if (scales[i] == curScale) { curScaleIdx = i; break; }
        }

        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 18), dp(act, 12), dp(act, 18), dp(act, 16));
        final Dialog[] dlgHolder = new Dialog[1];

        box.addView(CubeUiKit.makeSectionHeader(act, t, "主题外观", 0));
        box.addView(CubeModalKit.buildChoiceGroup(act, t, themeLabels, themeSubs, curThemeIdx,
                new CubeModalKit.ChoiceCallback() {
                    @Override
                    public void onSelect(int which) {
                        int selected = modes[Math.max(0, Math.min(modes.length - 1, which))];
                        prefs.setThemeMode(selected);
                        prefs.addLog("主题设置变更：" + ToolboxPrefs.describeThemeMode(selected));
                        if (dlgHolder[0] != null) dlgHolder[0].dismiss();
                        if (onChanged != null) onChanged.run();
                    }
                }));

        box.addView(CubeUiKit.makeSectionHeader(act, t, "界面缩放", 14));
        box.addView(CubeModalKit.buildChoiceGroup(act, t, scaleLabels, scaleSubs, curScaleIdx,
                new CubeModalKit.ChoiceCallback() {
                    @Override
                    public void onSelect(int which) {
                        int selected = scales[Math.max(0, Math.min(scales.length - 1, which))];
                        prefs.setUiScalePercent(selected);
                        CubeUiKit.invalidateScaleCache();
                        prefs.addLog("界面缩放变更：" + ToolboxPrefs.describeUiScale(selected));
                        if (dlgHolder[0] != null) dlgHolder[0].dismiss();
                        if (onChanged != null) onChanged.run();
                    }
                }));

        dlgHolder[0] = CubeModalKit.showModal(act, t, "主题设置", box, null, null, null, null, "关闭");
    }

    /** Speed compensation sheet (tapping Dashboard Speed card or System Settings -> 车速补偿). */
    static void showSpeedCompSheet(final Activity act, final CubeUiKit.CubeTheme t,
                                   final ToolboxPrefs prefs, final Runnable onChanged) {
        final int[] scales = new int[] { 100, 103, 105, 107 };
        final String[] scaleLabels = new String[] {
                "100%（原始真实轮速）", "+3% 轻度表显对齐", "+5% 推荐表显对齐", "+7% 高表显对齐"
        };
        final String[] scaleSubs = new String[] {
                "直接显示 ESP 真实轮速，接近 GPS 实速",
                "60→62 · 100→103 km/h",
                "60→63 · 100→105 km/h（贴合常见原厂表显）",
                "60→64 · 100→107 km/h"
        };
        final int[] offsets = new int[] { 0, 2, 3, 4, 5 };
        final String[] offLabels = new String[] { "0 km/h（无偏移）", "+2 km/h", "+3 km/h", "+4 km/h", "+5 km/h" };
        final String[] offSubs = new String[] {
                "不叠加固定差值", "行驶时统一加 2 km/h", "行驶时统一加 3 km/h",
                "行驶时统一加 4 km/h", "行驶时统一加 5 km/h（静止自动归零）"
        };

        int curScaleIdx = 0;
        for (int i = 0; i < scales.length; i++) {
            if (scales[i] == prefs.getSpeedScalePct()) { curScaleIdx = i; break; }
        }
        int curOffIdx = 0;
        for (int i = 0; i < offsets.length; i++) {
            if (offsets[i] == prefs.getSpeedOffsetKmh()) { curOffIdx = i; break; }
        }

        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 18), dp(act, 10), dp(act, 18), dp(act, 14));
        final Dialog[] dlgHolder = new Dialog[1];

        TextView note = new TextView(act);
        note.setText("车机 VHAL 读取的是 ESP 真实轮速（与高德 GPS 基本一致），原厂液晶仪表按国标 GB 15082 刻意上浮约 3~5 km/h。补偿仅在行车时生效，停车自动归零。");
        note.setTextColor(t.textSecondary);
        CubeUiKit.setSp(note, 12.5f);
        note.setPadding(dp(act, 4), 0, dp(act, 4), dp(act, 10));
        box.addView(note);

        box.addView(CubeUiKit.makeSectionHeader(act, t, "比例补偿（推荐）", 0));
        box.addView(CubeModalKit.buildChoiceGroup(act, t, scaleLabels, scaleSubs, curScaleIdx,
                new CubeModalKit.ChoiceCallback() {
                    @Override public void onSelect(int which) {
                        prefs.setSpeedScalePct(scales[Math.max(0, Math.min(scales.length - 1, which))]);
                        if (dlgHolder[0] != null) dlgHolder[0].dismiss();
                        if (onChanged != null) onChanged.run();
                    }
                }));

        box.addView(CubeUiKit.makeSectionHeader(act, t, "固定偏移（可与比例组合或单独使用）", 12));
        box.addView(CubeModalKit.buildChoiceGroup(act, t, offLabels, offSubs, curOffIdx,
                new CubeModalKit.ChoiceCallback() {
                    @Override public void onSelect(int which) {
                        prefs.setSpeedOffsetKmh(offsets[Math.max(0, Math.min(offsets.length - 1, which))]);
                        if (dlgHolder[0] != null) dlgHolder[0].dismiss();
                        if (onChanged != null) onChanged.run();
                    }
                }));

        dlgHolder[0] = CubeModalKit.showModal(act, t, "车速补偿", box,
                "恢复默认", new CubeModalKit.DialogAction() {
                    @Override public void onClick(Dialog d) {
                        prefs.setSpeedScalePct(100);
                        prefs.setSpeedOffsetKmh(0);
                        d.dismiss();
                        if (onChanged != null) onChanged.run();
                    }
                }, null, null, "关闭");
    }

    static void showWakeSensitivityPicker(final Activity act, final CubeUiKit.CubeTheme t,
                                          final ToolboxPrefs prefs, final Runnable onRefresh) {
        final String[] labels = new String[] { "低", "中", "高" };
        final String[] subs = new String[] { "高速及高噪环境，降低误触发", "标准平衡，适合日常通勤", "安静座舱环境，轻声即可唤醒" };
        int curIdx = Math.max(0, Math.min(2, prefs.getWakeSensitivity() - 1));
        CubeModalKit.showSingleChoiceModal(act, t, "唤醒灵敏度", labels, subs, curIdx,
                new CubeModalKit.ChoiceCallback() {
                    @Override
                    public void onSelect(int which) {
                        prefs.setWakeSensitivity(which + 1);
                        AiAgentController.getInstance(act).syncWakeWordListening();
                        onRefresh.run();
                    }
                });
    }
    /**
     * Minimal official DeepSeek API Key dialog.
     * - Only exposes API Key input (Base URL fixed to official https://api.deepseek.com).
     * - Seamlessly receives phone clipboard via BLE broadcast for 1-tap paste / auto-fill.
     * - On confirm, calls GET /models to verify key and automatically pops up Model & Reasoning Effort picker.
     */
    static void showDeepSeekApiKeySheet(final Activity act, final CubeUiKit.CubeTheme t,
                                        final ToolboxPrefs prefs, final Runnable onRefresh) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 18), dp(act, 12), dp(act, 18), dp(act, 14));

        final TextView tvClipHint = new TextView(act);
        String synced = BleClipboardReceiver.getInstance().getLastSyncedText();
        if (!synced.isEmpty()) {
            tvClipHint.setText("一钥通全链路（对话 + 语音识别 + 语音播报）· 手机剪贴板已就绪，点右侧「粘贴」填入");
            tvClipHint.setTextColor(t.statusGreen);
        } else {
            tvClipHint.setText("一钥通全链路：只需一个 DeepSeek 密钥，对话控车、语音识别与语音播报全通用");
            tvClipHint.setTextColor(t.textSecondary);
        }
        CubeUiKit.setSp(tvClipHint, 12.5f);
        tvClipHint.setPadding(dp(act, 4), 0, dp(act, 4), dp(act, 8));
        box.addView(tvClipHint);

        LinearLayout inputRow = new LinearLayout(act);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);

        final EditText etDsKey = new EditText(act);
        etDsKey.setText(prefs.getDeepSeekApiKey());
        etDsKey.setHint("请输入 DeepSeek API Key（sk-...）");
        etDsKey.setTextColor(t.textPrimary);
        etDsKey.setHintTextColor(t.textTertiary);
        CubeUiKit.setSp(etDsKey, 14.5f);
        etDsKey.setSingleLine(true);
        etDsKey.setBackground(CubeUiKit.roundedRect(t.inputBg, t.inputBorder,
                CubeUiKit.hairlinePx(act), dp(act, 12)));
        etDsKey.setPadding(dp(act, 14), dp(act, 11), dp(act, 14), dp(act, 11));
        etDsKey.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        etLp.rightMargin = dp(act, 10);
        inputRow.addView(etDsKey, etLp);

        Button btnPaste = CubeUiKit.makeActionButton(act, t, "粘贴", false);
        btnPaste.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String clip = readClipboardText(act);
                if (clip.isEmpty()) clip = BleClipboardReceiver.getInstance().getLastSyncedText();
                if (clip.isEmpty()) {
                    Toast.makeText(act, "剪贴板为空，请先在手机复制并打开启源助手", Toast.LENGTH_SHORT).show();
                } else {
                    etDsKey.setText(clip.trim());
                    etDsKey.setSelection(etDsKey.getText().length());
                    Toast.makeText(act, "已粘贴密钥", Toast.LENGTH_SHORT).show();
                }
            }
        });
        inputRow.addView(btnPaste, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(act, 44)));
        box.addView(inputRow);

        final TextView tvStatus = new TextView(act);
        tvStatus.setTextColor(t.textTertiary);
        CubeUiKit.setSp(tvStatus, 12.5f);
        tvStatus.setPadding(dp(act, 4), dp(act, 10), dp(act, 4), 0);
        tvStatus.setVisibility(View.GONE);
        box.addView(tvStatus);

        final BleClipboardReceiver.ClipboardListener clipListener = new BleClipboardReceiver.ClipboardListener() {
            @Override
            public void onClipboardSynced(String text, String source) {
                if (act.isFinishing()) return;
                String clean = text == null ? "" : text.trim();
                tvClipHint.setText("已通过" + source + "同步手机剪贴板（" + clean.length() + " 字）");
                tvClipHint.setTextColor(t.statusGreen);
                if (etDsKey.getText().toString().trim().isEmpty() && clean.startsWith("sk-")) {
                    etDsKey.setText(clean);
                    etDsKey.setSelection(clean.length());
                    Toast.makeText(act, "已自动填入来自手机的 API 密钥", Toast.LENGTH_SHORT).show();
                }
            }
        };
        BleClipboardReceiver.getInstance().addListener(clipListener);

        final boolean[] verifying = new boolean[] { false };
        Dialog dlg = CubeModalKit.showModal(act, t, "DeepSeek API 密钥", box,
                "确定", new CubeModalKit.DialogAction() {
                    @Override
                    public void onClick(final Dialog dialog) {
                        if (verifying[0]) return;
                        final String key = etDsKey.getText().toString().trim();
                        if (key.isEmpty()) {
                            prefs.setDeepSeekApiKey("");
                            AiAgentController.getInstance(act).syncWakeWordListening();
                            prefs.addLog("[AI] DeepSeek API 密钥已清空");
                            Toast.makeText(act, "已清除 DeepSeek API 密钥", Toast.LENGTH_SHORT).show();
                            dialog.dismiss();
                            if (onRefresh != null) onRefresh.run();
                            return;
                        }
                        verifying[0] = true;
                        tvStatus.setVisibility(View.VISIBLE);
                        tvStatus.setTextColor(t.accent);
                        tvStatus.setText("正在连接 DeepSeek 官方接口校验密钥并获取可用模型…");

                        new Thread(new Runnable() {
                            @Override
                            public void run() {
                                final DeepSeekClient.ModelsResult res = DeepSeekClient.fetchAvailableModels(key);
                                new Handler(Looper.getMainLooper()).post(new Runnable() {
                                    @Override
                                    public void run() {
                                        verifying[0] = false;
                                        if (act.isFinishing()) return;
                                        if (res.ok) {
                                            prefs.setDeepSeekApiKey(key);
                                            prefs.setCachedDeepSeekModels(res.models);
                                            AiAgentController.getInstance(act).syncWakeWordListening();
                                            prefs.addLog("[AI] DeepSeek 密钥验证通过（一钥通全链路），获取到 " + res.models.size() + " 个模型");
                                            dialog.dismiss();
                                            if (onRefresh != null) onRefresh.run();
                                            showDeepSeekModelAndEffortSheet(act, t, prefs, res.models, onRefresh);
                                        } else {
                                            tvStatus.setTextColor(t.statusRed);
                                            tvStatus.setText(res.error);
                                            // If network unreachable (not 401/403), allow saving key & selecting cached official models
                                            if (!res.error.contains("401") && !res.error.contains("403")) {
                                                prefs.setDeepSeekApiKey(key);
                                                AiAgentController.getInstance(act).syncWakeWordListening();
                                                Toast.makeText(act, "密钥已保存（离线使用默认模型列表）", Toast.LENGTH_LONG).show();
                                                dialog.dismiss();
                                                if (onRefresh != null) onRefresh.run();
                                                showDeepSeekModelAndEffortSheet(act, t, prefs, prefs.getCachedDeepSeekModels(), onRefresh);
                                            }
                                        }
                                    }
                                });
                            }
                        }, "ds-verify-models").start();
                    }
                }, null, null, "取消");
        if (dlg != null) {
            dlg.setOnDismissListener(new DialogInterface.OnDismissListener() {
                @Override
                public void onDismiss(DialogInterface d) {
                    BleClipboardReceiver.getInstance().removeListener(clipListener);
                }
            });
        }
    }

    /** Official DeepSeek model + reasoning_effort selector (auto-popped after API key save & re-openable anytime). */
    static void showDeepSeekModelAndEffortSheet(final Activity act, final CubeUiKit.CubeTheme t,
                                                final ToolboxPrefs prefs, List<String> modelsInput,
                                                final Runnable onRefresh) {
        final List<String> models = (modelsInput == null || modelsInput.isEmpty())
                ? prefs.getCachedDeepSeekModels() : modelsInput;
        final String[] modelLabels = new String[models.size()];
        final String[] modelSubs = new String[models.size()];
        String curModel = prefs.getDeepSeekModel();
        final int[] selModelIdx = new int[] { 0 };
        for (int i = 0; i < models.size(); i++) {
            String m = models.get(i);
            modelLabels[i] = m;
            if (m.contains("flash")) modelSubs[i] = "极速响应 · 推荐车载控车";
            else if (m.contains("pro")) modelSubs[i] = "强推理 · 复杂多步任务";
            else modelSubs[i] = "DeepSeek 官方模型";
            if (m.equalsIgnoreCase(curModel)) selModelIdx[0] = i;
        }

        final String[] effortVals = ToolboxPrefs.DEEPSEEK_REASONING_VALUES;
        final String[] effortLabels = new String[] { "关闭思考（极速）", "轻度思考", "深度思考", "极致思考" };
        final String[] effortSubs = new String[] {
                "reasoning_effort = none · 最低延迟，车载控车推荐",
                "reasoning_effort = low · 兼顾速度与理解",
                "reasoning_effort = high · 复杂第三方应用操控",
                "reasoning_effort = max · 最大推理预算"
        };
        String curEffort = prefs.getDeepSeekReasoningEffort();
        final int[] selEffortIdx = new int[] { 0 };
        for (int i = 0; i < effortVals.length; i++) {
            if (effortVals[i].equalsIgnoreCase(curEffort)) selEffortIdx[0] = i;
        }

        final LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 18), dp(act, 10), dp(act, 18), dp(act, 14));

        final LinearLayout modelContainer = new LinearLayout(act);
        modelContainer.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout effortContainer = new LinearLayout(act);
        effortContainer.setOrientation(LinearLayout.VERTICAL);

        final Runnable[] rebuild = new Runnable[1];
        rebuild[0] = new Runnable() {
            @Override
            public void run() {
                modelContainer.removeAllViews();
                modelContainer.addView(CubeModalKit.buildChoiceGroup(act, t, modelLabels, modelSubs, selModelIdx[0],
                        new CubeModalKit.ChoiceCallback() {
                            @Override public void onSelect(int which) {
                                selModelIdx[0] = which;
                                rebuild[0].run();
                            }
                        }));
                effortContainer.removeAllViews();
                effortContainer.addView(CubeModalKit.buildChoiceGroup(act, t, effortLabels, effortSubs, selEffortIdx[0],
                        new CubeModalKit.ChoiceCallback() {
                            @Override public void onSelect(int which) {
                                selEffortIdx[0] = which;
                                rebuild[0].run();
                            }
                        }));
            }
        };

        box.addView(CubeUiKit.makeSectionHeader(act, t, "可用模型", 0));
        box.addView(modelContainer);
        box.addView(CubeUiKit.makeSectionHeader(act, t, "思考强度", 14));
        box.addView(effortContainer);
        rebuild[0].run();

        CubeModalKit.showModal(act, t, "DeepSeek 模型与思考强度", box,
                "保存", new CubeModalKit.DialogAction() {
                    @Override
                    public void onClick(Dialog dialog) {
                        String chosenModel = models.get(Math.max(0, Math.min(models.size() - 1, selModelIdx[0])));
                        String chosenEffort = effortVals[Math.max(0, Math.min(effortVals.length - 1, selEffortIdx[0]))];
                        prefs.setDeepSeekModel(chosenModel);
                        prefs.setDeepSeekReasoningEffort(chosenEffort);
                        prefs.addLog("[AI] 已切换模型：" + chosenModel + " · 思考强度：" + ToolboxPrefs.describeReasoningEffort(chosenEffort));
                        Toast.makeText(act, "已保存：" + chosenModel + " · " + ToolboxPrefs.describeReasoningEffort(chosenEffort),
                                Toast.LENGTH_SHORT).show();
                        dialog.dismiss();
                        if (onRefresh != null) onRefresh.run();
                    }
                }, null, null, "取消");
    }

    /** Unified single-key DeepSeek TTS voice & reply mode selector (replaces legacy 6-field third-party ASR/TTS sheet). */
    static void showVoiceReplyPicker(final Activity act, final CubeUiKit.CubeTheme t,
                                     final ToolboxPrefs prefs, final Runnable onRefresh) {
        String curMode = prefs.getTtsMode();
        String curVoice = prefs.getDeepSeekTtsVoice();
        int curIdx = 0;
        if (ToolboxPrefs.TTS_MODE_HUD_ONLY.equals(curMode)) {
            curIdx = 3;
        } else if (ToolboxPrefs.TTS_MODE_LOCAL.equals(curMode)) {
            curIdx = 2;
        } else if (ToolboxPrefs.DEEPSEEK_TTS_VOICE_TIDE.equals(curVoice)) {
            curIdx = 1;
        }
        CubeModalKit.showSingleChoiceModal(act, t, "AI 语音播报音色",
                new String[] {
                        "DeepSeek 女声（stella · 推荐）",
                        "DeepSeek 男声（tide）",
                        "本地离线语音",
                        "静音（仅界面卡片）"
                },
                new String[] {
                        "直接复用 DeepSeek API 密钥，断网自动回落本地语音",
                        "直接复用 DeepSeek API 密钥，断网自动回落本地语音",
                        "仅使用车机已安装的本地 TTS 引擎播报",
                        "仅弹出文字卡片与提示音，不播报人声"
                },
                curIdx,
                new CubeModalKit.ChoiceCallback() {
                    @Override
                    public void onSelect(int idx) {
                        if (idx == 0) {
                            prefs.setTtsMode(ToolboxPrefs.TTS_MODE_DEEPSEEK);
                            prefs.setDeepSeekTtsVoice(ToolboxPrefs.DEEPSEEK_TTS_VOICE_STELLA);
                        } else if (idx == 1) {
                            prefs.setTtsMode(ToolboxPrefs.TTS_MODE_DEEPSEEK);
                            prefs.setDeepSeekTtsVoice(ToolboxPrefs.DEEPSEEK_TTS_VOICE_TIDE);
                        } else if (idx == 2) {
                            prefs.setTtsMode(ToolboxPrefs.TTS_MODE_LOCAL);
                        } else {
                            prefs.setTtsMode(ToolboxPrefs.TTS_MODE_HUD_ONLY);
                        }
                        prefs.addLog("[AI] 语音播报已设为：" + prefs.describeVoiceReplyOption());
                        if (onRefresh != null) onRefresh.run();
                    }
                });
    }

    private static String readClipboardText(Context ctx) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip()) {
                ClipData cd = cm.getPrimaryClip();
                if (cd != null && cd.getItemCount() > 0 && cd.getItemAt(0).getText() != null) {
                    return cd.getItemAt(0).getText().toString();
                }
            }
        } catch (Throwable ignored) {}
        return "";
    }

    static void showLoggingSheet(final Activity act, final CubeUiKit.CubeTheme t,
                                 final ToolboxPrefs prefs, final Runnable onRefresh) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 18), dp(act, 12), dp(act, 18), dp(act, 14));

        CarFullLogCollector.LocalLogStats st = CarFullLogCollector.getInstance().getStats(act);
        String permText = !st.hasReadLogs
                ? "未授权（需通过启源助手授予 READ_LOGS）"
                : (st.hasCrossProcessLogs ? "已授权（全车跨进程采集中）" : "已授权（重启应用后采集全车进程）");
        TextView tvSummary = new TextView(act);
        tvSummary.setText("存储策略：仅本地分卷保存（单卷 10 MB，不向任何云端服务上报）"
                + "\n采集权限：" + permText
                + "\n本地缓存：" + st.fileCount + " 卷（" + CarFullLogCollector.formatBytes(st.totalBytes) + "）");
        tvSummary.setTextColor(t.textSecondary);
        CubeUiKit.setSp(tvSummary, 12.5f);
        tvSummary.setPadding(dp(act, 4), 0, dp(act, 4), dp(act, 10));
        box.addView(tvSummary);

        LinearLayout card = CubeUiKit.makeGroupedCard(act, t);
        CubeUiKit.addSwitchRow(act, t, card, "全车系统日志采集（仅本地存储）", prefs.isFullLogEnabled(), false,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        prefs.setFullLogEnabled(isChecked);
                        CarLogForegroundService.ensureStarted(act);
                        onRefresh.run();
                    }
                });
        CubeUiKit.addSwitchRow(act, t, card, "局域网诊断服务（端口 15217）", prefs.isLanServerEnabled(), true,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        prefs.setLanServerEnabled(isChecked);
                        CarLogForegroundService.ensureStarted(act);
                        onRefresh.run();
                    }
                });
        box.addView(card);
        box.addView(CubeUiKit.makeSectionHeader(act, t, "近期运行日志", 12));

        TextView tvLogs = new TextView(act);
        tvLogs.setText(prefs.getLogs());
        tvLogs.setTextColor(t.textSecondary);
        CubeUiKit.setSp(tvLogs, 11.5f);
        tvLogs.setBackground(CubeUiKit.makeSurfaceDrawable(act, t.cardTop, t.cardBottom, t.cardRimTop, t.cardRimBottom, 14));
        tvLogs.setPadding(dp(act, 14), dp(act, 12), dp(act, 14), dp(act, 12));
        box.addView(tvLogs);

        CubeModalKit.showModal(act, t, "运行日志", box,
                null, null,
                "清除本地日志", new CubeModalKit.DialogAction() {
                    @Override
                    public void onClick(Dialog dialog) {
                        CarFullLogCollector.getInstance().clearLocalLogs(act);
                        Toast.makeText(act, "已清除本地缓存日志", Toast.LENGTH_SHORT).show();
                        dialog.dismiss();
                        onRefresh.run();
                    }
                }, "关闭");
    }

    static void openAccessibilitySettings(Activity act) {
        try {
            Intent i = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
            return;
        } catch (Throwable ignored) {
        }
        try {
            Intent i = new Intent();
            i.setComponent(new ComponentName("com.android.settings", "com.android.settings.Settings$AccessibilitySettingsActivity"));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
            return;
        } catch (Throwable ignored) {
        }
        Toast.makeText(act, "未找到无障碍设置入口，请通过启源助手执行一键授权", Toast.LENGTH_LONG).show();
    }

    static void requestIgnoreBatteryOptimizations(Activity act) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + act.getPackageName()));
                act.startActivity(i);
                return;
            } catch (Throwable ignored) {
            }
            try {
                Intent i = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                act.startActivity(i);
                return;
            } catch (Throwable ignored) {
            }
        }
        openOwnAppDetails(act);
    }
    static void openFactoryMode(Activity act) {
        try {
            Intent launch = act.getPackageManager().getLaunchIntentForPackage("com.chinatsp.tfactoryapp");
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                act.startActivity(launch);
                return;
            }
            Intent i = new Intent("ACTION_CHINATSP_FACTORY");
            i.setComponent(new ComponentName("com.chinatsp.tfactoryapp", "com.chinatsp.tfactoryapp.MainActivity"));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(act, "无法启动工程模式：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    static void openEvsDebugTool(Activity act) {
        try {
            Intent launch = act.getPackageManager().getLaunchIntentForPackage("com.changan.evstool");
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                act.startActivity(launch);
                return;
            }
            Intent i = new Intent();
            i.setComponent(new ComponentName("com.changan.evstool", "com.changan.evstool.MainActivity"));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(act, "无法启动 EVS 360 调试工具", Toast.LENGTH_SHORT).show();
        }
    }

    static void openSoundEffectPage(Activity act) {
        try {
            Intent intent = new Intent();
            intent.setComponent(new ComponentName(
                    ToolboxAccessibilityService.SETTING_PKG,
                    ToolboxAccessibilityService.SETTING_DETAIL_CLS));
            intent.putExtra(ToolboxAccessibilityService.EXTRA_DEST_PAGE, ToolboxAccessibilityService.VAL_SOUND_EFFECT_PAGE);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            act.startActivity(intent);
        } catch (Throwable t) {
            Toast.makeText(act, "无法打开车机音效设置", Toast.LENGTH_SHORT).show();
        }
    }

    static void openAirConditionerPage(Activity act) {
        try {
            Intent intent = new Intent();
            intent.setComponent(new ComponentName(
                    ToolboxAccessibilityService.AC_PKG,
                    ToolboxAccessibilityService.AC_MAIN_CLS));
            intent.putExtra("formApp", "launcher");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            act.startActivity(intent);
        } catch (Throwable t) {
            Toast.makeText(act, "无法打开车机空调界面", Toast.LENGTH_SHORT).show();
        }
    }

    static void openNativeAndroidSettings(Activity act) {
        try {
            Intent i = new Intent(Settings.ACTION_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(act, "无法打开 Android 系统设置", Toast.LENGTH_SHORT).show();
        }
    }

    static void openOwnAppDetails(Activity act) {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            i.setData(Uri.parse("package:" + act.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(act, "无法打开应用信息页面", Toast.LENGTH_SHORT).show();
        }
    }

    private static int dp(Activity act, int v) {
        return CubeUiKit.dp(act, v);
    }
}
