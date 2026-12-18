package com.qiyuanq05.helper.adb

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.net.wifi.WifiNetworkSpecifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import kotlin.coroutines.resume

data class QrPushTarget(
    val port: Int = CubeLanClient.DEFAULT_PORT,
    val token: String = "",
    val lanIp: String = "",
    val p2pSsid: String = "",
    val p2pPass: String = "",
    val p2pIp: String = "192.168.49.1"
) {
    val hasP2p: Boolean get() = p2pSsid.isNotBlank() && p2pPass.isNotBlank()
    val hasLan: Boolean get() = lanIp.isNotBlank()
}

data class UdpDiscoveredCube(
    val host: String,
    val port: Int,
    val token: String,
    val model: String,
    val version: String
)

/**
 * Dual-mode direct connection helper for 启源魔方:
 *   1. Zero-QR instant UDP discovery (port 15218) when on same Wi-Fi/hotspot (< 250ms)
 *   2. Temporary Wi-Fi Direct GO (`WifiNetworkSpecifier`) connection from scanned QR code
 *      with guaranteed immediate release (`unregisterNetworkCallback`) after transfer finishes.
 */
object CubeDirectPushManager {

    const val UDP_DISCOVER_PORT = 15218
    private const val UDP_PROBE_MAGIC = "QYCUBE_DISCOVER_V1"

    fun parseQrUri(raw: String): QrPushTarget? {
        val text = raw.trim()
        if (!text.startsWith("qycube://push", ignoreCase = true)) return null
        val uri = runCatching { Uri.parse(text) }.getOrNull() ?: return null
        val port = uri.getQueryParameter("p")?.toIntOrNull() ?: CubeLanClient.DEFAULT_PORT
        val token = uri.getQueryParameter("t").orEmpty().trim()
        val lan = uri.getQueryParameter("lan").orEmpty().trim()
        val ssid = uri.getQueryParameter("ssid").orEmpty().trim()
        val pw = uri.getQueryParameter("pw").orEmpty().trim()
        val p2p = uri.getQueryParameter("p2p").orEmpty().trim().ifEmpty { "192.168.49.1" }
        if (lan.isEmpty() && (ssid.isEmpty() || pw.isEmpty())) return null
        return QrPushTarget(
            port = port,
            token = token,
            lanIp = lan,
            p2pSsid = ssid,
            p2pPass = pw,
            p2pIp = p2p
        )
    }

    /** Sub-second UDP broadcast discovery for 启源魔方 on the same Wi-Fi or hotspot. */
    suspend fun discoverViaUdp(timeoutMs: Long = 900L): List<UdpDiscoveredCube> = withContext(Dispatchers.IO) {
        val results = linkedMapOf<String, UdpDiscoveredCube>()
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply {
                broadcast = true
                soTimeout = 250
            }
            val probeBytes = UDP_PROBE_MAGIC.toByteArray(Charsets.UTF_8)
            val targets = linkedSetOf<InetAddress>()
            runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }
            collectBroadcastAddresses().forEach { targets.add(it) }

            for (addr in targets) {
                runCatching {
                    socket.send(DatagramPacket(probeBytes, probeBytes.size, addr, UDP_DISCOVER_PORT))
                }
            }

            val deadline = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(1024)
            while (System.currentTimeMillis() < deadline) {
                val pkt = DatagramPacket(buf, buf.size)
                val got = runCatching { socket.receive(pkt); true }.getOrDefault(false)
                if (!got) continue
                val text = String(pkt.data, pkt.offset, pkt.length, Charsets.UTF_8).trim()
                val json = runCatching { JSONObject(text) }.getOrNull() ?: continue
                if (!json.optBoolean("ok", false)) continue
                val host = pkt.address?.hostAddress?.takeIf { it.isNotBlank() }
                    ?: json.optString("ip", "").trim()
                if (host.isBlank()) continue
                val port = json.optInt("port", CubeLanClient.DEFAULT_PORT)
                results[host] = UdpDiscoveredCube(
                    host = host,
                    port = port,
                    token = json.optString("token", ""),
                    model = json.optString("model", "Q05"),
                    version = json.optString("version", "")
                )
            }
        } catch (_: Throwable) {
        } finally {
            runCatching { socket?.close() }
        }
        results.values.toList()
    }

    /**
     * Connects temporarily to the car's Wi-Fi Direct GO SSID via Android 10+ WifiNetworkSpecifier,
     * executes [block] bound solely to that P2P Network (phone 5G stays untouched!),
     * and GUARANTEES immediate network release in `finally`.
     */
    suspend fun <T> withTemporaryP2pNetwork(
        context: Context,
        ssid: String,
        passphrase: String,
        connectTimeoutMs: Long = 22_000L,
        block: suspend (Network) -> T
    ): T {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val specifier = WifiNetworkSpecifier.Builder()
            .setSsid(ssid)
            .setWpa2Passphrase(passphrase)
            .build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()

        var activeCallback: ConnectivityManager.NetworkCallback? = null
        try {
            val network = withTimeoutOrNull(connectTimeoutMs) {
                suspendCancellableCoroutine<Network?> { cont ->
                    val cb = object : ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(net: Network) {
                            if (cont.isActive) cont.resume(net)
                        }

                        override fun onUnavailable() {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                    activeCallback = cb
                    cont.invokeOnCancellation {
                        runCatching { cm.unregisterNetworkCallback(cb) }
                    }
                    cm.requestNetwork(request, cb)
                }
            } ?: throw IllegalStateException("连接车机直连热点「$ssid」超时或被取消，请确认点击了系统弹出的「连接」")

            return block(network)
        } finally {
            // Strictly release temporary P2P Wi-Fi binding immediately when done or cancelled!
            activeCallback?.let { cb ->
                runCatching { cm.unregisterNetworkCallback(cb) }
            }
        }
    }

    private fun collectBroadcastAddresses(): List<InetAddress> {
        val out = mutableListOf<InetAddress>()
        runCatching {
            val nis = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            for (ni in nis) {
                if (!ni.isUp || ni.isLoopback) continue
                for (ia in ni.interfaceAddresses) {
                    val bcast = ia.broadcast
                    if (bcast is Inet4Address) out.add(bcast)
                }
            }
        }
        return out
    }
}
