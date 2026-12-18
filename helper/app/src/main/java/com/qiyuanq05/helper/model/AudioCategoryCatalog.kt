package com.qiyuanq05.helper.model

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale

enum class PushContentMode(val label: String) {
    APK("推送应用"),
    AUDIO("推送音效")
}

data class AudioCategorySpec(
    val id: String,
    val group: String,
    val title: String,
    val relPath: String
) {
    val displayFolderPath: String get() = "/音效/$relPath"
}

data class SelectedAudioInfo(
    val fileName: String,
    val sizeBytes: Long,
    val cachedFile: File
)

/**
 * Mirror of 启源魔方's `SoundLibraryManager.CATEGORIES` (29 clean categorized folders under `/sdcard/音效/`).
 */
object AudioCategoryCatalog {

    const val DEFAULT_CATEGORY_ID = "avas"

    val CATEGORIES: List<AudioCategorySpec> = listOf(
        // 车外声音（灵犀随行）
        AudioCategorySpec("avas", "车外声音", "行人提醒", "行人提醒"),
        AudioCategorySpec("reverse", "车外声音", "倒车提示", "倒车提示"),
        AudioCategorySpec("megaphone", "车外声音", "车外喊话", "车外喊话"),

        // 智能播报 — 车门与安全
        AudioCategorySpec("door_fl", "车门与安全", "主驾车门", "智能播报/主驾车门"),
        AudioCategorySpec("door_fr", "车门与安全", "副驾车门", "智能播报/副驾车门"),
        AudioCategorySpec("door_rear", "车门与安全", "后排车门", "智能播报/后排车门"),
        AudioCategorySpec("trunk", "车门与安全", "后备箱尾门", "智能播报/后备箱尾门"),
        AudioCategorySpec("door_lock", "车门与安全", "车门落锁解锁", "智能播报/车门落锁解锁"),
        AudioCategorySpec("seatbelt", "车门与安全", "安全带", "智能播报/安全带"),
        AudioCategorySpec("window_open", "车门与安全", "未关车窗", "智能播报/未关车窗"),

        // 智能播报 — 智能辅助驾驶
        AudioCategorySpec("adas_l2", "智能辅助驾驶", "L2 辅助驾驶", "智能播报/L2辅助驾驶"),
        AudioCategorySpec("adas_acc", "智能辅助驾驶", "ACC 自适应巡航", "智能播报/ACC自适应巡航"),
        AudioCategorySpec("lane_depart", "智能辅助驾驶", "压线偏离报警", "智能播报/压线偏离报警"),
        AudioCategorySpec("lane_ready", "智能辅助驾驶", "L2 准许激活", "智能播报/L2准许激活"),
        AudioCategorySpec("hands_on", "智能辅助驾驶", "脱手接管方向盘", "智能播报/脱手接管方向盘"),
        AudioCategorySpec("front_start", "智能辅助驾驶", "前车起步", "智能播报/前车起步"),
        AudioCategorySpec("fcw_aeb", "智能辅助驾驶", "碰撞预警与急刹", "智能播报/碰撞预警与急刹"),
        AudioCategorySpec("hdc_esc", "智能辅助驾驶", "陡坡缓降与ESC", "智能播报/陡坡缓降与ESC"),

        // 智能播报 — 挡位与动力
        AudioCategorySpec("gear_shift", "挡位与动力", "换挡提醒", "智能播报/换挡提醒"),
        AudioCategorySpec("epb", "挡位与动力", "电子手刹", "智能播报/电子手刹"),
        AudioCategorySpec("auto_hold", "挡位与动力", "自动驻车", "智能播报/自动驻车"),
        AudioCategorySpec("engine_state", "挡位与动力", "发动机启停", "智能播报/发动机启停"),
        AudioCategorySpec("drive_mode", "挡位与动力", "驾驶模式", "智能播报/驾驶模式"),
        AudioCategorySpec("ignition", "挡位与动力", "车辆上下电", "智能播报/车辆上下电"),
        AudioCategorySpec("low_power", "挡位与动力", "低续航与低压", "智能播报/低续航与低压"),

        // 智能播报 — 灯光空调与告警
        AudioCategorySpec("hazard", "灯光空调与告警", "双闪警示灯", "智能播报/双闪警示灯"),
        AudioCategorySpec("lights", "灯光空调与告警", "远近光与夜间", "智能播报/远近光与夜间"),
        AudioCategorySpec("hvac_recirc", "灯光空调与告警", "空调内外循环", "智能播报/空调内外循环"),
        AudioCategorySpec("veh_warning", "灯光空调与告警", "车辆综合告警", "智能播报/车辆综合告警")
    )

    val GROUPS: List<String> = listOf(
        "车外声音",
        "车门与安全",
        "智能辅助驾驶",
        "挡位与动力",
        "灯光空调与告警"
    )

    fun findById(id: String?): AudioCategorySpec =
        CATEGORIES.firstOrNull { it.id == id } ?: CATEGORIES.first()

    fun isSupportedAudioFileName(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        val lower = name.lowercase(Locale.US)
        return lower.endsWith(".mp3") || lower.endsWith(".wav") || lower.endsWith(".ogg") ||
            lower.endsWith(".flac") || lower.endsWith(".m4a") || lower.endsWith(".aac")
    }

    @Throws(IOException::class)
    fun importPickedAudio(context: Context, uri: Uri): SelectedAudioInfo {
        val resolver = context.contentResolver
        var rawName = "custom_audio.mp3"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val n = c.getString(idx)?.trim().orEmpty()
                    if (n.isNotEmpty()) rawName = n
                }
            }
        }
        val cleanName = sanitizeFileName(rawName)
        if (!isSupportedAudioFileName(cleanName)) {
            throw IOException("仅支持 MP3 / WAV / OGG / FLAC / M4A / AAC 音频文件（当前：$cleanName）")
        }

        val dir = File(context.cacheDir, "audio_push_staging").apply {
            if (exists()) listFiles()?.forEach { it.delete() }
            mkdirs()
        }
        val outFile = File(dir, cleanName)
        resolver.openInputStream(uri)?.use { input ->
            FileOutputStream(outFile, false).use { fos ->
                val buf = ByteArray(32 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > 50L * 1024L * 1024L) {
                        throw IOException("音效文件过大（上限 50 MB），请选择精简音频")
                    }
                    fos.write(buf, 0, n)
                }
                fos.flush()
            }
        } ?: throw IOException("无法读取所选音频文件")

        if (!outFile.isFile || outFile.length() <= 128L) {
            outFile.delete()
            throw IOException("所选音频文件为空或已损坏")
        }
        return SelectedAudioInfo(
            fileName = cleanName,
            sizeBytes = outFile.length(),
            cachedFile = outFile
        )
    }

    private fun sanitizeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        val safe = base.replace(Regex("[^A-Za-z0-9._\\-()\\[\\]\\u4e00-\\u9fa5]+"), "_")
            .trimStart('.')
        return safe.ifEmpty { "custom_${System.currentTimeMillis()}.mp3" }
    }
}
