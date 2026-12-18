package com.qiyuanq05.helper.adb

import android.util.Base64
import java.io.File
import java.io.IOException

data class CarAppItem(
    val packageName: String,
    val displayName: String,
    val isSystem: Boolean,
    val isDisabled: Boolean,
    val isFullscreen: Boolean,
    val isCriticalSystem: Boolean,
    val iconPath: String? = null
)

data class PolicyControlState(
    val rawValue: String = "",
    val isGlobalFullscreen: Boolean = false,
    val fullscreenPackages: Set<String> = emptySet(),
    val excludedPackages: Set<String> = emptySet(),
    val otherDirectives: List<String> = emptyList()
) {
    val hasAnyFullscreen: Boolean
        get() = isGlobalFullscreen || fullscreenPackages.isNotEmpty()

    fun isPackageFullscreen(packageName: String): Boolean {
        return if (isGlobalFullscreen) {
            packageName !in excludedPackages
        } else {
            packageName in fullscreenPackages
        }
    }

    fun withPackageFullscreen(packageName: String, enabled: Boolean): String? {
        val nextDirectives = otherDirectives.toMutableList()
        if (isGlobalFullscreen) {
            val nextExcluded = excludedPackages.toMutableSet()
            if (enabled) nextExcluded.remove(packageName) else nextExcluded.add(packageName)
            val tokens = mutableListOf("*")
            nextExcluded.sorted().forEach { tokens.add("-$it") }
            nextDirectives.add("immersive.full=${tokens.joinToString(",")}")
        } else {
            val nextPkgs = fullscreenPackages.toMutableSet()
            if (enabled) nextPkgs.add(packageName) else nextPkgs.remove(packageName)
            if (nextPkgs.isNotEmpty()) {
                nextDirectives.add("immersive.full=${nextPkgs.sorted().joinToString(",")}")
            }
        }
        return nextDirectives.takeIf { it.isNotEmpty() }?.joinToString(":")
    }

    fun withGlobalFullscreen(enabled: Boolean): String? {
        val nextDirectives = otherDirectives.toMutableList()
        if (enabled) {
            nextDirectives.add("immersive.full=*")
        } else if (fullscreenPackages.isNotEmpty()) {
            nextDirectives.add("immersive.full=${fullscreenPackages.sorted().joinToString(",")}")
        }
        return nextDirectives.takeIf { it.isNotEmpty() }?.joinToString(":")
    }

    fun clearedFullscreen(): String? {
        return otherDirectives.takeIf { it.isNotEmpty() }?.joinToString(":")
    }

    companion object {
        fun parse(raw: String?): PolicyControlState {
            val cleaned = raw?.trim().orEmpty()
            if (cleaned.isEmpty() || cleaned.equals("null", ignoreCase = true)) {
                return PolicyControlState(rawValue = "")
            }
            var isGlobal = false
            val pkgs = linkedSetOf<String>()
            val excluded = linkedSetOf<String>()
            val others = mutableListOf<String>()

            cleaned.split(':').map { it.trim() }.filter { it.isNotEmpty() }.forEach { part ->
                if (part.startsWith("immersive.full=")) {
                    val body = part.removePrefix("immersive.full=")
                    body.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { tok ->
                        when {
                            tok == "*" || tok == "apps" -> isGlobal = true
                            tok.startsWith("-") && tok.length > 1 -> excluded.add(tok.substring(1))
                            else -> pkgs.add(tok)
                        }
                    }
                } else {
                    others.add(part)
                }
            }

            return PolicyControlState(
                rawValue = cleaned,
                isGlobalFullscreen = isGlobal,
                fullscreenPackages = pkgs,
                excludedPackages = excluded,
                otherDirectives = others
            )
        }
    }
}

data class CarAppsSnapshot(
    val apps: List<CarAppItem>,
    val policyControl: PolicyControlState
)

/**
 * ADB-backed manager for reading installed apps on the car head-unit,
 * disabling/enabling packages without root (`pm disable-user --user 0`),
 * and toggling per-app or global immersive fullscreen (`settings put global policy_control`).
 */
object CarAppManager {

    private val CRITICAL_PACKAGES = setOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.shell",
        "com.android.providers.settings",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.keychain",
        "com.android.inputmethod.latin",
        "com.android.car",
        "com.iflytek.autofly.launcher",
        "com.incall.coreserver",
        "com.incall.apps.commonservice",
        "com.incall.apps.configservice"
    )

    private val KNOWN_APP_NAMES = mapOf(
        // 第三方常用车机与导航/影音应用
        "mark.via" to "Via 浏览器",
        "mark.via.gp" to "Via 浏览器",
        "com.autonavi.amapauto" to "高德地图车机版",
        "com.autonavi.minimap" to "高德地图",
        "com.baidu.BaiduMap.auto" to "百度地图车机版",
        "com.baidu.BaiduMap" to "百度地图",
        "com.tencent.wecar" to "腾讯爱趣听 / 车联",
        "com.tencent.qqmusiccar" to "QQ音乐车机版",
        "com.tencent.qqmusic" to "QQ音乐",
        "com.netease.cloudmusic.iot" to "网易云音乐车机版",
        "com.netease.cloudmusic" to "网易云音乐",
        "com.kugou.android.auto" to "酷狗音乐车机版",
        "com.kugou.android" to "酷狗音乐",
        "cn.kuwo.kwmusiccar" to "酷我音乐车机版",
        "com.ximalaya.ting.android.car" to "喜马拉雅车机版",
        "com.ximalaya.ting.android" to "喜马拉雅",
        "tv.danmaku.bili" to "哔哩哔哩",
        "com.ss.android.ugc.aweme" to "抖音",
        "com.tencent.mm" to "微信",
        "com.tencent.qqlive" to "腾讯视频",
        "com.qiyi.video" to "爱奇艺",
        "com.youku.phone" to "优酷视频",
        "com.android.chrome" to "Chrome 浏览器",
        "com.android.vending" to "Google Play",
        "com.estrongs.android.pop" to "ES 文件浏览器",
        "bin.mt.plus" to "MT 管理器",
        "com.qiyuanq05.helper" to "启源助手",
        "com.qiyuanq05.cube" to "启源魔方",
        "cn.manstep.phonemirrorBox" to "Carlinkit 互联盒子",

        // 启源 Q05 全量原厂系统应用（来自实车系统镜像核验）
        "com.incall.apps.softmanager" to "升级更新 (FOTA系统升级)",
        "com.incall.apps.fota" to "FOTA 升级服务",
        "com.changan.ota" to "原厂 OTA 升级",
        "com.abupdate.fota_demo_iot" to "广升 OTA 升级",
        "com.iflytek.autofly.launcher" to "车机主桌面 (AIUILauncher)",
        "com.iflytek.autofly.carinfo" to "车辆主页",
        "com.iflytek.autofly.voicecoreservice" to "原车语音 (汽车语点)",
        "com.iflytek.autofly.accountcenter" to "讯飞账号数据服务",
        "com.iflytek.autofly.platformservice" to "讯飞平台服务",
        "com.iflytek.autofly.xpush" to "讯飞系统推送服务",
        "com.iflytek.autofly.mediagroup" to "讯飞媒体聚合",
        "com.changan.aiassist" to "智慧助手 (顶栏语音)",
        "com.changan.evstool" to "EVS 360 全景调试",
        "com.changan.log" to "异常日志上传服务",
        "com.changan.appstore" to "原厂应用商店",
        "cn.com.changan.autocheck" to "车辆自检 (AutoCheck)",
        "com.autopai.sceneengine" to "智慧场景",
        "com.chinatsp.tfactoryapp" to "原厂工厂设置",
        "com.chinatsp.automate" to "自动化测试工具",
        "com.faurecia.engineermode" to "GPS 工厂工程模式",
        "com.incall.apa.dvr" to "行车记录仪 (APA)",
        "com.incall.apps.airconditioner" to "空调",
        "com.incall.apps.aiservice" to "车机 AI 语音服务",
        "com.incall.apps.album" to "相册",
        "com.incall.apps.btphone" to "蓝牙电话",
        "com.incall.apps.carcamera" to "车机相机",
        "com.incall.apps.commonservice" to "Incall 公共服务",
        "com.incall.apps.configservice" to "车型配置服务 (FD01)",
        "com.incall.apps.diagnose4G" to "4G 网络诊断",
        "com.incall.apps.filemanager" to "文件管理",
        "com.incall.apps.gesture" to "手势玩法",
        "com.incall.apps.hicar" to "华为 HiCar 互联",
        "com.incall.apps.launcher" to "原厂车机桌面",
        "com.incall.apps.maintain" to "维保助手",
        "com.incall.apps.personalcenter" to "驾驶员中心",
        "com.incall.apps.setting" to "车机系统设置",
        "com.incall.apps.store" to "原厂应用商店",
        "com.incall.apps.vehiclesetting" to "车辆中心",
        "com.incall.bluetooth" to "原厂蓝牙底层服务",
        "com.incall.cacamera" to "原厂摄像头底层服务",
        "com.incall.coreserver" to "原厂车机核心服务",
        "com.incall.dvr" to "环视行车记录仪",
        "com.incall.dvr.share" to "行车记录仪分享",
        "com.incall.evs.manager" to "EVS 全景管理服务",
        "com.incall.imageuploadservice" to "行车图像上传服务",
        "com.incall.interactive" to "双屏互动服务",
        "com.incall.naviadapter" to "高德导航适配服务",
        "com.incall.network" to "车机网络核心服务",
        "com.incall.service.MediaScanner" to "媒体文件扫描服务",
        "com.incall.spm" to "系统性能埋点监控",
        "com.incall.tboxservice" to "T-Box 车联网服务",
        "com.incall.welscreen" to "开机迎宾动画",
        "com.wt.phonelink" to "手机互联 (CarLink)",
        "com.wt.smartlog" to "智能日志",
        "com.wt.statistics" to "车机数据统计服务",
        "com.tinnove.inputmethod.pinyin" to "梧桐拼音输入法",
        "com.senseauto.intellisense.aiservice" to "商汤视觉 AI 服务",
        "com.baidu.map.location" to "百度网络定位",

        // MTK 与 Android 原生核心组件
        "com.android.settings" to "安卓原生设置",
        "com.android.systemui" to "系统界面 (SystemUI)",
        "com.android.bluetooth" to "系统蓝牙",
        "com.android.car" to "安卓汽车核心服务 (VHAL)",
        "android.car.cluster.loggingrenderer" to "仪表盘日志渲染器",
        "android.ext.services" to "安卓扩展系统服务",
        "android.ext.shared" to "安卓系统共享库",
        "com.android.certinstaller" to "证书安装程序",
        "com.android.defcontainer" to "软件包权限帮助程序",
        "com.android.externalstorage" to "外部存储设备",
        "com.android.inputmethod.latin" to "安卓英文键盘",
        "com.android.location.fused" to "一体化位置信息",
        "com.android.packageinstaller" to "软件包安装程序",
        "com.android.providers.contacts" to "联系人存储",
        "com.android.providers.media" to "媒体存储设备",
        "com.android.providers.settings" to "设置存储",
        "com.android.providers.telephony" to "电话和短信存储",
        "com.android.providers.userdictionary" to "用户字典",
        "com.android.provision" to "系统开机初始化",
        "com.android.shell" to "系统 Shell 终端",
        "com.android.statementservice" to "意图过滤校验服务",
        "com.android.webview" to "系统 WebView 内核",
        "com.mediatek.engineermode" to "MTK 工程模式",
        "com.mediatek.lbs.em2.ui" to "MTK 定位工程测试",
        "com.mediatek.location.lppe.main" to "MTK 辅助定位服务",
        "com.mediatek.location.mtknlp" to "MTK 网络定位",
        "com.mediatek.mtklogger" to "MTK 系统日志工具",
        "com.mediatek.nlpservice" to "MTK 定位服务",
        "com.mediatek.tbox.dataconnection" to "MTK T-Box 数据连接",
        "com.mediatek.thermalmanager" to "MTK 温控管理",
        "com.mediatek.ygps" to "MTK 卫星 GPS 测试"
    )

    @Throws(IOException::class)
    fun fetchAppsSnapshot(client: AdbClient, iconCacheDir: File? = null): CarAppsSnapshot {
        val cmd = buildString {
            append("echo ===THIRD===; pm list packages -3; ")
            append("echo ===SYSTEM===; pm list packages -s; ")
            append("echo ===DISABLED===; pm list packages -d; ")
            append("echo ===POLICY===; settings get global policy_control; ")
            append("echo ===LABELS===; content read --uri content://com.qiyuanq05.cube.appmeta/list 2>/dev/null || true")
        }
        val output = client.execShell(cmd, timeoutMs = 25_000)
        return parseSnapshotOutput(output, iconCacheDir)
    }

    internal fun parseSnapshotOutput(output: String, iconCacheDir: File? = null): CarAppsSnapshot {
        var section = ""
        val thirdParty = linkedSetOf<String>()
        val systemPkgs = linkedSetOf<String>()
        val disabledPkgs = linkedSetOf<String>()
        val policyLines = mutableListOf<String>()
        val labelsRaw = StringBuilder()

        output.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            when {
                line == "===THIRD===" -> section = "THIRD"
                line == "===SYSTEM===" -> section = "SYSTEM"
                line == "===DISABLED===" -> section = "DISABLED"
                line == "===POLICY===" -> section = "POLICY"
                line == "===LABELS===" -> section = "LABELS"
                line.isEmpty() -> Unit
                section == "THIRD" && line.startsWith("package:") -> {
                    val pkg = line.removePrefix("package:").trim()
                    if (pkg.isNotEmpty()) thirdParty.add(pkg)
                }
                section == "SYSTEM" && line.startsWith("package:") -> {
                    val pkg = line.removePrefix("package:").trim()
                    if (pkg.isNotEmpty()) systemPkgs.add(pkg)
                }
                section == "DISABLED" && line.startsWith("package:") -> {
                    val pkg = line.removePrefix("package:").trim()
                    if (pkg.isNotEmpty()) disabledPkgs.add(pkg)
                }
                section == "POLICY" -> {
                    policyLines.add(line)
                }
                section == "LABELS" -> {
                    labelsRaw.append(rawLine)
                }
            }
        }

        val liveLabels = parseLiveLabelsJson(labelsRaw.toString())
        val policy = PolicyControlState.parse(policyLines.firstOrNull())
        val allPkgs = linkedSetOf<String>().apply {
            addAll(thirdParty)
            addAll(systemPkgs)
            addAll(disabledPkgs)
        }

        val items = allPkgs.map { pkg ->
            val isSys = pkg in systemPkgs && pkg !in thirdParty
            val cachedIcon = iconCacheDir?.let { dir ->
                val f = File(dir, "$pkg.png")
                if (f.isFile && f.length() > 64L) f.absolutePath else null
            }
            CarAppItem(
                packageName = pkg,
                displayName = resolveDisplayName(pkg, liveLabels[pkg]),
                isSystem = isSys,
                isDisabled = pkg in disabledPkgs,
                isFullscreen = policy.isPackageFullscreen(pkg),
                isCriticalSystem = pkg in CRITICAL_PACKAGES,
                iconPath = cachedIcon
            )
        }.sortedWith(
            compareBy<CarAppItem> { it.isSystem }
                .thenByDescending { it.isFullscreen }
                .thenBy { it.displayName.lowercase() }
        )

        return CarAppsSnapshot(apps = items, policyControl = policy)
    }

    /**
     * Fetches real 84x84 PNG app icons in chunks from 启源魔方's `CarAppMetaProvider` over ADB shell.
     * Returns map of `packageName -> cached PNG absolutePath`.
     */
    fun fetchMissingIconsBatch(
        client: AdbClient,
        packageNames: List<String>,
        iconCacheDir: File
    ): Map<String, String> {
        if (packageNames.isEmpty()) return emptyMap()
        iconCacheDir.mkdirs()
        val result = linkedMapOf<String, String>()
        val missing = mutableListOf<String>()
        for (pkg in packageNames) {
            val f = File(iconCacheDir, "$pkg.png")
            if (f.isFile && f.length() > 64L) {
                result[pkg] = f.absolutePath
            } else {
                missing.add(pkg)
            }
        }
        if (missing.isEmpty()) return result

        missing.chunked(24).forEach { batch ->
            val csv = batch.joinToString(",")
            val raw = runCatching {
                client.execShell(
                    "content read --uri 'content://com.qiyuanq05.cube.appmeta/icons_b64?pkgs=$csv' 2>/dev/null || true",
                    timeoutMs = 15_000
                )
            }.getOrDefault("")
            if (raw.isBlank()) return@forEach
            AdbClient.stripShellBanner(raw).lineSequence().forEach { line ->
                val eq = line.indexOf('=')
                if (eq <= 2) return@forEach
                val pkg = line.substring(0, eq).trim()
                val b64 = line.substring(eq + 1).trim()
                if (pkg.isEmpty() || b64.length < 32) return@forEach
                runCatching {
                    val bytes = Base64.decode(b64, Base64.DEFAULT)
                    if (bytes.size > 64) {
                        val outFile = File(iconCacheDir, "$pkg.png")
                        outFile.writeBytes(bytes)
                        result[pkg] = outFile.absolutePath
                    }
                }
            }
        }
        return result
    }

    /** Pure-Kotlin JSON flat string-map parser (zero Android org.json stub dependency in JVM tests). */
    private fun parseLiveLabelsJson(raw: String): Map<String, String> {
        val cleaned = AdbClient.stripShellBanner(raw).trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) return emptyMap()
        val s = cleaned.substring(start + 1, end)
        val out = hashMapOf<String, String>()
        var i = 0
        val n = s.length

        fun skipWs() {
            while (i < n && s[i].isWhitespace()) i++
        }

        fun readJsonString(): String? {
            skipWs()
            if (i >= n || s[i] != '"') return null
            i++
            val sb = StringBuilder()
            while (i < n) {
                val c = s[i++]
                if (c == '"') return sb.toString()
                if (c == '\\' && i < n) {
                    when (val esc = s[i++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (i + 4 <= n) {
                                val hex = s.substring(i, i + 4)
                                hex.toIntOrNull(16)?.let { sb.append(it.toChar()) }
                                i += 4
                            }
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(c)
                }
            }
            return null
        }

        while (i < n) {
            skipWs()
            if (i < n && s[i] == ',') {
                i++
                continue
            }
            val key = readJsonString() ?: break
            skipWs()
            if (i >= n || s[i] != ':') break
            i++
            val value = readJsonString() ?: break
            val trimmedVal = value.trim()
            if (key.isNotEmpty() && trimmedVal.isNotEmpty() && trimmedVal != key) {
                out[key] = trimmedVal
            }
        }
        return out
    }

    private fun resolveDisplayName(packageName: String, liveLabel: String?): String {
        val known = KNOWN_APP_NAMES[packageName]
        val live = liveLabel?.trim().orEmpty()
        val liveHasCjk = live.any { it.code in 0x4E00..0x9FFF }
        return when {
            known != null && liveHasCjk && !known.contains(live) && packageName != "com.incall.apps.softmanager" ->
                known
            known != null -> known
            live.isNotEmpty() -> live
            else -> friendlyNameFor(packageName)
        }
    }

    @Throws(IOException::class)
    fun setPackageDisabled(client: AdbClient, packageName: String, disable: Boolean): String {
        if (disable && packageName in CarPermissionGrantManager.FACTORY_VOICE_PERSISTENT_PACKAGES) {
            throw IOException(
                "「$packageName」为系统持久语音进程，整包停用会导致后台反复闪退写满车机存储！请改用「辅助功能 → 一键禁用原车语音」执行防闪退安全停用。"
            )
        }
        val primaryCmd = if (disable) {
            "pm disable-user --user 0 $packageName"
        } else {
            "pm enable --user 0 $packageName"
        }
        var out = client.execShell(primaryCmd, timeoutMs = 20_000).trim()
        val succeeded = if (disable) {
            out.contains("disabled", ignoreCase = true)
        } else {
            out.contains("enabled", ignoreCase = true)
        }
        if (!succeeded) {
            // Fallback without --user 0 for older or customized pm implementations
            val fallbackCmd = if (disable) "pm disable-user $packageName" else "pm enable $packageName"
            val fallbackOut = client.execShell(fallbackCmd, timeoutMs = 20_000).trim()
            if (fallbackOut.isNotEmpty()) out = fallbackOut
        }
        val okNow = if (disable) {
            out.contains("disabled", ignoreCase = true)
        } else {
            out.contains("enabled", ignoreCase = true)
        }
        if (!okNow) {
            throw IOException(
                if (disable) "停用失败：$out" else "启用失败：$out"
            )
        }
        return out
    }

    @Throws(IOException::class)
    fun fetchPolicyControl(client: AdbClient): PolicyControlState {
        val out = client.execShell("settings get global policy_control", timeoutMs = 10_000).trim()
        val line = out.lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() }
        return PolicyControlState.parse(line)
    }

    /**
     * Reads the live policy_control value from the device first and merges [packageName] incrementally,
     * guaranteeing previously fullscreened apps are NEVER overwritten or lost.
     */
    @Throws(IOException::class)
    fun togglePackageFullscreenIncremental(
        client: AdbClient,
        packageName: String,
        enabled: Boolean
    ): PolicyControlState {
        val live = fetchPolicyControl(client)
        val mergedValue = live.withPackageFullscreen(packageName, enabled)
        return applyPolicyControl(client, mergedValue)
    }

    @Throws(IOException::class)
    fun applyPolicyControl(client: AdbClient, newPolicyValue: String?): PolicyControlState {
        val cmd = if (newPolicyValue.isNullOrBlank()) {
            "settings put global policy_control null; settings delete global policy_control; settings get global policy_control"
        } else {
            val safe = newPolicyValue.replace("'", "")
            "settings put global policy_control '$safe'; settings get global policy_control"
        }
        val out = client.execShell(cmd, timeoutMs = 15_000).trim()
        if (out.contains("SecurityException", ignoreCase = true) || out.contains("Permission denial", ignoreCase = true)) {
            throw IOException("车机拒绝修改全屏策略（$out）")
        }
        val lastLine = out.lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() }
        return PolicyControlState.parse(lastLine ?: newPolicyValue)
    }

    fun friendlyNameFor(packageName: String): String {
        KNOWN_APP_NAMES[packageName]?.let { return it }
        val parts = packageName.split('.').filter { it.isNotBlank() }
        if (parts.isEmpty()) return packageName
        val tail = parts.last()
        val meaningful = if (tail.lowercase() in setOf("android", "app", "auto", "car", "client", "phone", "mobile") && parts.size >= 2) {
            "${parts[parts.size - 2]} ${tail}"
        } else {
            tail
        }
        return meaningful.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    }
}
