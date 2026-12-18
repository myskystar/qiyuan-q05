package com.qiyuanq05.cube;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.qiyuanq05.cube.ai.AiAgentController;
import com.qiyuanq05.cube.ai.CarCapabilityLearner;
import com.qiyuanq05.cube.ai.CarSkillRepository;
import com.qiyuanq05.cube.ai.ClusterProjectionTester;
import com.qiyuanq05.cube.ai.PhoneLinkMonitor;
import com.qiyuanq05.cube.ai.Q05VhalBridge;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity implements ToolboxAccessibilityService.StatusListener {

    private static final int REQ_RECORD_AUDIO = 1001;
    private static final int TAB_OVERVIEW = 0;
    private static final int TAB_VOICE = 1;
    private static final int TAB_CLUSTER = 2;
    private static final int TAB_BROADCAST = 3;
    private static final int TAB_EXTERIOR = 4;
    private static final int TAB_APPS = 5;
    private static final int TAB_KEYMAP = 6;
    private static final int TAB_SETTINGS = 7;

    private ToolboxPrefs prefs;
    private CubeUiKit.CubeTheme theme;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService telemetryExec = Executors.newSingleThreadExecutor();
    private volatile boolean telemetryRefreshing = false;
    private volatile Q05VhalBridge.TelemetrySnapshot lastSnapshot;
    private int currentTab = TAB_OVERVIEW;
    private boolean themeObserverRegistered = false;

    private TextView tvPageTitle;
    private TextView tvNetworkPill;
    private CubeUiKit.SidebarItemHolder[] navItems;
    private View[] tabPanes;

    private CubeUiKit.MetricHolder mRpm, mCoolant, mSpeed, mSoc;
    private CubeUiKit.MetricHolder mMode, mCabinTemp, mOdo, mHealth;
    private CubeUiKit.NavRowHolder rowOverviewSys, rowOverviewLastCmd;

    private Switch swAiEnabled, swVoiceKey, swPhoneLinkYield, swOfflineVoice, swWakeWord, swAudioGuard, swFullLog, swFullscreen, swBleClip;
    private CubeUiKit.NavRowHolder rowPhoneLinkState, rowWakeWords, rowWakeSens, rowLearnStatus;

    private CubeUiKit.NavRowHolder rowThemeSettings, rowDsApiKey, rowDsModel, rowVoiceReply, rowAudioGuard, rowSpeedComp, rowLogCenter, rowDeviceInfo;
    private CubeUiKit.NavRowHolder rowPermAcc, rowPermBat, rowPermMic;

    private final BleClipboardReceiver.ClipboardListener bleClipListener = new BleClipboardReceiver.ClipboardListener() {
        @Override
        public void onClipboardSynced(String text, String source) {
            if (isFinishing() || text == null || text.isEmpty()) return;
            Toast.makeText(MainActivity.this,
                    "已同步手机剪贴板（" + text.length() + " 字 · " + source + "）",
                    Toast.LENGTH_SHORT).show();
        }
    };

    private volatile boolean fastUiScheduled = false;

    private final Runnable fastTelemetryRunnable = new Runnable() {
        @Override
        public void run() {
            fastUiScheduled = false;
            Q05VhalBridge.TelemetrySnapshot s = Q05VhalBridge.getInstance(MainActivity.this).buildCachedTelemetrySnapshot();
            if (s != null && s.connected) {
                lastSnapshot = s;
                applyTelemetrySnapshot(s);
            }
        }
    };

    private final Q05VhalBridge.TelemetryUpdateListener vhalPushListener = new Q05VhalBridge.TelemetryUpdateListener() {
        @Override
        public void onTelemetryChanged() {
            if (!fastUiScheduled) {
                fastUiScheduled = true;
                uiHandler.postDelayed(fastTelemetryRunnable, 160L);
            }
        }
    };

    private final Runnable liveRefreshRunnable = new Runnable() {
        @Override
        public void run() {
            checkThemeSyncAndRefresh();
            uiHandler.postDelayed(this, 8000L);
        }
    };

    private final ContentObserver themeObserver = new ContentObserver(uiHandler) {
        @Override
        public void onChange(boolean selfChange) {
            checkThemeSyncAndRefresh();
        }
    };
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureCrispSrgbWindow();
        prefs = new ToolboxPrefs(this);
        SoundLibraryManager.ensureAllDirectoriesAsync();
        CarLogForegroundService.ensureStarted(this);
        com.qiyuanq05.cube.ai.OemVoicePgsGuard.getInstance().startGuard(this, "主界面启动");
        applyThemeAndBuildUi(TAB_OVERVIEW);
        registerThemeObservers();
        applyImmersiveFullscreen();
    }

    private void configureCrispSrgbWindow() {
        try {
            Window w = getWindow();
            if (w == null) return;
            w.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            w.setFormat(PixelFormat.RGBA_8888);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                w.setColorMode(ActivityInfo.COLOR_MODE_DEFAULT); // Strict standard sRGB
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                WindowManager.LayoutParams lp = w.getAttributes();
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                w.setAttributes(lp);
            }
            w.getDecorView().setOnSystemUiVisibilityChangeListener(new View.OnSystemUiVisibilityChangeListener() {
                @Override
                public void onSystemUiVisibilityChange(int visibility) {
                    if (prefs != null && prefs.isFullscreenEnabled()
                            && (visibility & View.SYSTEM_UI_FLAG_FULLSCREEN) == 0) {
                        applyImmersiveFullscreen();
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("deprecation")
    private void applyImmersiveFullscreen() {
        try {
            Window w = getWindow();
            if (w == null) return;
            boolean wantFs = (prefs == null || prefs.isFullscreenEnabled());
            if (wantFs) {
                w.clearFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN);
                w.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
                int flags = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN;
                w.getDecorView().setSystemUiVisibility(flags);
            } else {
                w.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
                w.addFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN);
                int flags = View.SYSTEM_UI_FLAG_VISIBLE;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && theme != null && !theme.dark) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                }
                w.getDecorView().setSystemUiVisibility(flags);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            applyImmersiveFullscreen();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyImmersiveFullscreen();
        ToolboxAccessibilityService.setStatusListener(this);
        CarLogForegroundService.ensureStarted(this);
        AiAgentController.getInstance(this).syncWakeWordListening();
        Q05VhalBridge.addTelemetryUpdateListener(vhalPushListener);
        Q05VhalBridge.TelemetrySnapshot instantSnap = Q05VhalBridge.getInstance(this).buildCachedTelemetrySnapshot();
        if (instantSnap != null && instantSnap.connected) {
            lastSnapshot = instantSnap;
            applyTelemetrySnapshot(instantSnap);
        }
        checkThemeSyncAndRefresh();
        if (prefs.isBleClipboardEnabled()) {
            BleClipboardReceiver.getInstance().addListener(bleClipListener);
            BleClipboardReceiver.getInstance().startScanning(this);
        }
        uiHandler.removeCallbacks(liveRefreshRunnable);
        uiHandler.postDelayed(liveRefreshRunnable, 8000L);
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Immediately stop BLE scanning when leaving foreground (zero background BT occupation)
        BleClipboardReceiver.getInstance().removeListener(bleClipListener);
        BleClipboardReceiver.getInstance().stopScanning();
        Q05VhalBridge.removeTelemetryUpdateListener(vhalPushListener);
        ToolboxAccessibilityService.setStatusListener(null);
        uiHandler.removeCallbacks(fastTelemetryRunnable);
        fastUiScheduled = false;
        uiHandler.removeCallbacks(liveRefreshRunnable);
    }

    @Override
    protected void onStop() {
        super.onStop();
        // Immediately release temporary P2P / Wi-Fi push session if user leaves the app
        AppManagerPaneBuilder.dismissActivePushDialogIfAny();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        BleClipboardReceiver.getInstance().stopScanning();
        AppManagerPaneBuilder.dismissActivePushDialogIfAny();
        ClusterProjectionTester.dismissPresentationInternal();
        if (themeObserverRegistered) {
            try {
                getContentResolver().unregisterContentObserver(themeObserver);
            } catch (Throwable ignored) {
            }
            themeObserverRegistered = false;
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        checkThemeSyncAndRefresh();
    }

    private void registerThemeObservers() {
        if (themeObserverRegistered) return;
        try {
            getContentResolver().registerContentObserver(
                    Settings.System.getUriFor("ui_mode"), false, themeObserver);
            getContentResolver().registerContentObserver(
                    Settings.System.getUriFor("ui_mode_real"), false, themeObserver);
            themeObserverRegistered = true;
        } catch (Throwable ignored) {
        }
    }

    private void checkThemeSyncAndRefresh() {
        CubeUiKit.CubeTheme resolved = CubeUiKit.CubeTheme.resolve(this);
        if (theme == null || resolved.dark != theme.dark) {
            applyThemeAndBuildUi(currentTab);
        } else {
            refreshUi();
        }
    }

    private void applyThemeAndBuildUi(int restoreTab) {
        theme = CubeUiKit.CubeTheme.resolve(this);
        syncSystemBars(theme);
        setContentView(buildRootUi());
        selectTab(restoreTab);
        refreshUi();
        if (lastSnapshot != null) {
            applyTelemetrySnapshot(lastSnapshot);
        }
    }

    @SuppressWarnings("deprecation")
    private void syncSystemBars(CubeUiKit.CubeTheme t) {
        try {
            Window w = getWindow();
            if (w == null) return;
            w.setStatusBarColor(t.canvasTop);
            w.setNavigationBarColor(t.canvasBottom);
            applyImmersiveFullscreen();
        } catch (Throwable ignored) {
        }
    }
    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_RECORD_AUDIO) {
            boolean ok = grantResults != null && grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            Toast.makeText(this, ok ? "已授予麦克风权限" : "未获得麦克风权限", Toast.LENGTH_SHORT).show();
            AiAgentController.getInstance(this).syncWakeWordListening();
            refreshUi();
        }
    }

    @Override
    public void onStatusChanged() {
        uiHandler.post(new Runnable() {
            @Override
            public void run() {
                checkThemeSyncAndRefresh();
            }
        });
    }

    private View buildRootUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackground(CubeUiKit.makeCanvasBackground(theme));
        root.setPadding(dp(16), dp(14), dp(20), dp(14));

        // ---- Left Floating Layered Glass Sidebar ----
        LinearLayout sidebar = CubeUiKit.makeGlassSidebar(this, theme);
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                dp(220), LinearLayout.LayoutParams.MATCH_PARENT);
        sbLp.rightMargin = dp(20);
        root.addView(sidebar, sbLp);

        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.HORIZONTAL);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        brand.setPadding(dp(6), dp(2), dp(6), dp(20));
        sidebar.addView(brand);

        ImageView icon = new ImageView(this);
        Drawable hiResIcon = null;
        try {
            hiResIcon = getResources().getDrawableForDensity(
                    R.mipmap.ic_launcher, DisplayMetrics.DENSITY_XXXHIGH, getTheme());
        } catch (Throwable ignored) {
        }
        if (hiResIcon != null) {
            icon.setImageDrawable(hiResIcon);
        } else {
            icon.setImageResource(R.mipmap.ic_launcher);
        }
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        icLp.rightMargin = dp(11);
        brand.addView(icon, icLp);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView tvApp = new TextView(this);
        tvApp.setText("启源魔方");
        tvApp.setTextColor(theme.textPrimary);
        tvApp.setGravity(Gravity.CENTER_HORIZONTAL);
        CubeUiKit.setSp(tvApp, 18.5f);
        tvApp.setTypeface(null, Typeface.BOLD);
        titleCol.addView(tvApp);
        TextView tvVer = new TextView(this);
        tvVer.setText("v" + AppBuildInfo.APP_VERSION);
        tvVer.setTextColor(theme.textTertiary);
        tvVer.setGravity(Gravity.CENTER_HORIZONTAL);
        CubeUiKit.setSp(tvVer, 11.5f);
        titleCol.addView(tvVer);
        brand.addView(titleCol);

        navItems = new CubeUiKit.SidebarItemHolder[] {
                CubeUiKit.makeSidebarNavItem(this, theme, "首页概览", new View.OnClickListener() {
                    @Override public void onClick(View v) { selectTab(TAB_OVERVIEW); }
                }),
                CubeUiKit.makeSidebarNavItem(this, theme, "智慧启源", new View.OnClickListener() {
                    @Override public void onClick(View v) { selectTab(TAB_VOICE); }
                }),
                CubeUiKit.makeSidebarNavItem(this, theme, "仪表投屏", new View.OnClickListener() {
                    @Override public void onClick(View v) { selectTab(TAB_CLUSTER); }
                }),
                CubeUiKit.makeSidebarNavItem(this, theme, "智联声境", new View.OnClickListener() {
                    @Override public void onClick(View v) { selectTab(TAB_BROADCAST); }
                }),
                CubeUiKit.makeSidebarNavItem(this, theme, "灵犀随行", new View.OnClickListener() {
                    @Override public void onClick(View v) { selectTab(TAB_EXTERIOR); }
                }),
                CubeUiKit.makeSidebarNavItem(this, theme, "软件管理", new View.OnClickListener() {
                    @Override public void onClick(View v) { selectTab(TAB_APPS); }
                }),
                CubeUiKit.makeSidebarNavItem(this, theme, "按键映射", new View.OnClickListener() {
                    @Override public void onClick(View v) { selectTab(TAB_KEYMAP); }
                }),
                CubeUiKit.makeSidebarNavItem(this, theme, "系统设置", new View.OnClickListener() {
                    @Override public void onClick(View v) { selectTab(TAB_SETTINGS); }
                })
        };
        ScrollView navScroll = new ScrollView(this);
        navScroll.setVerticalScrollBarEnabled(false);
        LinearLayout navList = new LinearLayout(this);
        navList.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < navItems.length; i++) {
            // 按键映射板块暂未开发完成，先隐藏侧栏入口与页面（保留索引占位，后续启用时去掉此判断即可）
            if (i == TAB_KEYMAP) continue;
            navList.addView(navItems[i].root);
        }
        navScroll.addView(navList);
        LinearLayout.LayoutParams navLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        sidebar.addView(navScroll, navLp);
        // ---- Right Detail Canvas ----
        LinearLayout contentCol = new LinearLayout(this);
        contentCol.setOrientation(LinearLayout.VERTICAL);
        root.addView(contentCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(4), dp(4), dp(4), dp(14));
        contentCol.addView(topBar);

        tvPageTitle = new TextView(this);
        tvPageTitle.setTextColor(theme.textPrimary);
        CubeUiKit.setSp(tvPageTitle, 26f);
        tvPageTitle.setTypeface(null, Typeface.BOLD);
        topBar.addView(tvPageTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        tvNetworkPill = new TextView(this);
        tvNetworkPill.setTextColor(theme.textSecondary);
        CubeUiKit.setSp(tvNetworkPill, 12.5f);
        tvNetworkPill.setTypeface(Typeface.MONOSPACE);
        tvNetworkPill.setBackground(CubeUiKit.roundedRect(theme.pillBg, theme.pillBorder, CubeUiKit.hairlinePx(this), dp(15)));
        tvNetworkPill.setPadding(dp(14), dp(6), dp(14), dp(6));
        topBar.addView(tvNetworkPill);

        FrameLayout host = new FrameLayout(this);
        contentCol.addView(host, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        tabPanes = new View[] {
                wrapScroll(buildOverviewPane()),
                wrapScroll(buildVoicePane()),
                wrapScroll(ClusterTestPaneBuilder.build(this, theme)),
                wrapScroll(SmartBroadcastPaneBuilder.build(this, theme, prefs)),
                wrapScroll(ExteriorAudioPaneBuilder.build(this, theme)),
                wrapScroll(AppManagerPaneBuilder.build(this, theme)),
                new View(this), // 按键映射：暂时隐藏（未开发完成）
                wrapScroll(buildSettingsPane())
        };
        for (int i = 0; i < tabPanes.length; i++) {
            if (i == TAB_KEYMAP) continue;
            host.addView(tabPanes[i], new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }
        return root;
    }

    private ScrollView wrapScroll(View child) {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.setClipToPadding(false);
        sv.setPadding(0, 0, 0, dp(8));
        sv.addView(child);
        return sv;
    }
    private View buildOverviewPane() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        mRpm = CubeUiKit.makeMetricTile(this, theme, "引擎转速", "rpm", theme.statusAmber);
        mCoolant = CubeUiKit.makeMetricTile(this, theme, "引擎水温", "℃", theme.statusRed);
        mSpeed = CubeUiKit.makeMetricTile(this, theme, "当前车速", "km/h", theme.statusCyan);
        mSpeed.root.setClickable(true);
        mSpeed.root.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                CubeSheets.showSpeedCompSheet(MainActivity.this, theme, prefs, new Runnable() {
                    @Override public void run() {
                        if (lastSnapshot != null) applyTelemetrySnapshot(lastSnapshot);
                        refreshUi();
                    }
                });
            }
        });
        mSoc = CubeUiKit.makeMetricTile(this, theme, "动力电池", "纯电续航 --", theme.statusGreen);

        mMode = CubeUiKit.makeMetricTile(this, theme, "动力模式", "驾驶风格 --", theme.accent);
        mCabinTemp = CubeUiKit.makeMetricTile(this, theme, "座舱温度", "车内 / 车外", theme.statusCyan);
        mOdo = CubeUiKit.makeMetricTile(this, theme, "累计里程", "本次油耗 --", theme.statusIndigo);
        mHealth = CubeUiKit.makeMetricTile(this, theme, "当前电压", "12V 蓄电池", theme.statusGreen);

        page.addView(makeMetricRow(0, mRpm, mCoolant, mSpeed, mSoc));
        page.addView(makeMetricRow(12, mMode, mCabinTemp, mOdo, mHealth));

        page.addView(CubeUiKit.makeSectionHeader(this, theme, "运行状态", 18));
        LinearLayout statusCard = CubeUiKit.makeGroupedCard(this, theme);
        rowOverviewSys = CubeUiKit.addNavRow(this, theme, statusCard, "服务状态", "--", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { selectTab(TAB_SETTINGS); }
                });
        rowOverviewLastCmd = CubeUiKit.addNavRow(this, theme, statusCard, "最近语音", "暂无语音交互记录", true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        CubeSheets.showVoiceHistorySheet(MainActivity.this, theme, prefs);
                    }
                });
        page.addView(statusCard);
        return page;
    }

    private LinearLayout makeMetricRow(int topMarginDp, CubeUiKit.MetricHolder... tiles) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rLp.topMargin = dp(topMarginDp);
        row.setLayoutParams(rLp);
        for (int i = 0; i < tiles.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i < tiles.length - 1) lp.rightMargin = dp(12);
            row.addView(tiles[i].root, lp);
        }
        return row;
    }

    private View buildVoicePane() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        page.addView(CubeUiKit.makeSectionHeader(this, theme, "AI 与语音引擎", 0));
        LinearLayout aiCard = CubeUiKit.makeGroupedCard(this, theme);
        rowDsApiKey = CubeUiKit.addNavRow(this, theme, aiCard, "DeepSeek API 密钥", "--", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        CubeSheets.showDeepSeekApiKeySheet(MainActivity.this, theme, prefs, refreshCallback);
                    }
                });
        rowDsModel = CubeUiKit.addNavRow(this, theme, aiCard, "模型与思考强度", "--", true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        CubeSheets.showDeepSeekModelAndEffortSheet(
                                MainActivity.this, theme, prefs, prefs.getCachedDeepSeekModels(), refreshCallback);
                    }
                });
        rowVoiceReply = CubeUiKit.addNavRow(this, theme, aiCard, "语音播报音色", "--", true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        CubeSheets.showVoiceReplyPicker(MainActivity.this, theme, prefs, refreshCallback);
                    }
                });
        page.addView(aiCard);

        page.addView(CubeUiKit.makeSectionHeader(this, theme, "语音控制", 16));
        LinearLayout ctrlCard = CubeUiKit.makeGroupedCard(this, theme);
        swAiEnabled = CubeUiKit.addSwitchRow(this, theme, ctrlCard, "AI 语音控车", prefs.isAiEnabled(), false,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                        prefs.setAiEnabled(on);
                        AiAgentController.getInstance(MainActivity.this).syncWakeWordListening();
                        refreshUi();
                    }
                });
        swVoiceKey = CubeUiKit.addSwitchRow(this, theme, ctrlCard, "方向盘语音键接管", prefs.isVoiceKeyTakeoverEnabled(), true,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                        prefs.setVoiceKeyTakeoverEnabled(on);
                        refreshUi();
                    }
                });
        swPhoneLinkYield = CubeUiKit.addSwitchRow(this, theme, ctrlCard, "车机互联自动让出语音键", prefs.isPhoneLinkVoiceYieldEnabled(), true,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                        prefs.setPhoneLinkVoiceYieldEnabled(on);
                        refreshUi();
                    }
                });
        rowPhoneLinkState = CubeUiKit.addNavRow(this, theme, ctrlCard, "互联让权状态", "--", true, null);
        swOfflineVoice = CubeUiKit.addSwitchRow(this, theme, ctrlCard, "离线语音控制", prefs.isOfflineFastPathEnabled(), true,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                        prefs.setOfflineFastPathEnabled(on);
                        refreshUi();
                    }
                });
        page.addView(ctrlCard);
        page.addView(CubeUiKit.makeSectionHeader(this, theme, "自定义唤醒词", 16));
        LinearLayout wakeCard = CubeUiKit.makeGroupedCard(this, theme);
        swWakeWord = CubeUiKit.addSwitchRow(this, theme, wakeCard, "语音唤醒监听", prefs.isWakeWordEnabled(), false,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                        if (on && !hasMicPermission()) requestAiPermissions();
                        prefs.setWakeWordEnabled(on);
                        AiAgentController.getInstance(MainActivity.this).syncWakeWordListening();
                        refreshUi();
                    }
                });
        rowWakeWords = CubeUiKit.addNavRow(this, theme, wakeCard, "自定义唤醒词", prefs.getWakeWords(), true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        CubeSheets.showWakeWordsDialog(MainActivity.this, theme, prefs, refreshCallback);
                    }
                });
        rowWakeSens = CubeUiKit.addNavRow(this, theme, wakeCard, "唤醒灵敏度", "中", true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        CubeSheets.showWakeSensitivityPicker(MainActivity.this, theme, prefs, refreshCallback);
                    }
                });
        page.addView(wakeCard);

        page.addView(CubeUiKit.makeSectionHeader(this, theme, "功能学习与技能记忆", 16));
        LinearLayout learnCard = CubeUiKit.makeGroupedCard(this, theme);
        rowLearnStatus = CubeUiKit.addNavRow(this, theme, learnCard, "已掌握能力",
                CarSkillRepository.getInstance(this).getStatsSummary(), false, null);

        learnCard.addView(CubeUiKit.makeInsetDivider(this, theme));
        LinearLayout learnBtns = new LinearLayout(this);
        learnBtns.setOrientation(LinearLayout.HORIZONTAL);
        learnBtns.setPadding(dp(16), dp(12), dp(16), dp(14));

        Button btnFastLearn = CubeUiKit.makeActionButton(this, theme, "一键全车学习", true);
        btnFastLearn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { runFastCarLearn(); }
        });
        LinearLayout.LayoutParams flLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        flLp.rightMargin = dp(10);
        learnBtns.addView(btnFastLearn, flLp);

        Button btnAppLearn = CubeUiKit.makeActionButton(this, theme, "应用识屏学习", false);
        btnAppLearn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openAppScreenLearnPicker(); }
        });
        learnBtns.addView(btnAppLearn, new LinearLayout.LayoutParams(0, dp(44), 1f));
        learnCard.addView(learnBtns);
        page.addView(learnCard);
        return page;
    }

    private void runFastCarLearn() {
        if (CarCapabilityLearner.isLearning()) {
            Toast.makeText(this, "正在执行学习任务，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "开始扫描车机应用与车控能力…", Toast.LENGTH_SHORT).show();
        CarCapabilityLearner.startFastFullLearn(this, new CarCapabilityLearner.LearnCallback() {
            @Override public void onProgress(String message) {
                if (!isFinishing() && rowLearnStatus != null) {
                    rowLearnStatus.tvValue.setText(message);
                }
            }

            @Override public void onFinished(boolean ok, String summary) {
                if (isFinishing()) return;
                Toast.makeText(MainActivity.this, summary, Toast.LENGTH_LONG).show();
                refreshUi();
            }
        });
    }

    private void openAppScreenLearnPicker() {
        final List<CarCapabilityLearner.LearnableApp> apps = CarCapabilityLearner.listLearnableApps(this);
        if (apps.isEmpty()) {
            Toast.makeText(this, "未扫描到可学习的应用", Toast.LENGTH_SHORT).show();
            return;
        }
        int limit = Math.min(apps.size(), 24);
        String[] labels = new String[limit];
        String[] subs = new String[limit];
        for (int i = 0; i < limit; i++) {
            CarCapabilityLearner.LearnableApp a = apps.get(i);
            labels[i] = a.label;
            subs[i] = (a.thirdParty ? "第三方应用 · " : "系统应用 · ") + a.pkg;
        }
        CubeModalKit.showSingleChoiceModal(this, theme, "选择要识屏学习的应用", labels, subs, -1,
                new CubeModalKit.ChoiceCallback() {
                    @Override
                    public void onSelect(int index) {
                        if (index < 0 || index >= apps.size()) return;
                        CarCapabilityLearner.LearnableApp chosen = apps.get(index);
                        Toast.makeText(MainActivity.this, "开始识屏学习「" + chosen.label + "」，完成后自动返回",
                                Toast.LENGTH_LONG).show();
                        CarCapabilityLearner.startAppScreenLearn(MainActivity.this, chosen.pkg, chosen.label,
                                new CarCapabilityLearner.LearnCallback() {
                                    @Override public void onProgress(String message) {
                                        if (!isFinishing() && rowLearnStatus != null) {
                                            rowLearnStatus.tvValue.setText(message);
                                        }
                                    }

                                    @Override public void onFinished(boolean ok, String summary) {
                                        if (isFinishing()) return;
                                        Toast.makeText(MainActivity.this, summary, Toast.LENGTH_LONG).show();
                                        refreshUi();
                                    }
                                });
                    }
                });
    }

    private View buildPlaceholderPane(String badgeText, String titleText, String descText) {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setGravity(Gravity.CENTER);

        LinearLayout card = CubeUiKit.makeGroupedCard(this, theme);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(48), dp(42), dp(48), dp(42));

        TextView badge = CubeUiKit.makeStatusBadge(this, badgeText, theme.accent, theme.accentSoftTop);
        CubeUiKit.setSp(badge, 13f);
        badge.setPadding(dp(14), dp(6), dp(14), dp(6));
        card.addView(badge);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(titleText);
        tvTitle.setTextColor(theme.textPrimary);
        CubeUiKit.setSp(tvTitle, 20f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setPadding(0, dp(20), 0, dp(8));
        card.addView(tvTitle);

        TextView tvDesc = new TextView(this);
        tvDesc.setText(descText);
        tvDesc.setTextColor(theme.textSecondary);
        CubeUiKit.setSp(tvDesc, 13.5f);
        tvDesc.setGravity(Gravity.CENTER);
        card.addView(tvDesc);

        outer.addView(card, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return outer;
    }

    private View buildSettingsPane() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        page.addView(CubeUiKit.makeSectionHeader(this, theme, "主题设置", 0));
        LinearLayout themeCard = CubeUiKit.makeGroupedCard(this, theme);
        rowThemeSettings = CubeUiKit.addNavRow(this, theme, themeCard, "主题与界面缩放",
                ToolboxPrefs.describeThemeMode(prefs.getThemeMode()) + " · " + prefs.getUiScalePercent() + "%",
                false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        CubeSheets.showThemeModePicker(MainActivity.this, theme, prefs, new Runnable() {
                            @Override public void run() {
                                applyThemeAndBuildUi(currentTab);
                            }
                        });
                    }
                });
        page.addView(themeCard);

        page.addView(CubeUiKit.makeSectionHeader(this, theme, "系统服务与维护", 14));
        LinearLayout svcCard = CubeUiKit.makeGroupedCard(this, theme);
        swBleClip = CubeUiKit.addSwitchRow(this, theme, svcCard, "手机剪贴板蓝牙无感同步",
                prefs.isBleClipboardEnabled(), false,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                        if (prefs.isBleClipboardEnabled() == on) return;
                        prefs.setBleClipboardEnabled(on);
                        if (on) {
                            BleClipboardReceiver.getInstance().addListener(bleClipListener);
                            BleClipboardReceiver.getInstance().startScanning(MainActivity.this);
                        } else {
                            BleClipboardReceiver.getInstance().removeListener(bleClipListener);
                            BleClipboardReceiver.getInstance().stopScanning();
                        }
                    }
                });
        swAudioGuard = CubeUiKit.addSwitchRow(this, theme, svcCard, "音效守护", prefs.isRenacoEnabled(), true,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                        if (prefs.isRenacoEnabled() == on) return;
                        prefs.setRenacoEnabled(on);
                        prefs.addLog("音效守护状态变更：" + (on ? "已开启" : "已关闭"));
                        refreshUi();
                    }
                });
        rowAudioGuard = CubeUiKit.addNavRow(this, theme, svcCard, "音效守护设置", "--", true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        CubeSheets.showAudioGuardSheet(MainActivity.this, theme, prefs, refreshCallback);
                    }
                });
        swFullLog = CubeUiKit.addSwitchRow(this, theme, svcCard, "全车日志采集（仅本地存储）", prefs.isFullLogEnabled(), true,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                        if (prefs.isFullLogEnabled() == on) return;
                        prefs.setFullLogEnabled(on);
                        CarLogForegroundService.ensureStarted(MainActivity.this);
                        refreshUi();
                    }
                });
        rowLogCenter = CubeUiKit.addNavRow(this, theme, svcCard, "运行日志管理", "--", true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        CubeSheets.showLoggingSheet(MainActivity.this, theme, prefs, refreshCallback);
                    }
                });
        rowSpeedComp = CubeUiKit.addNavRow(this, theme, svcCard, "车速补偿",
                ToolboxPrefs.describeSpeedComp(prefs.getSpeedScalePct(), prefs.getSpeedOffsetKmh()), true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        CubeSheets.showSpeedCompSheet(MainActivity.this, theme, prefs, new Runnable() {
                            @Override public void run() {
                                if (lastSnapshot != null) applyTelemetrySnapshot(lastSnapshot);
                                refreshUi();
                            }
                        });
                    }
                });
        swFullscreen = CubeUiKit.addSwitchRow(this, theme, svcCard, "沉浸式全屏显示（隐藏顶栏与底栏）", prefs.isFullscreenEnabled(), true,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                        if (prefs.isFullscreenEnabled() == on) return;
                        prefs.setFullscreenEnabled(on);
                        prefs.addLog("全屏显示状态变更：" + (on ? "已开启" : "已关闭"));
                        applyImmersiveFullscreen();
                    }
                });
        rowDeviceInfo = CubeUiKit.addNavRow(this, theme, svcCard, "本机信息", Build.MODEL, true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        CubeSheets.showDeviceInfoSheet(MainActivity.this, theme);
                    }
                });
        page.addView(svcCard);
        page.addView(CubeUiKit.makeSectionHeader(this, theme, "系统权限", 14));
        LinearLayout permCard = CubeUiKit.makeGroupedCard(this, theme);
        rowPermAcc = CubeUiKit.addNavRow(this, theme, permCard, "无障碍服务", "--", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { CubeSheets.openAccessibilitySettings(MainActivity.this); }
                });
        rowPermBat = CubeUiKit.addNavRow(this, theme, permCard, "后台运行白名单", "--", true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { CubeSheets.requestIgnoreBatteryOptimizations(MainActivity.this); }
                });
        rowPermMic = CubeUiKit.addNavRow(this, theme, permCard, "麦克风与悬浮窗权限", "--", true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { requestAiPermissions(); }
                });
        page.addView(permCard);

        page.addView(CubeUiKit.makeSectionHeader(this, theme, "车机系统入口", 14));
        page.addView(buildSystemShortcutsGrid());
        return page;
    }

    private LinearLayout buildSystemShortcutsGrid() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);

        LinearLayout r1 = makeShortcutRow(0,
                makeShortcutBtn("工程模式", new View.OnClickListener() {
                    @Override public void onClick(View v) { CubeSheets.openFactoryMode(MainActivity.this); }
                }),
                makeShortcutBtn("EVS 360 调试", new View.OnClickListener() {
                    @Override public void onClick(View v) { CubeSheets.openEvsDebugTool(MainActivity.this); }
                }),
                makeShortcutBtn("Android 系统设置", new View.OnClickListener() {
                    @Override public void onClick(View v) { CubeSheets.openNativeAndroidSettings(MainActivity.this); }
                }));
        LinearLayout r2 = makeShortcutRow(10,
                makeShortcutBtn("车机音效设置", new View.OnClickListener() {
                    @Override public void onClick(View v) { CubeSheets.openSoundEffectPage(MainActivity.this); }
                }),
                makeShortcutBtn("车机空调界面", new View.OnClickListener() {
                    @Override public void onClick(View v) { CubeSheets.openAirConditionerPage(MainActivity.this); }
                }),
                makeShortcutBtn("应用信息", new View.OnClickListener() {
                    @Override public void onClick(View v) { CubeSheets.openOwnAppDetails(MainActivity.this); }
                }));
        wrap.addView(r1);
        wrap.addView(r2);
        return wrap;
    }

    private Button makeShortcutBtn(String text, View.OnClickListener l) {
        Button b = CubeUiKit.makeActionButton(this, theme, text, false);
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout makeShortcutRow(int topDp, Button... btns) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rLp.topMargin = dp(topDp);
        row.setLayoutParams(rLp);
        for (int i = 0; i < btns.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(50), 1f);
            if (i < btns.length - 1) lp.rightMargin = dp(10);
            row.addView(btns[i], lp);
        }
        return row;
    }

    private void selectTab(int idx) {
        currentTab = idx;
        String[] titles = new String[] { "首页概览", "智慧启源", "仪表投屏", "智联声境", "灵犀随行", "软件管理", "按键映射", "系统设置" };
        tvPageTitle.setText(titles[idx]);
        for (int i = 0; i < navItems.length; i++) {
            if (i == TAB_KEYMAP) continue;
            CubeUiKit.styleSidebarItem(this, theme, navItems[i], i == idx);
            tabPanes[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
        }
    }

    private final Runnable refreshCallback = new Runnable() {
        @Override public void run() { refreshUi(); }
    };
    private void refreshUi() {
        boolean accRunning = ToolboxAccessibilityService.isRunning();
        boolean accEnabled = ToolboxPrefs.isAccessibilityEnabledInSettings(this);
        boolean batOk = ToolboxPrefs.isIgnoringBatteryOptimizations(this);
        boolean micOk = hasMicPermission();
        boolean ovlOk = hasOverlayPermission();
        boolean dsOk = !prefs.getDeepSeekApiKey().isEmpty();
        boolean vhalOk = Q05VhalBridge.getInstance(this).isConnected();

        String ip = CubeLanServer.getBestLocalIpv4();
        tvNetworkPill.setText(ip.isEmpty() ? "网络未连接" : ("局域网 · " + ip));
        tvNetworkPill.setTextColor(ip.isEmpty() ? theme.textTertiary : theme.statusGreen);

        String sysLine = (vhalOk ? "VHAL 正常" : "VHAL 未连接")
                + " · " + (accRunning ? "守护运行中" : "无障碍未启用");
        rowOverviewSys.tvValue.setText(sysLine);
        rowOverviewSys.tvValue.setTextColor(accRunning && vhalOk ? theme.statusGreen : theme.statusAmber);

        List<ToolboxPrefs.AiHistoryItem> hist = prefs.getAiHistory();
        if (!hist.isEmpty()) {
            ToolboxPrefs.AiHistoryItem latest = hist.get(0);
            String stTag = latest.success ? "成功" : "失败";
            rowOverviewLastCmd.tvValue.setText("[" + stTag + "] " + latest.command + "（近 " + hist.size() + " 条）");
            rowOverviewLastCmd.tvValue.setTextColor(latest.success ? theme.textPrimary : theme.statusRed);
        } else if (prefs.getAiCommandCount() > 0) {
            rowOverviewLastCmd.tvValue.setText(prefs.getLastAiCommand());
            rowOverviewLastCmd.tvValue.setTextColor(theme.textPrimary);
        } else {
            rowOverviewLastCmd.tvValue.setText("暂无语音交互记录");
            rowOverviewLastCmd.tvValue.setTextColor(theme.textSecondary);
        }

        if (rowPhoneLinkState != null) {
            boolean linkOn = PhoneLinkMonitor.isPhoneLinkConnected(
                    ToolboxAccessibilityService.getInstance(), false);
            if (!prefs.isPhoneLinkVoiceYieldEnabled()) {
                rowPhoneLinkState.tvValue.setText("未启用（始终由魔方接管）");
                rowPhoneLinkState.tvValue.setTextColor(theme.textSecondary);
            } else if (linkOn) {
                String why = PhoneLinkMonitor.getActiveReason();
                rowPhoneLinkState.tvValue.setText((why.isEmpty() ? "车机互联已连接" : why) + " · 已交由互联");
                rowPhoneLinkState.tvValue.setTextColor(theme.statusAmber);
            } else {
                rowPhoneLinkState.tvValue.setText("未连接 · 语音键由魔方接管");
                rowPhoneLinkState.tvValue.setTextColor(theme.statusGreen);
            }
        }
        rowWakeWords.tvValue.setText(prefs.getWakeWords());
        int sens = prefs.getWakeSensitivity();
        rowWakeSens.tvValue.setText(sens == 1 ? "低" : (sens == 3 ? "高" : "中"));
        if (rowLearnStatus != null && !CarCapabilityLearner.isLearning()) {
            rowLearnStatus.tvValue.setText(CarSkillRepository.getInstance(this).getStatsSummary());
            rowLearnStatus.tvValue.setTextColor(theme.textSecondary);
        }

        if (rowThemeSettings != null) {
            rowThemeSettings.tvValue.setText(ToolboxPrefs.describeThemeMode(prefs.getThemeMode())
                    + " · " + prefs.getUiScalePercent() + "%");
            rowThemeSettings.tvValue.setTextColor(theme.accent);
        }
        if (rowDsApiKey != null) {
            rowDsApiKey.tvValue.setText(dsOk ? "已配置（一钥通全链路）" : "未配置");
            rowDsApiKey.tvValue.setTextColor(dsOk ? theme.statusGreen : theme.statusAmber);
        }
        if (rowDsModel != null) {
            rowDsModel.tvValue.setText(prefs.getDeepSeekModel() + " · "
                    + ToolboxPrefs.describeReasoningEffort(prefs.getDeepSeekReasoningEffort()));
            rowDsModel.tvValue.setTextColor(theme.accent);
        }
        if (rowVoiceReply != null) {
            rowVoiceReply.tvValue.setText(prefs.describeVoiceReplyOption());
            rowVoiceReply.tvValue.setTextColor(theme.textSecondary);
        }
        if (swBleClip != null && swBleClip.isChecked() != prefs.isBleClipboardEnabled()) {
            swBleClip.setChecked(prefs.isBleClipboardEnabled());
        }

        if (swAudioGuard != null && swAudioGuard.isChecked() != prefs.isRenacoEnabled()) {
            swAudioGuard.setChecked(prefs.isRenacoEnabled());
        }
        String audioText = (prefs.isRenacoEnabled() ? "自动恢复已启用" : "已关闭")
                + " · 累计 " + prefs.getRepairCount() + " 次";
        rowAudioGuard.tvValue.setText(audioText);
        rowAudioGuard.tvValue.setTextColor(prefs.isRenacoEnabled() ? theme.statusGreen : theme.textSecondary);

        CarFullLogCollector.LocalLogStats ls = CarFullLogCollector.getInstance().getStats(this);
        if (swFullLog != null && swFullLog.isChecked() != prefs.isFullLogEnabled()) {
            swFullLog.setChecked(prefs.isFullLogEnabled());
        }
        String logState = !ls.capturing ? "已暂停"
                : (!ls.hasReadLogs ? "待授 READ_LOGS"
                : (ls.hasCrossProcessLogs ? "全车跨进程采集中" : "已授权（重启生效）"));
        rowLogCenter.tvValue.setText(logState + " · 本地 " + CarFullLogCollector.formatBytes(ls.totalBytes));
        rowLogCenter.tvValue.setTextColor(ls.capturing && ls.hasReadLogs && ls.hasCrossProcessLogs
                ? theme.statusGreen : (ls.capturing ? theme.statusAmber : theme.textSecondary));

        if (swFullscreen != null && swFullscreen.isChecked() != prefs.isFullscreenEnabled()) {
            swFullscreen.setChecked(prefs.isFullscreenEnabled());
        }
        if (rowSpeedComp != null) {
            rowSpeedComp.tvValue.setText(ToolboxPrefs.describeSpeedComp(
                    prefs.getSpeedScalePct(), prefs.getSpeedOffsetKmh()));
            rowSpeedComp.tvValue.setTextColor(prefs.isSpeedCompActive() ? theme.accent : theme.textSecondary);
        }
        rowPermAcc.tvValue.setText(accRunning ? "运行中" : (accEnabled ? "连接中" : "未启用"));
        rowPermAcc.tvValue.setTextColor(accRunning ? theme.statusGreen : theme.statusRed);

        rowPermBat.tvValue.setText(batOk ? "已允许" : "未配置");
        rowPermBat.tvValue.setTextColor(batOk ? theme.statusGreen : theme.statusAmber);

        rowPermMic.tvValue.setText(micOk && ovlOk ? "已授权" : "待授权");
        rowPermMic.tvValue.setTextColor(micOk && ovlOk ? theme.statusGreen : theme.statusAmber);

        refreshTelemetryAsync();
    }
    private void refreshTelemetryAsync() {
        if (telemetryRefreshing) return;
        telemetryRefreshing = true;
        telemetryExec.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final Q05VhalBridge.TelemetrySnapshot s =
                            Q05VhalBridge.getInstance(MainActivity.this).readTelemetrySnapshot();
                    lastSnapshot = s;
                    uiHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            applyTelemetrySnapshot(s);
                        }
                    });
                } catch (Throwable ignored) {
                } finally {
                    telemetryRefreshing = false;
                }
            }
        });
    }

    private void applyTelemetrySnapshot(Q05VhalBridge.TelemetrySnapshot s) {
        if (s == null || !s.connected) {
            mRpm.tvValue.setText("--");
            mRpm.tvSub.setText("VHAL 未连接");
            return;
        }
        mRpm.tvValue.setText(s.engineRpm != null ? String.format(Locale.CHINA, "%.0f", s.engineRpm) : "--");
        mRpm.tvSub.setText(s.engineStatus != null ? Q05VhalBridge.describeEngineStatus(s.engineStatus) : "rpm");

        mCoolant.tvValue.setText(s.coolantTempC != null ? String.format(Locale.CHINA, "%.1f°", s.coolantTempC) : "--");
        mCoolant.tvSub.setText("冷却液温度");

        if (s.speedKmh != null) {
            float dispSpeed = ToolboxPrefs.applySpeedCompensation(
                    s.speedKmh, prefs.getSpeedScalePct(), prefs.getSpeedOffsetKmh());
            mSpeed.tvValue.setText(String.format(Locale.CHINA, "%.0f", dispSpeed));
        } else {
            mSpeed.tvValue.setText("--");
        }
        String spdUnit = prefs.isSpeedCompActive() ? "km/h (已补偿)" : "km/h";
        mSpeed.tvSub.setText(s.gear != null ? (spdUnit + " · " + Q05VhalBridge.describeGearPublic(s.gear) + " 档") : spdUnit);

        mSoc.tvValue.setText(s.socPercent != null ? (s.socPercent + "%") : "--");
        mSoc.tvSub.setText(s.evRangeKm != null ? ("纯电续航 " + s.evRangeKm + " km") : "纯电续航 --");

        mMode.tvValue.setText(s.energyMode != null ? Q05VhalBridge.describeEnergyMode(s.energyMode) : "--");
        mMode.tvSub.setText(s.driveStyle != null ? ("驾驶风格 · " + Q05VhalBridge.describeDriveStyle(s.driveStyle)) : "驾驶风格 --");

        String inS = s.inTempC != null ? String.format(Locale.CHINA, "%.0f°", s.inTempC) : "--";
        String outS = s.outTempC != null ? String.format(Locale.CHINA, "%.0f°", s.outTempC) : "--";
        mCabinTemp.tvValue.setText(inS + " / " + outS);
        mCabinTemp.tvSub.setText("车内 / 车外温度");

        mOdo.tvValue.setText(s.odometerKm != null ? String.format(Locale.CHINA, "%.0f", s.odometerKm) : "--");
        mOdo.tvSub.setText(s.tripFuelL100 != null ? String.format(Locale.CHINA, "km · %.1f L", s.tripFuelL100) : "km");

        if (s.battery12v != null) {
            mHealth.tvValue.setText(String.format(Locale.CHINA, "%.1f V", s.battery12v));
            mHealth.tvSub.setText(s.bcm12vSocPercent != null
                    ? ("12V 蓄电池 · 电量 " + s.bcm12vSocPercent + "%") : "12V 蓄电池");
        } else if (s.bcm12vSocPercent != null) {
            mHealth.tvValue.setText(s.bcm12vSocPercent + "%");
            mHealth.tvSub.setText("12V 蓄电池电量（未上报电压值）");
        } else if (s.voltageStatus != null) {
            mHealth.tvValue.setText(s.voltageStatus == 0 ? "正常" : ("状态 " + s.voltageStatus));
            mHealth.tvSub.setText("12V 整车电压状态");
        } else {
            mHealth.tvValue.setText("--");
            mHealth.tvSub.setText("12V 蓄电池（待上报）");
        }
    }

    private boolean hasMicPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        try {
            return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean hasOverlayPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        try {
            return Settings.canDrawOverlays(this);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void requestAiPermissions() {
        if (!hasMicPermission() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                requestPermissions(new String[] { Manifest.permission.RECORD_AUDIO }, REQ_RECORD_AUDIO);
                return;
            } catch (Throwable ignored) {
            }
        }
        if (!hasOverlayPermission() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
                return;
            } catch (Throwable ignored) {
            }
        }
        Toast.makeText(this, hasMicPermission() && hasOverlayPermission()
                ? "麦克风与悬浮窗权限已授予" : "可通过启源助手执行一键授权", Toast.LENGTH_SHORT).show();
    }

    private int dp(int v) {
        return CubeUiKit.dp(this, v);
    }
}
