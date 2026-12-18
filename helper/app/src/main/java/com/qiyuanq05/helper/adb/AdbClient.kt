package com.qiyuanq05.helper.adb

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class ConnectedDeviceInfo(
    val endpoint: String,
    val isUsb: Boolean,
    val model: String,
    val manufacturer: String,
    val androidRelease: String,
    val sdkInt: String,
    val abi: String,
    val banner: String,
    val supportsShellV2: Boolean = false
)

/**
 * Standard multiplexed ADB client supporting:
 * - CNXN / AUTH (RSA) handshake over TCP or USB OTG
 * - Both modern `shell,v2,raw:` (matching desktop adb 1.0.40+) and legacy `shell:`
 * - Optional response to automotive ADB shell password prompts (password supplied by the user)
 * - Flow-controlled `sync:SEND` file push with real-time progress reporting
 */
class AdbClient(
    private val transport: AdbTransport,
    private val crypto: AdbCrypto,
    private val shellPasswordProvider: () -> String = { "" },
    private val onLog: (String) -> Unit = {}
) : Closeable {

    private val closed = AtomicBoolean(false)
    private val localIdGen = AtomicInteger(1)
    private val streams = ConcurrentHashMap<Int, AdbStream>()
    private var peerMaxData: Int = 4096
    private var peerSupportsShellV2: Boolean = false
    private var readerThread: Thread? = null
    private var onDisconnect: ((Throwable?) -> Unit)? = null

    val isConnected: Boolean get() = !closed.get()

    fun setOnDisconnectListener(listener: (Throwable?) -> Unit) {
        onDisconnect = listener
    }

    @Throws(IOException::class)
    fun connect(onAwaitingAuthorization: () -> Unit = {}): ConnectedDeviceInfo {
        val bannerPayload = "host::features=shell_v2,cmd\u0000".toByteArray(Charsets.UTF_8)
        onLog("发送 ADB CNXN 握手包 -> ${transport.displayEndpoint}")
        transport.writePacket(
            AdbPacket(AdbProtocol.A_CNXN, AdbProtocol.CONNECT_VERSION, AdbProtocol.CONNECT_MAXDATA, bannerPayload)
        )

        var sentSignature = false
        var sentPublicKey = false
        var deviceBanner = ""

        while (true) {
            val pkt = transport.readPacket()
            when (pkt.command) {
                AdbProtocol.A_CNXN -> {
                    peerMaxData = pkt.arg1.coerceIn(4096, AdbProtocol.CONNECT_MAXDATA)
                    deviceBanner = pkt.data.toString(Charsets.UTF_8).trimEnd('\u0000')
                    onLog("ADB 握手成功 (maxdata=$peerMaxData): $deviceBanner")
                    break
                }

                AdbProtocol.A_AUTH -> {
                    if (pkt.arg0 != AdbProtocol.AUTH_TOKEN) {
                        throw IOException("收到未知的 ADB 认证类型: ${pkt.arg0}")
                    }
                    if (!sentSignature) {
                        sentSignature = true
                        onLog("设备要求 RSA 认证，正在使用本机 ADB 密钥签名响应…")
                        val sig = crypto.signToken(pkt.data)
                        transport.writePacket(AdbPacket(AdbProtocol.A_AUTH, AdbProtocol.AUTH_SIGNATURE, 0, sig))
                    } else if (!sentPublicKey) {
                        sentPublicKey = true
                        onLog("等待车机授权，已发送本机 ADB 公钥，请在车机屏幕上允许调试")
                        onAwaitingAuthorization()
                        val pubKey = crypto.getAdbPublicKeyPayload()
                        transport.writePacket(AdbPacket(AdbProtocol.A_AUTH, AdbProtocol.AUTH_RSAPUBLICKEY, 0, pubKey))
                    } else {
                        throw IOException("车机拒绝了 ADB 调试授权，请重试并在车机端点击允许")
                    }
                }

                else -> {
                    onLog("握手阶段忽略包: ${AdbProtocol.commandName(pkt.command)}")
                }
            }
        }

        val props = parseBannerProps(deviceBanner)
        val features = props["features"]?.split(',')?.toSet() ?: emptySet()
        peerSupportsShellV2 = "shell_v2" in features

        startReaderLoop()

        // Single fast non-blocking probe (3.5s max) so connection NEVER hangs for 2 minutes
        var model = props["ro.product.model"] ?: props["ro.product.name"] ?: "Android 车机"
        var manufacturer = ""
        var release = ""
        var sdk = ""
        var abi = ""

        val probeOut = runCatching {
            execShell(
                "echo M=$(getprop ro.product.model); echo F=$(getprop ro.product.manufacturer); " +
                    "echo R=$(getprop ro.build.version.release); echo S=$(getprop ro.build.version.sdk); " +
                    "echo A=$(getprop ro.product.cpu.abi)",
                timeoutMs = 3_500
            )
        }.onFailure { err ->
            onLog("读取车机扩展属性跳过 (${err.message})，已使用握手信息继续")
        }.getOrNull()

        if (!probeOut.isNullOrBlank()) {
            probeOut.lineSequence().forEach { line ->
                val t = line.trim()
                when {
                    t.startsWith("M=") && t.length > 2 -> model = t.substring(2)
                    t.startsWith("F=") && t.length > 2 -> manufacturer = t.substring(2)
                    t.startsWith("R=") && t.length > 2 -> release = t.substring(2)
                    t.startsWith("S=") && t.length > 2 -> sdk = t.substring(2)
                    t.startsWith("A=") && t.length > 2 -> abi = t.substring(2)
                }
            }
        }

        return ConnectedDeviceInfo(
            endpoint = transport.displayEndpoint,
            isUsb = transport.isUsb,
            model = model,
            manufacturer = manufacturer,
            androidRelease = release,
            sdkInt = sdk,
            abi = abi,
            banner = deviceBanner,
            supportsShellV2 = peerSupportsShellV2
        )
    }

    private fun parseBannerProps(banner: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        val idx = banner.indexOf("::")
        if (idx >= 0) {
            banner.substring(idx + 2).split(';').forEach { kv ->
                val eq = kv.indexOf('=')
                if (eq > 0) {
                    map[kv.substring(0, eq)] = kv.substring(eq + 1)
                }
            }
        }
        return map
    }

    private fun startReaderLoop() {
        readerThread = Thread({
            var disconnectErr: Throwable? = null
            try {
                while (!closed.get()) {
                    val pkt = transport.readPacket()
                    when (pkt.command) {
                        AdbProtocol.A_OKAY -> {
                            streams[pkt.arg1]?.onOkay(pkt.arg0)
                        }

                        AdbProtocol.A_WRTE -> {
                            val stream = streams[pkt.arg1]
                            if (stream != null) {
                                stream.onData(pkt.data)
                                transport.writePacket(AdbPacket(AdbProtocol.A_OKAY, pkt.arg1, pkt.arg0))
                            } else {
                                transport.writePacket(AdbPacket(AdbProtocol.A_CLSE, pkt.arg1, pkt.arg0))
                            }
                        }

                        AdbProtocol.A_CLSE -> {
                            val stream = streams.remove(pkt.arg1)
                            stream?.onRemoteClose()
                        }
                    }
                }
            } catch (t: Throwable) {
                if (!closed.get()) {
                    disconnectErr = t
                }
            } finally {
                val wasOpen = closed.compareAndSet(false, true)
                streams.values.forEach { it.onRemoteClose() }
                streams.clear()
                runCatching { transport.close() }
                if (wasOpen && disconnectErr != null) {
                    onDisconnect?.invoke(disconnectErr)
                }
            }
        }, "adb-reader").apply {
            isDaemon = true
            start()
        }
    }

    @Throws(IOException::class)
    fun openStream(destination: String, timeoutMs: Long = 15_000): AdbStream {
        if (closed.get()) throw IOException("ADB 未连接")
        val localId = localIdGen.getAndIncrement()
        val stream = AdbStream(localId)
        streams[localId] = stream
        val payload = "$destination\u0000".toByteArray(Charsets.UTF_8)
        transport.writePacket(AdbPacket(AdbProtocol.A_OPEN, localId, 0, payload))
        if (!stream.awaitOpen(timeoutMs)) {
            streams.remove(localId)
            throw IOException("打开 ADB 通道超时或被拒绝: $destination")
        }
        return stream
    }

    /**
     * Executes a shell command on the device, automatically choosing `shell,v2,raw:` when
     * advertised by the device (matching desktop adb 1.0.40+). If the head-unit asks for a
     * shell password, the password supplied by the user (via `shellPasswordProvider`) is sent once.
     */
    @Throws(IOException::class)
    fun execShell(command: String, timeoutMs: Long = 120_000): String {
        val raw = if (peerSupportsShellV2) {
            execShellV2(command, timeoutMs)
        } else {
            execShellV1(command, timeoutMs)
        }
        return stripShellBanner(raw)
    }

    private fun execShellV1(command: String, timeoutMs: Long): String {
        val stream = openStream("shell:$command")
        val out = ByteArrayOutputStream()
        val deadline = System.currentTimeMillis() + timeoutMs
        var passwordSent = false
        var interactiveCmdSent = false
        try {
            while (true) {
                val remain = deadline - System.currentTimeMillis()
                if (remain <= 0) {
                    val partial = stripShellBanner(out.toString(Charsets.UTF_8.name())).trim()
                    val detail = if (partial.isNotEmpty()) "，已收到输出: ${partial.take(120)}" else ""
                    throw IOException("执行命令超时: $command$detail")
                }
                val chunk = stream.readChunk(remain.coerceAtMost(1_500))
                if (chunk == null) {
                    if (stream.isClosed) break
                    continue
                }
                if (chunk.isEmpty()) break
                out.write(chunk)

                val textSoFar = out.toString(Charsets.UTF_8.name())
                if (!passwordSent && looksLikePasswordPrompt(textSoFar)) {
                    val pwd = shellPasswordProvider().trim()
                    if (pwd.isEmpty()) {
                        onLog("检测到车机要求 Shell 密码: ${textSoFar.trim().take(120)}")
                        throw IOException("车机要求输入 ADB Shell 密码，请在「连接车机」中填写 Shell 密码后重试")
                    }
                    passwordSent = true
                    onLog("检测到车机密码提示，已自动发送 Shell 密码")
                    stream.write("$pwd\n".toByteArray(Charsets.UTF_8))
                    out.reset()
                } else if (passwordSent && !interactiveCmdSent && looksLikeInteractiveShellPrompt(textSoFar)) {
                    // Some car head-units drop into an interactive prompt after password verification
                    interactiveCmdSent = true
                    onLog("车机密码校验通过，正在交互终端中执行命令")
                    out.reset()
                    stream.write("$command\nexit\n".toByteArray(Charsets.UTF_8))
                }
            }
            if (!isConnected) {
                throw IOException("ADB 连接已断开，命令未执行完成: $command")
            }
        } finally {
            stream.close()
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun execShellV2(command: String, timeoutMs: Long): String {
        val stream = openStream("shell,v2,raw:$command")
        val out = ByteArrayOutputStream()
        val deadline = System.currentTimeMillis() + timeoutMs
        var passwordSent = false
        var interactiveCmdSent = false
        var receivedExit = false
        try {
            while (true) {
                val remain = deadline - System.currentTimeMillis()
                if (remain <= 0) {
                    val partial = stripShellBanner(out.toString(Charsets.UTF_8.name())).trim()
                    val detail = if (partial.isNotEmpty()) "，已收到输出: ${partial.take(120)}" else ""
                    throw IOException("执行命令超时: $command$detail")
                }
                val hdr = try {
                    stream.readExact(5, remain.coerceAtMost(2_000))
                } catch (_: EOFException) {
                    break
                } catch (ioe: IOException) {
                    if (stream.isClosed) break
                    if (System.currentTimeMillis() >= deadline) {
                        val partial = stripShellBanner(out.toString(Charsets.UTF_8.name())).trim()
                        val detail = if (partial.isNotEmpty()) "，已收到输出: ${partial.take(120)}" else ""
                        throw IOException("执行命令超时: $command$detail", ioe)
                    }
                    continue
                }
                val pktId = hdr[0].toInt() and 0xFF
                val pktLen = ByteBuffer.wrap(hdr, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int
                val payload = if (pktLen > 0) {
                    stream.readExact(pktLen, (deadline - System.currentTimeMillis()).coerceAtLeast(1_000))
                } else {
                    ByteArray(0)
                }

                when (pktId) {
                    SHELL_V2_STDOUT, SHELL_V2_STDERR -> {
                        if (payload.isNotEmpty()) {
                            out.write(payload)
                            val textSoFar = out.toString(Charsets.UTF_8.name())
                            if (!passwordSent && looksLikePasswordPrompt(textSoFar)) {
                                val pwd = shellPasswordProvider().trim()
                                if (pwd.isEmpty()) {
                                    onLog("检测到车机要求 Shell 密码: ${textSoFar.trim().take(120)}")
                                    throw IOException("车机要求输入 ADB Shell 密码，请在「连接车机」中填写 Shell 密码后重试")
                                }
                                passwordSent = true
                                onLog("检测到车机密码提示，已自动发送 Shell 密码")
                                writeShellV2Stdin(stream, "$pwd\n".toByteArray(Charsets.UTF_8))
                                out.reset()
                            } else if (passwordSent && !interactiveCmdSent && looksLikeInteractiveShellPrompt(textSoFar)) {
                                interactiveCmdSent = true
                                onLog("车机密码校验通过，正在交互终端中执行命令")
                                out.reset()
                                writeShellV2Stdin(stream, "$command\nexit\n".toByteArray(Charsets.UTF_8))
                            }
                        }
                    }

                    SHELL_V2_EXIT -> {
                        receivedExit = true
                        break
                    }
                }
            }
            if (!receivedExit && !isConnected) {
                throw IOException("ADB 连接已断开，命令未执行完成: $command")
            }
        } finally {
            stream.close()
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun writeShellV2Stdin(stream: AdbStream, data: ByteArray) {
        val frame = ByteBuffer.allocate(5 + data.size).order(ByteOrder.LITTLE_ENDIAN)
            .put(SHELL_V2_STDIN.toByte())
            .putInt(data.size)
            .put(data)
            .array()
        stream.write(frame)
    }

    private fun looksLikePasswordPrompt(text: String): Boolean {
        val lower = text.lowercase()
        return lower.contains("password") ||
            lower.contains("passwd") ||
            lower.contains("verify") && lower.contains("input") ||
            lower.contains("passcode") ||
            text.contains("密码") ||
            text.contains("口令")
    }

    private fun looksLikeInteractiveShellPrompt(text: String): Boolean {
        val trimmed = text.trimEnd()
        return trimmed.endsWith(":/ $") ||
            trimmed.endsWith(":/ #") ||
            trimmed.endsWith(" $") ||
            trimmed.endsWith(" #") ||
            trimmed == "$" ||
            trimmed == "#"
    }

    /**
     * Pushes a local file to [remotePath] using ADB's standard sync:SEND protocol.
     * Respects peerMaxData and waits for OKAY flow-control per packet.
     */
    @Throws(IOException::class)
    fun pushFile(
        localFile: File,
        remotePath: String,
        mode: Int = 0x81A4, // 0100644
        isCancelled: () -> Boolean = { false },
        onProgress: (bytesSent: Long, totalBytes: Long, bytesPerSec: Long) -> Unit = { _, _, _ -> }
    ) {
        val totalBytes = localFile.length()
        if (totalBytes <= 0L) throw IOException("待推送的 APK 文件为空")
        val stream = openStream("sync:")
        try {
            val sendArg = "$remotePath,$mode".toByteArray(Charsets.UTF_8)
            val sendHeader = ByteBuffer.allocate(8 + sendArg.size).order(ByteOrder.LITTLE_ENDIAN)
                .put("SEND".toByteArray(Charsets.US_ASCII))
                .putInt(sendArg.size)
                .put(sendArg)
                .array()
            stream.write(sendHeader)

            val maxChunk = minOf(64 * 1024, (peerMaxData - 8).coerceAtLeast(2048))
            val readBuf = ByteArray(maxChunk)
            var sent = 0L
            val startTime = System.currentTimeMillis()
            var lastUiTime = 0L

            FileInputStream(localFile).use { fis ->
                while (true) {
                    if (isCancelled()) throw IOException("用户已取消推送")
                    val n = fis.read(readBuf)
                    if (n < 0) break
                    if (n == 0) continue

                    val frame = ByteBuffer.allocate(8 + n).order(ByteOrder.LITTLE_ENDIAN)
                        .put("DATA".toByteArray(Charsets.US_ASCII))
                        .putInt(n)
                        .put(readBuf, 0, n)
                        .array()
                    stream.write(frame)

                    sent += n
                    val now = System.currentTimeMillis()
                    if (now - lastUiTime >= 80 || sent == totalBytes) {
                        lastUiTime = now
                        val elapsedSec = ((now - startTime).coerceAtLeast(1L)) / 1000.0
                        val speed = (sent / elapsedSec).toLong()
                        onProgress(sent, totalBytes, speed)
                    }
                }
            }

            val mtimeSec = (localFile.lastModified() / 1000L).toInt()
            val doneFrame = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                .put("DONE".toByteArray(Charsets.US_ASCII))
                .putInt(mtimeSec)
                .array()
            stream.write(doneFrame)

            val resp = stream.readExact(8, 30_000)
            val tag = String(resp, 0, 4, Charsets.US_ASCII)
            val arg = ByteBuffer.wrap(resp, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            if (tag == "FAIL") {
                val msgBytes = if (arg in 1..4096) stream.readExact(arg, 5_000) else ByteArray(0)
                val reason = msgBytes.toString(Charsets.UTF_8)
                if (reason.contains("No space left on device", ignoreCase = true) ||
                    reason.contains("ENOSPC", ignoreCase = true)
                ) {
                    throw IOException(
                        "车机 /data 存储空间已满，无法写入安装包（请先到「辅助功能 → 车机清理」释放空间后重试）\n原始返回: $reason"
                    )
                }
                throw IOException("车机拒绝接收文件: $reason")
            }
            if (tag != "OKAY") {
                throw IOException("ADB sync 返回异常状态: $tag")
            }

            val quitFrame = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                .put("QUIT".toByteArray(Charsets.US_ASCII))
                .putInt(0)
                .array()
            runCatching { stream.write(quitFrame) }
        } finally {
            stream.close()
        }
    }

    /**
     * Pulls a remote file from the head-unit using ADB's standard sync:RECV protocol.
     * Returns total bytes written to [localFile].
     */
    @Throws(IOException::class)
    fun pullFile(
        remotePath: String,
        localFile: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (bytesReceived: Long, bytesPerSec: Long) -> Unit = { _, _ -> }
    ): Long {
        val stream = openStream("sync:")
        try {
            val pathBytes = remotePath.toByteArray(Charsets.UTF_8)
            val recvHeader = ByteBuffer.allocate(8 + pathBytes.size).order(ByteOrder.LITTLE_ENDIAN)
                .put("RECV".toByteArray(Charsets.US_ASCII))
                .putInt(pathBytes.size)
                .put(pathBytes)
                .array()
            stream.write(recvHeader)

            localFile.parentFile?.mkdirs()
            var received = 0L
            val startTime = System.currentTimeMillis()
            var lastUiTime = 0L

            FileOutputStream(localFile, false).use { fos ->
                while (true) {
                    if (isCancelled()) throw IOException("用户已取消拉取")
                    val hdr = stream.readExact(8, 30_000)
                    val tag = String(hdr, 0, 4, Charsets.US_ASCII)
                    val len = ByteBuffer.wrap(hdr, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                    when (tag) {
                        "DATA" -> {
                            if (len < 0 || len > 4 * 1024 * 1024) {
                                throw IOException("ADB sync DATA 块长度异常: $len")
                            }
                            if (len > 0) {
                                val chunk = stream.readExact(len, 30_000)
                                fos.write(chunk)
                                received += len
                                val now = System.currentTimeMillis()
                                if (now - lastUiTime >= 100) {
                                    lastUiTime = now
                                    val elapsedSec = ((now - startTime).coerceAtLeast(1L)) / 1000.0
                                    onProgress(received, (received / elapsedSec).toLong())
                                }
                            }
                        }
                        "DONE" -> {
                            fos.flush()
                            val elapsedSec = ((System.currentTimeMillis() - startTime).coerceAtLeast(1L)) / 1000.0
                            onProgress(received, (received / elapsedSec).toLong())
                            break
                        }
                        "FAIL" -> {
                            val msgBytes = if (len in 1..4096) stream.readExact(len, 5_000) else ByteArray(0)
                            val reason = msgBytes.toString(Charsets.UTF_8)
                            throw IOException("车机拒绝读取文件 ($remotePath): $reason")
                        }
                        else -> {
                            throw IOException("ADB sync RECV 返回未知状态: $tag")
                        }
                    }
                }
            }

            val quitFrame = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                .put("QUIT".toByteArray(Charsets.US_ASCII))
                .putInt(0)
                .array()
            runCatching { stream.write(quitFrame) }
            return received
        } finally {
            stream.close()
        }
    }

    /**
     * Switches remote `adbd` into TCP/IP listening mode on [port] (equivalent to `adb tcpip 5555`).
     * Must be invoked over an active ADB connection (typically USB OTG).
     */
    @Throws(IOException::class)
    fun enableTcpip(port: Int = 5555, timeoutMs: Long = 10_000): String {
        val stream = openStream("tcpip:$port", timeoutMs)
        val out = ByteArrayOutputStream()
        val deadline = System.currentTimeMillis() + timeoutMs
        try {
            while (true) {
                val remain = deadline - System.currentTimeMillis()
                if (remain <= 0) break
                val chunk = stream.readChunk(remain.coerceAtMost(1_500))
                if (chunk == null) {
                    if (stream.isClosed) break
                    continue
                }
                if (chunk.isEmpty()) break
                out.write(chunk)
            }
        } finally {
            stream.close()
        }
        val text = out.toString(Charsets.UTF_8.name()).trim()
        if (text.contains("error", ignoreCase = true) ||
            text.contains("cannot", ignoreCase = true) ||
            text.contains("failed", ignoreCase = true)
        ) {
            throw IOException("开启无线 ADB 失败: $text")
        }
        return text.ifEmpty { "restarting in TCP mode port: $port" }
    }

    /**
     * Queries the head-unit's current LAN/hotspot IPv4 address (preferring wlan0 -> ap0 -> any private IPv4).
     */
    fun getDeviceWifiIp(): String? {
        val raw = runCatching {
            execShell(
                "echo ===WLAN===; ip -f inet addr show wlan0 2>/dev/null; " +
                    "echo ===AP===; ip -f inet addr show ap0 2>/dev/null; " +
                    "echo ===ALL===; ip -f inet addr show 2>/dev/null",
                timeoutMs = 8_000
            )
        }.getOrDefault("")
        return extractPreferredIpv4(raw)
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            streams.values.forEach { it.onRemoteClose() }
            streams.clear()
            runCatching { transport.close() }
        }
    }

    inner class AdbStream(val localId: Int) : Closeable {
        @Volatile
        private var remoteId: Int = 0

        @Volatile
        var isClosed: Boolean = false
            private set

        private val openLatch = CountDownLatch(1)
        private val writeReady = LinkedBlockingQueue<Boolean>()
        private val readQueue = LinkedBlockingQueue<ByteArray>()
        private var readLeftover: ByteArray? = null
        private var readLeftoverOffset = 0

        internal fun onOkay(peerRemoteId: Int) {
            if (remoteId == 0) {
                remoteId = peerRemoteId
                openLatch.countDown()
            } else {
                writeReady.offer(true)
            }
        }

        internal fun onData(data: ByteArray) {
            if (data.isNotEmpty()) {
                readQueue.offer(data)
            }
        }

        internal fun onRemoteClose() {
            isClosed = true
            openLatch.countDown()
            writeReady.offer(false)
            readQueue.offer(ByteArray(0))
        }

        internal fun awaitOpen(timeoutMs: Long): Boolean {
            val ok = openLatch.await(timeoutMs, TimeUnit.MILLISECONDS)
            return ok && remoteId != 0
        }

        @Throws(IOException::class)
        fun write(data: ByteArray) {
            var offset = 0
            while (offset < data.size) {
                if (isClosed || closed.get()) throw IOException("ADB 通道已断开")
                val size = (data.size - offset).coerceAtMost(peerMaxData)
                val slice = if (offset == 0 && size == data.size) {
                    data
                } else {
                    data.copyOfRange(offset, offset + size)
                }
                writeReady.clear()
                transport.writePacket(AdbPacket(AdbProtocol.A_WRTE, localId, remoteId, slice))
                val ack = writeReady.poll(30, TimeUnit.SECONDS)
                if (ack != true) {
                    throw IOException("ADB 数据写入等待确认超时或连接已断开")
                }
                offset += size
            }
        }

        fun readChunk(timeoutMs: Long): ByteArray? {
            readLeftover?.let { buf ->
                val slice = buf.copyOfRange(readLeftoverOffset, buf.size)
                readLeftover = null
                readLeftoverOffset = 0
                return slice
            }
            return readQueue.poll(timeoutMs, TimeUnit.MILLISECONDS)
        }

        @Throws(IOException::class)
        fun readExact(length: Int, timeoutMs: Long): ByteArray {
            val out = ByteArray(length)
            var filled = 0
            val deadline = System.currentTimeMillis() + timeoutMs
            while (filled < length) {
                val buf = readLeftover
                if (buf != null) {
                    val avail = buf.size - readLeftoverOffset
                    val take = avail.coerceAtMost(length - filled)
                    System.arraycopy(buf, readLeftoverOffset, out, filled, take)
                    filled += take
                    readLeftoverOffset += take
                    if (readLeftoverOffset >= buf.size) {
                        readLeftover = null
                        readLeftoverOffset = 0
                    }
                    continue
                }
                val remain = deadline - System.currentTimeMillis()
                if (remain <= 0) throw IOException("读取 ADB 响应超时")
                val next = readQueue.poll(remain, TimeUnit.MILLISECONDS)
                    ?: throw IOException("读取 ADB 响应超时")
                if (next.isEmpty()) throw EOFException("ADB 通道已关闭")
                readLeftover = next
                readLeftoverOffset = 0
            }
            return out
        }

        override fun close() {
            if (!isClosed) {
                isClosed = true
                streams.remove(localId)
                if (remoteId != 0 && !closed.get()) {
                    runCatching {
                        transport.writePacket(AdbPacket(AdbProtocol.A_CLSE, localId, remoteId))
                    }
                }
            }
        }
    }

    companion object {
        private const val SHELL_V2_STDIN = 0
        private const val SHELL_V2_STDOUT = 1
        private const val SHELL_V2_STDERR = 2
        private const val SHELL_V2_EXIT = 3

        private val INET_IPV4_RE = Regex("""\binet\s+(\d{1,3}(?:\.\d{1,3}){3})/\d+""")

        /**
         * 部分车机 ADB Shell 包装脚本会在输出前附加 `verify success!` 提示行，这里统一剔除，
         * 避免污染命令解析或触发误判。
         */
        fun stripShellBanner(raw: String): String {
            if (raw.isEmpty() || !raw.contains("verify success!", ignoreCase = true)) return raw
            val cleaned = raw.replace("\r\n", "\n")
                .split('\n')
                .mapNotNull { line ->
                    val t = line.trim()
                    when {
                        t.equals("verify success!", ignoreCase = true) -> null
                        t.startsWith("verify success!", ignoreCase = true) ->
                            t.substring("verify success!".length).trimStart().takeIf { it.isNotEmpty() }
                        else -> line
                    }
                }
                .joinToString("\n")
            return if (cleaned.isBlank()) "" else cleaned
        }

        /**
         * Extracts the best LAN IPv4 address from multi-section `ip -f inet addr show` output,
         * prioritizing `wlan0`, then `ap0` (hotspot), then any RFC1918 site-local IPv4.
         */
        fun extractPreferredIpv4(raw: String): String? {
            var section = "ALL"
            var wlanIp: String? = null
            var apIp: String? = null
            var otherPrivateIp: String? = null

            raw.lineSequence().forEach { line ->
                val t = line.trim()
                when (t) {
                    "===WLAN===" -> section = "WLAN"
                    "===AP===" -> section = "AP"
                    "===ALL===" -> section = "ALL"
                    else -> {
                        val ip = INET_IPV4_RE.find(t)?.groupValues?.getOrNull(1) ?: return@forEach
                        if (ip.startsWith("127.") || ip == "0.0.0.0") return@forEach
                        if (!isPrivateIpv4(ip)) return@forEach
                        when (section) {
                            "WLAN" -> if (wlanIp == null) wlanIp = ip
                            "AP" -> if (apIp == null) apIp = ip
                            else -> if (otherPrivateIp == null) otherPrivateIp = ip
                        }
                    }
                }
            }
            return wlanIp ?: apIp ?: otherPrivateIp
        }

        private fun isPrivateIpv4(ip: String): Boolean {
            val parts = ip.split('.').mapNotNull { it.toIntOrNull() }
            if (parts.size != 4 || parts.any { it !in 0..255 }) return false
            return parts[0] == 10 ||
                (parts[0] == 192 && parts[1] == 168) ||
                (parts[0] == 172 && parts[1] in 16..31)
        }
    }
}
