package com.qiyuanq05.helper.adb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

/**
 * Fast local-network ADB port-5555 scanner.
 * Discovers car head-units connected to the phone's Wi-Fi hotspot or same LAN.
 */
object LanScanner {

    suspend fun scanAdbEndpoints(port: Int = 5555): List<String> = withContext(Dispatchers.IO) {
        val prefixes = getLocalIpv4Prefixes()
        if (prefixes.isEmpty()) return@withContext emptyList()

        val candidates = linkedSetOf<String>()
        prefixes.forEach { (prefix, selfIp) ->
            for (host in 1..254) {
                val ip = "$prefix.$host"
                if (ip != selfIp) candidates.add(ip)
            }
        }

        val sem = Semaphore(48)
        val found = coroutineScope {
            candidates.map { ip ->
                async {
                    sem.withPermit {
                        if (isPortOpen(ip, port, 220)) "$ip:$port" else null
                    }
                }
            }.awaitAll().filterNotNull()
        }
        found.sorted()
    }

    private fun getLocalIpv4Prefixes(): List<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            for (ni in interfaces) {
                if (!ni.isUp || ni.isLoopback) continue
                for (addr in ni.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        val ip = addr.hostAddress ?: continue
                        val dot = ip.lastIndexOf('.')
                        if (dot > 0) {
                            result.add(ip.substring(0, dot) to ip)
                        }
                    }
                }
            }
        }
        return result.distinctBy { it.first }
    }

    private fun isPortOpen(ip: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress(ip, port), timeoutMs)
                true
            }
        } catch (_: Exception) {
            false
        }
    }
}
