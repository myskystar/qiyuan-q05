package com.qiyuanq05.helper.adb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

interface AdbTransport : Closeable {
    val displayEndpoint: String
    val isUsb: Boolean

    @Throws(IOException::class)
    fun readPacket(): AdbPacket

    @Throws(IOException::class)
    fun writePacket(packet: AdbPacket)
}

class TcpAdbTransport(
    private val host: String,
    private val port: Int,
    connectTimeoutMs: Int = 8_000
) : AdbTransport {

    override val displayEndpoint: String = "$host:$port"
    override val isUsb: Boolean = false

    private val socket = Socket()
    private val input: BufferedInputStream
    private val output: OutputStream
    private val writeLock = Any()

    init {
        socket.tcpNoDelay = true
        socket.connect(InetSocketAddress(host, port), connectTimeoutMs)
        input = BufferedInputStream(socket.getInputStream(), 64 * 1024)
        output = socket.getOutputStream()
    }

    private fun readFully(buf: ByteArray) {
        var offset = 0
        while (offset < buf.size) {
            val n = input.read(buf, offset, buf.size - offset)
            if (n < 0) throw EOFException("ADB TCP 连接已断开")
            offset += n
        }
    }

    override fun readPacket(): AdbPacket {
        val hdrBytes = ByteArray(AdbProtocol.HEADER_LENGTH)
        readFully(hdrBytes)
        val hdr = AdbPacket.parseHeader(hdrBytes)
        val payload = if (hdr.dataLength > 0) {
            ByteArray(hdr.dataLength).also { readFully(it) }
        } else {
            ByteArray(0)
        }
        return AdbPacket(hdr.command, hdr.arg0, hdr.arg1, payload)
    }

    override fun writePacket(packet: AdbPacket) {
        synchronized(writeLock) {
            output.write(packet.headerBytes())
            if (packet.data.isNotEmpty()) {
                output.write(packet.data)
            }
            output.flush()
        }
    }

    override fun close() {
        runCatching { socket.close() }
    }
}

/**
 * Standard Android USB Host ADB transport:
 * - Always reads into a >= 16KB buffer (multiple of USB maxPacketSize) to avoid Linux usbdevfs -EOVERFLOW.
 * - Sends USB Zero-Length Packet (ZLP) after any payload whose length is a multiple of epOut.maxPacketSize.
 */
class UsbAdbTransport private constructor(
    override val displayEndpoint: String,
    private val connection: UsbDeviceConnection,
    private val usbInterface: UsbInterface,
    private val epIn: UsbEndpoint,
    private val epOut: UsbEndpoint
) : AdbTransport {

    override val isUsb: Boolean = true
    private val closed = AtomicBoolean(false)
    private val writeLock = Any()

    private val maxPacketOut = epOut.maxPacketSize.coerceAtLeast(64)
    private val readChunkCap = maxOf(16384, epIn.maxPacketSize)
    private val inBuf = ByteArray(readChunkCap)
    private var inPos = 0
    private var inLimit = 0

    private fun readExact(length: Int): ByteArray {
        val out = ByteArray(length)
        var filled = 0
        while (filled < length) {
            if (closed.get()) throw EOFException("USB ADB 连接已关闭")
            if (inPos < inLimit) {
                val avail = inLimit - inPos
                val take = avail.coerceAtMost(length - filled)
                System.arraycopy(inBuf, inPos, out, filled, take)
                inPos += take
                filled += take
                continue
            }
            val n = connection.bulkTransfer(epIn, inBuf, inBuf.size, 500)
            if (n > 0) {
                inPos = 0
                inLimit = n
            } else if (n < 0) {
                // Timeout returns -1 on Android UsbDeviceConnection; keep waiting while open.
                continue
            }
        }
        return out
    }

    private fun writeTransfer(data: ByteArray) {
        var offset = 0
        while (offset < data.size) {
            if (closed.get()) throw IOException("USB ADB 连接已关闭")
            val chunkSize = (data.size - offset).coerceAtMost(16384)
            val written = connection.bulkTransfer(epOut, data, offset, chunkSize, 10_000)
            if (written < 0) {
                throw IOException("USB ADB 写入超时或设备已拔出")
            }
            offset += written
        }
        // Per AOSP USB ADB spec: terminate with a Zero-Length Packet when transfer size
        // is an exact multiple of the OUT endpoint's maxPacketSize.
        if (data.isNotEmpty() && (data.size % maxPacketOut) == 0) {
            connection.bulkTransfer(epOut, EMPTY_BYTES, 0, 5_000)
        }
    }

    override fun readPacket(): AdbPacket {
        val hdrBytes = readExact(AdbProtocol.HEADER_LENGTH)
        val hdr = AdbPacket.parseHeader(hdrBytes)
        val payload = if (hdr.dataLength > 0) {
            readExact(hdr.dataLength)
        } else {
            ByteArray(0)
        }
        return AdbPacket(hdr.command, hdr.arg0, hdr.arg1, payload)
    }

    override fun writePacket(packet: AdbPacket) {
        synchronized(writeLock) {
            writeTransfer(packet.headerBytes())
            if (packet.data.isNotEmpty()) {
                writeTransfer(packet.data)
            }
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            runCatching { connection.releaseInterface(usbInterface) }
            runCatching { connection.close() }
        }
    }

    companion object {
        const val ADB_CLASS = 0xFF
        const val ADB_SUBCLASS = 0x42
        const val ADB_PROTOCOL = 0x01
        private val EMPTY_BYTES = ByteArray(0)

        fun findAdbInterface(device: UsbDevice): UsbInterface? {
            for (i in 0 until device.interfaceCount) {
                val intf = device.getInterface(i)
                if (intf.interfaceClass == ADB_CLASS &&
                    intf.interfaceSubclass == ADB_SUBCLASS &&
                    intf.interfaceProtocol == ADB_PROTOCOL
                ) {
                    return intf
                }
            }
            return null
        }

        fun findAdbDevices(usbManager: UsbManager): List<UsbDevice> {
            return usbManager.deviceList.values.filter { findAdbInterface(it) != null }
        }

        fun open(usbManager: UsbManager, device: UsbDevice): UsbAdbTransport {
            val intf = findAdbInterface(device)
                ?: throw IOException("该 USB 设备未暴露标准 ADB 调试接口")
            var epIn: UsbEndpoint? = null
            var epOut: UsbEndpoint? = null
            for (i in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(i)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) epIn = ep
                    else if (ep.direction == UsbConstants.USB_DIR_OUT) epOut = ep
                }
            }
            if (epIn == null || epOut == null) {
                throw IOException("USB ADB 端点不完整")
            }
            val conn = usbManager.openDevice(device)
                ?: throw IOException("无法打开 USB 设备，请先授予 USB 访问权限")
            if (!conn.claimInterface(intf, true)) {
                conn.close()
                throw IOException("无法占用 USB ADB 接口（可能被其他程序占用）")
            }
            val label = device.productName?.takeIf { it.isNotBlank() }
                ?: "USB (${device.vendorId.toString(16)}:${device.productId.toString(16)})"
            return UsbAdbTransport(label, conn, intf, epIn, epOut)
        }
    }
}
