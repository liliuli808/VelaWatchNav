package com.jichi.velanav.nav

import android.content.Context
import android.util.Log
import com.amap.api.navi.AMapNavi
import com.amap.api.navi.AMapNaviListener
import com.amap.api.navi.enums.NaviType
import com.amap.api.navi.model.AMapCalcRouteResult
import com.amap.api.navi.model.AMapLaneInfo
import com.amap.api.navi.model.AMapModelCross
import com.amap.api.navi.model.AMapNaviCameraInfo
import com.amap.api.navi.model.AMapNaviCross
import com.amap.api.navi.model.AMapNaviLocation
import com.amap.api.navi.model.AMapNaviRouteNotifyData
import com.amap.api.navi.model.AMapNaviTrafficFacilityInfo
import com.amap.api.navi.model.AMapServiceAreaInfo
import com.amap.api.navi.model.AimLessModeCongestionInfo
import com.amap.api.navi.model.AimLessModeStat
import com.amap.api.navi.model.NaviInfo
import com.amap.api.navi.model.NaviLatLng
import com.jichi.velanav.model.NavMode
import com.jichi.velanav.model.NavTickPayload
import com.jichi.velanav.model.RouteWindowPayload

/**
 * 封装高德 AMapNavi 步行 / 骑行 / 电动车算路与 1Hz 节流诱导回调
 */
class AMapNaviController(
    private val context: Context,
    private val headingFusion: HeadingFusion,
    private val routeProjector: RouteProjector,
    private val listener: Listener
) : AMapNaviListener {

    interface Listener {
        fun onRouteReady(window: RouteWindowPayload, mode: NavMode)
        fun onNavTick(tick: NavTickPayload, updatedWindow: RouteWindowPayload?)
        fun onYawRecalculating()
        fun onArrived()
        fun onError(message: String)
    }

    private var amapNavi: AMapNavi? = null
    private var currentMode: NavMode = NavMode.RIDE
    private var useEmulator: Boolean = false
    private var isNavigating: Boolean = false

    private var lastLocation: GeoPoint? = null
    private var lastSpeedMps: Float = 0f
    private var lastGpsBearing: Float = -1f
    private var lastSentTick: NavTickPayload? = null
    private var lastSentTs: Long = 0L

    fun init() {
        if (amapNavi != null) return
        try {
            amapNavi = AMapNavi.getInstance(context.applicationContext)?.apply {
                addAMapNaviListener(this@AMapNaviController)
                setUseInnerVoice(false)
            }
        } catch (e: Exception) {
            Log.e(TAG, "AMapNavi init failed", e)
            listener.onError("高德导航初始化失败：${e.message}")
        }
    }

    fun startNavigation(
        start: GeoPoint?,
        dest: GeoPoint,
        mode: NavMode,
        emulator: Boolean
    ) {
        init()
        val navi = amapNavi ?: run {
            listener.onError("AMapNavi 实例不可用，请检查高德 Key 配置")
            return
        }

        currentMode = mode
        useEmulator = emulator
        lastSentTick = null
        lastSentTs = 0L
        headingFusion.start()

        val endLatLng = NaviLatLng(dest.lat, dest.lng)
        val startLatLng = start?.let { NaviLatLng(it.lat, it.lng) }

        val ok = when (mode) {
            NavMode.WALK -> {
                if (startLatLng != null) navi.calculateWalkRoute(startLatLng, endLatLng)
                else navi.calculateWalkRoute(endLatLng)
            }
            NavMode.RIDE -> {
                if (startLatLng != null) navi.calculateRideRoute(startLatLng, endLatLng)
                else navi.calculateRideRoute(endLatLng)
            }
            NavMode.EBIKE -> {
                try {
                    if (startLatLng != null) navi.calculateEleBikeRoute(startLatLng, endLatLng)
                    else navi.calculateEleBikeRoute(endLatLng)
                } catch (_: Throwable) {
                    // 部分 SDK 版本若无电动车独立接口则回退骑行算路
                    if (startLatLng != null) navi.calculateRideRoute(startLatLng, endLatLng)
                    else navi.calculateRideRoute(endLatLng)
                }
            }
        }

        if (!ok) {
            listener.onError("算路请求提交失败，请检查定位权限与网络")
        }
    }

    fun stopNavigation() {
        isNavigating = false
        headingFusion.stop()
        routeProjector.clear()
        lastSentTick = null
        try {
            amapNavi?.stopNavi()
        } catch (e: Exception) {
            Log.w(TAG, "stopNavi warning", e)
        }
    }

    fun release() {
        stopNavigation()
        try {
            amapNavi?.removeAMapNaviListener(this)
            AMapNavi.destroy()
        } catch (_: Throwable) {
        }
        amapNavi = null
    }

    fun getLastTick(): NavTickPayload? = lastSentTick

    override fun onCalculateRouteSuccess(calcRouteResult: AMapCalcRouteResult?) {
        val navi = amapNavi ?: return
        val path = navi.naviPath ?: run {
            listener.onError("算路成功但路线对象为空")
            return
        }

        val coords = path.coordList?.map { GeoPoint(it.latitude, it.longitude) }.orEmpty()
        routeProjector.setRoute(coords)
        val origin = lastLocation ?: coords.firstOrNull()
        val initialWindow = if (origin != null) {
            routeProjector.updatePosition(origin, forceRefresh = true)
        } else {
            null
        }

        isNavigating = true
        if (useEmulator) {
            navi.setEmulatorNaviSpeed(if (currentMode == NavMode.WALK) 6 else 18)
            navi.startNavi(NaviType.EMULATOR)
        } else {
            navi.startNavi(NaviType.GPS)
        }

        if (initialWindow != null) {
            listener.onRouteReady(initialWindow, currentMode)
        }
    }

    override fun onCalculateRouteFailure(calcRouteResult: AMapCalcRouteResult?) {
        listener.onError(routeFailureMessage(calcRouteResult?.errorCode ?: -1))
    }

    /** 将高德算路错误码转成可操作的中文提示（20 最常见：起终点过远/超出该出行方式范围） */
    private fun routeFailureMessage(code: Int): String = when (code) {
        20 -> "算路失败 (20)：起终点距离过远，或超出该出行方式的支持范围"
        2 -> "算路失败 (2)：网络异常，请检查网络后重试"
        else -> "算路失败 ($code)，请稍后重试或更换目的地"
    }

    override fun onLocationChange(location: AMapNaviLocation?) {
        if (location == null) return
        val coord = location.coord ?: return
        lastLocation = GeoPoint(coord.latitude, coord.longitude)
        // 高德 speed 单位为 km/h，换算为 m/s
        lastSpeedMps = location.speed / 3.6f
        lastGpsBearing = location.bearing
        headingFusion.fuse(lastSpeedMps, lastGpsBearing)
    }

    override fun onNaviInfoUpdate(naviInfo: NaviInfo?) {
        if (!isNavigating || naviInfo == null) return

        val now = System.currentTimeMillis()
        val loc = lastLocation
        val updatedWindow = if (loc != null) {
            routeProjector.updatePosition(loc, forceRefresh = false)
        } else {
            null
        }
        val (ox, oy) = if (loc != null) routeProjector.computeOffset(loc) else (0 to 0)
        val fusedHeading = headingFusion.fuse(lastSpeedMps, lastGpsBearing)

        val candidate = NavTickPayload(
            mode = currentMode,
            icon = mapAmapIconToWatch(naviInfo.iconType),
            segDistMeters = naviInfo.curStepRetainDistance,
            nextRoad = (naviInfo.nextRoadName ?: "").ifBlank { "沿当前道路" }.take(10),
            remDistMeters = naviInfo.pathRetainDistance,
            remTimeSec = naviInfo.pathRetainTime,
            headingDeg = fusedHeading,
            offsetX = ox,
            offsetY = oy,
            isYaw = false
        )

        val prev = lastSentTick
        val headingJumped = prev != null && HeadingFusion.angularDelta(prev.headingDeg, candidate.headingDeg) > 8
        val iconChanged = prev == null || prev.icon != candidate.icon
        val elapsedEnough = (now - lastSentTs) >= 1000L

        if (!elapsedEnough && !headingJumped && !iconChanged && updatedWindow == null) {
            return
        }
        if (prev == candidate && updatedWindow == null) {
            return
        }

        lastSentTick = candidate
        lastSentTs = now
        listener.onNavTick(candidate, updatedWindow)
    }

    override fun onReCalculateRouteForYaw() {
        listener.onYawRecalculating()
        val prev = lastSentTick
        val yawTick = (prev ?: NavTickPayload(
            mode = currentMode,
            icon = 0,
            segDistMeters = 0,
            nextRoad = "重新算路中",
            remDistMeters = 0,
            remTimeSec = 0,
            headingDeg = headingFusion.getCurrentHeading(),
            offsetX = 0,
            offsetY = 0
        )).copy(icon = 0, isYaw = true)
        lastSentTick = yawTick
        lastSentTs = System.currentTimeMillis()
        listener.onNavTick(yawTick, null)
    }

    override fun onArriveDestination() {
        isNavigating = false
        headingFusion.stop()
        listener.onArrived()
    }

    private fun mapAmapIconToWatch(amapIcon: Int): Int = when (amapIcon) {
        2, 3, 4, 5, 6, 7, 8, 9, 11, 12, 15 -> amapIcon
        17, 18 -> 11
        19 -> 8
        else -> 9
    }

    // --- 以下为 AMapNaviListener 其余必需空实现 ---
    override fun onInitNaviFailure() { listener.onError("高德导航引擎初始化失败") }
    override fun onInitNaviSuccess() = Unit
    override fun onStartNavi(type: Int) = Unit
    override fun onTrafficStatusUpdate() = Unit
    override fun onGetNavigationText(type: Int, text: String?) = Unit
    override fun onGetNavigationText(s: String?) = Unit
    override fun onEndEmulatorNavi() { onArriveDestination() }
    override fun onCalculateRouteFailure(errorInfo: Int) { listener.onError(routeFailureMessage(errorInfo)) }
    override fun onReCalculateRouteForTrafficJam() = Unit
    override fun onArrivedWayPoint(wayID: Int) = Unit
    override fun onGpsOpenStatus(enabled: Boolean) = Unit
    override fun updateCameraInfo(infoArray: Array<out AMapNaviCameraInfo>?) = Unit
    override fun updateIntervalCameraInfo(start: AMapNaviCameraInfo?, end: AMapNaviCameraInfo?, status: Int) = Unit
    override fun onServiceAreaUpdate(infoArray: Array<out AMapServiceAreaInfo>?) = Unit
    override fun showCross(aMapNaviCross: AMapNaviCross?) = Unit
    override fun hideCross() = Unit
    override fun showModeCross(aMapModelCross: AMapModelCross?) = Unit
    override fun hideModeCross() = Unit
    override fun showLaneInfo(laneInfos: Array<out AMapLaneInfo>?, laneBackgroundInfo: ByteArray?, laneRecommendedInfo: ByteArray?) = Unit
    override fun showLaneInfo(aMapLaneInfo: AMapLaneInfo?) = Unit
    override fun hideLaneInfo() = Unit
    override fun onCalculateRouteSuccess(ints: IntArray?) = Unit
    override fun notifyParallelRoad(i: Int) = Unit
    override fun OnUpdateTrafficFacility(infos: Array<out AMapNaviTrafficFacilityInfo>?) = Unit
    override fun OnUpdateTrafficFacility(info: AMapNaviTrafficFacilityInfo?) = Unit
    override fun updateAimlessModeStatistics(stat: AimLessModeStat?) = Unit
    override fun updateAimlessModeCongestionInfo(info: AimLessModeCongestionInfo?) = Unit
    override fun onPlayRing(type: Int) = Unit
    override fun onNaviRouteNotify(notifyData: AMapNaviRouteNotifyData?) = Unit
    override fun onGpsSignalWeak(isWeak: Boolean) = Unit

    companion object {
        private const val TAG = "AMapNaviController"
    }
}
