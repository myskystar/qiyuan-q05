package com.qiyuanq05.helper.logging

import com.qiyuanq05.helper.adb.AdbClient
import java.util.Locale

/**
 * 车型标识工具：仅用于本地日志导出文件的命名与展示，不涉及任何网络上报。
 */
object CarModelUtils {

    private val MODEL_SAFE_RE = Regex("[^A-Za-z0-9._-]+")
    private val MODEL_TAG_RE = Regex("(S\\d{3}[A-Z0-9_]*|C\\d{3}[A-Z0-9_]*|A\\d{2}[A-Z0-9_]*|Q\\d{2}[A-Z0-9_]*)")

    fun sanitizeCarModel(raw: String?): String {
        val cleaned = raw?.trim().orEmpty()
            .replace(MODEL_SAFE_RE, "_")
            .trim('.', '_', '-')
        if (cleaned.isEmpty()) return "UNKNOWN_CAR"
        return cleaned.take(64)
    }

    /** 通过 ADB 读取车机属性，生成与启源魔方一致的车型标识（仅本地使用）。 */
    fun detectCarModelFromAdb(client: AdbClient, fallbackModel: String): String {
        val out = runCatching {
            client.execShell(
                "echo D=$(getprop ro.build.display.id); echo M=$(getprop ro.product.model); echo P=$(getprop ro.product.name)",
                timeoutMs = 5_000
            )
        }.getOrDefault("")

        var display = ""
        var model = fallbackModel.trim()
        var product = ""
        out.lineSequence().forEach { line ->
            val t = line.trim()
            when {
                t.startsWith("D=") -> display = t.removePrefix("D=").trim()
                t.startsWith("M=") -> t.removePrefix("M=").trim().takeIf { it.isNotEmpty() }?.let { model = it }
                t.startsWith("P=") -> product = t.removePrefix("P=").trim()
            }
        }

        val tag = extractOEMTag(display).ifEmpty { extractOEMTag(product) }
        val combined = when {
            tag.isNotEmpty() && model.isNotEmpty() && !model.contains(tag, ignoreCase = true) -> "${tag}_$model"
            tag.isNotEmpty() -> tag
            model.isNotEmpty() -> model
            product.isNotEmpty() -> product
            else -> "UNKNOWN_CAR"
        }
        return sanitizeCarModel(combined)
    }

    private fun extractOEMTag(text: String): String {
        if (text.isBlank()) return ""
        return MODEL_TAG_RE.find(text.uppercase(Locale.US))?.groupValues?.getOrNull(1).orEmpty()
    }
}
