package com.qiyuanq05.helper.ui

import android.hardware.usb.UsbDevice
import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qiyuanq05.helper.R
import com.qiyuanq05.helper.adb.CarAppItem
import com.qiyuanq05.helper.model.AppFilter
import com.qiyuanq05.helper.model.AppTab
import com.qiyuanq05.helper.model.ConnectionMode
import com.qiyuanq05.helper.model.CubeConfirmAction
import com.qiyuanq05.helper.model.InstallerUiState
import com.qiyuanq05.helper.model.PushContentMode
import com.qiyuanq05.helper.model.StepStatus
import com.qiyuanq05.helper.ui.components.AdbCommandTab
import com.qiyuanq05.helper.ui.components.ApkInspectionStatusCard
import com.qiyuanq05.helper.ui.components.ApkPickerCard
import com.qiyuanq05.helper.ui.components.AudioCategoryPickerDialog
import com.qiyuanq05.helper.ui.components.CarAppsTab
import com.qiyuanq05.helper.ui.components.CubeActionConfirmDialog
import com.qiyuanq05.helper.ui.components.ConnectionCard
import com.qiyuanq05.helper.ui.components.DiagnosticLogSheet
import com.qiyuanq05.helper.ui.components.EnableWirelessAdbDialog
import com.qiyuanq05.helper.ui.components.HeaderPillAction
import com.qiyuanq05.helper.ui.components.PipelineCard
import com.qiyuanq05.helper.ui.components.QiyuanCubeTab
import com.qiyuanq05.helper.ui.components.QrScannerDialog
import com.qiyuanq05.helper.ui.components.SectionHeader
import com.qiyuanq05.helper.ui.components.WelcomeUsageNoticeDialog
import com.qiyuanq05.helper.ui.components.WirelessPushAndClipboardCard
import com.qiyuanq05.helper.ui.theme.LocalAppleColors

@Composable
fun InstallerScreen(
    state: InstallerUiState,
    onSelectTab: (AppTab) -> Unit,
    onModeChange: (ConnectionMode) -> Unit,
    onHostChange: (String) -> Unit,
    onShellPasswordChange: (String) -> Unit,
    onConnectWifi: (String?) -> Unit,
    onScanLan: () -> Unit,
    onRefreshUsb: () -> Unit,
    onRequestUsbConnect: (UsbDevice) -> Unit,
    onRequestEnableWirelessAdb: () -> Unit,
    onConfirmEnableWirelessAdb: () -> Unit,
    onDismissEnableWirelessAdb: () -> Unit,
    onOpenWelcomeNotice: () -> Unit,
    onDismissWelcomeNotice: (Boolean) -> Unit,
    onDisconnect: () -> Unit,
    onPickApk: () -> Unit,
    onRequestCubeAction: (CubeConfirmAction) -> Unit,
    onConfirmCubeAction: () -> Unit,
    onDismissCubeActionConfirm: () -> Unit,
    onClearCubeResults: () -> Unit,
    onOpenLogSheet: () -> Unit,
    onCloseLogSheet: () -> Unit,
    onClearLogs: () -> Unit,
    onPrimaryInstallClick: () -> Unit,
    onCancelInstall: () -> Unit,
    // Car Apps & Integrated Permissions Tab (Tab 3: 应用权限)
    onRefreshApps: () -> Unit,
    onAppSearchChange: (String) -> Unit,
    onAppFilterChange: (AppFilter) -> Unit,
    onToggleAppDisable: (CarAppItem) -> Unit,
    onToggleAppFullscreen: (CarAppItem) -> Unit,
    onToggleGlobalFullscreen: (Boolean) -> Unit,
    onResetFullscreen: () -> Unit,
    onConfirmDisableSystemApp: () -> Unit,
    onDismissDisableDialog: () -> Unit,
    onOpenAppPermissions: (CarAppItem) -> Unit,
    onDismissOtherPermissionDialog: () -> Unit,
    onToggleOtherPermission: (String) -> Unit,
    onApplyOtherPermissionBundle: (Set<String>) -> Unit,
    onConfirmGrantOtherApp: () -> Unit,
    // Auxiliary Utilities Tab (Tab 4: 辅助功能)
    onInspectCubePermissions: () -> Unit,
    onDisableFactoryVoice: () -> Unit,
    onRestoreFactoryVoice: () -> Unit,
    onInspectFactoryVoice: () -> Unit,
    onDisableSystemUpdate: () -> Unit,
    onRestoreSystemUpdate: () -> Unit,
    onInspectSystemUpdate: () -> Unit,
    onDismissStatusCheckDialog: () -> Unit,
    onToggleBleClipboard: (Boolean) -> Unit,
    onInspectCarStorage: () -> Unit,
    onCleanCarStorage: () -> Unit,
    onCommandInputChange: (String) -> Unit,
    onRunAdbCommand: () -> Unit,
    onClearCommandResults: () -> Unit,
    // Unified Smart Wireless Push (APK + Audio, auto LAN/QR routing)
    onSelectPushMode: (PushContentMode) -> Unit,
    onOpenAudioCategoryPicker: () -> Unit,
    onDismissAudioCategoryPicker: () -> Unit,
    onSelectAudioCategory: (String) -> Unit,
    onPickAudio: () -> Unit,
    onSmartWirelessPush: () -> Unit,
    onDismissQrScanner: () -> Unit,
    onQrCodeScanned: (String) -> Unit,
    onCancelWirelessPush: () -> Unit
) {
    val colors = LocalAppleColors.current

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colors.groupedBackground,
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = colors.bottomBarSurface,
                tonalElevation = 0.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.navigationBars)
                ) {
                    if (state.activeTab == AppTab.INSTALL) {
                        InstallActionBar(
                            state = state,
                            onPrimaryClick = onPrimaryInstallClick,
                            onCancelClick = onCancelInstall
                        )
                    }
                    AppleBottomTabBar(
                        activeTab = state.activeTab,
                        onSelectTab = onSelectTab
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (state.activeTab) {
                AppTab.INSTALL -> InstallTabContent(
                    state = state,
                    onModeChange = onModeChange,
                    onHostChange = onHostChange,
                    onShellPasswordChange = onShellPasswordChange,
                    onConnectWifi = onConnectWifi,
                    onScanLan = onScanLan,
                    onRefreshUsb = onRefreshUsb,
                    onRequestUsbConnect = onRequestUsbConnect,
                    onRequestEnableWirelessAdb = onRequestEnableWirelessAdb,
                    onDisconnect = onDisconnect,
                    onPickApk = onPickApk,
                    onOpenWelcomeNotice = onOpenWelcomeNotice,
                    onOpenLogSheet = onOpenLogSheet,
                    onSelectPushMode = onSelectPushMode,
                    onOpenAudioCategoryPicker = onOpenAudioCategoryPicker,
                    onPickAudio = onPickAudio,
                    onSmartWirelessPush = onSmartWirelessPush,
                    onCancelWirelessPush = onCancelWirelessPush
                )

                AppTab.CUBE -> QiyuanCubeTab(
                    state = state,
                    onRequestCubeAction = onRequestCubeAction,
                    onCancelInstall = onCancelInstall,
                    onInspectCubePermissions = onInspectCubePermissions,
                    onClearCubeResults = onClearCubeResults,
                    onGoToConnect = { onSelectTab(AppTab.INSTALL) }
                )

                AppTab.APPS -> CarAppsTab(
                    state = state,
                    onGoToConnect = { onSelectTab(AppTab.INSTALL) },
                    onRefresh = onRefreshApps,
                    onSearchChange = onAppSearchChange,
                    onFilterChange = onAppFilterChange,
                    onToggleDisable = onToggleAppDisable,
                    onToggleFullscreen = onToggleAppFullscreen,
                    onToggleGlobalFullscreen = onToggleGlobalFullscreen,
                    onResetFullscreen = onResetFullscreen,
                    onOpenAppPermissions = onOpenAppPermissions,
                    onDismissOtherPermissionDialog = onDismissOtherPermissionDialog,
                    onToggleOtherPermission = onToggleOtherPermission,
                    onApplyOtherPermissionBundle = onApplyOtherPermissionBundle,
                    onConfirmGrantOtherApp = onConfirmGrantOtherApp,
                    onConfirmDisableSystemApp = onConfirmDisableSystemApp,
                    onDismissDisableDialog = onDismissDisableDialog
                )

                AppTab.COMMAND -> AdbCommandTab(
                    state = state,
                    onDisableFactoryVoice = onDisableFactoryVoice,
                    onRestoreFactoryVoice = onRestoreFactoryVoice,
                    onInspectFactoryVoice = onInspectFactoryVoice,
                    onDisableSystemUpdate = onDisableSystemUpdate,
                    onRestoreSystemUpdate = onRestoreSystemUpdate,
                    onInspectSystemUpdate = onInspectSystemUpdate,
                    onDismissStatusCheckDialog = onDismissStatusCheckDialog,
                    onToggleBleClipboard = onToggleBleClipboard,
                    onInspectCarStorage = onInspectCarStorage,
                    onCleanCarStorage = onCleanCarStorage,
                    onCommandChange = onCommandInputChange,
                    onRunCommand = onRunAdbCommand,
                    onClearResults = onClearCommandResults,
                    onGoToConnect = { onSelectTab(AppTab.INSTALL) }
                )
            }
        }
    }

    // First-launch mandatory anti-scam & connection guide (or manual re-open without countdown)
    if (state.showWelcomeNoticeDialog) {
        WelcomeUsageNoticeDialog(
            mandatoryCountdownSeconds = if (state.welcomeNoticeMandatory) 10 else 0,
            onDismiss = onDismissWelcomeNotice
        )
    }

    // Confirmation dialog for Qiyuan Cube (安装 / 授权 / 导出)
    val pendingAction = state.pendingCubeConfirmAction
    if (pendingAction != null) {
        CubeActionConfirmDialog(
            action = pendingAction,
            isConnected = state.isConnected,
            onConfirm = onConfirmCubeAction,
            onDismiss = onDismissCubeActionConfirm
        )
    }

    // Enable Wireless ADB Confirmation Dialog
    if (state.showEnableWirelessAdbDialog) {
        EnableWirelessAdbDialog(
            onConfirm = onConfirmEnableWirelessAdb,
            onDismiss = onDismissEnableWirelessAdb
        )
    }

    if (state.showAudioCategoryPicker) {
        AudioCategoryPickerDialog(
            selectedCategoryId = state.selectedAudioCategoryId,
            onSelect = onSelectAudioCategory,
            onDismiss = onDismissAudioCategoryPicker
        )
    }

    if (state.showQrScanner) {
        QrScannerDialog(
            onQrScanned = onQrCodeScanned,
            onDismiss = onDismissQrScanner
        )
    }

    if (state.showLogSheet) {
        DiagnosticLogSheet(
            logs = state.logs,
            onClear = onClearLogs,
            onDismiss = onCloseLogSheet
        )
    }
}

@Composable
private fun InstallTabContent(
    state: InstallerUiState,
    onModeChange: (ConnectionMode) -> Unit,
    onHostChange: (String) -> Unit,
    onShellPasswordChange: (String) -> Unit,
    onConnectWifi: (String?) -> Unit,
    onScanLan: () -> Unit,
    onRefreshUsb: () -> Unit,
    onRequestUsbConnect: (UsbDevice) -> Unit,
    onRequestEnableWirelessAdb: () -> Unit,
    onDisconnect: () -> Unit,
    onPickApk: () -> Unit,
    onOpenWelcomeNotice: () -> Unit,
    onOpenLogSheet: () -> Unit,
    onSelectPushMode: (PushContentMode) -> Unit,
    onOpenAudioCategoryPicker: () -> Unit,
    onPickAudio: () -> Unit,
    onSmartWirelessPush: () -> Unit,
    onCancelWirelessPush: () -> Unit
) {
    val colors = LocalAppleColors.current
    // 日志入口默认隐藏：连续点击左上角「启源助手」大字 5 次后才在「说明」左侧出现
    var logEntryUnlocked by rememberSaveable { mutableStateOf(false) }
    var titleTapCount by remember { mutableStateOf(0) }
    var lastTitleTapAt by remember { mutableStateOf(0L) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        // Single-Row Top Header: [Brand Badge] 启源助手 | (日志) | 说明
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_brand_helper_badge),
                contentDescription = "启源助手图标",
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
            )
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "启源助手",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = colors.labelPrimary,
                    maxLines = 1,
                    modifier = Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        if (!logEntryUnlocked) {
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastTitleTapAt > 1500L) titleTapCount = 0
                            lastTitleTapAt = now
                            titleTapCount += 1
                            if (titleTapCount >= 5) {
                                titleTapCount = 0
                                logEntryUnlocked = true
                            }
                        }
                    }
                )
            }
            if (logEntryUnlocked) {
                HeaderPillAction(
                    icon = Icons.Rounded.Terminal,
                    label = "日志",
                    contentDescription = "查看运行日志",
                    onClick = onOpenLogSheet
                )
            }
            HeaderPillAction(
                icon = Icons.Rounded.Info,
                label = "说明",
                contentDescription = "使用说明",
                onClick = onOpenWelcomeNotice
            )
        }

        SectionHeader("应用推送")
        WirelessPushAndClipboardCard(
            state = state,
            onSelectPushMode = onSelectPushMode,
            onPickApkClick = onPickApk,
            onOpenAudioCategoryPicker = onOpenAudioCategoryPicker,
            onPickAudioClick = onPickAudio,
            onSmartPushClick = onSmartWirelessPush,
            onCancelPushClick = onCancelWirelessPush
        )

        SectionHeader("连接车机")
        ConnectionCard(
            state = state,
            onModeChange = onModeChange,
            onHostChange = onHostChange,
            onShellPasswordChange = onShellPasswordChange,
            onConnectWifi = onConnectWifi,
            onScanLan = onScanLan,
            onRefreshUsb = onRefreshUsb,
            onConnectUsb = onRequestUsbConnect,
            onRequestEnableWirelessAdb = onRequestEnableWirelessAdb,
            onDisconnect = onDisconnect
        )

        SectionHeader("选择 APK 软件包")
        ApkPickerCard(
            state = state,
            onPickApk = onPickApk
        )

        // Separate dynamic inspection card for recognized package/version & packer status
        ApkInspectionStatusCard(state = state)

        SectionHeader("安装状态")
        PipelineCard(state = state)

        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun InstallActionBar(
    state: InstallerUiState,
    onPrimaryClick: () -> Unit,
    onCancelClick: () -> Unit
) {
    val colors = LocalAppleColors.current
    HorizontalDivider(thickness = 0.5.dp, color = colors.separator)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        if (state.isInstalling) {
            val runningStep = state.pipelineSteps.firstOrNull { it.status == StepStatus.RUNNING }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = {},
                    enabled = false,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        disabledContainerColor = colors.accent.copy(alpha = 0.16f),
                        disabledContentColor = colors.accentOnSurfaceText
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = colors.accentOnSurfaceText
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = runningStep?.title ?: "正在执行…",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 2,
                        softWrap = true
                    )
                }
                Button(
                    onClick = onCancelClick,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.signalRedSoftBg,
                        contentColor = colors.signalRed
                    ),
                    modifier = Modifier.height(50.dp)
                ) {
                    Text("取消", style = MaterialTheme.typography.labelLarge)
                }
            }
        } else {
            val ctaLabel = when {
                !state.isConnected -> "请先连接车机"
                state.selectedApk == null -> "请先选择 APK 软件包"
                else -> "安装到车机"
            }
            Button(
                onClick = onPrimaryClick,
                enabled = state.canStartInstall,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(0.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.Transparent,
                    contentColor = Color.White,
                    disabledContainerColor = colors.tertiarySurface,
                    disabledContentColor = colors.labelTertiary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (state.canStartInstall) {
                                Modifier.background(
                                    Brush.horizontalGradient(
                                        colors = listOf(colors.accent, colors.accentGradientEnd)
                                    )
                                )
                            } else {
                                Modifier
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = ctaLabel,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

/**
 * Clean 4-tab Apple HIG Bottom Tab Bar (软件安装 / 启源魔方 / 应用权限 / 辅助功能).
 */
@Composable
private fun AppleBottomTabBar(
    activeTab: AppTab,
    onSelectTab: (AppTab) -> Unit
) {
    val colors = LocalAppleColors.current
    val items: List<Triple<AppTab, String, ImageVector>> = listOf(
        Triple(AppTab.INSTALL, "软件安装", Icons.Rounded.InstallMobile),
        Triple(AppTab.CUBE, "启源魔方", Icons.Rounded.AutoAwesome),
        Triple(AppTab.APPS, "应用权限", Icons.Rounded.Apps),
        Triple(AppTab.COMMAND, "辅助功能", Icons.Rounded.Tune)
    )

    HorizontalDivider(thickness = 0.5.dp, color = colors.separator)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(60.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEach { (tab, label, icon) ->
            val selected = tab == activeTab
            val tint = if (selected) colors.accentOnSurfaceText else colors.labelSecondary
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(60.dp)
                    .clickable(role = Role.Tab) { onSelectTab(tab) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) colors.accentSoftBg else Color.Transparent)
                        .padding(horizontal = 12.dp, vertical = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = tint,
                        modifier = Modifier.size(21.dp)
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                    ),
                    color = tint,
                    maxLines = 1
                )
            }
        }
    }
}
