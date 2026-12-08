package com.jichi.velanav.watchinstall

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.zip.CRC32

/** Watch 4 管理指令的封包规则；与 Watch4QuickApps 的 AppProtocol.java 一致。 */
object AppProtocol {

    fun command(module: Int, sub: Int, bodyField: Int, body: ByteArray?): ByteArray {
        val w = Proto.Writer().number(1, module.toLong()).number(2, sub.toLong())
        if (body != null) w.bytes(bodyField, body)
        return w.build()
    }

    fun list(): ByteArray = command(20, 0, 0, null)

    fun prepareInstall(pkg: String, version: Int, size: Int): ByteArray {
        require(QuickApp.validPackage(pkg) && version >= 1 && size >= 1) { "RPK 元信息无效" }
        val info = Proto.Writer()
            .text(1, pkg)
            .number(2, version.toLong())
            .number(3, size.toLong())
            .build()
        return command(20, 1, 22, Proto.Writer().bytes(2, info).build())
    }

    private fun ref(app: QuickApp): ByteArray {
        require(QuickApp.validPackage(app.packageName) && app.fingerprint.isNotEmpty()) {
            "需先读取设备上的应用和指纹"
        }
        return Proto.Writer().text(1, app.packageName).bytes(2, app.fingerprint).build()
    }

    fun delete(app: QuickApp): ByteArray =
        command(20, 3, 22, Proto.Writer().bytes(5, ref(app)).build())

    fun launch(app: QuickApp): ByteArray {
        val launch = Proto.Writer().bytes(1, ref(app)).text(2, app.packageName).build()
        return command(20, 4, 22, Proto.Writer().bytes(6, launch).build())
    }

    @Throws(IOException::class)
    fun parseList(command: Proto.Message): List<QuickApp> {
        if (command.number(1, -1) != 20L || command.number(2, -1) != 0L) {
            throw IOException("不是应用列表应答")
        }
        val list = command.message(22).message(1)
        val seen = HashSet<String>()
        val apps = ArrayList<QuickApp>()
        for (field in list.fields) {
            if (field.id != 1 || field.wire != 2) continue
            val info = Proto.parse(field.data)
            val pkg = info.text(1, "")
            val name = info.text(5, "")
            if (!QuickApp.validPackage(pkg) || !seen.add(pkg)) {
                throw IOException("设备应用列表包含无效或重复包名")
            }
            val fp = info.bytes(2) ?: ByteArray(0)
            if (fp.size > 512 || name.length > 256 || apps.size >= 512) {
                throw IOException("设备应用列表过大")
            }
            apps.add(
                QuickApp(
                    pkg,
                    name.ifEmpty { pkg },
                    fp,
                    info.number(3, -1),
                    info.number(4, -1)
                )
            )
        }
        return apps
    }

    @Throws(GeneralSecurityException::class)
    fun prepareMass(rpk: ByteArray): ByteArray {
        val body = Proto.Writer()
            .number(1, 64)
            .bytes(2, MessageDigest.getInstance("MD5").digest(rpk))
            .number(3, rpk.size.toLong())
            .build()
        return command(22, 0, 24, Proto.Writer().bytes(1, body).build())
    }

    @Throws(GeneralSecurityException::class)
    fun massChunks(rpk: ByteArray, chunkSize: Int): List<ByteArray> {
        if (rpk.isEmpty() || rpk.size > 16 * 1024 * 1024 || chunkSize < 64 || chunkSize > 32768) {
            throw IllegalArgumentException("传输大小无效")
        }
        val payload = ByteBuffer.allocate(rpk.size + 26).order(ByteOrder.LITTLE_ENDIAN)
        payload.put(0.toByte()).put(64.toByte())
        payload.put(MessageDigest.getInstance("MD5").digest(rpk))
        payload.putInt(rpk.size)
        payload.put(rpk)
        val crc = CRC32()
        crc.update(payload.array(), 0, payload.position())
        payload.putInt(crc.value.toInt())
        val partSize = chunkSize - 4
        val count = (payload.capacity() + partSize - 1) / partSize
        if (count > 65535) throw IllegalArgumentException("分片数过多")
        val chunks = ArrayList<ByteArray>(count)
        for (i in 0 until count) {
            val start = i * partSize
            val size = minOf(partSize, payload.capacity() - start)
            chunks.add(
                ByteBuffer.allocate(size + 4)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .putShort(count.toShort())
                    .putShort((i + 1).toShort())
                    .put(payload.array(), start, size)
                    .array()
            )
        }
        return chunks
    }
}
