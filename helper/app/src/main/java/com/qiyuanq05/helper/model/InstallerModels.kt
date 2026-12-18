package com.qiyuanq05.helper.model

import android.hardware.usb.UsbDevice
import com.qiyuanq05.helper.adb.BleClipboardStatus
import com.qiyuanq05.helper.adb.CarAppItem
import com.qiyuanq05.helper.adb.CarConnectionHealth
import com.qiyuanq05.helper.adb.CarPermissionGrantManager
import com.qiyuanq05.helper.adb.CommandExecutionItem
import com.qiyuanq05.helper.adb.ConnectedDeviceInfo
import com.qiyuanq05.helper.adb.CubeLanInfo
import com.qiyuanq05.helper.adb.PolicyControlState
import com.qiyuanq05.helper.adb.QrPushTarget
import com.qiyuanq05.helper.adb.StatusCheckReport
import com.qiyuanq05.helper.apk.SelectedApkInfo

enum class AppTab {
    INSTALL,
    CUBE,
    APPS,
    COMMAND
}

enum class CubeConfirmAction {
    INSTALL,
    GRANT
}

enum class AppFilter(val label: String) {
    THIRD_PARTY("第三方"),
    SYSTEM("系统"),
    DISABLED("已停用"),
    FULLSCREEN("已全屏"),
    ALL("全部")
}

enum class ConnectionMode {
    WIFI,
    USB
}

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data class Connecting(val message: String) : ConnectionState
    data class AwaitingAuth(val endpoint: String) : ConnectionState
    data class Connected(val device: ConnectedDeviceInfo) : ConnectionState
    data class Failed(val reason: String) : ConnectionState
}

enum class StepStatus {
    PENDING,
    RUNNING,
    DONE,
    SKIPPED,
    FAILED
}

data class PipelineStepState(
    val id: Int,
    val title: String,
    val status: StepStatus = StepStatus.PENDING,
    val detail: String = "",
    val progress: Float? = null
)

data class LogEntry(
    val time: String,
    val level: LogLevel,
    val message: String
)

enum class LogLevel {
    INFO,
    SUCCESS,
    WARN,
    ERROR
}

data class InstallerUiState(
    val activeTab: AppTab = AppTab.INSTALL,

    // Connection (defaults strictly to USB OTG; Wireless ADB only appears after USB enables tcpip:5555)
    val connectionMode: ConnectionMode = ConnectionMode.USB,
    val wirelessAdbUnlocked: Boolean = false,
    val showEnableWirelessAdbDialog: Boolean = false,
    val isEnablingWirelessAdb: Boolean = false,
    val wirelessAdbNotice: String? = null,
    val hostInput: String = "192.168.43.100:5555",
    val recentHosts: List<String> = emptyList(),
    val isScanningLan: Boolean = false,
    val discoveredHosts: List<String> = emptyList(),
    val usbDevices: List<UsbDevice> = emptyList(),
    val connectionState: ConnectionState = ConnectionState.Disconnected,

    // Qiyuan Cube Local Log Export & Pure Wi-Fi LAN Direct (port 15217, zero ADB)
    val bundledCubeVersion: String = "未内置",
    val isExportingCarLogs: Boolean = false,
    val carLogExportStatus: String? = null,
    val carLogExportIsError: Boolean = false,
    val lastExportedLogUri: String? = null,
    val lastExportedLogFileName: String? = null,
    val cubeLanHostInput: String = "",
    val isScanningCubeLan: Boolean = false,
    val discoveredCubeLan: List<CubeLanInfo> = emptyList(),
    val isPushingApkOverLan: Boolean = false,
    val cubeLanActionStatus: String? = null,
    val cubeLanActionIsError: Boolean = false,
    val cubePushProgress: Float? = null,
    val showQrScanner: Boolean = false,
    val scannedPushTarget: QrPushTarget? = null,
    val pushContentMode: PushContentMode = PushContentMode.APK,
    val selectedAudioCategoryId: String = AudioCategoryCatalog.DEFAULT_CATEGORY_ID,
    val selectedAudio: SelectedAudioInfo? = null,
    val isLoadingAudio: Boolean = false,
    val showAudioCategoryPicker: Boolean = false,
    val bleClipboardEnabled: Boolean = false,
    val bleClipboardStatus: BleClipboardStatus = BleClipboardStatus(),
    val statusCheckReport: StatusCheckReport? = null,
    val shellPasswordInput: String = "",

    // APK 选择与检测
    val isLoadingApk: Boolean = false,
    val selectedApk: SelectedApkInfo? = null,
    val apkError: String? = null,
    val allowDowngrade: Boolean = false,

    // Install Pipeline (Home APK Installer — strictly independent from Qiyuan Cube)
    val isInstalling: Boolean = false,
    val pipelineSteps: List<PipelineStepState> = defaultPipelineSteps(),
    val overallResultMessage: String? = null,
    val overallResultIsError: Boolean = false,

    // Qiyuan Cube Tab Dedicated Pipeline & Permission Status (never touches Home selectedApk)
    val isInstallingCube: Boolean = false,
    val cubeInstallSteps: List<PipelineStepState> = defaultPipelineSteps(),
    val cubeInstallResultMessage: String? = null,
    val cubeInstallResultIsError: Boolean = false,
    val cubeCommandResults: List<CommandExecutionItem> = emptyList(),

    // Car Apps Manager (Tab 2)
    val isLoadingApps: Boolean = false,
    val carApps: List<CarAppItem> = emptyList(),
    val policyControl: PolicyControlState = PolicyControlState(),
    val appsError: String? = null,
    val appsFeedback: String? = null,
    val appSearchQuery: String = "",
    val appFilter: AppFilter = AppFilter.THIRD_PARTY,
    val busyAppPackage: String? = null,
    val isUpdatingPolicy: Boolean = false,
    val pendingDisableApp: CarAppItem? = null,

    // One-Tap ADB Command & On-Demand Permission Grant Center (Tab 3)
    val grantTargetPackage: String = CarPermissionGrantManager.DEFAULT_CATOOL_PACKAGE,
    val grantAccessibilityComponent: String = CarPermissionGrantManager.DEFAULT_CATOOL_ACCESSIBILITY,
    val selectedPermissionIds: Set<String> = CarPermissionGrantManager.CUBE_ALL_DECLARED_IDS,
    val otherGrantTargetPackage: String = "",
    val otherGrantTargetLabel: String = "",
    val otherSelectedPermissionIds: Set<String> = CarPermissionGrantManager.CATOOL_RECOMMENDED_IDS,
    val showOtherAppPickerDialog: Boolean = false,
    val showOtherPermissionDialog: Boolean = false,
    val isRunningPermissionGrant: Boolean = false,
    val adbCommandInput: String = "",
    val isRunningCommand: Boolean = false,
    val commandResults: List<CommandExecutionItem> = emptyList(),
    val recentCommands: List<String> = emptyList(),
    val connectionHealth: CarConnectionHealth = CarConnectionHealth(),

    // Dialogs & Sheets
    val showWelcomeNoticeDialog: Boolean = false,
    val welcomeNoticeMandatory: Boolean = false,
    val pendingCubeConfirmAction: CubeConfirmAction? = null,
    val showLogSheet: Boolean = false,
    val logs: List<LogEntry> = emptyList(),
    val logCarModel: String = "Q05"
) {
    val isConnected: Boolean get() = connectionState is ConnectionState.Connected
    val effectiveTargetPackage: String?
        get() = selectedApk?.packageName
    val canStartInstall: Boolean
        get() = isConnected && selectedApk != null && !isInstalling && !isLoadingApk

    val filteredCarApps: List<CarAppItem>
        get() {
            val q = appSearchQuery.trim().lowercase()
            return carApps.filter { app ->
                val matchesFilter = when (appFilter) {
                    AppFilter.THIRD_PARTY -> !app.isSystem
                    AppFilter.SYSTEM -> app.isSystem
                    AppFilter.DISABLED -> app.isDisabled
                    AppFilter.FULLSCREEN -> app.isFullscreen
                    AppFilter.ALL -> true
                }
                val matchesQuery = q.isEmpty() ||
                    app.displayName.lowercase().contains(q) ||
                    app.packageName.lowercase().contains(q)
                matchesFilter && matchesQuery
            }
        }
}

fun defaultPipelineSteps(): List<PipelineStepState> = listOf(
    PipelineStepState(id = 1, title = "APK 软件检测", detail = "等待执行"),
    PipelineStepState(id = 2, title = "推送 APK 到车机", detail = "等待执行"),
    PipelineStepState(id = 3, title = "安装 APK", detail = "等待执行"),
    PipelineStepState(id = 4, title = "清理残留文件", detail = "等待执行")
)
