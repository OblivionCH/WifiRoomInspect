package com.fieldops.wifiinspect.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.fieldops.wifiinspect.data.RoomInfo
import com.fieldops.wifiinspect.data.RoomRecord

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
    onRetry: () -> Unit,
    onAddClass: (String, String) -> Unit,
    onRemoveClass: (RoomInfo) -> Unit,
    onOpenCalendar: () -> Unit,
    onBackToCurrentWeek: () -> Unit,
    /** 点标题上的校名（▾）—— 切换学校 / 管理学校都从这个弹层走。 */
    onOpenSchoolPicker: () -> Unit
) {
    val context = LocalContext.current

    var addTarget by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<RoomInfo?>(null) }
    var manageMode by rememberSaveable { mutableStateOf(false) }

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

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize()) {
            ListHeader(
                state = state,
                manageMode = manageMode,
                onToggleManage = { manageMode = !manageMode },
                onExport = handleExport,
                onOpenCalendar = onOpenCalendar,
                onBackToCurrentWeek = onBackToCurrentWeek,
                onOpenSchoolPicker = onOpenSchoolPicker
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

                state.classes.isEmpty() -> CenterBox {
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
                    onRoomClick = onRoomClick,
                    onAdd = { grade -> addTarget = grade },
                    onEnterManage = { manageMode = true },
                    onExitManage = { manageMode = false },
                    onDelete = { room -> deleteTarget = room }
                )
            }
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
            val used = state.classesOf(grade)
                .mapNotNull { TRAILING_DIGITS.find(it.label.removeSuffix("班").trim())?.value?.toIntOrNull() }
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
                Text("只从清单里去掉，已经归档的截图和记录不会被删除。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemoveClass(room)
                        deleteTarget = null
                    }
                ) {
                    Text("移除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun ListHeader(
    state: InspectionUiState,
    manageMode: Boolean,
    onToggleManage: () -> Unit,
    onExport: () -> Unit,
    onOpenCalendar: () -> Unit,
    onBackToCurrentWeek: () -> Unit,
    onOpenSchoolPicker: () -> Unit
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                // 标题位置给**校名**，不再是「班级巡检」四个字。
                // App 名字在图标上已经有了，进到这一页之后用户最需要确认的是
                // "我现在站在哪所学校里" —— 尤其两台设备跑同一所学校、
                // 或者上午在附属中学下午在本部的时候。带上 ▾ 表示这里能点。
                Row(
                    verticalAlignment = Alignment.Bottom,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onOpenSchoolPicker)
                        .padding(end = 4.dp)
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
                    // 版本号挂在标题右边。装到手机上之后最常见的疑问就是
                    // "这台机器上是哪个版本"，藏进设置页等于没有
                    if (versionName.isNotEmpty()) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "v$versionName",
                            color = scheme.onPrimary.copy(alpha = 0.6f),
                            fontSize = 11.sp,
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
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
            TextButton(
                onClick = onToggleManage,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = if (manageMode) "完成" else "管理",
                    color = scheme.onPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            OutlinedButton(
                onClick = onExport,
                enabled = !state.busy,
                contentPadding = PaddingValues(horizontal = 12.dp),
                border = BorderStroke(1.dp, scheme.onPrimary.copy(alpha = 0.7f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = scheme.onPrimary)
            ) {
                Text(if (state.busy) "处理中…" else "导出 ZIP", fontSize = 13.sp)
            }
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
    }
}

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

@Composable
private fun ClassGrid(
    state: InspectionUiState,
    manageMode: Boolean,
    onRoomClick: (RoomInfo) -> Unit,
    onAdd: (String) -> Unit,
    onEnterManage: () -> Unit,
    onExitManage: () -> Unit,
    onDelete: (RoomInfo) -> Unit
) {
    val grades = remember(state.classes) { state.classes.map { it.grade }.distinct() }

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
        grades.forEach { grade ->
            item(
                key = "grade-$grade",
                span = { GridItemSpan(maxLineSpan) }
            ) {
                GradeHeader(
                    grade = grade,
                    done = state.doneCountOf(grade),
                    total = state.classesOf(grade).size,
                    onAdd = { onAdd(grade) }
                )
            }
            items(items = state.classesOf(grade), key = { it.id }) { room ->
                ClassTile(
                    room = room,
                    record = state.manifest.rooms[room.id],
                    expectedSsid = state.ssidOf(room),
                    currentSsid = state.wifi.ssid,
                    manageMode = manageMode,
                    onClick = { onRoomClick(room) },
                    onLongPress = onEnterManage,
                    onDelete = { onDelete(room) }
                )
            }
        }

        item(key = "legend", span = { GridItemSpan(maxLineSpan) }) {
            Row(
                Modifier.padding(top = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                LegendItem(MaterialTheme.colorScheme.surface, "待巡检")
                LegendItem(MaterialTheme.colorScheme.tertiaryContainer, "已测 · 待归档")
                LegendItem(MaterialTheme.colorScheme.primaryContainer, "已完成")
            }
        }

        item(key = "hint", span = { GridItemSpan(maxLineSpan) }) {
            Text(
                text = if (manageMode) {
                    "管理模式：点格子右上角的 × 移除班级；点「完成」或空白处退出"
                } else {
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

/** 三态图例的小色块 + 文字。 */
@Composable
private fun LegendItem(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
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

@Composable
private fun GradeHeader(grade: String, done: Int, total: Int, onAdd: () -> Unit) {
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
        TextButton(onClick = onAdd, contentPadding = PaddingValues(horizontal = 8.dp)) {
            Text("＋ 添加", style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun ClassTile(
    room: RoomInfo,
    record: RoomRecord?,
    expectedSsid: String?,
    currentSsid: String?,
    manageMode: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    onDelete: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val done = record?.done == true
    // 测过网络但还没归档 —— 这是最容易漏的一步，单独给一个中间态
    val testedOnly = !done && record?.net != null

    val container = when {
        done -> scheme.primaryContainer
        testedOnly -> scheme.tertiaryContainer
        else -> scheme.surface
    }
    val contentColor = when {
        done -> scheme.onPrimaryContainer
        testedOnly -> scheme.onTertiaryContainer
        else -> scheme.onSurface
    }
    val borderColor = when {
        done -> scheme.primary
        testedOnly -> scheme.tertiary.copy(alpha = 0.45f)
        else -> scheme.outline.copy(alpha = 0.35f)
    }

    // 副标题优先显示这个班的 WiFi 名 —— 站在教室门口就能核对"我连的是不是这个班"，
    // 不用点进去才知道。没有记录（还没测过）就退回状态文字。
    // 1.7.0 起来自 ssidMap（班级级），不再是周期记录里的字段。
    // 规则和标色都在 [TileLabeling] 里，切换弹层用的是同一份，别再各写一遍
    val ssidMatched = TileLabeling.isSsidMatched(expectedSsid, currentSsid)

    val statusText = when {
        done -> {
            val status = record?.statusEnum?.label ?: "已完成"
            val shots = record?.shotCount ?: 0
            if (shots > 0) "$status · ${shots}张" else status
        }
        testedOnly -> "已测 · 待归档"
        else -> "待巡检"
    }
    val subtitle = TileLabeling.subtitleOf(expectedSsid, statusText)
    // 和当前连着的 WiFi 一致就用主色标出来。不做"不一致就标红" ——
    // 连着别的班时 47 个格子全红，反而看不出重点
    val subtitleColor = if (ssidMatched) scheme.primary else contentColor.copy(alpha = 0.85f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            // 68 → 51dp（缩 1/4）：一行四个的长条本来就偏厚，三行年级 × 四列
            // 铺下来一屏装不下，得滑。压扁后三行年级基本能一屏看完
            .height(51.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(container)
            .border(1.5.dp, borderColor, RoundedCornerShape(10.dp))
            // 管理模式下手势整块关掉：这时候点格子不该进详情，也不该再触发长按。
            // 但仍然要把点击「吃掉」—— 不然会冒泡到网格层触发「点空白退出」，
            // 手一偏想点 × 却退出了管理模式
            .pointerInput(room.id, manageMode) {
                if (manageMode) {
                    detectTapGestures { }
                    return@pointerInput
                }
                detectTapGestures(
                    onTap = { onClick() },
                    onLongPress = { onLongPress() }
                )
            }
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp),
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
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = subtitleColor,
                fontSize = 10.sp,
                fontWeight = if (ssidMatched) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // 已完成的小勾，和管理模式的 × 抢同一个角，管理模式时让位
        if (done && !manageMode) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(12.dp),
                contentAlignment = Alignment.Center
            ) {
                CheckIcon(scheme.primary)
            }
        }

        if (manageMode) {
            // 视觉上 18dp，实际触控区撑到 40dp —— 18dp 远低于最小触控尺寸
            Box(
                Modifier
                    .align(Alignment.TopEnd)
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
                    text = "班级名会显示在格子大字上，比如「17 班」。",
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
