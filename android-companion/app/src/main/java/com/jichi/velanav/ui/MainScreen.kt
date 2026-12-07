package com.jichi.velanav.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amap.api.services.core.PoiItemV2
import com.amap.api.services.poisearch.PoiResultV2
import com.amap.api.services.poisearch.PoiSearchV2
import com.jichi.velanav.model.FavoritePlace
import com.jichi.velanav.model.NavMode
import com.jichi.velanav.model.NavServiceState
import com.jichi.velanav.model.PoiCandidate
import java.util.UUID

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
    onSyncFavorites: () -> Unit
) {
    var selectedMode by remember { mutableStateOf(NavMode.RIDE) }
    var searchKeyword by remember { mutableStateOf("") }
    var searchCity by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<PoiCandidate>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var showAddFavDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("VelaNav · Redmi Watch 导航桥接", fontWeight = FontWeight.Bold) }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. 手表连接状态卡
            item {
                WatchStatusCard(
                    state = state,
                    onReconnect = onReconnectWatch,
                    onPingWake = onPingWatch,
                    onSyncFavs = onSyncFavorites
                )
            }

            // 2. 实时导航控制卡（运行中显示）
            if (state.isNavigating) {
                item {
                    ActiveNavCard(state = state, onStop = onStopNav)
                }
            }

            // 错误提示
            state.lastError?.let { err ->
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF3A1515))) {
                        Text(
                            text = err,
                            color = Color(0xFFFF8A80),
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }

            // 3. 出行模式与模拟导航开关
            item {
                Card {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("出行模式", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            NavMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = selectedMode == mode,
                                    onClick = { selectedMode = mode },
                                    label = { Text(mode.label) }
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text("室内模拟导航 (NaviType.EMULATOR)", fontWeight = FontWeight.Medium)
                                Text(
                                    "无需出门即可测试 1Hz 诱导、轨迹渲染与震动",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF90A4AE)
                                )
                            }
                            Switch(
                                checked = state.emulatorMode,
                                onCheckedChange = onToggleEmulator
                            )
                        }
                    }
                }
            }

            // 4. 高德 POI 搜索发起导航
            item {
                Card {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("搜索目的地（自动唤醒手表）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = searchKeyword,
                                onValueChange = { searchKeyword = it },
                                placeholder = { Text("输入地点，如：中关村地铁站") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            Button(
                                enabled = searchKeyword.isNotBlank() && !searching,
                                onClick = {
                                    searching = true
                                    runPoiSearch(context, searchKeyword.trim(), searchCity.trim()) { list ->
                                        searchResults = list
                                        searching = false
                                    }
                                }
                            ) {
                                Text(if (searching) "搜索中" else "搜索")
                            }
                        }
                        if (searchResults.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            searchResults.forEach { poi ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(poi.title, fontWeight = FontWeight.Bold)
                                        Text(
                                            poi.snippet.ifBlank { "${poi.lat}, ${poi.lng}" },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color(0xFF90A4AE)
                                        )
                                    }
                                    TextButton(onClick = {
                                        onSaveFavorite(
                                            FavoritePlace(
                                                id = UUID.randomUUID().toString().take(8),
                                                name = poi.title.take(10),
                                                lat = poi.lat,
                                                lng = poi.lng,
                                                mode = selectedMode
                                            )
                                        )
                                    }) {
                                        Text("收藏")
                                    }
                                    Button(onClick = {
                                        onStartNav(poi.title, poi.lat, poi.lng, selectedMode)
                                    }) {
                                        Text("导航")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 5. 收藏夹管理（同步至手表一键发起）
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "手表快捷收藏 (${favorites.size}/8)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = { showAddFavDialog = true }) {
                        Text("+ 手动添加")
                    }
                }
            }

            items(favorites, key = { it.id }) { fav ->
                Card {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${fav.name} · ${fav.mode.label}", fontWeight = FontWeight.Bold)
                            Text(
                                String.format("%.5f, %.5f", fav.lat, fav.lng),
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF90A4AE)
                            )
                        }
                        TextButton(onClick = { onDeleteFavorite(fav.id) }) {
                            Text("删除", color = Color(0xFFFF8A80))
                        }
                        Button(onClick = { onStartNav(fav.name, fav.lat, fav.lng, fav.mode) }) {
                            Text("出发")
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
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
private fun WatchStatusCard(
    state: NavServiceState,
    onReconnect: () -> Unit,
    onPingWake: () -> Unit,
    onSyncFavs: () -> Unit
) {
    val connected = state.watchState.connected
    Card {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.watchState.nodeName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (connected) Color(0xFF00E676) else Color(0xFFFF8A80)
                    )
                    Text(
                        text = state.watchState.statusDetail,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFB0BEC5)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onReconnect) { Text("刷新连接") }
                Button(onClick = onPingWake) { Text("唤醒手表") }
                OutlinedButton(onClick = onSyncFavs) { Text("同步收藏") }
            }
        }
    }
}

@Composable
private fun ActiveNavCard(
    state: NavServiceState,
    onStop: () -> Unit
) {
    val tick = state.lastTick
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF0E291C))) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "导航中 · ${state.destinationName} (${state.mode.label})",
                    color = Color(0xFF00E676),
                    fontWeight = FontWeight.Bold
                )
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F)),
                    onClick = onStop
                ) {
                    Text("结束导航", color = Color.White)
                }
            }
            Spacer(Modifier.height(8.dp))
            if (tick != null) {
                Text(
                    text = "${tick.segDistMeters}m 后进入 ${tick.nextRoad}",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "总剩余 ${tick.remDistMeters}m · ${tick.remTimeSec / 60}分 · 航向 ${tick.headingDeg}° · 窗口点数 ${state.windowPointCount}",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFB0BEC5)
                )
            } else {
                Text("正在规划路线并等待高德定位回调...", color = Color(0xFFB0BEC5))
            }
        }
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
        title = { Text("添加常用收藏地点") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("名称（如：回家）") })
                OutlinedTextField(value = latStr, onValueChange = { latStr = it }, label = { Text("纬度 (GCJ-02)") })
                OutlinedTextField(value = lngStr, onValueChange = { lngStr = it }, label = { Text("经度 (GCJ-02)") })
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NavMode.entries.forEach { m ->
                        FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m.label) })
                    }
                }
            }
        },
        confirmButton = {
            Button(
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
            ) { Text("保存并同步") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

private fun runPoiSearch(
    context: Context,
    keyword: String,
    city: String,
    onResult: (List<PoiCandidate>) -> Unit
) {
    try {
        val query = PoiSearchV2.Query(keyword, "", city).apply {
            pageSize = 6
            pageNum = 1
        }
        val search = PoiSearchV2(context, query)
        search.setOnPoiSearchListener(object : PoiSearchV2.OnPoiSearchListener {
            override fun onPoiSearched(result: PoiResultV2?, rCode: Int) {
                if (rCode == 1000 && result != null) {
                    val list = result.pois.orEmpty().mapNotNull { item ->
                        val ll = item.latLonPoint ?: return@mapNotNull null
                        PoiCandidate(
                            title = item.title ?: "未知地点",
                            snippet = item.snippet ?: "",
                            lat = ll.latitude,
                            lng = ll.longitude
                        )
                    }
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
