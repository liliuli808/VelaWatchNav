package com.jichi.velanav.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DirectionsBike
import androidx.compose.material.icons.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ElectricBike
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amap.api.services.core.LatLonPoint
import com.amap.api.services.core.PoiItemV2
import com.amap.api.services.poisearch.PoiResultV2
import com.amap.api.services.poisearch.PoiSearchV2
import com.jichi.velanav.BuildConfig
import com.jichi.velanav.model.FavoritePlace
import com.jichi.velanav.model.NavMode
import com.jichi.velanav.model.NavServiceState
import com.jichi.velanav.model.PoiCandidate
import com.jichi.velanav.update.ReleaseInfo
import com.jichi.velanav.update.UpdateManager
import com.jichi.velanav.update.UpdatePhase
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

// ---- VelaNav 深色设计令牌 ----
internal val Bg = Color(0xFF05080A)
internal val Surface1 = Color(0xFF0D1418)
internal val Surface2 = Color(0xFF121C22)
internal val Surface3 = Color(0xFF16232B)
internal val Stroke = Color(0xFF1F2E37)
internal val Green = Color(0xFF00E676)
internal val GreenDeep = Color(0xFF0A2C1D)
internal val Cyan = Color(0xFF00E5FF)
internal val Amber = Color(0xFFFFC107)
internal val Red = Color(0xFFFF5252)
internal val TextPrimary = Color(0xFFE8F1F3)
internal val TextMuted = Color(0xFF8CA0AA)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    context: Context,
    state: NavServiceState,
    favorites: List<FavoritePlace>,
    onReconnectWatch: () -> Unit,
    onPingWatch: () -> Unit,
    onToggleEmulator: (Boolean) -> Unit,
    onStartNav: (name: String, lat: Double, lng: Double, mode: NavMode) -> Unit,
    onStopNav: () -> Unit,
    onSaveFavorite: (FavoritePlace) -> Unit,
    onDeleteFavorite: (String) -> Unit,
    onSyncFavorites: () -> Unit,
    onOpenWatchInstaller: () -> Unit
) {
    var selectedMode by remember { mutableStateOf(NavMode.RIDE) }
    var searchKeyword by remember { mutableStateOf("") }
    var searchCity by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<PoiCandidate>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var showAddFavDialog by remember { mutableStateOf(false) }
    var latestRelease by remember { mutableStateOf<ReleaseInfo?>(null) }
    var updatePhase by remember { mutableStateOf(UpdatePhase.IDLE) }
    val scope = rememberCoroutineScope()

    // 启动时静默检查 GitHub Release，有更高版本才显示更新横幅
    LaunchedEffect(Unit) {
        val latest = UpdateManager.fetchLatest() ?: return@LaunchedEffect
        if (UpdateManager.isNewer(latest.version, BuildConfig.VERSION_NAME)) {
            latestRelease = latest
        }
    }

    Scaffold(containerColor = Bg) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item { BrandBar(state.watchState.connected, onOpenWatchInstaller) }

            item {
                WatchStatusCard(
                    state = state,
                    onReconnect = onReconnectWatch,
                    onPingWake = onPingWatch,
                    onSyncFavs = onSyncFavorites
                )
            }

            latestRelease?.let { info ->
                item {
                    UpdateCard(
                        info = info,
                        phase = updatePhase,
                        currentVersion = BuildConfig.VERSION_NAME,
                        onUpdate = {
                            when {
                                updatePhase == UpdatePhase.DOWNLOADING -> Unit
                                updatePhase == UpdatePhase.NEED_PERMISSION &&
                                    !UpdateManager.canInstall(context) ->
                                    UpdateManager.openInstallPermissionSettings(context)
                                else -> {
                                    updatePhase = UpdatePhase.DOWNLOADING
                                    scope.launch {
                                        updatePhase = UpdateManager.downloadAndInstall(context, info)
                                    }
                                }
                            }
                        }
                    )
                }
            }

            if (state.isNavigating) {
                item { ActiveNavHero(state = state, onStop = onStopNav) }
            }

            state.lastError?.let { err ->
                item {
                    Surface(
                        color = Color(0xFF2A1113),
                        shape = RoundedCornerShape(16.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF5A1E22)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = err,
                            color = Color(0xFFFF9E9E),
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                        )
                    }
                }
            }

            item {
                TravelModeCard(
                    selectedMode = selectedMode,
                    onSelectMode = { selectedMode = it },
                    emulator = state.emulatorMode,
                    onToggleEmulator = onToggleEmulator
                )
            }

            item { LocationCard(state) }

            item {
                SearchCard(
                    context = context,
                    state = state,
                    selectedMode = selectedMode,
                    keyword = searchKeyword,
                    onKeywordChange = { searchKeyword = it },
                    city = searchCity,
                    results = searchResults,
                    searching = searching,
                    onSearch = {
                        searching = true
                        val city = searchCity.trim()
                            .ifBlank { state.locationFix?.city.orEmpty() }
                        val center = state.locationFix?.let { it.lat to it.lng }
                        runPoiSearch(context, searchKeyword.trim(), city, center) { list ->
                            searchResults = list
                            searching = false
                        }
                    },
                    onSaveFavorite = onSaveFavorite,
                    onStartNav = onStartNav
                )
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "手表快捷收藏",
                        color = TextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(8.dp))
                    CountChip("${favorites.size}/8")
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { showAddFavDialog = true }) {
                        Icon(Icons.Rounded.Add, contentDescription = null, tint = Green, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(2.dp))
                        Text("添加", color = Green, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (favorites.isEmpty()) {
                item {
                    Surface(
                        color = Surface1,
                        shape = RoundedCornerShape(18.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Stroke),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "还没有收藏地点。搜索目的地后点“收藏”，或在手表端一键出发。",
                            color = TextMuted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            }

            items(favorites, key = { it.id }) { fav ->
                FavoriteRow(
                    fav = fav,
                    onDelete = { onDeleteFavorite(fav.id) },
                    onStart = { onStartNav(fav.name, fav.lat, fav.lng, fav.mode) }
                )
            }
        }
    }

    if (showAddFavDialog) {
        AddFavoriteDialog(
            defaultMode = selectedMode,
            onDismiss = { showAddFavDialog = false },
            onConfirm = { fav ->
                onSaveFavorite(fav)
                showAddFavDialog = false
            }
        )
    }
}

@Composable
private fun BrandBar(connected: Boolean, onOpenWatchInstaller: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(GreenDeep)
                .border(1.dp, Green.copy(alpha = 0.28f), RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.Navigation,
                contentDescription = null,
                tint = Green,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("VelaNav", color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(
                "Redmi Watch 导航桥接",
                color = TextMuted,
                fontSize = 12.sp
            )
        }
        IconButton(onClick = onOpenWatchInstaller) {
            Icon(
                Icons.Rounded.Watch,
                contentDescription = "手表安装",
                tint = TextMuted,
                modifier = Modifier.size(22.dp)
            )
        }
        StatusPill(connected)
    }
}

@Composable
private fun StatusPill(connected: Boolean) {
    val color = if (connected) Green else Red
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (connected) Color(0xFF0A2418) else Color(0xFF2A1416))
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(
            if (connected) "在线" else "离线",
            color = color,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun WatchStatusCard(
    state: NavServiceState,
    onReconnect: () -> Unit,
    onPingWake: () -> Unit,
    onSyncFavs: () -> Unit
) {
    val connected = state.watchState.connected
    Surface(
        color = Surface1,
        shape = RoundedCornerShape(20.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Stroke),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(if (connected) Color(0xFF0B2A1C) else Color(0xFF2A1416)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Watch,
                        contentDescription = null,
                        tint = if (connected) Green else Red,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        state.watchState.nodeName,
                        color = if (connected) TextPrimary else Color(0xFFFF8A80),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        state.watchState.statusDetail,
                        color = TextMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    if (connected) "已连接" else "未连接",
                    color = if (connected) Green else Red,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ConnectionAction(
                    icon = Icons.Rounded.Refresh,
                    label = "刷新连接",
                    modifier = Modifier.weight(1f),
                    onClick = onReconnect
                )
                ConnectionAction(
                    icon = Icons.Rounded.NotificationsActive,
                    label = "唤醒手表",
                    modifier = Modifier.weight(1f),
                    primary = true,
                    onClick = onPingWake
                )
                ConnectionAction(
                    icon = Icons.Rounded.Sync,
                    label = "同步收藏",
                    modifier = Modifier.weight(1f),
                    onClick = onSyncFavs
                )
            }
        }
    }
}

@Composable
private fun UpdateCard(
    info: ReleaseInfo,
    phase: UpdatePhase,
    currentVersion: String,
    onUpdate: () -> Unit
) {
    val accent = Cyan
    Surface(
        color = Color(0xFF06202A),
        shape = RoundedCornerShape(18.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, accent.copy(alpha = 0.30f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.Download,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "发现新版本 v${info.version}",
                        color = TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(6.dp))
                    SmallChip("当前 v$currentVersion", TextMuted)
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    when (phase) {
                        UpdatePhase.DOWNLOADING -> "正在下载安装包…"
                        UpdatePhase.INSTALLING -> "已下载，请在系统安装器中完成安装"
                        UpdatePhase.NEED_PERMISSION -> "请允许 VelaNav 安装未知应用后再次点击"
                        UpdatePhase.FAILED -> "下载失败，请检查网络后重试"
                        UpdatePhase.IDLE -> "点击立即更新，下载完成后自动拉起安装"
                    },
                    color = TextMuted,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(10.dp))
            Button(
                onClick = onUpdate,
                enabled = phase != UpdatePhase.DOWNLOADING,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = accent,
                    contentColor = Color(0xFF00212B),
                    disabledContainerColor = Surface3,
                    disabledContentColor = TextMuted
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                modifier = Modifier.height(34.dp)
            ) {
                when (phase) {
                    UpdatePhase.DOWNLOADING -> CircularProgressIndicator(
                        color = TextMuted,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                    UpdatePhase.INSTALLING -> Text("重新安装", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    UpdatePhase.NEED_PERMISSION -> Text("去授权", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    UpdatePhase.FAILED -> Text("重试", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    UpdatePhase.IDLE -> Text("立即更新", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun ConnectionAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    val bg = if (primary) Green.copy(alpha = 0.14f) else Surface2
    val fg = if (primary) Green else TextPrimary
    Row(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, if (primary) Green.copy(alpha = 0.35f) else Stroke, shape)
            .clickable(onClick = onClick)
            .defaultMinSize(minHeight = 38.dp)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun ActiveNavHero(state: NavServiceState, onStop: () -> Unit) {
    val tick = state.lastTick
    val shape = RoundedCornerShape(22.dp)
    val (distValue, distUnit) = tick?.let { formatDistance(it.segDistMeters) } ?: ("--" to "")
    val heroBrush = Brush.verticalGradient(
        colors = listOf(Color(0xFF0D3322), Color(0xFF081711))
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(heroBrush)
            .border(1.dp, Green.copy(alpha = 0.35f), shape)
            .padding(18.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(Green))
                Spacer(Modifier.width(8.dp))
                Text(
                    "导航中 · ${state.destinationName} · ${state.mode.label}",
                    color = Green,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Button(
                    onClick = onStop,
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFB3261E),
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp)
                ) {
                    Text("结束导航", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(Modifier.height(14.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(62.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Green.copy(alpha = 0.10f))
                        .border(1.dp, Green.copy(alpha = 0.28f), RoundedCornerShape(18.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        turnGlyph(tick?.icon ?: 9),
                        color = Green,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.width(14.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        distValue,
                        color = TextPrimary,
                        fontSize = 64.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 64.sp
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        distUnit,
                        color = Green,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            Text(
                text = if (tick != null) "进入 ${tick.nextRoad}" else "正在规划路线并等待定位回调…",
                color = TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = Green.copy(alpha = 0.14f))
            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HeroStat("剩余", tick?.let { formatDistance(it.remDistMeters).let { (v, u) -> "$v$u" } } ?: "--", Modifier.weight(1f))
                HeroStat("预计", tick?.let { "${maxOf(1, it.remTimeSec / 60)} 分" } ?: "--", Modifier.weight(1f))
                HeroStat("航向", tick?.let { "${it.headingDeg}°" } ?: "--", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun HeroStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x66040C08))
            .border(1.dp, Green.copy(alpha = 0.16f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(label, color = TextMuted, fontSize = 11.sp)
        Spacer(Modifier.height(2.dp))
        Text(
            value,
            color = TextPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun TravelModeCard(
    selectedMode: NavMode,
    onSelectMode: (NavMode) -> Unit,
    emulator: Boolean,
    onToggleEmulator: (Boolean) -> Unit
) {
    Surface(
        color = Surface1,
        shape = RoundedCornerShape(20.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Stroke),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("出行模式", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Surface3)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                NavMode.entries.forEach { mode ->
                    val selected = mode == selectedMode
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(11.dp))
                            .background(if (selected) Green else Color.Transparent)
                            .clickable { onSelectMode(mode) },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                modeIcon(mode),
                                contentDescription = null,
                                tint = if (selected) Color(0xFF00210E) else TextMuted,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                mode.label,
                                color = if (selected) Color(0xFF00210E) else TextMuted,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("室内模拟导航", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "无需出门测试 1Hz 诱导与轨迹",
                        color = TextMuted,
                        fontSize = 12.sp
                    )
                }
                Switch(
                    checked = emulator,
                    onCheckedChange = onToggleEmulator,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF00210E),
                        checkedTrackColor = Green,
                        uncheckedThumbColor = TextMuted,
                        uncheckedTrackColor = Surface3,
                        uncheckedBorderColor = Stroke
                    )
                )
            }
        }
    }
}

@Composable
private fun LocationCard(state: NavServiceState) {
    Surface(
        color = Surface1,
        shape = RoundedCornerShape(20.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Stroke),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.MyLocation,
                    contentDescription = null,
                    tint = Cyan,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("当前定位", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                SmallChip(
                    text = if (state.locationFix?.isMock == true) "模拟" else "GPS",
                    color = if (state.locationFix?.isMock == true) Amber else Cyan
                )
            }
            Spacer(Modifier.height(10.dp))
            val fix = state.locationFix
            if (fix != null) {
                Text(
                    "${fix.city.ifBlank { "未知城市" }} ${fix.district}".trim(),
                    color = TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    String.format(Locale.US, "%.6f, %.6f · 精度 %.0fm", fix.lat, fix.lng, fix.accuracy),
                    color = TextMuted,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
            } else {
                Text("定位中…", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                Text(
                    state.locationError
                        ?: "正在请求 GPS / WiFi / 基站定位；室内可先用 Fake Location 或打开模拟导航",
                    color = TextMuted,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun SearchCard(
    context: Context,
    state: NavServiceState,
    selectedMode: NavMode,
    keyword: String,
    onKeywordChange: (String) -> Unit,
    city: String,
    results: List<PoiCandidate>,
    searching: Boolean,
    onSearch: () -> Unit,
    onSaveFavorite: (FavoritePlace) -> Unit,
    onStartNav: (name: String, lat: Double, lng: Double, mode: NavMode) -> Unit
) {
    Surface(
        color = Surface1,
        shape = RoundedCornerShape(20.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Stroke),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("搜索目的地", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text("按距离排序", color = TextMuted, fontSize = 11.sp)
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = keyword,
                    onValueChange = onKeywordChange,
                    placeholder = { Text("输入地点，如：中关村地铁站", color = TextMuted, fontSize = 13.sp) },
                    leadingIcon = {
                        Icon(
                            Icons.Rounded.Search,
                            contentDescription = null,
                            tint = TextMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = TextPrimary, fontSize = 14.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Green.copy(alpha = 0.5f),
                        unfocusedBorderColor = Stroke,
                        focusedContainerColor = Surface2,
                        unfocusedContainerColor = Surface2,
                        cursorColor = Green
                    ),
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                FilledIconButton(
                    onClick = onSearch,
                    enabled = keyword.isNotBlank() && !searching,
                    shape = RoundedCornerShape(14.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = Green,
                        contentColor = Color(0xFF00210E),
                        disabledContainerColor = Surface3,
                        disabledContentColor = TextMuted
                    ),
                    modifier = Modifier.size(48.dp)
                ) {
                    if (searching) {
                        CircularProgressIndicator(
                            color = Color(0xFF00210E),
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        Icon(Icons.Rounded.Search, contentDescription = "搜索", modifier = Modifier.size(20.dp))
                    }
                }
            }

            if (results.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                results.forEachIndexed { index, poi ->
                    if (index > 0) {
                        HorizontalDivider(color = Stroke, modifier = Modifier.padding(vertical = 8.dp))
                    }
                    PoiRow(
                        poi = poi,
                        onSave = {
                            onSaveFavorite(
                                FavoritePlace(
                                    id = UUID.randomUUID().toString().take(8),
                                    name = poi.title.take(10),
                                    lat = poi.lat,
                                    lng = poi.lng,
                                    mode = selectedMode
                                )
                            )
                        },
                        onNavigate = { onStartNav(poi.title, poi.lat, poi.lng, selectedMode) }
                    )
                }
            }
        }
    }
}

@Composable
private fun PoiRow(poi: PoiCandidate, onSave: () -> Unit, onNavigate: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    poi.title,
                    color = TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                poi.distanceMeters?.let {
                    Spacer(Modifier.width(6.dp))
                    SmallChip(formatDistanceShort(it), Green)
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                poi.snippet.ifBlank { "${poi.lat}, ${poi.lng}" },
                color = TextMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(6.dp))
        TextButton(onClick = onSave, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
            Text("收藏", color = TextMuted, fontSize = 12.sp)
        }
        Button(
            onClick = onNavigate,
            shape = RoundedCornerShape(50),
            colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Color(0xFF00210E)),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
            modifier = Modifier.height(34.dp)
        ) {
            Text("导航", fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun FavoriteRow(fav: FavoritePlace, onDelete: () -> Unit, onStart: () -> Unit) {
    Surface(
        color = Surface1,
        shape = RoundedCornerShape(18.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Stroke),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(Surface3),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    modeIcon(fav.mode),
                    contentDescription = null,
                    tint = Green,
                    modifier = Modifier.size(19.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        fav.name,
                        color = TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("· ${fav.mode.label}", color = TextMuted, fontSize = 11.sp)
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    String.format(Locale.US, "%.5f, %.5f", fav.lat, fav.lng),
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            Spacer(Modifier.width(6.dp))
            androidx.compose.material3.IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Rounded.DeleteOutline,
                    contentDescription = "删除",
                    tint = Color(0xFF7E9099),
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(Modifier.width(2.dp))
            Button(
                onClick = onStart,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Color(0xFF00210E)),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp)
            ) {
                Text("出发", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun SmallChip(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.25f), RoundedCornerShape(50))
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(text, color = color, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun CountChip(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Surface3)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(text, color = TextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun AddFavoriteDialog(
    defaultMode: NavMode,
    onDismiss: () -> Unit,
    onConfirm: (FavoritePlace) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var latStr by remember { mutableStateOf("39.984154") }
    var lngStr by remember { mutableStateOf("116.307490") }
    var mode by remember { mutableStateOf(defaultMode) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Surface1,
        titleContentColor = TextPrimary,
        textContentColor = TextMuted,
        shape = RoundedCornerShape(24.dp),
        title = { Text("添加常用收藏地点", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DialogField(name, { name = it }, "名称（如：回家）")
                DialogField(latStr, { latStr = it }, "纬度 (GCJ-02)", KeyboardType.Decimal)
                DialogField(lngStr, { lngStr = it }, "经度 (GCJ-02)", KeyboardType.Decimal)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NavMode.entries.forEach { m ->
                        FilterChip(
                            selected = mode == m,
                            onClick = { mode = m },
                            label = { Text(m.label, fontSize = 12.sp) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Color(0xFF00210E)),
                onClick = {
                    val lat = latStr.toDoubleOrNull() ?: return@Button
                    val lng = lngStr.toDoubleOrNull() ?: return@Button
                    onConfirm(
                        FavoritePlace(
                            id = UUID.randomUUID().toString().take(8),
                            name = name.ifBlank { "收藏点" }.take(10),
                            lat = lat,
                            lng = lng,
                            mode = mode
                        )
                    )
                }
            ) { Text("保存并同步", fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = TextMuted) }
        }
    )
}

@Composable
private fun DialogField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    keyboardType: KeyboardType = KeyboardType.Text
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, fontSize = 12.sp) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = TextPrimary),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Green.copy(alpha = 0.5f),
            unfocusedBorderColor = Stroke,
            focusedContainerColor = Surface2,
            unfocusedContainerColor = Surface2,
            cursorColor = Green,
            focusedLabelColor = Green,
            unfocusedLabelColor = TextMuted
        ),
        modifier = Modifier.fillMaxWidth()
    )
}

// ---- 辅助 ----

private fun formatDistance(meters: Int): Pair<String, String> =
    if (meters >= 1000) {
        String.format(Locale.US, "%.1f", meters / 1000f) to "km"
    } else {
        meters.toString() to "m"
    }

private fun formatDistanceShort(meters: Int): String =
    if (meters >= 1000) String.format(Locale.US, "%.1fkm", meters / 1000f) else "${meters}m"

private fun turnGlyph(iconCode: Int): String = when (iconCode) {
    2 -> "↰"
    3 -> "↱"
    4 -> "↖"
    5 -> "↗"
    6 -> "↙"
    7 -> "↘"
    8 -> "↶"
    11, 12 -> "↻"
    15 -> "⚑"
    else -> "↑"
}

private fun modeIcon(mode: NavMode) = when (mode) {
    NavMode.WALK -> Icons.Rounded.DirectionsWalk
    NavMode.RIDE -> Icons.Rounded.DirectionsBike
    NavMode.EBIKE -> Icons.Rounded.ElectricBike
}

private fun runPoiSearch(
    context: Context,
    keyword: String,
    city: String,
    center: Pair<Double, Double>?,
    onResult: (List<PoiCandidate>) -> Unit
) {
    try {
        val query = PoiSearchV2.Query(keyword, "", city).apply {
            pageSize = 8
            pageNum = 1
            if (center != null) {
                // 以当前位置为参考点做距离计算并按距离升序，返回“附近”的门店
                setLocation(LatLonPoint(center.first, center.second))
                setDistanceSort(true)
            }
        }
        val search = PoiSearchV2(context, query)
        search.setOnPoiSearchListener(object : PoiSearchV2.OnPoiSearchListener {
            override fun onPoiSearched(result: PoiResultV2?, rCode: Int) {
                if (rCode == 1000 && result != null) {
                    val list = result.pois.orEmpty().mapNotNull { item ->
                        val ll = item.latLonPoint ?: return@mapNotNull null
                        val distance = center?.let {
                            distanceMeters(it.first, it.second, ll.latitude, ll.longitude)
                        }
                        PoiCandidate(
                            title = item.title ?: "未知地点",
                            snippet = item.snippet ?: "",
                            lat = ll.latitude,
                            lng = ll.longitude,
                            distanceMeters = distance
                        )
                    }.sortedBy { it.distanceMeters ?: Int.MAX_VALUE }
                    onResult(list)
                } else {
                    onResult(emptyList())
                }
            }

            override fun onPoiItemSearched(item: PoiItemV2?, rCode: Int) = Unit
        })
        search.searchPOIAsyn()
    } catch (_: Throwable) {
        onResult(emptyList())
    }
}

/** 球面距离（米） */
private fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Int {
    val out = FloatArray(1)
    android.location.Location.distanceBetween(lat1, lng1, lat2, lng2, out)
    return out[0].toInt()
}
