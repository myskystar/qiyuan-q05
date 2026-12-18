package com.qiyuanq05.helper.adb

import android.net.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class ApkUploadAck(
    val sessionId: Int,
    val message: String
)

data class AudioUploadAck(
    val category: String,
    val categoryTitle: String,
    val fileName: String,
    val relPath: String,
    val message: String
)

data class ApkInstallPollResult(
    val status: String, // pending / success / aborted / failed / idle
    val packageName: String,
    val message: String
)

data class CubeLanInfo(
    val host: String,
    val port: Int,
    val carModel: String,
    val version: String,
    val readLogsGranted: Boolean,
    val capturing: Boolean,
    val logFileCount: Int,
    val logTotalBytes: Long,
    val logPendingBytes: Long,
    val lastUpload: String,
    val adbTcpPort: String
)

/**
 * Pure Wi-Fi LAN HTTP client talking directly to 启源魔方's embedded LAN service (port 15217).
 * Enables zero-USB / zero-ADB log export and wireless transfer of already-signed APKs.
 */
object CubeLanClient {

    const val DEFAULT_PORT = 15217

    fun parseHostPort(rawInput: String): Pair<String, Int>? {
        val cleaned = rawInput.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .substringBefore('/')
        if (cleaned.isEmpty()) return null
        val colon = cleaned.lastIndexOf(':')
        return if (colon > 0) {
            val h = cleaned.substring(0, colon).trim()
            val p = cleaned.substring(colon + 1).trim().toIntOrNull() ?: return null
            if (h.isEmpty() || p !in 1..65535) null else h to p
        } else {
            cleaned to DEFAULT_PORT
        }
    }

    private fun openHttp(url: URL, network: Network?): HttpURLConnection {
        return (if (network != null) network.openConnection(url) else url.openConnection()) as HttpURLConnection
    }

    fun probe(host: String, port: Int = DEFAULT_PORT, timeoutMs: Int = 3_000, network: Network? = null): CubeLanInfo? {
        var conn: HttpURLConnection? = null
        return try {
            conn = openHttp(URL("http://$host:$port/api/info"), network).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
            }
            if (conn.responseCode != 200) return null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            if (!json.optBoolean("ok", false)) return null
            CubeLanInfo(
                host = host,
                port = port,
                carModel = json.optString("car_model", "Q05"),
                version = json.optString("version", ""),
                readLogsGranted = json.optBoolean("read_logs_granted", false),
                capturing = json.optBoolean("capturing", false),
                logFileCount = json.optInt("log_file_count", 0),
                logTotalBytes = json.optLong("log_total_bytes", 0L),
                logPendingBytes = json.optLong("log_pending_bytes", 0L),
                lastUpload = json.optString("last_upload", ""),
                adbTcpPort = json.optString("adb_tcp_port", "")
            )
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun scanLanForCubes(port: Int = DEFAULT_PORT): List<CubeLanInfo> = withContext(Dispatchers.IO) {
        // Fast path: < 250ms UDP broadcast discovery when 启源魔方 push/LAN is active
        val udpHits = CubeDirectPushManager.discoverViaUdp(700L)
        if (udpHits.isNotEmpty()) {
            val probed = coroutineScope {
                udpHits.map { h -> async { probe(h.host, h.port, timeoutMs = 2_000) } }.awaitAll().filterNotNull()
            }
            if (probed.isNotEmpty()) return@withContext probed
        }
        val endpoints = LanScanner.scanAdbEndpoints(port)
        if (endpoints.isEmpty()) return@withContext emptyList()
        coroutineScope {
            endpoints.map { ep ->
                async {
                    val host = ep.substringBefore(':')
                    probe(host, port, timeoutMs = 2_500)
                }
            }.awaitAll().filterNotNull()
        }
    }

    fun pushClipboardText(host: String, port: Int = DEFAULT_PORT, text: String, network: Network? = null): Boolean {
        if (text.isBlank()) return false
        var conn: HttpURLConnection? = null
        return try {
            val payload = JSONObject().put("text", text).toString().toByteArray(Charsets.UTF_8)
            conn = openHttp(URL("http://$host:$port/api/clipboard"), network).apply {
                requestMethod = "POST"
                connectTimeout = 2_500
                readTimeout = 3_000
                doOutput = true
                setFixedLengthStreamingMode(payload.size)
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            conn.outputStream.use { it.write(payload); it.flush() }
            conn.responseCode == 200
        } catch (_: Throwable) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    fun pollInstallStatus(
        host: String,
        port: Int = DEFAULT_PORT,
        sessionId: Int,
        network: Network? = null
    ): ApkInstallPollResult? {
        var conn: HttpURLConnection? = null
        return try {
            conn = openHttp(URL("http://$host:$port/api/apk/status?sid=$sessionId"), network).apply {
                requestMethod = "GET"
                connectTimeout = 2_500
                readTimeout = 2_500
            }
            if (conn.responseCode != 200) return null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val j = JSONObject(body)
            if (!j.optBoolean("ok", false)) return null
            ApkInstallPollResult(
                status = j.optString("status", "pending"),
                packageName = j.optString("package_name", ""),
                message = j.optString("message", "")
            )
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    @Throws(IOException::class)
    fun downloadLogsZip(
        host: String,
        port: Int = DEFAULT_PORT,
        destFile: File,
        onProgress: (bytesReceived: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Long {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL("http://$host:$port/api/logs/export.zip").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 60_000
            }
            val code = conn.responseCode
            if (code != 200) {
                throw IOException("魔方局域网返回 HTTP $code")
            }
            val total = conn.contentLengthLong
            destFile.parentFile?.mkdirs()
            var received = 0L
            BufferedInputStream(conn.inputStream, 32 * 1024).use { input ->
                FileOutputStream(destFile, false).use { fos ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        fos.write(buf, 0, n)
                        received += n
                        onProgress(received, total)
                    }
                    fos.flush()
                }
            }
            return received
        } finally {
            conn?.disconnect()
        }
    }

    @Throws(IOException::class)
    fun uploadSignedApk(
        host: String,
        port: Int = DEFAULT_PORT,
        signedApk: File,
        displayFileName: String,
        token: String = "",
        network: Network? = null,
        onProgress: (bytesSent: Long, totalBytes: Long, bytesPerSec: Long) -> Unit = { _, _, _ -> }
    ): String = uploadSignedApkDetailed(host, port, signedApk, displayFileName, token, network, onProgress).message

    @Throws(IOException::class)
    fun uploadSignedApkDetailed(
        host: String,
        port: Int = DEFAULT_PORT,
        signedApk: File,
        displayFileName: String,
        token: String = "",
        network: Network? = null,
        onProgress: (bytesSent: Long, totalBytes: Long, bytesPerSec: Long) -> Unit = { _, _, _ -> }
    ): ApkUploadAck {
        val total = signedApk.length()
        if (total <= 0L) throw IOException("待传输的 APK 为空")
        val encodedName = URLEncoder.encode(displayFileName, "UTF-8")
        val tokenQuery = if (token.isNotBlank()) "&token=${URLEncoder.encode(token, "UTF-8")}" else ""
        var conn: HttpURLConnection? = null
        try {
            conn = openHttp(URL("http://$host:$port/api/apk/stream?name=$encodedName$tokenQuery"), network).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 90_000
                doOutput = true
                setFixedLengthStreamingMode(total)
                setRequestProperty("Content-Type", "application/vnd.android.package-archive")
            }
            var sent = 0L
            val start = System.currentTimeMillis()
            var lastUi = 0L
            conn.outputStream.use { os ->
                FileInputStream(signedApk).use { fis ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = fis.read(buf)
                        if (n <= 0) break
                        os.write(buf, 0, n)
                        sent += n
                        val now = System.currentTimeMillis()
                        if (now - lastUi >= 80 || sent == total) {
                            lastUi = now
                            val sec = ((now - start).coerceAtLeast(1L)) / 1000.0
                            onProgress(sent, total, (sent / sec).toLong())
                        }
                    }
                }
                os.flush()
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code == 200) {
                val json = runCatching { JSONObject(body) }.getOrNull()
                if (json?.optBoolean("ok", false) == true) {
                    return ApkUploadAck(
                        sessionId = json.optInt("session_id", -1),
                        message = json.optString("message", "接收完成，请在车机屏幕点击「安装」或「取消」")
                    )
                }
                throw IOException(json?.optString("error") ?: "车机魔方返回异常: $body")
            }
            throw IOException("车机魔方接收失败 (HTTP $code): ${body.take(160)}")
        } finally {
            conn?.disconnect()
        }
    }

    @Throws(IOException::class)
    fun uploadAudioFile(
        host: String,
        port: Int = DEFAULT_PORT,
        audioFile: File,
        categoryId: String,
        displayFileName: String,
        token: String = "",
        network: Network? = null,
        onProgress: (bytesSent: Long, totalBytes: Long, bytesPerSec: Long) -> Unit = { _, _, _ -> }
    ): AudioUploadAck {
        val total = audioFile.length()
        if (total <= 0L) throw IOException("待传输的音频文件为空")
        val encodedCat = URLEncoder.encode(categoryId, "UTF-8")
        val encodedName = URLEncoder.encode(displayFileName, "UTF-8")
        val tokenQuery = if (token.isNotBlank()) "&token=${URLEncoder.encode(token, "UTF-8")}" else ""
        var conn: HttpURLConnection? = null
        try {
            conn = openHttp(
                URL("http://$host:$port/api/audio/upload?cat=$encodedCat&name=$encodedName$tokenQuery"),
                network
            ).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 60_000
                doOutput = true
                setFixedLengthStreamingMode(total)
                setRequestProperty("Content-Type", "application/octet-stream")
            }
            var sent = 0L
            val start = System.currentTimeMillis()
            var lastUi = 0L
            conn.outputStream.use { os ->
                FileInputStream(audioFile).use { fis ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = fis.read(buf)
                        if (n <= 0) break
                        os.write(buf, 0, n)
                        sent += n
                        val now = System.currentTimeMillis()
                        if (now - lastUi >= 60 || sent == total) {
                            lastUi = now
                            val sec = ((now - start).coerceAtLeast(1L)) / 1000.0
                            onProgress(sent, total, (sent / sec).toLong())
                        }
                    }
                }
                os.flush()
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code == 200) {
                val json = runCatching { JSONObject(body) }.getOrNull()
                if (json?.optBoolean("ok", false) == true) {
                    return AudioUploadAck(
                        category = json.optString("category", categoryId),
                        categoryTitle = json.optString("category_title", ""),
                        fileName = json.optString("file_name", displayFileName),
                        relPath = json.optString("rel_path", ""),
                        message = json.optString("message", "音效已送达车机对应分类目录")
                    )
                }
                throw IOException(json?.optString("error") ?: "车机魔方返回异常: $body")
            }
            if (code == 404) {
                throw IOException("车机端启源魔方版本较旧，请先更新启源魔方后再推送音效")
            }
            throw IOException("音效推送失败 (HTTP $code): ${body.take(160)}")
        } finally {
            conn?.disconnect()
        }
    }
}
