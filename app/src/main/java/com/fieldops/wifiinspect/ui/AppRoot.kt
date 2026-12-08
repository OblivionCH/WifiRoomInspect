package com.fieldops.wifiinspect.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.platform.LocalContext
import com.fieldops.wifiinspect.data.RoomInfo

/**
 * 应用入口：只做两件事——决定当前显示哪个页面、统一处理 Snackbar。
 * 页面切换用状态而不是 Navigation 库，两个页面没必要引入额外依赖。
 */
@Composable
fun AppRoot(vm: InspectionViewModel = viewModel()) {
    // 用 collectAsStateWithLifecycle 而不是 collectAsState：退到后台就停止收集。
    // 测速过程中按 home 键，liveSpeed 每 100ms 发一次值，不停收集会让被冻结的界面
    // 一直排队重组
    val state by vm.state.collectAsStateWithLifecycle()
    val liveSpeed by vm.liveSpeed.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var selectedRoomId by rememberSaveable { mutableStateOf<String?>(null) }

    // 所有操作结果（归档成功 / 导出路径 / 报错）统一走 Snackbar
    LaunchedEffect(state.message) {
        val message = state.message
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            vm.clearMessage()
        }
    }

    // App 挂着过夜再回来时，日期和周次可能已经变了，重新算一次
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) vm.checkDateRollover()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 导出成功后直接拉起微信（装了就直连，没装退回系统分享面板）。
    // 失败也不拦路 —— 文件已经落在下载目录，Snackbar 里还写着路径。
    val context = LocalContext.current
    LaunchedEffect(state.exported) {
        val export = state.exported ?: return@LaunchedEffect
        val uri = export.uri
        if (uri != null) {
            ShareSender.shareZip(
                context = context,
                uri = uri,
                displayName = export.displayPath.substringAfterLast('/')
            )
        }
        vm.clearExported()
    }

    val selectedRoom: RoomInfo? = state.classes.firstOrNull { it.id == selectedRoomId }

    if (selectedRoom == null) {
        var showCalendar by rememberSaveable { mutableStateOf(false) }

        RoomListScreen(
            state = state,
            snackbarHostState = snackbarHostState,
            onRoomClick = { selectedRoomId = it.id },
            onExport = vm::exportWeek,
            onRetry = vm::reload,
            onAddClass = vm::addClass,
            onRemoveClass = vm::removeClass,
            onOpenCalendar = {
                vm.refreshDaysWithData()
                showCalendar = true
            },
            onBackToCurrentWeek = vm::backToCurrentWeek
        )

        if (showCalendar) {
            CalendarSheet(
                state = state,
                onPickWeek = { week ->
                    showCalendar = false
                    vm.selectWeek(week)
                },
                onBackToCurrent = {
                    showCalendar = false
                    vm.backToCurrentWeek()
                },
                onSetTermStart = vm::setTermStart,
                onSetTermWeek = vm::setTermCurrentWeek,
                onClearTerm = vm::clearTerm,
                onDismiss = { showCalendar = false }
            )
        }
    } else {
        // 进入详情时以磁盘为准校正一次，防止清单和文件不同步
        LaunchedEffect(selectedRoom.id, state.week) { vm.refreshRoom(selectedRoom) }

        var showPicker by remember { mutableStateOf(false) }

        RoomDetailScreen(
            room = selectedRoom,
            state = state,
            liveSpeed = liveSpeed,
            snackbarHostState = snackbarHostState,
            onBack = { selectedRoomId = null },
            onPickClass = { showPicker = true },
            onRememberSsid = { vm.rememberCurrentSsid(selectedRoom) },
            onConnectWifi = { vm.connectRoomWifi(selectedRoom) },
            onArchive = { uri -> vm.archiveFromPicker(selectedRoom, uri) },
            onCaptureNet = { bitmap -> vm.archiveNetBitmap(selectedRoom, bitmap) },
            onDeleteShot = { shot -> vm.deleteShot(selectedRoom, shot) },
            onRunNetTest = { vm.runNetTest(selectedRoom) },
            onCancelNetTest = vm::cancelNetTest,
            onRefreshWifi = vm::refreshWifi,
            imageFileOf = { fileName -> vm.imageFile(selectedRoom, fileName) }
        )

        if (showPicker) {
            ClassPickerSheet(
                state = state,
                currentId = selectedRoom.id,
                onPick = { room ->
                    showPicker = false
                    selectedRoomId = room.id
                },
                onDismiss = { showPicker = false }
            )
        }

        BackHandler { selectedRoomId = null }
    }
}
