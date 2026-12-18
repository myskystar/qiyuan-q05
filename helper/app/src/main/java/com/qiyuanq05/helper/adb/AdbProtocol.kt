package com.qiyuanq05.helper.adb

import java.nio.ByteBuffer
import java.nio.ByteOrder

object AdbProtocol {
    const val HEADER_LENGTH = 24

    const val A_SYNC = 0x434e5953
    const val A_CNXN = 0x4e584e43
    const val A_OPEN = 0x4e45504f
    const val A_OKAY = 0x59414b4f
    const val A_CLSE = 0x45534c43
    const val A_WRTE = 0x45545257
    const val A_AUTH = 0x48545541

    const val AUTH_TOKEN = 1
    const val AUTH_SIGNATURE = 2
    const val AUTH_RSAPUBLICKEY = 3

    const val CONNECT_VERSION = 0x01000001
    const val CONNECT_MAXDATA = 256 * 1024

    fun checksum(data: ByteArray): Int {
        var sum = 0
        for (b in data) {
            sum += (b.toInt() and 0xFF)
        }
        return sum
    }

    fun commandName(cmd: Int): String = when (cmd) {
        A_SYNC -> "SYNC"
        A_CNXN -> "CNXN"
        A_OPEN -> "OPEN"
        A_OKAY -> "OKAY"
        A_CLSE -> "CLSE"
        A_WRTE -> "WRTE"
        A_AUTH -> "AUTH"
        else -> "0x${cmd.toUInt().toString(16)}"
    }
}

data class AdbPacket(
    val command: Int,
    val arg0: Int,
    val arg1: Int,
    val data: ByteArray = ByteArray(0)
) {
    fun headerBytes(): ByteArray {
        val buf = ByteBuffer.allocate(AdbProtocol.HEADER_LENGTH).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(command)
        buf.putInt(arg0)
        buf.putInt(arg1)
        buf.putInt(data.size)
        buf.putInt(AdbProtocol.checksum(data))
        buf.putInt(command xor -1)
        return buf.array()
    }

    companion object {
        fun parseHeader(header: ByteArray): ParsedHeader {
            require(header.size == AdbProtocol.HEADER_LENGTH) { "Invalid ADB header size" }
            val buf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val command = buf.int
            val arg0 = buf.int
            val arg1 = buf.int
            val dataLength = buf.int
            val dataCrc = buf.int
            val magic = buf.int
            if ((command xor -1) != magic) {
                throw IllegalStateException(
                    "ADB 协议校验失败 (cmd=0x${command.toUInt().toString(16)}, magic=0x${magic.toUInt().toString(16)})"
                )
            }
            if (dataLength < 0 || dataLength > 4 * 1024 * 1024) {
                throw IllegalStateException("ADB 数据包长度异常: $dataLength")
            }
            return ParsedHeader(command, arg0, arg1, dataLength, dataCrc)
        }
    }

    data class ParsedHeader(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val dataLength: Int,
        val dataCrc: Int
    )
}
