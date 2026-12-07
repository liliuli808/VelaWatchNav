package com.jichi.velanav.wear

import android.content.Context
import android.util.Log
import com.jichi.velanav.model.NavMode
import com.jichi.velanav.model.ProtocolCodec
import com.jichi.velanav.model.WatchConnectionState
import com.xiaomi.xms.wearable.Wearable
import com.xiaomi.xms.wearable.auth.Permission
import com.xiaomi.xms.wearable.message.OnMessageReceivedListener
import com.xiaomi.xms.wearable.node.Node
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * 小米穿戴第三方互联 SDK 桥接层 (com.xiaomi.xms.wearable)
 * - NodeApi: 发现已配对的 Redmi Watch 4/5 节点并支持 launchWearApp 自动唤醒表端快应用
 * - AuthApi: 申请设备管理与消息通知互联授权
 * - MessageApi: 双向收发单包 < 1KB 的短键名 JSON 协议消息
 */
class VelaWearBridge(
    private val context: Context,
    private val callback: IncomingCallback
) {
    interface IncomingCallback {
        fun onWatchPing()
        fun onStartFavoriteRequested(favId: String, mode: NavMode)
        fun onStopNavRequested()
    }

    private val _connectionState = MutableStateFlow(WatchConnectionState())
    val connectionState: StateFlow<WatchConnectionState> = _connectionState.asStateFlow()

    private val nodeApi by lazy { Wearable.getNodeApi(context.applicationContext) }
    private val authApi by lazy { Wearable.getAuthApi(context.applicationContext) }
    private val messageApi by lazy { Wearable.getMessageApi(context.applicationContext) }

    @Volatile
    private var activeNodeId: String? = null

    private val messageListener = OnMessageReceivedListener { nodeId, messageBytes ->
        val raw = try {
            String(messageBytes, Charsets.UTF_8)
        } catch (_: Exception) {
            return@OnMessageReceivedListener
        }
        Log.d(TAG, "Recv from $nodeId: $raw")
        handleIncomingJson(raw)
    }

    fun connectAndListen() {
        try {
            nodeApi.connectedNodes
                .addOnSuccessListener { nodes: List<Node> ->
                    val watch = nodes.firstOrNull()
                    if (watch == null) {
                        activeNodeId = null
                        _connectionState.value = WatchConnectionState(
                            connected = false,
                            nodeId = null,
                            nodeName = "未发现已连接手表",
                            statusDetail = "请在「小米运动健康」中保持 Redmi Watch 连接"
                        )
                        return@addOnSuccessListener
                    }

                    activeNodeId = watch.id
                    _connectionState.value = WatchConnectionState(
                        connected = true,
                        nodeId = watch.id,
                        nodeName = watch.name.ifBlank { "Redmi Watch" },
                        statusDetail = "已连接 · 节点就绪"
                    )
                    requestPermissionsAndRegister(watch.id)
                }
                .addOnFailureListener { e ->
                    Log.e(TAG, "getConnectedNodes failed", e)
                    _connectionState.value = WatchConnectionState(
                        connected = false,
                        statusDetail = "获取穿戴节点失败：${e.message}"
                    )
                }
        } catch (t: Throwable) {
            Log.e(TAG, "Wearable SDK error", t)
            _connectionState.value = WatchConnectionState(
                connected = false,
                statusDetail = "Wearable SDK 未就绪：${t.message}"
            )
        }
    }

    private fun requestPermissionsAndRegister(nodeId: String) {
        try {
            authApi.requestPermission(nodeId, Permission.DEVICE_MANAGER, Permission.NOTIFY)
                .addOnSuccessListener {
                    registerMessageListener(nodeId)
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "requestPermission fallback register: ${e.message}")
                    registerMessageListener(nodeId)
                }
        } catch (_: Throwable) {
            registerMessageListener(nodeId)
        }
    }

    private fun registerMessageListener(nodeId: String) {
        try {
            messageApi.addListener(nodeId, messageListener)
                .addOnSuccessListener {
                    sendJson(ProtocolCodec.buildPing())
                }
                .addOnFailureListener { e ->
                    Log.e(TAG, "addListener failed", e)
                }
        } catch (t: Throwable) {
            Log.e(TAG, "registerMessageListener error", t)
        }
    }

    /**
     * 自动拉起手表端 Vela 快应用指定页面（如 "/pages/nav"）
     */
    fun launchWatchPage(pagePath: String = "/pages/nav") {
        val nodeId = activeNodeId ?: return
        try {
            nodeApi.launchWearApp(nodeId, pagePath)
                .addOnSuccessListener {
                    Log.i(TAG, "launchWearApp succeeded: $pagePath")
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "launchWearApp failed: ${e.message}")
                }
        } catch (t: Throwable) {
            Log.w(TAG, "launchWearApp error", t)
        }
    }

    /**
     * 发送短键名 JSON 载荷，强制校验单包 < 1KB 防止 BLE 分包丢帧
     */
    fun sendJson(json: String) {
        val nodeId = activeNodeId ?: return
        val bytes = json.toByteArray(Charsets.UTF_8)
        if (bytes.size >= MAX_BLE_PACKET_BYTES) {
            Log.w(TAG, "Skip oversized BLE packet (${bytes.size} bytes): ${json.take(120)}")
            return
        }
        try {
            messageApi.sendMessage(nodeId, bytes)
                .addOnFailureListener { e ->
                    Log.w(TAG, "sendMessage failed: ${e.message}")
                }
        } catch (t: Throwable) {
            Log.w(TAG, "sendMessage exception", t)
        }
    }

    private fun handleIncomingJson(raw: String) {
        val obj = try {
            JSONObject(raw)
        } catch (_: Exception) {
            return
        }
        when (obj.optString("t")) {
            "PING" -> {
                sendJson(ProtocolCodec.buildPong())
                callback.onWatchPing()
            }
            "PONG" -> {
                val cur = _connectionState.value
                _connectionState.value = cur.copy(
                    connected = true,
                    statusDetail = "已连接 · 心跳正常"
                )
            }
            "START_FAV" -> {
                val favId = obj.optString("id", "")
                val mode = NavMode.fromWire(obj.optString("m", "ride"))
                if (favId.isNotBlank()) {
                    callback.onStartFavoriteRequested(favId, mode)
                }
            }
            "STOP_NAV" -> {
                callback.onStopNavRequested()
            }
        }
    }

    fun disconnect() {
        val nodeId = activeNodeId ?: return
        try {
            messageApi.removeListener(nodeId)
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val TAG = "VelaWearBridge"
        private const val MAX_BLE_PACKET_BYTES = 1024
    }
}
