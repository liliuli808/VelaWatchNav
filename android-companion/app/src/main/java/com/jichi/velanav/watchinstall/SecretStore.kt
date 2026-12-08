package com.jichi.velanav.watchinstall

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 配对密钥只以 Android Keystore 加密形式持久化，禁止备份。 */
class SecretStore(context: Context) {

    private val prefs = context.getSharedPreferences("watch_installer", Context.MODE_PRIVATE)
    private val alias = "velanav-watch-installer-v1"

    fun address(): String = prefs.getString("address", "") ?: ""

    @Throws(Exception::class)
    fun key(): String {
        val value = prefs.getString("sealed", "") ?: ""
        if (value.isEmpty()) return ""
        val all = Base64.decode(value, Base64.NO_WRAP)
        if (all.size < 28) throw IllegalStateException("本地密钥存储无效，请重新导入")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            localKey(),
            GCMParameterSpec(128, Arrays.copyOf(all, 12))
        )
        cipher.updateAAD(address().toByteArray(StandardCharsets.UTF_8))
        return String(cipher.doFinal(Arrays.copyOfRange(all, 12, all.size)), StandardCharsets.US_ASCII)
    }

    @Throws(Exception::class)
    fun save(address: String, key: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, localKey())
        cipher.updateAAD(address.toByteArray(StandardCharsets.UTF_8))
        val sealed = cipher.doFinal(key.toByteArray(StandardCharsets.US_ASCII))
        val all = Crypto.concat(cipher.iv, sealed)
        if (!prefs.edit()
                .putString("address", address)
                .putString("sealed", Base64.encodeToString(all, Base64.NO_WRAP))
                .commit()
        ) {
            throw IllegalStateException("密钥保存失败")
        }
    }

    @Throws(Exception::class)
    fun clear() {
        if (!prefs.edit().clear().commit()) throw IllegalStateException("清除密钥失败")
        val ks = KeyStore.getInstance("AndroidKeyStore")
        ks.load(null)
        if (ks.containsAlias(alias)) ks.deleteEntry(alias)
    }

    @Throws(Exception::class)
    private fun localKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore")
        ks.load(null)
        if (ks.containsAlias(alias)) return ks.getKey(alias, null) as SecretKey
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }
}
