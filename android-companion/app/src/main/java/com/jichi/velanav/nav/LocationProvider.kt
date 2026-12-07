package com.jichi.velanav.nav

import android.content.Context
import android.util.Log
import com.amap.api.location.AMapLocation
import com.amap.api.location.AMapLocationClient
import com.amap.api.location.AMapLocationClientOption
import com.amap.api.location.AMapLocationClientOption.AMapLocationMode
import com.amap.api.location.AMapLocationListener
import com.jichi.velanav.model.LocationFix
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 高德定位客户端封装。
 *
 * AMapNavi 自带的定位引擎在室内 / 无 Google 网络定位的环境下拿不到起点，
 * 这里单独初始化 AMapLocationClient 并把定位结果作为算路起点与 POI 搜索城市：
 *  - Hight_Accuracy：GPS + WiFi + 基站混合
 *  - setMockEnable(true)：允许 Fake Location 等模拟定位注入（室内联调用）
 *  - 连续定位 2s 一次，needAddress 以便获得城市 / 区县
 */
class LocationProvider(private val context: Context) {

    interface Listener {
        fun onFix(fix: LocationFix)
        fun onError(message: String)
    }

    private val _fix = MutableStateFlow<LocationFix?>(null)
    val fix: StateFlow<LocationFix?> = _fix.asStateFlow()

    private var client: AMapLocationClient? = null
    private var listener: Listener? = null

    fun setListener(listener: Listener?) {
        this.listener = listener
    }

    fun start() {
        if (client != null) {
            client?.startLocation()
            return
        }
        try {
            // 高德合规接口：必须在创建定位客户端前声明隐私政策
            AMapLocationClient.updatePrivacyShow(context, true, true)
            AMapLocationClient.updatePrivacyAgree(context, true)

            val option = AMapLocationClientOption().apply {
                locationMode = AMapLocationMode.Hight_Accuracy
                isOnceLocation = false
                interval = 2000L
                isNeedAddress = true
                isGpsFirst = true
                gpsFirstTimeout = 5000L
                isMockEnable = true
                isLocationCacheEnable = false
            }

            val c = AMapLocationClient(context.applicationContext)
            c.setLocationOption(option)
            c.setLocationListener(AMapLocationListener { loc -> handleLocation(loc) })
            client = c
            c.startLocation()
            Log.i(TAG, "AMapLocationClient started (mock enabled)")
        } catch (t: Throwable) {
            Log.e(TAG, "AMapLocationClient start failed", t)
            listener?.onError("高德定位初始化失败：${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun handleLocation(loc: AMapLocation?) {
        if (loc == null) return
        if (loc.errorCode != 0) {
            // 12=缺少定位权限, 2=网络异常, 4=WiFi/基站信息不足, 13=定位超时
            val msg = "定位失败 code=${loc.errorCode} ${loc.errorInfo.orEmpty()}"
            Log.w(TAG, msg)
            listener?.onError(msg)
            return
        }
        val fix = LocationFix(
            lat = loc.latitude,
            lng = loc.longitude,
            accuracy = loc.accuracy,
            city = loc.city.orEmpty(),
            district = loc.district.orEmpty(),
            isMock = loc.isMock,
            timestamp = loc.time
        )
        Log.i(
            TAG,
            "fix lat=${fix.lat}, lng=${fix.lng}, acc=${fix.accuracy}, " +
                "city=${fix.city}, district=${fix.district}, mock=${fix.isMock}"
        )
        _fix.value = fix
        listener?.onFix(fix)
    }

    fun stop() {
        try {
            client?.stopLocation()
        } catch (t: Throwable) {
            Log.w(TAG, "stopLocation warning", t)
        }
    }

    fun release() {
        try {
            client?.stopLocation()
            client?.onDestroy()
        } catch (t: Throwable) {
            Log.w(TAG, "release warning", t)
        }
        client = null
    }

    companion object {
        private const val TAG = "LocationProvider"
    }
}
