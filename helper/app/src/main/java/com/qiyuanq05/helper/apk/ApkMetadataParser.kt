package com.qiyuanq05.helper.apk

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.io.FileOutputStream

data class SelectedApkInfo(
    val sourceUri: Uri,
    val cachedFile: File,
    val displayFileName: String,
    val appLabel: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val fileSizeBytes: Long,
    val iconBitmap: Bitmap?,
    val packerResult: PackerDetectionResult
)

object ApkMetadataParser {

    fun importAndInspect(context: Context, uri: Uri): SelectedApkInfo {
        val fileName = resolveFileName(context, uri)
        val cacheDir = File(context.cacheDir, "apk_work").apply { mkdirs() }
        // Clean previous temporary APKs to avoid storage buildup
        cacheDir.listFiles()?.forEach { runCatching { it.delete() } }

        val targetFile = File(cacheDir, "input_${System.currentTimeMillis()}.apk")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(targetFile).use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
            }
        } ?: throw IllegalStateException("无法读取所选 APK 文件，请重试")

        return inspectApkFile(context, targetFile, fileName, uri)
    }

    fun importBundledAsset(
        context: Context,
        assetName: String,
        displayFileName: String
    ): SelectedApkInfo {
        val cacheDir = File(context.cacheDir, "apk_work").apply { mkdirs() }
        cacheDir.listFiles()?.forEach { runCatching { it.delete() } }

        val targetFile = File(cacheDir, "bundled_${System.currentTimeMillis()}.apk")
        try {
            context.assets.open(assetName).use { input ->
                FileOutputStream(targetFile).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            }
        } catch (e: java.io.FileNotFoundException) {
            throw IllegalStateException(
                "未内置启源魔方安装包（assets/$assetName 不存在）。请先运行 cube/build_apk.py 生成，或在首页手动选择 APK 安装",
                e
            )
        }
        return inspectApkFile(
            context = context,
            targetFile = targetFile,
            fileName = displayFileName,
            sourceUri = Uri.parse("asset:///$assetName")
        )
    }

    fun readBundledAssetVersion(context: Context, assetName: String): String? {
        val tmp = File(context.cacheDir, "probe_bundled_ver.apk")
        return try {
            context.assets.open(assetName).use { input ->
                FileOutputStream(tmp).use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
            }
            val ver = context.packageManager.getPackageArchiveInfo(tmp.absolutePath, 0)
                ?.versionName
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            ver?.let { if (it.startsWith("v", ignoreCase = true)) it else "v$it" }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { tmp.delete() }
        }
    }

    private fun inspectApkFile(
        context: Context,
        targetFile: File,
        fileName: String,
        sourceUri: Uri
    ): SelectedApkInfo {
        val pm = context.packageManager
        val pkgInfo = pm.getPackageArchiveInfo(
            targetFile.absolutePath,
            PackageManager.GET_META_DATA
        ) ?: throw IllegalArgumentException("所选文件不是有效的 Android APK 安装包")

        val appInfo = pkgInfo.applicationInfo
        var label = fileName.removeSuffix(".apk")
        var iconBitmap: Bitmap? = null
        var minSdk = 21
        var targetSdk = 30
        var appClassName: String? = null

        if (appInfo != null) {
            appInfo.sourceDir = targetFile.absolutePath
            appInfo.publicSourceDir = targetFile.absolutePath
            label = runCatching { pm.getApplicationLabel(appInfo).toString() }
                .getOrNull()?.takeIf { it.isNotBlank() } ?: label
            iconBitmap = runCatching { drawableToBitmap(pm.getApplicationIcon(appInfo)) }.getOrNull()
            minSdk = appInfo.minSdkVersion.takeIf { it > 0 } ?: 21
            targetSdk = appInfo.targetSdkVersion.takeIf { it > 0 } ?: 30
            appClassName = appInfo.className
        }

        val packerResult = ApkPackerDetector.detect(targetFile, appClassName)

        return SelectedApkInfo(
            sourceUri = sourceUri,
            cachedFile = targetFile,
            displayFileName = fileName,
            appLabel = label,
            packageName = pkgInfo.packageName.ifBlank { "unknown.package" },
            versionName = pkgInfo.versionName ?: "1.0",
            versionCode = PackageInfoCompat.getLongVersionCode(pkgInfo),
            minSdk = minSdk,
            targetSdk = targetSdk,
            fileSizeBytes = targetFile.length(),
            iconBitmap = iconBitmap,
            packerResult = packerResult
        )
    }

    private fun resolveFileName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = cursor.getString(idx)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "app.apk"
    }

    private fun drawableToBitmap(drawable: Drawable): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return drawable.bitmap
        }
        val size = 144
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap
    }
}
