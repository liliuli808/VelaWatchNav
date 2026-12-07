package com.jichi.velanav.model

import org.json.JSONArray
import org.json.JSONObject

enum class NavMode(val wireCode: String, val label: String) {
    WALK("walk", "步行"),
    RIDE("ride", "骑行"),
    EBIKE("ebike", "电动车");

    companion object {
        fun fromWire(code: String?): NavMode =
            entries.firstOrNull { it.wireCode == code } ?: RIDE
    }
}

data class FavoritePlace(
    val id: String,
    val name: String,
    val lat: Double,
    val lng: Double,
    val mode: NavMode = NavMode.RIDE
) {
    fun toWireJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("n", name.take(10))
        put("lat", lat)
        put("lng", lng)
        put("m", mode.wireCode)
    }

    companion object {
        fun fromJson(obj: JSONObject): FavoritePlace = FavoritePlace(
            id = obj.optString("id", System.currentTimeMillis().toString()),
            name = obj.optString("n", "未命名"),
            lat = obj.optDouble("lat", 0.0),
            lng = obj.optDouble("lng", 0.0),
            mode = NavMode.fromWire(obj.optString("m", "ride"))
        )
    }
}

data class PoiCandidate(
    val title: String,
    val snippet: String,
    val lat: Double,
    val lng: Double,
    val distanceMeters: Int? = null
)

data class NavTickPayload(
    val mode: NavMode,
    val icon: Int,
    val segDistMeters: Int,
    val nextRoad: String,
    val remDistMeters: Int,
    val remTimeSec: Int,
    val headingDeg: Int,
    val offsetX: Int,
    val offsetY: Int,
    val isYaw: Boolean = false
) {
    fun toWireJsonString(): String = JSONObject().apply {
        put("t", "NAV_TICK")
        put("m", mode.wireCode)
        put("ic", icon)
        put("sd", segDistMeters.coerceAtLeast(0))
        put("nr", nextRoad.take(10))
        put("rd", remDistMeters.coerceAtLeast(0))
        put("rt", remTimeSec.coerceAtLeast(0))
        put("hd", ((headingDeg % 360) + 360) % 360)
        put("ox", offsetX)
        put("oy", offsetY)
        if (isYaw) put("yaw", 1)
    }.toString()
}

data class RouteWindowPayload(
    val points: List<Pair<Int, Int>>
) {
    fun toWireJsonString(): String {
        val arr = JSONArray()
        for ((x, y) in points) {
            arr.put(JSONArray().apply {
                put(x)
                put(y)
            })
        }
        return JSONObject().apply {
            put("t", "ROUTE_WIN")
            put("pts", arr)
        }.toString()
    }
}

object ProtocolCodec {
    fun buildPing(): String = """{"t":"PING","v":1}"""
    fun buildPong(): String = """{"t":"PONG","v":1}"""
    fun buildNavEnd(arrived: Boolean): String =
        JSONObject().apply {
            put("t", "NAV_END")
            put("arr", if (arrived) 1 else 0)
        }.toString()

    fun buildFavSync(favorites: List<FavoritePlace>): String {
        val listArr = JSONArray()
        favorites.take(8).forEach { listArr.put(it.toWireJson()) }
        return JSONObject().apply {
            put("t", "FAV_SYNC")
            put("list", listArr)
        }.toString()
    }
}

data class WatchConnectionState(
    val connected: Boolean = false,
    val nodeId: String? = null,
    val nodeName: String = "未连接手表",
    val statusDetail: String = "请确认小米运动健康已连接 Redmi Watch"
)

/** 高德定位客户端返回的当前定位结果 */
data class LocationFix(
    val lat: Double,
    val lng: Double,
    val accuracy: Float,
    val city: String,
    val district: String,
    val isMock: Boolean,
    val timestamp: Long
)

data class NavServiceState(
    val watchState: WatchConnectionState = WatchConnectionState(),
    val isNavigating: Boolean = false,
    val destinationName: String = "",
    val mode: NavMode = NavMode.RIDE,
    val emulatorMode: Boolean = false,
    val lastTick: NavTickPayload? = null,
    val windowPointCount: Int = 0,
    val lastError: String? = null,
    val locationFix: LocationFix? = null,
    val locationError: String? = null
)
