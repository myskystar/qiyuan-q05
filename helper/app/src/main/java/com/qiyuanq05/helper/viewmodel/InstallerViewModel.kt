package com.qiyuanq05.helper.viewmodel

import android.app.Application
import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.qiyuanq05.helper.BuildConfig
import com.qiyuanq05.helper.adb.AdbClient
import com.qiyuanq05.helper.adb.AdbCommandRunner
import com.qiyuanq05.helper.adb.AdbCrypto
import com.qiyuanq05.helper.adb.BleClipboardBroadcaster
import com.qiyuanq05.helper.adb.CarAppItem
import com.qiyuanq05.helper.adb.CarAppManager
import com.qiyuanq05.helper.adb.CarPermissionGrantManager
import com.qiyuanq05.helper.adb.CommandExecutionItem
import com.qiyuanq05.helper.adb.CubeDirectPushManager
import com.qiyuanq05.helper.adb.CubeLanClient
import com.qiyuanq05.helper.adb.CubeLanInfo
import com.qiyuanq05.helper.adb.LanScanner
import com.qiyuanq05.helper.adb.PolicyControlState
import com.qiyuanq05.helper.adb.PresetTargetApp
import com.qiyuanq05.helper.adb.QrPushTarget
import com.qiyuanq05.helper.adb.TcpAdbTransport
import com.qiyuanq05.helper.adb.UsbAdbTransport
import kotlinx.coroutines.delay
import com.qiyuanq05.helper.logging.CarLogExporter
import com.qiyuanq05.helper.logging.CarModelUtils
import com.qiyuanq05.helper.model.AppFilter
import com.qiyuanq05.helper.model.AppTab
import com.qiyuanq05.helper.model.AudioCategoryCatalog
import com.qiyuanq05.helper.model.ConnectionMode
import com.qiyuanq05.helper.model.ConnectionState
import com.qiyuanq05.helper.model.CubeConfirmAction
import com.qiyuanq05.helper.model.InstallerUiState
import com.qiyuanq05.helper.model.LogEntry
import com.qiyuanq05.helper.model.LogLevel
import com.qiyuanq05.helper.model.PushContentMode
import com.qiyuanq05.helper.model.StepStatus
import com.qiyuanq05.helper.model.defaultPipelineSteps
import com.qiyuanq05.helper.apk.ApkMetadataParser
import com.qiyuanq05.helper.apk.SelectedApkInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class InstallerViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = application.getSharedPreferences("helper_prefs", Context.MODE_PRIVATE)
    private val usbManager = application.getSystemService(Context.USB_SERVICE) as UsbManager

    private val _uiState = MutableStateFlow(InstallerUiState())
    val uiState: StateFlow<InstallerUiState> = _uiState.asStateFlow()

    private var adbClient: AdbClient? = null
    private var adbCrypto: AdbCrypto? = null
    private var connectJob: Job? = null
    private var installJob: Job? = null
    private var wirelessPushJob: Job? = null
    private val cancelInstallFlag = AtomicBoolean(false)
    private val bleClipboardBroadcaster = BleClipboardBroadcaster(application)
    private var iconFetchJob: Job? = null

    init {
        ensureCompatibleAppStorage()
        val savedHost = prefs.getString(KEY_LAST_HOST, "192.168.43.100:5555") ?: "192.168.43.100:5555"
        val history = prefs.getString(KEY_RECENT_HOSTS, "")
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: emptyList()
        val recentCmds = prefs.getString(KEY_RECENT_COMMANDS, "")
            ?.split(CMD_HISTORY_SEP)
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: emptyList()
        val savedGrantPkg = prefs.getString(KEY_GRANT_TARGET_PACKAGE, CarPermissionGrantManager.DEFAULT_CATOOL_PACKAGE)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: CarPermissionGrantManager.DEFAULT_CATOOL_PACKAGE
        val initialA11y = if (savedGrantPkg == CarPermissionGrantManager.DEFAULT_CATOOL_PACKAGE) {
            CarPermissionGrantManager.DEFAULT_CATOOL_ACCESSIBILITY
        } else {
            ""
        }
        val savedCarModel = prefs.getString(KEY_LOG_CAR_MODEL, "Q05")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "Q05"
        val welcomeDismissed = prefs.getBoolean(KEY_WELCOME_NOTICE_DISMISSED, false)
        val savedCubeLanHost = prefs.getString(KEY_CUBE_LAN_HOST, "").orEmpty()
        val savedShellPassword = prefs.getString(KEY_SHELL_PASSWORD, "").orEmpty()
        val savedBleClipEnabled = prefs.getBoolean(KEY_BLE_CLIPBOARD_ENABLED, false) &&
            bleClipboardBroadcaster.hasAdvertisePermission()
        _uiState.update {
            it.copy(
                connectionMode = ConnectionMode.USB,
                // Wireless ADB stays hidden by default on every fresh launch until explicitly enabled
                wirelessAdbUnlocked = false,
                showWelcomeNoticeDialog = !welcomeDismissed,
                welcomeNoticeMandatory = !welcomeDismissed,
                hostInput = savedHost,
                recentHosts = history,
                cubeLanHostInput = savedCubeLanHost,
                shellPasswordInput = savedShellPassword,
                bleClipboardEnabled = savedBleClipEnabled,
                recentCommands = recentCmds,
                grantTargetPackage = savedGrantPkg,
                grantAccessibilityComponent = initialA11y,
                logCarModel = savedCarModel
            )
        }

        bleClipboardBroadcaster.setStatusListener { st ->
            _uiState.update { it.copy(bleClipboardStatus = st) }
        }
        refreshUsbDevices()
        viewModelScope.launch(Dispatchers.IO) {
            val ver = ApkMetadataParser.readBundledAssetVersion(getApplication(), BUNDLED_CUBE_ASSET)
            if (!ver.isNullOrBlank()) {
                _uiState.update { it.copy(bundledCubeVersion = ver) }
            }
        }
    }

    private fun ensureCompatibleAppStorage() {
        val storedSchema = prefs.getInt(KEY_APP_DATA_SCHEMA_VERSION, -1)
        val hasExisting = prefs.all.isNotEmpty()
        val cacheRoot = getApplication<Application>().cacheDir
        // 清理旧版本遗留的待上传日志缓存（已移除云端上报功能）
        runCatching { File(getApplication<Application>().filesDir, "old_pending_logs.txt").delete() }
        if (!hasExisting) {
            prefs.edit().putInt(KEY_APP_DATA_SCHEMA_VERSION, CURRENT_SCHEMA_VERSION).apply()
            return
        }
        if (storedSchema > CURRENT_SCHEMA_VERSION || (storedSchema != -1 && storedSchema < MIN_COMPATIBLE_SCHEMA)) {
            // Incompatible cross-version / downgrade state: wipe old prefs & temp caches for a clean fresh start
            prefs.edit().clear().apply()
            prefs.edit().putInt(KEY_APP_DATA_SCHEMA_VERSION, CURRENT_SCHEMA_VERSION).apply()
            runCatching { File(cacheRoot, "apk_work").deleteRecursively() }
            runCatching { File(cacheRoot, "lan_apk_work").deleteRecursively() }
        } else if (storedSchema != CURRENT_SCHEMA_VERSION) {
            // Compatible upgrade: clean stale temporary APK staging files
            runCatching { File(cacheRoot, "apk_work").deleteRecursively() }
            runCatching { File(cacheRoot, "lan_apk_work").deleteRecursively() }
            prefs.edit().putInt(KEY_APP_DATA_SCHEMA_VERSION, CURRENT_SCHEMA_VERSION).apply()
        }
    }

    fun openWelcomeNoticeDialog() {
        _uiState.update {
            it.copy(
                showWelcomeNoticeDialog = true,
                welcomeNoticeMandatory = false
            )
        }
    }

    fun dismissWelcomeNoticeDialog(dontRemindAgain: Boolean) {
        if (dontRemindAgain) {
            prefs.edit().putBoolean(KEY_WELCOME_NOTICE_DISMISSED, true).apply()
        }
        _uiState.update {
            it.copy(
                showWelcomeNoticeDialog = false,
                welcomeNoticeMandatory = false
            )
        }
    }

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(activeTab = tab) }
        if ((tab == AppTab.APPS || tab == AppTab.COMMAND) &&
            _uiState.value.isConnected &&
            _uiState.value.carApps.isEmpty() &&
            !_uiState.value.isLoadingApps
        ) {
            refreshCarApps()
        }
    }

    fun requestCubeAction(action: CubeConfirmAction) {
        _uiState.update { it.copy(pendingCubeConfirmAction = action) }
    }

    fun dismissCubeActionConfirm() {
        _uiState.update { it.copy(pendingCubeConfirmAction = null) }
    }

    fun confirmCubeAction() {
        val action = _uiState.value.pendingCubeConfirmAction ?: return
        _uiState.update { it.copy(pendingCubeConfirmAction = null) }
        when (action) {
            CubeConfirmAction.INSTALL -> {
                if (_uiState.value.isConnected) {
                    onInstallBundledQiyuanCubeClick()
                } else {
                    _uiState.update { it.copy(activeTab = AppTab.INSTALL) }
                }
            }
            CubeConfirmAction.GRANT -> {
                if (_uiState.value.isConnected) {
                    grantAllQiyuanCubePermissions()
                } else {
                    _uiState.update { it.copy(activeTab = AppTab.INSTALL) }
                }
            }
        }
    }

    // ------------------------------------------------------------------------
    // ADB Connection (Wi-Fi TCP + USB OTG)
    // ------------------------------------------------------------------------

    fun setConnectionMode(mode: ConnectionMode) {
        if (mode == ConnectionMode.WIFI && !_uiState.value.wirelessAdbUnlocked) {
            return
        }
        _uiState.update { it.copy(connectionMode = mode) }
        if (mode == ConnectionMode.USB) {
            refreshUsbDevices()
        }
    }

    fun requestEnableWirelessAdbDialog() {
        val state = _uiState.value
        val dev = (state.connectionState as? ConnectionState.Connected)?.device
        if (dev == null || !dev.isUsb) {
            appendLog(LogLevel.WARN, "请先通过 USB OTG 连接车机，再开启无线 ADB")
            return
        }
        _uiState.update { it.copy(showEnableWirelessAdbDialog = true) }
    }

    fun dismissEnableWirelessAdbDialog() {
        _uiState.update { it.copy(showEnableWirelessAdbDialog = false) }
    }

    fun confirmEnableWirelessAdb() {
        val client = adbClient ?: run {
            _uiState.update {
                it.copy(
                    showEnableWirelessAdbDialog = false,
                    wirelessAdbNotice = "未检测到活动 USB ADB 连接，请先插线连接车机"
                )
            }
            return
        }
        if (_uiState.value.isEnablingWirelessAdb) return

        _uiState.update {
            it.copy(
                showEnableWirelessAdbDialog = false,
                isEnablingWirelessAdb = true,
                wirelessAdbNotice = "正在读取车机 IP 并开启无线 ADB (端口 5555)…"
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            appendLog(LogLevel.INFO, "正在通过 USB ADB 获取车机 Wi-Fi IP 并开启 tcpip:5555…")
            runCatching {
                val carIp = client.getDeviceWifiIp()
                val tcpResp = client.enableTcpip(5555)
                carIp to tcpResp
            }.onSuccess { (carIp, tcpResp) ->
                if (!carIp.isNullOrBlank()) {
                    val endpoint = "$carIp:5555"
                    saveHostHistory(endpoint)
                    prefs.edit().putString(KEY_CUBE_LAN_HOST, carIp).apply()
                    _uiState.update {
                        it.copy(
                            isEnablingWirelessAdb = false,
                            wirelessAdbUnlocked = true,
                            connectionMode = ConnectionMode.WIFI,
                            hostInput = endpoint,
                            cubeLanHostInput = carIp,
                            wirelessAdbNotice = "无线 ADB 已开启 ($endpoint)！现在可拔掉 USB 线，确保手机与车机在同一 Wi-Fi 或热点后点击「连接」或「一键扫描」"
                        )
                    }
                    appendLog(LogLevel.SUCCESS, "无线 ADB 开启成功 ($tcpResp)，已识别车机 IP: $endpoint")
                } else {
                    _uiState.update {
                        it.copy(
                            isEnablingWirelessAdb = false,
                            wirelessAdbUnlocked = true,
                            connectionMode = ConnectionMode.WIFI,
                            wirelessAdbNotice = "无线 ADB (5555) 已开启！车机当前未检测到 Wi-Fi IP，请将车机与手机连入同一 Wi-Fi 或热点后点击「一键扫描」"
                        )
                    }
                    appendLog(LogLevel.SUCCESS, "无线 ADB 开启成功 ($tcpResp)，暂未检测到车机 Wi-Fi IP")
                }
            }.onFailure { err ->
                val msg = err.message ?: "开启无线 ADB 失败"
                _uiState.update {
                    it.copy(
                        isEnablingWirelessAdb = false,
                        wirelessAdbNotice = "开启无线 ADB 失败：$msg"
                    )
                }
                appendLog(LogLevel.ERROR, "开启无线 ADB 失败: $msg")
            }
        }
    }

    fun updateHostInput(value: String) {
        _uiState.update { it.copy(hostInput = value) }
    }

    fun updateShellPassword(value: String) {
        _uiState.update { it.copy(shellPasswordInput = value) }
        prefs.edit().putString(KEY_SHELL_PASSWORD, value.trim()).apply()
    }

    fun refreshUsbDevices() {
        val found = runCatching { UsbAdbTransport.findAdbDevices(usbManager) }.getOrDefault(emptyList())
        _uiState.update { it.copy(usbDevices = found) }
    }

    fun scanLan() {
        if (_uiState.value.isScanningLan) return
        _uiState.update { it.copy(isScanningLan = true, discoveredHosts = emptyList()) }
        appendLog(LogLevel.INFO, "开始扫描当前局域网 / 热点内开放 5555 端口的 ADB 设备…")
        viewModelScope.launch {
            val hosts = LanScanner.scanAdbEndpoints(5555)
            _uiState.update { it.copy(isScanningLan = false, discoveredHosts = hosts) }
            if (hosts.isEmpty()) {
                appendLog(LogLevel.WARN, "未扫描到开放 5555 端口的设备，可手动输入车机 IP")
            } else {
                appendLog(LogLevel.SUCCESS, "扫描到 ${hosts.size} 台疑似 ADB 设备: ${hosts.joinToString(", ")}")
                _uiState.update { it.copy(hostInput = hosts.first()) }
            }
        }
    }

    fun connectWifi(endpointOverride: String? = null) {
        val raw = (endpointOverride ?: _uiState.value.hostInput).trim()
        if (raw.isEmpty()) {
            _uiState.update { it.copy(connectionState = ConnectionState.Failed("请输入车机 IP 地址，例如 192.168.43.100:5555")) }
            return
        }
        val (host, port) = parseHostPort(raw) ?: run {
            _uiState.update { it.copy(connectionState = ConnectionState.Failed("地址格式不正确，请使用 IP 或 IP:端口")) }
            return
        }
        val normalized = "$host:$port"
        _uiState.update { it.copy(hostInput = normalized) }
        saveHostHistory(normalized)

        disconnect()
        connectJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(connectionState = ConnectionState.Connecting("正在连接 $normalized…")) }
            appendLog(LogLevel.INFO, "连接无线 ADB: $normalized")
            try {
                val crypto = adbCrypto ?: AdbCrypto.loadOrCreate(getApplication()).also { adbCrypto = it }
                val transport = TcpAdbTransport(host, port)
                val client = AdbClient(transport, crypto, shellPasswordProvider = { _uiState.value.shellPasswordInput }, onLog = { msg -> appendLog(LogLevel.INFO, msg) })
                client.setOnDisconnectListener { err ->
                    appendLog(LogLevel.WARN, "ADB 连接已断开: ${err?.message ?: "远端关闭"}")
                    _uiState.update {
                        if (it.connectionState is ConnectionState.Connected) {
                            it.copy(
                                connectionState = ConnectionState.Disconnected,
                                carApps = emptyList(),
                                connectionHealth = com.qiyuanq05.helper.adb.CarConnectionHealth()
                            )
                        } else it
                    }
                }
                val info = client.connect(
                    onAwaitingAuthorization = {
                        _uiState.update { it.copy(connectionState = ConnectionState.AwaitingAuth(normalized)) }
                    }
                )
                adbClient = client
                _uiState.update { it.copy(connectionState = ConnectionState.Connected(info)) }
                appendLog(LogLevel.SUCCESS, "已连接车机: ${info.model} (Android ${info.androidRelease.ifEmpty { "?" }})")
                detectAndSaveCarModel(client, info.model)
                runConnectionHealthProbe(client)
                if (_uiState.value.activeTab == AppTab.APPS) {
                    refreshCarApps()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = friendlyConnectError(e, normalized)
                _uiState.update { it.copy(connectionState = ConnectionState.Failed(msg)) }
                appendLog(LogLevel.ERROR, "连接失败: $msg")
            }
        }
    }

    fun connectUsb(device: UsbDevice) {
        if (!usbManager.hasPermission(device)) {
            _uiState.update { it.copy(connectionState = ConnectionState.Failed("尚未获得 USB 权限，请再次点击授权")) }
            return
        }
        disconnect()
        connectJob = viewModelScope.launch(Dispatchers.IO) {
            val label = device.productName?.takeIf { it.isNotBlank() } ?: "USB 设备"
            _uiState.update { it.copy(connectionState = ConnectionState.Connecting("正在通过 USB 连接 $label…")) }
            appendLog(LogLevel.INFO, "连接 USB OTG ADB: $label (VID=${device.vendorId}, PID=${device.productId})")
            try {
                val crypto = adbCrypto ?: AdbCrypto.loadOrCreate(getApplication()).also { adbCrypto = it }
                val transport = UsbAdbTransport.open(usbManager, device)
                val client = AdbClient(transport, crypto, shellPasswordProvider = { _uiState.value.shellPasswordInput }, onLog = { msg -> appendLog(LogLevel.INFO, msg) })
                client.setOnDisconnectListener { err ->
                    appendLog(LogLevel.WARN, "USB ADB 连接已断开: ${err?.message ?: "设备拔出"}")
                    _uiState.update {
                        if (it.connectionState is ConnectionState.Connected) {
                            it.copy(
                                connectionState = ConnectionState.Disconnected,
                                carApps = emptyList(),
                                connectionHealth = com.qiyuanq05.helper.adb.CarConnectionHealth()
                            )
                        } else it
                    }
                    refreshUsbDevices()
                }
                val info = client.connect(
                    onAwaitingAuthorization = {
                        _uiState.update { it.copy(connectionState = ConnectionState.AwaitingAuth(label)) }
                    }
                )
                adbClient = client
                _uiState.update { it.copy(connectionState = ConnectionState.Connected(info)) }
                appendLog(LogLevel.SUCCESS, "USB 已连接车机: ${info.model} (Android ${info.androidRelease.ifEmpty { "?" }})")
                detectAndSaveCarModel(client, info.model)
                runConnectionHealthProbe(client)
                if (_uiState.value.activeTab == AppTab.APPS) {
                    refreshCarApps()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: "USB 连接失败"
                _uiState.update { it.copy(connectionState = ConnectionState.Failed(msg)) }
                appendLog(LogLevel.ERROR, "USB 连接失败: $msg")
            }
        }
    }

    fun disconnect() {
        connectJob?.cancel()
        connectJob = null
        val existing = adbClient
        adbClient = null
        if (existing != null) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { existing.close() }
            }
            appendLog(LogLevel.INFO, "已主动断开 ADB 连接")
        }
        _uiState.update {
            it.copy(
                connectionState = ConnectionState.Disconnected,
                carApps = emptyList(),
                policyControl = PolicyControlState(),
                appsError = null,
                appsFeedback = null,
                connectionHealth = com.qiyuanq05.helper.adb.CarConnectionHealth()
            )
        }
    }

    // ------------------------------------------------------------------------
    // Tab 1: APK Selection, Packer Check, Sign & Install Pipeline
    // ------------------------------------------------------------------------

    fun onApkPicked(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    isLoadingApk = true,
                    apkError = null,
                    overallResultMessage = null,
                    pipelineSteps = defaultPipelineSteps()
                )
            }
            runCatching {
                ApkMetadataParser.importAndInspect(getApplication(), uri)
            }.onSuccess { info ->
                _uiState.update {
                    it.copy(
                        isLoadingApk = false,
                        selectedApk = info,
                        apkError = null
                    )
                }
                appendLog(
                    LogLevel.INFO,
                    "已选择安装包: ${info.appLabel} (${info.packageName} v${info.versionName}, ${formatBytes(info.fileSizeBytes)})"
                )
                if (info.packerResult.isPacked) {
                    appendLog(
                        LogLevel.WARN,
                        "检测到 APK 已加固：${info.packerResult.packerName} [${info.packerResult.matchedIndicators.joinToString(", ")}]"
                    )
                } else {
                    appendLog(LogLevel.SUCCESS, "加固检测完成：未发现常见加固壳特征")
                }
            }.onFailure { err ->
                val msg = err.message ?: "解析 APK 失败"
                _uiState.update { it.copy(isLoadingApk = false, apkError = msg) }
                appendLog(LogLevel.ERROR, "APK 解析失败: $msg")
            }
        }
    }

    fun setAllowDowngrade(enabled: Boolean) {
        _uiState.update { it.copy(allowDowngrade = enabled) }
    }

    fun setShowLogSheet(show: Boolean) {
        _uiState.update { it.copy(showLogSheet = show) }
    }

    fun clearLogs() {
        _uiState.update { it.copy(logs = emptyList()) }
    }

    // ------------------------------------------------------------------------
    // Qiyuan Cube Full Log Export (ADB or Pure Wi-Fi LAN 15217) & LAN Direct Push
    // ------------------------------------------------------------------------

    fun updateCubeLanHostInput(value: String) {
        _uiState.update { it.copy(cubeLanHostInput = value) }
        val trimmed = value.trim()
        if (trimmed.isNotEmpty()) {
            prefs.edit().putString(KEY_CUBE_LAN_HOST, trimmed).apply()
        }
    }

    fun scanCubeLanServers() {
        if (_uiState.value.isScanningCubeLan) return
        _uiState.update {
            it.copy(
                isScanningCubeLan = true,
                discoveredCubeLan = emptyList(),
                cubeLanActionStatus = "正在扫描局域网内的启源魔方（端口 ${CubeLanClient.DEFAULT_PORT}）…",
                cubeLanActionIsError = false
            )
        }
        appendLog(LogLevel.INFO, "扫描同局域网启源魔方服务 (port ${CubeLanClient.DEFAULT_PORT})…")
        viewModelScope.launch {
            val found = CubeLanClient.scanLanForCubes(CubeLanClient.DEFAULT_PORT)
            if (found.isEmpty()) {
                _uiState.update {
                    it.copy(
                        isScanningCubeLan = false,
                        cubeLanActionStatus = "未扫描到启源魔方局域网服务，请确认车机已安装启源魔方并与手机在同一 Wi-Fi / 热点下",
                        cubeLanActionIsError = true
                    )
                }
                appendLog(LogLevel.WARN, "未扫描到启源魔方局域网服务 (15217)")
            } else {
                val first = found.first()
                prefs.edit().putString(KEY_CUBE_LAN_HOST, first.host).apply()
                _uiState.update {
                    it.copy(
                        isScanningCubeLan = false,
                        discoveredCubeLan = found,
                        cubeLanHostInput = first.host,
                        cubeLanActionStatus = "发现启源魔方 ${first.host}:${first.port}（${first.carModel} · 本地留存 ${first.logFileCount} 个日志 / ${formatBytes(first.logTotalBytes)}）",
                        cubeLanActionIsError = false
                    )
                }
                appendLog(LogLevel.SUCCESS, "发现启源魔方局域网服务: ${found.joinToString { "${it.host}:${it.port}" }}")
            }
        }
    }

    fun selectDiscoveredCubeLan(info: CubeLanInfo) {
        prefs.edit().putString(KEY_CUBE_LAN_HOST, info.host).apply()
        _uiState.update {
            it.copy(
                cubeLanHostInput = info.host,
                cubeLanActionStatus = "已选定魔方 ${info.host}:${info.port}（${if (info.readLogsGranted) "READ_LOGS ✓" else "未授 READ_LOGS"} · 本地 ${formatBytes(info.logTotalBytes)}）",
                cubeLanActionIsError = false
            )
        }
    }

    fun exportCarCubeLogsNow(preferLanOnly: Boolean = false) {
        val state = _uiState.value
        if (state.isExportingCarLogs) return
        val client = if (preferLanOnly) null else adbClient

        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    isExportingCarLogs = true,
                    carLogExportStatus = "准备导出车机魔方全量日志…",
                    carLogExportIsError = false
                )
            }
            val carModel = CarModelUtils.sanitizeCarModel(_uiState.value.logCarModel)

            runCatching {
                if (client != null && client.isConnected) {
                    appendLog(LogLevel.INFO, "开始通过 ADB 导出车机启源魔方本地全量日志…")
                    CarLogExporter.exportOverAdb(
                        context = getApplication(),
                        client = client,
                        carModel = carModel,
                        onProgress = { status ->
                            _uiState.update { it.copy(carLogExportStatus = status) }
                        }
                    )
                } else {
                    val parsed = resolveCubeLanTarget()
                        ?: throw IllegalStateException(
                            "当前未连接 ADB 且未发现局域网魔方：请插 USB / 连无线 ADB，或先填车机 Wi-Fi IP / 点「扫描魔方」"
                        )
                    appendLog(LogLevel.INFO, "开始通过 Wi-Fi 局域网 (${parsed.first}:${parsed.second}) 免 ADB 导出魔方日志…")
                    CarLogExporter.exportOverLan(
                        context = getApplication(),
                        host = parsed.first,
                        port = parsed.second,
                        carModel = carModel,
                        onProgress = { status ->
                            _uiState.update { it.copy(carLogExportStatus = status) }
                        }
                    )
                }
            }.onSuccess { result ->
                val summary = "导出成功（${result.channel} · ${result.fileCount} 个文件 · ${formatBytes(result.sizeBytes)}）\n已保存至：${result.displayPath}"
                _uiState.update {
                    it.copy(
                        isExportingCarLogs = false,
                        carLogExportStatus = summary,
                        carLogExportIsError = false,
                        lastExportedLogUri = result.contentUri.toString(),
                        lastExportedLogFileName = result.fileName
                    )
                }
                appendLog(LogLevel.SUCCESS, "魔方全量日志已导出 -> ${result.displayPath} (${formatBytes(result.sizeBytes)})")
            }.onFailure { err ->
                val msg = err.message ?: "导出魔方日志失败"
                _uiState.update {
                    it.copy(
                        isExportingCarLogs = false,
                        carLogExportStatus = "导出失败：$msg",
                        carLogExportIsError = true
                    )
                }
                appendLog(LogLevel.ERROR, "导出魔方全量日志失败: $msg")
            }
        }
    }

    fun clearQiyuanCubeDataOverAdb() {
        val client = adbClient ?: run {
            _uiState.update {
                it.copy(
                    carLogExportStatus = "请先连接车机 ADB 再清空魔方应用数据",
                    carLogExportIsError = true
                )
            }
            return
        }
        val cubePkg = CarPermissionGrantManager.DEFAULT_CATOOL_PACKAGE
        viewModelScope.launch(Dispatchers.IO) {
            appendLog(LogLevel.INFO, "执行 pm clear $cubePkg 重置启源魔方调试数据…")
            runCatching {
                client.execShell("pm clear $cubePkg", timeoutMs = 15_000).trim()
            }.onSuccess { out ->
                val ok = CarPermissionGrantManager.isPmSuccess(out)
                _uiState.update {
                    it.copy(
                        carLogExportStatus = if (ok) "已重置「启源魔方」全部本地配置与缓存（等同新安装状态）" else "清空返回：$out",
                        carLogExportIsError = !ok
                    )
                }
                appendLog(if (ok) LogLevel.SUCCESS else LogLevel.WARN, "pm clear $cubePkg => $out")
            }.onFailure { err ->
                val msg = err.message ?: "清空失败"
                _uiState.update {
                    it.copy(
                        carLogExportStatus = "清空魔方数据失败：$msg",
                        carLogExportIsError = true
                    )
                }
                appendLog(LogLevel.ERROR, "pm clear $cubePkg 失败: $msg")
            }
        }
    }

    // ------------------------------------------------------------------------
    // Foreground BLE Clipboard (Default OFF, Opt-in) & Smart Auto-Route Push (APK / Audio)
    // ------------------------------------------------------------------------

    fun setBleClipboardEnabled(enabled: Boolean) {
        if (enabled && !bleClipboardBroadcaster.hasAdvertisePermission()) {
            prefs.edit().putBoolean(KEY_BLE_CLIPBOARD_ENABLED, false).apply()
            _uiState.update { it.copy(bleClipboardEnabled = false) }
            appendLog(LogLevel.WARN, "未获得蓝牙广播权限，蓝牙剪贴板保持关闭")
            return
        }
        prefs.edit().putBoolean(KEY_BLE_CLIPBOARD_ENABLED, enabled).apply()
        _uiState.update { it.copy(bleClipboardEnabled = enabled) }
        if (enabled) {
            appendLog(LogLevel.INFO, "已开启蓝牙剪贴板无感同步（仅在前台短时广播）")
            refreshBleClipboardNow()
        } else {
            bleClipboardBroadcaster.stop("蓝牙剪贴板已关闭")
            appendLog(LogLevel.INFO, "已关闭蓝牙剪贴板同步")
        }
    }

    fun onActivityWindowFocused() {
        val bleEnabled = _uiState.value.bleClipboardEnabled && bleClipboardBroadcaster.hasAdvertisePermission()
        val clipText = if (bleEnabled) {
            bleClipboardBroadcaster.syncFromSystemClipboard(forceRestart = false)
        } else {
            null
        }
        // Silently discover car via UDP (<250ms) so same-LAN push is instant
        viewModelScope.launch(Dispatchers.IO) {
            val hits = CubeDirectPushManager.discoverViaUdp(550L)
            if (hits.isNotEmpty()) {
                val first = hits.first()
                val info = CubeLanClient.probe(first.host, first.port, timeoutMs = 1_500)
                if (info != null) {
                    prefs.edit().putString(KEY_CUBE_LAN_HOST, info.host).apply()
                    _uiState.update {
                        it.copy(
                            cubeLanHostInput = info.host,
                            discoveredCubeLan = listOf(info)
                        )
                    }
                    if (bleEnabled && !clipText.isNullOrBlank()) {
                        CubeLanClient.pushClipboardText(info.host, info.port, clipText)
                    }
                }
            } else if (bleEnabled && !clipText.isNullOrBlank()) {
                val saved = _uiState.value.cubeLanHostInput.trim()
                if (saved.isNotEmpty()) {
                    val parsed = CubeLanClient.parseHostPort(saved)
                    if (parsed != null) {
                        CubeLanClient.pushClipboardText(parsed.first, parsed.second, clipText)
                    }
                }
            }
        }
    }

    fun onActivityStopped() {
        bleClipboardBroadcaster.stop("已离开助手，蓝牙剪贴板广播已自动停止")
    }

    fun refreshBleClipboardNow() {
        if (!_uiState.value.bleClipboardEnabled) return
        val text = bleClipboardBroadcaster.syncFromSystemClipboard(forceRestart = true)
        if (!text.isNullOrBlank()) {
            val host = _uiState.value.discoveredCubeLan.firstOrNull()?.host
                ?: _uiState.value.cubeLanHostInput.trim()
            if (host.isNotEmpty()) {
                viewModelScope.launch(Dispatchers.IO) {
                    val parsed = CubeLanClient.parseHostPort(host)
                    if (parsed != null) CubeLanClient.pushClipboardText(parsed.first, parsed.second, text)
                }
            }
        }
    }

    fun setPushContentMode(mode: PushContentMode) {
        _uiState.update {
            it.copy(
                pushContentMode = mode,
                cubeLanActionStatus = null,
                cubeLanActionIsError = false
            )
        }
    }

    fun setShowAudioCategoryPicker(show: Boolean) {
        _uiState.update { it.copy(showAudioCategoryPicker = show) }
    }

    fun selectAudioCategory(categoryId: String) {
        val spec = AudioCategoryCatalog.findById(categoryId)
        _uiState.update {
            it.copy(
                selectedAudioCategoryId = spec.id,
                showAudioCategoryPicker = false,
                cubeLanActionStatus = null,
                cubeLanActionIsError = false
            )
        }
    }

    fun onAudioPicked(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoadingAudio = true, cubeLanActionStatus = null, cubeLanActionIsError = false) }
            runCatching {
                AudioCategoryCatalog.importPickedAudio(getApplication(), uri)
            }.onSuccess { info ->
                _uiState.update {
                    it.copy(
                        isLoadingAudio = false,
                        selectedAudio = info,
                        cubeLanActionStatus = "已选择音效：${info.fileName}（${formatBytes(info.sizeBytes)}）",
                        cubeLanActionIsError = false
                    )
                }
                appendLog(LogLevel.INFO, "已选择待推送音效: ${info.fileName} (${formatBytes(info.sizeBytes)})")
            }.onFailure { err ->
                val msg = err.message ?: "读取音频文件失败"
                _uiState.update {
                    it.copy(
                        isLoadingAudio = false,
                        cubeLanActionStatus = msg,
                        cubeLanActionIsError = true
                    )
                }
                appendLog(LogLevel.ERROR, "选择音频失败: $msg")
            }
        }
    }

    fun openQrScanner() {
        _uiState.update { it.copy(showQrScanner = true) }
    }

    fun dismissQrScanner() {
        _uiState.update { it.copy(showQrScanner = false) }
    }

    fun onQrCodeScanned(raw: String) {
        _uiState.update { it.copy(showQrScanner = false) }
        val target = CubeDirectPushManager.parseQrUri(raw)
        if (target == null) {
            _uiState.update {
                it.copy(
                    cubeLanActionStatus = "无法识别该二维码，请扫描车机「启源魔方 → 手机推送」二维码",
                    cubeLanActionIsError = true
                )
            }
            appendLog(LogLevel.WARN, "扫码内容非启源魔方推送码")
            return
        }
        _uiState.update {
            it.copy(
                scannedPushTarget = target,
                cubeLanHostInput = target.lanIp.ifEmpty { it.cubeLanHostInput },
                cubeLanActionStatus = if (target.hasP2p) {
                    "已扫码识别车机直连通道（${target.p2pSsid}），准备传输…"
                } else {
                    "已扫码识别车机局域网（${target.lanIp}:${target.port}），准备传输…"
                },
                cubeLanActionIsError = false
            )
        }
        appendLog(LogLevel.SUCCESS, "扫码成功: lan=${target.lanIp.ifEmpty { "--" }}, p2p=${target.p2pSsid.ifEmpty { "--" }}")

        when (_uiState.value.pushContentMode) {
            PushContentMode.APK -> {
                if (_uiState.value.selectedApk != null) {
                    pushApkWithResolvedOrQrRoute(qrTargetOverride = target)
                } else {
                    _uiState.update {
                        it.copy(
                            cubeLanActionStatus = "已识别车机通道，请先选择要推送的 APK 软件包",
                            cubeLanActionIsError = false
                        )
                    }
                }
            }
            PushContentMode.AUDIO -> {
                if (_uiState.value.selectedAudio != null) {
                    pushAudioWithResolvedOrQrRoute(qrTargetOverride = target)
                } else {
                    _uiState.update {
                        it.copy(
                            cubeLanActionStatus = "已识别车机通道，请先选择要推送的音频文件",
                            cubeLanActionIsError = false
                        )
                    }
                }
            }
        }
    }

    fun clearScannedPushTarget() {
        _uiState.update { it.copy(scannedPushTarget = null, cubeLanActionStatus = null, cubePushProgress = null) }
    }

    fun cancelWirelessPush() {
        wirelessPushJob?.cancel()
        wirelessPushJob = null
        _uiState.update {
            it.copy(
                isPushingApkOverLan = false,
                cubePushProgress = null,
                cubeLanActionStatus = "已取消无线推送并释放直连通道",
                cubeLanActionIsError = false
            )
        }
    }

    /**
     * Unified single-button smart push entrypoint:
     * 1) Validates selected APK or Audio file;
     * 2) Automatically probes same-LAN reachability first (instant UDP + cached IP);
     * 3) If same LAN -> transmits directly over LAN (zero QR needed);
     * 4) If NOT same LAN -> automatically opens QR scanner for P2P direct push!
     */
    fun startSmartWirelessPush(
        onNeedQrScan: () -> Unit,
        onNeedPickApk: () -> Unit,
        onNeedPickAudio: () -> Unit
    ) {
        val state = _uiState.value
        if (state.isPushingApkOverLan || state.isInstalling) return

        when (state.pushContentMode) {
            PushContentMode.APK -> {
                if (state.selectedApk == null) {
                    _uiState.update {
                        it.copy(
                            cubeLanActionStatus = "请先选择要推送的 APK 软件包",
                            cubeLanActionIsError = false
                        )
                    }
                    onNeedPickApk()
                    return
                }
            }
            PushContentMode.AUDIO -> {
                if (state.selectedAudio == null) {
                    _uiState.update {
                        it.copy(
                            cubeLanActionStatus = "请先选择要推送的音效文件（MP3 / WAV / OGG / FLAC）",
                            cubeLanActionIsError = false
                        )
                    }
                    onNeedPickAudio()
                    return
                }
            }
        }

        wirelessPushJob?.cancel()
        wirelessPushJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    isPushingApkOverLan = true,
                    cubePushProgress = 0.04f,
                    cubeLanActionStatus = "正在自动检测局域网启源魔方…",
                    cubeLanActionIsError = false
                )
            }
            val lanHit = probeSameLanCubeFast()
            if (lanHit != null) {
                val (host, port, token) = lanHit
                if (_uiState.value.pushContentMode == PushContentMode.APK) {
                    executeApkPushInternal(lanHost = host, lanPort = port, lanToken = token, qrTarget = null)
                } else {
                    executeAudioPushInternal(lanHost = host, lanPort = port, lanToken = token, qrTarget = null)
                }
            } else {
                // Not on the same LAN -> seamlessly launch QR scan direct push!
                _uiState.update {
                    it.copy(
                        isPushingApkOverLan = false,
                        cubePushProgress = null,
                        cubeLanActionStatus = "未检测到同局域网车机，请扫描车机「启源魔方 → 手机推送」二维码直连",
                        cubeLanActionIsError = false
                    )
                }
                viewModelScope.launch(Dispatchers.Main) {
                    onNeedQrScan()
                }
            }
        }
    }

    /** Fast (<800ms) same-LAN reachability probe returning Triple(host, port, token) or null. */
    private suspend fun probeSameLanCubeFast(): Triple<String, Int, String>? {
        val state = _uiState.value
        val qrTarget = state.scannedPushTarget
        if (qrTarget != null && qrTarget.hasLan) {
            if (CubeLanClient.probe(qrTarget.lanIp, qrTarget.port, timeoutMs = 550) != null) {
                return Triple(qrTarget.lanIp, qrTarget.port, qrTarget.token)
            }
        }
        val udpHit = CubeDirectPushManager.discoverViaUdp(650L).firstOrNull()
        if (udpHit != null) {
            val info = CubeLanClient.probe(udpHit.host, udpHit.port, timeoutMs = 700)
            if (info != null) {
                prefs.edit().putString(KEY_CUBE_LAN_HOST, info.host).apply()
                _uiState.update { it.copy(cubeLanHostInput = info.host, discoveredCubeLan = listOf(info)) }
                return Triple(udpHit.host, udpHit.port, udpHit.token)
            }
        }
        val candidates = linkedSetOf<Pair<String, Int>>()
        state.discoveredCubeLan.firstOrNull()?.let { candidates.add(it.host to it.port) }
        CubeLanClient.parseHostPort(state.cubeLanHostInput)?.let { candidates.add(it) }
        parseHostPort(state.hostInput)?.first?.takeIf { it.isNotBlank() }?.let {
            candidates.add(it to CubeLanClient.DEFAULT_PORT)
        }
        for ((h, p) in candidates) {
            val info = CubeLanClient.probe(h, p, timeoutMs = 650)
            if (info != null) {
                prefs.edit().putString(KEY_CUBE_LAN_HOST, info.host).apply()
                _uiState.update { it.copy(cubeLanHostInput = info.host, discoveredCubeLan = listOf(info)) }
                return Triple(info.host, info.port, "")
            }
        }
        return null
    }

    private fun pushApkWithResolvedOrQrRoute(qrTargetOverride: QrPushTarget) {
        if (_uiState.value.isPushingApkOverLan || _uiState.value.isInstalling) return
        wirelessPushJob?.cancel()
        wirelessPushJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    isPushingApkOverLan = true,
                    cubePushProgress = 0.05f,
                    cubeLanActionStatus = "正在检测最佳传输通道…",
                    cubeLanActionIsError = false
                )
            }
            var lanHost: String? = null
            if (qrTargetOverride.hasLan &&
                CubeLanClient.probe(qrTargetOverride.lanIp, qrTargetOverride.port, timeoutMs = 600) != null
            ) {
                lanHost = qrTargetOverride.lanIp
            }
            executeApkPushInternal(
                lanHost = lanHost,
                lanPort = qrTargetOverride.port,
                lanToken = qrTargetOverride.token,
                qrTarget = qrTargetOverride
            )
        }
    }

    private fun pushAudioWithResolvedOrQrRoute(qrTargetOverride: QrPushTarget) {
        if (_uiState.value.isPushingApkOverLan || _uiState.value.isInstalling) return
        wirelessPushJob?.cancel()
        wirelessPushJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    isPushingApkOverLan = true,
                    cubePushProgress = 0.05f,
                    cubeLanActionStatus = "正在检测最佳传输通道…",
                    cubeLanActionIsError = false
                )
            }
            var lanHost: String? = null
            if (qrTargetOverride.hasLan &&
                CubeLanClient.probe(qrTargetOverride.lanIp, qrTargetOverride.port, timeoutMs = 600) != null
            ) {
                lanHost = qrTargetOverride.lanIp
            }
            executeAudioPushInternal(
                lanHost = lanHost,
                lanPort = qrTargetOverride.port,
                lanToken = qrTargetOverride.token,
                qrTarget = qrTargetOverride
            )
        }
    }

    private suspend fun executeApkPushInternal(
        lanHost: String?,
        lanPort: Int,
        lanToken: String,
        qrTarget: QrPushTarget?
    ) {
        val state = _uiState.value
        val apk = state.selectedApk ?: run {
            _uiState.update {
                it.copy(
                    isPushingApkOverLan = false,
                    cubePushProgress = null,
                    cubeLanActionStatus = "请先选择要推送的 APK 软件包",
                    cubeLanActionIsError = true
                )
            }
            return
        }
        val effectivePkg = apk.packageName
        val fileToSend: File = apk.cachedFile
        val displayFile = "${effectivePkg.ifBlank { "app" }}.apk"
        try {
            val finalMessage: String = if (lanHost != null) {
                appendLog(LogLevel.INFO, "同局域网免切网直推 ($lanHost:$lanPort): $displayFile (${formatBytes(fileToSend.length())})")
                streamAndAwaitCarInstall(lanHost, lanPort, fileToSend, displayFile, lanToken, null)
            } else if (qrTarget != null && qrTarget.hasP2p) {
                _uiState.update {
                    it.copy(
                        cubePushProgress = 0.48f,
                        cubeLanActionStatus = "正在直连车机 P2P 热点「${qrTarget.p2pSsid}」（请在系统提示点击连接）…"
                    )
                }
                appendLog(LogLevel.INFO, "发起 P2P 临时直连 (${qrTarget.p2pSsid}) 并推流 $displayFile…")
                CubeDirectPushManager.withTemporaryP2pNetwork(
                    context = getApplication(),
                    ssid = qrTarget.p2pSsid,
                    passphrase = qrTarget.p2pPass
                ) { p2pNet ->
                    delay(350L)
                    streamAndAwaitCarInstall(
                        host = qrTarget.p2pIp,
                        port = qrTarget.port,
                        apkFile = fileToSend,
                        displayName = displayFile,
                        token = qrTarget.token,
                        network = p2pNet
                    )
                }
            } else {
                throw IllegalStateException("车机推送通道不可达，请确认车机已打开「启源魔方 → 手机推送」")
            }

            _uiState.update {
                it.copy(
                    isPushingApkOverLan = false,
                    cubePushProgress = 1.0f,
                    cubeLanActionStatus = finalMessage,
                    cubeLanActionIsError = false
                )
            }
            appendLog(LogLevel.SUCCESS, "无线推送应用完成: $finalMessage")
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            val msg = e.message ?: "无线推送失败"
            _uiState.update {
                it.copy(
                    isPushingApkOverLan = false,
                    cubePushProgress = null,
                    cubeLanActionStatus = "无线推送失败：$msg",
                    cubeLanActionIsError = true
                )
            }
            appendLog(LogLevel.ERROR, "无线推送失败: $msg")
        }
    }

    private suspend fun executeAudioPushInternal(
        lanHost: String?,
        lanPort: Int,
        lanToken: String,
        qrTarget: QrPushTarget?
    ) {
        val state = _uiState.value
        val audio = state.selectedAudio ?: run {
            _uiState.update {
                it.copy(
                    isPushingApkOverLan = false,
                    cubePushProgress = null,
                    cubeLanActionStatus = "请先选择要推送的音频文件",
                    cubeLanActionIsError = true
                )
            }
            return
        }
        val cat = AudioCategoryCatalog.findById(state.selectedAudioCategoryId)
        try {
            val ack = if (lanHost != null) {
                appendLog(LogLevel.INFO, "同局域网推送音效 ($lanHost:$lanPort): ${audio.fileName} -> ${cat.displayFolderPath}")
                CubeLanClient.uploadAudioFile(
                    host = lanHost,
                    port = lanPort,
                    audioFile = audio.cachedFile,
                    categoryId = cat.id,
                    displayFileName = audio.fileName,
                    token = lanToken,
                    network = null,
                    onProgress = { sent, total, speed ->
                        val frac = (sent.toFloat() / total.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
                        val pct = (frac * 100f).toInt()
                        _uiState.update {
                            it.copy(
                                cubePushProgress = 0.15f + frac * 0.80f,
                                cubeLanActionStatus = "推送音效中 $pct%（${audio.fileName} · ${formatBytes(speed)}/s）"
                            )
                        }
                    }
                )
            } else if (qrTarget != null && qrTarget.hasP2p) {
                _uiState.update {
                    it.copy(
                        cubePushProgress = 0.20f,
                        cubeLanActionStatus = "正在直连车机 P2P 热点「${qrTarget.p2pSsid}」（请在系统提示点击连接）…"
                    )
                }
                appendLog(LogLevel.INFO, "发起 P2P 临时直连 (${qrTarget.p2pSsid}) 推送音效 ${audio.fileName} -> ${cat.displayFolderPath}")
                CubeDirectPushManager.withTemporaryP2pNetwork(
                    context = getApplication(),
                    ssid = qrTarget.p2pSsid,
                    passphrase = qrTarget.p2pPass
                ) { p2pNet ->
                    delay(350L)
                    CubeLanClient.uploadAudioFile(
                        host = qrTarget.p2pIp,
                        port = qrTarget.port,
                        audioFile = audio.cachedFile,
                        categoryId = cat.id,
                        displayFileName = audio.fileName,
                        token = qrTarget.token,
                        network = p2pNet,
                        onProgress = { sent, total, speed ->
                            val frac = (sent.toFloat() / total.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
                            val pct = (frac * 100f).toInt()
                            _uiState.update {
                                it.copy(
                                    cubePushProgress = 0.25f + frac * 0.70f,
                                    cubeLanActionStatus = "P2P 直推音效中 $pct%（${audio.fileName} · ${formatBytes(speed)}/s）"
                                )
                            }
                        }
                    )
                }
            } else {
                throw IllegalStateException("车机推送通道不可达，请确认车机已打开「启源魔方 → 手机推送」")
            }

            val doneMsg = "音效推送成功：${ack.fileName} → ${cat.displayFolderPath}（可在启源魔方「${cat.title}」直接选用）"
            _uiState.update {
                it.copy(
                    isPushingApkOverLan = false,
                    cubePushProgress = 1.0f,
                    cubeLanActionStatus = doneMsg,
                    cubeLanActionIsError = false
                )
            }
            appendLog(LogLevel.SUCCESS, doneMsg)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            val msg = e.message ?: "音效推送失败"
            _uiState.update {
                it.copy(
                    isPushingApkOverLan = false,
                    cubePushProgress = null,
                    cubeLanActionStatus = "音效推送失败：$msg",
                    cubeLanActionIsError = true
                )
            }
            appendLog(LogLevel.ERROR, "音效推送失败: $msg")
        }
    }

    private suspend fun streamAndAwaitCarInstall(
        host: String,
        port: Int,
        apkFile: File,
        displayName: String,
        token: String,
        network: android.net.Network?
    ): String {
        val ack = CubeLanClient.uploadSignedApkDetailed(
            host = host,
            port = port,
            signedApk = apkFile,
            displayFileName = displayName,
            token = token,
            network = network,
            onProgress = { sent, total, speed ->
                val frac = (sent.toFloat() / total.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
                val pct = (frac * 100f).toInt()
                _uiState.update {
                    it.copy(
                        cubePushProgress = 0.48f + frac * 0.44f,
                        cubeLanActionStatus = "高速直推中 $pct%（${formatBytes(sent)} / ${formatBytes(total)} · ${formatBytes(speed)}/s）"
                    )
                }
            }
        )
        _uiState.update {
            it.copy(
                cubePushProgress = 0.95f,
                cubeLanActionStatus = "已送达车机并弹出安装窗口，请在车机点击「安装」或「取消」…"
            )
        }
        // Poll briefly for user's 安装 / 取消 outcome so phone shows exact confirmation before tearing down P2P
        if (ack.sessionId > 0) {
            val deadline = System.currentTimeMillis() + 35_000L
            while (System.currentTimeMillis() < deadline) {
                delay(800L)
                val poll = CubeLanClient.pollInstallStatus(host, port, ack.sessionId, network) ?: break
                when (poll.status) {
                    "success" -> return "车机安装成功，安装包与残留已自动清理（直连通道已释放）"
                    "aborted" -> return "车机已取消安装，残留已自动清理（直连通道已释放）"
                    "failed" -> throw IllegalStateException(poll.message.ifBlank { "车机安装未完成" })
                }
            }
        }
        return ack.message
    }

    private suspend fun resolveCubeLanTarget(): Pair<String, Int>? {
        val explicit = CubeLanClient.parseHostPort(_uiState.value.cubeLanHostInput)
        if (explicit != null) return explicit

        val existing = _uiState.value.discoveredCubeLan.firstOrNull()
        if (existing != null) return existing.host to existing.port

        val wifiHost = parseHostPort(_uiState.value.hostInput)?.first
        if (!wifiHost.isNullOrBlank()) {
            val probed = CubeLanClient.probe(wifiHost, CubeLanClient.DEFAULT_PORT, timeoutMs = 2_000)
            if (probed != null) {
                prefs.edit().putString(KEY_CUBE_LAN_HOST, probed.host).apply()
                _uiState.update { it.copy(cubeLanHostInput = probed.host, discoveredCubeLan = listOf(probed)) }
                return probed.host to probed.port
            }
        }

        _uiState.update { it.copy(carLogExportStatus = "正在自动扫描局域网启源魔方 (15217)…") }
        val scanned = CubeLanClient.scanLanForCubes(CubeLanClient.DEFAULT_PORT)
        val first = scanned.firstOrNull() ?: return null
        prefs.edit().putString(KEY_CUBE_LAN_HOST, first.host).apply()
        _uiState.update { it.copy(cubeLanHostInput = first.host, discoveredCubeLan = scanned) }
        return first.host to first.port
    }

    private fun detectAndSaveCarModel(client: AdbClient, fallbackModel: String) {
        runCatching {
            val detected = CarModelUtils.detectCarModelFromAdb(client, fallbackModel)
            prefs.edit().putString(KEY_LOG_CAR_MODEL, detected).apply()
            _uiState.update { it.copy(logCarModel = detected) }
            appendLog(LogLevel.INFO, "已识别车型日志标识: $detected")
        }
    }

    fun onInstallBundledQiyuanCubeClick() {
        val state = _uiState.value
        if (state.isInstalling || state.isInstallingCube) return
        if (adbClient == null || !state.isConnected) {
            _uiState.update {
                it.copy(
                    cubeInstallResultMessage = "请先在「软件安装」页连接车机后再安装启源魔方",
                    cubeInstallResultIsError = true
                )
            }
            return
        }

        // Completely independent from Home's selectedApk & pipelineSteps!
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    isInstallingCube = true,
                    cubeInstallResultMessage = null,
                    cubeInstallResultIsError = false,
                    cubeInstallSteps = defaultPipelineSteps()
                )
            }
            updateStep(1, StepStatus.RUNNING, "正在加载内置启源魔方软件包…", 0.05f, forCube = true)
            runCatching {
                ApkMetadataParser.importBundledAsset(
                    context = getApplication(),
                    assetName = BUNDLED_CUBE_ASSET,
                    displayFileName = BUNDLED_CUBE_FILENAME
                )
            }.onSuccess { info ->
                appendLog(
                    LogLevel.INFO,
                    "已加载内置启源魔方独立安装包: ${info.appLabel} (${info.packageName} v${info.versionName}, ${formatBytes(info.fileSizeBytes)})"
                )
                startInstallPipeline(apkOverride = info, isBundledCube = true)
            }.onFailure { err ->
                val msg = "加载内置启源魔方失败: ${err.message}"
                updateStep(1, StepStatus.FAILED, msg, null, forCube = true)
                _uiState.update {
                    it.copy(
                        isInstallingCube = false,
                        cubeInstallResultMessage = msg,
                        cubeInstallResultIsError = true
                    )
                }
                appendLog(LogLevel.ERROR, msg)
            }
        }
    }

    fun openQiyuanCubeGrantCenter() {
        openGrantCenterForPackage(CarPermissionGrantManager.DEFAULT_CATOOL_PACKAGE)
    }

    fun onPrimaryInstallClick() {
        val state = _uiState.value
        if (state.selectedApk == null || !state.canStartInstall) return
        startInstallPipeline()
    }

    fun cancelInstall() {
        cancelInstallFlag.set(true)
        installJob?.cancel()
        appendLog(LogLevel.WARN, "正在取消当前安装任务…")
    }

    private fun startInstallPipeline(
        apkOverride: SelectedApkInfo? = null,
        isBundledCube: Boolean = false
    ) {
        val stateSnapshot = _uiState.value
        val apk = apkOverride ?: stateSnapshot.selectedApk ?: return
        val client = adbClient ?: run {
            _uiState.update {
                if (isBundledCube) {
                    it.copy(
                        isInstallingCube = false,
                        cubeInstallResultMessage = "ADB 连接已断开，请重新连接车机",
                        cubeInstallResultIsError = true
                    )
                } else {
                    it.copy(overallResultMessage = "ADB 连接已断开，请重新连接车机", overallResultIsError = true)
                }
            }
            return
        }
        cancelInstallFlag.set(false)
        val allowDowngrade = stateSnapshot.allowDowngrade
        val remotePath = REMOTE_TMP_APK

        installJob = viewModelScope.launch(Dispatchers.IO) {
            var pushedToDevice = false
            var performedFreshReinstall = false

            _uiState.update {
                if (isBundledCube) {
                    it.copy(
                        isInstallingCube = true,
                        cubeInstallResultMessage = null,
                        cubeInstallResultIsError = false,
                        cubeInstallSteps = defaultPipelineSteps()
                    )
                } else {
                    it.copy(
                        isInstalling = true,
                        overallResultMessage = null,
                        overallResultIsError = false,
                        pipelineSteps = defaultPipelineSteps()
                    )
                }
            }

            try {
                // Stage 1: APK 信息复查
                updateStep(1, StepStatus.RUNNING, "正在检测 APK 信息…", 0.05f, forCube = isBundledCube)
                appendLog(LogLevel.INFO, "APK 检测通过: ${apk.appLabel} (${apk.packageName} v${apk.versionName})")
                val apkToPush: File = apk.cachedFile
                updateStep(
                    1,
                    StepStatus.DONE,
                    "检测通过 (${apk.packageName} v${apk.versionName})",
                    1f,
                    forCube = isBundledCube
                )

                // Stage 2: Pre-clean /data/local/tmp, pre-check /data free space, then push via ADB sync:SEND
                updateStep(2, StepStatus.RUNNING, "正在检查车机空间并准备推送…", 0f, forCube = isBundledCube)
                runCatching {
                    client.execShell(
                        "rm -rf $remotePath /data/local/tmp/qiyuan_cube_logs_export.tar.gz 2>/dev/null || true",
                        timeoutMs = 8_000
                    )
                }
                val requiredBytes = apkToPush.length() + 24L * 1024L * 1024L
                val freeBytes = CarPermissionGrantManager.queryDataFreeBytes(client)
                if (freeBytes != null && freeBytes < requiredBytes) {
                    val freeMb = freeBytes / (1024L * 1024L)
                    val needMb = (requiredBytes + 1024L * 1024L - 1L) / (1024L * 1024L)
                    val spaceErr = "车机 /data 存储空间不足（仅剩 ${freeMb} MB，本次安装约需 ${needMb} MB），请先前往「辅助功能 → 车机清理」释放空间后重试"
                    updateStep(2, StepStatus.FAILED, spaceErr, null, forCube = isBundledCube)
                    throw IllegalStateException(spaceErr)
                }

                updateStep(2, StepStatus.RUNNING, "正在推送至 $remotePath…", 0f, forCube = isBundledCube)
                appendLog(LogLevel.INFO, "ADB 推送开始 -> $remotePath (${formatBytes(apkToPush.length())})")
                // Mark BEFORE pushFile so partial/failed pushes always clean up half-written remote APK
                pushedToDevice = true
                client.pushFile(
                    localFile = apkToPush,
                    remotePath = remotePath,
                    isCancelled = { cancelInstallFlag.get() },
                    onProgress = { sent, total, speed ->
                        val frac = (sent.toFloat() / total.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
                        val pct = (frac * 100).toInt()
                        val speedText = if (speed > 0) " · ${formatBytes(speed)}/s" else ""
                        updateStep(
                            2,
                            StepStatus.RUNNING,
                            "${formatBytes(sent)} / ${formatBytes(total)} ($pct%)$speedText",
                            frac,
                            forCube = isBundledCube
                        )
                    }
                )
                updateStep(2, StepStatus.DONE, "推送完成 (${formatBytes(apkToPush.length())})", 1f, forCube = isBundledCube)
                appendLog(LogLevel.SUCCESS, "推送完成: $remotePath")

                // Stage 3: pm install -r (with automatic clean-uninstall fresh-install fallback on cross-version incompatibility)
                val flags = if (allowDowngrade) "-r -d" else "-r"
                val installCmd = "pm install $flags $remotePath"
                updateStep(3, StepStatus.RUNNING, "正在车机端执行安装，请稍候…", null, forCube = isBundledCube)
                appendLog(LogLevel.INFO, "执行车机安装命令: $installCmd")
                var installOut = client.execShell(installCmd, timeoutMs = 180_000).trim()
                appendLog(LogLevel.INFO, "车机安装返回: ${installOut.ifEmpty { "(空)" }}")

                if (!CarPermissionGrantManager.isPmSuccess(installOut) &&
                    isUpdateIncompatibilityError(installOut) &&
                    CarPermissionGrantManager.isValidPackageName(apk.packageName)
                ) {
                    updateStep(3, StepStatus.RUNNING, "检测到旧版兼容冲突，自动清理旧版并改用全新安装…", null, forCube = isBundledCube)
                    appendLog(
                        LogLevel.WARN,
                        "覆盖安装触发跨版本兼容冲突 ($installOut)，开始卸载旧版 $apk.packageName 并清理残留后全新安装…"
                    )
                    val uninstOut = runCatching {
                        client.execShell(
                            "pm uninstall $apk.packageName; rm -rf /sdcard/Android/data/$apk.packageName",
                            timeoutMs = 30_000
                        ).trim()
                    }.getOrDefault("")
                    appendLog(LogLevel.INFO, "清理旧版返回: ${uninstOut.ifEmpty { "(完成)" }}")

                    val freshCmd = "pm install $remotePath"
                    appendLog(LogLevel.INFO, "执行全新安装: $freshCmd")
                    installOut = client.execShell(freshCmd, timeoutMs = 180_000).trim()
                    appendLog(LogLevel.INFO, "全新安装返回: ${installOut.ifEmpty { "(空)" }}")
                    if (CarPermissionGrantManager.isPmSuccess(installOut)) {
                        performedFreshReinstall = true
                    }
                }

                if (!CarPermissionGrantManager.isPmSuccess(installOut)) {
                    val hint = explainPmInstallFailure(installOut)
                    updateStep(3, StepStatus.FAILED, hint, null, forCube = isBundledCube)
                    throw IllegalStateException(hint)
                }
                updateStep(
                    3,
                    StepStatus.DONE,
                    if (performedFreshReinstall) "已清理不兼容旧版并全新安装成功" else "车机返回 Success，安装成功",
                    1f,
                    forCube = isBundledCube
                )
                appendLog(LogLevel.SUCCESS, "安装成功: ${apk.appLabel} ($apk.packageName)")

                // Stage 4: Clean up remote & local temp files
                updateStep(4, StepStatus.RUNNING, "正在清理临时文件…", null, forCube = isBundledCube)
                cleanupArtifacts(client, remotePath)
                pushedToDevice = false
                updateStep(4, StepStatus.DONE, "已清理车机 $remotePath 与本机缓存", 1f, forCube = isBundledCube)
                appendLog(LogLevel.SUCCESS, "残留清理完成")

                val baseNotice = buildString {
                    append("「${apk.appLabel}」")
                    if (performedFreshReinstall) {
                        append("已自动清理不兼容旧版并全新安装到车机")
                    } else {
                        append("已成功安装到车机并清理残留")
                    }
                }
                // 安装启源魔方（内置安装或手动选择魔方包安装）完成后，默认自动授予全部权限（等效点击「授权」）
                val willAutoGrantCube = (isBundledCube || apk.packageName == CarPermissionGrantManager.DEFAULT_CATOOL_PACKAGE) && !cancelInstallFlag.get()
                val installNotice = if (willAutoGrantCube) "$baseNotice；正在自动授予全部权限…" else baseNotice
                _uiState.update {
                    if (isBundledCube) {
                        it.copy(
                            isInstallingCube = false,
                            cubeInstallResultMessage = installNotice,
                            cubeInstallResultIsError = false
                        )
                    } else {
                        it.copy(
                            isInstalling = false,
                            overallResultMessage = installNotice,
                            overallResultIsError = false
                        )
                    }
                }
                if (willAutoGrantCube) {
                    appendLog(LogLevel.INFO, "启源魔方安装完成，自动执行一键授权（等效点击授权）…")
                    val grantResults = runGrantBlocking(
                        client = client,
                        targetPkg = CarPermissionGrantManager.DEFAULT_CATOOL_PACKAGE,
                        a11yComp = CarPermissionGrantManager.DEFAULT_CATOOL_ACCESSIBILITY,
                        selected = CarPermissionGrantManager.CUBE_ALL_DECLARED_IDS,
                        label = "启源魔方",
                        forCubeTab = true,
                        forAppsTab = false
                    )
                    val okCount = grantResults.count { !it.isError }
                    val finalNotice = buildString {
                        append(baseNotice)
                        append(
                            if (grantResults.isNotEmpty() && okCount == grantResults.size) {
                                "；已自动授予全部权限（$okCount/${grantResults.size} 项）"
                            } else {
                                "；自动授权完成 $okCount/${grantResults.size} 项，可在「启源魔方」页查看并补授"
                            }
                        )
                    }
                    _uiState.update {
                        if (isBundledCube) {
                            it.copy(cubeInstallResultMessage = finalNotice, cubeInstallResultIsError = false)
                        } else {
                            it.copy(overallResultMessage = finalNotice, overallResultIsError = false)
                        }
                    }
                }
            } catch (e: Throwable) {
                val cancelled = cancelInstallFlag.get() || e is CancellationException
                val errText = if (cancelled) "已取消操作" else (e.message ?: "安装过程中发生错误")
                appendLog(if (cancelled) LogLevel.WARN else LogLevel.ERROR, errText)

                _uiState.update { state ->
                    if (isBundledCube) {
                        val updated = state.cubeInstallSteps.map { step ->
                            if (step.status == StepStatus.RUNNING) {
                                step.copy(status = StepStatus.FAILED, detail = errText, progress = null)
                            } else step
                        }
                        state.copy(cubeInstallSteps = updated)
                    } else {
                        val updated = state.pipelineSteps.map { step ->
                            if (step.status == StepStatus.RUNNING) {
                                step.copy(status = StepStatus.FAILED, detail = errText, progress = null)
                            } else step
                        }
                        state.copy(pipelineSteps = updated)
                    }
                }

                if (pushedToDevice && client.isConnected) {
                    runCatching {
                        updateStep(4, StepStatus.RUNNING, "正在清理残留文件…", null, forCube = isBundledCube)
                        cleanupArtifacts(client, remotePath)
                        updateStep(4, StepStatus.DONE, "已清理车机与本机残留", 1f, forCube = isBundledCube)
                        appendLog(LogLevel.INFO, "异常退出后已自动清理残留文件")
                    }
                }

                _uiState.update {
                    if (isBundledCube) {
                        it.copy(
                            isInstallingCube = false,
                            cubeInstallResultMessage = errText,
                            cubeInstallResultIsError = !cancelled
                        )
                    } else {
                        it.copy(
                            isInstalling = false,
                            overallResultMessage = errText,
                            overallResultIsError = !cancelled
                        )
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------------
    // Tab 2: Car Apps Manager (List, Disable/Enable, Immersive Fullscreen)
    // ------------------------------------------------------------------------

    fun updateAppSearchQuery(query: String) {
        _uiState.update { it.copy(appSearchQuery = query) }
    }

    fun setAppFilter(filter: AppFilter) {
        _uiState.update { it.copy(appFilter = filter) }
    }

    fun refreshCarApps() {
        val client = adbClient ?: run {
            _uiState.update { it.copy(appsError = "请先连接车机 ADB") }
            return
        }
        if (_uiState.value.isLoadingApps) return
        val iconCacheDir = File(getApplication<Application>().cacheDir, "car_app_icons")
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoadingApps = true, appsError = null, appsFeedback = null) }
            appendLog(LogLevel.INFO, "正在读取车机已安装应用列表、中文名与全屏策略…")
            runCatching {
                CarAppManager.fetchAppsSnapshot(client, iconCacheDir)
            }.onSuccess { snap ->
                _uiState.update {
                    it.copy(
                        isLoadingApps = false,
                        carApps = snap.apps,
                        policyControl = snap.policyControl,
                        appsError = null
                    )
                }
                val thirdCnt = snap.apps.count { !it.isSystem }
                val disabledCnt = snap.apps.count { it.isDisabled }
                appendLog(
                    LogLevel.SUCCESS,
                    "已读取车机应用共 ${snap.apps.size} 个（第三方 $thirdCnt，已停用 $disabledCnt）；policy_control=${snap.policyControl.rawValue.ifEmpty { "默认" }}"
                )
                // Background-fetch real car app icons from 启源魔方 CarAppMetaProvider (if installed)
                iconFetchJob?.cancel()
                iconFetchJob = viewModelScope.launch(Dispatchers.IO) {
                    val missingPkgs = snap.apps.filter { it.iconPath == null }.map { it.packageName }
                    if (missingPkgs.isEmpty()) return@launch
                    val fetched = CarAppManager.fetchMissingIconsBatch(client, missingPkgs, iconCacheDir)
                    if (fetched.isNotEmpty()) {
                        _uiState.update { st ->
                            st.copy(
                                carApps = st.carApps.map { app ->
                                    val path = fetched[app.packageName]
                                    if (path != null) app.copy(iconPath = path) else app
                                }
                            )
                        }
                    }
                }
            }.onFailure { err ->
                val msg = err.message ?: "读取车机应用列表失败"
                _uiState.update { it.copy(isLoadingApps = false, appsError = msg) }
                appendLog(LogLevel.ERROR, "读取车机应用失败: $msg")
            }
        }
    }

    fun onToggleAppDisabledClick(app: CarAppItem) {
        // Re-enabling or disabling third-party apps executes directly; disabling a system app asks confirmation first.
        if (!app.isDisabled && app.isSystem) {
            _uiState.update { it.copy(pendingDisableApp = app) }
            return
        }
        executeToggleAppDisabled(app, disable = !app.isDisabled)
    }

    fun dismissDisableConfirmDialog() {
        _uiState.update { it.copy(pendingDisableApp = null) }
    }

    fun confirmDisableSystemApp() {
        val app = _uiState.value.pendingDisableApp ?: return
        _uiState.update { it.copy(pendingDisableApp = null) }
        executeToggleAppDisabled(app, disable = true)
    }

    private fun executeToggleAppDisabled(app: CarAppItem, disable: Boolean) {
        val client = adbClient ?: return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(busyAppPackage = app.packageName, appsError = null, appsFeedback = null) }
            val actionLabel = if (disable) "停用" else "恢复启用"
            appendLog(LogLevel.INFO, "执行 ADB $actionLabel 应用: ${app.packageName}")
            runCatching {
                CarAppManager.setPackageDisabled(client, app.packageName, disable)
            }.onSuccess { out ->
                _uiState.update { state ->
                    state.copy(
                        busyAppPackage = null,
                        carApps = state.carApps.map {
                            if (it.packageName == app.packageName) it.copy(isDisabled = disable) else it
                        },
                        appsFeedback = "已$actionLabel「${app.displayName}」"
                    )
                }
                appendLog(LogLevel.SUCCESS, "$actionLabel 成功 (${app.packageName}): $out")
            }.onFailure { err ->
                val msg = err.message ?: "$actionLabel 失败"
                _uiState.update { it.copy(busyAppPackage = null, appsError = msg) }
                appendLog(LogLevel.ERROR, "$actionLabel 失败 (${app.packageName}): $msg")
            }
        }
    }

    fun toggleAppFullscreen(app: CarAppItem) {
        val client = adbClient ?: return
        val enable = !app.isFullscreen
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(busyAppPackage = app.packageName, appsError = null, appsFeedback = null) }
            val label = if (enable) "增量开启全屏（隐藏状态栏与底栏）" else "移除全屏"
            appendLog(LogLevel.INFO, "$label: ${app.packageName}（先读取车机当前全屏列表再增量合并）")
            runCatching {
                CarAppManager.togglePackageFullscreenIncremental(client, app.packageName, enable)
            }.onSuccess { updatedPolicy ->
                _uiState.update { state ->
                    state.copy(
                        busyAppPackage = null,
                        policyControl = updatedPolicy,
                        carApps = state.carApps.map {
                            it.copy(isFullscreen = updatedPolicy.isPackageFullscreen(it.packageName))
                        },
                        appsFeedback = "已为「${app.displayName}」${if (enable) "开启全屏（共 ${updatedPolicy.fullscreenPackages.size} 个独立全屏应用），重开应用生效" else "恢复默认状态栏显示"}"
                    )
                }
                appendLog(LogLevel.SUCCESS, "增量全屏策略已生效: ${updatedPolicy.rawValue.ifEmpty { "默认" }}")
            }.onFailure { err ->
                val msg = err.message ?: "设置全屏失败"
                _uiState.update { it.copy(busyAppPackage = null, appsError = msg) }
                appendLog(LogLevel.ERROR, "设置全屏失败: $msg")
            }
        }
    }

    fun toggleGlobalFullscreen(enabled: Boolean) {
        val client = adbClient ?: return
        val newValue = _uiState.value.policyControl.withGlobalFullscreen(enabled)
        applyPolicyInternal(
            client = client,
            newValue = newValue,
            successNotice = if (enabled) "已开启全局全屏（隐藏所有应用状态栏与底栏）" else "已关闭全局全屏"
        )
    }

    fun resetAllFullscreen() {
        val client = adbClient ?: return
        val newValue = _uiState.value.policyControl.clearedFullscreen()
        applyPolicyInternal(
            client = client,
            newValue = newValue,
            successNotice = "已恢复所有应用的默认状态栏与底栏显示"
        )
    }

    private fun applyPolicyInternal(client: AdbClient, newValue: String?, successNotice: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isUpdatingPolicy = true, appsError = null, appsFeedback = null) }
            appendLog(LogLevel.INFO, "更新全局全屏策略: policy_control=${newValue ?: "null"}")
            runCatching {
                CarAppManager.applyPolicyControl(client, newValue)
            }.onSuccess { updatedPolicy ->
                _uiState.update { state ->
                    state.copy(
                        isUpdatingPolicy = false,
                        policyControl = updatedPolicy,
                        carApps = state.carApps.map {
                            it.copy(isFullscreen = updatedPolicy.isPackageFullscreen(it.packageName))
                        },
                        appsFeedback = successNotice
                    )
                }
                appendLog(LogLevel.SUCCESS, "$successNotice (${updatedPolicy.rawValue.ifEmpty { "默认" }})")
            }.onFailure { err ->
                val msg = err.message ?: "更新全屏策略失败"
                _uiState.update { it.copy(isUpdatingPolicy = false, appsError = msg) }
                appendLog(LogLevel.ERROR, "更新全屏策略失败: $msg")
            }
        }
    }

    // ------------------------------------------------------------------------
    // Tab 3: On-Demand Permission Grant Center & One-Tap ADB Command Runner
    // ------------------------------------------------------------------------

    fun updateGrantTargetPackage(packageName: String) {
        val trimmed = packageName.trim()
        _uiState.update { state ->
            val nextA11y = when {
                trimmed == CarPermissionGrantManager.DEFAULT_CATOOL_PACKAGE ->
                    CarPermissionGrantManager.DEFAULT_CATOOL_ACCESSIBILITY
                state.grantAccessibilityComponent.startsWith("$trimmed/") ->
                    state.grantAccessibilityComponent
                else -> ""
            }
            state.copy(
                grantTargetPackage = packageName,
                grantAccessibilityComponent = nextA11y
            )
        }
        if (CarPermissionGrantManager.isValidPackageName(trimmed)) {
            prefs.edit().putString(KEY_GRANT_TARGET_PACKAGE, trimmed).apply()
        }
    }

    fun updateGrantAccessibilityComponent(component: String) {
        _uiState.update { it.copy(grantAccessibilityComponent = component) }
    }

    fun applyPresetTarget(preset: PresetTargetApp) {
        prefs.edit().putString(KEY_GRANT_TARGET_PACKAGE, preset.packageName).apply()
        _uiState.update {
            it.copy(
                grantTargetPackage = preset.packageName,
                grantAccessibilityComponent = preset.accessibilityComponent,
                selectedPermissionIds = preset.defaultSelectedIds
            )
        }
    }

    fun applySelectedApkAsGrantTarget() {
        val pkg = _uiState.value.effectiveTargetPackage?.trim().orEmpty()
        if (pkg.isNotEmpty()) {
            updateGrantTargetPackage(pkg)
        }
    }

    fun togglePermissionSelection(permissionId: String) {
        _uiState.update { state ->
            val next = state.selectedPermissionIds.toMutableSet()
            if (!next.add(permissionId)) {
                next.remove(permissionId)
            }
            state.copy(selectedPermissionIds = next)
        }
    }

    fun applyPermissionBundle(ids: Set<String>) {
        _uiState.update { it.copy(selectedPermissionIds = ids) }
    }

    fun fillSelectedPermissionsToCommandBox() {
        val state = _uiState.value
        val preview = CarPermissionGrantManager.buildPreviewCommands(
            packageName = state.grantTargetPackage,
            selectedIds = state.selectedPermissionIds,
            accessibilityComponent = state.grantAccessibilityComponent
        )
        _uiState.update { it.copy(adbCommandInput = preview) }
    }

    /** Opens the per-app permission modal directly inside the「应用权限」tab (no tab jump!). */
    fun openAppPermissionModal(app: CarAppItem) {
        val isCube = app.packageName == CarPermissionGrantManager.DEFAULT_CATOOL_PACKAGE
        _uiState.update {
            it.copy(
                otherGrantTargetPackage = app.packageName,
                otherGrantTargetLabel = app.displayName,
                otherSelectedPermissionIds = if (isCube) {
                    CarPermissionGrantManager.CUBE_ALL_DECLARED_IDS
                } else {
                    CarPermissionGrantManager.CATOOL_RECOMMENDED_IDS
                },
                showOtherPermissionDialog = true
            )
        }
    }

    fun openGrantCenterForPackage(packageName: String, displayName: String = "") {
        val trimmed = packageName.trim()
        if (trimmed == CarPermissionGrantManager.DEFAULT_CATOOL_PACKAGE) {
            _uiState.update { it.copy(activeTab = AppTab.CUBE) }
        } else {
            _uiState.update {
                it.copy(
                    otherGrantTargetPackage = trimmed,
                    otherGrantTargetLabel = displayName.ifBlank { CarAppManager.friendlyNameFor(trimmed) },
                    showOtherPermissionDialog = trimmed.isNotBlank()
                )
            }
        }
    }

    fun grantAllQiyuanCubePermissions() {
        executeGrantForTarget(
            targetPkg = CarPermissionGrantManager.DEFAULT_CATOOL_PACKAGE,
            a11yComp = CarPermissionGrantManager.DEFAULT_CATOOL_ACCESSIBILITY,
            selected = CarPermissionGrantManager.CUBE_ALL_DECLARED_IDS,
            label = "启源魔方",
            forCubeTab = true
        )
    }

    fun inspectQiyuanCubePermissions() {
        val client = adbClient ?: run {
            appendLog(LogLevel.ERROR, "无法查询权限：尚未连接车机 ADB")
            return
        }
        if (_uiState.value.isRunningPermissionGrant || _uiState.value.isRunningCommand) return
        val pkg = CarPermissionGrantManager.DEFAULT_CATOOL_PACKAGE
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isRunningPermissionGrant = true) }
            appendLog(LogLevel.INFO, "检查启源魔方 ($pkg) 当前授权状态…")
            val item = CarPermissionGrantManager.inspectPackagePermissions(client, pkg)
            _uiState.update {
                it.copy(
                    isRunningPermissionGrant = false,
                    cubeCommandResults = listOf(item)
                )
            }
        }
    }

    fun clearCubeCommandResults() {
        _uiState.update { it.copy(cubeCommandResults = emptyList()) }
    }

    fun setFactoryVoiceAssistantDisabled(disable: Boolean) {
        val client = adbClient ?: run {
            appendLog(LogLevel.ERROR, "无法操作原车语音：尚未连接车机 ADB")
            return
        }
        if (_uiState.value.isRunningPermissionGrant || _uiState.value.isRunningCommand) return
        val verb = if (disable) "一键禁用原车语音助手" else "一键恢复原车语音助手"
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(isRunningPermissionGrant = true, commandResults = emptyList())
            }
            appendLog(LogLevel.INFO, "开始执行：$verb")
            val streamed = mutableListOf<CommandExecutionItem>()
            CarPermissionGrantManager.setFactoryVoiceDisabled(
                client = client,
                disable = disable,
                onStepResult = { item ->
                    streamed.add(item)
                    _uiState.update { it.copy(commandResults = streamed.toList()) }
                    appendLog(
                        if (item.isError) LogLevel.WARN else LogLevel.SUCCESS,
                        "[${item.durationMs}ms] ${item.command} => ${item.output.take(160)}"
                    )
                }
            )
            val okCount = streamed.count { !it.isError }
            appendLog(LogLevel.INFO, "$verb 完成：$okCount / ${streamed.size} 项成功")
            val health = CarPermissionGrantManager.probeConnectionHealth(client)
            _uiState.update { it.copy(isRunningPermissionGrant = false, connectionHealth = health) }
        }
    }

    fun inspectCarStorage() {
        val client = adbClient ?: run {
            appendLog(LogLevel.ERROR, "无法体检存储：尚未连接车机 ADB")
            return
        }
        if (_uiState.value.isRunningPermissionGrant || _uiState.value.isRunningCommand) return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isRunningPermissionGrant = true, commandResults = emptyList()) }
            appendLog(LogLevel.INFO, "正在体检车机 /data 与 /resources 存储及防闪退状态…")
            val item = CarPermissionGrantManager.inspectStorageHealth(client)
            val health = CarPermissionGrantManager.probeConnectionHealth(client)
            _uiState.update {
                it.copy(
                    isRunningPermissionGrant = false,
                    commandResults = listOf(item),
                    connectionHealth = health
                )
            }
            appendLog(
                if (item.isError) LogLevel.ERROR else LogLevel.SUCCESS,
                "[${item.durationMs}ms] ${item.command} => ${item.output.take(180)}"
            )
        }
    }

    fun cleanCarStorage() {
        val client = adbClient ?: run {
            appendLog(LogLevel.ERROR, "无法清理存储：尚未连接车机 ADB")
            return
        }
        if (_uiState.value.isRunningPermissionGrant || _uiState.value.isRunningCommand) return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isRunningPermissionGrant = true, commandResults = emptyList()) }
            appendLog(LogLevel.INFO, "开始执行车机存储安全清理…")
            val item = CarPermissionGrantManager.cleanCarStorageSafely(client)
            val health = CarPermissionGrantManager.probeConnectionHealth(client)
            _uiState.update {
                it.copy(
                    isRunningPermissionGrant = false,
                    commandResults = listOf(item),
                    connectionHealth = health
                )
            }
            appendLog(
                if (item.isError) LogLevel.ERROR else LogLevel.SUCCESS,
                "[${item.durationMs}ms] ${item.command} => ${item.output.take(180)}"
            )
        }
    }

    private fun runConnectionHealthProbe(client: AdbClient) {
        val health = CarPermissionGrantManager.probeConnectionHealth(client)
        _uiState.update { it.copy(connectionHealth = health) }
        val freeDesc = buildString {
            health.dataFreeMb?.let { append("/data 剩余 ${it} MB") }
            health.dataUsedPct?.let { append(" (已用 $it%)") }
            health.resourcesFreeMb?.let {
                if (isNotEmpty()) append(" · ")
                append("/resources 剩余 ${it} MB")
            }
        }
        if (freeDesc.isNotEmpty()) {
            appendLog(LogLevel.INFO, "车机存储巡检：$freeDesc")
        }
        health.warningMessage?.let { warn ->
            appendLog(LogLevel.WARN, warn)
        }
    }

    fun inspectFactoryVoiceAssistant() {
        val client = adbClient ?: run {
            appendLog(LogLevel.ERROR, "无法检查原车语音：尚未连接车机 ADB")
            return
        }
        if (_uiState.value.isRunningPermissionGrant || _uiState.value.isRunningCommand) return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isRunningPermissionGrant = true) }
            appendLog(LogLevel.INFO, "弹窗式检查原车语音相关状态…")
            val report = CarPermissionGrantManager.inspectFactoryVoiceReport(client)
            _uiState.update {
                it.copy(isRunningPermissionGrant = false, statusCheckReport = report)
            }
        }
    }

    fun setSystemUpdateDisabled(disable: Boolean) {
        val client = adbClient ?: run {
            appendLog(LogLevel.ERROR, "无法操作系统更新：尚未连接车机 ADB")
            return
        }
        if (_uiState.value.isRunningPermissionGrant || _uiState.value.isRunningCommand) return
        val verb = if (disable) "一键禁用系统更新" else "一键恢复系统更新"
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(isRunningPermissionGrant = true, commandResults = emptyList())
            }
            appendLog(LogLevel.INFO, "开始执行：$verb")
            val streamed = mutableListOf<CommandExecutionItem>()
            CarPermissionGrantManager.setSystemUpdateDisabled(
                client = client,
                disable = disable,
                onStepResult = { item ->
                    streamed.add(item)
                    _uiState.update { it.copy(commandResults = streamed.toList()) }
                    appendLog(
                        if (item.isError) LogLevel.WARN else LogLevel.SUCCESS,
                        "[${item.durationMs}ms] ${item.command} => ${item.output.take(160)}"
                    )
                }
            )
            val okCount = streamed.count { !it.isError }
            appendLog(LogLevel.INFO, "$verb 完成：$okCount / ${streamed.size} 项成功")
            val report = CarPermissionGrantManager.inspectSystemUpdateReport(client)
            _uiState.update {
                it.copy(
                    isRunningPermissionGrant = false,
                    statusCheckReport = report,
                    carApps = it.carApps.map { app ->
                        if (CarPermissionGrantManager.SYSTEM_UPDATE_PACKAGES.any { p -> p.first == app.packageName }) {
                            app.copy(isDisabled = disable)
                        } else app
                    }
                )
            }
        }
    }

    fun inspectSystemUpdateStatus() {
        val client = adbClient ?: run {
            appendLog(LogLevel.ERROR, "无法检查系统更新：尚未连接车机 ADB")
            return
        }
        if (_uiState.value.isRunningPermissionGrant || _uiState.value.isRunningCommand) return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isRunningPermissionGrant = true) }
            appendLog(LogLevel.INFO, "查询车机系统更新 (FOTA) 状态…")
            val report = CarPermissionGrantManager.inspectSystemUpdateReport(client)
            _uiState.update {
                it.copy(isRunningPermissionGrant = false, statusCheckReport = report)
            }
        }
    }

    fun dismissStatusCheckDialog() {
        _uiState.update { it.copy(statusCheckReport = null) }
    }

    fun openOtherAppPicker() {
        _uiState.update { it.copy(showOtherAppPickerDialog = true) }
        if (_uiState.value.isConnected && _uiState.value.carApps.isEmpty() && !_uiState.value.isLoadingApps) {
            refreshCarApps()
        }
    }

    fun dismissOtherAppPicker() {
        _uiState.update { it.copy(showOtherAppPickerDialog = false) }
    }

    fun selectOtherGrantApp(app: CarAppItem) {
        _uiState.update {
            it.copy(
                otherGrantTargetPackage = app.packageName,
                otherGrantTargetLabel = app.displayName,
                showOtherAppPickerDialog = false
            )
        }
    }

    fun openOtherPermissionDialog() {
        if (_uiState.value.otherGrantTargetPackage.isBlank()) {
            openOtherAppPicker()
        } else {
            _uiState.update { it.copy(showOtherPermissionDialog = true) }
        }
    }

    fun dismissOtherPermissionDialog() {
        _uiState.update { it.copy(showOtherPermissionDialog = false) }
    }

    fun toggleOtherPermission(permissionId: String) {
        _uiState.update { state ->
            val next = state.otherSelectedPermissionIds.toMutableSet()
            if (!next.add(permissionId)) {
                next.remove(permissionId)
            }
            state.copy(otherSelectedPermissionIds = next)
        }
    }

    fun applyOtherPermissionBundle(ids: Set<String>) {
        _uiState.update { it.copy(otherSelectedPermissionIds = ids) }
    }

    fun confirmGrantOtherApp() {
        val state = _uiState.value
        val pkg = state.otherGrantTargetPackage.trim()
        val label = state.otherGrantTargetLabel.ifBlank { pkg }
        val selected = state.otherSelectedPermissionIds
        val fromAppsTab = state.activeTab == AppTab.APPS
        _uiState.update { it.copy(showOtherPermissionDialog = false) }
        if (pkg.isEmpty() || selected.isEmpty()) return
        val a11yComp = if (pkg == CarPermissionGrantManager.DEFAULT_CATOOL_PACKAGE) {
            CarPermissionGrantManager.DEFAULT_CATOOL_ACCESSIBILITY
        } else ""
        executeGrantForTarget(
            targetPkg = pkg,
            a11yComp = a11yComp,
            selected = selected,
            label = label,
            forCubeTab = false,
            forAppsTab = fromAppsTab
        )
    }

    private fun executeGrantForTarget(
        targetPkg: String,
        a11yComp: String,
        selected: Set<String>,
        label: String,
        forCubeTab: Boolean = false,
        forAppsTab: Boolean = false
    ) {
        val client = adbClient ?: run {
            appendLog(LogLevel.ERROR, "无法授权：尚未连接车机 ADB")
            return
        }
        val state = _uiState.value
        if (state.isRunningPermissionGrant || state.isRunningCommand) return
        if (selected.isEmpty()) return

        viewModelScope.launch(Dispatchers.IO) {
            runGrantBlocking(
                client = client,
                targetPkg = targetPkg,
                a11yComp = a11yComp,
                selected = selected,
                label = label,
                forCubeTab = forCubeTab,
                forAppsTab = forAppsTab
            )
        }
    }

    /** 阻塞执行整套授权（调用方必须在 IO 线程），返回各项执行结果。 */
    private fun runGrantBlocking(
        client: AdbClient,
        targetPkg: String,
        a11yComp: String,
        selected: Set<String>,
        label: String,
        forCubeTab: Boolean,
        forAppsTab: Boolean
    ): List<CommandExecutionItem> {
        _uiState.update {
            when {
                forCubeTab -> it.copy(isRunningPermissionGrant = true, cubeCommandResults = emptyList())
                forAppsTab -> it.copy(
                    isRunningPermissionGrant = true,
                    busyAppPackage = targetPkg,
                    appsError = null,
                    appsFeedback = "正在为「$label」授予 ${selected.size} 项权限…"
                )
                else -> it.copy(isRunningPermissionGrant = true, commandResults = emptyList())
            }
        }
        appendLog(LogLevel.INFO, "开始授予车机权限 -> $label ($targetPkg，共 ${selected.size} 项)")
        val streamed = mutableListOf<CommandExecutionItem>()
        try {
            CarPermissionGrantManager.executeSelectedGrants(
                client = client,
                packageName = targetPkg,
                selectedIds = selected,
                accessibilityComponent = a11yComp,
                onStepResult = { item ->
                    streamed.add(item)
                    _uiState.update {
                        if (forCubeTab) it.copy(cubeCommandResults = streamed.toList())
                        else it.copy(commandResults = streamed.toList())
                    }
                    appendLog(
                        if (item.isError) LogLevel.WARN else LogLevel.SUCCESS,
                        "[${item.durationMs}ms] ${item.command} => ${item.output.take(160)}"
                    )
                }
            )
        } catch (t: Throwable) {
            if (streamed.isEmpty()) {
                streamed.add(
                    CommandExecutionItem(
                        command = "授权执行异常",
                        output = t.message ?: t.toString(),
                        isError = true,
                        durationMs = 0L
                    )
                )
                _uiState.update {
                    if (forCubeTab) it.copy(cubeCommandResults = streamed.toList())
                    else it.copy(commandResults = streamed.toList())
                }
            }
            appendLog(LogLevel.WARN, "$label 授权执行异常: ${t.message ?: t}")
        } finally {
            val okCount = streamed.count { !it.isError }
            appendLog(LogLevel.INFO, "$label 授权结束：$okCount / ${streamed.size} 项成功")
            _uiState.update {
                if (forAppsTab) {
                    it.copy(
                        isRunningPermissionGrant = false,
                        busyAppPackage = null,
                        appsFeedback = if (okCount > 0) "已为「$label」授予 $okCount / ${streamed.size} 项权限" else null,
                        appsError = if (okCount == 0) "「$label」权限授予未成功，请查看日志详情" else null
                    )
                } else {
                    it.copy(isRunningPermissionGrant = false)
                }
            }
        }
        return streamed.toList()
    }

    fun runSelectedPermissionGrants() {
        val state = _uiState.value
        executeGrantForTarget(
            targetPkg = state.grantTargetPackage.trim(),
            a11yComp = state.grantAccessibilityComponent.trim(),
            selected = state.selectedPermissionIds,
            label = state.grantTargetPackage.trim()
        )
    }

    fun inspectGrantTargetPermissions() {
        val client = adbClient ?: run {
            appendLog(LogLevel.ERROR, "无法查询权限：尚未连接车机 ADB")
            return
        }
        val state = _uiState.value
        if (state.isRunningPermissionGrant || state.isRunningCommand) return
        val targetPkg = state.grantTargetPackage.trim()

        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    isRunningPermissionGrant = true,
                    commandResults = emptyList()
                )
            }
            appendLog(LogLevel.INFO, "正在体检车机端当前权限状态: $targetPkg")
            val item = CarPermissionGrantManager.inspectPackagePermissions(client, targetPkg)
            _uiState.update {
                it.copy(
                    isRunningPermissionGrant = false,
                    commandResults = listOf(item)
                )
            }
            appendLog(
                if (item.isError) LogLevel.ERROR else LogLevel.SUCCESS,
                "[${item.durationMs}ms] ${item.command} => ${item.output.take(160)}"
            )
        }
    }

    fun updateAdbCommandInput(value: String) {
        _uiState.update { it.copy(adbCommandInput = value) }
    }

    fun fillCommandAndSwitchTab(command: String) {
        _uiState.update { it.copy(adbCommandInput = command, activeTab = AppTab.COMMAND) }
    }

    fun clearCommandResults() {
        _uiState.update { it.copy(commandResults = emptyList()) }
    }

    fun runAdbCommand() {
        val client = adbClient ?: run {
            appendLog(LogLevel.ERROR, "无法执行命令：尚未连接车机 ADB")
            return
        }
        val raw = _uiState.value.adbCommandInput.trim()
        if (raw.isEmpty() || _uiState.value.isRunningCommand || _uiState.value.isRunningPermissionGrant) return

        val actions = AdbCommandRunner.parseCommands(raw)
        if (actions.isEmpty()) return
        saveCommandHistory(raw)

        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isRunningCommand = true, commandResults = emptyList()) }
            val results = mutableListOf<CommandExecutionItem>()
            for (action in actions) {
                appendLog(LogLevel.INFO, "执行自定义 ADB 命令: ${action.displayCommand}")
                val item = AdbCommandRunner.execute(client, action)
                results.add(item)
                _uiState.update { it.copy(commandResults = results.toList()) }
                appendLog(
                    if (item.isError) LogLevel.ERROR else LogLevel.SUCCESS,
                    "[${item.durationMs}ms] ${item.command} => ${item.output.take(160)}"
                )
            }
            _uiState.update { it.copy(isRunningCommand = false) }
        }
    }

    // ------------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------------

    private fun cleanupArtifacts(client: AdbClient, remotePath: String) {
        runCatching {
            if (client.isConnected) {
                client.execShell("rm -rf $remotePath", timeoutMs = 15_000)
            }
        }
    }

    private fun updateStep(id: Int, status: StepStatus, detail: String, progress: Float?, forCube: Boolean = false) {
        _uiState.update { state ->
            if (forCube) {
                state.copy(
                    cubeInstallSteps = state.cubeInstallSteps.map { step ->
                        if (step.id == id) step.copy(status = status, detail = detail, progress = progress) else step
                    }
                )
            } else {
                state.copy(
                    pipelineSteps = state.pipelineSteps.map { step ->
                        if (step.id == id) step.copy(status = status, detail = detail, progress = progress) else step
                    }
                )
            }
        }
    }

    private fun saveHostHistory(endpoint: String) {
        val current = _uiState.value.recentHosts.toMutableList()
        current.remove(endpoint)
        current.add(0, endpoint)
        val trimmed = current.take(5)
        prefs.edit()
            .putString(KEY_LAST_HOST, endpoint)
            .putString(KEY_RECENT_HOSTS, trimmed.joinToString(","))
            .apply()
        _uiState.update { it.copy(recentHosts = trimmed) }
    }

    private fun saveCommandHistory(command: String) {
        val current = _uiState.value.recentCommands.toMutableList()
        current.remove(command)
        current.add(0, command)
        val trimmed = current.take(8)
        prefs.edit()
            .putString(KEY_RECENT_COMMANDS, trimmed.joinToString(CMD_HISTORY_SEP))
            .apply()
        _uiState.update { it.copy(recentCommands = trimmed) }
    }

    private fun parseHostPort(input: String): Pair<String, Int>? {
        val cleaned = input.trim()
        if (cleaned.isEmpty()) return null
        val colonIdx = cleaned.lastIndexOf(':')
        return if (colonIdx > 0) {
            val host = cleaned.substring(0, colonIdx).trim()
            val port = cleaned.substring(colonIdx + 1).trim().toIntOrNull() ?: return null
            if (host.isEmpty() || port !in 1..65535) null else host to port
        } else {
            cleaned to 5555
        }
    }

    private fun friendlyConnectError(e: Exception, endpoint: String): String {
        val raw = e.message.orEmpty()
        return when {
            raw.contains("ECONNREFUSED", ignoreCase = true) || raw.contains("refused", ignoreCase = true) ->
                "连接被拒绝（$endpoint），请确认车机已开启无线 ADB 调试且端口为 5555"
            raw.contains("timed out", ignoreCase = true) || raw.contains("timeout", ignoreCase = true) ->
                "连接超时（$endpoint），请确认手机与车机在同一 Wi-Fi / 热点下且 IP 正确"
            raw.contains("ENETUNREACH", ignoreCase = true) || raw.contains("EHOSTUNREACH", ignoreCase = true) ->
                "无法访问目标地址（$endpoint），请检查热点或局域网连接"
            else -> raw.ifEmpty { "无法连接到 $endpoint" }
        }
    }

    private fun explainPmInstallFailure(output: String): String {
        return when {
            output.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE") ->
                "安装失败：车机已存在同包名但签名不同的旧版应用，请先卸载旧版后再安装"
            output.contains("INSTALL_FAILED_VERSION_DOWNGRADE") ->
                "安装失败：车机已安装更高版本，可开启「允许降级安装 (-d)」后重试"
            output.contains("INSTALL_FAILED_OLDER_SDK") ->
                "安装失败：该 APK 要求的最低 Android 版本高于当前车机系统"
            output.contains("INSTALL_FAILED_NO_MATCHING_ABIS") ->
                "安装失败：APK 的 CPU 架构与当前车机不兼容（例如仅支持 64 位而车机为 32 位）"
            output.contains("INSTALL_FAILED_INSUFFICIENT_STORAGE") ->
                "安装失败：车机存储空间不足，请先清理车机空间"
            output.contains("INSTALL_PARSE_FAILED_NO_CERTIFICATES") ||
                output.contains("INSTALL_FAILED_INVALID_APK") ->
                "安装失败：APK 签名或格式未被车机接受（$output）"
            output.contains("INSTALL_FAILED_VERIFICATION_FAILURE") ||
                output.contains("blocked", ignoreCase = true) ->
                "安装被车机系统策略拦截（$output）"
            output.isBlank() -> "安装未返回 Success，车机可能中止了安装进程"
            else -> "安装失败：$output"
        }
    }

    private fun appendLog(level: LogLevel, message: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        _uiState.update { state ->
            val next = (state.logs + LogEntry(ts, level, message)).takeLast(120)
            state.copy(logs = next)
        }
    }

    override fun onCleared() {
        super.onCleared()
        bleClipboardBroadcaster.stop()
        wirelessPushJob?.cancel()
        connectJob?.cancel()
        installJob?.cancel()
        runCatching { adbClient?.close() }
    }

    companion object {
        private const val KEY_LAST_HOST = "last_adb_host"
        private const val KEY_SHELL_PASSWORD = "adb_shell_password"
        private const val KEY_RECENT_HOSTS = "recent_adb_hosts"
        private const val KEY_CUBE_LAN_HOST = "cube_lan_host"
        private const val KEY_RECENT_COMMANDS = "recent_adb_commands"
        private const val KEY_GRANT_TARGET_PACKAGE = "grant_target_package"
        private const val KEY_LOG_CAR_MODEL = "remote_log_car_model"
        private const val KEY_WELCOME_NOTICE_DISMISSED = "welcome_usage_notice_dismissed"
        private const val KEY_BLE_CLIPBOARD_ENABLED = "ble_clipboard_enabled"
        private const val KEY_APP_DATA_SCHEMA_VERSION = "app_data_schema_version"
        private const val CURRENT_SCHEMA_VERSION = 2
        private const val MIN_COMPATIBLE_SCHEMA = 1
        private const val CMD_HISTORY_SEP = "\u001E"
        private const val REMOTE_TMP_APK = "/data/local/tmp/qiyuan_helper_install.apk"
        const val BUNDLED_CUBE_ASSET = "qiyuan_cube.apk"
        const val BUNDLED_CUBE_FILENAME = "qiyuan-q05-cube.apk"

        internal fun isUpdateIncompatibilityError(output: String): Boolean {
            if (output.isBlank()) return false
            return output.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE", ignoreCase = true) ||
                output.contains("INSTALL_FAILED_VERSION_DOWNGRADE", ignoreCase = true) ||
                output.contains("INSTALL_FAILED_SHARED_USER_INCOMPATIBLE", ignoreCase = true) ||
                output.contains("INSTALL_FAILED_PERMISSION_MODEL_DOWNGRADE", ignoreCase = true) ||
                output.contains("INSTALL_PARSE_FAILED_INCONSISTENT_CERTIFICATES", ignoreCase = true) ||
                output.contains("INSTALL_FAILED_DUPLICATE_PERMISSION", ignoreCase = true) ||
                output.contains("INSTALL_FAILED_CONFLICTING_PROVIDER", ignoreCase = true)
        }

        fun formatBytes(bytes: Long): String {
            return when {
                bytes >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
                bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
                else -> "$bytes B"
            }
        }
    }
}
