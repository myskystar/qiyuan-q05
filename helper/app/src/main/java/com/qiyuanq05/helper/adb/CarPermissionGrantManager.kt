package com.qiyuanq05.helper.adb

/**
 * Grouping for car head-unit ADB permission specs in UI & preset selection.
 */
enum class PermissionGroup(val label: String) {
    TOOLBOX_CORE("启源魔方保活与无障碍"),
    BROADCAST_LINKAGE("启源播报 / 开门报警联动"),
    ADVANCED("高级扩展权限")
}

/**
 * Preset target app profile for 1-tap switching in Permission Grant Center.
 */
data class PresetTargetApp(
    val id: String,
    val label: String,
    val packageName: String,
    val accessibilityComponent: String = "",
    val notificationComponent: String = "",
    val defaultSelectedIds: Set<String>
)

/**
 * Declarative specification of a single ADB-grantable car head-unit permission.
 */
data class CarPermissionSpec(
    val id: String,
    val title: String,
    val shortTag: String,
    val description: String,
    val group: PermissionGroup,
    val requiresComponentInput: Boolean = false
)

/**
 * Concise modal checklist item shown when checking factory voice or system update status.
 */
data class StatusCheckItem(
    val title: String,
    val detail: String,
    val isOk: Boolean
)

/**
 * Modal checklist report (green checkmarks for OK, red crosses for non-OK, dismissed by「确定」).
 */
data class StatusCheckReport(
    val title: String,
    val subtitle: String,
    val items: List<StatusCheckItem>
)

/**
 * Lightweight head-unit health snapshot probed right after ADB connects.
 */
data class CarConnectionHealth(
    val dataFreeMb: Long? = null,
    val dataUsedPct: Int? = null,
    val resourcesFreeMb: Long? = null,
    val hasLegacyVoiceCrashLoop: Boolean = false,
    val warningMessage: String? = null
)

/**
 * Dedicated ADB permission-granting engine for Qiyuan Q05 Android 9 head-units
 * over USB-OTG or Wi-Fi ADB.
 *
 * Covers:
 * - 启源魔方（preset package `com.qiyuanq05.cube`）
 * - Any third-party car APK selected by the user.
 *
 * All multi-entry secure settings (`enabled_accessibility_services`,
 * `enabled_notification_listeners`) are merged incrementally after reading live device state,
 * guaranteeing existing services are NEVER wiped out.
 */
object CarPermissionGrantManager {

    const val DEFAULT_CATOOL_PACKAGE = "com.qiyuanq05.cube"
    const val DEFAULT_CATOOL_ACCESSIBILITY = "com.qiyuanq05.cube/com.qiyuanq05.cube.ToolboxAccessibilityService"
    const val DEFAULT_CATOOL_NOTIFICATION = "com.qiyuanq05.cube/com.qiyuanq05.cube.ai.ClusterMediaNotificationListener"

    /** Verified Q05 factory voice packages (disabling avoids wake-word, voice-key & top-left hint conflict; 100% reversible). */
    val FACTORY_VOICE_PACKAGES: List<Pair<String, String>> = listOf(
        "com.iflytek.autofly.voicecoreservice" to "原车语音 & 左上角悬浮提示 (汽车语点)",
        "com.changan.aiassist" to "顶栏常驻语音图标 (智慧助手)",
        "com.incall.apps.aiservice" to "原车语音桥接服务 (AIService)"
    )

    /**
     * Verified Q05 desktop "升级更新" / FOTA system updater packages.
     * `com.incall.apps.softmanager` (`IncallFota.apk`) is verified `persistent=false`,
     * so `pm disable-user --user 0` + `am force-stop` cleanly freezes update popups with zero crash-loop.
     */
    val SYSTEM_UPDATE_PACKAGES: List<Pair<String, String>> = listOf(
        "com.incall.apps.softmanager" to "车机升级更新 (FOTA升级)",
        "com.incall.apps.fota" to "FOTA 系统升级服务",
        "com.changan.ota" to "原厂 OTA 升级",
        "com.abupdate.fota_demo_iot" to "广升 OTA 升级"
    )

    /**
     * Q05 voice packages declared `android:persistent="true"` + `sharedUserId="android.uid.system"`.
     *
     * CRITICAL Q05 CONSTRAINTS (verified from live ROM bytecode & head-unit logs):
     * 1. NEVER run whole-package `pm disable-user --user 0`: Android 9 AMS keeps respawning persistent apps
     *    while their own `Speakerprovider` is unreachable -> infinite crash-loop -> 360+ MTK AEE dumps fill `/data`!
     * 2. NEVER run `pm uninstall -k --user 0`: OEM's custom `TestFile` uninstall whitelist blocks/hangs
     *    uninstall of non-whitelisted system packages for 11+ seconds until ADB drops!
     * 3. SAFE & EFFECTIVE METHOD: Keep the package, ContentProviders & `PixieService` enabled (zero crash-loop),
     *    deliver live `PixieService (operation=GONE)` + `AutoFlyService (Operation=stopSr)` to immediately hide
     *    `PGSWindow` ("导航到北京南站") and set `PGSWindow.enable=false`, then disable the 10 Voice/UI/Receiver/
     *    Accessibility components via `pm disable --user 0 <component>`. Keeping `PixieService` enabled lets
     *    Qiyuan Cube (`OemVoicePgsGuard`) automatically re-send `PixieService (operation=GONE)` after every cold
     *    reboot (when `AutoFlyApp` re-initializes `PGSWindow.enable=true` in memory) without any manual toggle.
     */
    val FACTORY_VOICE_PERSISTENT_PACKAGES: Set<String> = setOf(
        "com.iflytek.autofly.voicecoreservice",
        "com.incall.apps.aiservice"
    )

    const val FACTORY_VOICE_ACCESSIBILITY_COMPONENT =
        "com.iflytek.autofly.voicecoreservice/com.iflytek.autofly.access.service.AccessibilityServices"

    private const val IFLYTEK_PIXIE_SERVICE_COMPONENT =
        "com.iflytek.autofly.voicecoreservice/com.iflytek.autofly.elf.PixieService"

    private const val IFLYTEK_AUTOFLY_SERVICE_COMPONENT =
        "com.iflytek.autofly.voicecoreservice/com.iflytek.autofly.AutoFlyService"

    /** Verified Settings.System keys in IflytekSpeechClient (GlobalSettingUtil / SystemSettingsContentObserver). */
    val FACTORY_VOICE_SYSTEM_SETTINGS: List<Pair<String, String>> = listOf(
        "com.iflytek.autofly.mvwtips.switch" to "左上角语音引导提示 (mvwtips)",
        "com.iflytek.autofly.sr.pgs.enable" to "左上角实时语点悬浮条 (pgs)",
        "com.iflytek.autofly.IFLY_SPEECH_WAKE" to "原车语音唤醒",
        "com.iflytek.autofly.ONESHOT" to "免唤醒直说 (ONESHOT)",
        "com.iflytek.autofly.ONESHOT_MAIN" to "主驾免唤醒直说 (ONESHOT_MAIN)",
        "com.iflytek.autofly.state_xinghuo_freechat" to "星火自由对话",
        "com.iflytek.autofly.ifly_globalcommand" to "原车全局免唤醒指令",
        "com.iflytek.autofly.accessibility.talk.mvw" to "语点无障碍唤醒监听",
        "com.iflytek.autofly.accessibility.talk.sr" to "语点无障碍识别监听"
    )

    /**
     * Non-provider Voice/UI/Receiver/Accessibility components of `com.iflytek.autofly.voicecoreservice`.
     * Disabling these 10 components (while keeping package, `Speakerprovider`, `TtsTextProvider`, and
     * `PixieService` enabled) stops all voice wake/UI/broadcast triggers with ZERO persistent crash-loop
     * and ZERO `TestFile` uninstall hang, while allowing Qiyuan Cube (`OemVoicePgsGuard`) to automatically
     * invoke `PixieService (operation=GONE)` after cold reboots to suppress `PGSWindow.enable`.
     */
    internal val IFLYTEK_SPEECH_UI_COMPONENTS: List<String> = listOf(
        "com.iflytek.autofly.voicecoreservice/com.iflytek.autofly.elf.PixieUpdateService",
        "com.iflytek.autofly.voicecoreservice/com.iflytek.autofly.elf.PixieBroadcastReceiver",
        IFLYTEK_AUTOFLY_SERVICE_COMPONENT,
        "com.iflytek.autofly.voicecoreservice/com.iflytek.autofly.StartSpeechClientService",
        "com.iflytek.autofly.voicecoreservice/com.iflytek.autofly.flyadapter.StartUpService",
        "com.iflytek.autofly.voicecoreservice/com.iflytek.autofly.ui.TipsFloatActivity",
        "com.iflytek.autofly.voicecoreservice/com.iflytek.autofly.ui.IChatFloatActivity",
        "com.iflytek.autofly.voicecoreservice/com.iflytek.autofly.ui.HelpFloatActivity",
        "com.iflytek.autofly.voicecoreservice/com.iflytek.autofly.ui.CommonRemindFloatActivity",
        FACTORY_VOICE_ACCESSIBILITY_COMPONENT
    )

    /** Non-provider components of persistent `com.incall.apps.aiservice` (safe component-level disable). */
    internal val INCALL_AISERVICE_COMPONENTS: List<String> = listOf(
        "com.incall.apps.aiservice/com.incall.apps.aiservice.AIService",
        "com.incall.apps.aiservice/com.incall.apps.aiscene.service.IflytekSemanticService",
        "com.incall.apps.aiservice/com.incall.apps.aiscene.receiver.BootReceiver"
    )

    // Permission Spec IDs
    const val ID_ACCESSIBILITY = "accessibility"
    const val ID_BATTERY_WHITELIST = "battery_whitelist"
    const val ID_READ_LOGS = "read_logs"
    const val ID_SYSTEM_ALERT_WINDOW = "system_alert_window"
    const val ID_WRITE_SECURE_SETTINGS = "write_secure_settings"
    const val ID_RECORD_AUDIO = "record_audio"
    const val ID_STORAGE = "storage"
    const val ID_NOTIFICATION_LISTENER = "notification_listener"
    const val ID_WRITE_SETTINGS = "write_settings"
    const val ID_USAGE_STATS = "usage_stats"
    const val ID_DUMP = "dump"
    const val ID_LOCATION = "location"
    const val ID_REQUEST_INSTALL_PACKAGES = "request_install_packages"

    val TOOLBOX_ESSENTIAL_IDS: Set<String> = linkedSetOf(
        ID_ACCESSIBILITY,
        ID_BATTERY_WHITELIST
    )

    val CATOOL_RECOMMENDED_IDS: Set<String> = linkedSetOf(
        ID_ACCESSIBILITY,
        ID_BATTERY_WHITELIST,
        ID_READ_LOGS,
        ID_SYSTEM_ALERT_WINDOW,
        ID_WRITE_SECURE_SETTINGS,
        ID_RECORD_AUDIO,
        ID_STORAGE,
        ID_NOTIFICATION_LISTENER,
        ID_REQUEST_INSTALL_PACKAGES
    )

    /**
     * Complete set of all permissions declared by 启源魔方 (com.qiyuanq05.cube),
     * including core guard, broadcast linkage, floating alerts, audio, storage, usage stats, dump, location & media listener.
     */
    val CUBE_ALL_DECLARED_IDS: Set<String> = linkedSetOf(
        ID_ACCESSIBILITY,
        ID_BATTERY_WHITELIST,
        ID_READ_LOGS,
        ID_SYSTEM_ALERT_WINDOW,
        ID_WRITE_SECURE_SETTINGS,
        ID_RECORD_AUDIO,
        ID_STORAGE,
        ID_NOTIFICATION_LISTENER,
        ID_WRITE_SETTINGS,
        ID_USAGE_STATS,
        ID_DUMP,
        ID_LOCATION,
        ID_REQUEST_INSTALL_PACKAGES
    )

    val QIYUAN_BROADCAST_FULL_IDS: Set<String> = linkedSetOf(
        ID_READ_LOGS,
        ID_ACCESSIBILITY,
        ID_BATTERY_WHITELIST,
        ID_SYSTEM_ALERT_WINDOW,
        ID_WRITE_SECURE_SETTINGS,
        ID_RECORD_AUDIO,
        ID_STORAGE,
        ID_NOTIFICATION_LISTENER,
        ID_WRITE_SETTINGS,
        ID_USAGE_STATS,
        ID_REQUEST_INSTALL_PACKAGES
    )

    val ALL_SPECS: List<CarPermissionSpec> = listOf(
        CarPermissionSpec(
            id = ID_ACCESSIBILITY,
            title = "无障碍服务（增量开启）",
            shortTag = "ACCESSIBILITY",
            description = "DeepSeek AI 语音键接管与第三方App控车、Renaco 音效自动守护（自动保留原已开服务）",
            group = PermissionGroup.TOOLBOX_CORE,
            requiresComponentInput = true
        ),
        CarPermissionSpec(
            id = ID_BATTERY_WHITELIST,
            title = "电池优化白名单",
            shortTag = "DOZE_WHITELIST",
            description = "允许长期后台保活、休眠唤醒与开机自启不被车机查杀",
            group = PermissionGroup.TOOLBOX_CORE
        ),
        CarPermissionSpec(
            id = ID_READ_LOGS,
            title = "读取系统日志（核心联动）",
            shortTag = "READ_LOGS",
            description = "实时监听车机 logcat 事件（车门开合报警、挡位、按键映射、播报触发）",
            group = PermissionGroup.BROADCAST_LINKAGE
        ),
        CarPermissionSpec(
            id = ID_SYSTEM_ALERT_WINDOW,
            title = "悬浮窗 / 上层显示",
            shortTag = "ALERT_WINDOW",
            description = "ACC/L2 边缘光圈氛围灯、开门预警与悬浮状态显示（魔方必选）",
            group = PermissionGroup.BROADCAST_LINKAGE
        ),
        CarPermissionSpec(
            id = ID_WRITE_SECURE_SETTINGS,
            title = "写入安全设置",
            shortTag = "WRITE_SECURE",
            description = "Tasker 自动化、自维护无障碍与车机底层设置切换",
            group = PermissionGroup.BROADCAST_LINKAGE
        ),
        CarPermissionSpec(
            id = ID_RECORD_AUDIO,
            title = "音频采集 / 麦克风",
            shortTag = "RECORD_AUDIO",
            description = "音乐律动频谱采集（Visualizer）与车外喊话/语音触发",
            group = PermissionGroup.BROADCAST_LINKAGE
        ),
        CarPermissionSpec(
            id = ID_STORAGE,
            title = "存储读写权限",
            shortTag = "STORAGE",
            description = "加载自定义开门报警音频、音效包与本地配置文件读写",
            group = PermissionGroup.BROADCAST_LINKAGE
        ),
        CarPermissionSpec(
            id = ID_NOTIFICATION_LISTENER,
            title = "通知使用权（自动识别）",
            shortTag = "NOTIF_LISTENER",
            description = "读取车机媒体/导航通知用于灵动岛与联动播报（自动查找服务组件）",
            group = PermissionGroup.BROADCAST_LINKAGE
        ),
        CarPermissionSpec(
            id = ID_WRITE_SETTINGS,
            title = "修改系统设置",
            shortTag = "WRITE_SETTINGS",
            description = "允许自动调节车机亮度、音量等系统参数",
            group = PermissionGroup.ADVANCED
        ),
        CarPermissionSpec(
            id = ID_USAGE_STATS,
            title = "应用使用情况",
            shortTag = "USAGE_STATS",
            description = "感知当前前台应用，按场景切换按键映射与播报规则",
            group = PermissionGroup.ADVANCED
        ),
        CarPermissionSpec(
            id = ID_DUMP,
            title = "系统状态转储",
            shortTag = "DUMP",
            description = "允许读取 dumpsys 窗口/音频状态辅助场景判断",
            group = PermissionGroup.ADVANCED
        ),
        CarPermissionSpec(
            id = ID_LOCATION,
            title = "精准与粗略定位",
            shortTag = "LOCATION",
            description = "支持基于车速、位置围栏的智能播报与自动化触发",
            group = PermissionGroup.ADVANCED
        ),
        CarPermissionSpec(
            id = ID_REQUEST_INSTALL_PACKAGES,
            title = "允许安装未知来源应用",
            shortTag = "INSTALL_APK",
            description = "允许启源魔方无线接收 APK 后直接弹出系统「安装/取消」窗口",
            group = PermissionGroup.ADVANCED
        )
    )

    val PRESET_TARGETS: List<PresetTargetApp> = listOf(
        PresetTargetApp(
            id = "catool_toolbox",
            label = "启源魔方 (com.qiyuanq05.cube)",
            packageName = DEFAULT_CATOOL_PACKAGE,
            accessibilityComponent = DEFAULT_CATOOL_ACCESSIBILITY,
            notificationComponent = DEFAULT_CATOOL_NOTIFICATION,
            defaultSelectedIds = CATOOL_RECOMMENDED_IDS
        ),
        PresetTargetApp(
            id = "catool_broadcast",
            label = "启源播报 (魔方全套)",
            packageName = DEFAULT_CATOOL_PACKAGE,
            accessibilityComponent = DEFAULT_CATOOL_ACCESSIBILITY,
            notificationComponent = DEFAULT_CATOOL_NOTIFICATION,
            defaultSelectedIds = QIYUAN_BROADCAST_FULL_IDS
        )
    )

    private val PACKAGE_REGEX = Regex("""^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z0-9_]+)+$""")
    private val COMPONENT_REGEX = Regex("""^[a-zA-Z][a-zA-Z0-9_.]*/[a-zA-Z0-9_.$]+$""")

    fun isValidPackageName(pkg: String): Boolean = PACKAGE_REGEX.matches(pkg.trim())

    fun isValidComponentName(component: String): Boolean = COMPONENT_REGEX.matches(component.trim())

    /**
     * Safely merges [entryToAdd] into a colon-separated Android secure setting string
     * (e.g. `enabled_accessibility_services` or `enabled_notification_listeners`),
     * handling `"null"`, empty strings, duplicates, and whitespace without losing existing entries.
     */
    fun mergeColonSeparatedSetting(currentRaw: String?, entryToAdd: String): String {
        val cleanedEntry = entryToAdd.trim()
        val entries = linkedSetOf<String>()
        val seenCanonical = hashSetOf<String>()
        val raw = currentRaw?.trim().orEmpty()
        if (raw.isNotEmpty() && !raw.equals("null", ignoreCase = true)) {
            // Split on colons AND newlines so Q05 `settings get` prefixes like "verify success!\n"
            // are stripped cleanly instead of polluting enabled_accessibility_services.
            raw.split(Regex("[:\\r\\n]+"))
                .map { it.trim() }
                .filter { isValidComponentName(it) }
                .forEach { token ->
                    val canonical = canonicalizeComponent(token)
                    if (seenCanonical.add(canonical)) {
                        entries.add(token)
                    }
                }
        }
        if (cleanedEntry.isNotEmpty() && isValidComponentName(cleanedEntry)) {
            val canonicalNew = canonicalizeComponent(cleanedEntry)
            if (seenCanonical.add(canonicalNew)) {
                entries.add(cleanedEntry)
            }
        }
        return entries.joinToString(":")
    }

    /**
     * Incrementally removes a single component from a colon-separated setting while normalizing
     * shorthand/full forms and stripping noisy OEM shell prefixes (`verify success!`).
     */
    fun removeColonSeparatedSetting(currentRaw: String?, targetComponent: String): String {
        val targetCanonical = canonicalizeComponent(targetComponent.trim())
        val raw = currentRaw?.trim().orEmpty()
        if (raw.isEmpty() || raw.equals("null", ignoreCase = true)) return ""
        val entries = mutableListOf<String>()
        val seenCanonical = LinkedHashSet<String>()
        raw.split(Regex("[:\\r\\n]+"))
            .map { it.trim() }
            .filter { isValidComponentName(it) }
            .forEach { token ->
                val canonical = canonicalizeComponent(token)
                if (canonical != targetCanonical && seenCanonical.add(canonical)) {
                    entries.add(token)
                }
            }
        return entries.joinToString(":")
    }

    /**
     * Normalizes `pkg/.Service` and `pkg/pkg.Service` to the same canonical key for deduplication.
     */
    internal fun canonicalizeComponent(component: String): String {
        val trimmed = component.trim()
        val slash = trimmed.indexOf('/')
        if (slash <= 0 || slash >= trimmed.lastIndex) return trimmed
        val pkg = trimmed.substring(0, slash)
        val cls = trimmed.substring(slash + 1)
        val fullCls = if (cls.startsWith(".")) "$pkg$cls" else cls
        return "$pkg/$fullCls"
    }

    /**
     * Extracts a `packageName/ClassName` service component matching [packageName] from
     * `cmd package query-services` or `dumpsys package` output.
     */
    fun extractServiceComponentFromOutput(output: String, packageName: String): String? {
        val escapedPkg = Regex.escape(packageName)
        val directPattern = Regex("""\b($escapedPkg/[A-Za-z0-9_.$]+)\b""")
        output.lineSequence().forEach { line ->
            val match = directPattern.find(line)
            if (match != null) {
                val candidate = match.groupValues[1]
                if (isValidComponentName(candidate)) return candidate
            }
        }
        return null
    }

    /**
     * Builds copyable / editable `adb shell` preview commands for the selected permissions.
     * Note: Actual execution of Accessibility / Notification Listener performs live incremental merge!
     */
    fun buildPreviewCommands(
        packageName: String,
        selectedIds: Set<String>,
        accessibilityComponent: String = "",
        notificationComponent: String = ""
    ): String {
        val pkg = packageName.trim()
        if (!isValidPackageName(pkg)) {
            return "# 请先填写合法 Android 包名（例如 com.qiyuanq05.cube）"
        }
        val lines = mutableListOf<String>()
        ALL_SPECS.filter { it.id in selectedIds }.forEach { spec ->
            when (spec.id) {
                ID_ACCESSIBILITY -> {
                    val comp = resolveKnownAccessibilityComponent(pkg, accessibilityComponent)
                    if (comp.isNotEmpty()) {
                        lines.add("# 增量开启无障碍（建议直接点「一键执行已选授权」避免覆盖车机原有服务）")
                        lines.add("adb shell settings put secure enabled_accessibility_services $comp")
                        lines.add("adb shell settings put secure accessibility_enabled 1")
                    } else {
                        lines.add("# 无障碍服务：直接点「一键执行已选授权」将自动识别 $pkg 的服务组件并增量开启")
                    }
                }
                ID_BATTERY_WHITELIST -> lines.add("adb shell dumpsys deviceidle whitelist +$pkg")
                ID_READ_LOGS -> lines.add("adb shell pm grant $pkg android.permission.READ_LOGS")
                ID_SYSTEM_ALERT_WINDOW -> lines.add("adb shell appops set $pkg SYSTEM_ALERT_WINDOW allow")
                ID_WRITE_SECURE_SETTINGS -> lines.add("adb shell pm grant $pkg android.permission.WRITE_SECURE_SETTINGS")
                ID_RECORD_AUDIO -> lines.add("adb shell pm grant $pkg android.permission.RECORD_AUDIO")
                ID_STORAGE -> {
                    lines.add("adb shell pm grant $pkg android.permission.READ_EXTERNAL_STORAGE")
                    lines.add("adb shell pm grant $pkg android.permission.WRITE_EXTERNAL_STORAGE")
                }
                ID_NOTIFICATION_LISTENER -> {
                    val comp = resolveKnownNotificationComponent(pkg, notificationComponent)
                    if (comp.isNotEmpty() && isValidComponentName(comp)) {
                        lines.add("adb shell cmd notification allow_listener $comp")
                    } else {
                        lines.add("# 通知使用权：直接点「一键执行已选授权」将自动识别 $pkg 的通知监听服务")
                    }
                }
                ID_WRITE_SETTINGS -> lines.add("adb shell appops set $pkg WRITE_SETTINGS allow")
                ID_USAGE_STATS -> lines.add("adb shell appops set $pkg GET_USAGE_STATS allow")
                ID_DUMP -> lines.add("adb shell pm grant $pkg android.permission.DUMP")
                ID_LOCATION -> {
                    lines.add("adb shell pm grant $pkg android.permission.ACCESS_FINE_LOCATION")
                    lines.add("adb shell pm grant $pkg android.permission.ACCESS_COARSE_LOCATION")
                }
                ID_REQUEST_INSTALL_PACKAGES -> {
                    lines.add("adb shell appops set $pkg REQUEST_INSTALL_PACKAGES allow")
                }
            }
        }
        return lines.joinToString("\n")
    }

    /**
     * Executes all selected permission grants sequentially on the connected [AdbClient],
     * streaming each result via [onStepResult].
     */
    fun executeSelectedGrants(
        client: AdbClient,
        packageName: String,
        selectedIds: Set<String>,
        accessibilityComponent: String = "",
        notificationComponent: String = "",
        onStepResult: (CommandExecutionItem) -> Unit = {}
    ): List<CommandExecutionItem> {
        val pkg = packageName.trim()
        if (!isValidPackageName(pkg)) {
            val err = CommandExecutionItem(
                command = "校验包名: $pkg",
                output = "包名格式无效（Android 包名至少包含两段，如 com.qiyuanq05.cube）",
                isError = true,
                durationMs = 1L
            )
            onStepResult(err)
            return listOf(err)
        }

        val results = mutableListOf<CommandExecutionItem>()
        fun record(item: CommandExecutionItem) {
            results.add(item)
            onStepResult(item)
        }

        val ordered = ALL_SPECS.filter { it.id in selectedIds }
        for (spec in ordered) {
            when (spec.id) {
                ID_ACCESSIBILITY -> {
                    record(grantAccessibilityIncremental(client, pkg, accessibilityComponent))
                }
                ID_BATTERY_WHITELIST -> {
                    record(
                        runSingleShell(
                            client = client,
                            displayCmd = "[保活白名单] dumpsys deviceidle whitelist +$pkg",
                            shellCmd = "dumpsys deviceidle whitelist +$pkg",
                            successFallback = "已加入电池优化白名单"
                        )
                    )
                }
                ID_READ_LOGS -> {
                    record(grantPmPermission(client, pkg, "android.permission.READ_LOGS", "读取系统日志"))
                }
                ID_SYSTEM_ALERT_WINDOW -> {
                    record(
                        runSingleShell(
                            client = client,
                            displayCmd = "[悬浮窗] appops set $pkg SYSTEM_ALERT_WINDOW allow",
                            shellCmd = "appops set $pkg SYSTEM_ALERT_WINDOW allow",
                            successFallback = "已允许悬浮窗 / 上层显示"
                        )
                    )
                }
                ID_WRITE_SECURE_SETTINGS -> {
                    record(grantPmPermission(client, pkg, "android.permission.WRITE_SECURE_SETTINGS", "写入安全设置"))
                }
                ID_RECORD_AUDIO -> {
                    record(grantPmPermission(client, pkg, "android.permission.RECORD_AUDIO", "音频采集/麦克风"))
                }
                ID_STORAGE -> {
                    record(grantPmPermission(client, pkg, "android.permission.READ_EXTERNAL_STORAGE", "读取存储"))
                    record(grantPmPermission(client, pkg, "android.permission.WRITE_EXTERNAL_STORAGE", "写入存储"))
                }
                ID_NOTIFICATION_LISTENER -> {
                    record(grantNotificationListenerIncremental(client, pkg, notificationComponent))
                }
                ID_WRITE_SETTINGS -> {
                    record(
                        runSingleShell(
                            client = client,
                            displayCmd = "[修改系统设置] appops set $pkg WRITE_SETTINGS allow",
                            shellCmd = "appops set $pkg WRITE_SETTINGS allow",
                            successFallback = "已允许修改系统设置"
                        )
                    )
                }
                ID_USAGE_STATS -> {
                    record(
                        runSingleShell(
                            client = client,
                            displayCmd = "[应用使用情况] appops set $pkg GET_USAGE_STATS allow",
                            shellCmd = "appops set $pkg GET_USAGE_STATS allow",
                            successFallback = "已允许查看应用使用情况"
                        )
                    )
                }
                ID_DUMP -> {
                    record(grantPmPermission(client, pkg, "android.permission.DUMP", "系统状态转储"))
                }
                ID_LOCATION -> {
                    record(grantPmPermission(client, pkg, "android.permission.ACCESS_FINE_LOCATION", "精准定位"))
                    record(grantPmPermission(client, pkg, "android.permission.ACCESS_COARSE_LOCATION", "粗略定位"))
                }
                ID_REQUEST_INSTALL_PACKAGES -> {
                    record(
                        runSingleShell(
                            client = client,
                            displayCmd = "[允许安装未知应用] appops set $pkg REQUEST_INSTALL_PACKAGES allow",
                            shellCmd = "appops set --user 0 $pkg REQUEST_INSTALL_PACKAGES allow 2>/dev/null || appops set $pkg REQUEST_INSTALL_PACKAGES allow",
                            successFallback = "已允许安装未知来源应用（支持直接调起系统安装窗口）"
                        )
                    )
                }
            }
        }
        // Restart Qiyuan Cube once when READ_LOGS is freshly granted so Android attaches gid=log (1007) immediately
        if (ID_READ_LOGS in selectedIds && pkg == DEFAULT_CATOOL_PACKAGE) {
            val readLogsOk = results.any { it.command.contains("READ_LOGS") && !it.isError }
            if (readLogsOk) {
                record(
                    runSingleShell(
                        client = client,
                        displayCmd = "[生效重启] 重启启源魔方使全车日志权限立即生效",
                        shellCmd = "am force-stop $pkg; sleep 1; am start -n $pkg/.MainActivity >/dev/null 2>&1 || true",
                        successFallback = "已自动重启启源魔方，全车跨进程日志采集已立即生效"
                    )
                )
            }
        }
        return results
    }

    /**
     * One-tap disable or restore Q05 factory voice assistant components & top-left floating guide tips.
     *
     * Verified Q05 root-cause fixes:
     * 1. `com.iflytek.autofly.voicecoreservice` & `com.incall.apps.aiservice` declare `android:persistent="true"`:
     *    - Whole-package `pm disable-user --user 0` breaks `Speakerprovider` while AMS infinitely respawns them
     *      (filling `/data` with 360+ MTK AEE crash dumps!).
     *    - `pm uninstall -k --user 0` hangs for 11+ seconds on OEM Q05's `TestFile` uninstall whitelist!
     * 2. `GuideManger` posts rotating top-left text ("导航到北京南站" / "你可以说：原车语音你好") via
     *    `PGSManager.sendTxt(1, text)`, which bypasses `sr.pgs.enable` and renders into `PGSWindow` unless
     *    `PixieService` receives `operation=GONE` (`BusinessProcessor.setPGSEnable(false)` + `PGSWindow.clearText(0)`).
     *    We keep `PixieService` enabled (while disabling the other 10 Voice/UI/Receiver components) so Qiyuan Cube's
     *    `OemVoicePgsGuard` can automatically re-send `operation=GONE` after every cold boot & Launcher return!
     */
    fun setFactoryVoiceDisabled(
        client: AdbClient,
        disable: Boolean,
        onStepResult: (CommandExecutionItem) -> Unit = {}
    ): List<CommandExecutionItem> {
        val results = mutableListOf<CommandExecutionItem>()
        fun record(item: CommandExecutionItem) {
            results.add(item)
            onStepResult(item)
        }

        // 1. Toggle all 9 verified Iflytek system voice / guide-tip / wake / accessibility switches
        val targetVal = if (disable) 0 else 1
        val settingsShell = FACTORY_VOICE_SYSTEM_SETTINGS.joinToString("; ") { (key, _) ->
            "settings put system $key $targetVal"
        }
        record(
            runSingleShell(
                client = client,
                displayCmd = if (disable) "[关闭原车语音与左上角引导开关] ${FACTORY_VOICE_SYSTEM_SETTINGS.size}项系统开关置 0"
                else "[恢复原车语音与左上角引导开关] ${FACTORY_VOICE_SYSTEM_SETTINGS.size}项系统开关置 1",
                shellCmd = settingsShell,
                successFallback = if (disable) {
                    "已关闭原车语音唤醒、免唤醒直说、PGS/mvwtips 提示及无障碍自拉起开关"
                } else {
                    "已恢复原车语音唤醒与引导提示系统开关"
                }
            )
        )

        // 2. Incrementally detach/re-attach Iflytek voice AccessibilityService (preserving HardKeyService & com.qiyuanq05.cube)
        record(updateVoiceAccessibilityEntry(client, remove = disable))

        // 3. Query installed packages strictly by `package:` prefix (never polluted by shell banners)
        val activeRaw = runCatching { client.execShell("pm list packages", timeoutMs = 15_000) }.getOrDefault("")
        val allWithUninstalledRaw = runCatching { client.execShell("pm list packages -u", timeoutMs = 15_000) }.getOrDefault("")
        val activeSet = parsePmPackageList(activeRaw)
        val allKnownSet = parsePmPackageList(allWithUninstalledRaw)

        var matched = 0
        for ((pkg, label) in FACTORY_VOICE_PACKAGES) {
            val existsOnDevice = (allKnownSet.isEmpty() && activeSet.isEmpty()) || pkg in allKnownSet || pkg in activeSet
            if (!existsOnDevice) continue
            matched++
            val isPersistent = pkg in FACTORY_VOICE_PERSISTENT_PACKAGES
            if (disable) {
                if (isPersistent) {
                    record(disablePersistentVoicePackage(client, pkg, label))
                } else {
                    record(
                        runSingleShell(
                            client = client,
                            displayCmd = "[禁用原车语音] $label ($pkg)",
                            shellCmd = "pm disable-user --user 0 $pkg && am force-stop $pkg",
                            successFallback = "已禁用并停止 $label"
                        )
                    )
                }
            } else {
                val restoreExtra = when (pkg) {
                    "com.iflytek.autofly.voicecoreservice" ->
                        "; sleep 1; (am start-foreground-service -a com.iflytek.autofly.pixie -n $IFLYTEK_PIXIE_SERVICE_COMPONENT --es operation VISIBLE >/dev/null 2>&1 " +
                            "|| am startservice -a com.iflytek.autofly.pixie -n $IFLYTEK_PIXIE_SERVICE_COMPONENT --es operation VISIBLE >/dev/null 2>&1 || true)"
                    else -> ""
                }
                record(
                    runSingleShell(
                        client = client,
                        displayCmd = "[恢复原车语音] $label ($pkg)",
                        shellCmd = "cmd package install-existing --user 0 $pkg >/dev/null 2>&1 || true; " +
                            "pm enable --user 0 $pkg >/dev/null 2>&1 || pm enable $pkg >/dev/null 2>&1 || true$restoreExtra",
                        successFallback = "已恢复启用 $label"
                    )
                )
            }
        }

        // 4. Sync SystemUI status-bar voice icon visibility
        val showIconBool = if (disable) "false" else "true"
        record(
            runSingleShell(
                client = client,
                displayCmd = if (disable) "[清除顶栏残留语音图标] SystemUIActionShowVoice=false"
                else "[恢复顶栏语音图标] SystemUIActionShowVoice=true",
                shellCmd = "am startservice -n com.android.systemui/.SystemUIService -a SystemUIActionShowVoice " +
                    "--ez SystemUIKeyShowOtherIcon $showIconBool --es SystemUIKeyPackageName com.iflytek.autofly.voicecoreservice >/dev/null 2>&1 || true",
                successFallback = if (disable) "已通知系统状态栏隐藏残留语音图标" else "已通知系统状态栏恢复语音图标"
            )
        )

        if (matched == 0) {
            record(
                CommandExecutionItem(
                    command = if (disable) "[禁用原车语音]" else "[恢复原车语音]",
                    output = "未在当前车机检测到原车语音相关组件包",
                    isError = false,
                    durationMs = 1L
                )
            )
        }
        return results
    }

    /**
     * Safely silences persistent Q05 voice packages WITHOUT triggering:
     * - `pm uninstall` hang on OEM's `TestFile` uninstall whitelist, OR
     * - `pm disable-user` whole-package persistent crash-loop (`Speakerprovider` Unknown URI -> `/data` full).
     */
    /**
     * 安全静音持久语音包（Android 9 非 root 约束下的正确做法）。
     *
     * 关键事实（AOSP 9 PackageManagerService.setEnabledSetting）：
     * - Shell 只能整包切换 ENABLED / DISABLED_USER / DEFAULT，且仅限非 testOnly 包；
     *   任何组件级 `pm disable / disable-user / enable <pkg>/<comp>` 都会抛
     *   `SecurityException: Shell cannot change component state for ...`，之前那套"组件级停用"在真机上必定失败。
     * - 整包 `pm disable-user` 持久包会让 AMS 继续拉起 persistent 进程而 Speakerprovider 不可用 → 崩溃循环。
     *
     * 因此：
     * 1) 持久语音包保持整包启用（防闪退），只做 `pm enable` 自愈旧版整包禁用；
     * 2) 真正的静音由 9 项 Settings.System 开关置 0 完成：
     *    `com.iflytek.autofly.sr.pgs.enable=0` 会让 PGSManager.sendTxt(1) 直接 return，左上角 PGS 文字不再产出；
     * 3) 绝不发送 `PixieService operation=GONE`：GONE 会把内存里的 PGSWindow.enable 置 false，
     *    VoiceCore 的 top_app_window_package 观察者切回桌面时看到 `!getPGSEnable()` 就会
     *    `forceShowPixieAvailable() -> operation=VISIBLE` 重新弹字，形成"点一次桌面板块闪一下"的循环；
     *    保持 enable=true，桌面切换分支不触发 forceShow，反而彻底不闪；
     * 4) 仅发送 `AutoFlyService stopSr` 中止正在进行的识别，并 `am force-stop` 清掉旧进程/旧窗口内存态
     *    （整包仍启用、Provider 完整，持久进程按需重启后 PGSWindow 默认 enable=true）。
     */
    private fun disablePersistentVoicePackage(
        client: AdbClient,
        pkg: String,
        label: String
    ): CommandExecutionItem {
        val start = System.currentTimeMillis()
        return try {
            val shell = buildString {
                append("pm enable --user 0 $pkg >/dev/null 2>&1 || pm enable $pkg >/dev/null 2>&1 || true; ")
                if (pkg == "com.iflytek.autofly.voicecoreservice") {
                    append("(am start-foreground-service -a com.iflytek.autofly.VoiceKey -n $IFLYTEK_AUTOFLY_SERVICE_COMPONENT --es Operation stopSr >/dev/null 2>&1 ")
                    append("|| am startservice -a com.iflytek.autofly.VoiceKey -n $IFLYTEK_AUTOFLY_SERVICE_COMPONENT --es Operation stopSr >/dev/null 2>&1 || true); ")
                    append("sleep 1; ")
                }
                append("am force-stop $pkg >/dev/null 2>&1 || true")
            }
            val out = client.execShell(shell, timeoutMs = 15_000).trim()
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            val securityErr = out.contains("SecurityException", ignoreCase = true)
            CommandExecutionItem(
                command = "[安全静音] $label ($pkg)",
                output = if (securityErr) {
                    "静音命令返回异常：\n$out"
                } else {
                    "已静音 $label：系统语音/唤醒/引导/PGS 开关置 0 + 停止识别并清理旧进程；" +
                        "保持整包启用防闪退，PGSWindow 保持启用状态（不再触发桌面切换强制弹字）"
                },
                isError = securityErr,
                durationMs = elapsed
            )
        } catch (e: Exception) {
            CommandExecutionItem(
                command = "[安全静音] $label ($pkg)",
                output = e.message ?: "静音失败",
                isError = true,
                durationMs = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            )
        }
    }

    private fun updateVoiceAccessibilityEntry(client: AdbClient, remove: Boolean): CommandExecutionItem {
        val start = System.currentTimeMillis()
        val title = if (remove) "[解绑原车语音无障碍] 保留车机其他无障碍服务" else "[恢复原车语音无障碍] 增量写回"
        return try {
            val currentRaw = client.execShell("settings get secure enabled_accessibility_services", timeoutMs = 10_000).trim()
            val updated = if (remove) {
                removeColonSeparatedSetting(currentRaw, FACTORY_VOICE_ACCESSIBILITY_COMPONENT)
            } else {
                mergeColonSeparatedSetting(currentRaw, FACTORY_VOICE_ACCESSIBILITY_COMPONENT)
            }
            val safeVal = updated.replace("'", "")
            val putCmd = if (safeVal.isEmpty()) {
                "settings delete secure enabled_accessibility_services"
            } else {
                "settings put secure enabled_accessibility_services '$safeVal'"
            }
            client.execShell(putCmd, timeoutMs = 10_000)
            CommandExecutionItem(
                command = title,
                output = if (remove) "已从无障碍服务列表移除原车汽车语点（已完整保留 HardKeyService 与启源魔方）"
                else "已恢复汽车语点无障碍服务条目",
                isError = false,
                durationMs = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            )
        } catch (e: Exception) {
            CommandExecutionItem(
                command = title,
                output = e.message ?: "无障碍条目更新失败",
                isError = true,
                durationMs = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            )
        }
    }

    fun inspectFactoryVoiceStatus(client: AdbClient): CommandExecutionItem {
        val start = System.currentTimeMillis()
        return try {
            val allRaw = client.execShell("pm list packages", timeoutMs = 12_000)
            val allWithUninstalledRaw = runCatching { client.execShell("pm list packages -u", timeoutMs = 12_000) }.getOrDefault(allRaw)
            val disRaw = client.execShell("pm list packages -d", timeoutMs = 12_000)
            val voicePid = runCatching {
                client.execShell("pidof com.iflytek.autofly.voicecoreservice 2>/dev/null || true", timeoutMs = 8_000).trim()
            }.getOrDefault("")
            val voiceDisComps = runCatching {
                client.execShell(
                    "dumpsys package com.iflytek.autofly.voicecoreservice | grep -A 15 'disabledComponents:' | head -n 16",
                    timeoutMs = 10_000
                )
            }.getOrDefault("")
            val aiDisComps = runCatching {
                client.execShell(
                    "dumpsys package com.incall.apps.aiservice | grep -A 8 'disabledComponents:' | head -n 9",
                    timeoutMs = 10_000
                )
            }.getOrDefault("")
            val mvwTips = runCatching { client.execShell("settings get system com.iflytek.autofly.mvwtips.switch", timeoutMs = 8_000).trim() }.getOrDefault("?")
            val pgs = runCatching { client.execShell("settings get system com.iflytek.autofly.sr.pgs.enable", timeoutMs = 8_000).trim() }.getOrDefault("?")
            val wake = runCatching { client.execShell("settings get system com.iflytek.autofly.IFLY_SPEECH_WAKE", timeoutMs = 8_000).trim() }.getOrDefault("?")
            val a11yRaw = runCatching { client.execShell("settings get secure enabled_accessibility_services", timeoutMs = 8_000).trim() }.getOrDefault("")

            val activePkgs = parsePmPackageList(allRaw)
            val allPkgs = parsePmPackageList(allWithUninstalledRaw)
            val disPkgs = parsePmPackageList(disRaw)
            val pixieReceiverLocked = voiceDisComps.contains("PixieBroadcastReceiver", ignoreCase = true)
            val pixieServiceDisabled = voiceDisComps.contains("PixieService", ignoreCase = true)
            val autoFlyLocked = voiceDisComps.contains("AutoFlyService", ignoreCase = true)
            val aiServiceLocked = aiDisComps.contains("AIService", ignoreCase = true)

            val voiceSettingsOff = mvwTips.trim() == "0" && pgs.trim() == "0" && wake.trim() == "0"
            val lines = mutableListOf<String>()
            FACTORY_VOICE_PACKAGES.forEach { (pkg, label) ->
                val st = when {
                    pkg !in allPkgs && pkg !in activePkgs -> "未安装"
                    pkg !in activePkgs && pkg in allPkgs -> "已用户态停用（点击「恢复」可还原）"
                    pkg in disPkgs && pkg in FACTORY_VOICE_PERSISTENT_PACKAGES ->
                        "【高危】处于旧版整包禁用状态，持久进程可能反复崩溃写满存储！请立即点「一键禁用原车语音」自动修复（会重新启用整包）"
                    pkg == "com.iflytek.autofly.voicecoreservice" && voiceSettingsOff ->
                        "已安全静音（唤醒/引导/PGS 开关均已关闭，文字不再产出；整包保持启用防闪退）"
                    pkg == "com.incall.apps.aiservice" && voiceSettingsOff ->
                        "已静音（随系统开关关闭与无障碍解绑；整包保持启用防闪退）"
                    pkg == "com.changan.aiassist" && pkg in disPkgs ->
                        "已停用（顶栏语音图标已隐藏）"
                    else -> "运行/启用中"
                }
                lines.add("• $label ($pkg)：$st")
            }
            lines.add("• 悬浮引导开关 (mvwtips)：$mvwTips | 实时语点条 (pgs)：$pgs | 语音唤醒：$wake")
            lines.add("• 语音进程 PID：${voicePid.ifEmpty { "无" }}（整包保持启用防闪退；PGS 文字由 pgs=0 拦截）")
            val hasVoiceA11y = a11yRaw.contains("com.iflytek.autofly.voicecoreservice", ignoreCase = true)
            lines.add("• 汽车语点无障碍绑定：${if (hasVoiceA11y) "仍挂载（建议重新一键禁用）" else "已解绑"}")

            CommandExecutionItem(
                command = "[原车语音状态检查]",
                output = lines.joinToString("\n"),
                isError = false,
                durationMs = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            )
        } catch (e: Exception) {
            CommandExecutionItem(
                command = "[原车语音状态检查]",
                output = e.message ?: "状态查询失败",
                isError = true,
                durationMs = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            )
        }
    }

    /**
     * Concise popup checklist report for「原车语音助手管理 → 状态」:
     * each item shows a clear green check (OK = safely silenced & crash-free) or red cross (not OK).
     */
    fun inspectFactoryVoiceReport(client: AdbClient): StatusCheckReport {
        val allRaw = runCatching { client.execShell("pm list packages", timeoutMs = 12_000) }.getOrDefault("")
        val allWithUninstalledRaw = runCatching { client.execShell("pm list packages -u", timeoutMs = 12_000) }.getOrDefault(allRaw)
        val disRaw = runCatching { client.execShell("pm list packages -d", timeoutMs = 12_000) }.getOrDefault("")
        val voiceDisComps = runCatching {
            client.execShell(
                "dumpsys package com.iflytek.autofly.voicecoreservice | grep -A 15 'disabledComponents:' | head -n 16",
                timeoutMs = 10_000
            )
        }.getOrDefault("")
        val aiDisComps = runCatching {
            client.execShell(
                "dumpsys package com.incall.apps.aiservice | grep -A 8 'disabledComponents:' | head -n 9",
                timeoutMs = 10_000
            )
        }.getOrDefault("")
        val mvwTips = runCatching { client.execShell("settings get system com.iflytek.autofly.mvwtips.switch", timeoutMs = 8_000).trim() }.getOrDefault("?")
        val pgs = runCatching { client.execShell("settings get system com.iflytek.autofly.sr.pgs.enable", timeoutMs = 8_000).trim() }.getOrDefault("?")
        val wake = runCatching { client.execShell("settings get system com.iflytek.autofly.IFLY_SPEECH_WAKE", timeoutMs = 8_000).trim() }.getOrDefault("?")
        val a11yRaw = runCatching { client.execShell("settings get secure enabled_accessibility_services", timeoutMs = 8_000).trim() }.getOrDefault("")

        val activePkgs = parsePmPackageList(allRaw)
        val allPkgs = parsePmPackageList(allWithUninstalledRaw)
        val disPkgs = parsePmPackageList(disRaw)

        val voiceWholeDisabled = "com.iflytek.autofly.voicecoreservice" in disPkgs
        val aiWholeDisabled = "com.incall.apps.aiservice" in disPkgs
        val aiAssistPresent = "com.changan.aiassist" in allPkgs || "com.changan.aiassist" in activePkgs
        val aiAssistDisabled = !aiAssistPresent || "com.changan.aiassist" in disPkgs || "com.changan.aiassist" !in activePkgs
        val switchesOff = mvwTips.trim() == "0" && pgs.trim() == "0" && wake.trim() == "0"
        val a11yDetached = !a11yRaw.contains("com.iflytek.autofly.voicecoreservice", ignoreCase = true)

        val items = listOf(
            StatusCheckItem(
                title = "原车语音静音（持久包防闪退）",
                detail = when {
                    voiceWholeDisabled -> "处于旧版整包禁用（有闪退风险），请重跑一键禁用修复"
                    switchesOff -> "系统唤醒/PGS/引导开关均已置 0，整包保持启用不闪退"
                    else -> "原车语音仍在运行（开关未全部关闭）"
                },
                isOk = !voiceWholeDisabled && switchesOff
            ),
            StatusCheckItem(
                title = "桌面切换不再反复弹字",
                detail = if (!voiceWholeDisabled && switchesOff) {
                    "PGS 开关=0 且 PGSWindow 保持启用，桌面切页不会触发强制弹字"
                } else {
                    "请重跑一键禁用原车语音（勿整包禁用持久语音包）"
                },
                isOk = !voiceWholeDisabled && switchesOff
            ),
            StatusCheckItem(
                title = "顶栏智慧助手停用",
                detail = if (aiAssistDisabled) "已停用（无顶栏语音图标干扰）" else "智慧助手仍在运行",
                isOk = aiAssistDisabled
            ),
            StatusCheckItem(
                title = "语音桥接服务 (AIService) 静音",
                detail = when {
                    aiWholeDisabled -> "处于旧版整包禁用，请重跑一键禁用修复"
                    switchesOff -> "随系统开关关闭与无障碍解绑静音，整包保持启用防闪退"
                    else -> "桥接服务仍在运行"
                },
                isOk = !aiWholeDisabled && switchesOff
            ),
            StatusCheckItem(
                title = "语音唤醒与悬浮引导开关",
                detail = if (switchesOff) "唤醒、PGS、mvwtips 开关均已关闭" else "部分开关未关闭（唤醒=$wake / 引导=$mvwTips）",
                isOk = switchesOff
            ),
            StatusCheckItem(
                title = "原车语音无障碍解绑",
                detail = if (a11yDetached) "已从无障碍服务移除，不抢语音键" else "仍挂载在无障碍列表",
                isOk = a11yDetached
            )
        )
        val okCount = items.count { it.isOk }
        return StatusCheckReport(
            title = "原车语音助手状态检查",
            subtitle = if (okCount == items.size) {
                "全部 ${items.size} 项检测通过，原车语音已安全禁用"
            } else {
                "已通过 $okCount / ${items.size} 项（红色项可点「一键禁用原车语音」处理）"
            },
            items = items
        )
    }

    /**
     * One-tap disable or restore Q05 desktop "升级更新" / FOTA system updater (`com.incall.apps.softmanager`).
     * Verified `persistent=false` -> `pm disable-user --user 0` + `am force-stop` is 100% safe & reversible.
     */
    fun setSystemUpdateDisabled(
        client: AdbClient,
        disable: Boolean,
        onStepResult: (CommandExecutionItem) -> Unit = {}
    ): List<CommandExecutionItem> {
        val results = mutableListOf<CommandExecutionItem>()
        fun record(item: CommandExecutionItem) {
            results.add(item)
            onStepResult(item)
        }

        val activeRaw = runCatching { client.execShell("pm list packages", timeoutMs = 15_000) }.getOrDefault("")
        val allRaw = runCatching { client.execShell("pm list packages -u", timeoutMs = 15_000) }.getOrDefault(activeRaw)
        val activeSet = parsePmPackageList(activeRaw)
        val allSet = parsePmPackageList(allRaw)

        var matched = 0
        for ((pkg, label) in SYSTEM_UPDATE_PACKAGES) {
            val exists = (allSet.isEmpty() && activeSet.isEmpty() && pkg == "com.incall.apps.softmanager") ||
                pkg in allSet || pkg in activeSet
            if (!exists) continue
            matched++
            val cmd = if (disable) {
                "(pm disable-user --user 0 $pkg 2>&1 || pm disable-user $pkg 2>&1); am force-stop $pkg >/dev/null 2>&1 || true"
            } else {
                "cmd package install-existing --user 0 $pkg >/dev/null 2>&1 || true; " +
                    "(pm enable --user 0 $pkg 2>&1 || pm enable $pkg 2>&1)"
            }
            record(
                runSingleShell(
                    client = client,
                    displayCmd = if (disable) "[冻结系统更新] $label ($pkg)" else "[恢复系统更新] $label ($pkg)",
                    shellCmd = cmd,
                    successFallback = if (disable) "已冻结 $label，车机不再弹窗提醒升级" else "已恢复启用 $label"
                )
            )
        }
        if (matched == 0) {
            record(
                CommandExecutionItem(
                    command = if (disable) "[冻结系统更新]" else "[恢复系统更新]",
                    output = "未在当前车机检测到系统更新组件包",
                    isError = false,
                    durationMs = 1L
                )
            )
        }
        return results
    }

    /** Concise modal checklist report for「系统更新禁用 → 状态」. */
    fun inspectSystemUpdateReport(client: AdbClient): StatusCheckReport {
        val allRaw = runCatching { client.execShell("pm list packages -u", timeoutMs = 12_000) }.getOrDefault("")
        val disRaw = runCatching { client.execShell("pm list packages -d", timeoutMs = 12_000) }.getOrDefault("")
        val allSet = parsePmPackageList(allRaw)
        val disSet = parsePmPackageList(disRaw)

        val items = mutableListOf<StatusCheckItem>()
        for ((pkg, label) in SYSTEM_UPDATE_PACKAGES) {
            val exists = pkg in allSet || pkg in disSet || (allSet.isEmpty() && pkg == "com.incall.apps.softmanager")
            if (!exists) continue
            val isFrozen = pkg in disSet
            items.add(
                StatusCheckItem(
                    title = label,
                    detail = if (isFrozen) "已冻结禁用（$pkg）" else "当前处于启用状态（$pkg）",
                    isOk = isFrozen
                )
            )
        }
        if (items.isEmpty()) {
            items.add(
                StatusCheckItem(
                    title = "系统更新应用",
                    detail = "未检测到常见 FOTA 更新包",
                    isOk = true
                )
            )
        }
        val okCount = items.count { it.isOk }
        return StatusCheckReport(
            title = "系统更新禁用状态检查",
            subtitle = if (okCount == items.size) {
                "系统更新已冻结，不会再主动弹窗提示升级"
            } else {
                "检测到未冻结的系统更新应用（$okCount / ${items.size} 已冻结）"
            },
            items = items
        )
    }

    /**
     * Lightweight connection-time health probe: checks `/data` & `/resources` free space and
     * detects legacy whole-package disabled persistent voice crash-loop.
     */
    fun probeConnectionHealth(client: AdbClient): CarConnectionHealth {
        return runCatching {
            val out = client.execShell(
                "echo ===DF_DATA===; df -k /data 2>/dev/null; " +
                    "echo ===DF_RES===; df -k /resources 2>/dev/null; " +
                    "echo ===DIS===; pm list packages -d 2>/dev/null",
                timeoutMs = 8_000
            )
            val dataInfo = parseDfSection(out, "===DF_DATA===", "===DF_RES===")
            val resInfo = parseDfSection(out, "===DF_RES===", "===DIS===")
            val disSection = out.substringAfter("===DIS===", "")
            val disPkgs = parsePmPackageList(disSection)
            val crashLoop = FACTORY_VOICE_PERSISTENT_PACKAGES.any { it in disPkgs }
            val dataFreeMb = dataInfo?.first?.let { it / 1024L }
            val dataUsedPct = dataInfo?.second
            val resFreeMb = resInfo?.first?.let { it / 1024L }

            val warning = when {
                crashLoop ->
                    "高危预警：检测到原车持久语音处于旧版整包禁用状态，会导致后台反复闪退写满存储！请立即在「辅助功能」点击「一键禁用原车语音」自动修复。"
                dataFreeMb != null && dataFreeMb < 300L ->
                    "空间预警：车机 /data 剩余空间仅 ${dataFreeMb} MB（已用 ${dataUsedPct ?: "?"}%），建议先在「辅助功能」执行「安全清理」避免安装失败。"
                resFreeMb != null && resFreeMb < 100L ->
                    "空间预警：车机 /resources 分区剩余仅 ${resFreeMb} MB，建议检查并清理日志残留。"
                else -> null
            }
            CarConnectionHealth(
                dataFreeMb = dataFreeMb,
                dataUsedPct = dataUsedPct,
                resourcesFreeMb = resFreeMb,
                hasLegacyVoiceCrashLoop = crashLoop,
                warningMessage = warning
            )
        }.getOrDefault(CarConnectionHealth())
    }

    /** Returns available bytes on `/data`, or null if unavailable. */
    fun queryDataFreeBytes(client: AdbClient): Long? {
        return runCatching {
            val out = client.execShell("df -k /data 2>/dev/null", timeoutMs = 8_000)
            parseDfKbLine(out)?.first?.times(1024L)
        }.getOrNull()
    }

    /** Inspects head-unit `/data`, `/resources`, temp APK files, crash dumps & legacy voice crash-loop risk. */
    fun inspectStorageHealth(client: AdbClient): CommandExecutionItem {
        val start = System.currentTimeMillis()
        val shell = buildString {
            append("echo '=== 分区容量 (/data /resources) ==='; df -h /data /resources 2>/dev/null; ")
            append("echo '=== 临时安装残留 (/data/local/tmp) ==='; ls -lh /data/local/tmp 2>/dev/null | head -n 12; ")
            append("echo '=== 系统崩溃转储占用 ==='; du -sh /data/aee_exp /data/vendor/aee_exp /data/anr /data/tombstones /resources/spmlog 2>/dev/null || echo '(无权限或为空)'; ")
            append("echo '=== 启源魔方日志目录 ==='; du -sh /sdcard/Android/data/com.qiyuanq05.cube/files /sdcard/Android/data/com.qiyuanq05.cube/files/car_logs 2>/dev/null || echo '(未创建)'; ")
            append("echo '=== 持久语音防闪退检查 ==='; pm list packages -d 2>/dev/null | grep -E 'voicecoreservice|aiservice' || echo '正常（未处于高危整包禁用状态）'")
        }
        return try {
            val out = client.execShell(shell, timeoutMs = 15_000).trim()
            CommandExecutionItem(
                command = "[车机存储与防闪退体检]",
                output = out.ifEmpty { "未读取到存储信息" },
                isError = false,
                durationMs = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            )
        } catch (e: Exception) {
            CommandExecutionItem(
                command = "[车机存储与防闪退体检]",
                output = e.message ?: "存储体检失败",
                isError = true,
                durationMs = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            )
        }
    }

    /**
     * Safely frees space on head-unit `/data` without touching user settings or app data:
     * 1) Auto-heals any legacy whole-package disabled persistent voice crash-loop;
     * 2) Deletes residual pushed APKs & exported log archives in `/data/local/tmp`;
     * 3) Cleans readable crash dumps (`anr` / `tombstones` / `aee_exp` / `spmlog`) and trims caches via `pm trim-caches`.
     */
    fun cleanCarStorageSafely(client: AdbClient): CommandExecutionItem {
        val start = System.currentTimeMillis()
        return try {
            val beforeFreeMb = queryDataFreeBytes(client)?.let { it / (1024L * 1024L) }

            // Auto-heal legacy persistent voice whole-package disabled state if present
            val disPkgs = parsePmPackageList(
                runCatching { client.execShell("pm list packages -d 2>/dev/null", timeoutMs = 8_000) }.getOrDefault("")
            )
            val healedNames = mutableListOf<String>()
            for (persistentPkg in FACTORY_VOICE_PERSISTENT_PACKAGES) {
                if (persistentPkg in disPkgs) {
                    disablePersistentVoicePackage(client, persistentPkg, persistentPkg)
                    healedNames.add(persistentPkg)
                }
            }

            val cleanShell = buildString {
                append("rm -rf /data/local/tmp/qiyuan_helper_install.apk /data/local/tmp/qiyuan_cube_logs_export.tar.gz /data/local/tmp/*.apk 2>/dev/null || true; ")
                append("rm -rf /data/anr/* /data/tombstones/* /data/aee_exp/* /data/vendor/aee_exp/* /resources/spmlog/*.json 2>/dev/null || true; ")
                append("pm trim-caches 512M 2>/dev/null || true")
            }
            client.execShell(cleanShell, timeoutMs = 20_000)
            val afterFreeMb = queryDataFreeBytes(client)?.let { it / (1024L * 1024L) }
            val dfSummary = runCatching {
                client.execShell("df -h /data /resources 2>/dev/null", timeoutMs = 8_000).trim()
            }.getOrDefault("")

            val report = buildString {
                appendLine("已完成车机安全清理（已清理临时安装包、可读崩溃转储与系统缓存，不影响应用数据）。")
                if (healedNames.isNotEmpty()) {
                    appendLine("已自动修复高危持久语音整包禁用状态：${healedNames.joinToString(", ")}")
                }
                if (beforeFreeMb != null && afterFreeMb != null) {
                    val delta = afterFreeMb - beforeFreeMb
                    val deltaStr = if (delta >= 0) "+${delta} MB" else "${delta} MB"
                    appendLine("/data 可用空间：${beforeFreeMb} MB -> ${afterFreeMb} MB（$deltaStr）")
                }
                if (dfSummary.isNotEmpty()) {
                    appendLine()
                    append(dfSummary)
                }
            }.trim()

            CommandExecutionItem(
                command = "[车机存储安全清理]",
                output = report,
                isError = false,
                durationMs = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            )
        } catch (e: Exception) {
            CommandExecutionItem(
                command = "[车机存储安全清理]",
                output = e.message ?: "清理失败",
                isError = true,
                durationMs = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            )
        }
    }

    /**
     * Strict `pm` success detector (immune to OEM Q05 `verify success!` shell banner).
     * Requires a standalone `Success` line and absence of `Failure` / `Exception`.
     */
    fun isPmSuccess(raw: String): Boolean {
        val cleaned = AdbClient.stripShellBanner(raw).trim()
        if (cleaned.isEmpty()) return false
        if (cleaned.contains("Failure", ignoreCase = true) ||
            cleaned.contains("Exception", ignoreCase = true)
        ) return false
        return cleaned.lineSequence().any { it.trim().equals("Success", ignoreCase = true) }
    }

    internal fun parsePmPackageList(raw: String): Set<String> {
        return AdbClient.stripShellBanner(raw)
            .lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").trim() }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    private fun parseDfSection(fullOutput: String, startMarker: String, endMarker: String): Pair<Long, Int>? {
        val after = fullOutput.substringAfter(startMarker, "")
        if (after.isEmpty()) return null
        val section = if (endMarker.isNotEmpty()) after.substringBefore(endMarker) else after
        return parseDfKbLine(section)
    }

    /** Parses `df -k` output and returns Pair(availableKb, usedPercent). */
    internal fun parseDfKbLine(raw: String): Pair<Long, Int>? {
        val lines = AdbClient.stripShellBanner(raw)
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("Filesystem", ignoreCase = true) }
            .toList()
        for (line in lines) {
            val cols = line.split(Regex("\\s+"))
            // Standard toybox/POSIX df -k: Filesystem 1K-blocks Used Available Use% Mounted
            if (cols.size >= 5) {
                val availKb = cols[3].toLongOrNull()
                val pct = cols[4].trimEnd('%').toIntOrNull()
                if (availKb != null && pct != null) {
                    return availKb to pct
                }
            }
        }
        return null
    }

    /**
     * Queries the current granted status of key toolbox / broadcast permissions for [packageName]
     * on the connected head-unit.
     */
    fun inspectPackagePermissions(client: AdbClient, packageName: String): CommandExecutionItem {
        val pkg = packageName.trim()
        if (!isValidPackageName(pkg)) {
            return CommandExecutionItem(
                command = "检查当前授权: $pkg",
                output = "包名格式无效（例如 com.qiyuanq05.cube）",
                isError = true,
                durationMs = 1L
            )
        }
        val start = System.currentTimeMillis()
        val shell = buildString {
            append("echo '=== 已安装检查 ==='; pm path $pkg; ")
            append("echo '=== 无障碍服务 ==='; settings get secure enabled_accessibility_services; ")
            append("echo '=== 无障碍总开关 ==='; settings get secure accessibility_enabled; ")
            append("echo '=== 通知使用权 ==='; settings get secure enabled_notification_listeners; ")
            append("echo '=== 电池白名单 ==='; dumpsys deviceidle whitelist | grep $pkg || echo '(未在白名单)'; ")
            append("echo '=== AppOps(悬浮窗/系统设置/使用统计/安装权限) ==='; appops get $pkg SYSTEM_ALERT_WINDOW; appops get $pkg WRITE_SETTINGS; appops get $pkg GET_USAGE_STATS; appops get $pkg REQUEST_INSTALL_PACKAGES; ")
            append("echo '=== 关键运行时/特权权限 ==='; dumpsys package $pkg | grep -E 'READ_LOGS|WRITE_SECURE_SETTINGS|RECORD_AUDIO|EXTERNAL_STORAGE|ACCESS_FINE_LOCATION|permission.DUMP' | head -n 20")
        }
        return try {
            val out = client.execShell(shell, timeoutMs = 20_000).trim()
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            CommandExecutionItem(
                command = "[权限体检] $pkg",
                output = out.ifEmpty { "未查询到结果" },
                isError = false,
                durationMs = elapsed
            )
        } catch (e: Exception) {
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            CommandExecutionItem(
                command = "[权限体检] $pkg",
                output = e.message ?: "查询失败",
                isError = true,
                durationMs = elapsed
            )
        }
    }

    private fun resolveKnownAccessibilityComponent(pkg: String, override: String): String {
        val cleaned = override.trim()
        if (cleaned.isNotEmpty()) return cleaned
        return when (pkg) {
            DEFAULT_CATOOL_PACKAGE -> DEFAULT_CATOOL_ACCESSIBILITY
            else -> ""
        }
    }

    private fun grantAccessibilityIncremental(
        client: AdbClient,
        pkg: String,
        overrideComponent: String
    ): CommandExecutionItem {
        val start = System.currentTimeMillis()
        return try {
            var component = resolveKnownAccessibilityComponent(pkg, overrideComponent)
            if (component.isEmpty()) {
                val queryOut = runCatching {
                    client.execShell(
                        "cmd package query-services --brief -a android.accessibilityservice.AccessibilityService",
                        timeoutMs = 12_000
                    )
                }.getOrDefault("")
                component = extractServiceComponentFromOutput(queryOut, pkg).orEmpty()
                if (component.isEmpty()) {
                    val dumpOut = runCatching {
                        client.execShell(
                            "dumpsys package $pkg | grep -A 2 -E 'AccessibilityService|BIND_ACCESSIBILITY_SERVICE'",
                            timeoutMs = 12_000
                        )
                    }.getOrDefault("")
                    component = extractServiceComponentFromOutput(dumpOut, pkg).orEmpty()
                }
            }
            if (!isValidComponentName(component)) {
                val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                return CommandExecutionItem(
                    command = "[无障碍服务] $pkg",
                    output = "未自动检测到 $pkg 的无障碍服务组件（请确认应用已安装，或手动填写「包名/服务类」）",
                    isError = true,
                    durationMs = elapsed
                )
            }

            val currentRaw = client.execShell("settings get secure enabled_accessibility_services", timeoutMs = 10_000).trim()
            val merged = mergeColonSeparatedSetting(currentRaw, component)
            val safeMerged = merged.replace("'", "")
            val applyOut = client.execShell(
                "settings put secure enabled_accessibility_services '$safeMerged'; " +
                    "settings put secure accessibility_enabled 1; " +
                    "settings get secure enabled_accessibility_services",
                timeoutMs = 12_000
            ).trim()
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            val isErr = looksLikeGrantError(applyOut)
            CommandExecutionItem(
                command = "[无障碍服务·增量] $component",
                output = if (isErr) applyOut else "已增量启用无障碍服务：\n$applyOut",
                isError = isErr,
                durationMs = elapsed
            )
        } catch (e: Exception) {
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            CommandExecutionItem(
                command = "[无障碍服务] $pkg",
                output = e.message ?: "无障碍服务授权失败",
                isError = true,
                durationMs = elapsed
            )
        }
    }

    private fun resolveKnownNotificationComponent(pkg: String, override: String): String {
        val cleaned = override.trim()
        if (cleaned.isNotEmpty()) return cleaned
        return if (pkg == DEFAULT_CATOOL_PACKAGE) DEFAULT_CATOOL_NOTIFICATION else ""
    }

    private fun grantNotificationListenerIncremental(
        client: AdbClient,
        pkg: String,
        overrideComponent: String
    ): CommandExecutionItem {
        val start = System.currentTimeMillis()
        return try {
            var component = resolveKnownNotificationComponent(pkg, overrideComponent)
            if (component.isEmpty()) {
                val queryOut = runCatching {
                    client.execShell(
                        "cmd package query-services --brief -a android.service.notification.NotificationListenerService",
                        timeoutMs = 12_000
                    )
                }.getOrDefault("")
                component = extractServiceComponentFromOutput(queryOut, pkg).orEmpty()
            }
            if (!isValidComponentName(component)) {
                val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
                return CommandExecutionItem(
                    command = "[通知使用权] $pkg",
                    output = "车机未检测到 $pkg 声明通知监听服务（NotificationListenerService），若当前版本暂不需要可取消勾选此项",
                    isError = true,
                    durationMs = elapsed
                )
            }

            // Use official Android 8.1+ cmd notification allow_listener first, and verify/merge secure setting
            val cmdOut = runCatching {
                client.execShell("cmd notification allow_listener $component", timeoutMs = 10_000).trim()
            }.getOrDefault("")
            val currentRaw = client.execShell("settings get secure enabled_notification_listeners", timeoutMs = 10_000).trim()
            val merged = mergeColonSeparatedSetting(currentRaw, component)
            val safeMerged = merged.replace("'", "")
            val verified = client.execShell(
                "settings put secure enabled_notification_listeners '$safeMerged'; " +
                    "settings get secure enabled_notification_listeners",
                timeoutMs = 12_000
            ).trim()
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            val isErr = looksLikeGrantError(verified)
            val detail = buildString {
                if (cmdOut.isNotEmpty() && !looksLikeGrantError(cmdOut)) appendLine(cmdOut)
                append("已开启通知使用权：\n$verified")
            }
            CommandExecutionItem(
                command = "[通知使用权·增量] $component",
                output = if (isErr) verified else detail,
                isError = isErr,
                durationMs = elapsed
            )
        } catch (e: Exception) {
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            CommandExecutionItem(
                command = "[通知使用权] $pkg",
                output = e.message ?: "通知使用权授权失败",
                isError = true,
                durationMs = elapsed
            )
        }
    }

    private fun grantPmPermission(
        client: AdbClient,
        pkg: String,
        permission: String,
        label: String
    ): CommandExecutionItem {
        return runSingleShell(
            client = client,
            displayCmd = "[$label] pm grant $pkg $permission",
            shellCmd = "pm grant $pkg $permission",
            successFallback = "授权成功 ($permission)"
        )
    }

    private fun runSingleShell(
        client: AdbClient,
        displayCmd: String,
        shellCmd: String,
        successFallback: String
    ): CommandExecutionItem {
        val start = System.currentTimeMillis()
        return try {
            val rawOut = client.execShell(shellCmd, timeoutMs = 20_000).trim()
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            val isErr = looksLikeGrantError(rawOut)
            val friendlyOut = when {
                rawOut.contains("has not requested permission", ignoreCase = true) ->
                    "目标应用清单未声明此权限，已跳过（若为自研应用，请在 AndroidManifest.xml 中补充声明）\n原返回: $rawOut"
                rawOut.contains("Unknown package", ignoreCase = true) ->
                    "车机尚未安装此包名，请先在「软件安装」页安装 APK 后再授权\n原返回: $rawOut"
                rawOut.isEmpty() -> successFallback
                else -> rawOut
            }
            CommandExecutionItem(
                command = displayCmd,
                output = friendlyOut,
                isError = isErr,
                durationMs = elapsed
            )
        } catch (e: Exception) {
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            CommandExecutionItem(
                command = displayCmd,
                output = e.message ?: "命令执行失败",
                isError = true,
                durationMs = elapsed
            )
        }
    }

    internal fun looksLikeGrantError(output: String): Boolean {
        if (output.isBlank()) return false
        return output.contains("Exception", ignoreCase = true) ||
            output.contains("Failure", ignoreCase = true) ||
            output.contains("Permission denial", ignoreCase = true) ||
            output.contains("Operation not allowed", ignoreCase = true) ||
            output.contains("Unknown package", ignoreCase = true) ||
            output.contains("has not requested permission", ignoreCase = true) ||
            output.contains("Bad argument", ignoreCase = true) ||
            output.contains("inaccessible or not found", ignoreCase = true)
    }
}
