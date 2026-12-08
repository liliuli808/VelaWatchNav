package com.jichi.velanav.watchinstall

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.HashSet
import java.util.zip.ZipInputStream

/**
 * 读取 RPK（zip）中的根目录 manifest.json，并检查 META-INF/CERT 是否存在。
 * 签名是否有效、证书是否被信任由手表决定。
 */
class RpkFile private constructor(
    val bytes: ByteArray,
    manifest: JSONObject,
    val hasSignature: Boolean
) {
    val packageName: String = manifest.getString("package")
    val name: String = manifest.optString("name", packageName)
    val versionName: String = manifest.optString("versionName", "未提供")
    val versionCode: Int = manifest.getInt("versionCode")
    val sha256: String

    init {
        if (!QuickApp.validPackage(packageName) || versionCode < 1 ||
            name.length > 256 || versionName.length > 128
        ) {
            throw IOException("RPK 包名或版本无效")
        }
        sha256 = Crypto.hex(MessageDigest.getInstance("SHA-256").digest(bytes))
    }

    companion object {
        const val MAX_BYTES: Int = 16 * 1024 * 1024

        @Throws(Exception::class)
        fun read(input: InputStream): RpkFile {
            val bytes = bounded(input, MAX_BYTES)
            var manifest: JSONObject? = null
            var signature = false
            val paths = HashSet<String>()
            var expanded = 0L

            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val path = entry.name
                    if (paths.size >= 4096 || !paths.add(path) ||
                        path.startsWith("/") || path.contains("\\") || path.contains("../")
                    ) {
                        throw IOException("RPK 包含无效或重复路径")
                    }
                    val content = bounded(zip, if (path == "manifest.json") 256 * 1024 else MAX_BYTES)
                    expanded += content.size
                    if (expanded > 64L * 1024 * 1024) throw IOException("RPK 解压体积过大")
                    if (path == "manifest.json") {
                        manifest = JSONObject(String(content, StandardCharsets.UTF_8))
                    }
                    if (path == "META-INF/CERT" && content.isNotEmpty()) signature = true
                }
            }
            val parsed = manifest
                ?: throw IOException("文件中没有根目录 manifest.json，不是可识别的 RPK")
            return RpkFile(bytes, parsed, signature)
        }

        @Throws(IOException::class)
        private fun bounded(input: InputStream?, limit: Int): ByteArray {
            if (input == null) throw IOException("无法打开文件")
            val out = ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            while (true) {
                val n = input.read(chunk)
                if (n == -1) break
                if (out.size() + n > limit) throw IOException("文件或解压条目超过大小限制")
                out.write(chunk, 0, n)
            }
            return out.toByteArray()
        }
    }
}
