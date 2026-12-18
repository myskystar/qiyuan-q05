package com.qiyuanq05.cube;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.qiyuanq05.cube.ai.AccEdgeGlowOverlay;
import com.qiyuanq05.cube.ai.InterruptVoicePlayer;
import com.qiyuanq05.cube.ai.SmartBroadcastEngine;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Full-vehicle Smart Voice Broadcast console (26 rules, default all OFF, MCU-interrupt preemption)
 * plus ACC / L2 peripheral-vision diffused edge glow overlay controls.
 */
final class SmartBroadcastPaneBuilder {

    private SmartBroadcastPaneBuilder() {}

    static View build(final Activity act, final CubeUiKit.CubeTheme t, final ToolboxPrefs prefs) {
        final LinearLayout page = new LinearLayout(act);
        page.setOrientation(LinearLayout.VERTICAL);

        final TextView tvSummary = new TextView(act);
        final Button[] btnScenePreview = new Button[ToolboxPrefs.GLOW_SCENE_COUNT];
        final View[] dotSceneColor = new View[ToolboxPrefs.GLOW_SCENE_COUNT];
        final TextView[] tvSceneRange = new TextView[ToolboxPrefs.GLOW_SCENE_COUNT];
        final TextView[] tvSceneSpeed = new TextView[ToolboxPrefs.GLOW_SCENE_COUNT];
        final SeekBar[] sbSceneRange = new SeekBar[ToolboxPrefs.GLOW_SCENE_COUNT];
        final SeekBar[] sbSceneSpeed = new SeekBar[ToolboxPrefs.GLOW_SCENE_COUNT];
        final CubeUiKit.NavRowHolder[] rowAudioCh = new CubeUiKit.NavRowHolder[1];
        final Map<String, Switch> ruleSwitchMap = new LinkedHashMap<String, Switch>();
        final Map<String, Button> ruleSoundBtnMap = new LinkedHashMap<String, Button>();
        final boolean[] programmatic = new boolean[] { false };

        final Runnable refreshHeader = new Runnable() {
            @Override
            public void run() {
                tvSummary.setText(SmartBroadcastEngine.getInstance().getStatusSummary(act));
                if (rowAudioCh[0] != null) {
                    rowAudioCh[0].tvValue.setText(ToolboxPrefs.describeAudioChannel(prefs.getBroadcastAudioChannel()));
                }
                int activePv = AccEdgeGlowOverlay.getInstance().getPreviewScene();
                for (int i = 0; i < ToolboxPrefs.GLOW_SCENE_COUNT; i++) {
                    if (btnScenePreview[i] != null) {
                        btnScenePreview[i].setText(activePv == i ? "停止试用" : "试用");
                    }
                    if (dotSceneColor[i] != null) {
                        applyColorDot(act, dotSceneColor[i], prefs.getGlowSceneColor(i), t);
                    }
                    int rng = prefs.getGlowSceneRange(i);
                    int spd = prefs.getGlowSceneSpeed(i);
                    if (tvSceneRange[i] != null) tvSceneRange[i].setText("边缘范围 " + rng + "%");
                    if (tvSceneSpeed[i] != null) tvSceneSpeed[i].setText("闪烁速度 " + AccEdgeGlowOverlay.describeSpeed(spd));
                }
                for (SmartBroadcastEngine.RuleSpec r : SmartBroadcastEngine.RULES) {
                    Button b = ruleSoundBtnMap.get(r.id);
                    if (b != null) {
                        int customCnt = SmartBroadcastEngine.countCustomClips(prefs, r);
                        b.setText(customCnt > 0 ? ("音效·自定(" + customCnt + ")") : "音效");
                    }
                }
            }
        };

        // Preload all 55 bundled HD clips in background for <5ms MCU-interrupt response
        SmartBroadcastEngine.getInstance().warmupAudio(act);

        // ---- Section 1: Smart Broadcast Master Control ----
        page.addView(CubeUiKit.makeSectionHeader(act, t, "全车智能语音播报（26 项实车事件）", 0));
        LinearLayout topCard = CubeUiKit.makeGroupedCard(act, t);
        LinearLayout topBody = new LinearLayout(act);
        topBody.setOrientation(LinearLayout.VERTICAL);
        topBody.setPadding(dp(act, 18), dp(act, 14), dp(act, 18), dp(act, 14));

        tvSummary.setTextColor(t.textPrimary);
        CubeUiKit.setSp(tvSummary, 13.5f);
        tvSummary.setTypeface(null, Typeface.BOLD);
        topBody.addView(tvSummary);

        TextView tvNote = new TextView(act);
        tvNote.setText("内置高清人声 + 分类音效库自动扫描（/音效/智能播报/），支持每项事件独立点击试听、自定义替换与删除，新事件触发零延迟打断。");
        tvNote.setTextColor(t.textSecondary);
        CubeUiKit.setSp(tvNote, 12.5f);
        LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nLp.topMargin = dp(act, 6);
        topBody.addView(tvNote, nLp);

        topBody.addView(makeBtnRow(act, 12,
                makeBtn(act, t, "一键全开（25项）", true, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        String[] batchIds = SmartBroadcastEngine.recommendedBatchRuleIds();
                        prefs.setAllBroadcastRulesEnabled(batchIds, true);
                        syncSwitchesByPrefs(ruleSwitchMap, prefs, programmatic);
                        CarLogForegroundService.ensureStarted(act);
                        refreshHeader.run();
                        Toast.makeText(act, "已开启 25 项智能播报（混动发动机启停默认保持关闭，可手动开启）", Toast.LENGTH_SHORT).show();
                    }
                }),
                makeBtn(act, t, "一键全关", false, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        prefs.setAllBroadcastRulesEnabled(SmartBroadcastEngine.allRuleIds(), false);
                        syncSwitchesByPrefs(ruleSwitchMap, prefs, programmatic);
                        InterruptVoicePlayer.getInstance().stopImmediately();
                        refreshHeader.run();
                        Toast.makeText(act, "已关闭全部智能播报", Toast.LENGTH_SHORT).show();
                    }
                }),
                makeBtn(act, t, "手机推送音效", false, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        AppManagerPaneBuilder.showPhonePushSheet(act, t, refreshHeader);
                    }
                }),
                makeBtn(act, t, "静音中断", false, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        InterruptVoicePlayer.getInstance().stopImmediately();
                        Toast.makeText(act, "已中断当前播报", Toast.LENGTH_SHORT).show();
                    }
                })));
        topCard.addView(topBody);
        rowAudioCh[0] = CubeUiKit.addNavRow(act, t, topCard, "播放音频通道（Android 9）",
                ToolboxPrefs.describeAudioChannel(prefs.getBroadcastAudioChannel()), true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        CubeModalKit.showSingleChoiceModal(act, t, "选择播报音频通道（双保险切换）",
                                new String[] {
                                        "导航播报通道（默认）",
                                        "媒体音乐通道 (USAGE_MEDIA)",
                                        "语音助手通道 (USAGE_ASSISTANT)",
                                        "系统通知通道 (USAGE_NOTIFICATION)",
                                        "闹钟提醒通道 (USAGE_ALARM)",
                                        "来电铃声通道 (USAGE_RINGTONE)",
                                        "系统提示音通道 (USAGE_SONIFICATION)"
                                },
                                new String[] {
                                        "标准导航语音通道（USAGE_ASSISTANCE_NAVIGATION_GUIDANCE），自动压低音乐音量",
                                        "常规多媒体通道，跟随车机主媒体音量",
                                        "语音助手专用通道，适合被导航通道静音的车机场景",
                                        "系统通知通道，独立于音乐混音",
                                        "闹钟高优先级通道，穿透静音与互联时常用",
                                        "来电铃声通道，独立铃声音量控制",
                                        "系统按键/提示音通道，轻量化兜底"
                                },
                                prefs.getBroadcastAudioChannel(),
                                new CubeModalKit.ChoiceCallback() {
                                    @Override public void onSelect(int idx) {
                                        prefs.setBroadcastAudioChannel(idx);
                                        refreshHeader.run();
                                        Toast.makeText(act, "已切换为：" + ToolboxPrefs.describeAudioChannel(idx) + "，可点击下方「试听」测试声音", Toast.LENGTH_SHORT).show();
                                    }
                                });
                    }
                });
        page.addView(topCard);

        // ---- Section 2: 4-Scene Independent Diffused Screen Edge Glow ----
        page.addView(CubeUiKit.makeSectionHeader(act, t, "屏幕边缘漫反射光圈（4 场景独立可调）", 16));
        LinearLayout glowCard = CubeUiKit.makeGroupedCard(act, t);

        LinearLayout glowIntro = new LinearLayout(act);
        glowIntro.setOrientation(LinearLayout.VERTICAL);
        glowIntro.setPadding(dp(act, 18), dp(act, 12), dp(act, 18), dp(act, 12));
        TextView tvGlowHint = new TextView(act);
        tvGlowHint.setText("仅在以下 4 种场景触发全屏四边漫反射光圈（完全穿透触控、退出即自动熄灭）；每项独立设置开关、范围、速度、RGB 颜色与即时试用。");
        tvGlowHint.setTextColor(t.textSecondary);
        CubeUiKit.setSp(tvGlowHint, 12.5f);
        glowIntro.addView(tvGlowHint);
        glowCard.addView(glowIntro);

        final String[] sceneNames = new String[] {
                "1. ACC 自适应巡航",
                "2. L2 辅助驾驶",
                "3. 跟车距离过近",
                "4. 前车急刹 / 碰撞预警 / 主动刹车"
        };
        final String[] sceneSubs = new String[] {
                "仅在纯 ACC 激活时点亮，踩刹车待机或退出即熄灭",
                "仅在 IACC/L2 激活时点亮，优先级高于 ACC",
                "检测到前方跟车过近时警示，优先叠加于巡航光效之上",
                "前车急刹、碰撞预警或主动紧急制动介入时最高优先级警示"
        };

        for (int i = 0; i < ToolboxPrefs.GLOW_SCENE_COUNT; i++) {
            final int sceneIdx = i;
            glowCard.addView(CubeUiKit.makeInsetDivider(act, t));
            LinearLayout block = new LinearLayout(act);
            block.setOrientation(LinearLayout.VERTICAL);
            block.setPadding(dp(act, 18), dp(act, 12), dp(act, 16), dp(act, 12));

            // Row 1: Color Dot + Title/Sub + [RGB选色] + [试用] + [Switch]
            LinearLayout topRow = new LinearLayout(act);
            topRow.setOrientation(LinearLayout.HORIZONTAL);
            topRow.setGravity(Gravity.CENTER_VERTICAL);

            View dot = new View(act);
            int dotSz = dp(act, 22);
            applyColorDot(act, dot, prefs.getGlowSceneColor(sceneIdx), t);
            dotSceneColor[sceneIdx] = dot;
            LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dotSz, dotSz);
            dotLp.rightMargin = dp(act, 10);
            topRow.addView(dot, dotLp);

            LinearLayout titleCol = new LinearLayout(act);
            titleCol.setOrientation(LinearLayout.VERTICAL);
            TextView tvSt = new TextView(act);
            tvSt.setText(sceneNames[sceneIdx]);
            tvSt.setTextColor(t.textPrimary);
            CubeUiKit.setSp(tvSt, 15f);
            tvSt.setTypeface(null, Typeface.BOLD);
            titleCol.addView(tvSt);

            TextView tvSs = new TextView(act);
            tvSs.setText(sceneSubs[sceneIdx]);
            tvSs.setTextColor(t.textSecondary);
            CubeUiKit.setSp(tvSs, 12f);
            tvSs.setPadding(0, dp(act, 2), 0, 0);
            titleCol.addView(tvSs);
            topRow.addView(titleCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            Button btnColor = CubeUiKit.makeActionButton(act, t, "RGB 选色", false);
            CubeUiKit.setSp(btnColor, 12f);
            btnColor.setPadding(dp(act, 10), 0, dp(act, 10), 0);
            btnColor.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int initRgb = prefs.getGlowSceneColor(sceneIdx);
                    RgbColorPickerModal.show(act, t, sceneNames[sceneIdx] + " · RGB 选色盘", initRgb,
                            new RgbColorPickerModal.Callback() {
                                @Override public void onLivePreview(int rgb) {
                                    AccEdgeGlowOverlay.getInstance().updateLivePreviewStyle(
                                            act, sceneIdx, rgb,
                                            prefs.getGlowSceneRange(sceneIdx),
                                            prefs.getGlowSceneSpeed(sceneIdx));
                                }
                                @Override public void onConfirm(int rgb) {
                                    prefs.setGlowSceneColor(sceneIdx, rgb);
                                    AccEdgeGlowOverlay.getInstance().syncFromPrefs(act);
                                    refreshHeader.run();
                                    Toast.makeText(act, String.format(Locale.US, "已应用颜色 #%02X%02X%02X",
                                            Color.red(rgb), Color.green(rgb), Color.blue(rgb)), Toast.LENGTH_SHORT).show();
                                }
                            });
                }
            });
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(act, 34));
            cLp.leftMargin = dp(act, 8);
            topRow.addView(btnColor, cLp);

            Button btnPv = CubeUiKit.makeActionButton(act, t, "试用", false);
            CubeUiKit.setSp(btnPv, 12f);
            btnPv.setPadding(dp(act, 12), 0, dp(act, 12), 0);
            btnPv.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    String msg = AccEdgeGlowOverlay.getInstance().toggleScenePreview(act, sceneIdx);
                    refreshHeader.run();
                    Toast.makeText(act, msg, Toast.LENGTH_SHORT).show();
                }
            });
            btnScenePreview[sceneIdx] = btnPv;
            LinearLayout.LayoutParams pvLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(act, 34));
            pvLp.leftMargin = dp(act, 8);
            pvLp.rightMargin = dp(act, 10);
            topRow.addView(btnPv, pvLp);

            Switch swScene = new Switch(act);
            swScene.setChecked(prefs.isGlowSceneEnabled(sceneIdx));
            CubeUiKit.styleSwitch(act, swScene, t);
            swScene.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                    prefs.setGlowSceneEnabled(sceneIdx, checked);
                    AccEdgeGlowOverlay.getInstance().syncFromPrefs(act);
                    if (checked) CarLogForegroundService.ensureStarted(act);
                    refreshHeader.run();
                }
            });
            topRow.addView(swScene);
            block.addView(topRow);

            // Row 2: Range & Speed Sliders side-by-side (clean landscape layout!)
            LinearLayout slidersRow = new LinearLayout(act);
            slidersRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            srLp.topMargin = dp(act, 10);

            LinearLayout rangeCol = new LinearLayout(act);
            rangeCol.setOrientation(LinearLayout.VERTICAL);
            TextView tvRng = new TextView(act);
            tvRng.setTextColor(t.textSecondary);
            CubeUiKit.setSp(tvRng, 12f);
            tvSceneRange[sceneIdx] = tvRng;
            rangeCol.addView(tvRng);
            SeekBar sbRng = new SeekBar(act);
            sbRng.setMax(85); // 15..100
            sbRng.setProgress(prefs.getGlowSceneRange(sceneIdx) - 15);
            sbRng.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    int val = 15 + progress;
                    tvRng.setText("边缘范围 " + val + "%");
                    if (!fromUser) return;
                    prefs.setGlowSceneRange(sceneIdx, val);
                    AccEdgeGlowOverlay.getInstance().updateLivePreviewStyle(
                            act, sceneIdx, prefs.getGlowSceneColor(sceneIdx), val, prefs.getGlowSceneSpeed(sceneIdx));
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {
                    AccEdgeGlowOverlay.getInstance().syncFromPrefs(act);
                }
            });
            sbSceneRange[sceneIdx] = sbRng;
            rangeCol.addView(sbRng);
            LinearLayout.LayoutParams rcLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            rcLp.rightMargin = dp(act, 14);
            slidersRow.addView(rangeCol, rcLp);

            LinearLayout speedCol = new LinearLayout(act);
            speedCol.setOrientation(LinearLayout.VERTICAL);
            TextView tvSpd = new TextView(act);
            tvSpd.setTextColor(t.textSecondary);
            CubeUiKit.setSp(tvSpd, 12f);
            tvSceneSpeed[sceneIdx] = tvSpd;
            speedCol.addView(tvSpd);
            SeekBar sbSpd = new SeekBar(act);
            sbSpd.setMax(90); // 10..100
            sbSpd.setProgress(prefs.getGlowSceneSpeed(sceneIdx) - 10);
            sbSpd.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    int val = 10 + progress;
                    tvSpd.setText("闪烁速度 " + AccEdgeGlowOverlay.describeSpeed(val));
                    if (!fromUser) return;
                    prefs.setGlowSceneSpeed(sceneIdx, val);
                    AccEdgeGlowOverlay.getInstance().updateLivePreviewStyle(
                            act, sceneIdx, prefs.getGlowSceneColor(sceneIdx), prefs.getGlowSceneRange(sceneIdx), val);
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {
                    AccEdgeGlowOverlay.getInstance().syncFromPrefs(act);
                }
            });
            sbSceneSpeed[sceneIdx] = sbSpd;
            speedCol.addView(sbSpd);
            slidersRow.addView(speedCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            block.addView(slidersRow, srLp);
            glowCard.addView(block);
        }

        glowCard.addView(CubeUiKit.makeInsetDivider(act, t));
        LinearLayout glowFoot = new LinearLayout(act);
        glowFoot.setOrientation(LinearLayout.VERTICAL);
        glowFoot.setPadding(dp(act, 16), dp(act, 10), dp(act, 16), dp(act, 14));
        glowFoot.addView(makeBtnRow(act, 0,
                makeBtn(act, t, "停止当前光圈试用", false, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        AccEdgeGlowOverlay.getInstance().stopPreview(act);
                        refreshHeader.run();
                        Toast.makeText(act, "已关闭光圈试用", Toast.LENGTH_SHORT).show();
                    }
                }),
                makeBtn(act, t, "恢复 4 场景默认颜色与速度", false, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        prefs.resetAllGlowSceneParams();
                        for (int i = 0; i < ToolboxPrefs.GLOW_SCENE_COUNT; i++) {
                            if (sbSceneRange[i] != null) sbSceneRange[i].setProgress(prefs.getGlowSceneRange(i) - 15);
                            if (sbSceneSpeed[i] != null) sbSceneSpeed[i].setProgress(prefs.getGlowSceneSpeed(i) - 10);
                        }
                        AccEdgeGlowOverlay.getInstance().syncFromPrefs(act);
                        refreshHeader.run();
                        Toast.makeText(act, "已恢复 4 场景默认颜色、范围与闪烁速度", Toast.LENGTH_SHORT).show();
                    }
                })));
        glowCard.addView(glowFoot);
        page.addView(glowCard);

        // ---- Sections 3..6: All 26 Rules Grouped by Category ----
        String[] categories = new String[] {
                SmartBroadcastEngine.CAT_DOOR,
                SmartBroadcastEngine.CAT_ADAS,
                SmartBroadcastEngine.CAT_DRIVE,
                SmartBroadcastEngine.CAT_LIGHT
        };
        for (String cat : categories) {
            page.addView(CubeUiKit.makeSectionHeader(act, t, cat, 16));
            LinearLayout group = CubeUiKit.makeGroupedCard(act, t);
            boolean first = true;
            for (final SmartBroadcastEngine.RuleSpec rule : SmartBroadcastEngine.RULES) {
                if (!cat.equals(rule.category)) continue;
                if (!first) group.addView(CubeUiKit.makeInsetDivider(act, t));
                first = false;

                LinearLayout row = new LinearLayout(act);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(dp(act, 58));
                row.setPadding(dp(act, 18), dp(act, 9), dp(act, 16), dp(act, 9));

                LinearLayout col = new LinearLayout(act);
                col.setOrientation(LinearLayout.VERTICAL);
                TextView tvT = new TextView(act);
                tvT.setText(rule.number + ". " + rule.title);
                tvT.setTextColor(t.textPrimary);
                CubeUiKit.setSp(tvT, 15f);
                tvT.setTypeface(null, Typeface.BOLD);
                col.addView(tvT);

                TextView tvSub = new TextView(act);
                tvSub.setText(rule.subtitle);
                tvSub.setTextColor(t.textSecondary);
                CubeUiKit.setSp(tvSub, 12f);
                tvSub.setPadding(0, dp(act, 2), 0, 0);
                col.addView(tvSub);
                row.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                Button btnSound = CubeUiKit.makeActionButton(act, t, "音效", false);
                CubeUiKit.setSp(btnSound, 12.5f);
                btnSound.setPadding(dp(act, 12), 0, dp(act, 12), 0);
                btnSound.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        List<SoundPickerModal.SlotSpec> slots = new ArrayList<SoundPickerModal.SlotSpec>();
                        for (SmartBroadcastEngine.ClipSlot cs : rule.clips) {
                            List<SoundPickerModal.BuiltinOption> bos = new ArrayList<SoundPickerModal.BuiltinOption>();
                            bos.add(new SoundPickerModal.BuiltinOption(
                                    "",
                                    "默认高清语音（" + cs.label + "）",
                                    "软件自带默认 · 零延迟即时打断",
                                    InterruptVoicePlayer.ASSET_PREFIX + cs.clipId + ".mp3"));
                            slots.add(new SoundPickerModal.SlotSpec(
                                    cs.clipId,
                                    cs.label,
                                    prefs.getCustomBroadcastClipPath(cs.clipId),
                                    bos));
                        }
                        SoundPickerModal.showMulti(
                                act, t,
                                rule.title + " · 音效选择",
                                rule.id,
                                slots,
                                new SoundPickerModal.ConfirmCallback() {
                                    @Override
                                    public void onConfirm(Map<String, String> selections) {
                                        for (Map.Entry<String, String> e : selections.entrySet()) {
                                            prefs.setCustomBroadcastClipPath(e.getKey(), e.getValue());
                                        }
                                        refreshHeader.run();
                                        Toast.makeText(act, "已保存「" + rule.title + "」音效设置", Toast.LENGTH_SHORT).show();
                                    }
                                },
                                new SoundPickerModal.FileDeletedCallback() {
                                    @Override
                                    public void onFileDeleted(File deletedFile) {
                                        if (deletedFile != null) {
                                            prefs.clearCustomBroadcastPathsMatching(
                                                    deletedFile.getAbsolutePath(),
                                                    SmartBroadcastEngine.ALL_CLIP_IDS);
                                        }
                                        refreshHeader.run();
                                    }
                                });
                    }
                });
                ruleSoundBtnMap.put(rule.id, btnSound);
                LinearLayout.LayoutParams tryLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, dp(act, 34));
                tryLp.leftMargin = dp(act, 10);
                tryLp.rightMargin = dp(act, 12);
                row.addView(btnSound, tryLp);

                Switch sw = new Switch(act);
                sw.setChecked(prefs.isBroadcastRuleEnabled(rule.id));
                CubeUiKit.styleSwitch(act, sw, t);
                sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                        if (programmatic[0]) return;
                        prefs.setBroadcastRuleEnabled(rule.id, checked);
                        if (checked) CarLogForegroundService.ensureStarted(act);
                        refreshHeader.run();
                    }
                });
                ruleSwitchMap.put(rule.id, sw);
                row.addView(sw);
                group.addView(row);
            }
            page.addView(group);
        }

        refreshHeader.run();
        return page;
    }

    private static void syncSwitchesByPrefs(Map<String, Switch> map, ToolboxPrefs prefs, boolean[] guard) {
        guard[0] = true;
        try {
            for (Map.Entry<String, Switch> e : map.entrySet()) {
                e.getValue().setChecked(prefs.isBroadcastRuleEnabled(e.getKey()));
            }
        } finally {
            guard[0] = false;
        }
    }

    private static LinearLayout makeBtnRow(Activity act, int topMarginDp, Button... btns) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(act, topMarginDp);
        row.setLayoutParams(rlp);
        for (int i = 0; i < btns.length; i++) {
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dp(act, 42), 1f);
            if (i > 0) blp.leftMargin = dp(act, 8);
            row.addView(btns[i], blp);
        }
        return row;
    }

    private static Button makeBtn(Activity act, CubeUiKit.CubeTheme t, String text, boolean primary,
                                  View.OnClickListener listener) {
        Button b = CubeUiKit.makeActionButton(act, t, text, primary);
        b.setSingleLine(true);
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        CubeUiKit.setSp(b, 12.5f);
        b.setTypeface(null, Typeface.BOLD);
        b.setPadding(dp(act, 8), 0, dp(act, 8), 0);
        b.setOnClickListener(listener);
        return b;
    }

    private static void applyColorDot(Activity act, View dot, int rgb, CubeUiKit.CubeTheme t) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(0xFF000000 | (rgb & 0x00FFFFFF));
        gd.setStroke(CubeUiKit.hairlinePx(act), t.btnStroke);
        dot.setBackground(gd);
    }

    private static int dp(Activity act, int v) { return CubeUiKit.dp(act, v); }
}
