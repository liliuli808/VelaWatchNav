package com.jichi.velanav.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.jichi.velanav.watchinstall.PairingKeyReader
import com.jichi.velanav.watchinstall.QuickApp
import com.jichi.velanav.watchinstall.RpkFile
import com.jichi.velanav.watchinstall.WatchInstaller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WatchInstallScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val installer = remember { WatchInstaller(context) }
    val state by installer.state.collectAsState()
    val scope = rememberCoroutineScope()

    DisposableEffect(installer) {
        onDispose { installer.release() }
    }

    var address by remember { mutableStateOf(installer.savedAddress()) }
    var keyHex by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<String?>(null) }
    var rpk by remember { mutableStateOf<RpkFile?>(null) }
    var rpkFileName by remember { mutableStateOf("") }
    var rpkError by remember { mutableStateOf<String?>(null) }
    var pendingInstall by remember { mutableStateOf<RpkFile?>(null) }
    var autoReading by remember { mutableStateOf(false) }
    var btGranted by remember { mutableStateOf(hasBluetoothPermission(context)) }

    LaunchedEffect(Unit) {
        keyHex = installer.savedKey()
    }

    val btPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        btGranted = granted
        if (!granted) hint = "未授予蓝牙权限，无法连接手表"
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val uri = result.data?.data ?: return@rememberLauncherForActivityResult
        scope.launch {
            hint = "正在读取 RPK…"
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val name = queryDisplayName(context, uri)
                    val file = context.contentResolver.openInputStream(uri)?.use { RpkFile.read(it) }
                        ?: error("无法打开文件")
                    name to file
                }
            }
            hint = null
            loaded.onSuccess { (name, file) ->
                rpk = file
                rpkFileName = name
                rpkError = null
            }.onFailure {
                rpk = null
                rpkError = it.message ?: "RPK 读取失败"
            }
        }
    }

    val statusColor = when {
        state.error != null -> Red
        state.connected -> Green
        state.busy -> Amber
        else -> TextMuted
    }

    Scaffold(
        containerColor = Bg,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("手表安装", color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text("Redmi Watch 4 快应用管理", color = TextMuted, fontSize = 11.sp)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = TextPrimary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Bg)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Section("连接") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(statusColor)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(state.status, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        if (state.busy) {
                            Spacer(Modifier.width(10.dp))
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = Amber
                            )
                        }
                    }
                    state.error?.let {
                        Text(it, color = Red, fontSize = 12.sp)
                    }

                    OutlinedTextField(
                        value = address,
                        onValueChange = { address = it },
                        label = { Text("手表蓝牙地址") },
                        placeholder = { Text("54:2F:04:…") },
                        singleLine = true,
                        enabled = !state.connected && !state.busy,
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors()
                    )

                    OutlinedTextField(
                        value = keyHex,
                        onValueChange = { keyHex = it.trim() },
                        label = { Text("配对密钥（32 位十六进制）") },
                        placeholder = { Text("00000000000000000000000000000000") },
                        singleLine = true,
                        enabled = !state.connected && !state.busy,
                        visualTransformation = if (showKey) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                        colors = fieldColors()
                    )

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(
                            checked = showKey,
                            onCheckedChange = { showKey = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Green,
                                checkedTrackColor = GreenDeep
                            )
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("显示密钥", color = TextMuted, fontSize = 12.sp)
                    }

                    if (!btGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        OutlinedButton(
                            onClick = { btPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("授予“附近的设备”权限") }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val found = installer.findBondedWatchAddress()
                                if (found != null) {
                                    address = found
                                    hint = "已填入已配对设备 $found"
                                } else {
                                    hint = "未找到已配对的 Redmi Watch 4，请先在小米运动健康中配对"
                                }
                            },
                            enabled = !state.connected && !state.busy,
                            modifier = Modifier.weight(1f)
                        ) { Text("自动填地址", fontSize = 12.sp) }

                        OutlinedButton(
                            onClick = {
                                if (autoReading) return@OutlinedButton
                                autoReading = true
                                hint = "正在通过 Root 读取配对信息…"
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching { PairingKeyReader.read(context) }
                                    }
                                    autoReading = false
                                    result.onSuccess { list ->
                                        val info = list.firstOrNull()
                                        if (info != null) {
                                            address = info.mac
                                            keyHex = info.key
                                            hint = "已读取 ${info.name} 的配对信息"
                                        } else {
                                            hint = "数据库中没有找到 Redmi Watch 4 的配对记录"
                                        }
                                    }.onFailure {
                                        hint = it.message ?: "自动读取失败，请手动输入密钥"
                                    }
                                }
                            },
                            enabled = !state.connected && !state.busy && !autoReading,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (autoReading) "读取中…" else "Root 读密钥", fontSize = 12.sp)
                        }
                    }

                    Button(
                        onClick = {
                            if (state.connected) {
                                installer.disconnect()
                            } else {
                                installer.connect(address.trim(), keyHex.trim())
                            }
                        },
                        enabled = !state.busy && (state.connected || (address.isNotBlank() && keyHex.isNotBlank())),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (state.connected) "断开连接" else "连接并鉴权")
                    }

                    hint?.let {
                        Text(it, color = Cyan, fontSize = 12.sp)
                    }
                    Text(
                        "密钥来自小米运动健康的配对数据库（需 Root）；无 Root 时可手动输入。密钥只在本机加密保存。",
                        color = TextMuted,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }

            item {
                Section("安装 RPK") {
                    OutlinedButton(
                        onClick = {
                            val download = DocumentsContract.buildDocumentUri(
                                "com.android.externalstorage.documents",
                                "primary:Download"
                            )
                            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                                addCategory(Intent.CATEGORY_OPENABLE)
                                type = "*/*"
                                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("*/*"))
                                putExtra(DocumentsContract.EXTRA_INITIAL_URI, download)
                            }
                            try {
                                // 部分国产 ROM 的“最近文件”看不到 .rpk；优先用 AOSP DocumentsUI。
                                picker.launch(Intent(intent).setPackage("com.android.documentsui"))
                            } catch (_: ActivityNotFoundException) {
                                picker.launch(intent)
                            }
                        },
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("选择 RPK 文件") }

                    val file = rpk
                    if (file != null) {
                        Text(
                            "${file.name} · ${file.versionName}（versionCode ${file.versionCode}）",
                            color = TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "${file.packageName}\n${file.bytes.size / 1024} KiB · SHA-256 ${file.sha256.take(16)}…",
                            color = TextMuted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 15.sp
                        )
                        if (rpkFileName.isNotBlank()) {
                            Text("文件：$rpkFileName", color = TextMuted, fontSize = 11.sp)
                        }
                        Text(
                            if (file.hasSignature) "包含 META-INF/CERT，签名由手表校验"
                            else "未检测到 META-INF/CERT；手表可能拒绝安装",
                            color = if (file.hasSignature) Green else Amber,
                            fontSize = 12.sp
                        )
                        Button(
                            onClick = { pendingInstall = file },
                            enabled = state.connected && !state.busy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (state.connected) "安装到手表" else "先连接手表")
                        }
                    }
                    rpkError?.let {
                        Text(it, color = Red, fontSize = 12.sp)
                    }
                    Text(
                        "APK 与表端 RPK 必须使用同一签名证书；官方安装包已与官方 RPK 匹配。安装过程请保持手表靠近手机。",
                        color = TextMuted,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }

            item {
                Section("已安装 · ${state.apps.size}") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "快应用列表",
                            color = TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { installer.refreshApps() },
                            enabled = state.connected && !state.busy
                        ) {
                            Icon(
                                Icons.Rounded.Refresh,
                                contentDescription = null,
                                tint = TextMuted,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("刷新", color = TextMuted, fontSize = 12.sp)
                        }
                    }
                    if (state.apps.isEmpty()) {
                        Text(
                            if (state.connected) "设备没有返回已安装快应用" else "连接后读取手表上的快应用",
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                    } else {
                        state.apps.forEach { app ->
                            AppRow(
                                app = app,
                                enabled = state.connected && !state.busy,
                                onLaunch = { installer.launch(app) },
                                onUninstall = { installer.uninstall(app) }
                            )
                        }
                    }
                }
            }

            if (state.busy) {
                item {
                    Section("进度") {
                        LinearProgressIndicator(
                            progress = { state.progress / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp),
                            color = Green,
                            trackColor = Surface3
                        )
                        Text("${state.progress}%", color = TextMuted, fontSize = 11.sp)
                    }
                }
            }

            item {
                Section("日志") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "最近 10 条",
                            color = TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { installer.clearLogs() }) {
                            Text("清空", color = TextMuted, fontSize = 12.sp)
                        }
                    }
                    Text(
                        state.logs.takeLast(10).joinToString("\n").ifEmpty { "暂无日志" },
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 16.sp
                    )
                }
            }
        }
    }

    pendingInstall?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingInstall = null },
            title = { Text("覆盖安装「${target.name}」？") },
            text = {
                Text(
                    "${target.packageName}\n" +
                        "版本 ${target.versionName} / ${target.versionCode}\n" +
                        "大小 ${target.bytes.size} 字节\n\n" +
                        "签名和固件兼容性由手表检查。请保持手表与手机靠近。",
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingInstall = null
                        installer.install(target)
                    }
                ) { Text("覆盖安装") }
            },
            dismissButton = {
                TextButton(onClick = { pendingInstall = null }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun AppRow(
    app: QuickApp,
    enabled: Boolean,
    onLaunch: () -> Unit,
    onUninstall: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(app.name, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(app.packageName, color = TextMuted, fontSize = 11.sp)
        }
        TextButton(onClick = onLaunch, enabled = enabled) {
            Text("启动", fontSize = 12.sp)
        }
        TextButton(onClick = onUninstall, enabled = enabled) {
            Text("卸载", color = Red, fontSize = 12.sp)
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        color = Surface1,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, Stroke),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = TextPrimary,
    unfocusedTextColor = TextPrimary,
    focusedBorderColor = Green,
    unfocusedBorderColor = Stroke,
    focusedLabelColor = Green,
    unfocusedLabelColor = TextMuted,
    cursorColor = Green,
    focusedPlaceholderColor = TextMuted.copy(alpha = 0.5f),
    unfocusedPlaceholderColor = TextMuted.copy(alpha = 0.5f)
)

private fun hasBluetoothPermission(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.BLUETOOTH_CONNECT
    ) == PackageManager.PERMISSION_GRANTED
}

private fun queryDisplayName(context: Context, uri: Uri): String {
    return try {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: uri.lastPathSegment ?: "RPK"
    } catch (_: Throwable) {
        uri.lastPathSegment ?: "RPK"
    }
}
