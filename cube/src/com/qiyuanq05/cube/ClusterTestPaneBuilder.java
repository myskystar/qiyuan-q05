package com.qiyuanq05.cube;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.qiyuanq05.cube.ai.ClusterLiveProjectionManager;
import com.qiyuanq05.cube.ai.ClusterProjectionTester;
import com.qiyuanq05.cube.ai.UsbClusterServer;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Production Q05 instrument cluster linkage console (v2.0.0).
 * Keeps only verified, zero-clipping 0xD01 visual layouts:
 * - Flicker-free in-place AutoNavi & ICCOA CarLink navigation updates
 * - Multi-source music track + live rolling lyrics with crisp #7 musical note icon
 * - Verified CAN turn/camera chime (0x21400C8B)
 */
final class ClusterTestPaneBuilder {

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static final Handler UI = new Handler(Looper.getMainLooper());

    private static final int[] NAVI_ICON_VALUES = new int[] { 5, 0, 4 };
    private static final String[] NAVI_ICON_LABELS = new String[] {
            "5 · IACC 方向盘（紧凑无遮挡·推荐）", "0 · 无图标（极简纯文字）", "4 · ACC 仪表盘"
    };
    private static final int[] MEDIA_ICON_VALUES = new int[] { 7, 0 };
    private static final String[] MEDIA_ICON_LABELS = new String[] {
            "7 · 纯净双音符（原厂质感·推荐）", "0 · 无图标（极简纯文字）"
    };

    private ClusterTestPaneBuilder() {}

    private interface ProbeTask {
        String run();
    }

    static View build(final Activity act, final CubeUiKit.CubeTheme t) {
        final ToolboxPrefs prefs = new ToolboxPrefs(act);
        final LinearLayout page = new LinearLayout(act);
        page.setOrientation(LinearLayout.VERTICAL);

        final TextView tvLogBox = new TextView(act);
        final CubeUiKit.NavRowHolder[] rowRefs = new CubeUiKit.NavRowHolder[3];

        final Runnable refreshAll = new Runnable() {
            @Override
            public void run() {
                if (rowRefs[0] != null) {
                    rowRefs[0].tvValue.setText(ToolboxPrefs.describeClusterCardStyle(prefs.getClusterCardStyle()));
                }
                if (rowRefs[1] != null) {
                    int ni = prefs.getClusterNaviIconId();
                    rowRefs[1].tvValue.setText(ni + " · " + UsbClusterServer.iconLabel(ni));
                }
                if (rowRefs[2] != null) {
                    int mi = prefs.getClusterMediaIconId();
                    rowRefs[2].tvValue.setText(mi + " · " + UsbClusterServer.iconLabel(mi));
                }
                List<String> logs = ClusterProjectionTester.getRecentProbeLogs();
                if (logs.isEmpty()) {
                    tvLogBox.setText("暂无链路日志。开启上方导航或多媒体联动后，仪表将自动握手并同步显示。");
                } else {
                    StringBuilder sb = new StringBuilder();
                    int n = Math.min(12, logs.size());
                    for (int i = 0; i < n; i++) {
                        if (i > 0) sb.append('\n');
                        sb.append(logs.get(i));
                    }
                    tvLogBox.setText(sb.toString());
                }
            }
        };

        final UsbClusterServer.StatusListener usbListener = new UsbClusterServer.StatusListener() {
            @Override public void onStatusChanged() { UI.post(refreshAll); }
        };
        final ClusterLiveProjectionManager.BridgeStatusListener bridgeListener =
                new ClusterLiveProjectionManager.BridgeStatusListener() {
                    @Override public void onBridgeStatusChanged() { refreshAll.run(); }
                };
        page.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {
                UsbClusterServer.addStatusListener(usbListener);
                ClusterLiveProjectionManager.getInstance().addStatusListener(bridgeListener);
                refreshAll.run();
            }
            @Override public void onViewDetachedFromWindow(View v) {
                UsbClusterServer.removeStatusListener(usbListener);
                ClusterLiveProjectionManager.getInstance().removeStatusListener(bridgeListener);
            }
        });

        final AtomicBoolean busy = new AtomicBoolean(false);
        final class Runner {
            void runSilent(final String label, final ProbeTask task) {
                if (!busy.compareAndSet(false, true)) {
                    Toast.makeText(act, "上一项操作执行中，请稍候", Toast.LENGTH_SHORT).show();
                    return;
                }
                EXEC.execute(new Runnable() {
                    @Override public void run() {
                        String res;
                        try { res = task.run(); }
                        catch (Throwable err) {
                            res = "执行异常：" + err.getMessage();
                            ClusterProjectionTester.recordExternalProbe(act, "ERROR", label + " -> " + err);
                        } finally {
                            busy.set(false);
                        }
                        final String finalRes = res;
                        UI.post(new Runnable() {
                            @Override public void run() {
                                if (!act.isFinishing() && finalRes != null && !finalRes.isEmpty()) {
                                    Toast.makeText(act, finalRes, Toast.LENGTH_SHORT).show();
                                }
                                refreshAll.run();
                            }
                        });
                    }
                });
            }
        }
        final Runner runner = new Runner();

        // ---- Section 1: Perfected Navigation, ICCOA CarLink & Live Rolling Lyrics ----
        page.addView(CubeUiKit.makeSectionHeader(act, t, "导航与多媒体实时歌词联动", 0));
        LinearLayout liveCard = CubeUiKit.makeGroupedCard(act, t);

        CubeUiKit.addSwitchRow(act, t, liveCard, "开机自动启动仪表联动", prefs.isClusterAutoStartEnabled(), false,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                        prefs.setClusterAutoStartEnabled(checked);
                        CarLogForegroundService.ensureStarted(act);
                        refreshAll.run();
                    }
                });
        CubeUiKit.addSwitchRow(act, t, liveCard, "高德导航实时投仪表（原地无闪烁刷新）", prefs.isClusterNaviLiveEnabled(), true,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                        prefs.setClusterNaviLiveEnabled(checked);
                        CarLogForegroundService.ensureStarted(act);
                        refreshAll.run();
                    }
                });
        CubeUiKit.addSwitchRow(act, t, liveCard, "ICCOA 互联导航实时投仪表（CarLink）", prefs.isClusterCarLinkNavEnabled(), true,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                        prefs.setClusterCarLinkNavEnabled(checked);
                        CarLogForegroundService.ensureStarted(act);
                        refreshAll.run();
                    }
                });
        CubeUiKit.addSwitchRow(act, t, liveCard, "多媒体切歌实时投仪表（全音乐源）", prefs.isClusterMediaLiveEnabled(), true,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                        prefs.setClusterMediaLiveEnabled(checked);
                        CarLogForegroundService.ensureStarted(act);
                        refreshAll.run();
                    }
                });
        CubeUiKit.addSwitchRow(act, t, liveCard, "显示实时滚动歌词（状态栏歌词 / 广播）", prefs.isClusterLyricsEnabled(), true,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                        prefs.setClusterLyricsEnabled(checked);
                        refreshAll.run();
                    }
                });
        CubeUiKit.addSwitchRow(act, t, liveCard, "临近路口提示音",
                prefs.getClusterTurnDingChannel() == 2, true,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                        prefs.setClusterTurnDingChannel(checked ? 2 : 0);
                        refreshAll.run();
                    }
                });

        rowRefs[0] = CubeUiKit.addNavRow(act, t, liveCard, "仪表卡片显示样式",
                ToolboxPrefs.describeClusterCardStyle(prefs.getClusterCardStyle()), true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        CubeModalKit.showSingleChoiceModal(act, t, "选择仪表卡片显示样式",
                                new String[] { "白天高对比双胶囊 (Opt=2)", "夜间纯净无灰条 (Opt=0)", "自动随车机昼夜切换" },
                                new String[] {
                                        "底部双胶囊白字高亮，强光白底最清晰",
                                        "去掉底部胶囊条，夜间暗底更简洁清爽",
                                        "白天双胶囊、夜间自动切换纯净无灰条（默认）"
                                },
                                prefs.getClusterCardStyle(),
                                new CubeModalKit.ChoiceCallback() {
                                    @Override public void onSelect(int idx) {
                                        prefs.setClusterCardStyle(idx);
                                        refreshAll.run();
                                    }
                                });
                    }
                });
        rowRefs[1] = CubeUiKit.addNavRow(act, t, liveCard, "导航卡片图标", "", true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        int cur = findIndex(NAVI_ICON_VALUES, prefs.getClusterNaviIconId());
                        CubeModalKit.showSingleChoiceModal(act, t, "选择导航卡片图标（零遮挡精选）",
                                NAVI_ICON_LABELS, null, cur,
                                new CubeModalKit.ChoiceCallback() {
                                    @Override public void onSelect(int idx) {
                                        prefs.setClusterNaviIconId(NAVI_ICON_VALUES[idx]);
                                        refreshAll.run();
                                    }
                                });
                    }
                });
        rowRefs[2] = CubeUiKit.addNavRow(act, t, liveCard, "媒体卡片图标", "", true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        int cur = findIndex(MEDIA_ICON_VALUES, prefs.getClusterMediaIconId());
                        CubeModalKit.showSingleChoiceModal(act, t, "选择媒体卡片图标",
                                MEDIA_ICON_LABELS, null, cur,
                                new CubeModalKit.ChoiceCallback() {
                                    @Override public void onSelect(int idx) {
                                        prefs.setClusterMediaIconId(MEDIA_ICON_VALUES[idx]);
                                        refreshAll.run();
                                    }
                                });
                    }
                });

        liveCard.addView(CubeUiKit.makeInsetDivider(act, t));
        LinearLayout previewBox = new LinearLayout(act);
        previewBox.setOrientation(LinearLayout.VERTICAL);
        previewBox.setPadding(dp(act, 16), dp(act, 12), dp(act, 16), dp(act, 14));
        previewBox.addView(makeBtnRow(act, 0,
                makeBtn(act, t, "模拟导航预览", true, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        runner.runSilent("模拟高德导航推送", new ProbeTask() {
                            @Override public String run() {
                                return ClusterLiveProjectionManager.getInstance().simulateNaviPreview(act);
                            }
                        });
                    }
                }),
                makeBtn(act, t, "模拟歌词切歌预览", false, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        runner.runSilent("模拟音乐与歌词推送", new ProbeTask() {
                            @Override public String run() {
                                return ClusterLiveProjectionManager.getInstance().simulateMediaPreview(act);
                            }
                        });
                    }
                }),
                makeBtn(act, t, "清除当前卡片", false, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        runner.runSilent("清除当前仪表卡片", new ProbeTask() {
                            @Override public String run() {
                                boolean ok = UsbClusterServer.dismissSmartCardOem(act, "USER_CLEAR");
                                return ok ? "已清除当前仪表卡片" : "仪表尚未连接";
                            }
                        });
                    }
                })));
        liveCard.addView(previewBox);
        page.addView(liveCard);

        // ---- Section 2: Live Link Log ----
        page.addView(CubeUiKit.makeSectionHeader(act, t, "实时链路日志", 16));
        LinearLayout logCard = CubeUiKit.makeGroupedCard(act, t);
        logCard.setPadding(dp(act, 14), dp(act, 12), dp(act, 14), dp(act, 12));
        tvLogBox.setTextColor(t.textSecondary);
        CubeUiKit.setSp(tvLogBox, 11.5f);
        tvLogBox.setTypeface(Typeface.MONOSPACE);
        logCard.addView(tvLogBox);
        page.addView(logCard);

        CarLogForegroundService.ensureStarted(act);
        refreshAll.run();
        return page;
    }

    private static int findIndex(int[] arr, int val) {
        for (int i = 0; i < arr.length; i++) {
            if (arr[i] == val) return i;
        }
        return 0;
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

    private static int dp(Activity act, int v) { return CubeUiKit.dp(act, v); }
}
