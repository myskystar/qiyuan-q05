package com.qiyuanq05.helper

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import com.qiyuanq05.helper.ui.InstallerScreen
import com.qiyuanq05.helper.ui.theme.CarAdbInstallerTheme
import com.qiyuanq05.helper.viewmodel.InstallerViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: InstallerViewModel by viewModels()
    private lateinit var usbManager: UsbManager

    private val apkPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.onApkPicked(uri)
        }
    }

    private val audioPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.onAudioPicked(uri)
        }
    }

    private val cameraPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.openQrScanner()
        } else {
            Toast.makeText(this, "需要相机权限才能扫描车机二维码", Toast.LENGTH_LONG).show()
        }
    }

    private val bleAdvertisePermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.setBleClipboardEnabled(true)
        } else {
            viewModel.setBleClipboardEnabled(false)
            Toast.makeText(this, "未授予蓝牙广播权限，蓝牙剪贴板保持关闭", Toast.LENGTH_LONG).show()
        }
    }

    private fun handleToggleBleClipboard(wantEnable: Boolean) {
        if (!wantEnable) {
            viewModel.setBleClipboardEnabled(false)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADVERTISE) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) {
                bleAdvertisePermLauncher.launch(Manifest.permission.BLUETOOTH_ADVERTISE)
                return
            }
        }
        viewModel.setBleClipboardEnabled(true)
    }

    private fun launchApkPicker() {
        apkPickerLauncher.launch(
            arrayOf(
                "application/vnd.android.package-archive",
                "application/octet-stream",
                "*/*"
            )
        )
    }

    private fun launchAudioPicker() {
        audioPickerLauncher.launch(
            arrayOf(
                "audio/*",
                "application/ogg",
                "*/*"
            )
        )
    }

    private fun openQrScannerWithPermission() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            viewModel.openQrScanner()
        } else {
            cameraPermLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    val device = extractUsbDevice(intent)
                    if (granted && device != null) {
                        viewModel.connectUsb(device)
                    } else {
                        viewModel.refreshUsbDevices()
                    }
                }

                UsbManager.ACTION_USB_DEVICE_ATTACHED,
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    viewModel.refreshUsbDevices()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        usbManager = getSystemService(Context.USB_SERVICE) as UsbManager

        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(this, usbReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        setContent {
            CarAdbInstallerTheme {
                val state by viewModel.uiState.collectAsState()
                InstallerScreen(
                    state = state,
                    onSelectTab = viewModel::selectTab,
                    onModeChange = viewModel::setConnectionMode,
                    onHostChange = viewModel::updateHostInput,
                    onShellPasswordChange = viewModel::updateShellPassword,
                    onConnectWifi = viewModel::connectWifi,
                    onScanLan = viewModel::scanLan,
                    onRefreshUsb = viewModel::refreshUsbDevices,
                    onRequestUsbConnect = ::connectUsbWithPermission,
                    onRequestEnableWirelessAdb = viewModel::requestEnableWirelessAdbDialog,
                    onConfirmEnableWirelessAdb = viewModel::confirmEnableWirelessAdb,
                    onDismissEnableWirelessAdb = viewModel::dismissEnableWirelessAdbDialog,
                    onOpenWelcomeNotice = viewModel::openWelcomeNoticeDialog,
                    onDismissWelcomeNotice = { dontRemind ->
                        viewModel.dismissWelcomeNoticeDialog(dontRemind)
                    },
                    onDisconnect = viewModel::disconnect,
                    onPickApk = ::launchApkPicker,
                    onRequestCubeAction = viewModel::requestCubeAction,
                    onConfirmCubeAction = viewModel::confirmCubeAction,
                    onDismissCubeActionConfirm = viewModel::dismissCubeActionConfirm,
                    onClearCubeResults = viewModel::clearCubeCommandResults,
                    onOpenLogSheet = { viewModel.setShowLogSheet(true) },
                    onCloseLogSheet = { viewModel.setShowLogSheet(false) },
                    onClearLogs = viewModel::clearLogs,
                    onPrimaryInstallClick = viewModel::onPrimaryInstallClick,
                    onCancelInstall = viewModel::cancelInstall,
                    onRefreshApps = viewModel::refreshCarApps,
                    onAppSearchChange = viewModel::updateAppSearchQuery,
                    onAppFilterChange = viewModel::setAppFilter,
                    onToggleAppDisable = viewModel::onToggleAppDisabledClick,
                    onToggleAppFullscreen = viewModel::toggleAppFullscreen,
                    onToggleGlobalFullscreen = viewModel::toggleGlobalFullscreen,
                    onResetFullscreen = viewModel::resetAllFullscreen,
                    onConfirmDisableSystemApp = viewModel::confirmDisableSystemApp,
                    onDismissDisableDialog = viewModel::dismissDisableConfirmDialog,
                    onOpenAppPermissions = viewModel::openAppPermissionModal,
                    onDismissOtherPermissionDialog = viewModel::dismissOtherPermissionDialog,
                    onToggleOtherPermission = viewModel::toggleOtherPermission,
                    onApplyOtherPermissionBundle = viewModel::applyOtherPermissionBundle,
                    onConfirmGrantOtherApp = viewModel::confirmGrantOtherApp,
                    onInspectCubePermissions = viewModel::inspectQiyuanCubePermissions,
                    onDisableFactoryVoice = { viewModel.setFactoryVoiceAssistantDisabled(true) },
                    onRestoreFactoryVoice = { viewModel.setFactoryVoiceAssistantDisabled(false) },
                    onInspectFactoryVoice = viewModel::inspectFactoryVoiceAssistant,
                    onDisableSystemUpdate = { viewModel.setSystemUpdateDisabled(true) },
                    onRestoreSystemUpdate = { viewModel.setSystemUpdateDisabled(false) },
                    onInspectSystemUpdate = viewModel::inspectSystemUpdateStatus,
                    onDismissStatusCheckDialog = viewModel::dismissStatusCheckDialog,
                    onToggleBleClipboard = ::handleToggleBleClipboard,
                    onInspectCarStorage = viewModel::inspectCarStorage,
                    onCleanCarStorage = viewModel::cleanCarStorage,
                    onCommandInputChange = viewModel::updateAdbCommandInput,
                    onRunAdbCommand = viewModel::runAdbCommand,
                    onClearCommandResults = viewModel::clearCommandResults,
                    onSelectPushMode = viewModel::setPushContentMode,
                    onOpenAudioCategoryPicker = { viewModel.setShowAudioCategoryPicker(true) },
                    onDismissAudioCategoryPicker = { viewModel.setShowAudioCategoryPicker(false) },
                    onSelectAudioCategory = viewModel::selectAudioCategory,
                    onPickAudio = ::launchAudioPicker,
                    onSmartWirelessPush = {
                        viewModel.startSmartWirelessPush(
                            onNeedQrScan = ::openQrScannerWithPermission,
                            onNeedPickApk = ::launchApkPicker,
                            onNeedPickAudio = ::launchAudioPicker
                        )
                    },
                    onDismissQrScanner = viewModel::dismissQrScanner,
                    onQrCodeScanned = viewModel::onQrCodeScanned,
                    onCancelWirelessPush = viewModel::cancelWirelessPush
                )
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            viewModel.onActivityWindowFocused()
        }
    }

    override fun onStop() {
        super.onStop()
        viewModel.onActivityStopped()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            viewModel.refreshUsbDevices()
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(usbReceiver) }
        super.onDestroy()
    }

    private fun shareExportedLogFile(uriString: String, fileName: String) {
        runCatching {
            val uri = Uri.parse(uriString)
            val mime = if (fileName.endsWith(".zip", ignoreCase = true)) "application/zip" else "application/gzip"
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, fileName)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "分享车机魔方全量日志"))
        }.onFailure { err ->
            Toast.makeText(this, "调起分享失败（文件已保存在 Download/QiyuanLogs）：${err.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun connectUsbWithPermission(device: UsbDevice) {
        if (usbManager.hasPermission(device)) {
            viewModel.connectUsb(device)
            return
        }
        val permIntent = Intent(ACTION_USB_PERMISSION).setPackage(packageName)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        val pendingIntent = PendingIntent.getBroadcast(this, 0, permIntent, flags)
        usbManager.requestPermission(device, pendingIntent)
    }

    @Suppress("DEPRECATION")
    private fun extractUsbDevice(intent: Intent): UsbDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }
    }

    companion object {
        private const val ACTION_USB_PERMISSION = "com.qiyuanq05.helper.USB_PERMISSION"
    }
}
