package com.jichi.velanav.watchinstall

import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Watch 4 会话加密：HKDF-SHA256 派生密钥，CCM（nonce=12、tag=4、无 AAD）。
 * 与 Watch4QuickApps 的 Crypto.java 保持一致；密钥只存在于内存。
 */
object Crypto {

    fun concat(vararg parts: ByteArray): ByteArray {
        var size = 0
        for (part in parts) {
            size = Math.addExact(size, part.size)
        }
        val result = ByteArray(size)
        var at = 0
        for (part in parts) {
            System.arraycopy(part, 0, result, at, part.size)
            at += part.size
        }
        return result
    }

    @Throws(GeneralSecurityException::class)
    fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    @Throws(GeneralSecurityException::class)
    fun derive(key: ByteArray, phoneNonce: ByteArray, watchNonce: ByteArray): ByteArray {
        if (key.size != 16 || phoneNonce.size != 16 || watchNonce.size != 16) {
            throw GeneralSecurityException("鉴权参数长度错误")
        }
        val prk = hmac(concat(phoneNonce, watchNonce), key)
        val label = "miwear-auth".toByteArray(StandardCharsets.US_ASCII)
        val first = hmac(prk, concat(label, byteArrayOf(1)))
        val second = hmac(prk, concat(first, label, byteArrayOf(2)))
        Arrays.fill(prk, 0.toByte())
        return concat(first, second)
    }

    fun nonce(prefix: ByteArray, counter: Int): ByteArray {
        require(prefix.size == 4) { "Invalid nonce prefix" }
        val n = ByteArray(12)
        System.arraycopy(prefix, 0, n, 0, 4)
        for (i in 0 until 4) n[8 + i] = (counter ushr (8 * i)).toByte()
        return n
    }

    @Throws(GeneralSecurityException::class)
    fun seal(key: ByteArray, nonce: ByteArray, plain: ByteArray): ByteArray {
        val aes = aes(key, nonce, plain.size)
        val tag = tag(aes, nonce, plain)
        val result = ByteArray(plain.size + 4)
        applyStream(aes, nonce, plain, result)
        val mask = aes.doFinal(counter(nonce, 0))
        for (i in 0 until 4) result[plain.size + i] = (tag[i].toInt() xor mask[i].toInt()).toByte()
        return result
    }

    @Throws(GeneralSecurityException::class)
    fun open(key: ByteArray, nonce: ByteArray, sealed: ByteArray): ByteArray {
        if (sealed.size < 4) throw GeneralSecurityException("加密消息被截断")
        val size = sealed.size - 4
        val aes = aes(key, nonce, size)
        val plain = ByteArray(size)
        applyStream(aes, nonce, sealed.copyOf(size), plain)
        val tag = tag(aes, nonce, plain)
        val mask = aes.doFinal(counter(nonce, 0))
        val expected = ByteArray(4)
        for (i in 0 until 4) expected[i] = (tag[i].toInt() xor mask[i].toInt()).toByte()
        if (!MessageDigest.isEqual(expected, sealed.copyOfRange(size, sealed.size))) {
            Arrays.fill(plain, 0.toByte())
            throw GeneralSecurityException("设备消息认证失败，连接已中止")
        }
        return plain
    }

    @Throws(GeneralSecurityException::class)
    private fun aes(key: ByteArray, nonce: ByteArray, size: Int): Cipher {
        if (key.size != 16 || nonce.size != 12 || size >= 0x1000000) {
            throw GeneralSecurityException("CCM 参数无效")
        }
        val aes = Cipher.getInstance("AES/ECB/NoPadding")
        aes.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        return aes
    }

    @Throws(GeneralSecurityException::class)
    private fun tag(aes: Cipher, nonce: ByteArray, plain: ByteArray): ByteArray {
        val block = ByteArray(16)
        block[0] = 10 // M=4, L=3, no associated data
        System.arraycopy(nonce, 0, block, 1, 12)
        for (i in 0 until 3) block[15 - i] = (plain.size ushr (8 * i)).toByte()
        var state = aes.doFinal(block)
        var at = 0
        while (at < plain.size) {
            Arrays.fill(block, 0.toByte())
            System.arraycopy(plain, at, block, 0, minOf(16, plain.size - at))
            for (i in 0 until 16) block[i] = (block[i].toInt() xor state[i].toInt()).toByte()
            state = aes.doFinal(block)
            at += 16
        }
        return state
    }

    private fun counter(nonce: ByteArray, counter: Int): ByteArray {
        val block = ByteArray(16)
        block[0] = 2
        System.arraycopy(nonce, 0, block, 1, 12)
        for (i in 0 until 3) block[15 - i] = (counter ushr (8 * i)).toByte()
        return block
    }

    @Throws(GeneralSecurityException::class)
    private fun applyStream(aes: Cipher, nonce: ByteArray, source: ByteArray, target: ByteArray) {
        var at = 0
        while (at < source.size) {
            val mask = aes.doFinal(counter(nonce, at / 16 + 1))
            for (i in 0 until minOf(16, source.size - at)) {
                target[at + i] = (source[at + i].toInt() xor mask[i].toInt()).toByte()
            }
            at += 16
        }
    }

    fun unhex(text: String): ByteArray {
        var s = text.trim()
        if (s.startsWith("0x")) s = s.substring(2)
        if (s.length and 1 != 0 || !s.matches(Regex("[0-9a-fA-F]+"))) {
            throw IllegalArgumentException("需要十六进制值")
        }
        val bytes = ByteArray(s.length / 2)
        for (i in bytes.indices) {
            bytes[i] = Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16).toByte()
        }
        return bytes
    }

    fun hex(data: ByteArray): String {
        val alphabet = "0123456789abcdef"
        val chars = CharArray(data.size * 2)
        for (i in data.indices) {
            val v = data[i].toInt() and 255
            chars[2 * i] = alphabet[v ushr 4]
            chars[2 * i + 1] = alphabet[v and 15]
        }
        return String(chars)
    }
}
