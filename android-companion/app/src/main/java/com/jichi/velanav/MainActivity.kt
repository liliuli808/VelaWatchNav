package com.jichi.velanav

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.jichi.velanav.data.FavoriteRepository
import com.jichi.velanav.model.FavoritePlace
import com.jichi.velanav.model.NavServiceState
import com.jichi.velanav.service.NavForegroundService
import com.jichi.velanav.ui.MainScreen
import com.jichi.velanav.ui.WatchInstallScreen
import com.jichi.velanav.ui.theme.VelaNavTheme

class MainActivity : ComponentActivity() {

    private lateinit var favoriteRepo: FavoriteRepository
    private var navService: NavForegroundService? by mutableStateOf(null)
    private var favorites: List<FavoritePlace> by mutableStateOf(emptyList())

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? NavForegroundService.LocalBinder ?: return
            navService = binder.getService()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            navService = null
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        startAndBindBridgeService()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        favoriteRepo = FavoriteRepository(this)
        favorites = favoriteRepo.loadAll()

        requestRequiredPermissions()

        setContent {
            VelaNavTheme {
                var showWatchInstaller by remember { mutableStateOf(false) }
                BackHandler(enabled = showWatchInstaller) { showWatchInstaller = false }

                if (showWatchInstaller) {
                    WatchInstallScreen(onBack = { showWatchInstaller = false })
                } else {
                    val svc = navService
                    val state by (svc?.uiState ?: kotlinx.coroutines.flow.MutableStateFlow(NavServiceState()))
                        .collectAsState()

                    MainScreen(
                        context = this,
                        state = state,
                        favorites = favorites,
                        onReconnectWatch = { svc?.reconnectWatch() },
                        onPingWatch = { svc?.pingAndWakeWatch() },
                        onToggleEmulator = { svc?.setEmulatorMode(it) },
                        onStartNav = { name, lat, lng, mode ->
                            svc?.startNavigationTo(name, lat, lng, mode)
                        },
                        onStopNav = { svc?.stopNavigation(notifyWatch = true) },
                        onSaveFavorite = { fav ->
                            favorites = favoriteRepo.upsert(fav)
                            svc?.syncFavoritesToWatch(favorites)
                        },
                        onDeleteFavorite = { id ->
                            favorites = favoriteRepo.delete(id)
                            svc?.syncFavoritesToWatch(favorites)
                        },
                        onSyncFavorites = {
                            svc?.syncFavoritesToWatch(favorites)
                        },
                        onOpenWatchInstaller = { showWatchInstaller = true }
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        try {
            unbindService(serviceConnection)
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }

    private fun requestRequiredPermissions() {
        val perms = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }.toTypedArray()
        permissionLauncher.launch(perms)
    }

    private fun startAndBindBridgeService() {
        val intent = Intent(this, NavForegroundService::class.java)
        ContextCompat.startForegroundService(this, intent)
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }
}
