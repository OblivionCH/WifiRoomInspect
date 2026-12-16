package com.fieldops.wifiinspect.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.fieldops.wifiinspect.data.FloorPicker
import com.fieldops.wifiinspect.data.RoomGroups
import com.fieldops.wifiinspect.data.RoomInfo
import com.fieldops.wifiinspect.data.SchoolPresets
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 「批量填入楼层分组」页（1.22.0；1.24.0 加拖动排序 + 滚动 / 选班分离 + 拖动到边缘自动滚动）—— 从
 * WiFi 对应表「逐班编辑」顶部的入口打开。
 *
 * 流程对应现场：学校预设里已经有楼栋 / 楼层（没有子项的楼栋本身就是分组值），
 * 先选楼栋（这栋楼有楼层就再选一层），然后把**还没分组**的班在一个 4 列网格里
 * 逐个点选或按住滑过连续选择，最后一次写入。
 *
 * 1.24.0 的三处改进：
 * - **楼栋顺序可拖动**：楼栋那一排横向滚动的胶囊，长按任意一栋拖到另一栋上松手即可调整顺序，
 *   顺序落盘回学校预设（`reorderBuildings`），和学校预设里「楼栋」顺序是同一个；
 * - **没选楼栋时滑动 = 滚列表**：格子只在选中楼栋后才接管手势（点 / 滑选班）；没选楼栋时
 *   格子不拦手势，上下滑动只是滚动列表 —— 不会再出现「一滑就选中、后面的班看不到」；
 * - **选了楼栋后拖到网格顶 / 底会继续自动滚动**（边滚边选），未显示的班也能划到。
 *
 * 只写 `groups`（`RoomMetaPatch.setGroups`），不碰 SSID；已分组的班不列在这里，
 * 要在「逐班编辑」里改，或点分组输入框旁的 × 清掉后再回来。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BatchGroupFillDialog(
    classes: List<RoomInfo>,
    groupMap: Map<String, String>,
    presets: SchoolPresets,
    /** 楼栋顺序被拖动调整后回调（已按新顺序排好，落盘由调用方做）。 */
    onReorderBuildings: (List<String>) -> Unit,
    onApply: (RoomMetaPatch, String?) -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val unassigned = remember(classes, groupMap) {
        // 按 id 去重：网格 key 必须唯一（清单被改出重复 id 时也不让列表崩）
        classes.filter { RoomGroups.normalize(groupMap[it.id]) == null }.distinctBy { it.id }
    }
    // 楼栋显示顺序：拖动后先用本地顺序立刻重排，落盘成功后 presets.buildings 变化再对齐
    var buildingOrder by remember(presets.buildings) { mutableStateOf(presets.buildings) }
    var building by remember { mutableStateOf<String?>(null) }
    var floor by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf(setOf<String>()) }

    val floors = building?.let { presets.floorsOf(it) }.orEmpty()
    val group = building?.let { b ->
        if (floors.isEmpty()) {
            FloorPicker.compose(b, null)
        } else {
            floor?.let { FloorPicker.compose(b, it) }
        }
    }
    // 1.24.0：没选楼栋时格子不接管手势 → 滑动只滚列表；选了楼栋才进入「选班模式」
    val selectEnabled = building != null

    // 和班级列表管理模式同一套滑动多选：记每格的根坐标，同一次手势每格只切一次
    val tileBounds = remember { HashMap<String, Rect>() }
    val swipeVisited = remember { HashSet<String>() }
    val gridState = rememberLazyGridState()
    val edgePx = with(LocalDensity.current) { 64.dp.toPx() }
    val stepPx = with(LocalDensity.current) { 22.dp.toPx() }
    var gridTop by remember { mutableFloatStateOf(0f) }
    var gridBottom by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var autoDir by remember { mutableIntStateOf(0) }
    // 手指最后位置（非 State，避免每个移动事件都触发重组；只有自动滚动协程读它）
    val lastRoot = remember { FloatArray(2) }

    val toggle: (String) -> Unit = { id ->
        selected = if (id in selected) selected - id else selected + id
    }
    val onSwipeStart: () -> Unit = {
        swipeVisited.clear()
        dragging = true
        autoDir = 0
    }
    val onSwipeAt: (Offset) -> Unit = { root ->
        lastRoot[0] = root.x
        lastRoot[1] = root.y
        val id = tileBounds.entries.firstOrNull { it.value.contains(root) }?.key
        if (id != null && swipeVisited.add(id)) toggle(id)
        autoDir = when {
            root.y < gridTop + edgePx -> -1
            root.y > gridBottom - edgePx -> 1
            else -> 0
        }
    }
    val onSwipeEnd: () -> Unit = {
        dragging = false
        autoDir = 0
    }

    // 选楼栋状态变了（比如被拖走 / 取消选中）就退出拖选，免得协程还在滚
    LaunchedEffect(selectEnabled) {
        if (!selectEnabled) {
            dragging = false
            autoDir = 0
        }
    }
    // 手指在网格顶 / 底边缘时持续滚动并继续切换新露出来的格子（1.24.0）
    LaunchedEffect(dragging, autoDir, selectEnabled) {
        if (!dragging || autoDir == 0 || !selectEnabled) return@LaunchedEffect
        while (dragging && autoDir != 0 && selectEnabled) {
            val moved = gridState.scrollBy(autoDir * stepPx)
            if (moved == 0f) break
            withFrameNanos { }
            onSwipeAt(Offset(lastRoot[0], lastRoot[1]))
            delay(16)
        }
    }

    // ---- 楼栋拖动排序（长按楼栋 → 拖到另一栋上松手）----
    val orderBounds = remember { HashMap<String, Rect>() }
    var dragBuilding by remember { mutableStateOf<String?>(null) }
    var dropTarget by remember { mutableStateOf<String?>(null) }
    val startBuildingDrag: (String) -> Unit = { b ->
        dragBuilding = b
        dropTarget = b
    }
    val moveBuildingDrag: (String, Offset) -> Unit = { b, root ->
        val hit = orderBounds.entries.firstOrNull { it.key != b && it.value.contains(root) }?.key
        if (hit != null) dropTarget = hit
    }
    val endBuildingDrag: () -> Unit = {
        val from = dragBuilding
        val to = dropTarget
        dragBuilding = null
        dropTarget = null
        if (from != null && to != null && from != to) {
            val next = buildingOrder.toMutableList()
            if (next.remove(from)) {
                val at = next.indexOf(to).let { if (it < 0) next.size else it + 1 }
                next.add(at.coerceIn(0, next.size), from)
                buildingOrder = next
                onReorderBuildings(next)
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = scheme.background
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "批量填入楼层分组",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "① 选楼栋（长按可拖动排序）→ ② 有楼层再选楼层 → ③ 点 / 滑选班级",
                            fontSize = 10.sp,
                            color = scheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = onDismiss) { Text("取消") }
                }
                Spacer(Modifier.height(8.dp))

                if (buildingOrder.isEmpty()) {
                    Text(
                        text = "学校预设里还没设楼栋 / 路线。先到学校列表的「预设」里添加楼栋" +
                            "（例如 1号楼），可一键预设 1楼~5楼 或手动加楼层 / 房间号；" +
                            "也可以取消后到「逐班编辑」里手写分组。",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        text = "① 选楼栋 / 路线（长按任意一栋拖到另一栋上松手 = 调整顺序）",
                        fontSize = 11.sp,
                        color = scheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        buildingOrder.forEach { b ->
                            BuildingChip(
                                label = b,
                                selected = building == b,
                                dragging = dragBuilding == b,
                                dropTarget = dragBuilding != null && dropTarget == b && dragBuilding != b,
                                onClick = {
                                    if (building == b) {
                                        building = null
                                        floor = null
                                    } else {
                                        building = b
                                        floor = null
                                    }
                                },
                                onBounds = { rect ->
                                    if (rect == null) orderBounds.remove(b) else orderBounds[b] = rect
                                },
                                onDragStart = { startBuildingDrag(b) },
                                onDragMove = { root -> moveBuildingDrag(b, root) },
                                onDragEnd = endBuildingDrag
                            )
                        }
                    }
                    if (building != null && floors.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "② 选楼层 / 房间号（「$building」）",
                            fontSize = 11.sp,
                            color = scheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            floors.forEach { f ->
                                PickChip(
                                    label = f,
                                    selected = floor == f,
                                    onClick = { floor = if (floor == f) null else f }
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = when {
                            group != null -> "将填入的分组：「$group」；现在可以点 / 滑选下面的班级"
                            building != null && floors.isNotEmpty() ->
                                "再选一层楼层 —— 「$building」下面还没定填哪个分组"
                            else -> "先点上面一栋楼 / 一个路线；没选楼栋时上下滑动只是滚动列表，不会选班"
                        },
                        fontSize = 11.sp,
                        fontWeight = if (group != null) FontWeight.Medium else FontWeight.Normal,
                        color = if (group != null) scheme.primary else scheme.onSurfaceVariant
                    )
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (!selectEnabled) {
                            "还没分组的班 ${unassigned.size} 个 · 先选楼栋再选班"
                        } else {
                            "还没分组的班 ${unassigned.size} 个 · 已选 ${selected.size} 个"
                        },
                        fontSize = 11.sp,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = { selected = unassigned.map { it.id }.toSet() },
                        enabled = unassigned.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) { Text("全选", fontSize = 12.sp) }
                    TextButton(
                        onClick = { selected = emptySet() },
                        enabled = selected.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) { Text("清空", fontSize = 12.sp) }
                }
                Spacer(Modifier.height(4.dp))

                if (unassigned.isEmpty()) {
                    Box(
                        Modifier.fillMaxWidth().weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "所有班都已经有楼层 / 路线分组了。\n要改某个班的分组：" +
                                "到「逐班编辑」里改，或点它分组输入框旁的 × 清掉后再回来批量选。",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(4),
                        state = gridState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .onGloballyPositioned { layout ->
                                val bounds = layout.boundsInRoot()
                                gridTop = bounds.top
                                gridBottom = bounds.bottom
                            },
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(bottom = 8.dp)
                    ) {
                        items(items = unassigned, key = { it.id }) { room ->
                            BatchPickTile(
                                room = room,
                                selected = room.id in selected,
                                selectEnabled = selectEnabled,
                                onBounds = { id, rect ->
                                    if (rect == null) tileBounds.remove(id) else tileBounds[id] = rect
                                },
                                onSwipeStart = onSwipeStart,
                                onSwipeAt = onSwipeAt,
                                onSwipeEnd = onSwipeEnd
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Button(
                    enabled = group != null && selected.isNotEmpty(),
                    onClick = {
                        val target = group ?: return@Button
                        if (selected.isEmpty()) return@Button
                        onApply(
                            RoomMetaPatch(setGroups = selected.associateWith { target }),
                            "已给 ${selected.size} 个班填入分组「$target」"
                        )
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth().height(42.dp)
                ) {
                    Text(
                        text = when {
                            group == null -> "先选楼栋 / 楼层"
                            selected.isEmpty() -> "点或滑过上面的班级来选择"
                            else -> "给选中的 ${selected.size} 个班填入「$group」"
                        },
                        fontSize = 13.sp
                    )
                }
            }
        }
    }
}

/** 顶部挑楼栋 / 楼层用的胶囊。 */
@Composable
private fun PickChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Text(
        text = label,
        fontSize = 12.sp,
        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
        color = if (selected) scheme.onPrimary else scheme.onSurface,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) scheme.primary else scheme.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    )
}

/**
 * 可拖动排序的楼栋胶囊（1.24.0）：短按 = 选中 / 取消；长按后拖动 = 拖到别的楼栋上松手换顺序。
 *
 * 手势全在这一个 `pointerInput` 里处理（不用 clickable + drag 叠加，避免长按拖动后又误触发点击）：
 * - 按住不到长按时间就抬手 → 当点击，回调 [onClick]；
 * - 按住期间父级横向列表开始滚动（事件被消费）→ 什么都不做，只是滚列表；
 * - 到长按时间还没抬手 → 进入拖动，每次移动把根坐标交给 [onDragMove] 找落点，松手调 [onDragEnd]。
 */
@Composable
private fun BuildingChip(
    label: String,
    selected: Boolean,
    dragging: Boolean,
    dropTarget: Boolean,
    onClick: () -> Unit,
    onBounds: (Rect?) -> Unit,
    onDragStart: () -> Unit,
    onDragMove: (Offset) -> Unit,
    onDragEnd: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val coords = remember { mutableStateOf<LayoutCoordinates?>(null) }
    val latestClick by rememberUpdatedState(onClick)
    val latestBounds by rememberUpdatedState(onBounds)
    val latestDragStart by rememberUpdatedState(onDragStart)
    val latestDragMove by rememberUpdatedState(onDragMove)
    val latestDragEnd by rememberUpdatedState(onDragEnd)
    DisposableEffect(label) {
        onDispose { latestBounds(null) }
    }
    Text(
        text = label,
        fontSize = 12.sp,
        fontWeight = if (selected || dragging) FontWeight.Medium else FontWeight.Normal,
        color = if (selected) scheme.onPrimary else scheme.onSurface,
        maxLines = 1,
        modifier = Modifier
            .onGloballyPositioned { layout ->
                coords.value = layout
                latestBounds(layout.boundsInRoot())
            }
            .alpha(if (dragging) 0.55f else 1f)
            .clip(RoundedCornerShape(50))
            .background(if (selected) scheme.primary else scheme.surfaceVariant)
            .border(
                width = if (dropTarget) 2.dp else 0.dp,
                color = if (dropTarget) scheme.primary else Color.Transparent,
                shape = RoundedCornerShape(50)
            )
            .pointerInput(label) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (down.isConsumed) return@awaitEachGesture
                    // 等长按：期间抬手 = 点击；被父列表滚动消费 = 不处理；超时 = 进入拖动
                    val quickTap = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        var released = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed) break
                            if (!change.pressed) {
                                change.consume()
                                released = true
                                break
                            }
                        }
                        released
                    }
                    if (quickTap == true) {
                        latestClick()
                    } else if (quickTap == null) {
                        down.consume()
                        latestDragStart()
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    change.consume()
                                    break
                                }
                                change.consume()
                                coords.value?.localToRoot(change.position)?.let(latestDragMove)
                            }
                        } finally {
                            latestDragEnd()
                        }
                    }
                }
            }
            .padding(horizontal = 10.dp, vertical = 5.dp)
    )
}

/**
 * 批量选班的一个格子：点一下切换选中，按住滑过也会切换（同一次手势不重复切）。
 * 复刻班级列表 [ClassTile] 在管理模式下的指针处理（已被真机验证过）。
 *
 * 1.24.0：没选楼栋时（`selectEnabled = false`）不接管手势 —— 不消费触摸事件，
 * 让外层 LazyVerticalGrid 正常上下滚动；选了楼栋才消费手势做点选 / 划选。
 */
@Composable
private fun BatchPickTile(
    room: RoomInfo,
    selected: Boolean,
    selectEnabled: Boolean,
    onBounds: (String, Rect?) -> Unit,
    onSwipeStart: () -> Unit,
    onSwipeAt: (Offset) -> Unit,
    onSwipeEnd: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val coords = remember { mutableStateOf<LayoutCoordinates?>(null) }
    val latestBounds by rememberUpdatedState(onBounds)
    val latestSwipeStart by rememberUpdatedState(onSwipeStart)
    val latestSwipeAt by rememberUpdatedState(onSwipeAt)
    val latestSwipeEnd by rememberUpdatedState(onSwipeEnd)
    DisposableEffect(room.id) {
        onDispose { latestBounds(room.id, null) }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) scheme.primaryContainer else scheme.surfaceVariant)
            .border(
                width = 1.5.dp,
                color = if (selected) scheme.primary else Color.Transparent,
                shape = RoundedCornerShape(8.dp)
            )
            .onGloballyPositioned { layout ->
                coords.value = layout
                latestBounds(room.id, layout.boundsInRoot())
            }
            .pointerInput(room.id, selectEnabled) {
                if (!selectEnabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (down.isConsumed) return@awaitEachGesture
                    down.consume()
                    latestSwipeStart()
                    coords.value?.localToRoot(down.position)?.let(latestSwipeAt)
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            change.consume()
                            coords.value?.localToRoot(change.position)?.let(latestSwipeAt)
                        }
                    } finally {
                        latestSwipeEnd()
                    }
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = room.labelDisplay,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (selected) scheme.onPrimaryContainer else scheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = room.grade,
            fontSize = 9.sp,
            color = if (selected) {
                scheme.onPrimaryContainer.copy(alpha = 0.85f)
            } else {
                scheme.onSurfaceVariant
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
