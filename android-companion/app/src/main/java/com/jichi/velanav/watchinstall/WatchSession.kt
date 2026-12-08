package com.jichi.velanav.watchinstall

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Arrays
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * 一次 Watch 4 管理会话。所有操作由调用方的单一工作线程执行；
 * 接收线程只负责把完整 SPP 帧放进队列。
 */
class WatchSession(
    input: InputStream,
    private val output: OutputStream,
    private val transport: Closeable,
    private val events: Events
) : Closeable {

    interface Events {
        fun log(message: String)
        fun progress(percent: Int)
        fun detail(message: String) {}
    }

    enum class InstallResult { CONFIRMED, NEEDS_CONFIRMATION }

    private val inbox = ArrayBlockingQueue<SppFrame>(512)

    @Volatile
    private var failure: IOException? = null

    @Volatile
    private var closed = false

    private var txKey: ByteArray? = null
    private var rxKey: ByteArray? = null
    private var txPrefix: ByteArray? = null
    private var rxPrefix: ByteArray? = null
    private var serial = 0
    private var counter = 0

    @Volatile
    private var authenticated = false

    private val reader = Thread({
        try {
            while (!closed) {
                val frame = SppFrame.read(input)
                if (!inbox.offer(frame)) throw IOException("设备消息队列已满")
            }
        } catch (e: IOException) {
            if (!closed) failure = e
        }
    }, "watch4-spp-reader").apply {
        isDaemon = true
        start()
    }

    val isAuthenticated: Boolean
        get() = authenticated && !closed && failure == null

    @Throws(Exception::class)
    fun authenticate(pairingKey: ByteArray, api: Int, phoneName: String) {
        if (pairingKey.size != 16) throw IOException("配对密钥应为 32 位十六进制")
        sendFrame(0, 0, 0, ByteArray(0), true)
        val deadline = deadline(5000)
        var versionReceived = false
        while (remaining(deadline) > 0) {
            val frame = nextFrame(deadline, false) ?: break
            if (frame.channel != 0) continue
            versionReceived = true
            if (frame.payload.isNotEmpty() && (frame.payload[0].toInt() and 255) >= 2) {
                throw IOException("设备返回 SPP V2，本版本仅实现 Watch 4 的旧版 V1；已停止发送")
            }
            break
        }
        events.log(if (versionReceived) "已确认 SPP V1 连接" else "未返回版本号，按旧版 V1 尝试鉴权")

        val phoneNonce = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val appVerify = Proto.Writer().bytes(1, phoneNonce).build()
        sendPlain(AppProtocol.command(1, 26, 3, Proto.Writer().bytes(30, appVerify).build()))

        val response = await(1, 26, 10000, true)!!
        requireSuccess(response)
        val verify = response.message(3).message(31)
        val watchNonce = verify.bytes(1)
        val signature = verify.bytes(2)
        if (watchNonce == null || watchNonce.size != 16 || signature == null || signature.size != 32) {
            throw IOException("设备鉴权应答格式不匹配")
        }
        val derived = Crypto.derive(pairingKey, phoneNonce, watchNonce)
        rxKey = derived.copyOfRange(0, 16)
        txKey = derived.copyOfRange(16, 32)
        rxPrefix = derived.copyOfRange(32, 36)
        txPrefix = derived.copyOfRange(36, 40)
        Arrays.fill(derived, 0.toByte())
        if (!MessageDigest.isEqual(signature, Crypto.hmac(rxKey!!, Crypto.concat(watchNonce, phoneNonce)))) {
            throw GeneralSecurityException("Watch 4 配对密钥不匹配，请重新导入当前设备的密钥")
        }

        val info = Proto.Writer()
            .number(1, 0)
            .float32(2, api.toFloat())
            .text(3, phoneName)
            .number(4, 224)
            .text(5, "CN")
            .build()
        val confirm = Proto.Writer()
            .bytes(1, Crypto.hmac(txKey!!, Crypto.concat(phoneNonce, watchNonce)))
            .bytes(2, Crypto.seal(txKey!!, Crypto.nonce(txPrefix!!, 0), info))
            .build()
        sendPlain(AppProtocol.command(1, 27, 3, Proto.Writer().bytes(32, confirm).build()))

        val accepted = await(1, 27, 10000, true)!!
        requireSuccess(accepted)
        val auth = accepted.message(3)
        if (!auth.has(33) || auth.message(33).number(1, 0) != 1L) {
            throw IOException("设备未确认鉴权成功")
        }
        authenticated = true
        events.log("配对鉴权通过")
    }

    @Throws(Exception::class)
    fun listApps(): List<QuickApp> {
        ensureAuthenticated()
        sendCommand(AppProtocol.list())
        val response = await(20, 0, 12000, true)!!
        requireSuccess(response)
        return AppProtocol.parseList(response)
    }

    @Throws(Exception::class)
    fun launch(app: QuickApp) {
        ensureAuthenticated()
        sendCommand(AppProtocol.launch(app))
        events.log("已发送启动指令，请查看手表")
    }

    @Throws(Exception::class)
    fun uninstall(app: QuickApp): Boolean {
        ensureAuthenticated()
        sendCommand(AppProtocol.delete(app))
        events.log("已发送卸载指令，正在核对设备列表")
        for (i in 0 until 4) {
            if (i > 0) Thread.sleep(650)
            if (listApps().none { it.packageName == app.packageName }) return true
        }
        return false
    }

    @Throws(Exception::class)
    fun install(rpk: ByteArray, pkg: String, version: Int): InstallResult {
        ensureAuthenticated()
        events.log("安装预检：$pkg；versionCode=$version；RPK=${rpk.size} 字节")
        sendCommand(AppProtocol.prepareInstall(pkg, version, rpk.size))
        val ready = await(20, 1, 10000, true)!!
        requireSuccess(ready)
        val status = ready.message(22).message(3).number(1, -1)
        events.log("安装预检应答：状态码=$status；设备建议分片长度=" +
            ready.message(22).message(3).number(2, -1))
        if (status < 0) throw IOException("设备安装预检应答缺少状态")
        if (status != 0L) throw DeviceRejectedException(status)

        sendCommand(AppProtocol.prepareMass(rpk))
        val upload = await(22, 0, 10000, true)!!
        requireSuccess(upload)
        val ack = upload.message(24).message(2)
        val error = ack.number(2, -1)
        val resume = ack.number(4, 0)
        val chunkSize = ack.number(5, 2048)
        events.log("传输预检应答：状态码=$error；续传位置=$resume；分片长度=$chunkSize")
        if (error != 0L) throw IOException("设备拒绝传输，状态码 $error")
        val returnedHash = ack.bytes(1)
        if (returnedHash != null && returnedHash.isNotEmpty() &&
            !MessageDigest.isEqual(returnedHash, MessageDigest.getInstance("MD5").digest(rpk))
        ) {
            throw IOException("设备传输应答摘要不匹配")
        }
        if (resume != 0L) {
            throw IOException("设备要求从偏移 $resume 续传；本版本只接受完整传输，请重连后重试")
        }
        if (chunkSize < 64 || chunkSize > 32768) {
            throw IOException("设备分片长度无效：$chunkSize")
        }

        val chunks = AppProtocol.massChunks(rpk, chunkSize.toInt())
        events.log("设备接受 RPK，开始传输，共 ${chunks.size} 片")
        for (i in chunks.indices) {
            ensureAuthenticated()
            val encrypted = Crypto.seal(txKey!!, Crypto.nonce(txPrefix!!, 0), chunks[i])
            sendFrame(5, 2, 1, encrypted, false)
            events.detail("RPK 分片已发送：${i + 1}/${chunks.size}；明文长度=${chunks[i].size}")
            events.progress((i + 1) * 90 / chunks.size)
            Thread.sleep(30)
        }

        events.log("RPK 传输完成，等待设备安装结果")
        val installed = await(20, 2, 20000, false)
        if (installed != null) requireSuccess(installed)
        val apps = listApps()
        val present = apps.any { it.packageName == pkg }
        if (installed != null && present) {
            events.progress(100)
            return InstallResult.CONFIRMED
        }
        events.log(if (present) "设备列表中存在目标包，但缺少本次安装完成回执" else "未从设备列表确认目标包安装完成")
        return InstallResult.NEEDS_CONFIRMATION
    }

    @Throws(IOException::class)
    private fun ensureAuthenticated() {
        if (!isAuthenticated) {
            throw IOException(failure?.let { "蓝牙连接已中断" } ?: "请先连接并完成鉴权")
        }
    }

    @Throws(IOException::class)
    private fun sendPlain(payload: ByteArray) {
        traceCommand(payload)
        sendFrame(2, 2, 2, payload, false)
    }

    @Throws(Exception::class)
    private fun sendCommand(payload: ByteArray) {
        traceCommand(payload)
        if (++counter > 65535) throw IOException("会话计数已用完，请重新连接")
        val encrypted = Crypto.seal(txKey!!, Crypto.nonce(txPrefix!!, counter), payload)
        val bytes = Crypto.concat(
            byteArrayOf(counter.toByte(), (counter ushr 8).toByte()),
            encrypted
        )
        sendFrame(2, 2, 1, bytes, false)
    }

    @Throws(IOException::class)
    private fun traceCommand(payload: ByteArray) {
        val command = Proto.parse(payload)
        events.detail("TX 指令：${command.number(1, -1)}/${command.number(2, -1)}；length=${payload.size}")
    }

    @Synchronized
    @Throws(IOException::class)
    private fun sendFrame(channel: Int, op: Int, dataType: Int, bytes: ByteArray, needsResponse: Boolean) {
        if (closed) throw IOException("连接已关闭")
        val sequence = serial++ and 255
        events.detail("TX 帧：channel=$channel；opcode=$op；serial=$sequence；type=$dataType；length=${bytes.size}")
        output.write(SppFrame(channel, if (needsResponse) 0xc0 else 0x80, op, sequence, dataType, bytes).encode())
        output.flush()
    }

    @Throws(Exception::class)
    private fun await(module: Int, sub: Int, timeoutMs: Long, required: Boolean): Proto.Message? {
        val deadline = deadline(timeoutMs)
        while (remaining(deadline) > 0) {
            val frame = nextFrame(deadline, false) ?: break
            if (frame.channel != 1 && frame.channel != 2) continue
            var payload = frame.payload
            if (frame.dataType == 1) {
                val key = rxKey ?: throw IOException("鉴权前收到加密消息")
                payload = Crypto.open(key, Crypto.nonce(rxPrefix!!, 0), payload)
            }
            val command = Proto.parse(payload)
            val receivedModule = command.number(1, -1)
            val receivedSub = command.number(2, -1)
            events.detail("RX 指令：$receivedModule/$receivedSub；状态=${command.number(100, 0)}；length=${payload.size}")
            if (receivedModule == module.toLong() && receivedSub == sub.toLong()) return command
            // 运动/通知等其它模块不读取、不自动确认，以免改变其同步状态。
        }
        if (required) throw IOException("等待设备应答超时（$module/$sub）")
        return null
    }

    @Throws(IOException::class)
    private fun nextFrame(deadline: Long, required: Boolean): SppFrame? {
        while (remaining(deadline) > 0) {
            failure?.let { throw IOException("设备已断开蓝牙连接", it) }
            if (closed) throw IOException("操作已取消")
            val frame = inbox.poll(minOf(150L, remaining(deadline)), TimeUnit.MILLISECONDS)
            if (frame != null) {
                events.detail(
                    "RX 帧：channel=${frame.channel}；opcode=${frame.opcode}；serial=${frame.serial}" +
                        "；type=${frame.dataType}；length=${frame.payload.size}"
                )
                return frame
            }
        }
        if (required) throw IOException("等待蓝牙帧超时")
        return null
    }

    @Throws(IOException::class)
    private fun requireSuccess(command: Proto.Message) {
        val status = command.number(100, 0)
        if (status != 0L) throw IOException("设备返回错误码 $status")
    }

    override fun close() {
        closed = true
        authenticated = false
        try {
            transport.close()
        } catch (_: IOException) {
        }
        for (b in arrayOf(txKey, rxKey, txPrefix, rxPrefix)) {
            if (b != null) Arrays.fill(b, 0.toByte())
        }
        inbox.clear()
    }

    companion object {
        private fun deadline(millis: Long): Long =
            System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis)

        private fun remaining(deadline: Long): Long =
            maxOf(0L, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()))
    }
}
