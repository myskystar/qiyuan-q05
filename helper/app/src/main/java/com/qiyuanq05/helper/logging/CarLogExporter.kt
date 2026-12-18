package com.qiyuanq05.helper.logging

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.qiyuanq05.helper.adb.AdbClient
import com.qiyuanq05.helper.adb.CubeLanClient
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class CarLogExportResult(
    val displayPath: String,
    val fileName: String,
    val contentUri: Uri,
    val sizeBytes: Long,
    val fileCount: Int,
    val channel: String
)

/**
 * Exports locally retained full vehicle logs from 启源魔方 (`/sdcard/Android/data/com.qiyuanq05.cube/files/car_logs/`)
 * into the phone's public `Download/QiyuanLogs/` directory via either:
 * 1. Active ADB connection (USB OTG or Wi-Fi ADB), or
 * 2. Pure Wi-Fi LAN connection to 启源魔方's embedded HTTP server (port 15217, zero ADB required).
 */
object CarLogExporter {

    const val REMOTE_CUBE_FILES_DIR = "/storage/emulated/0/Android/data/com.qiyuanq05.cube/files"
    const val REMOTE_CUBE_LOG_DIR = "$REMOTE_CUBE_FILES_DIR/car_logs"
    private val CANDIDATE_REMOTE_DIRS = listOf(
        "/storage/emulated/0/Android/data/com.qiyuanq05.cube/files" to "car_logs",
        "/sdcard/Android/data/com.qiyuanq05.cube/files" to "car_logs",
        "/storage/emulated/0/Download" to "QiyuanCubeLogs",
        "/sdcard/Download" to "QiyuanCubeLogs"
    )
    private const val REMOTE_TMP_ARCHIVE = "/data/local/tmp/qiyuan_cube_logs_export.tar.gz"

    @Throws(IOException::class)
    fun exportOverAdb(
        context: Context,
        client: AdbClient,
        carModel: String,
        onProgress: (String) -> Unit = {}
    ): CarLogExportResult {
        onProgress("正在检查车机内置存储魔方日志目录…")
        var matchedParent = REMOTE_CUBE_FILES_DIR
        var matchedFolder = "car_logs"
        var logFiles: List<String> = emptyList()

        for ((parentDir, folderName) in CANDIDATE_REMOTE_DIRS) {
            val fullDir = "$parentDir/$folderName"
            val listOut = client.execShell("ls -1 '$fullDir' 2>/dev/null", timeoutMs = 12_000)
            val found = listOut.lineSequence()
                .map { it.trim() }
                .filter { it.startsWith("car_") && it.endsWith(".log") }
                .sorted()
                .toList()
            if (found.isNotEmpty()) {
                matchedParent = parentDir
                matchedFolder = folderName
                logFiles = found
                break
            }
        }

        if (logFiles.isEmpty()) {
            throw IOException(
                "车机内置存储 $REMOTE_CUBE_LOG_DIR 下暂无日志文件（请先安装并打开一次最新版「启源魔方」以启用内置存储全量日志采集）"
            )
        }

        val remoteDir = "$matchedParent/$matchedFolder"
        val safeModel = CarModelUtils.sanitizeCarModel(carModel)
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val tmpDir = File(context.cacheDir, "car_log_export_$ts").apply { mkdirs() }

        try {
            // Fast path: pack on head-unit with tar -czf and pull single compressed archive
            onProgress("正在车机端打包 ${logFiles.size} 个全量日志文件…")
            val packOut = client.execShell(
                "rm -f $REMOTE_TMP_ARCHIVE; tar -czf $REMOTE_TMP_ARCHIVE -C '$matchedParent' '$matchedFolder' 2>&1 && ls -l $REMOTE_TMP_ARCHIVE",
                timeoutMs = 60_000
            )
            val tarReady = packOut.contains("qiyuan_cube_logs_export.tar.gz") &&
                !packOut.contains("not found", ignoreCase = true)

            if (tarReady) {
                val localTar = File(tmpDir, "export.tar.gz")
                val pulledBytes = try {
                    client.pullFile(
                        remotePath = REMOTE_TMP_ARCHIVE,
                        localFile = localTar,
                        onProgress = { rec, spd ->
                            onProgress("正在拉取日志压缩包：${formatBytes(rec)} (${formatBytes(spd)}/s)")
                        }
                    )
                } finally {
                    runCatching { client.execShell("rm -f $REMOTE_TMP_ARCHIVE", timeoutMs = 8_000) }
                }

                if (pulledBytes > 0L && localTar.length() > 0L) {
                    val fileName = "${safeModel}_魔方全量日志_${ts}.tar.gz"
                    val uri = saveToPublicDownloads(context, localTar, fileName, "application/gzip")
                    return CarLogExportResult(
                        displayPath = "Download/QiyuanLogs/$fileName",
                        fileName = fileName,
                        contentUri = uri,
                        sizeBytes = localTar.length(),
                        fileCount = logFiles.size,
                        channel = "ADB"
                    )
                }
            }

            // Fallback path: pull each .log file individually and zip cleanly on the phone
            val localZip = File(tmpDir, "export.zip")
            ZipOutputStream(BufferedOutputStream(FileOutputStream(localZip), 32 * 1024)).use { zos ->
                logFiles.forEachIndexed { idx, name ->
                    val tmpLog = File(tmpDir, name)
                    onProgress("正在拉取 (${idx + 1}/${logFiles.size}): $name")
                    client.pullFile(
                        remotePath = "$remoteDir/$name",
                        localFile = tmpLog
                    )
                    if (tmpLog.exists() && tmpLog.length() > 0L) {
                        zos.putNextEntry(ZipEntry("car_logs/$name"))
                        FileInputStream(tmpLog).use { fis ->
                            fis.copyTo(zos, 32 * 1024)
                        }
                        zos.closeEntry()
                    }
                    tmpLog.delete()
                }
                zos.finish()
            }

            val fileName = "${safeModel}_魔方全量日志_${ts}.zip"
            val uri = saveToPublicDownloads(context, localZip, fileName, "application/zip")
            return CarLogExportResult(
                displayPath = "Download/QiyuanLogs/$fileName",
                fileName = fileName,
                contentUri = uri,
                sizeBytes = localZip.length(),
                fileCount = logFiles.size,
                channel = "ADB"
            )
        } finally {
            runCatching { tmpDir.deleteRecursively() }
        }
    }

    @Throws(IOException::class)
    fun exportOverLan(
        context: Context,
        host: String,
        port: Int = CubeLanClient.DEFAULT_PORT,
        carModel: String,
        onProgress: (String) -> Unit = {}
    ): CarLogExportResult {
        onProgress("正在通过局域网连接魔方 ($host:$port)…")
        val info = CubeLanClient.probe(host, port, timeoutMs = 4_000)
            ?: throw IOException("无法连接车机启源魔方局域网服务 ($host:$port)，请确认同 Wi-Fi/热点且魔方已开启局域网服务")

        val safeModel = CarModelUtils.sanitizeCarModel(info.carModel.ifBlank { carModel })
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val tmpZip = File(context.cacheDir, "lan_export_${ts}.zip")
        try {
            val bytes = CubeLanClient.downloadLogsZip(
                host = host,
                port = port,
                destFile = tmpZip,
                onProgress = { rec, total ->
                    val progressText = if (total > 0L) {
                        "${formatBytes(rec)} / ${formatBytes(total)}"
                    } else {
                        formatBytes(rec)
                    }
                    onProgress("正在局域网下载魔方全量日志：$progressText")
                }
            )
            if (bytes <= 0L) {
                throw IOException("下载的魔方日志包为空")
            }
            val fileName = "${safeModel}_魔方全量日志_${ts}.zip"
            val uri = saveToPublicDownloads(context, tmpZip, fileName, "application/zip")
            return CarLogExportResult(
                displayPath = "Download/QiyuanLogs/$fileName",
                fileName = fileName,
                contentUri = uri,
                sizeBytes = tmpZip.length(),
                fileCount = info.logFileCount,
                channel = "Wi-Fi 局域网"
            )
        } finally {
            runCatching { tmpZip.delete() }
        }
    }

    @Throws(IOException::class)
    private fun saveToPublicDownloads(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String
    ): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, displayName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/QiyuanLogs")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("无法在手机 Download/QiyuanLogs 创建导出文件")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out, 32 * 1024)
                }
                out.flush()
            } ?: throw IOException("无法写入导出文件流")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return uri
        } catch (e: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            if (e is IOException) throw e
            throw IOException("保存导出日志失败: ${e.message}", e)
        }
    }

    private fun formatBytes(bytes: Long): String {
        return when {
            bytes >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
            bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            else -> "$bytes B"
        }
    }
}
