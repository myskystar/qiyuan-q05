package com.qiyuanq05.helper.adb

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class BleClipboardStatus(
    val active: Boolean = false,
    val needsPermission: Boolean = false,
    val bluetoothOff: Boolean = false,
    val textLength: Int = 0,
    val preview: String = "",
    val summary: String = "等待读取剪贴板"
)

/**
 * Foreground-only BLE broadcast clipboard transmitter (zero pairing, zero GATT connection).
 * Wire-compatible with 启源魔方 BleClipboardReceiver (Manufacturer ID 0x5159, magic 0xA1,
 * SHA-256 XOR obfuscation + CRC-16/CCITT integrity verification, up to 576 UTF-8 bytes).
 *
 * Strict "use-and-release" policy:
 *   - Broadcasts ONLY while 启源助手 is in the foreground (max 25s per clipboard snapshot).
 *   - Immediately calls stopAdvertising() on onStop() or timeout — zero background BT occupation.
 */
class BleClipboardBroadcaster(private val appContext: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val advertising = AtomicBoolean(false)
    private val sessionSeq = AtomicInteger((System.currentTimeMillis() and 0xFF).toInt().coerceAtLeast(1))

    private var advertiser: BluetoothLeAdvertiser? = null
    private var chunks: List<ByteArray> = emptyList()
    private var chunkCursor: Int = 0
    private var lastTextBroadcast: String = ""
    private var lastSessionId: Int = 0
    private var stopDeadlineMs: Long = 0L
    private var onStatusChange: ((BleClipboardStatus) -> Unit)? = null

    private val advCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) = Unit
        override fun onStartFailure(errorCode: Int) = Unit
    }

    private val rotateTask = object : Runnable {
        override fun run() {
            if (!advertising.get()) return
            if (System.currentTimeMillis() >= stopDeadlineMs || chunks.isEmpty()) {
                stop(reason = "剪贴板广播已自动停止（节能释放蓝牙）")
                return
            }
            val payload = chunks[chunkCursor % chunks.size]
            chunkCursor = (chunkCursor + 1) % chunks.size
            pushSingleAdvPacket(payload)
            mainHandler.postDelayed(this, CHUNK_ROTATE_MS)
        }
    }

    fun setStatusListener(listener: ((BleClipboardStatus) -> Unit)?) {
        onStatusChange = listener
    }

    fun hasAdvertisePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.BLUETOOTH_ADVERTISE
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    /** Reads current phone clipboard (must be called while Activity has window focus) and broadcasts via BLE. */
    fun syncFromSystemClipboard(forceRestart: Boolean = false): String? {
        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        val clip = runCatching { cm.primaryClip }.getOrNull() ?: return null
        if (clip.itemCount <= 0) return null
        val text = clip.getItemAt(0)?.coerceToText(appContext)?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            emit(BleClipboardStatus(active = false, summary = "手机剪贴板为空"))
            return null
        }
        startBroadcast(text, forceRestart)
        return text
    }

    fun startBroadcast(text: String, forceRestart: Boolean = false) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (!hasAdvertisePermission()) {
            emit(
                BleClipboardStatus(
                    active = false,
                    needsPermission = true,
                    textLength = clean.length,
                    preview = maskPreview(clean),
                    summary = "需授予蓝牙广播权限以无感同步剪贴板"
                )
            )
            return
        }

        val bm = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bm?.adapter
        if (adapter == null || !adapter.isEnabled) {
            emit(
                BleClipboardStatus(
                    active = false,
                    bluetoothOff = true,
                    textLength = clean.length,
                    preview = maskPreview(clean),
                    summary = "手机蓝牙未开启（开启后自动同步剪贴板）"
                )
            )
            return
        }

        val adv = adapter.bluetoothLeAdvertiser
        if (adv == null) {
            emit(
                BleClipboardStatus(
                    active = false,
                    textLength = clean.length,
                    preview = maskPreview(clean),
                    summary = "本机不支持 BLE 广播，连入同局域网时仍可同步"
                )
            )
            return
        }

        // Reuse sessionId if same text & not forced, otherwise assign new 1..255 sessionId
        val sid = if (!forceRestart && clean == lastTextBroadcast && lastSessionId in 1..255) {
            lastSessionId
        } else {
            var next = (sessionSeq.incrementAndGet() and 0xFF)
            if (next == 0) next = sessionSeq.incrementAndGet() and 0xFF
            next.coerceIn(1, 255)
        }
        lastTextBroadcast = clean
        lastSessionId = sid

        val rawBytes = clean.toByteArray(Charsets.UTF_8)
        val trimmedBytes = if (rawBytes.size > MAX_TOTAL_BYTES) {
            // Trim cleanly on UTF-8 character boundary
            trimUtf8(clean, MAX_TOTAL_BYTES)
        } else {
            rawBytes
        }

        val packets = buildPackets(trimmedBytes, sid)
        if (packets.isEmpty()) return

        mainHandler.removeCallbacks(rotateTask)
        stopAdvertisingQuiet()

        advertiser = adv
        chunks = packets
        chunkCursor = 0
        stopDeadlineMs = System.currentTimeMillis() + MAX_BROADCAST_DURATION_MS
        advertising.set(true)
        mainHandler.post(rotateTask)

        emit(
            BleClipboardStatus(
                active = true,
                textLength = clean.length,
                preview = maskPreview(clean),
                summary = "蓝牙无感广播中（${clean.length} 字 · 打开魔方即自动同步）"
            )
        )
    }

    /** Immediately halts BLE advertising and releases radio hardware. */
    fun stop(reason: String = "已停止蓝牙广播（离开自动释放）") {
        val wasActive = advertising.getAndSet(false)
        mainHandler.removeCallbacks(rotateTask)
        stopAdvertisingQuiet()
        if (wasActive) {
            emit(
                BleClipboardStatus(
                    active = false,
                    textLength = lastTextBroadcast.length,
                    preview = maskPreview(lastTextBroadcast),
                    summary = reason
                )
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun pushSingleAdvPacket(manufPayload: ByteArray) {
        val adv = advertiser ?: return
        runCatching { adv.stopAdvertising(advCallback) }
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(false)
            .setTimeout(0)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addManufacturerData(MANUFACTURER_ID, manufPayload)
            .build()
        runCatching { adv.startAdvertising(settings, data, advCallback) }
    }

    @SuppressLint("MissingPermission")
    private fun stopAdvertisingQuiet() {
        val adv = advertiser
        if (adv != null) {
            runCatching { adv.stopAdvertising(advCallback) }
        }
    }

    private fun emit(status: BleClipboardStatus) {
        mainHandler.post { onStatusChange?.invoke(status) }
    }

    companion object {
        const val MANUFACTURER_ID = 0x5159
        const val PROTOCOL_MAGIC: Byte = 0xA1.toByte()
        const val CHUNK_PAYLOAD_BYTES = 18
        const val MAX_CHUNKS = 32
        const val MAX_TOTAL_BYTES = CHUNK_PAYLOAD_BYTES * MAX_CHUNKS // 576 UTF-8 bytes
        private const val CHUNK_ROTATE_MS = 180L
        private const val MAX_BROADCAST_DURATION_MS = 25_000L
        private const val MASK_SALT = "QiyuanClipV1:"

        fun buildPackets(plainUtf8: ByteArray, sessionId: Int): List<ByteArray> {
            if (plainUtf8.isEmpty()) return emptyList()
            val crc = crc16Ccitt(plainUtf8)
            val masked = xorMask(plainUtf8, sessionId)
            val totalChunks = ((masked.size + CHUNK_PAYLOAD_BYTES - 1) / CHUNK_PAYLOAD_BYTES).coerceAtMost(MAX_CHUNKS)
            val out = ArrayList<ByteArray>(totalChunks)
            for (idx in 0 until totalChunks) {
                val start = idx * CHUNK_PAYLOAD_BYTES
                val len = (masked.size - start).coerceAtMost(CHUNK_PAYLOAD_BYTES)
                val pkt = ByteArray(6 + len)
                pkt[0] = PROTOCOL_MAGIC
                pkt[1] = (sessionId and 0xFF).toByte()
                pkt[2] = (idx and 0xFF).toByte()
                pkt[3] = (totalChunks and 0xFF).toByte()
                pkt[4] = ((crc ushr 8) and 0xFF).toByte()
                pkt[5] = (crc and 0xFF).toByte()
                System.arraycopy(masked, start, pkt, 6, len)
                out.add(pkt)
            }
            return out
        }

        fun xorMask(input: ByteArray, sessionId: Int): ByteArray {
            val key = MessageDigest.getInstance("SHA-256")
                .digest("$MASK_SALT${sessionId and 0xFF}".toByteArray(Charsets.UTF_8))
            val out = ByteArray(input.size)
            for (i in input.indices) {
                out[i] = (input[i].toInt() xor key[i % key.size].toInt()).toByte()
            }
            return out
        }

        fun crc16Ccitt(data: ByteArray): Int {
            var crc = 0xFFFF
            for (b in data) {
                crc = crc xor ((b.toInt() and 0xFF) shl 8)
                for (i in 0 until 8) {
                    crc = if ((crc and 0x8000) != 0) {
                        ((crc shl 1) xor 0x1021) and 0xFFFF
                    } else {
                        (crc shl 1) and 0xFFFF
                    }
                }
            }
            return crc and 0xFFFF
        }

        private fun trimUtf8(text: String, maxBytes: Int): ByteArray {
            var end = text.length
            while (end > 0) {
                val bytes = text.substring(0, end).toByteArray(Charsets.UTF_8)
                if (bytes.size <= maxBytes) return bytes
                end -= 1
            }
            return ByteArray(0)
        }

        private fun maskPreview(text: String): String {
            if (text.isEmpty()) return ""
            if (text.startsWith("sk-", ignoreCase = true) && text.length > 10) {
                return "${text.take(6)}••••${text.takeLast(4)}"
            }
            return if (text.length > 18) "${text.take(18)}…" else text
        }
    }
}
