package com.jichi.velanav.watchinstall

import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/**
 * 旧版 Watch 4 SPP V1 帧。
 * 帧头 BA DC FE，帧尾 EF；先协商版本，绝不把 Watch 5 的 V2 帧发给 Watch 4。
 */
class SppFrame(
    val channel: Int,
    val flags: Int,
    val opcode: Int,
    val serial: Int,
    val dataType: Int,
    payload: ByteArray
) {
    val payload: ByteArray = payload.copyOf()

    fun encode(): ByteArray {
        if (payload.size > 65532 || channel !in 0..15 || dataType !in 0..2) {
            throw IllegalArgumentException("SPP 帧参数无效")
        }
        val out = ByteArray(payload.size + 11)
        out[0] = 0xba.toByte()
        out[1] = 0xdc.toByte()
        out[2] = 0xfe.toByte()
        out[3] = channel.toByte()
        out[4] = flags.toByte()
        val length = payload.size + 3
        out[5] = length.toByte()
        out[6] = (length ushr 8).toByte()
        out[7] = opcode.toByte()
        out[8] = serial.toByte()
        out[9] = dataType.toByte()
        System.arraycopy(payload, 0, out, 10, payload.size)
        out[out.size - 1] = 0xef.toByte()
        return out
    }

    companion object {
        @Throws(IOException::class)
        fun read(input: InputStream): SppFrame {
            var matched = 0
            val magic = intArrayOf(0xba, 0xdc, 0xfe)
            var scanned = 0
            while (matched < 3) {
                if (scanned > 4096) throw IOException("未找到 Watch 4 SPP V1 帧头")
                val b = input.read()
                if (b < 0) throw EOFException("蓝牙连接已关闭")
                matched = when {
                    b == magic[matched] -> matched + 1
                    b == magic[0] -> 1
                    else -> 0
                }
                scanned++
            }
            val header = exact(input, 7)
            val length = (header[2].toInt() and 255) or ((header[3].toInt() and 255) shl 8)
            if (length < 3 ||
                (header[0].toInt() and 0xf0) != 0 ||
                (header[1].toInt() and 15) != 0 ||
                (header[6].toInt() and 255) > 2
            ) {
                throw IOException("SPP 帧头无效")
            }
            val body = exact(input, length - 3)
            if (input.read() != 0xef) throw IOException("SPP 帧尾无效")
            return SppFrame(
                header[0].toInt() and 15,
                header[1].toInt() and 255,
                header[4].toInt() and 255,
                header[5].toInt() and 255,
                header[6].toInt() and 255,
                body
            )
        }

        @Throws(IOException::class)
        private fun exact(input: InputStream, length: Int): ByteArray {
            val bytes = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = input.read(bytes, read, length - read)
                if (n < 0) throw EOFException("SPP 帧被截断")
                if (n == 0) continue
                read += n
            }
            return bytes
        }
    }
}
