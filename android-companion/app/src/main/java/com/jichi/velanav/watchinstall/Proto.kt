package com.jichi.velanav.watchinstall

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets

/**
 * 只实现 Watch 4 管理协议用到的 protobuf wire 类型，解析不依赖生成代码。
 * 语义与 Watch4QuickApps 的 Proto.java 保持一致。
 */
object Proto {

    class Writer {
        private val out = ByteArrayOutputStream()

        fun number(field: Int, value: Long): Writer = apply {
            tag(field, 0)
            varint(value)
        }

        fun bytes(field: Int, value: ByteArray): Writer = apply {
            tag(field, 2)
            varint(value.size.toLong())
            out.write(value)
        }

        fun text(field: Int, value: String): Writer =
            bytes(field, value.toByteArray(StandardCharsets.UTF_8))

        fun float32(field: Int, value: Float): Writer = apply {
            tag(field, 5)
            val bits = java.lang.Float.floatToIntBits(value)
            for (i in 0 until 4) out.write(bits ushr (i * 8))
        }

        private fun tag(field: Int, wire: Int) {
            require(field in 1..536870911) { "Invalid field" }
            varint((field.toLong() shl 3) or wire.toLong())
        }

        private fun varint(start: Long) {
            var n = start
            do {
                val b = (n and 127L).toInt()
                n = n ushr 7
                out.write(if (n == 0L) b else b or 128)
            } while (n != 0L)
        }

        fun build(): ByteArray = out.toByteArray()
    }

    class Field(val id: Int, val wire: Int, val number: Long, val data: ByteArray?)

    class Message(val fields: List<Field>) {
        fun has(id: Int): Boolean = fields.any { it.id == id }

        fun number(id: Int, fallback: Long): Long =
            fields.firstOrNull { it.id == id && it.wire == 0 }?.number ?: fallback

        fun bytes(id: Int): ByteArray? =
            fields.firstOrNull { it.id == id && it.wire == 2 }?.data?.copyOf()

        fun text(id: Int, fallback: String): String =
            bytes(id)?.toString(StandardCharsets.UTF_8) ?: fallback

        @Throws(IOException::class)
        fun message(id: Int): Message {
            val b = bytes(id) ?: throw IOException("设备应答缺少字段 $id")
            return parse(b)
        }
    }

    @Throws(IOException::class)
    fun parse(data: ByteArray?): Message {
        if (data == null || data.size > 4 * 1024 * 1024) throw IOException("协议消息长度无效")
        val result = ArrayList<Field>()
        val cursor = intArrayOf(0)
        while (cursor[0] < data.size) {
            if (result.size >= 4096) throw IOException("协议字段过多")
            val tag = varint(data, cursor)
            val wire = (tag and 7L).toInt()
            val id = tag ushr 3
            if (id < 1L || id > 536870911L) throw IOException("协议字段编号无效")
            var number = 0L
            var bytes: ByteArray? = null
            when (wire) {
                0 -> number = varint(data, cursor)
                2 -> {
                    val length = varint(data, cursor)
                    if (length < 0L || length > (data.size - cursor[0]).toLong()) {
                        throw IOException("协议字段被截断")
                    }
                    bytes = data.copyOfRange(cursor[0], cursor[0] + length.toInt())
                    cursor[0] += length.toInt()
                }
                1, 5 -> {
                    val size = if (wire == 1) 8 else 4
                    if (data.size - cursor[0] < size) throw IOException("固定字段被截断")
                    for (i in 0 until size) {
                        number = number or ((data[cursor[0]++].toLong() and 255L) shl (i * 8))
                    }
                }
                else -> throw IOException("不支持的协议 wire 类型 $wire")
            }
            result.add(Field(id.toInt(), wire, number, bytes))
        }
        return Message(result)
    }

    @Throws(IOException::class)
    private fun varint(data: ByteArray, cursor: IntArray): Long {
        var value = 0L
        for (i in 0 until 10) {
            if (cursor[0] >= data.size) throw IOException("varint 被截断")
            val b = data[cursor[0]++].toInt() and 255
            if (i == 9 && (b and 254) != 0) throw IOException("varint 溢出")
            value = value or ((b and 127).toLong() shl (7 * i))
            if ((b and 128) == 0) return value
        }
        throw IOException("varint 过长")
    }
}
