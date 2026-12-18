package com.qiyuanq05.cube;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.qiyuanq05.cube.ai.ExteriorAudioEngine;
import com.qiyuanq05.cube.ai.Q05VhalBridge;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Exterior Sound control console ("灵犀随行"):
 *   1. Live status & emergency mute
 *   2. Exterior Megaphone (8 built-in phrases, scanned custom audio, custom text phrases, hold-to-talk mic, 50%~150% volume)
 *   3. Custom Low-Speed Pedestrian Warning (AVAS takeover, smooth fade-in/out & speed-following volume up to 40 km/h, R-gear sound)
 */
final class ExteriorAudioPaneBuilder {

    private ExteriorAudioPaneBuilder() {
    }

    static View build(final Activity act, final CubeUiKit.CubeTheme t) {
        final ExteriorAudioPrefs prefs = new ExteriorAudioPrefs(act);
        final ExteriorAudioEngine engine = ExteriorAudioEngine.getInstance();
        final Handler uiHandler = new Handler(Looper.getMainLooper());

        // Ensure unified `/sdcard/音效/` categorized directories exist (zero stray folders)
        SoundLibraryManager.ensureAllDirectoriesAsync();
        engine.syncServiceState(act);

        final LinearLayout page = new LinearLayout(act);
        page.setOrientation(LinearLayout.VERTICAL);

        final TextView tvStatusMain = new TextView(act);
        final TextView tvStatusDetail = new TextView(act);
        final Button[] btnHoldMic = new Button[1];
        final LinearLayout[] customPhraseHost = new LinearLayout[1];
        final LinearLayout[] scannedMegaHost = new LinearLayout[1];

        final CubeUiKit.NavRowHolder[] rowMicMode = new CubeUiKit.NavRowHolder[1];
        final CubeUiKit.NavRowHolder[] rowAvasPreset = new CubeUiKit.NavRowHolder[1];
        final CubeUiKit.NavRowHolder[] rowAvasMaxSpd = new CubeUiKit.NavRowHolder[1];
        final CubeUiKit.NavRowHolder[] rowRevPreset = new CubeUiKit.NavRowHolder[1];
        final TextView[] tvMegaVolVal = new TextView[1];
        final TextView[] tvMicGainVal = new TextView[1];
        final TextView[] tvAvasVolVal = new TextView[1];

        final Runnable[] refreshRef = new Runnable[1];
        final Runnable refreshAll = new Runnable() {
            @Override
            public void run() {
                ExteriorAudioEngine.StatusSnapshot st = engine.getStatusSnapshot(act);
                tvStatusMain.setText("当前状态：" + st.activeDesc);
                tvStatusMain.setTextColor((st.avasPlaying || st.megaphoneActive)
                        ? t.statusGreen : t.textPrimary);

                String oemDesc = st.oemLowSeepKey < 0 ? "未知"
                        : (st.oemLowSeepKey == 0 ? "0(已静音压制)" : (st.oemLowSeepKey + "(原厂开启)"));
                String engDesc = Q05VhalBridge.describeEngineStatus(st.engineStatus);
                String gearDesc = Q05VhalBridge.describeGearPublic(st.gear);
                String gainPart = st.avasPlaying ? String.format(Locale.CHINA, " · 实时输出音量 %d%%", st.currentGainPct) : "";
                tvStatusDetail.setText(String.format(Locale.CHINA,
                        "车速 %.1f km/h · %s 挡 · 发动机：%s\n原厂低速音：%s%s",
                        st.speedKmh, gearDesc, engDesc, oemDesc, gainPart));

                if (btnHoldMic[0] != null) {
                    if (st.micRecording) {
                        long sec = Math.max(1L, (engine.getMicElapsedMs() + 500L) / 1000L);
                        boolean live = prefs.getMicMode() == ExteriorAudioPrefs.MIC_MODE_LIVE_PASSTHROUGH;
                        btnHoldMic[0].setText(live
                                ? ("正在车外实时喊话（" + sec + "s · 松手停止）")
                                : ("正在录音（" + sec + "s · 松手立即向车外播报）"));
                        btnHoldMic[0].setBackground(CubeUiKit.roundedRect(t.statusRed, 0, 0, dp(act, 14)));
                        btnHoldMic[0].setTextColor(Color.WHITE);
                    } else {
                        boolean live = prefs.getMicMode() == ExteriorAudioPrefs.MIC_MODE_LIVE_PASSTHROUGH;
                        btnHoldMic[0].setText(live
                                ? "按住车外实时喊话（直通模式）"
                                : "按住车外喊话（松手播报 · 防啸叫）");
                        btnHoldMic[0].setBackground(CubeUiKit.roundedRect(t.primaryBtnBg, 0, 0, dp(act, 14)));
                        btnHoldMic[0].setTextColor(Color.WHITE);
                    }
                }

                if (rowMicMode[0] != null) {
                    rowMicMode[0].tvValue.setText(prefs.getMicMode() == ExteriorAudioPrefs.MIC_MODE_LIVE_PASSTHROUGH
                            ? "实时直通喊话" : "松手即播（零啸叫推荐）");
                }
                if (tvMegaVolVal[0] != null) {
                    tvMegaVolVal[0].setText("车外喊话音量 " + prefs.getMegaphoneVolumePct() + "%");
                }
                if (tvMicGainVal[0] != null) {
                    tvMicGainVal[0].setText("麦克风放大增益 " + prefs.getMicGainPct() + "%");
                }
                if (rowAvasPreset[0] != null) {
                    int nCustom = SoundLibraryManager.scanCategoryFiles(SoundLibraryManager.CAT_AVAS).size();
                    rowAvasPreset[0].tvValue.setText(prefs.describeAvasPresetSelection()
                            + (nCustom > 0 ? (" · 扫描 " + nCustom + " 个") : ""));
                }
                if (rowAvasMaxSpd[0] != null) {
                    rowAvasMaxSpd[0].tvValue.setText(prefs.getAvasMaxSpeedKmh() + " km/h");
                }
                if (tvAvasVolVal[0] != null) {
                    tvAvasVolVal[0].setText("提示音输出音量 " + prefs.getAvasVolumePct() + "%");
                }
                if (rowRevPreset[0] != null) {
                    int nRev = SoundLibraryManager.scanCategoryFiles(SoundLibraryManager.CAT_REVERSE).size();
                    rowRevPreset[0].tvValue.setText(prefs.describeReversePresetSelection()
                            + (nRev > 0 ? (" · 扫描 " + nRev + " 个") : ""));
                }
                if (scannedMegaHost[0] != null) {
                    rebuildScannedMegaphoneFiles(act, t, engine, scannedMegaHost[0], refreshRef[0]);
                }
            }
        };
        refreshRef[0] = refreshAll;

        final Runnable micTicker = new Runnable() {
            @Override
            public void run() {
                if (engine.getStatusSnapshot(act).micRecording) {
                    refreshAll.run();
                    uiHandler.postDelayed(this, 250L);
                }
            }
        };

        final ExteriorAudioEngine.StateListener engListener = new ExteriorAudioEngine.StateListener() {
            @Override public void onExteriorAudioStateChanged() { refreshAll.run(); }
        };
        page.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                engine.addStateListener(engListener);
                refreshAll.run();
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                engine.removeStateListener(engListener);
                uiHandler.removeCallbacks(micTicker);
            }
        });

        // =====================================================================
        // Section 1: Live Status & Emergency Mute
        // =====================================================================
        page.addView(CubeUiKit.makeSectionHeader(act, t, "灵犀随行 · 运行状态", 0));
        LinearLayout statusCard = CubeUiKit.makeGroupedCard(act, t);
        LinearLayout statusBody = new LinearLayout(act);
        statusBody.setOrientation(LinearLayout.VERTICAL);
        statusBody.setPadding(dp(act, 18), dp(act, 14), dp(act, 18), dp(act, 14));

        tvStatusMain.setTextColor(t.textPrimary);
        CubeUiKit.setSp(tvStatusMain, 14.5f);
        tvStatusMain.setTypeface(null, Typeface.BOLD);
        statusBody.addView(tvStatusMain);

        tvStatusDetail.setTextColor(t.textSecondary);
        CubeUiKit.setSp(tvStatusDetail, 12.5f);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = dp(act, 6);
        statusBody.addView(tvStatusDetail, dLp);

        statusBody.addView(makeBtnRow(act, 12,
                makeBtn(act, t, "一键紧急静音", false, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        engine.stopAll(act);
                        Toast.makeText(act, "已停止全部车外音频并关闭外放闸门", Toast.LENGTH_SHORT).show();
                    }
                }),
                makeBtn(act, t, "外放试听行人音", true, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        engine.previewCurrentAvas(act);
                    }
                }),
                makeBtn(act, t, "手机推送音效", false, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        AppManagerPaneBuilder.showPhonePushSheet(act, t, refreshAll);
                    }
                })));
        statusCard.addView(statusBody);
        page.addView(statusCard);

        // =====================================================================
        // Section 2: Exterior Megaphone (Preset Phrases + Hold-to-Talk Mic + Custom)
        // =====================================================================
        page.addView(CubeUiKit.makeSectionHeader(act, t, "车外喊话（预设语音与麦克风喊话）", 16));
        LinearLayout megaCard = CubeUiKit.makeGroupedCard(act, t);
        LinearLayout megaBody = new LinearLayout(act);
        megaBody.setOrientation(LinearLayout.VERTICAL);
        megaBody.setPadding(dp(act, 18), dp(act, 14), dp(act, 18), dp(act, 14));

        // 8 built-in quick phrase buttons (2 rows of 4)
        for (int r = 0; r < 2; r++) {
            Button[] rowBtns = new Button[4];
            for (int c = 0; c < 4; c++) {
                final int idx = r * 4 + c;
                final ExteriorAudioPrefs.PresetPhrase ph = ExteriorAudioPrefs.BUILTIN_PHRASES[idx];
                rowBtns[c] = makeBtn(act, t, ph.label, idx == 0, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        engine.playPresetPhrase(act, idx);
                    }
                });
            }
            megaBody.addView(makeBtnRow(act, r == 0 ? 0 : 10, rowBtns));
        }

        // Large Hold-to-Talk Microphone Megaphone Button
        Button holdBtn = CubeUiKit.makeActionButton(act, t, "按住车外喊话（松手播报 · 防啸叫）", true);
        holdBtn.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    if (!hasMicPermission(act)) {
                        Toast.makeText(act, "请先在系统设置中授予麦克风权限", Toast.LENGTH_SHORT).show();
                        return true;
                    }
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                    engine.startMicBroadcast(act);
                    refreshAll.run();
                    uiHandler.removeCallbacks(micTicker);
                    uiHandler.postDelayed(micTicker, 250L);
                    return true;
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    v.getParent().requestDisallowInterceptTouchEvent(false);
                    uiHandler.removeCallbacks(micTicker);
                    engine.stopMicBroadcast(act);
                    refreshAll.run();
                    return true;
                }
                return false;
            }
        });
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(act, 56));
        hLp.topMargin = dp(act, 14);
        megaBody.addView(holdBtn, hLp);
        btnHoldMic[0] = holdBtn;
        megaCard.addView(megaBody);

        rowMicMode[0] = CubeUiKit.addNavRow(act, t, megaCard, "麦克风喊话模式",
                prefs.getMicMode() == ExteriorAudioPrefs.MIC_MODE_LIVE_PASSTHROUGH
                        ? "实时直通喊话" : "松手即播（零啸叫推荐）",
                true, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        CubeModalKit.showSingleChoiceModal(act, t, "选择车外麦克风喊话模式",
                                new String[] { "松手即播模式（防啸叫推荐）", "实时直通喊话模式" },
                                new String[] {
                                        "按住录音并自动响度归一化，松手后满音量向车外播报，开窗也绝不啸叫",
                                        "按住同步将车内麦克风低延迟直通车外喇叭（开启回声抑制，开窗大音量时注意防啸叫）"
                                },
                                prefs.getMicMode(),
                                new CubeModalKit.ChoiceCallback() {
                                    @Override public void onSelect(int idx) {
                                        prefs.setMicMode(idx);
                                        refreshAll.run();
                                    }
                                });
                    }
                });

        // Exterior megaphone output volume slider (50%..150%, default centered 100%)
        megaCard.addView(CubeUiKit.makeInsetDivider(act, t));
        LinearLayout megaVolRow = new LinearLayout(act);
        megaVolRow.setOrientation(LinearLayout.VERTICAL);
        megaVolRow.setPadding(dp(act, 18), dp(act, 10), dp(act, 18), dp(act, 12));
        TextView tvMegaVol = new TextView(act);
        tvMegaVol.setTextColor(t.textSecondary);
        CubeUiKit.setSp(tvMegaVol, 13f);
        tvMegaVolVal[0] = tvMegaVol;
        megaVolRow.addView(tvMegaVol);
        SeekBar sbMegaVol = new SeekBar(act);
        sbMegaVol.setMax(100); // 50..150%, midpoint 50 == 100%
        sbMegaVol.setProgress(Math.max(0, Math.min(100, prefs.getMegaphoneVolumePct() - 50)));
        sbMegaVol.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int pct = 50 + progress;
                if (fromUser) {
                    prefs.setMegaphoneVolumePct(pct);
                    engine.onMegaphoneVolumeChanged(act);
                }
                tvMegaVol.setText("车外喊话音量 " + pct + "%");
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        megaVolRow.addView(sbMegaVol, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        megaCard.addView(megaVolRow);

        // Mic gain slider
        megaCard.addView(CubeUiKit.makeInsetDivider(act, t));
        LinearLayout gainRow = new LinearLayout(act);
        gainRow.setOrientation(LinearLayout.VERTICAL);
        gainRow.setPadding(dp(act, 18), dp(act, 10), dp(act, 18), dp(act, 12));
        TextView tvGain = new TextView(act);
        tvGain.setTextColor(t.textSecondary);
        CubeUiKit.setSp(tvGain, 13f);
        tvMicGainVal[0] = tvGain;
        gainRow.addView(tvGain);
        SeekBar sbGain = new SeekBar(act);
        sbGain.setMax(200); // 100..300%
        sbGain.setProgress(Math.max(0, prefs.getMicGainPct() - 100));
        sbGain.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int pct = 100 + progress;
                if (fromUser) prefs.setMicGainPct(pct);
                tvGain.setText("麦克风放大增益 " + pct + "%");
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        gainRow.addView(sbGain, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        megaCard.addView(gainRow);

        // Auto-scanned `/sdcard/音效/车外喊话/` custom audio files + custom text phrases
        megaCard.addView(CubeUiKit.makeInsetDivider(act, t));
        LinearLayout scanHost = new LinearLayout(act);
        scanHost.setOrientation(LinearLayout.VERTICAL);
        scannedMegaHost[0] = scanHost;
        megaCard.addView(scanHost);

        LinearLayout customHost = new LinearLayout(act);
        customHost.setOrientation(LinearLayout.VERTICAL);
        customPhraseHost[0] = customHost;
        megaCard.addView(customHost);

        CubeUiKit.addNavRow(act, t, megaCard, "新增自定义文字喊话", "添加 TTS 短语", true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        showAddCustomPhraseModal(act, t, prefs, new Runnable() {
                            @Override public void run() {
                                rebuildCustomPhrases(act, t, prefs, engine, customPhraseHost[0], refreshRef[0]);
                            }
                        });
                    }
                });
        rebuildCustomPhrases(act, t, prefs, engine, customHost, refreshAll);
        rebuildScannedMegaphoneFiles(act, t, engine, scanHost, refreshAll);
        page.addView(megaCard);

        // =====================================================================
        // Section 3: Custom Low-Speed Pedestrian Warning (AVAS Takeover)
        // =====================================================================
        page.addView(CubeUiKit.makeSectionHeader(act, t, "自定义低速行人提示音（替换原厂 3 音）", 16));
        LinearLayout avasCard = CubeUiKit.makeGroupedCard(act, t);

        CubeUiKit.addSwitchRow(act, t, avasCard, "启用自定义行人提示音（接管低速提示音）",
                prefs.isAvasTakeoverEnabled(), false, new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                        engine.onTakeoverToggled(act, on);
                        CarLogForegroundService.ensureStarted(act);
                        refreshAll.run();
                        Toast.makeText(act, on
                                ? "已启用自定义低速行人提示音并自动压制原厂音"
                                : "已关闭自定义行人提示音并恢复原厂提示音", Toast.LENGTH_SHORT).show();
                    }
                });

        CubeUiKit.addSwitchRow(act, t, avasCard, "自动压制原厂提示音（上电自动屏蔽防叠音）",
                prefs.isSuppressOemAvasEnabled(), true, new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                        prefs.setSuppressOemAvasEnabled(on);
                        engine.syncServiceState(act);
                        refreshAll.run();
                    }
                });

        rowAvasPreset[0] = CubeUiKit.addNavRow(act, t, avasCard, "行人提示音音源（点击试听 · 确定生效）",
                prefs.describeAvasPresetSelection(), true, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        List<SoundPickerModal.BuiltinOption> builtins = new ArrayList<SoundPickerModal.BuiltinOption>();
                        builtins.add(new SoundPickerModal.BuiltinOption(
                                "",
                                ExteriorAudioPrefs.AVAS_DEFAULT_TITLE,
                                ExteriorAudioPrefs.AVAS_DEFAULT_SUBTITLE,
                                ExteriorAudioPrefs.AVAS_DEFAULT_ASSET));
                        SoundPickerModal.showSingle(
                                act, t,
                                "选择行人提示音（自动扫描 /音效/行人提醒）",
                                SoundLibraryManager.CAT_AVAS,
                                builtins,
                                prefs.getAvasSelectionKey(),
                                new SoundPickerModal.ConfirmCallback() {
                                    @Override
                                    public void onConfirm(Map<String, String> selections) {
                                        String chosen = selections.get("single");
                                        prefs.setAvasSelectionKey(chosen);
                                        engine.onAvasSelectionConfirmed(act);
                                        refreshAll.run();
                                        Toast.makeText(act, "已选定行人提示音：" + prefs.describeAvasPresetSelection(),
                                                Toast.LENGTH_SHORT).show();
                                    }
                                },
                                new SoundPickerModal.FileDeletedCallback() {
                                    @Override
                                    public void onFileDeleted(File deletedFile) {
                                        if (deletedFile != null && deletedFile.getAbsolutePath().equals(prefs.getAvasSelectionKey())) {
                                            prefs.setAvasSelectionKey("");
                                            engine.onAvasSelectionConfirmed(act);
                                        }
                                        refreshAll.run();
                                    }
                                });
                    }
                });

        CubeUiKit.addSwitchRow(act, t, avasCard, "音量跟随车速",
                prefs.isAvasVolumeFollowSpeedEnabled(), true, new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                        prefs.setAvasVolumeFollowSpeedEnabled(on);
                        engine.onAvasSettingsChanged(act);
                    }
                });

        CubeUiKit.addSwitchRow(act, t, avasCard, "仅纯电行驶触发",
                prefs.isAvasOnlyEv(), true, new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                        prefs.setAvasOnlyEv(on);
                        engine.syncServiceState(act);
                    }
                });

        rowAvasMaxSpd[0] = CubeUiKit.addNavRow(act, t, avasCard, "最高触发车速上限",
                prefs.getAvasMaxSpeedKmh() + " km/h", true, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        final int[] opts = new int[] { 20, 25, 30, 35, 40 };
                        int curIdx = 2;
                        for (int i = 0; i < opts.length; i++) {
                            if (opts[i] == prefs.getAvasMaxSpeedKmh()) curIdx = i;
                        }
                        CubeModalKit.showSingleChoiceModal(act, t, "低速提示音停止车速",
                                new String[] { "20 km/h（国标常规阈值）", "25 km/h", "30 km/h（与原厂一致）", "35 km/h", "40 km/h" },
                                null, curIdx, new CubeModalKit.ChoiceCallback() {
                                    @Override public void onSelect(int idx) {
                                        prefs.setAvasMaxSpeedKmh(opts[idx]);
                                        engine.onAvasSettingsChanged(act);
                                        refreshAll.run();
                                    }
                                });
                    }
                });

        // AVAS volume slider (50%..150%, default centered 100%)
        avasCard.addView(CubeUiKit.makeInsetDivider(act, t));
        LinearLayout volRow = new LinearLayout(act);
        volRow.setOrientation(LinearLayout.VERTICAL);
        volRow.setPadding(dp(act, 18), dp(act, 10), dp(act, 18), dp(act, 12));
        TextView tvVol = new TextView(act);
        tvVol.setTextColor(t.textSecondary);
        CubeUiKit.setSp(tvVol, 13f);
        tvAvasVolVal[0] = tvVol;
        volRow.addView(tvVol);
        SeekBar sbVol = new SeekBar(act);
        sbVol.setMax(100); // 50..150%, midpoint 50 == 100%
        sbVol.setProgress(Math.max(0, Math.min(100, prefs.getAvasVolumePct() - 50)));
        sbVol.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int pct = 50 + progress;
                if (fromUser) {
                    prefs.setAvasVolumePct(pct);
                    engine.onAvasSettingsChanged(act);
                }
                tvVol.setText("提示音输出音量 " + pct + "%");
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        volRow.addView(sbVol, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        avasCard.addView(volRow);

        CubeUiKit.addSwitchRow(act, t, avasCard, "倒车（R 挡）独立提示音",
                prefs.isReverseSeparateEnabled(), true, new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                        prefs.setReverseSeparateEnabled(on);
                        engine.syncServiceState(act);
                        refreshAll.run();
                    }
                });

        rowRevPreset[0] = CubeUiKit.addNavRow(act, t, avasCard, "倒车独立提示音音源",
                prefs.describeReversePresetSelection(), true, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        List<SoundPickerModal.BuiltinOption> builtins = new ArrayList<SoundPickerModal.BuiltinOption>();
                        builtins.add(new SoundPickerModal.BuiltinOption(
                                ExteriorAudioPrefs.REV_KEY_VOICE,
                                ExteriorAudioPrefs.REV_PRESET_LABELS[0],
                                "软件自带默认 · 清晰人声倒车提醒",
                                ExteriorAudioPrefs.REV_VOICE_ASSET));
                        builtins.add(new SoundPickerModal.BuiltinOption(
                                ExteriorAudioPrefs.REV_KEY_CHIME,
                                ExteriorAudioPrefs.REV_PRESET_LABELS[1],
                                "软件自带 · 48kHz 双音循环倒车铃",
                                ExteriorAudioPrefs.REV_CHIME_ASSET));
                        SoundPickerModal.showSingle(
                                act, t,
                                "选择倒车（R 挡）提示音（自动扫描 /音效/倒车提示）",
                                SoundLibraryManager.CAT_REVERSE,
                                builtins,
                                prefs.getReverseSelectionKey(),
                                new SoundPickerModal.ConfirmCallback() {
                                    @Override
                                    public void onConfirm(Map<String, String> selections) {
                                        prefs.setReverseSelectionKey(selections.get("single"));
                                        engine.syncServiceState(act);
                                        refreshAll.run();
                                        Toast.makeText(act, "已选定倒车提示音：" + prefs.describeReversePresetSelection(),
                                                Toast.LENGTH_SHORT).show();
                                    }
                                },
                                new SoundPickerModal.FileDeletedCallback() {
                                    @Override
                                    public void onFileDeleted(File deletedFile) {
                                        if (deletedFile != null && deletedFile.getAbsolutePath().equals(prefs.getReverseSelectionKey())) {
                                            prefs.setReverseSelectionKey(ExteriorAudioPrefs.REV_KEY_VOICE);
                                            engine.syncServiceState(act);
                                        }
                                        refreshAll.run();
                                    }
                                });
                    }
                });

        page.addView(avasCard);
        refreshAll.run();
        return page;
    }

    private static void rebuildScannedMegaphoneFiles(final Activity act, final CubeUiKit.CubeTheme t,
                                                     final ExteriorAudioEngine engine, final LinearLayout host,
                                                     final Runnable onChanged) {
        if (host == null) return;
        host.removeAllViews();
        List<File> files = SoundLibraryManager.scanCategoryFiles(SoundLibraryManager.CAT_MEGAPHONE);
        if (files.isEmpty()) return;
        for (int i = 0; i < files.size(); i++) {
            final File f = files.get(i);
            if (i > 0) host.addView(CubeUiKit.makeInsetDivider(act, t));
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(act, 52));
            row.setPadding(dp(act, 18), dp(act, 8), dp(act, 16), dp(act, 8));

            LinearLayout col = new LinearLayout(act);
            col.setOrientation(LinearLayout.VERTICAL);
            final String title = SoundLibraryManager.stripExtension(f.getName());
            TextView tvTitle = new TextView(act);
            tvTitle.setText(title);
            tvTitle.setTextColor(t.textPrimary);
            CubeUiKit.setSp(tvTitle, 14.5f);
            tvTitle.setTypeface(null, Typeface.BOLD);
            col.addView(tvTitle);

            TextView tvSub = new TextView(act);
            tvSub.setText(SoundLibraryManager.formatFileSize(f.length()) + " · 自动扫描自 /音效/车外喊话");
            tvSub.setTextColor(t.textTertiary);
            CubeUiKit.setSp(tvSub, 12f);
            col.addView(tvSub);
            row.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            Button bPlay = CubeUiKit.makeActionButton(act, t, "车外播报", true);
            bPlay.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { engine.playExteriorFile(act, f, title); }
            });
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(dp(act, 86), dp(act, 36));
            pLp.leftMargin = dp(act, 8);
            row.addView(bPlay, pLp);

            Button bDel = CubeUiKit.makeActionButton(act, t, "删除", false);
            bDel.setTextColor(t.statusRed);
            bDel.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (SoundLibraryManager.deleteUserAudioFile(f)) {
                        Toast.makeText(act, "已删除音效：" + f.getName(), Toast.LENGTH_SHORT).show();
                        rebuildScannedMegaphoneFiles(act, t, engine, host, onChanged);
                        if (onChanged != null) onChanged.run();
                    } else {
                        Toast.makeText(act, "删除失败，请检查存储权限", Toast.LENGTH_SHORT).show();
                    }
                }
            });
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(act, 68), dp(act, 36));
            dLp.leftMargin = dp(act, 8);
            row.addView(bDel, dLp);
            host.addView(row);
        }
        host.addView(CubeUiKit.makeInsetDivider(act, t));
    }

    private static void rebuildCustomPhrases(final Activity act, final CubeUiKit.CubeTheme t,
                                             final ExteriorAudioPrefs prefs, final ExteriorAudioEngine engine,
                                             final LinearLayout host, final Runnable onChanged) {
        if (host == null) return;
        host.removeAllViews();
        List<ExteriorAudioPrefs.CustomPhrase> list = prefs.getCustomPhrases();
        if (list.isEmpty()) return;
        for (int i = 0; i < list.size(); i++) {
            final ExteriorAudioPrefs.CustomPhrase ph = list.get(i);
            if (i > 0) host.addView(CubeUiKit.makeInsetDivider(act, t));
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(act, 52));
            row.setPadding(dp(act, 18), dp(act, 8), dp(act, 16), dp(act, 8));

            LinearLayout col = new LinearLayout(act);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView tvTitle = new TextView(act);
            tvTitle.setText(ph.label);
            tvTitle.setTextColor(t.textPrimary);
            CubeUiKit.setSp(tvTitle, 14.5f);
            tvTitle.setTypeface(null, Typeface.BOLD);
            col.addView(tvTitle);

            TextView tvSub = new TextView(act);
            tvSub.setText(!ph.audioPath.isEmpty()
                    ? ("本地音频：" + new File(ph.audioPath).getName())
                    : ("文本播报：" + ph.text));
            tvSub.setTextColor(t.textTertiary);
            CubeUiKit.setSp(tvSub, 12f);
            col.addView(tvSub);
            row.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            Button bPlay = CubeUiKit.makeActionButton(act, t, "播报", true);
            bPlay.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { engine.playCustomPhrase(act, ph); }
            });
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(dp(act, 72), dp(act, 36));
            pLp.leftMargin = dp(act, 8);
            row.addView(bPlay, pLp);

            Button bDel = CubeUiKit.makeActionButton(act, t, "删除", false);
            bDel.setTextColor(t.statusRed);
            bDel.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    prefs.removeCustomPhrase(ph.id);
                    rebuildCustomPhrases(act, t, prefs, engine, host, onChanged);
                    if (onChanged != null) onChanged.run();
                }
            });
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(act, 68), dp(act, 36));
            dLp.leftMargin = dp(act, 8);
            row.addView(bDel, dLp);

            host.addView(row);
        }
    }

    private static void showAddCustomPhraseModal(final Activity act, final CubeUiKit.CubeTheme t,
                                                 final ExteriorAudioPrefs prefs, final Runnable onAdded) {
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(act, 20), dp(act, 14), dp(act, 20), dp(act, 16));

        final EditText etLabel = CubeModalKit.addStyledInputField(
                act, t, body, "按钮简称", "", "例如：挪车提醒", false);
        final EditText etText = CubeModalKit.addStyledInputField(
                act, t, body, "播报文字内容（自定义音频请直接推送至 /音效/车外喊话）", "", "例如：您好，麻烦挪一下车，谢谢。", false);

        CubeModalKit.showModal(act, t, "新增自定义文字喊话", body,
                "保存", new CubeModalKit.DialogAction() {
                    @Override public void onClick(Dialog dialog) {
                        String lbl = etLabel.getText().toString().trim();
                        String txt = etText.getText().toString().trim();
                        if (lbl.isEmpty() && !txt.isEmpty()) {
                            lbl = txt.length() > 6 ? txt.substring(0, 6) : txt;
                        }
                        if (lbl.isEmpty() || txt.isEmpty()) {
                            Toast.makeText(act, "请填写喊话文字内容", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        prefs.addCustomPhrase(lbl, txt, "");
                        dialog.dismiss();
                        if (onAdded != null) onAdded.run();
                        Toast.makeText(act, "已添加自定义喊话：" + lbl, Toast.LENGTH_SHORT).show();
                    }
                }, null, null, "取消");
    }

    private static boolean hasMicPermission(Activity act) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        try {
            return act.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Button makeBtn(Activity act, CubeUiKit.CubeTheme t, String text,
                                  boolean prominent, View.OnClickListener click) {
        Button b = CubeUiKit.makeActionButton(act, t, text, prominent);
        b.setOnClickListener(click);
        return b;
    }

    private static LinearLayout makeBtnRow(Activity act, int topMarginDp, Button... btns) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rLp.topMargin = dp(act, topMarginDp);
        row.setLayoutParams(rLp);
        for (int i = 0; i < btns.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(act, 44), 1f);
            if (i < btns.length - 1) lp.rightMargin = dp(act, 10);
            row.addView(btns[i], lp);
        }
        return row;
    }

    private static int dp(Activity act, int v) {
        return CubeUiKit.dp(act, v);
    }
}
