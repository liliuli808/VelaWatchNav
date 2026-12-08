package com.jichi.velanav.watchinstall

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.util.Log
import com.jichi.velanav.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.IOException
import java.util.Arrays
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * VelaNav 内置的 Watch 4 快应用安装器：RFCOMM SPP 连接、鉴权、安装/列表/卸载/启动。
 * 所有网络与蓝牙操作都在单一工作线程执行，UI 通过 StateFlow 观察。
 */
class WatchInstaller(private val context: Context) {

    data class UiState(
        val status: String = "未连接",
        val connected: Boolean = false,
        val busy: Boolean = false,
        val progress: Int = 0,
        val apps: List<QuickApp> = emptyList(),
        val logs: List<String> = emptyList(),
        val error: String? = null
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val secrets = SecretStore(context)
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "vela-watch-installer").apply { isDaemon = true }
    }
    private val deadlines = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "vela-watch-installer-deadline").apply { isDaemon = true }
    }

    @Volatile
    private var session: WatchSession? = null

    @Volatile
    private var socket: BluetoothSocket? = null

    @Volatile
    private var busy = false

    private val events = object : WatchSession.Events {
        override fun log(message: String) = addLog(message)

        override fun progress(percent: Int) {
            _state.update { it.copy(progress = percent) }
        }

        override fun detail(message: String) {
            Log.d(TAG, message)
        }
    }

    /** 优先本机保存的地址；没有时使用构建时注入的 MAC。 */
    fun savedAddress(): String =
        secrets.address().ifBlank { BuildConfig.WATCH_MAC }

    /** 优先本机加密保存的密钥；没有时使用构建时注入的密钥。 */
    fun savedKey(): String {
        val stored = try {
            secrets.key()
        } catch (_: Throwable) {
            ""
        }
        return stored.ifBlank { BuildConfig.WATCH_PAIRING_KEY }
    }

    /** 从系统已配对的蓝牙设备里找 Redmi Watch 4 的 MAC。 */
    fun findBondedWatchAddress(): String? {
        return try {
            val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
                ?: return null
            adapter.bondedDevices?.firstOrNull { device ->
                val name = device.name ?: ""
                name.contains("Redmi Watch 4", ignoreCase = true) ||
                    name.contains("Redmi Watch4", ignoreCase = true) ||
                    name.contains("红米手表", ignoreCase = true) ||
                    name.contains("Redmi Watch", ignoreCase = true)
            }?.address
        } catch (e: SecurityException) {
            Log.w(TAG, "bonded devices denied", e)
            null
        } catch (e: Throwable) {
            Log.w(TAG, "bonded devices failed", e)
            null
        }
    }

    fun connect(address: String, keyHex: String) {
        if (busy) return
        val key = try {
            Crypto.unhex(keyHex)
        } catch (e: IllegalArgumentException) {
            _state.update { it.copy(error = "配对密钥格式无效：需要 32 位十六进制") }
            return
        }
        if (key.size != 16) {
            Arrays.fill(key, 0.toByte())
            _state.update { it.copy(error = "配对密钥应为 32 位十六进制") }
            return
        }
        if (address.isBlank()) {
            Arrays.fill(key, 0.toByte())
            _state.update { it.copy(error = "请填写手表蓝牙地址") }
            return
        }

        saveSecrets(address.trim(), keyHex.trim())
        busy = true
        _state.update {
            it.copy(
                busy = true,
                progress = 0,
                status = "正在连接",
                error = null
            )
        }
        worker.execute {
            try {
                val transport = openTransport(address.trim())
                val active = WatchSession(
                    transport.inputStream,
                    transport.outputStream,
                    transport,
                    events
                )
                session = active
                _state.update { it.copy(status = "正在鉴权") }
                active.authenticate(key, android.os.Build.VERSION.SDK_INT, android.os.Build.MODEL)
                val apps = active.listApps()
                _state.update {
                    it.copy(
                        status = "已连接 · Redmi Watch 4",
                        connected = true,
                        apps = apps,
                        error = null
                    )
                }
                addLog("已读取 ${apps.size} 个快应用")
            } catch (t: Throwable) {
                fail(t)
            } finally {
                Arrays.fill(key, 0.toByte())
                busy = false
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun disconnect() {
        if (busy) return
        closeTransport()
        _state.update {
            it.copy(
                connected = false,
                apps = emptyList(),
                status = "已断开",
                progress = 0,
                error = null
            )
        }
        addLog("连接已关闭；可重新连接或打开小米运动健康恢复同步")
    }

    fun refreshApps() {
        submit("读取应用列表") {
            val apps = requireSession().listApps()
            _state.update {
                it.copy(
                    apps = apps,
                    status = if (it.connected) "已连接 · Redmi Watch 4" else it.status
                )
            }
            addLog("应用列表已更新：${apps.size} 个")
        }
    }

    fun install(file: RpkFile) {
        submit("安装 ${file.name}") {
            val active = requireSession()
            addLog("开始安装：${file.packageName} / versionCode ${file.versionCode} / ${file.bytes.size} 字节")
            val result = active.install(file.bytes, file.packageName, file.versionCode)
            val apps = active.listApps()
            val confirmed = result == WatchSession.InstallResult.CONFIRMED
            _state.update {
                it.copy(
                    apps = apps,
                    status = if (confirmed) "安装已确认" else "安装待确认，请查看手表",
                    progress = if (confirmed) 100 else it.progress
                )
            }
            addLog(
                (if (confirmed) "安装已确认：" else "安装待确认：") +
                    file.packageName
            )
        }
    }

    fun uninstall(app: QuickApp) {
        submit("卸载 ${app.name}") {
            val active = requireSession()
            val removed = active.uninstall(app)
            val apps = active.listApps()
            _state.update {
                it.copy(
                    apps = apps,
                    status = if (removed) "卸载已确认" else "卸载待确认，目标包仍在设备列表中"
                )
            }
            addLog(if (removed) "已核对卸载完成：${app.name}" else "卸载尚未确认：${app.packageName}")
        }
    }

    fun launch(app: QuickApp) {
        submit("启动 ${app.name}") {
            requireSession().launch(app)
            _state.update { it.copy(status = "已发送启动指令") }
        }
    }

    fun clearLogs() {
        _state.update { it.copy(logs = emptyList()) }
    }

    /** 离开页面时调用：关闭连接并停止后台线程。正在进行的安装会被中止。 */
    fun release() {
        busy = true
        closeTransport()
        worker.shutdownNow()
        deadlines.shutdownNow()
    }

    private fun submit(name: String, work: () -> Unit) {
        if (busy) return
        busy = true
        _state.update { it.copy(busy = true, progress = 0, status = name, error = null) }
        worker.execute {
            try {
                work()
            } catch (rejected: DeviceRejectedException) {
                _state.update {
                    it.copy(status = "安装未开始：${rejected.message}")
                }
                addLog(rejected.message ?: "设备拒绝安装")
            } catch (t: Throwable) {
                fail(t)
            } finally {
                busy = false
                _state.update { it.copy(busy = false) }
            }
        }
    }

    private fun requireSession(): WatchSession {
        val active = session
        if (active == null || !active.isAuthenticated) throw IllegalStateException("请先连接手表")
        return active
    }

    private fun openTransport(address: String): BluetoothSocket {
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            ?: throw IllegalStateException("系统不支持蓝牙")
        if (!adapter.isEnabled) throw IllegalStateException("请先打开手机蓝牙")
        val device = try {
            adapter.getRemoteDevice(address)
        } catch (e: IllegalArgumentException) {
            throw IllegalStateException("蓝牙地址格式无效", e)
        }
        if (device.bondState != BluetoothDevice.BOND_BONDED) {
            throw IllegalStateException("请先在小米运动健康中完成与 Redmi Watch 4 的配对")
        }
        val pending = try {
            device.createRfcommSocketToServiceRecord(SPP_UUID)
        } catch (e: SecurityException) {
            throw IllegalStateException("未授予“附近的设备”权限，请在系统设置中允许 VelaNav 使用蓝牙", e)
        }
        socket = pending
        val timeout = deadlines.schedule({
            try {
                pending.close()
            } catch (_: IOException) {
            }
        }, 18, TimeUnit.SECONDS)
        addLog("正在建立手表蓝牙连接")
        try {
            pending.connect()
        } finally {
            timeout.cancel(false)
        }
        addLog("手表蓝牙连接已建立")
        return pending
    }

    private fun closeTransport() {
        val old = session
        session = null
        try {
            old?.close()
        } catch (_: IOException) {
        }
        val oldSocket = socket
        socket = null
        try {
            oldSocket?.close()
        } catch (_: IOException) {
        }
    }

    private fun fail(t: Throwable) {
        val message = safe(t.message ?: t.javaClass.simpleName)
        closeTransport()
        _state.update {
            it.copy(
                connected = false,
                busy = false,
                apps = emptyList(),
                status = "操作失败：$message",
                error = message
            )
        }
        addLog("操作失败：$message")
        Log.e(TAG, "watch installer failed", t)
    }

    private fun saveSecrets(address: String, keyHex: String) {
        try {
            secrets.save(address, keyHex)
        } catch (t: Throwable) {
            addLog("密钥保存失败（本次仍可使用）：${safe(t.message)}")
        }
    }

    private fun addLog(message: String) {
        Log.i(TAG, message)
        _state.update { state ->
            state.copy(logs = (state.logs + message).takeLast(200))
        }
    }

    private fun safe(message: String?): String {
        if (message.isNullOrEmpty()) return "未返回详细原因"
        val redacted = message.replace(
            Regex("(?i)(?<![0-9a-f])[0-9a-f]{32,}(?![0-9a-f])"),
            "[已隐藏]"
        )
        return redacted.take(500)
    }

    companion object {
        private const val TAG = "VelaWatchInstaller"

        private val SPP_UUID: UUID =
            UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")
    }
}
