package com.fieldops.wifiinspect.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.fieldops.wifiinspect.data.CrashLog
import com.fieldops.wifiinspect.data.RoomInfo
import com.fieldops.wifiinspect.data.SchoolEntry
import com.fieldops.wifiinspect.data.SchoolPresetStore
import com.fieldops.wifiinspect.data.SchoolStore
import com.fieldops.wifiinspect.data.SchoolSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 应用入口。**只做一件事：决定"现在看哪一所学校"**，然后把剩下的交给 [SchoolApp]。
 *
 * 1.9.0 之前这里是两页（班级列表 / 班级详情），因为 App 只服务一所学校。
 * 加了学校这一层之后，页面变成三层 —— 学校列表（不属于任何学校）→ 某所学校的
 * 班级列表 → 某所学校的班级详情。中间那层的所有数据都绑定在选中的学校上，
 * 所以它被整体放进 [SchoolApp]，由 `key(school.id)` 兜住状态边界。
 */
@Composable
fun AppRoot() {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext }
    val schoolStore = remember(appContext) { SchoolStore(appContext) }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    // 在线升级（1.17.0）：Activity 级 ViewModel（不带 key），换学校不重建也不重查。
    // 自动检查每次进程只跑一次、失败或没更新都静默；弹窗统一由 [UpdateDialogs] 托管
    val updateVm: UpdateViewModel = viewModel()
    val updateState by updateVm.state.collectAsStateWithLifecycle()
    LaunchedEffect(updateVm) { updateVm.autoCheck() }

    // 从系统「安装未知应用」设置页返回时：若已授权，自动接着拉起安装器
    val updateLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(updateLifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) updateVm.onResumed()
        }
        updateLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { updateLifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 上次运行时有没有留下闪退记录（有就弹出来让用户复制发给开发者）
    var crashText by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(appContext) {
        val text = withContext(Dispatchers.IO) { CrashLog.consume(appContext.filesDir) }
        if (!text.isNullOrBlank()) crashText = text
    }

    /** null = 还在读注册表（首次升级要从老数据复制，可能要几秒）。 */
    var schools by remember { mutableStateOf<List<SchoolSummary>?>(null) }
    var currentId by rememberSaveable { mutableStateOf<String?>(null) }

    // 一次性把注册表读出来。首次启动会在这里做老数据复制（s1），
    // 所以必须放在 IO 线程且界面显示加载态 —— 不能"先显示空学校列表再补上"，
    // 用户在那一刻点了「添加学校」，就会在迁移还没跑完时又建一所
    LaunchedEffect(schoolStore) {
        schools = withContext(Dispatchers.IO) { schoolStore.loadAll() }
    }

    fun refreshSchools() {
        scope.launch { schools = withContext(Dispatchers.IO) { schoolStore.loadAll() } }
    }

    fun showMessage(text: String) {
        scope.launch { snackbarHostState.showSnackbar(text) }
    }

    val current: SchoolEntry? = schools?.firstOrNull { it.entry.id == currentId }?.entry

    if (schools == null) {
        CenterBox { CircularProgressIndicator() }
        return
    }

    if (current == null) {
        SchoolListScreen(
            schools = schools,
            snackbarHostState = snackbarHostState,
            updateState = updateState,
            onCheckUpdate = updateVm::checkNow,
            onOpen = { currentId = it.id },
            onAdd = { name, template ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching { schoolStore.add(name, template) }
                    }
                    result.onSuccess { entry ->
                        // 先把新清单读回来再切过去：反过来的话会有一帧
                        // "还在学校列表、但已经选中一所不存在的学校"
                        schools = withContext(Dispatchers.IO) { schoolStore.loadAll() }
                        // 建完直接进去：建一所学校的目的就是"开始干活"，
                        // 让用户再点一次卡片是多余的一步
                        currentId = entry.id
                    }.onFailure { showMessage(it.message ?: "添加失败") }
                }
            },
            onRename = { school, name ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching { schoolStore.rename(school.id, name) }
                    }
                    result.onSuccess { refreshSchools() }
                        .onFailure { showMessage(it.message ?: "改名失败") }
                }
            },
            onRemove = { school ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching { schoolStore.remove(school.id) }
                    }
                    result.onSuccess {
                        refreshSchools()
                        showMessage("已移除「${school.name}」，数据挪到了 schools/_trash")
                    }.onFailure { showMessage(it.message ?: "移除失败") }
                }
            },
            onSavePresets = { school, presets ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching { SchoolPresetStore(schoolStore.dirOf(school.id)).save(presets) }
                    }
                    result.onSuccess {
                        refreshSchools()
                        showMessage("已保存「${school.name}」的楼栋 / 前缀预设")
                    }.onFailure { showMessage(it.message ?: "保存预设失败") }
                }
            }
        )
    } else {
        // key(school.id)：切学校时把这里面的 rememberSaveable（当前打开的班级）清掉。
        // ViewModel 不靠它区分 —— 那是 viewModel(key = ...) 的事，见 [SchoolApp]
        key(current.id) {
            SchoolApp(
                school = current,
                schools = schools.orEmpty().map { it.entry },
                snackbarHostState = snackbarHostState,
                onSwitchSchool = { currentId = it.id },
                onManageSchools = { currentId = null }
            )
        }
    }

    // 升级弹窗放在最外层：冷启动自动检查时用户可能已经点进某所学校了，
    // 只挂在「学校列表」页上的话就永远看不见更新提示
    UpdateDialogs(
        state = updateState,
        onDownload = updateVm::download,
        onInstall = updateVm::install,
        onRetryCheck = updateVm::checkNow,
        onDismiss = updateVm::dismiss,
        onSaveSource = updateVm::saveSource
    )

    crashText?.let { text ->
        val clipboard = LocalClipboardManager.current
        AlertDialog(
            onDismissRequest = { crashText = null },
            title = { Text("上次运行闪退了") },
            text = {
                Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        text = "下面这段错误记录可以复制发给开发者定位问题：",
                        fontSize = 12.sp
                    )
                    Text("\n")
                    SelectionContainer {
                        Text(text = text, fontSize = 11.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(text))
                        crashText = null
                        showMessage("已复制闪退记录")
                    }
                ) { Text("复制") }
            },
            dismissButton = {
                TextButton(onClick = { crashText = null }) { Text("关闭") }
            }
        )
    }
}

/**
 * 一所学校内部的两页：班级列表 ↔ 班级详情。
 *
 * 页面切换用状态而不是 Navigation 库，两个页面没必要引入额外依赖。
 */
@Composable
private fun SchoolApp(
    school: SchoolEntry,
    schools: List<SchoolEntry>,
    snackbarHostState: SnackbarHostState,
    onSwitchSchool: (SchoolEntry) -> Unit,
    onManageSchools: () -> Unit
) {
    // key 必须显式给：`viewModel()` 默认按"调用位置在组合里的哈希"取 key，
    // 而这个调用位置在切换学校时是**同一个**，不显式区分就会拿到上一所学校的 ViewModel，
    // 于是切到新学校看到的还是旧学校的班级。代价是每所学校的 ViewModel 都留在
    // Activity 的 ViewModelStore 里（只有几所，占用可忽略），换来的是切回上一所
    // 学校时不用重新读盘。
    val vm: InspectionViewModel = viewModel(
        key = "school:${school.id}",
        factory = InspectionViewModel.factory(school)
    )

    // 预设是在学校列表「管理」里改的；这个 ViewModel 按学校 key 缓存着，
    // 回到这所学校时重新读一次预设，免得还拿着改之前的列表
    LaunchedEffect(school.id) { vm.reloadPresets() }

    // 用 collectAsStateWithLifecycle 而不是 collectAsState：退到后台就停止收集。
    // 测速过程中按 home 键，liveSpeed 每 100ms 发一次值，不停收集会让被冻结的界面
    // 一直排队重组
    val state by vm.state.collectAsStateWithLifecycle()
    val liveSpeed by vm.liveSpeed.collectAsStateWithLifecycle()
    var selectedRoomId by rememberSaveable { mutableStateOf<String?>(null) }
    var showSchoolPicker by remember { mutableStateOf(false) }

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
            if (event == Lifecycle.Event.ON_RESUME) {
                vm.checkDateRollover()
                vm.reloadPresets()
            }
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

    // 状态图同理，但走的是图片意图 —— 微信会把它当图片消息发出去，
    // 群里看到的就是一张图，不用再点开文件
    LaunchedEffect(state.postedImage) {
        val image = state.postedImage ?: return@LaunchedEffect
        val uri = image.uri
        if (uri != null) {
            ShareSender.shareImage(
                context = context,
                uri = uri,
                displayName = image.displayPath.substringAfterLast('/')
            )
        }
        vm.clearPostedImage()
    }

    val selectedRoom: RoomInfo? = state.classes.firstOrNull { it.id == selectedRoomId }

    // 选中班级就自动切到它绑定的 WiFi（可在详情页「网络连接」卡片里关掉）。
    // 放在 LaunchedEffect 而不是点击回调里：点格子、详情页弹层切班、旋转屏幕恢复
    // 走的是同一条路；同一个班靠 ViewModel 里记的 lastOpenedRoomId 去重
    LaunchedEffect(selectedRoomId) {
        if (selectedRoom == null) vm.onRoomClosed() else vm.onRoomOpened(selectedRoom)
    }

    if (selectedRoom == null) {
        // 班级列表的上一级是学校列表（第一屏）：系统返回键回学校列表，不要直接退出 App。
        // 详情页那一层（else 分支）有自己的 BackHandler（返回班级列表），两边不同时在场。
        BackHandler { onManageSchools() }

        var showCalendar by rememberSaveable { mutableStateOf(false) }
        var showFeishu by rememberSaveable { mutableStateOf(false) }

        RoomListScreen(
            state = state,
            snackbarHostState = snackbarHostState,
            onRoomClick = { selectedRoomId = it.id },
            onExport = vm::exportWeek,
            // 传的是 Activity 的 context（LocalContext 这个），不是 applicationContext ——
            // 状态图要在 Dialog 里离屏渲染，Application context 建不出 window
            onPostStatus = { vm.postStatusImage(context) },
            onRetry = vm::reload,
            onAddClass = vm::addClass,
            onRemoveClass = vm::removeClass,
            onAddGrade = vm::addGrade,
            onRenameGrade = vm::renameGrade,
            onRemoveGrade = vm::removeGrade,
            onOpenCalendar = {
                vm.refreshDaysWithData()
                showCalendar = true
            },
            onBackToCurrentWeek = vm::backToCurrentWeek,
            onPreviewCodes = { direction -> vm.previewCodes(direction) },
            onApplyCodes = vm::applyCodePlan,
            onDismissCodes = vm::dismissCodePlan,
            onApplyMigration = { plan, message -> vm.applyMigration(plan, message) },
            onOpenSchoolPicker = { showSchoolPicker = true },
            onOpenFeishu = { showFeishu = true },
            onApplyMeta = { patch, note -> vm.applyRoomMeta(patch, note) },
            onReorderBuildings = vm::reorderBuildings
        )


        if (showSchoolPicker) {
            SchoolPickerSheet(
                schools = schools,
                currentId = school.id,
                onPick = { picked ->
                    showSchoolPicker = false
                    // 点自己就把弹层收掉，不做"重新加载当前学校"——
                    // 那会让人以为刚才误触了什么
                    if (picked.id != school.id) onSwitchSchool(picked)
                },
                onManage = {
                    showSchoolPicker = false
                    onManageSchools()
                },
                onDismiss = { showSchoolPicker = false }
            )
        }

        if (showFeishu) {
            FeishuSettingsSheet(
                state = state,
                onSave = vm::saveFeishuSettings,
                onTest = vm::testFeishu,
                onSync = { vm.flushFeishu() },
                onInitWeeks = vm::initFeishuWeeks,
                onUnbind = vm::unbindFeishu,
                onClearNotice = vm::clearFeishuNotice,
                onDismiss = { showFeishu = false }
            )
        }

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
            onSaveRoomMeta = { ssid, group -> vm.saveRoomMeta(selectedRoom, ssid, group) },
            onConnectWifi = { vm.connectRoomWifi(selectedRoom) },
            onCancelConnect = vm::cancelWifiConnect,
            onReleaseWifi = vm::releaseWifiConnection,
            onArchive = { uri -> vm.archiveFromPicker(selectedRoom, uri) },
            onCaptureNet = { bitmap -> vm.archiveNetBitmap(selectedRoom, bitmap) },
            onDeleteShot = { shot -> vm.deleteShot(selectedRoom, shot) },
            onRunNetTest = { vm.runNetTest(selectedRoom) },
            onCancelNetTest = vm::cancelNetTest,
            onRefreshWifi = vm::refreshWifi,
            autoConnectWifi = state.autoConnectWifi,
            onSetAutoConnectWifi = vm::setAutoConnectWifi,
            autoInspect = state.autoInspect,
            onSetAutoInspect = vm::setAutoInspect,
            autoArchiveRequest = state.autoArchiveRoomId == selectedRoom.id,
            onAutoArchiveHandled = { vm.clearAutoArchive(selectedRoom.id) },
            onToggleNoSignal = { vm.toggleNoSignal(selectedRoom) },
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
