package com.jichi.velanav.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.jichi.velanav.MainActivity
import com.jichi.velanav.data.FavoriteRepository
import com.jichi.velanav.model.FavoritePlace
import com.jichi.velanav.model.LocationFix
import com.jichi.velanav.model.NavMode
import com.jichi.velanav.model.NavServiceState
import com.jichi.velanav.model.NavTickPayload
import com.jichi.velanav.model.ProtocolCodec
import com.jichi.velanav.model.RouteWindowPayload
import com.jichi.velanav.nav.AMapNaviController
import com.jichi.velanav.nav.GeoPoint
import com.jichi.velanav.nav.HeadingFusion
import com.jichi.velanav.nav.LocationProvider
import com.jichi.velanav.nav.RouteProjector
import com.jichi.velanav.wear.VelaWearBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 前台常驻保活服务：串联高德导航引擎、罗盘融合、ENU 轨迹投影与小米手表蓝牙桥接
 */
class NavForegroundService : Service(),
    VelaWearBridge.IncomingCallback,
    AMapNaviController.Listener {

    inner class LocalBinder : Binder() {
        fun getService(): NavForegroundService = this@NavForegroundService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var favoriteRepo: FavoriteRepository
    private lateinit var headingFusion: HeadingFusion
    private lateinit var routeProjector: RouteProjector
    private lateinit var naviController: AMapNaviController
    private lateinit var wearBridge: VelaWearBridge
    private lateinit var locationProvider: LocationProvider

    private val _uiState = MutableStateFlow(NavServiceState())
    val uiState: StateFlow<NavServiceState> = _uiState.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification("VelaNav 蓝牙桥接待命中"))

        favoriteRepo = FavoriteRepository(this)
        headingFusion = HeadingFusion(this)
        routeProjector = RouteProjector()
        naviController = AMapNaviController(this, headingFusion, routeProjector, this)
        wearBridge = VelaWearBridge(this, this)

        serviceScope.launch {
            wearBridge.connectionState.collect { watchState ->
                _uiState.update { it.copy(watchState = watchState) }
            }
        }

        locationProvider = LocationProvider(this).also { provider ->
            provider.setListener(object : LocationProvider.Listener {
                override fun onFix(fix: LocationFix) {
                    _uiState.update { it.copy(locationFix = fix, locationError = null) }
                }

                override fun onError(message: String) {
                    _uiState.update { it.copy(locationError = message) }
                }
            })
            provider.start()
        }

        wearBridge.connectAndListen()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        naviController.release()
        locationProvider.release()
        wearBridge.disconnect()
        serviceScope.cancel()
        super.onDestroy()
    }

    // --- 供 Compose UI 调用的控制方法 ---
    fun reconnectWatch() {
        wearBridge.connectAndListen()
    }

    fun pingAndWakeWatch() {
        wearBridge.launchWatchPage(if (_uiState.value.isNavigating) "/pages/nav" else "/pages/index")
        wearBridge.sendJson(ProtocolCodec.buildPing())
    }

    fun syncFavoritesToWatch(list: List<FavoritePlace> = favoriteRepo.loadAll()) {
        wearBridge.sendJson(ProtocolCodec.buildFavSync(list))
    }

    fun setEmulatorMode(enabled: Boolean) {
        _uiState.update { it.copy(emulatorMode = enabled) }
    }

    fun startNavigationTo(
        destName: String,
        destLat: Double,
        destLng: Double,
        mode: NavMode
    ) {
        val emulator = _uiState.value.emulatorMode
        val fix = locationProvider.fix.value

        // 真实模式下必须有定位结果作为起点，否则高德算路会因无起点直接失败
        if (!emulator && fix == null) {
            _uiState.update {
                it.copy(lastError = "尚未获取到当前位置，请等待定位成功（或打开“室内模拟导航”）")
            }
            return
        }

        // 起点优先用真实定位；仅在完全没有定位时才用“终点附近”的兜底起点。
        // 之前模拟模式固定用北京中关村，若目的地在外地（如长沙）会直接算路失败 errorCode=20。
        val start = fix?.let { GeoPoint(it.lat, it.lng) }
            ?: GeoPoint(destLat - 0.012, destLng - 0.012)

        _uiState.update {
            it.copy(
                isNavigating = true,
                destinationName = destName,
                mode = mode,
                lastError = null
            )
        }
        updateNotification("正在导航至 $destName (${mode.label})")

        naviController.startNavigation(
            start = start,
            dest = GeoPoint(destLat, destLng),
            mode = mode,
            emulator = emulator
        )
    }

    fun stopNavigation(notifyWatch: Boolean = true) {
        naviController.stopNavigation()
        if (notifyWatch) {
            wearBridge.sendJson(ProtocolCodec.buildNavEnd(arrived = false))
        }
        _uiState.update {
            it.copy(
                isNavigating = false,
                destinationName = "",
                lastTick = null,
                windowPointCount = 0
            )
        }
        updateNotification("VelaNav 蓝牙桥接待命中")
    }

    // --- VelaWearBridge.IncomingCallback ---
    override fun onWatchPing() {
        // 手表中途亮屏或重进快应用时，立即补发当前收藏夹与导航快照
        syncFavoritesToWatch()
        if (_uiState.value.isNavigating) {
            routeProjector.getLastWindow()?.let { win ->
                wearBridge.sendJson(win.toWireJsonString())
            }
            naviController.getLastTick()?.let { tick ->
                wearBridge.sendJson(tick.toWireJsonString())
            }
        }
    }

    override fun onStartFavoriteRequested(favId: String, mode: NavMode) {
        val fav = favoriteRepo.findById(favId)
        if (fav == null) {
            _uiState.update { it.copy(lastError = "未找到手表请求的收藏地点 id=$favId") }
            return
        }
        startNavigationTo(fav.name, fav.lat, fav.lng, mode)
    }

    override fun onStopNavRequested() {
        stopNavigation(notifyWatch = false)
    }

    // --- AMapNaviController.Listener ---
    override fun onRouteReady(window: RouteWindowPayload, mode: NavMode) {
        wearBridge.launchWatchPage("/pages/nav")
        wearBridge.sendJson(window.toWireJsonString())
        _uiState.update { it.copy(windowPointCount = window.points.size, lastError = null) }
    }

    override fun onNavTick(tick: NavTickPayload, updatedWindow: RouteWindowPayload?) {
        if (updatedWindow != null) {
            wearBridge.sendJson(updatedWindow.toWireJsonString())
            _uiState.update { it.copy(windowPointCount = updatedWindow.points.size) }
        }
        wearBridge.sendJson(tick.toWireJsonString())
        _uiState.update { it.copy(lastTick = tick) }
        updateNotification("${tick.segDistMeters}m 后进入 ${tick.nextRoad} · 剩 ${tick.remDistMeters}m")
    }

    override fun onYawRecalculating() {
        updateNotification("已偏航，正在重新规划路线...")
    }

    override fun onArrived() {
        wearBridge.sendJson(ProtocolCodec.buildNavEnd(arrived = true))
        _uiState.update {
            it.copy(
                isNavigating = false,
                lastTick = null,
                windowPointCount = 0
            )
        }
        updateNotification("已抵达目的地")
    }

    override fun onError(message: String) {
        val wasNavigating = _uiState.value.isNavigating
        naviController.stopNavigation()
        _uiState.update {
            it.copy(
                lastError = message,
                isNavigating = false,
                lastTick = null,
                windowPointCount = 0
            )
        }
        if (wasNavigating) {
            // 算路失败时手表可能已被拉到导航页，通知它退回首页，避免停在“规划中”
            wearBridge.sendJson(ProtocolCodec.buildNavEnd(arrived = false))
        }
        updateNotification("VelaNav 蓝牙桥接待命中")
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "VelaNav 手表导航保活服务",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(content: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("VelaNav 手表导航桥接")
            .setContentText(content)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(content: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(content))
    }

    companion object {
        private const val CHANNEL_ID = "velanav_bridge_channel"
        private const val NOTIFICATION_ID = 1001
    }
}
