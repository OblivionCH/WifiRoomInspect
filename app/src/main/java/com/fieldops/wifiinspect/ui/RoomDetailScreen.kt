package com.fieldops.wifiinspect.ui

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.fieldops.wifiinspect.data.AutoFlowHint
import com.fieldops.wifiinspect.data.FloorPicker
import com.fieldops.wifiinspect.data.RoomGroups
import com.fieldops.wifiinspect.data.RoomInfo
import com.fieldops.wifiinspect.data.RoomRecord
import com.fieldops.wifiinspect.data.SchoolPresetRules
import com.fieldops.wifiinspect.data.SchoolPresets
import com.fieldops.wifiinspect.data.ShotRecord
import com.fieldops.wifiinspect.data.SsidRules
import com.fieldops.wifiinspect.data.TestApp
import com.fieldops.wifiinspect.data.TestAppPrefs
import com.fieldops.wifiinspect.data.WifiState
import com.fieldops.wifiinspect.data.WifiStateHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 单班级巡检页。
 *
 * 三块内容，顺序就是现场的操作顺序：
 * 1. 网络连接 —— 先确认连的是哪个 WiFi，必要时跳去系统列表换一个
 * 2. 网络测试 —— 先测延时（TCP），再测连通和下载，自动出结论
 * 3. 已归档 —— 上传第三方 App 的截图，每班一张
 *
 * 没有「完成本间」按钮：完成状态由「有没有归档截图」决定，
 * 归档一张就算完成，删掉就回到未完成。
 */

/**
 * 「网络测试」在 LazyColumn 里的位置：header(0) / network(1) / nettest(2) / archive(3)。
 * 截图前要滚到它，顺序变了这里必须跟着改（以前中间还夹着一张「本周结论」，
 * 1.11.3 并进网络测试卡之后这个下标才第一次真的是网络测试）。
 */
private const val NET_TEST_ITEM_INDEX = 2
@Composable
fun RoomDetailScreen(
    room: RoomInfo,
    state: InspectionUiState,
    liveSpeed: Double,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onPickClass: () -> Unit,
    onRememberSsid: () -> Unit,
    /** 详情页「手动设置」保存单个班的 SSID 与楼层分组（1.15.0）。 */
    onSaveRoomMeta: (String, String) -> Unit,
    onConnectWifi: () -> Unit,
    /** 取消正在进行的 WiFi 连接（1.19.0，「正在连接…」旁的取消入口）。 */
    onCancelConnect: () -> Unit,
    /** 放掉 App 自己的 specifier 连接，交给用户去系统列表手动选网（1.19.0）。 */
    onReleaseWifi: () -> Unit,
    onArchive: (Uri) -> Unit,
    onCaptureNet: (Bitmap) -> Unit,
    onDeleteShot: (ShotRecord) -> Unit,
    onRunNetTest: () -> Unit,
    onCancelNetTest: () -> Unit,
    onRefreshWifi: () -> Unit,
    /** 选班自动连 WiFi 的开关 + 改写入口（存在 SharedPreferences，默认开）。 */
    autoConnectWifi: Boolean,
    onSetAutoConnectWifi: (Boolean) -> Unit,
    /** 进班自动测速并归档的开关 + 改写入口（1.14.0）。 */
    autoInspect: Boolean,
    onSetAutoInspect: (Boolean) -> Unit,
    /** ViewModel 请求把当前这张网络测试卡自动截下来归档（1.14.0）。 */
    autoArchiveRequest: Boolean,
    onAutoArchiveHandled: () -> Unit,
    onToggleNoSignal: () -> Unit,
    imageFileOf: (String) -> File
) {
    val context = LocalContext.current
    val record = state.recordOf(room)
    // 截图前要能把测速卡片滚到顶部，所以列表状态提到这里
    val listState = rememberLazyListState()

    var previewFile by remember { mutableStateOf<File?>(null) }
    var showAppPicker by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<ShotRecord?>(null) }
    var showSsidDialog by remember { mutableStateOf(false) }
    // 「附近的设备」权限（Android 13+）：自动流程提示里要显示是不是缺它，
    // 授权返回 / 从设置页回来都要重读（Refresh 只改 WiFi 状态，权限没变时状态流不会发射）
    var nearbyGranted by remember {
        mutableStateOf(WifiStateHelper.hasNearbyWifiPermission(context))
    }

    val appPrefs = remember(context) { TestAppPrefs(context) }
    var testApp by remember { mutableStateOf(appPrefs.load()) }

    // 系统 Photo Picker：只拿到用户选中的那一张，不需要相册读取权限
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onArchive(uri)
    }

    // 定位权限的申请入口。进入页面时若"已连接但没权限"会自动调一次（见下面的 LaunchedEffect）
    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onRefreshWifi()
        } else {
            Toast.makeText(context, "没有定位权限，读不到 WiFi 名称", Toast.LENGTH_LONG).show()
        }
    }

    // Android 13+ 连 WiFi 要「附近的设备」权限，和定位是两个独立权限。
    // 授权后直接接着连 —— 用户点的是「连接」，不该再让他点第二次
    val nearbyLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        nearbyGranted = granted
        if (granted) {
            onConnectWifi()
        } else {
            Toast.makeText(
                context,
                "没有「附近的设备」权限，连不了 WiFi，可以改用系统 WiFi 列表",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    // 自动流程提示里的「去授权」：只申请权限，不顺手发起连接
    val nearbyHintLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        nearbyGranted = granted
        if (granted) {
            onRefreshWifi()
        } else {
            Toast.makeText(
                context,
                "没有「附近的设备」权限，自动连 WiFi 用不了",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    // 连接前的权限闸口：13 以下没这个权限，直接放行
    val requestConnect: () -> Unit = {
        val needsNearby = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !WifiStateHelper.hasNearbyWifiPermission(context)
        if (needsNearby) {
            nearbyLauncher.launch(Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            onConnectWifi()
        }
    }

    // 读 WiFi 名称需要定位权限（Android 把 SSID 当位置信息）。进页面发现
    // "已连接但没权限"就直接申请一次，不用用户去找那个小链接。
    // permissionAsked 只在内存里记，被拒之后不再反复弹，但「授权」链接还在。
    var permissionAsked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.wifi.connected, state.wifi.needsPermission) {
        if (!permissionAsked && state.wifi.connected && state.wifi.needsPermission) {
            permissionAsked = true
            locationLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    // 从系统设置（定位总开关、权限页）返回时自动重读一次，省得再点「刷新」
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                nearbyGranted = WifiStateHelper.hasNearbyWifiPermission(context)
                onRefreshWifi()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 有定位权限但系统定位开关关着时，SSID 同样读不到，直接把人送到那个开关
    val openLocationSettings: () -> Unit = {
        val intent = Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure {
            Toast.makeText(context, "无法打开定位设置", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * 打开系统 WiFi 列表。
     *
     * 1.7.0 起这只是**兜底**入口：正常路径是卡片里直接点「连接本班 WiFi」
     * （`WifiNetworkSpecifier`，不用离开 App）。只有在没记录过 SSID、
     * 或者一键连接失败（目标不在范围 / 用户在系统框里取消了）时才需要它。
     */
    val openSystemWifiList: () -> Unit = {
        // 1.19.0：去系统列表手动选网前先放掉 App 自己的 specifier 连接/请求 ——
        // 挂着它时系统列表里点别的网络会被压住（点了没反应）
        onReleaseWifi()
        val panel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { context.startActivity(Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        } else {
            false
        }
        if (!panel) {
            val intent = Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }.onFailure {
                Toast.makeText(context, "无法打开系统 WiFi 列表", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val openTestApp: () -> Unit = {
        val app = testApp
        if (app == null) {
            showAppPicker = true
        } else if (!TestAppPrefs.launch(context, app)) {
            Toast.makeText(
                context,
                "「${app.displayName}」打不开，可能已卸载或界面不可启动，请重新选择",
                Toast.LENGTH_LONG
            ).show()
            showAppPicker = true
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                // 没有底部栏了，得自己避开手势导航条，否则最后一张卡片被压住
                .navigationBarsPadding(),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            item("header") {
                DetailHeader(
                    room = room,
                    // 历史周不能显示"今天"的日期 —— 那是写入目标，不是这一行的数据。
                    // 设过教学周就把周号放前面，学校是按"第几周"想事情的
                    dateLabel = when {
                        state.isCurrentWeek ->
                            state.termWeekNo?.let { "第 $it 周 · ${state.dateKey}" }
                                ?: "日期 ${state.dateKey}"
                        else ->
                            state.termWeekNo?.let { "第 $it 周 · 只读" }
                                ?: "只读 · ${state.weekStart} ~ ${state.weekEnd}"
                    },
                    record = record,
                    onBack = onBack,
                    onPickClass = onPickClass
                )
            }
            item("network") {
                NetworkCard(
                    wifi = state.wifi,
                    record = record,
                    testApp = testApp,
                    expectedSsid = state.ssidOf(room),
                    groupLabel = state.groupOf(room),
                    currentWeek = state.isCurrentWeek,
                    nearbyGranted = nearbyGranted,
                    wifiSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
                    netRunning = state.netRunning,
                    wifiConnecting = state.wifiConnecting,
                    wifiConnectingSsid = state.wifiConnectingSsid,
                    autoConnectWifi = autoConnectWifi,
                    onAutoConnectChange = onSetAutoConnectWifi,
                    autoInspect = autoInspect,
                    onAutoInspectChange = onSetAutoInspect,
                    onConnectWifi = requestConnect,
                    onCancelConnect = onCancelConnect,
                    onOpenSystemWifi = openSystemWifiList,
                    onOpenTestApp = openTestApp,
                    onChangeApp = { showAppPicker = true },
                    onRefresh = onRefreshWifi,
                    onRememberSsid = onRememberSsid,
                    onEditSsid = { showSsidDialog = true },
                    onRequestNearby = {
                        // 常量在低版本上会被内联成字符串，但仍显式判版本（lint 的 InlinedApi）
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            nearbyHintLauncher.launch(Manifest.permission.NEARBY_WIFI_DEVICES)
                        }
                    },
                    onRequestPermission = {
                        locationLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                    },
                    onOpenLocationSettings = openLocationSettings
                )
            }
            item("nettest") {
                NetTestCard(
                    room = room,
                    schoolName = state.school,
                    record = record,
                    running = state.netRunning,
                    stage = state.netStage,
                    liveSpeed = liveSpeed,
                    // 1.20.0：卡片上的 WLAN 跟着**记录**走（测速当时连的网）——
                    // 手机之后连去别的班准备测下一间时，这张卡的截图也不该变
                    ssid = if (state.netRunning) state.wifi.ssid else record?.net?.ssid ?: state.wifi.ssid,
                    expectedSsid = state.ssidOf(room),
                    // 1.20.0：设定好的楼栋 / 楼层（路线分组）也显示在测试卡里（含归档截图）
                    // 1.31.0：回退 1.30.0 的「只到楼栋」—— 与网络连接卡的「楼层分组」
                    // 显示同一值（完整分组名，如「1号楼 3楼」）
                    location = state.groupOf(room),
                    termAnchor = state.termAnchor,
                    readOnly = !state.isCurrentWeek,
                    onStart = onRunNetTest,
                    onCancel = onCancelNetTest,
                    onToggleNoSignal = onToggleNoSignal,
                    onPickClass = onPickClass,
                    onCapture = onCaptureNet,
                    onCaptureFailed = {
                        Toast.makeText(
                            context,
                            "卡片没有完整显示在屏幕上，先把「网络测试」滚到中间再截",
                            Toast.LENGTH_LONG
                        ).show()
                    },
                    autoArchive = autoArchiveRequest,
                    onAutoArchiveHandled = onAutoArchiveHandled,
                    // 截图前先把卡片滚到顶部，再等两帧让 onGloballyPositioned
                    // 回填新的坐标 —— 否则卡片只露一半时会截到错的内容
                    beforeCapture = {
                        listState.animateScrollToItem(NET_TEST_ITEM_INDEX)
                        // 三帧：滚动落定 → 布局回填 boundsInRoot → 状态传到截图范围
                        withFrameNanos { }
                        withFrameNanos { }
                        withFrameNanos { }
                    }
                )
            }
            item("archive") {
                ArchivedCard(
                    record = record,
                    busy = state.busy,
                    readOnly = !state.isCurrentWeek,
                    imageFileOf = imageFileOf,
                    onUpload = {
                        picker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    onPreview = { previewFile = it },
                    onDelete = { shot -> deleteTarget = shot }
                )
            }
        }
    }

    if (showSsidDialog) {
        RoomSsidDialog(
            room = room,
            currentSsid = state.ssidOf(room).orEmpty(),
            currentGroup = state.groupOf(room).orEmpty(),
            autoSsid = state.autoSsidMap[room.id],
            presets = state.presets,
            onSave = { ssid, group ->
                onSaveRoomMeta(ssid, group)
                showSsidDialog = false
            },
            onDismiss = { showSsidDialog = false }
        )
    }

    previewFile?.let { file ->
        ImagePreviewDialog(file = file, onDismiss = { previewFile = null })
    }

    deleteTarget?.let { shot ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除这张截图？") },
            text = {
                Text(
                    "删掉后 ${room.fullName} 会回到未完成状态，需要重新测试归档。\n" +
                        "文件不会进相册，删除后无法恢复。\n\n" +
                        shot.fileName
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteShot(shot)
                        deleteTarget = null
                    }
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            }
        )
    }

    if (showAppPicker) {
        TestAppPickerDialog(
            current = testApp,
            onConfirm = { app ->
                appPrefs.save(app)
                testApp = app
                showAppPicker = false
            },
            onClear = {
                appPrefs.clear()
                testApp = null
                showAppPicker = false
            },
            onDismiss = { showAppPicker = false }
        )
    }
}

// ------------------------------------------------------------------ 顶部

@Composable
private fun DetailHeader(
    room: RoomInfo,
    dateLabel: String,
    record: RoomRecord?,
    onBack: () -> Unit,
    onPickClass: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .background(scheme.primary)
            .statusBarsPadding()
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 2.dp, end = 14.dp, top = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = onBack,
                modifier = Modifier.height(34.dp),
                contentPadding = PaddingValues(horizontal = 10.dp)
            ) {
                Text("← 返回", color = scheme.onPrimary, style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.weight(1f))
            if (record?.done == true) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(scheme.onPrimary.copy(alpha = 0.22f))
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text("已完成", color = scheme.onPrimary, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        // 点班级名就弹班级选择 —— 不需要退回主页再点一次
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onPickClass)
                .padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 18.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Text(
                text = room.labelDisplay,
                color = scheme.onPrimary,
                fontSize = 56.sp,
                lineHeight = 60.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.padding(bottom = 6.dp)) {
                Text(
                    text = room.grade,
                    color = scheme.onPrimary.copy(alpha = 0.95f),
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = dateLabel,
                    color = scheme.onPrimary.copy(alpha = 0.75f),
                    style = MaterialTheme.typography.labelSmall
                )
            }
            Spacer(Modifier.weight(1f))
            // 一个小三角，暗示这里能点开
            Text(
                text = "切换 ▾",
                color = scheme.onPrimary.copy(alpha = 0.8f),
                fontSize = 12.sp,
                modifier = Modifier.padding(bottom = 10.dp)
            )
        }
    }
}

// ------------------------------------------------------------------ 卡片容器
// 已抽到 SectionCard.kt，三块内容共用，保证标题字号和内边距一致

// ------------------------------------------------------------------ 网络连接

@Composable
private fun NetworkCard(
    wifi: WifiState,
    record: RoomRecord?,
    testApp: TestApp?,
    expectedSsid: String?,
    groupLabel: String?,
    currentWeek: Boolean,
    nearbyGranted: Boolean,
    wifiSupported: Boolean,
    netRunning: Boolean,
    wifiConnecting: Boolean,
    wifiConnectingSsid: String?,
    autoConnectWifi: Boolean,
    onAutoConnectChange: (Boolean) -> Unit,
    autoInspect: Boolean,
    onAutoInspectChange: (Boolean) -> Unit,
    onConnectWifi: () -> Unit,
    onCancelConnect: () -> Unit,
    onOpenSystemWifi: () -> Unit,
    onOpenTestApp: () -> Unit,
    onChangeApp: () -> Unit,
    onRefresh: () -> Unit,
    onRememberSsid: () -> Unit,
    onEditSsid: () -> Unit,
    onRequestNearby: () -> Unit,
    onRequestPermission: () -> Unit,
    onOpenLocationSettings: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme

    // 自动流程（自动连 WiFi / 自动测速归档）此刻被什么挡着 —— 规则在纯函数里，有单测
    val flowHint = AutoFlowHint.of(
        AutoFlowHint.Input(
            currentWeek = currentWeek,
            autoConnect = autoConnectWifi,
            autoInspect = autoInspect,
            supported = wifiSupported,
            nearbyGranted = nearbyGranted,
            connecting = wifiConnecting,
            running = netRunning,
            connected = wifi.connected,
            currentSsid = if (wifi.connected) wifi.ssid else null,
            needsPermission = wifi.needsPermission,
            locationOff = wifi.locationOff,
            expectedSsid = expectedSsid,
            hasNet = record?.net != null,
            hasShot = record?.shots?.isNotEmpty() == true
        )
    )
    val handleHintAction: (AutoFlowHint.Action) -> Unit = { action ->
        when (action) {
            AutoFlowHint.Action.REQUEST_NEARBY -> onRequestNearby()
            AutoFlowHint.Action.REQUEST_LOCATION -> onRequestPermission()
            AutoFlowHint.Action.OPEN_LOCATION_SETTINGS -> onOpenLocationSettings()
            AutoFlowHint.Action.CONNECT_WIFI -> onConnectWifi()
            AutoFlowHint.Action.EDIT_SSID -> onEditSsid()
            AutoFlowHint.Action.NONE -> Unit
        }
    }

    val dotColor = if (wifi.connected) scheme.primary else scheme.error
    val statusText = when {
        !wifi.connected -> "未连接 WiFi"
        wifi.ssid != null -> "已连接"
        wifi.needsPermission -> "已连接 · 网络名需授权"
        wifi.locationOff -> "已连接 · 定位未开"
        else -> "已连接 · 网络名读不到"
    }

    // 名字读不到时给出可点的下一步：先要权限，权限有了就去开定位开关
    val needPermissionLink = wifi.connected && wifi.ssid == null && wifi.needsPermission
    val needLocationLink = wifi.connected && wifi.ssid == null && wifi.locationOff

    val current = wifi.ssid
    // 连对了 = 记过目标、当前能读到名字、且两者相同。
    // 名字读不到时一律算「没确认」，仍然给连接入口 —— 主动连一次名字就有了
    val onTarget = expectedSsid != null && current != null && current.equals(expectedSsid, ignoreCase = true)
    // 能确认连错了（读到了名字但不是本班那个）。名字读不到时不算错，只是没确认
    val mismatch = expectedSsid != null && current != null && !onTarget

    SectionCard("网络连接") {
        // 状态行：状态 + 网络名 + 两个文字链接。
        //
        // 这里只能有**一个**带 weight 的元素（要么网络名、要么占位 Spacer）。
        // 以前状态文字、网络名、Spacer 三个都带 weight，是按 1:1:1 分剩余宽度，
        // 名字长短一变「刷新」的位置就跟着漂 —— 状态文字给自然宽度，
        // 让网络名独占剩余空间，链接才能稳定贴在右边缘。
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
            Spacer(Modifier.width(8.dp))
            Text(
                text = statusText,
                fontSize = 13.sp,
                color = if (wifi.connected) scheme.onSurface else scheme.error,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (current != null) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = current,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (mismatch) scheme.error else scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.width(4.dp))
            // 系统列表退成兜底：正常路径是下面那个「连接本班 WiFi」，
            // 不用离开 App；这里只在没记录过 SSID 或一键连接失败时才需要
            LinkAction(text = "系统列表", onClick = onOpenSystemWifi, compact = true)
            LinkAction(text = "刷新", onClick = onRefresh, compact = true)
        }

        // ---- 主动作区 ----
        // 1.7.0：一键连接直接摊在卡片上，不再藏在弹层后面。
        //
        // 分支顺序有讲究：`expectedSsid == null`（没记录）必须排在 `!onTarget` 前面，
        // 否则「没记录」会被 `!onTarget` 吃掉；而 `onTarget`（连对了）不掉进任何分支，
        // `when` 作为语句允许没有 else —— 现场不需要点的东西就别出现在界面上
        when {
            wifiConnecting -> {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(15.dp),
                        strokeWidth = 2.dp,
                        color = scheme.primary
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "正在连接「${wifiConnectingSsid ?: ""}」… 系统弹框里点「连接」",
                        fontSize = 12.sp,
                        color = scheme.primary,
                        maxLines = 2,
                        modifier = Modifier.weight(1f)
                    )
                    // 1.19.0：以前这一段只有转圈没有出口，系统框被吞掉时点哪儿都没反应
                    LinkAction(text = "取消", onClick = onCancelConnect)
                }
            }

            mismatch -> {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "本班应连「$expectedSsid」，当前是「$current」",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = scheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onConnectWifi,
                        modifier = Modifier.height(34.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) {
                        Text("连接本班 WiFi", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onRememberSsid,
                        modifier = Modifier.height(34.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) {
                        Text("按当前重记", fontSize = 12.sp)
                    }
                }
            }

            // 没记录过目标：只能用系统列表连一次，或者把当前这个记下来
            expectedSsid == null -> {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "还没有记录本班 WiFi",
                    fontSize = 12.sp,
                    color = scheme.onSurfaceVariant
                )
                if (current != null) {
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "连一次并测速会自动记住",
                            fontSize = 11.sp,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = onRememberSsid,
                            modifier = Modifier.height(34.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp)
                        ) {
                            Text("记为本班", fontSize = 12.sp)
                        }
                    }
                } else {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "点右上角「系统列表」连上本班的网络",
                        fontSize = 11.sp,
                        color = scheme.onSurfaceVariant
                    )
                }
            }

            // 记过目标，但没连上 / 名字读不到 —— 给一个主动连的入口。
            // 这里不用再判 `expectedSsid != null`：上一个分支已经排除了 null，
            // 编译器跨分支就能推断出来（再写一遍反而报"条件恒为真"）
            !onTarget -> {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "本班 WiFi：$expectedSsid",
                        fontSize = 12.sp,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = onConnectWifi,
                        modifier = Modifier.height(34.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) {
                        Text("连接本班 WiFi", fontSize = 12.sp)
                    }
                }
            }
        }

        // 读不到名字时只给「下一步动作」，不再铺一段原理解释 ——
        // 现场看的是"我该点哪儿"，不是 Android 的权限模型。
        if (needPermissionLink || needLocationLink) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (needPermissionLink) {
                    Button(
                        onClick = onRequestPermission,
                        modifier = Modifier.height(34.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) {
                        Text("授予定位权限", fontSize = 12.sp)
                    }
                }
                if (needLocationLink) {
                    OutlinedButton(
                        onClick = onOpenLocationSettings,
                        modifier = Modifier.height(34.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) {
                        Text("打开定位开关", fontSize = 12.sp)
                    }
                }
            }
        } else if (wifi.connected && wifi.ssid == null) {
            // 权限和定位都正常仍读不到，是 ROM 屏蔽。留一行说明，否则用户以为 App 坏了
            Spacer(Modifier.height(6.dp))
            Text(
                text = "系统未返回网络名，不影响测速",
                fontSize = 11.sp,
                color = scheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.height(10.dp))

        // 测试 App 这一行本身就是入口：点名字直接打开，右边「更换」换一个。
        //
        // 原来这里还有个「打开测试 App」的全宽按钮（38dp），加上下面这行说明，
        // 一个低频动作占了两行高度。而它确实低频 —— App 自己就能测速，
        // 第三方 App 只是拿来对比的。压成一行之后，卡片整体短了一截。
        //
        // 代价是可发现性：11sp 灰字没人会想到能点。所以名字用正文色 + Medium，
        // 后面加个 ↗ 暗示"跳到外部 App"，未选时直接用主色的「＋ 选择测试 App」。
        if (testApp == null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onOpenTestApp() }
                    .padding(vertical = 10.dp, horizontal = 2.dp)
            ) {
                Text(
                    text = "＋ 选择测试 App",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = scheme.primary
                )
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onOpenTestApp() }
                        .padding(vertical = 10.dp, horizontal = 2.dp)
                ) {
                    Text(
                        text = "测试 App",
                        fontSize = 11.sp,
                        color = scheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(6.dp))
                    // fill = false：名字短的时候不要把 ↗ 推到右边去
                    Text(
                        text = testApp.displayName,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(3.dp))
                    // ↗ 表示"跳到别的 App"，比另配一个图标资源省事，含义也够
                    Text(text = "↗", fontSize = 12.sp, color = scheme.primary)
                }
                LinkAction(text = "更换", onClick = onChangeApp)
            }
        }

        // 班级级 WiFi / 分组（1.15.0）：显示 + 手动设置入口。
        // 学校手里那张「教室 ↔ SSID」表上的值和现场连到的可能对不上，这里可以直接改，
        // 不用等连上那个网才记得住
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "本班 WiFi / 楼层分组",
                    fontSize = 11.sp,
                    color = scheme.onSurfaceVariant
                )
                Text(
                    text = "${expectedSsid ?: "未设置"} · ${groupLabel ?: "未分组"}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (expectedSsid == null) scheme.error else scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            LinkAction(text = "手动设置", onClick = onEditSsid)
        }

        // 选班自动连：从列表点进一个班就自动切到它绑的 WiFi。系统每次都会弹确认框，
        // 有些人只想看数据不想被弹 —— 留个关掉的口子，关掉后仍可手动点上面的按钮
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "选班自动连 WiFi",
                    fontSize = 12.sp,
                    color = scheme.onSurface
                )
                Text(
                    text = if (autoConnectWifi) {
                        "从列表点进班级时，自动切到它绑的 WiFi"
                    } else {
                        "已关闭 —— 进班级后用上面的「连接本班 WiFi」手动连"
                    },
                    fontSize = 11.sp,
                    color = scheme.onSurfaceVariant
                )
            }
            Switch(
                checked = autoConnectWifi,
                onCheckedChange = onAutoConnectChange
            )
        }

        // 自动测速并归档：进班连上本班 WiFi 之后替用户把「开始测试 + 截图归档」
        // 这两下也点掉。测速要等十来秒、归档会写一张图，所以单独一个开关
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "自动测速并归档",
                    fontSize = 12.sp,
                    color = scheme.onSurface
                )
                Text(
                    text = if (autoInspect) {
                        "连上本班 WiFi 后自动测速，测完自动截图归档"
                    } else {
                        "已关闭 —— 进班级后手动点「开始测试」和「截图归档」"
                    },
                    fontSize = 11.sp,
                    color = scheme.onSurfaceVariant
                )
            }
            Switch(
                checked = autoInspect,
                onCheckedChange = onAutoInspectChange
            )
        }

        // 自动流程为什么没跑（1.15.0）：开关开着却什么都没发生时，把原因和下一步写在这里
        if (flowHint != null) {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = flowHint.text,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = if (flowHint.blocked) scheme.error else scheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                if (flowHint.action != AutoFlowHint.Action.NONE) {
                    LinkAction(
                        text = flowHint.actionLabel,
                        onClick = { handleHintAction(flowHint.action) }
                    )
                }
            }
        }
    }
}

/**
 * 手动设置本班 WiFi / 楼层分组（1.15.0；1.16.0 加预设）。
 *
 * 两个输入框都可以留空：清空 SSID 后进班不会自动连、也不会自动测速（和「从没记过」一样）；
 * 清空分组只是把它移出楼层/路线分组视图。SSID 的校验（32 字节上限等）实时显示，
 * 不合法时保存按钮直接不可点 —— 不让用户点了才知道失败。
 *
 * 预设只是快捷方式（见 [SchoolPresets]）：
 * - 楼层分组用 [FloorGroupPicker]：先选楼栋、再选这栋楼的楼层 / 房间号（1.20.0），
 *   输入框始终可手写任意分组；选了绑过前缀的楼栋会顺手带出 SSID 前缀；
 * - SSID 下面的前缀胶囊点一下加到最前面（已有预设前缀会被替换）；不在预设里的前缀
 *   和完整 SSID 照旧手打，不做任何限制。
 */
@Composable
private fun RoomSsidDialog(
    room: RoomInfo,
    currentSsid: String,
    currentGroup: String,
    /** 1.36.0：按预设自动推导的 SSID（楼栋前缀-楼层-序号）；推不出为 null。 */
    autoSsid: String?,
    presets: SchoolPresets,
    onSave: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var ssid by remember { mutableStateOf(currentSsid) }
    var group by remember { mutableStateOf(currentGroup) }
    val prefixPresets = presets.ssidPrefixes
    val ssidError = if (ssid.isBlank()) null else SsidRules.validate(ssid)
    val groupError = RoomGroups.validate(group)
    val hint = if (autoSsid != null) {
        "没手动填时按预设自动推导（楼栋前缀 - 楼层 - 序号）。改成别的就锁定为手动，以手动为准；" +
            "留空 = 回到自动。"
    } else {
        "手动填这个班应该连的 WiFi 名。留空表示清除 —— 清除后进班不会自动连，" +
            "也不会自动测速，需要手动操作。"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${room.fullName} 的 WiFi") },
        text = {
            Column {
                Text(
                    text = hint,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = ssid,
                    onValueChange = { ssid = it },
                    label = { Text("本班 WiFi（SSID）") },
                    singleLine = true,
                    isError = ssidError != null,
                    modifier = Modifier.fillMaxWidth()
                )
                if (autoSsid != null) {
                    Text(
                        text = "自动推导：$autoSsid",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.primary
                    )
                }
                ssidError?.let {
                    Text(it, color = scheme.error, style = MaterialTheme.typography.labelSmall)
                }
                if (prefixPresets.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    PrefixChips(
                        prefixes = prefixPresets,
                        current = ssid,
                        onPick = { prefix ->
                            ssid = SchoolPresetRules.applyPrefix(ssid, prefix, prefixPresets)
                        }
                    )
                }
                Spacer(Modifier.height(10.dp))
                // 1.20.0：先选楼栋、再选楼层 / 房间号（不是一列混在一起的下拉了）。
                // 选了绑过 SSID 前缀的楼栋时，顺手把 SSID 的前缀带出来（只动空值/旧前缀，
                // 手写的例外网络名不碰 —— 规则在 FloorPicker.applyBoundPrefix）。
                FloorGroupPicker(
                    presets = presets,
                    group = group,
                    onGroupChange = { group = it },
                    onBuildingChange = { building ->
                        val bound = building?.let { presets.prefixOf(it) }
                        if (bound != null) {
                            val next = FloorPicker.applyBoundPrefix(ssid, bound, prefixPresets)
                            if (next != ssid) ssid = next
                        }
                    }
                )
                if (presets.isEmpty) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "可去学校列表「管理 → 预设」里设好楼栋、楼层 / 房间号和 SSID 前缀，" +
                            "填的时候直接点；不设也能手写",
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        color = scheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = ssidError == null && groupError == null,
                onClick = {
                    val value = ssid.trim()
                    // 1.36.0：没改成别的（等于自动推导值）→ 不锁成手动；传空 = 删掉手动值，回到自动跟随
                    val send = if (autoSsid != null && value == autoSsid) "" else value
                    onSave(send, group.trim())
                }
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

/**
 * 行内文字操作。触控高度按 36dp 给，比裸文字好点，又不占地方。
 *
 * [compact] 是给「状态行右侧」用的：那里要和网络名挤一行，
 * 11sp + 6dp 内边距能多腾出十几个 dp 给名字。
 */
@Composable
private fun LinkAction(text: String, onClick: () -> Unit, compact: Boolean = false) {
    Text(
        text = text,
        fontSize = if (compact) 11.sp else 12.sp,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(
                horizontal = if (compact) 6.dp else 8.dp,
                vertical = if (compact) 6.dp else 8.dp
            )
    )
}

// ------------------------------------------------------------------ 已归档

@Composable
private fun ArchivedCard(
    record: RoomRecord?,
    busy: Boolean,
    readOnly: Boolean = false,
    imageFileOf: (String) -> File,
    onUpload: () -> Unit,
    onPreview: (File) -> Unit,
    onDelete: (ShotRecord) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val shots = record?.shots ?: emptyList()

    SectionCard(
        title = "已归档",
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (shots.isEmpty()) "未完成" else "已完成",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (shots.isEmpty()) scheme.onSurfaceVariant else scheme.primary
                )
                // 只读时「上传」整个不画。灰掉的按钮仍然是"能点但点了没用"，
                // 现场只会以为是卡了
                if (!readOnly) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (busy) "处理中…" else "上传",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (busy) scheme.onSurfaceVariant else scheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (busy) scheme.surfaceVariant.copy(alpha = 0.4f)
                                else scheme.primary.copy(alpha = 0.10f)
                            )
                            .clickable(enabled = !busy) { onUpload() }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }
    ) {
        if (shots.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                PhotoIcon(scheme.onSurfaceVariant.copy(alpha = 0.35f))
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "还没有截图",
                    style = MaterialTheme.typography.bodyLarge,
                    color = scheme.onSurface
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (readOnly) {
                        "这一周没有给这个班归档截图"
                    } else {
                        "点右上角「上传」归档一张"
                    },
                    fontSize = 11.sp,
                    color = scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            shots.forEach { shot ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(scheme.surfaceVariant.copy(alpha = 0.6f))
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = shot.fileName,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${formatSize(shot.sizeBytes)} · ${formatTime(shot.createdAt)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant
                        )
                    }
                    // 触控区按 40dp 给足，现场戴手套或走路时也点得中
                    Text(
                        text = "预览",
                        fontSize = 13.sp,
                        color = scheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onPreview(imageFileOf(shot.fileName)) }
                            .padding(horizontal = 10.dp, vertical = 10.dp)
                    )
                    if (!readOnly) {
                        Text(
                            text = "删除",
                            fontSize = 13.sp,
                            color = scheme.error,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = !busy) { onDelete(shot) }
                                .padding(horizontal = 10.dp, vertical = 10.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (readOnly) "历史记录 · 只能预览" else "每班一张，重新归档会替换",
                fontSize = 11.sp,
                color = scheme.onSurfaceVariant
            )
        }
    }
}

/** 空态用的相册图标，纯 Canvas 画，不引图片资源。 */
@Composable
private fun PhotoIcon(color: Color) {
    Canvas(Modifier.size(44.dp)) {
        val stroke = size.width * 0.055f
        val w = size.width
        val h = size.height
        drawRoundRect(
            color = color,
            topLeft = Offset(stroke / 2, h * 0.20f),
            size = Size(w - stroke, h * 0.60f),
            cornerRadius = CornerRadius(w * 0.12f),
            style = Stroke(width = stroke)
        )
        drawCircle(color, radius = w * 0.065f, center = Offset(w * 0.32f, h * 0.36f))
        val mountain = Path().apply {
            moveTo(w * 0.16f, h * 0.72f)
            lineTo(w * 0.40f, h * 0.50f)
            lineTo(w * 0.56f, h * 0.66f)
            lineTo(w * 0.68f, h * 0.56f)
            lineTo(w * 0.84f, h * 0.72f)
            close()
        }
        drawPath(mountain, color)
    }
}

// ------------------------------------------------------------------ 弹窗

@Composable
private fun ImagePreviewDialog(file: File, onDismiss: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val bitmap = remember(file.absolutePath) { decodeSampledBitmap(file.absolutePath) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(18.dp), color = scheme.surface) {
            Column(Modifier.padding(14.dp)) {
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(10.dp))
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = file.name,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                        contentScale = ContentScale.Fit
                    )
                } else {
                    Text(
                        text = "图片读不出来，可能已被删除",
                        color = scheme.error,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                Spacer(Modifier.height(10.dp))
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                    Text("关闭")
                }
            }
        }
    }
}

private enum class PickerStage { APPS, ACTIVITIES, MANUAL }

/**
 * 两级选择器：先选 App，再选它内部的界面。
 *
 * 为什么需要第二级：像「网络测速」这种功能，是手机管家内部的一个 Activity，
 * 没有桌面图标，按 ACTION_MAIN/CATEGORY_LAUNCHER 枚举时根本不会出现。
 * 只有拿到包名 + Activity 全名，用显式 ComponentName 才能直接跳进去。
 */
@Composable
private fun TestAppPickerDialog(
    current: TestApp?,
    onConfirm: (TestApp) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme

    var stage by remember { mutableStateOf(PickerStage.APPS) }
    var loading by remember { mutableStateOf(true) }
    var apps by remember { mutableStateOf<List<TestApp>>(emptyList()) }
    var activities by remember { mutableStateOf<List<TestApp>>(emptyList()) }
    var pickedApp by remember { mutableStateOf<TestApp?>(null) }
    var manualInput by remember { mutableStateOf("") }

    LaunchedEffect(stage, pickedApp) {
        when (stage) {
            PickerStage.APPS -> {
                loading = true
                apps = withContext(Dispatchers.IO) { TestAppPrefs.loadLaunchableApps(context) }
                loading = false
            }

            PickerStage.ACTIVITIES -> {
                val app = pickedApp
                if (app == null) {
                    stage = PickerStage.APPS
                } else {
                    loading = true
                    activities = withContext(Dispatchers.IO) {
                        TestAppPrefs.loadActivities(context, app.packageName)
                    }
                    loading = false
                }
            }

            PickerStage.MANUAL -> loading = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when (stage) {
                    PickerStage.APPS -> "选择测试 App"
                    PickerStage.ACTIVITIES -> "选界面 · ${pickedApp?.label ?: ""}"
                    PickerStage.MANUAL -> "手动输入组件"
                }
            )
        },
        text = {
            Column {
                when (stage) {
                    PickerStage.APPS -> {
                        Text(
                            text = "只列出有桌面图标的 App。如果测速功能藏在某个 App 内部（比如手机管家 → 网络测速），" +
                                "选中该 App 后会继续列出它内部的所有界面。",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))
                        when {
                            loading -> LoadingBox()
                            apps.isEmpty() -> Text("没有找到可启动的应用")
                            else -> LazyColumn(Modifier.heightIn(max = 380.dp)) {
                                items(items = apps, key = { it.packageName }) { app ->
                                    PickerRow(
                                        title = app.label,
                                        subtitle = app.packageName,
                                        onClick = {
                                            pickedApp = app
                                            stage = PickerStage.ACTIVITIES
                                        }
                                    )
                                }
                            }
                        }
                    }

                    PickerStage.ACTIVITIES -> {
                        val app = pickedApp
                        Text(
                            text = "选一个界面作为一键直达目标。列表只显示可被外部启动的界面，" +
                                "测速 / 网络相关的已排在前面。",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))
                        if (loading) {
                            LoadingBox()
                        } else {
                            LazyColumn(Modifier.heightIn(max = 380.dp)) {
                                item(key = "root") {
                                    PickerRow(
                                        title = "直接打开 App（默认入口）",
                                        subtitle = app?.packageName ?: "",
                                        onClick = {
                                            app?.let { onConfirm(it.copy(activityName = null, activityLabel = null)) }
                                        }
                                    )
                                }
                                if (activities.isEmpty()) {
                                    item(key = "empty") {
                                        Text(
                                            text = "这个 App 没有可被外部启动的界面。用「直接打开 App」，或者点右上角手动输入。",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = scheme.onSurfaceVariant,
                                            modifier = Modifier.padding(vertical = 8.dp)
                                        )
                                    }
                                } else {
                                    items(items = activities, key = { it.activityName ?: it.packageName }) { act ->
                                        PickerRow(
                                            title = act.activityLabel
                                                ?: act.activityName?.substringAfterLast('.')
                                                ?: "（无名称界面）",
                                            subtitle = act.activityName ?: "",
                                            onClick = { onConfirm(act) }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    PickerStage.MANUAL -> {
                        Text(
                            text = "三种写法都认：\n" +
                                "· com.huawei.systemmanager\n" +
                                "· com.huawei.systemmanager/.speedtest.SpeedTestActivity\n" +
                                "· com.huawei.systemmanager/com.huawei.systemmanager.speedtest.SpeedTestActivity",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = manualInput,
                            onValueChange = { manualInput = it },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 2,
                            maxLines = 4,
                            placeholder = {
                                Text(
                                    text = "com.huawei.systemmanager/.speedtest.SpeedTestActivity",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "不确定组件名的话：手机连电脑开 USB 调试，用 adb 打开测速页后执行 " +
                                "dumpsys activity activities，就能看到当前界面的完整组件名。",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            when (stage) {
                PickerStage.MANUAL -> TextButton(
                    onClick = { TestAppPrefs.parseComponent(manualInput)?.let(onConfirm) },
                    enabled = TestAppPrefs.parseComponent(manualInput) != null
                ) {
                    Text("确定")
                }

                else -> TextButton(onClick = { stage = PickerStage.MANUAL }) { Text("手动输入") }
            }
        },
        dismissButton = {
            Row {
                if (stage == PickerStage.APPS && current != null) {
                    TextButton(onClick = onClear) { Text("清除已选") }
                }
                if (stage == PickerStage.APPS) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                } else {
                    TextButton(onClick = { stage = PickerStage.APPS }) { Text("返回") }
                }
            }
        }
    )
}

@Composable
private fun PickerRow(title: String, subtitle: String, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun LoadingBox() {
    Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp)
    }
}
