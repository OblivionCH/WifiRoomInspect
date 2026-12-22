package com.fieldops.wifiinspect.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as listItems
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.fieldops.wifiinspect.data.ClassMigration
import com.fieldops.wifiinspect.data.GradeRules
import com.fieldops.wifiinspect.data.RoomGroups
import com.fieldops.wifiinspect.data.RoomInfo
import com.fieldops.wifiinspect.data.RoomRecord
import com.fieldops.wifiinspect.data.WeeklySummary
import com.fieldops.wifiinspect.ui.theme.AppStyle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 班级列表页：按年级（高一/高二/高三）分组、一行四个长方形格子平铺。
 *
 * 删除班级走「管理模式」而不是长按：`detectTapGestures` 的 onLongPress 在手指
 * 还按在屏幕上时就回调，确认框突然弹出，手指抬起的位置如果正好落在「移除」
 * 按钮上就直接确认了 —— 这是误删的真正原因，不是手抖。
 * 现在长按只是进入管理模式（无破坏、可随时退出），真正删除必须点格子右上角的 ×。
 */
@Composable
fun RoomListScreen(
    state: InspectionUiState,
    snackbarHostState: SnackbarHostState,
    onRoomClick: (RoomInfo) -> Unit,
    onExport: () -> Unit,
    /** 生成这一周的状态图（发微信群用）。历史周也能生成 —— 只读不影响出图。 */
    onPostStatus: () -> Unit,
    onRetry: () -> Unit,
    onAddClass: (String, String) -> Unit,
    onRemoveClass: (RoomInfo) -> Unit,
    /** 年级管理：改名 / 新增人工年级 / 删除空的人工年级。 */
    onAddGrade: (String) -> Unit,
    onRenameGrade: (String, String) -> Unit,
    onRemoveGrade: (String) -> Unit,
    onOpenCalendar: () -> Unit,
    onBackToCurrentWeek: () -> Unit,
    /** 算一遍班号格式转换方案（只算不改），结果放 state.codePlan。 */
    onPreviewCodes: (ClassMigration.Direction) -> Unit,
    /** 确认迁移：按 state.codePlan 里的方案改班号。 */
    onApplyCodes: () -> Unit,
    onDismissCodes: () -> Unit,
    /** 批量移入年级：按算好的方案落盘（1.20.0）。 */
    onApplyMigration: (ClassMigration.Plan, String) -> Unit,
    /** 点标题上的校名（▾）—— 切换学校 / 管理学校都从这个弹层走。 */
    onOpenSchoolPicker: () -> Unit,
    /** 点头部那条飞书状态行 —— 配置 / 立即同步 / 初始化周行。 */
    onOpenFeishu: () -> Unit,
    /** 批量保存班级级 WiFi / 楼层分组修改（1.15.0）；第二个参数是保存后的提示，null 用默认文案。 */
    onApplyMeta: (RoomMetaPatch, String?) -> Unit,
    /** 批量填入页里拖动楼栋后的新顺序（1.24.0），落盘到学校预设。 */
    onReorderBuildings: (List<String>) -> Unit
) {
    val context = LocalContext.current

    var addTarget by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<RoomInfo?>(null) }
    var manageMode by rememberSaveable { mutableStateOf(false) }
    var gradeMgrOpen by remember { mutableStateOf(false) }
    // 本周巡检小结的文本；非空时弹窗显示并提供一键复制（1.14.0）
    var summaryText by remember { mutableStateOf<String?>(null) }
    // 列表按「年级」还是「楼层/路线分组」显示（1.15.0，只在本会话记住；没设过分组时不显示切换）
    var groupView by rememberSaveable { mutableStateOf(false) }
    var showSsidTable by remember { mutableStateOf(false) }
    var showSsidRule by remember { mutableStateOf(false) }
    // 1.22.0：WiFi 对应表里的「批量填入楼层分组」独立页
    var showBatchFill by remember { mutableStateOf(false) }
    // 1.20.0：管理模式下点格子多选，配合底部操作条批量移入分组 / 年级
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    var showCodeDirection by remember { mutableStateOf(false) }
    var showBatchGroup by remember { mutableStateOf(false) }
    var showBatchGrade by remember { mutableStateOf(false) }

    // Android 9 及以下写公共下载目录需要存储权限；Android 10+ 走 MediaStore 免权限
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onExport()
        } else {
            Toast.makeText(context, "没有存储权限，无法导出到下载目录", Toast.LENGTH_LONG).show()
        }
    }

    val handleExport: () -> Unit = {
        val needPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        if (needPermission) {
            permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            onExport()
        }
    }

    // 状态图也要落相册，同样要权限 —— 以前漏了这一步，Android 9 及以下点「状态图」
    // 直接抛 EACCES，用户看到的是一句英文
    val statusPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onPostStatus()
        } else {
            Toast.makeText(context, "没有存储权限，无法把状态图存进相册", Toast.LENGTH_LONG).show()
        }
    }

    val handlePostStatus: () -> Unit = {
        val needPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        if (needPermission) {
            statusPermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            onPostStatus()
        }
    }

    // 「全部完成」只在**刚刚变成**全完成的那一刻提示一次。
    //
    // 三个条件缺一不可：
    // - 上一次的快照必须已经加载过（`previous` 从 -1 起），否则刚打开 App 看上周
    //   数据时，一进来就弹"全部完成，要发状态图吗"，很莫名其妙
    // - 上一次还没完成（`previous < total`），否则每次重组都会再弹
    // - 只看本周：历史周是只读的，进去翻一下不该被打扰
    var previousDone by remember(state.week) { mutableIntStateOf(-1) }
    LaunchedEffect(state.week, state.doneCount, state.totalCount) {
        val previous = previousDone
        previousDone = state.doneCount
        val total = state.totalCount
        val justFinished = previous in 0 until total &&
            state.doneCount == total &&
            state.isCurrentWeek &&
            !state.loading
        if (!justFinished) return@LaunchedEffect
        val action = snackbarHostState.showSnackbar(
            message = "$total 个班全部完成，发一张状态图到群里？",
            actionLabel = "生成",
            withDismissAction = true
        )
        if (action == SnackbarResult.ActionPerformed) handlePostStatus()
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize()) {
            ListHeader(
                state = state,
                manageMode = manageMode,
                onToggleManage = {
                    val next = !manageMode
                    manageMode = next
                    if (!next) selectedIds = emptySet()
                },
                onExport = handleExport,
                onPostStatus = handlePostStatus,
                onSummary = {
                    summaryText = WeeklySummary.build(
                        schoolName = state.school,
                        termWeekNo = state.termWeekNo,
                        weekStart = state.weekStart,
                        weekEnd = state.weekEnd,
                        classes = state.classes,
                        manifest = state.manifest,
                        // 1.36.0：含自动推导值（手动优先）
                        ssidMap = state.effectiveSsidMap
                    )
                },
                onOpenCalendar = onOpenCalendar,
                onBackToCurrentWeek = onBackToCurrentWeek,
                onOpenSchoolPicker = onOpenSchoolPicker,
                onOpenFeishu = onOpenFeishu
            )

            when {
                state.loading -> CenterBox { CircularProgressIndicator() }

                state.loadError != null -> CenterBox {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = state.loadError ?: "加载失败",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = onRetry) { Text("重试") }
                    }
                }

                // 年级定义还在、只是班都被删光了：继续画网格，让空年级的
                // 「＋ 添加」留在原地 —— 否则用户没地方把班加回这个年级
                state.classes.isEmpty() && state.gradeDefs.isEmpty() -> CenterBox {
                    Text(
                        "这所学校还没有班级\n点年级右侧的「＋」加班级，或点标题退回学校列表",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }

                else -> ClassGrid(
                    state = state,
                    manageMode = manageMode,
                    selectedIds = selectedIds,
                    onToggleSelect = { room ->
                        selectedIds = if (room.id in selectedIds) {
                            selectedIds - room.id
                        } else {
                            selectedIds + room.id
                        }
                    },
                    // 1.21.0：学校预设里设了楼栋 / 路线，即使还没有班归过分组也提供
                    // 「按楼层 / 路线」切换 —— 分组视图会列出还没班的预设值（空节）
                    groupView = groupView && !manageMode &&
                        (state.groupMap.isNotEmpty() || state.presets.buildings.isNotEmpty()),
                    onSetGroupView = { groupView = it },
                    onRoomClick = onRoomClick,
                    onAdd = { grade -> addTarget = grade },
                    onEnterManage = { manageMode = true },
                    onExitManage = {
                        manageMode = false
                        selectedIds = emptySet()
                    },
                    onDelete = { room -> deleteTarget = room },
                    onPreviewCodes = { showCodeDirection = true },
                    onManageGrades = { gradeMgrOpen = true },
                    onOpenSsidTable = { showSsidTable = true },
                    onOpenSsidRule = { showSsidRule = true }
                )
            }
        }

        // 管理模式下选了格子后，操作条浮在底部（不用滚回顶部才能操作）
        val selectedRooms = state.classes.filter { it.id in selectedIds }
        if (manageMode && selectedRooms.isNotEmpty()) {
            BatchActionBar(
                count = selectedRooms.size,
                onGroup = { showBatchGroup = true },
                onGrade = { showBatchGrade = true },
                onClear = { selectedIds = emptySet() },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            )
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(12.dp)
        )
    }

    addTarget?.let { grade ->
        val suggested = remember(grade, state.classes) {
            // 编码班号要取**后两位**（2601 → 1），不能整串当数字用 ——
            // 否则 2601 被当成「第 2601 班」，建议出来的永远是「1班」
            val used = state.classesOf(grade)
                .mapNotNull { room ->
                    GradeRules.parse(room.label)?.classNo
                        ?: TRAILING_DIGITS.find(room.label.removeSuffix("班").trim())?.value?.toIntOrNull()
                }
                .toSet()
            // 找**最小空缺**，不是 max+1。删了 5 班再加回来，默认就填「5班」，
            // 加完正好落回第 5 格 —— max+1 会建议「17班」，逼用户自己想起 5 这个洞
            val next = generateSequence(1) { it + 1 }.first { it !in used }
            "${next}班"
        }
        AddClassDialog(
            grade = grade,
            suggestedLabel = suggested,
            onDismiss = { addTarget = null },
            onConfirm = { label ->
                onAddClass(grade, label)
                addTarget = null
            }
        )
    }

    deleteTarget?.let { room ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("移除 ${room.fullName}？") },
            text = {
                Text(
                    text = "只从清单里去掉，已经归档的截图和记录不会被删除。",
                    style = MaterialTheme.typography.bodyMedium,
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemoveClass(room)
                        deleteTarget = null
                    }
                ) {
                    Text("移除", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            }
        )
    }

    // 1.20.0：班号格式互转先选方向，再出预览（方案放 state.codePlan，理由同上）
    if (showCodeDirection) {
        CodeDirectionDialog(
            onToCode = {
                showCodeDirection = false
                onPreviewCodes(ClassMigration.Direction.TO_CODE)
            },
            onToLabel = {
                showCodeDirection = false
                onPreviewCodes(ClassMigration.Direction.TO_LABEL)
            },
            onDismiss = { showCodeDirection = false }
        )
    }

    // 班号 / 年级转换的预览表。方案放在 state 里而不是这里 remember：
    // 一眼看不完四十八行，用户上下滑的这几秒里状态一变就重算，列表会跳
    state.codePlan?.let { plan ->
        CodePlanDialog(
            plan = plan,
            onConfirm = onApplyCodes,
            onDismiss = onDismissCodes
        )
    }

    // 1.20.0：管理模式下多选后的批量操作
    val batchSelected = state.classes.filter { it.id in selectedIds }
    if (showBatchGroup && batchSelected.isNotEmpty()) {
        BatchGroupDialog(
            classes = state.classes,
            selected = batchSelected,
            groupMap = state.groupMap,
            // 1.36.0：自动推导出 SSID 的班也算「已有 WiFi」，不再给它们补前缀
            ssidMap = state.effectiveSsidMap,
            presets = state.presets,
            onApply = onApplyMeta,
            onDismiss = { showBatchGroup = false }
        )
    }
    if (showBatchGrade && batchSelected.isNotEmpty()) {
        BatchGradeDialog(
            classes = state.classes,
            selected = batchSelected,
            gradeDefs = state.gradeDefs,
            onApply = onApplyMigration,
            onDismiss = { showBatchGrade = false }
        )
    }

    if (gradeMgrOpen) {
        GradeManageDialog(
            defs = state.gradeDefs,
            countOf = { grade -> state.classesOf(grade).size },
            graduatedCount = state.classesOf(GradeRules.GRADUATED_LABEL).size,
            onAdd = onAddGrade,
            onRename = onRenameGrade,
            onRemove = onRemoveGrade,
            onDismiss = { gradeMgrOpen = false }
        )
    }

    summaryText?.let { text ->
        WeeklySummaryDialog(text = text, onDismiss = { summaryText = null })
    }

    if (showSsidTable) {
        SsidMapDialog(
            classes = state.classes,
            ssidMap = state.ssidMap,
            autoSsidMap = state.autoSsidMap,
            groupMap = state.groupMap,
            presets = state.presets,
            schoolName = state.school,
            onOpenBatchFill = {
                showSsidTable = false
                showBatchFill = true
            },
            onApply = onApplyMeta,
            onDismiss = { showSsidTable = false }
        )
    }

    if (showBatchFill) {
        BatchGroupFillDialog(
            classes = state.classes,
            groupMap = state.groupMap,
            presets = state.presets,
            onReorderBuildings = onReorderBuildings,
            onApply = onApplyMeta,
            onDismiss = { showBatchFill = false }
        )
    }

    if (showSsidRule) {
        SsidRuleDialog(
            classes = state.classes,
            // 1.36.0：自动推导值也算现有值 —— 预览里能看出「原 WQin-4-4」被改成了什么
            ssidMap = state.effectiveSsidMap,
            groupMap = state.groupMap,
            presets = state.presets,
            onApply = onApplyMeta,
            onDismiss = { showSsidRule = false }
        )
    }
}

@Composable
private fun ListHeader(
    state: InspectionUiState,
    manageMode: Boolean,
    onToggleManage: () -> Unit,
    onExport: () -> Unit,
    onPostStatus: () -> Unit,
    onSummary: () -> Unit,
    onOpenCalendar: () -> Unit,
    onBackToCurrentWeek: () -> Unit,
    onOpenSchoolPicker: () -> Unit,
    onOpenFeishu: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val done = state.doneCount
    val total = state.totalCount
    // 读**已安装包**的 versionName，不是编译期常量 —— 问"现在装的是哪个版本"
    // 就该回答这个 APK 自己的版本
    val context = LocalContext.current
    val versionName = remember(context) {
        runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty()
    }
    Column(
        Modifier
            .fillMaxWidth()
            .background(scheme.primary)
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 14.dp)
    ) {
        // 1.27.0：第一行只留学校信息（校名 ▾ + 版本号）—— 三个动作整体挪到下一行
        // 和日期胶囊同行；「小结」挪到飞书那一行最右边（见下面 FeishuBar）
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 标题位置给**校名**，不再是「班级巡检」四个字。
            // App 名字在图标上已经有了，进到这一页之后用户最需要确认的是
            // "我现在站在哪所学校里" —— 尤其两台设备跑同一所学校、
            // 或者上午在附属中学下午在本部的时候。带上 ▾ 表示这里能点。
            Row(
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onOpenSchoolPicker)
                    .padding(end = 2.dp)
            ) {
                Text(
                    text = state.school.ifBlank { "班级巡检" },
                    color = scheme.onPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Text(
                    text = "▾",
                    color = scheme.onPrimary.copy(alpha = 0.85f),
                    fontSize = 15.sp,
                    modifier = Modifier.padding(start = 4.dp, bottom = 3.dp)
                )
            }
            if (versionName.isNotEmpty()) {
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "v$versionName",
                    color = scheme.onPrimary.copy(alpha = 0.65f),
                    fontSize = 10.sp,
                    modifier = Modifier.padding(bottom = 3.dp)
                )
            }
        }
        Spacer(Modifier.height(5.dp))
        // 第二行：左边日期胶囊，右边「管理 / 导出 / 状态图」三个统一的小号半透明胶囊
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                // 日期本身是入口。做成带底色的胶囊而不是一行灰字：灰字没人会想到能点，
                // 而周次切换是这个页面唯一的"翻看历史"入口
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(scheme.onPrimary.copy(alpha = 0.16f))
                        .clickable(onClick = onOpenCalendar)
                        .padding(horizontal = 9.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        // 周次只做落盘目录名，界面上一律用教学周号和日期区间。
                        // 「第 15 周」放在日期后面，是现场最关心的口径
                        text = when {
                            state.dateKey.isEmpty() -> "日期 —"
                            state.isCurrentWeek -> buildString {
                                append(state.dateKey)
                                // 没设过教学周就用这格提示去哪儿设。否则这个功能
                                // 在界面上完全不可见，没人会主动去日历里翻。
                                // 「开学前」和「没设置」要分开：设了但还没到开学那天，
                                // 提示"去设置"会让人以为设置没生效
                                when {
                                    state.termWeekNo != null -> append(" · 第 ${state.termWeekNo} 周")
                                    state.termAnchor == null -> append(" · 设置教学周")
                                    else -> append(" · 开学前")
                                }
                            }
                            else -> buildString {
                                state.termWeekNo?.let { append("第 $it 周 · ") }
                                append("${state.weekStart} ~ ${state.weekEnd}")
                            }
                        },
                        color = scheme.onPrimary,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "▾",
                        color = scheme.onPrimary.copy(alpha = 0.9f),
                        fontSize = 9.sp,
                        lineHeight = 9.sp
                    )
                }
            }
            // 1.26.0 起：管理 / 导出 / 状态图 统一成同一套小号半透明胶囊（无描边、
            // 同高度 28dp、同字号 11sp）；1.27.0 起整体挪到日期这一行，三个并排靠右
            Spacer(Modifier.width(4.dp))
            TopBarPill(
                text = if (manageMode) "完成" else "管理",
                onClick = onToggleManage,
                compact = true
            )
            Spacer(Modifier.width(4.dp))
            // 导出 / 状态图：和学校列表、检查更新统一成「半透明底胶囊、无描边」，
            // 文案压到最短（导出 / 状态图）
            TopBarPill(
                text = if (state.busy) "处理中…" else "导出",
                onClick = onExport,
                enabled = !state.busy,
                compact = true
            )
            Spacer(Modifier.width(4.dp))
            // 状态图：这一周每个班绿/黄/白的一张图，直接发微信群汇报进度。
            // 和「导出」的区别是给谁看 —— 导出 zip 是留证和存档，
            // 状态图是给群里的人一眼看完"齐没齐、还差谁"
            TopBarPill(
                text = "状态图",
                onClick = onPostStatus,
                enabled = !state.busy,
                compact = true
            )
        }

        // 历史周横幅。整条都能点 —— 只读态下最容易迷路的是"我怎么回去"，
        // 所以把"回到本周"做成整条，而不是角落一个小字。
        // week 为空是冷启动那一下（还没有任何一周被载入），别让它闪一条空横幅
        if (state.week.isNotEmpty() && !state.isCurrentWeek) {
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(scheme.onPrimary.copy(alpha = 0.16f))
                    .clickable(onClick = onBackToCurrentWeek)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "←",
                    color = scheme.onPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "回到本周",
                    color = scheme.onPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = state.termWeekNo?.let { "正在看 第 $it 周 · 只读" }
                        ?: "正在看 ${state.weekStart} ~ ${state.weekEnd} · 只读",
                    color = scheme.onPrimary.copy(alpha = 0.8f),
                    fontSize = 11.sp
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProgressBar(
                fraction = if (total == 0) 0f else done.toFloat() / total,
                trackColor = scheme.onPrimary.copy(alpha = 0.25f),
                barColor = scheme.onPrimary,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = "$done / $total",
                color = scheme.onPrimary,
                style = MaterialTheme.typography.labelSmall
            )
        }

        Spacer(Modifier.height(9.dp))
        // 1.27.0：飞书状态行最右边放「小结」—— 从日期行挪下来，不挤日期胶囊和三个按钮
        FeishuBar(
            state = state,
            onClick = onOpenFeishu,
            trailing = {
                // 巡检小结：一段可直接复制到工作群的文字，带"哪个班、什么问题、哪几个没做完"
                TopBarText(
                    text = "小结",
                    onClick = onSummary,
                    enabled = !state.busy
                )
            }
        )
    }
}

/**
 * 头部最下面那条飞书状态行。
 *
 * 为什么放在**每一屏都在**的位置，而不是藏进设置页：同步这件事失败了是静默的 ——
 * 归档照样成功、格子照样变绿，只有飞书里少一格。把它做成一个一直可见、
 * 随时能点开的状态，是唯一能让"表没同步"被发现的机制。
 *
 * 未配置时也显示（一行小字，不占地方）：不显示的话，用户永远不知道有这个功能。
 */
@Composable
private fun FeishuBar(
    state: InspectionUiState,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit = {}
) {
    val scheme = MaterialTheme.colorScheme
    val text = when {
        state.feishuBusy -> state.feishuStage ?: "正在同步…"
        state.feishuError != null -> "飞书 · ${state.feishuError}"
        !state.feishuReady -> "飞书 · 未连接，点此设置"
        // 没设开学日期时，队列能记下来但没法定位"第几周那一行"——
        // 不把这句话说出来，用户看到"已连接"却一直接收不到数据，只能猜
        state.termAnchor == null -> "飞书 · 先设开学日期，否则算不出周号"
        state.feishuPending > 0 -> "飞书 · 待同步 ${state.feishuPending} 条"
        state.feishuLastSyncAt > 0 -> "飞书 · 已同步 ${feishuTime(state.feishuLastSyncAt)}"
        else -> "飞书 · 已连接"
    }
    val emphasis = state.feishuError != null || state.feishuPending > 0
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 飞书状态本身是一条可点的整条区域；右侧 trailing（小结）独立可点
        Row(
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(6.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 2.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (state.feishuBusy) "◌" else "☁",
                color = scheme.onPrimary.copy(alpha = 0.75f),
                fontSize = 11.sp
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = text,
                color = scheme.onPrimary.copy(alpha = if (emphasis) 0.95f else 0.72f),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
        }
        trailing()
    }
}

private fun feishuTime(epochMs: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(epochMs))

@Composable
private fun ProgressBar(
    fraction: Float,
    trackColor: Color,
    barColor: Color,
    modifier: Modifier = Modifier
) {
    val safe = fraction.coerceIn(0f, 1f)
    // 完成一个班时宽度平滑过去，现场扫一眼就能看出进度在动
    val animated by animateFloatAsState(
        targetValue = safe,
        animationSpec = tween(durationMillis = 420),
        label = "progress"
    )
    Box(
        modifier
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(trackColor)
    ) {
        if (animated > 0f) {
            Box(
                Modifier
                    .fillMaxWidth(animated)
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(barColor)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClassGrid(
    state: InspectionUiState,
    manageMode: Boolean,
    selectedIds: Set<String>,
    onToggleSelect: (RoomInfo) -> Unit,
    groupView: Boolean,
    onSetGroupView: (Boolean) -> Unit,
    onRoomClick: (RoomInfo) -> Unit,
    onAdd: (String) -> Unit,
    onEnterManage: () -> Unit,
    onExitManage: () -> Unit,
    onDelete: (RoomInfo) -> Unit,
    onPreviewCodes: () -> Unit,
    onManageGrades: () -> Unit,
    onOpenSsidTable: () -> Unit,
    onOpenSsidRule: () -> Unit
) {
    // 年级标题按清单里定义的来（含暂时没班的），再补上 load() 排出来的特殊分组
    // （已毕业 / 未入学 / 未分组）。以前只从班级反推，年级一旦被删空就再也加不回去
    val grades = remember(state.classes, state.gradeDefs) {
        val defined = state.gradeDefs
        val extra = state.classes.map { it.grade }.distinct().filter { it !in defined }
        if (defined.isEmpty()) extra else defined + extra
    }

    // 1.21.0：滑动多选。每个格子布局后把根坐标范围记进 tileBounds；手指从某格按下后
    // 拖过哪格就切换哪格，同一次手势里每格只切一次（拖回去不会又切回来）。
    // 用普通 HashMap / HashSet：只在手势回调里读写，不参与重组。
    val tileBounds = remember { HashMap<String, Rect>() }
    val swipeVisited = remember { HashSet<String>() }
    val onTileBounds: (String, Rect?) -> Unit = { id, rect ->
        if (rect == null) tileBounds.remove(id) else tileBounds[id] = rect
    }
    val onSwipeStart: () -> Unit = { swipeVisited.clear() }
    val onSwipeAt: (Offset) -> Unit = { root ->
        val id = tileBounds.entries.firstOrNull { it.value.contains(root) }?.key
        if (id != null && swipeVisited.add(id)) {
            state.classes.firstOrNull { it.id == id }?.let(onToggleSelect)
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        // 没有底部栏，自己避开手势导航条，否则最后一行贴着条子
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            // 管理模式下点空白处也能退出。
            // 子项（格子、年级标题、按钮）会先消费点击，所以只有真正的空白
            // —— 行间空隙、最后一行下方、图例附近 —— 才会走到这里。
            // 拖动是 drag 不是 tap，不会和列表滚动打架。
            .pointerInput(manageMode) {
                if (!manageMode) return@pointerInput
                detectTapGestures { onExitManage() }
            },
        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 班号编码只在管理模式下露出来：它是"整理清单"的动作，不该占着日常巡检的注意力
        if (manageMode) {
            item(key = "codes", span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CodeBanner(onClick = onPreviewCodes)
                    GradeBanner(onClick = onManageGrades)
                    SsidManageRow(
                        onOpenTable = onOpenSsidTable,
                        onOpenRule = onOpenSsidRule
                    )
                }
            }
        }

        // 设过分组才出现「按年级 / 按楼层分组」切换；管理模式强制按年级（加班、删除都按年级组织）
        if (!manageMode && (state.groupMap.isNotEmpty() || state.presets.buildings.isNotEmpty())) {
            item(key = "group-tabs", span = { GridItemSpan(maxLineSpan) }) {
                GroupTabs(
                    groupView = groupView,
                    onGrade = { onSetGroupView(false) },
                    onGroup = { onSetGroupView(true) }
                )
            }
        }

        if (groupView) {
            // 按楼层 / 路线分组显示：分组顺序按名字里的数字自然排，没设分组的归「未分组」。
            // 这个视图只管看和点进去，不提供「＋ 添加」—— 班级归属年级，加班要切回按年级
            val sections = RoomGroups.sections(state.classes, state.presets) { state.groupOf(it) }
            sections.forEach { section ->
                item(
                    key = "group-${section.name}",
                    span = { GridItemSpan(maxLineSpan) }
                ) {
                    GradeHeader(
                        grade = section.name,
                        done = section.rooms.count { state.manifest.rooms[it.id]?.done == true },
                        total = section.rooms.size,
                        onAdd = null
                    )
                }
                items(items = section.rooms, key = { it.id }) { room ->
                    ClassTile(
                        room = room,
                        record = state.manifest.rooms[room.id],
                        expectedSsid = state.ssidOf(room),
                        group = state.groupOf(room),
                        currentSsid = state.wifi.ssid,
                        manageMode = manageMode,
                        selected = room.id in selectedIds,
                        onClick = { onRoomClick(room) },
                        onLongPress = onEnterManage,
                        onSwipeStart = onSwipeStart,
                        onSwipeAt = onSwipeAt,
                        onBounds = onTileBounds,
                        onDelete = { onDelete(room) }
                    )
                }
            }
        } else {
            grades.forEach { grade ->
                item(
                    key = "grade-$grade",
                    span = { GridItemSpan(maxLineSpan) }
                ) {
                    GradeHeader(
                        grade = grade,
                        done = state.doneCountOf(grade),
                        total = state.classesOf(grade).size,
                        // 只给学制表里的年级「＋ 添加」；未分组 / 已毕业 / 未入学是系统分组，
                        // 点添加也加不进去（1.22.0：删年级后班里会出现在「未分组」）
                        onAdd = if (grade in state.gradeDefs) {
                            { onAdd(grade) }
                        } else {
                            null
                        }
                    )
                }
                items(items = state.classesOf(grade), key = { it.id }) { room ->
                    ClassTile(
                        room = room,
                        record = state.manifest.rooms[room.id],
                        expectedSsid = state.ssidOf(room),
                        group = state.groupOf(room),
                        currentSsid = state.wifi.ssid,
                        manageMode = manageMode,
                        selected = room.id in selectedIds,
                        onClick = { onRoomClick(room) },
                        onLongPress = onEnterManage,
                        onSwipeStart = onSwipeStart,
                        onSwipeAt = onSwipeAt,
                        onBounds = onTileBounds,
                        onDelete = { onDelete(room) }
                    )
                }
            }
        }

        item(key = "legend", span = { GridItemSpan(maxLineSpan) }) {
            // 1.10.0 起了八档结论，一排放不下 —— 用 FlowRow 让它自己折行，
            // 而不是硬塞一行被挤成省略号。颜色只表达"要不要现在去现场"，
            // 具体是哪一档看格子第二行的字
            FlowRow(
                Modifier.padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LegendItem(MaterialTheme.colorScheme.primaryContainer, "已完成")
                LegendItem(MaterialTheme.colorScheme.secondaryContainer, "网络差")
                LegendItem(MaterialTheme.colorScheme.errorContainer, "连不上 / 串网")
                LegendItem(MaterialTheme.colorScheme.surfaceVariant, "无信号")
                LegendItem(MaterialTheme.colorScheme.tertiaryContainer, "已测 / 已归档 · 差一步")
                LegendItem(MaterialTheme.colorScheme.surface, "待巡检")
            }
        }

        item(key = "hint", span = { GridItemSpan(maxLineSpan) }) {
            Text(
                text = when {
                    manageMode ->
                        "管理模式：点格子多选，按住拖过多个格子可连续选 / 取消；底部可批量移入分组 / 年级；" +
                            "点格子右上角 × 移除班级；「班号格式」互转编码 2601 ⇄ 手写 1班；" +
                            "「年级管理」改名 / 增删年级；" +
                            "「WiFi 对应表」逐班修改，「按规律设 WiFi」按楼层批量生成；点「完成」或空白处退出"
                    groupView ->
                        "当前按楼层 / 路线分组显示（只读视图，不提供加班）；要加班或删除请切回「按年级」\n" +
                            "学校预设里的楼栋 / 路线即使还没有班也会列出（0 个班），可回管理模式批量移入\n" +
                            "格子第二行是这个班的 WiFi 名，蓝色 = 与你当前连的一致"
                    else ->
                        "点年级右侧的「＋」加班级；要移除班级点顶部「管理」\n" +
                            "格子第二行是这个班的 WiFi 名，蓝色 = 与你当前连的一致"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (manageMode) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)
            )
        }
    }
}

/**
 * 管理模式下那条「年级管理」横幅。
 *
 * 改名、新增人工年级、删空的人工年级都从这里进 —— 同样是一学期动一次的事，
 * 和「班号编码」并排放在管理模式的顶上。
 */
@Composable
private fun GradeBanner(onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(scheme.secondaryContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "年级管理",
            style = MaterialTheme.typography.labelLarge,
            color = scheme.onSecondaryContainer,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "改名 · 加年级 · 删除年级",
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onSecondaryContainer.copy(alpha = 0.85f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = "打开 ›",
            style = MaterialTheme.typography.labelMedium,
            color = scheme.onSecondaryContainer,
            fontWeight = FontWeight.Medium
        )
    }
}

/**
 * 年级管理：改名 / 在最后新增年级 / 独立页删除年级（1.22.0）。
 *
 * 年级表里的**顺序就是年级序号**（第 1 个 = 本学年入学），所以新增只能加在最后、
 * 删除只能从最后一个删起 —— 这两条顺序规则由 [GradeRules.gradeRemovalError] 管，
 * 检查动作收在下面单独的「删除年级」页里，不再混在每行的按钮里。
 *
 * 删除独立出来后的语义：
 * - 只剩一个年级不能删；
 * - 里面有班也能删：班不会被删，而是进入「未分组」；
 * - 以后再新建**同名年级**，那些班会按 `orphanOf` 自动回到同名分组（编码班继续按
 *   编码推演，手写班名钉回原年级）。
 */
@Composable
private fun GradeManageDialog(
    defs: List<String>,
    countOf: (String) -> Int,
    graduatedCount: Int,
    onAdd: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onRemove: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    // 三个子页面共用一套状态：改名目标（null = 没在改名）、是不是在新增、是不是在删年级
    var editing by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var removingTarget by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf<String?>(null) }

    val target = editing
    if (target != null || adding) {
        val close = {
            editing = null
            adding = false
            draft = ""
            notice = null
        }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(if (target != null) "给「$target」改名" else "新增年级") },
            text = {
                Column {
                    Text(
                        text = if (target != null) {
                            "只改显示名：已归档的截图、记录、历史周都不会动；" +
                                "年级是按入学年推的，改完名照样自动升年级。"
                        } else {
                            "新年级排在最后，和建校时那几个一样按入学年自动升年级：" +
                                "里面的班用班号编码（填「1」会补成 2601），9 月 1 日一过自动上一级。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = draft,
                        onValueChange = {
                            draft = it
                            notice = null
                        },
                        singleLine = true,
                        isError = notice != null,
                        modifier = Modifier.fillMaxWidth()
                    )
                    notice?.let { msg ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = msg,
                            color = scheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = draft.isNotBlank(),
                    onClick = {
                        var error = GradeRules.checkGradeName(draft, defs, self = target)
                        if (error == null && target == null && graduatedCount > 0) {
                            // 加在最后 = 学制多一年，原本「已毕业」的旧班会被算进新年级
                            error = "还有 $graduatedCount 个「已毕业」的旧班 —— 加年级会把它们算成新年级。" +
                                "先把这些旧班移除，再加年级"
                        }
                        if (error != null) {
                            notice = error
                        } else {
                            val name = GradeRules.normalizeGradeName(draft)
                            if (target != null) onRename(target, name) else onAdd(name)
                            close()
                        }
                    }
                ) {
                    Text(if (target != null) "改名" else "添加")
                }
            },
            dismissButton = {
                TextButton(onClick = close) { Text("取消") }
            }
        )
    } else if (removing) {
        // 独立的「删除年级」页：列出全部年级任选一个删（1.24.0 起不再只能删最后一个）
        val ruleError = removingTarget?.let { GradeRules.gradeRemovalError(it, defs) }
        val targetIsLast = removingTarget != null && removingTarget == defs.lastOrNull()
        val close = {
            removing = false
            removingTarget = null
            notice = null
        }
        AlertDialog(
            onDismissRequest = close,
            title = { Text("删除年级") },
            text = {
                Column {
                    Text(
                        text = "点下面任意一个年级选中它，再点右下角确认删除。删除后里面的班不会被删，" +
                            "而是进入「未分组」，之后可以批量移进别的年级；如果再新建同名年级，" +
                            "这些班会自动回来。至少要留一个年级。",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    if (defs.isEmpty()) {
                        Text(
                            text = "年级表是空的",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant
                        )
                    } else {
                        LazyColumn(Modifier.heightIn(max = 220.dp)) {
                            listItems(items = defs, key = { it }) { name ->
                                val chosen = removingTarget == name
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 2.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(
                                            if (chosen) scheme.errorContainer else Color.Transparent
                                        )
                                        .clickable {
                                            removingTarget = if (chosen) null else name
                                            notice = null
                                        }
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (chosen) "●" else "○",
                                        fontSize = 12.sp,
                                        color = if (chosen) scheme.error else scheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = if (chosen) scheme.onErrorContainer else scheme.onSurface
                                        )
                                        Text(
                                            text = "${countOf(name)} 个班",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (chosen) {
                                                scheme.onErrorContainer.copy(alpha = 0.8f)
                                            } else {
                                                scheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        val chosen = removingTarget
                        if (chosen == null) {
                            Text(
                                text = "上面还没有选中年级",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant
                            )
                        } else {
                            val chosenCount = countOf(chosen)
                            Text(
                                text = if (chosenCount > 0) {
                                    "将删除「$chosen」（$chosenCount 个班）：这些班不会被删，而是进入" +
                                        "「未分组」；之后再新建同名年级「$chosen」，它们会自动归回" +
                                        "「$chosen」分组。"
                                } else {
                                    "将删除「$chosen」（里面现在没有班）。如果之前删过同名年级、" +
                                        "有班还留在「未分组」，再新建同名年级「$chosen」时它们会自动回来。"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant
                            )
                            if (!targetIsLast) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "「$chosen」后面还有年级：删掉后排在它后面的班级会固定在当前" +
                                        "年级（不再随学年自动升年级），不会串到别的年级、也不会变成" +
                                        "「已毕业」。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.error
                                )
                            }
                        }
                    }
                    ruleError?.let { msg ->
                        Spacer(Modifier.height(8.dp))
                        Text(msg, color = scheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                val chosen = removingTarget
                TextButton(
                    enabled = chosen != null && ruleError == null,
                    onClick = {
                        if (chosen != null && ruleError == null) {
                            onRemove(chosen)
                            close()
                        }
                    }
                ) {
                    Text(
                        text = "删除「${chosen.orEmpty()}」",
                        color = if (chosen != null && ruleError == null) {
                            scheme.error
                        } else {
                            scheme.onSurface.copy(alpha = 0.38f)
                        }
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = close) { Text("取消") }
            }
        )
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("年级管理") },
            text = {
                Column {
                    Text(
                        text = "年级按顺序对应入学年：第 1 个年级 = 本学年入学，2601 就是它的班；" +
                            "9 月 1 日一过自动升一级。可以改名、在最后新增年级；删除在下面单独的" +
                            "「删除年级」里（可以删任意年级，里面的班归入「未分组」）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(Modifier.heightIn(max = 300.dp)) {
                        listItems(items = defs, key = { it }) { name ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(name, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        text = "${countOf(name)} 个班",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = scheme.onSurfaceVariant
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        editing = name
                                        adding = false
                                        removing = false
                                        draft = name
                                        notice = null
                                    },
                                    contentPadding = PaddingValues(horizontal = 6.dp)
                                ) {
                                    Text("改名", fontSize = 13.sp)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                removing = true
                                removingTarget = null
                                editing = null
                                adding = false
                                notice = null
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("删除年级", color = scheme.error) }
                        OutlinedButton(
                            onClick = {
                                adding = true
                                editing = null
                                removing = false
                                draft = ""
                                notice = null
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("＋ 新增年级") }
                    }
                    notice?.let { msg ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = msg,
                            color = scheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss) { Text("完成") }
            }
        )
    }
}

/**
 * 管理模式下那条「班号编码」横幅。
 *
 * 放在管理模式而不是常驻按钮：这是**一学期做一次**的整理动作，
 * 常驻在头上会天天问"我要不要点它"。
 */
@Composable
private fun CodeBanner(onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(scheme.tertiaryContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "班号格式",
            style = MaterialTheme.typography.labelLarge,
            color = scheme.onTertiaryContainer,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "编码 2601 ⇄ 手写 1班 互转，先预览再改",
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onTertiaryContainer.copy(alpha = 0.85f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = "互转 ›",
            style = MaterialTheme.typography.labelMedium,
            color = scheme.onTertiaryContainer,
            fontWeight = FontWeight.Medium
        )
    }
}

/**
 * 迁移预览。
 *
 * 一次改四十八个班的显示名，所以**先把"谁改成什么"摆出来**再让人点确认。
 * 列表限高，但能滚动看完每一行；转不了的（实验班、重复）一起列出来并说明原因，
 * 而不是悄悄跳过 —— 用户看到"只转了 45 个"时必须能对上少的那 3 个是谁。
 */
@Composable
private fun CodePlanDialog(
    plan: ClassMigration.Plan,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val toLabel = plan.direction == ClassMigration.Direction.TO_LABEL
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (toLabel) "转回手写班名预览" else "班号编码预览") },
        text = {
            Column {
                Text(
                    text = if (toLabel) {
                        "会转回 ${plan.convertible} 个班（如 2601 → 1 班），保留 ${plan.kept} 个。" +
                            "当前推出来的年级会钉成人工年级 —— 班级仍留在原来的年级分组里，" +
                            "不会掉进「未分组」；已归档的截图和记录不受影响。"
                    } else {
                        "会改 ${plan.convertible} 个班，保留 ${plan.kept} 个。" +
                            "只改显示名，已归档的截图和记录不受影响。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    listItems(items = plan.rows, key = { it.id }) { row ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = row.grade,
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.width(46.dp)
                            )
                            Text(
                                text = row.from,
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurface
                            )
                            Spacer(Modifier.width(4.dp))
                            if (row.to != null) {
                                Text(
                                    text = "→ ${row.to}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = scheme.primary,
                                    fontWeight = FontWeight.Medium
                                )
                            } else {
                                Text(
                                    text = row.note.orEmpty(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = plan.hasWork) {
                Text(
                    when {
                        !plan.hasWork -> "没有可转的"
                        toLabel -> "转回 ${plan.convertible} 个"
                        else -> "转换 ${plan.convertible} 个"
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

/** 三态图例的小色块 + 文字。 */
@Composable
private fun LegendItem(color: Color, label: String) {    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(11.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(color)
                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.30f), RoundedCornerShape(3.dp))
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 管理模式下并排两个入口（1.15.0）：
 * - 「WiFi 对应表」：逐班改 SSID / 楼层分组，或从「教室 ↔ SSID」表粘贴导入
 * - 「按规律设 WiFi」：选一个楼层分组，按模板批量生成 SSID
 *
 * 和「班号编码」「年级管理」一样是整理清单的动作，所以只在管理模式出现。
 */
@Composable
private fun SsidManageRow(onOpenTable: () -> Unit, onOpenRule: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ManageCard(
            title = "WiFi 对应表",
            subtitle = "逐班改 / 粘贴导入",
            modifier = Modifier.weight(1f),
            onClick = onOpenTable
        )
        ManageCard(
            title = "按规律设 WiFi",
            subtitle = "按楼层批量生成",
            modifier = Modifier.weight(1f),
            onClick = onOpenRule
        )
    }
}

@Composable
private fun ManageCard(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(scheme.primaryContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = scheme.onPrimaryContainer,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onPrimaryContainer.copy(alpha = 0.8f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 列表分组切换：按年级 / 按楼层·路线。只在设过分组时出现。 */
@Composable
private fun GroupTabs(groupView: Boolean, onGrade: () -> Unit, onGroup: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("分组：", fontSize = 11.sp, color = scheme.onSurfaceVariant)
        TabPill("按年级", selected = !groupView, onClick = onGrade)
        Spacer(Modifier.width(6.dp))
        TabPill("按楼层 / 路线", selected = groupView, onClick = onGroup)
    }
}

@Composable
private fun TabPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Text(
        text = label,
        fontSize = 12.sp,
        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
        color = if (selected) scheme.onPrimary else scheme.onSurfaceVariant,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) scheme.primary else scheme.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    )
}

@Composable
private fun GradeHeader(grade: String, done: Int, total: Int, onAdd: (() -> Unit)?) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = grade,
            style = MaterialTheme.typography.titleMedium,
            color = scheme.primary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "$done/$total 已完成",
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurfaceVariant
        )
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .weight(1f)
                .height(1.dp)
                .background(scheme.outline.copy(alpha = 0.25f))
        )
        if (onAdd != null) {
            TextButton(onClick = onAdd, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("＋ 添加", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun ClassTile(
    room: RoomInfo,
    record: RoomRecord?,
    expectedSsid: String?,
    /** 已设置的楼栋 / 楼层分组（1.34.0）；没设置传 null，卡片不显示这一行。 */
    group: String?,
    currentSsid: String?,
    manageMode: Boolean,
    /** 管理模式下是否被多选（1.20.0）。 */
    selected: Boolean = false,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    /** 管理模式下开始一次「点 / 滑」多选手势：清空本次手势的已切换记录（1.21.0）。 */
    onSwipeStart: () -> Unit = {},
    /** 管理模式下手指位于根坐标 [root]（按下点或拖过点）：切换那一格。 */
    onSwipeAt: (Offset) -> Unit = {},
    /** 布局后报告本格的根坐标范围（rect = null 表示从界面移除）。 */
    onBounds: (String, Rect?) -> Unit = { _, _ -> },
    onDelete: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    // 1.21.0：滑动多选要把本格坐标换算成根坐标（ClassGrid 用根坐标找手指下的格子）。
    // 回调都经 rememberUpdatedState 取最新，pointerInput 只按 (room.id, manageMode) 重启 ——
    // 每次选中变化都重启手势会把正在拖的手指打断。
    val coords = remember { mutableStateOf<LayoutCoordinates?>(null) }
    val latestOnClick by rememberUpdatedState(onClick)
    val latestOnLongPress by rememberUpdatedState(onLongPress)
    val latestSwipeStart by rememberUpdatedState(onSwipeStart)
    val latestSwipeAt by rememberUpdatedState(onSwipeAt)
    val latestBounds by rememberUpdatedState(onBounds)
    DisposableEffect(room.id) {
        onDispose { latestBounds(room.id, null) }
    }
    val done = TileLabeling.isDone(record)
    // 结论八档，判定在 RoomVerdicts（纯逻辑、有单测），这里只管怎么画
    // 1.20.0：判定只认测速时落盘的 SSID，不再拿当前连接去指控"串网"
    val verdict = TileLabeling.verdict(record, expectedSsid)

    // 1.34.0：卡片上显示已设置的楼栋 / 楼层（手写路线同值）；没设置就不显示
    val groupBadge = TileLabeling.groupBadgeOf(group)

    // 配色和状态图共用一份（TileLabeling.kt），改配色不会只改一处
    val colors = tileColors(verdict)
    // 1.19.0：状态变了颜色 180ms 过渡，让人明确看到「测完归档，格子变绿」；
    // 不改布局、尺寸、文字，也不影响状态图（状态图用 tileColors 原色）
    val container by animateColorAsState(colors.container, tween(180), label = "tileContainer")
    val contentColor by animateColorAsState(colors.content, tween(180), label = "tileContent")
    val borderColor by animateColorAsState(colors.border, tween(180), label = "tileBorder")

    // 副标题优先显示这个班的 WiFi 名 —— 站在教室门口就能核对"我连的是不是这个班"，
    // 不用点进去才知道。有异常时让位给异常文字（格子只有一行十号字）。
    // 1.7.0 起来自 ssidMap（班级级），不再是周期记录里的字段。
    // 规则和标色都在 [TileLabeling] 里，切换弹层和状态图用的是同一份，别再各写一遍
    val highlight = TileLabeling.highlight(verdict, expectedSsid, currentSsid)

    val subtitle = TileLabeling.subtitleOf(
        expectedSsid = expectedSsid,
        verdict = verdict,
        statusText = TileLabeling.statusTextOf(record, verdict)
    )
    // 和当前连着的 WiFi 一致就用主色标出来。不做"不一致就标红" ——
    // 连着别的班时 47 个格子全红，反而看不出重点
    val subtitleColor = TileLabeling.subtitleColor(highlight, contentColor, scheme.primary)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            // 68 → 51dp（缩 1/4）：一行四个的长条本来就偏厚，三行年级 × 四列
            // 铺下来一屏装不下，得滑。压扁后三行年级基本能一屏看完
            // 1.34.0：班名下加一行「楼栋 / 楼层」小字，51 → 62dp —— 多一行位置
            // 信息比一屏多看两行班更值（没设分组的班不渲染这一行，仍居中两行）
            .height(62.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(container)
            // 管理模式多选：选中格用加粗主色描边 + 左上角 ✓ 标出（格子上原本的八档底色照旧）
            .border(
                width = if (manageMode && selected) 2.5.dp else 1.5.dp,
                color = if (manageMode && selected) scheme.primary else borderColor,
                shape = RoundedCornerShape(10.dp)
            )
            .onGloballyPositioned { layout ->
                coords.value = layout
                latestBounds(room.id, layout.boundsInRoot())
            }
            // 管理模式下手势只用于**切换选中**：不进详情、也不触发长按。
            // 点击必须由格子吃掉，否则会冒泡到网格层触发「点空白退出」，
            // 手一偏想点 × 却退出了管理模式。
            // 1.21.0：按下即切换本格，按住拖过其他格子时由 ClassGrid 按根坐标找出
            // 手指下的格子一起切换；移动事件在这里消费掉，网格不会跟着滚。
            .pointerInput(room.id, manageMode) {
                if (manageMode) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        // 点在右上角 × 上（已被按钮消费）不参与多选
                        if (down.isConsumed) return@awaitEachGesture
                        down.consume()
                        latestSwipeStart()
                        coords.value?.takeIf { it.isAttached }
                            ?.localToRoot(down.position)
                            ?.let { latestSwipeAt(it) }
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            change.consume()
                            coords.value?.takeIf { it.isAttached }
                                ?.localToRoot(change.position)
                                ?.let { latestSwipeAt(it) }
                        }
                    }
                    return@pointerInput
                }
                detectTapGestures(
                    onTap = { latestOnClick() },
                    onLongPress = { latestOnLongPress() }
                )
            }
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 3.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = room.labelDisplay,
                style = MaterialTheme.typography.titleMedium,
                color = contentColor,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (groupBadge != null) {
                // 1.34.0：已设置的楼栋 / 楼层显示在班名下面一行；没设置就不渲染，
                // 保持原来的两行布局（班名 + SSID / 状态）
                Text(
                    text = groupBadge,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = 0.72f),
                    fontSize = 9.sp,
                    lineHeight = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
            } else {
                Spacer(Modifier.height(2.dp))
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = subtitleColor,
                fontSize = 10.sp,
                fontWeight = if (highlight) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // 已完成的小勾，和管理模式的 × 抢同一个角，管理模式时让位。
        // 1.19.0：出现 / 消失 120ms 缩放淡入，确认感更明确
        AnimatedVisibility(
            visible = done && !manageMode,
            enter = fadeIn(tween(120)) + scaleIn(tween(120), initialScale = 0.6f),
            exit = fadeOut(tween(100)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(4.dp)
                .size(12.dp)
        ) {
            CheckIcon(scheme.primary)
        }

        // 管理模式多选的选中标记（左上角），和右上角的 × 不抢位置
        if (manageMode) {
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(3.dp)
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(if (selected) scheme.primary else scheme.surface.copy(alpha = 0.85f))
                    .border(
                        1.5.dp,
                        if (selected) scheme.primary else scheme.outline.copy(alpha = 0.7f),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (selected) {
                    Text(
                        text = "✓",
                        color = scheme.onPrimary,
                        fontSize = 9.sp,
                        lineHeight = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = manageMode,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(100)),
            modifier = Modifier.align(Alignment.TopEnd)
        ) {
            // 视觉上 18dp，实际触控区撑到 40dp —— 18dp 远低于最小触控尺寸
            Box(
                Modifier
                    .size(40.dp)
                    .clickable { onDelete() },
                contentAlignment = Alignment.TopEnd
            ) {
                Box(
                    Modifier
                        .padding(2.dp)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(scheme.error)
                        .border(1.5.dp, scheme.surface, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "×",
                        color = scheme.onError,
                        fontSize = 12.sp,
                        lineHeight = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

/**
 * 已完成的小勾。
 *
 * `internal` 而不是 `private`：切换班级弹层（`ClassPickerSheet`）也要用它 ——
 * 那边格子的副标题同样被 WiFi 名占掉了，状态只能靠底色 + 这个勾来说明。
 */
@Composable
internal fun CheckIcon(color: Color) {
    Canvas(Modifier.size(14.dp)) {
        val w = size.width
        val h = size.height
        drawLine(
            color = color,
            start = Offset(w * 0.10f, h * 0.55f),
            end = Offset(w * 0.40f, h * 0.85f),
            strokeWidth = w * 0.16f,
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(w * 0.40f, h * 0.85f),
            end = Offset(w * 0.92f, h * 0.18f),
            strokeWidth = w * 0.16f,
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun AddClassDialog(
    grade: String,
    suggestedLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember { mutableStateOf(suggestedLabel) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("给 $grade 加一个班") },
        text = {
            Column {
                Text(
                    text = "填班号：已经用编码的年级填「17」会自动补成 2517；" +
                        "没迁移的年级填「17」就是「17 班」。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(text) },
                enabled = text.isNotBlank()
            ) {
                Text("添加")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

/** 班名末尾的连续数字：「高一17班」→ 17。建议默认班号时用来找最小的空缺。 */
private val TRAILING_DIGITS = Regex("(\\d+)$")

// ------------------------------------------------------------------ 本周巡检小结

/**
 * 巡检小结弹窗（1.14.0）：把 [WeeklySummary] 生成的文字选中可拷、点「复制」一键进剪贴板。
 *
 * 文字本身不在这里拼 —— 规则在 data 层纯函数里，有自己的单测；这里只负责展示和复制。
 */
@Composable
private fun WeeklySummaryDialog(text: String, onDismiss: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("巡检小结") },
        text = {
            Column(
                Modifier
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                // 1.19.0：可复制的文字块套一层浅底圆角，看起来就是「一段能选的字」
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(AppStyle.InsetShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                        .padding(12.dp)
                ) {
                    SelectionContainer {
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodyMedium,
                            lineHeight = 20.sp
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    clipboard.setText(AnnotatedString(text))
                    Toast.makeText(context, "已复制，可直接粘到群里", Toast.LENGTH_SHORT).show()
                    onDismiss()
                }
            ) { Text("复制") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}
