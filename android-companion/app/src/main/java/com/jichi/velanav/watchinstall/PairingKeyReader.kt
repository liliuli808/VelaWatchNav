package com.jichi.velanav.watchinstall

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.os.Environment
import android.os.Process
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 可选：借 Root 从小米运动健康的 device_db 读取 Redmi Watch 4 的配对 MAC 与密钥。
 * 无 Root 时调用方应引导用户手动输入密钥。
 * 只读取 device 表中与 Redmi Watch 4 匹配的一行，不复制健康数据。
 */
object PairingKeyReader {

    data class PairingInfo(
        val name: String,
        val mac: String,
        val key: String,
        val source: String
    )

    private val companions = listOf("com.mi.health", "com.xiaomi.wearable")
    private const val TAG = "VelaWatchPairing"

    @Throws(Exception::class)
    fun read(context: Context): List<PairingInfo> {
        // 公共 SDK 不提供 UserHandle.myUserId()；Android 的 userId 由 UID 的高位决定。
        val userId = Process.myUid() / 100000
        if (userId < 0 || userId > 9999) throw IllegalArgumentException("Android 用户无效")
        val found = ArrayList<PairingInfo>()
        var readable = false

        for (companion in companions) {
            val source = File(
                Environment.getDataDirectory(),
                "user/$userId/$companion/databases/device_db"
            )
            var local: File? = null
            var copied = false
            try {
                val dbFile = when {
                    source.canRead() -> source
                    else -> {
                        local = copyViaRoot(context, source)
                        copied = local != null
                        local ?: continue
                    }
                }
                readable = true
                val db = SQLiteDatabase.openDatabase(
                    dbFile.path,
                    null,
                    SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
                )
                db.use { database ->
                    database.rawQuery("SELECT * FROM device", null).use { cursor ->
                        var rows = 0
                        while (cursor.moveToNext()) {
                            if (++rows > 512) throw IllegalStateException("配对设备记录过多")
                            parseRow(cursor, companion)?.let { found.add(it) }
                        }
                    }
                }
            } catch (e: android.database.sqlite.SQLiteException) {
                throw IllegalStateException("配对数据库结构不匹配或正在占用；请同步完成后重试", e)
            } finally {
                if (copied && local != null) {
                    local.delete()
                    File(local.path + "-wal").delete()
                    File(local.path + "-shm").delete()
                }
            }
        }

        if (!readable) {
            throw IllegalStateException(
                "无权读取配对数据库（需要 Root）。可改为手动输入 32 位配对密钥。"
            )
        }
        return found
    }

    private fun parseRow(cursor: Cursor, companion: String): PairingInfo? {
        val row = JSONObject()
        for (c in 0 until cursor.columnCount) {
            if (cursor.getType(c) != Cursor.FIELD_TYPE_BLOB && !cursor.isNull(c)) {
                row.put(cursor.getColumnName(c), cursor.getString(c))
            }
        }
        val detail = parseObject(row.optString("detail", "{}"))
        val model = first(row, "model", "deviceModel")
        var name = first(row, "name", "device_name", "deviceName", "display_name")
        if (name.isEmpty()) name = first(detail, "name", "device_name")
        val identity = "$name $model".lowercase(Locale.ROOT).replace("_", " ")
        val isWatch4 = identity.contains("redmi watch 4") ||
            identity.contains("redmi watch4") ||
            identity.contains("红米手表4") ||
            model == "miwear.watch.n65" ||
            model == "miwear.watch.n65gl"
        if (!isWatch4 || identity.contains("active")) return null

        var key = first(detail, "encrypt_key", "encryptKey", "auth_key")
        if (key.isEmpty()) key = first(row, "encrypt_key", "encryptKey")
        if (key.isEmpty()) key = detail.optString("token", "")
        if (!key.matches(Regex("(?i)[0-9a-f]{32}"))) return null

        var mac = first(detail, "mac", "address", "bt_mac")
        if (mac.isEmpty()) mac = first(row, "mac", "address", "device_mac")
        if (!mac.matches(Regex("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}"))) return null

        return PairingInfo(
            name = name.ifEmpty { "Redmi Watch 4" },
            mac = mac.uppercase(Locale.ROOT),
            key = key.lowercase(Locale.ROOT),
            source = companion
        )
    }

    /**
     * 用 Root 把 device_db（含 -wal/-shm）复制到应用缓存。
     * 文件由 su 创建后 chmod 644，应用即可读取。
     */
    private fun copyViaRoot(context: Context, source: File): File? {
        val dst = File(context.cacheDir, "pairing_${System.nanoTime()}.db")
        val base = source.absolutePath
        val target = dst.absolutePath
        val script = buildString {
            append("cat '").append(base).append("' > '").append(target).append("'")
            append(" && chmod 644 '").append(target).append("'")
            for (suffix in listOf("-wal", "-shm")) {
                append("; if [ -f '").append(base).append(suffix).append("' ]; then ")
                append("cat '").append(base).append(suffix).append("' > '").append(target).append(suffix).append("'")
                append(" && chmod 644 '").append(target).append(suffix).append("'; fi")
            }
        }
        val process = try {
            ProcessBuilder("su", "-c", script).redirectErrorStream(true).start()
        } catch (e: IOException) {
            Log.w(TAG, "su unavailable", e)
            return null
        }
        return try {
            val finished = process.waitFor(20, TimeUnit.SECONDS)
            if (!finished) {
                process.destroy()
                process.waitFor(2, TimeUnit.SECONDS)
                return null
            }
            // 消费输出，避免管道残留
            process.inputStream.bufferedReader().use { it.readText() }
            if (process.exitValue() != 0 || !dst.exists() || dst.length() == 0L) {
                dst.delete()
                null
            } else {
                dst
            }
        } catch (_: InterruptedException) {
            process.destroy()
            Thread.currentThread().interrupt()
            null
        }
    }

    private fun parseObject(value: String): JSONObject =
        try {
            JSONObject(value)
        } catch (_: org.json.JSONException) {
            JSONObject()
        }

    private fun first(obj: JSONObject, vararg names: String): String {
        for (name in names) {
            val value = obj.optString(name, "")
            if (value.isNotEmpty() && value != "null") return value
        }
        return ""
    }
}
