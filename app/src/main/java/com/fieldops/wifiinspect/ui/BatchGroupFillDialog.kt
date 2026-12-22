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
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.input.pointer.PointerEventPass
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
 * 1.24.0：
 * - **楼栋顺序可拖动**：楼栋那一排横向滚动的胶囊，长按任意一栋拖到另一栋上松手即可调整顺序，
 *   顺序落盘回学校预设（`reorderBuildings`），和学校预设里「楼栋」顺序是同一个；
 * - **没选楼栋时滑动 = 滚列表**；**选了楼栋后拖到网格顶 / 底会继续自动滚动**。
 *
 * 1.25.0：
 * - **选班状态下网格照样能滚**：手势整块挂在网格外层（不再每格挂 `pointerInput`）——
 *   普通上下滑动交给 LazyVerticalGrid 滚动（不再只能选当前屏幕上那几个班）；
 *   点一下 = 切换选中；**长按到点后拖过格子 = 连续划选**（同时消费移动事件阻止列表滚，
 *   划到上下边缘仍自动滚、接着切新露出的格子）。格子被滚出屏幕也不会把划选手势弄断。
 * - **写入后不退出**：点底部确认只写入并刷新「还没分组的班」与已选状态，页面留着，
 *   可以接着给别的班 / 别的楼栋继续分；底部按钮让出系统导航栏（不再只露一条蓝边）。
 *
 * 1.28.0：
 * - **楼层改成可选**：选了有楼层的楼栋但不点楼层，也直接按**楼栋名**填入（楼层只是细化项）；
 * - 底部确认区 / 顶部标题改用 `rememberModalSafeInsets()` 自算安全边距（读不到系统栏 inset 时兜底），
 *   不再只依赖 `navigationBarsPadding()` —— 个别 ROM 的 Dialog 窗口读到 0 时按钮又被压住。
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
    // 楼栋显示顺序：拖动后先用本地顺序立刻重排，落盘成功后 presets.buildings 变化再对齐
    var buildingOrder by remember(presets.buildings) { mutableStateOf(presets.buildings) }
    var building by remember { mutableStateOf<String?>(null) }
    var floor by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    // 写入成功后在页内显示的提示（页面不关，让用户知道已经写入、可以接着选）
    var notice by remember { mutableStateOf<String?>(null) }

    val floors = building?.let { presets.floorsOf(it) }.orEmpty()
    // 1.28.0：楼层不是必选项 —— 选了楼栋没选楼层时，分组就取楼栋名本身（floor = null → 楼栋名）；
    // 点了楼层才细化成「楼栋 楼层」。
    val group = building?.let { b ->
        floor?.let { FloorPicker.compose(b, it) } ?: FloorPicker.compose(b, null)
    }
    // 1.32.0 / 1.33.0：格子列「属于选中楼栋的全部班」—— 没设置任何分组的班 +
    // 属于这栋楼的班（楼栋名或「楼栋 楼层」都算，楼层设没设都显示，选楼层后批量补 / 改楼层）；
    // 「显示全部班」开关打开时列出所有班 —— 楼栋设错时把班改派到正确楼栋（写入会覆盖）。
    // 筛选规则在 RoomGroups.batchCandidates。
    var showAll by remember { mutableStateOf(false) }
    val candidates = remember(classes, groupMap, building, presets, showAll) {
        RoomGroups.batchCandidates(classes, groupMap, building, presets, showAll)
    }
    val insets = rememberModalSafeInsets()
    // 1.24.0：没选楼栋时格子不接管手势 → 滑动只滚列表；选了楼栋才进入「选班模式」
    val selectEnabled = building != null

    // 1.33.0：现有分组已经等于写入值的格子（「已是该值」）—— 标绿且不进「全选」，防误覆盖
    val unchangedIds = remember(candidates, group, groupMap) {
        val target = group
        if (target == null) {
            emptySet()
        } else {
            candidates.filter { c -> RoomGroups.normalize(groupMap[c.id]) == target }.map { it.id }.toSet()
        }
    }
    // 已选的班里有多少个会改动原有分组（写入是覆盖式的，按钮上要说明白）
    val overwriteCount = if (group == null) {
        0
    } else {
        selected.count { id ->
            val existing = RoomGroups.normalize(groupMap[id])
            existing != null && existing != group
        }
    }

    // 和班级列表管理模式同一套滑动多选：记每格的根坐标，同一次手势每格只切一次
    val tileBounds = remember { HashMap<String, Rect>() }
    val swipeVisited = remember { HashSet<String>() }
    val gridState = rememberLazyGridState()
    val edgePx = with(LocalDensity.current) { 64.dp.toPx() }
    val stepPx = with(LocalDensity.current) { 22.dp.toPx() }
    var gridTop by remember { mutableFloatStateOf(0f) }
    var gridBottom by remember { mutableFloatStateOf(0f) }
    var gridCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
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
    // 网格外层的手势块是长寿命的，回调 / 选中切换都经 rememberUpdatedState 取最新值
    val latestSwipeStart by rememberUpdatedState(onSwipeStart)
    val latestSwipeAt by rememberUpdatedState(onSwipeAt)
    val latestSwipeEnd by rememberUpdatedState(onSwipeEnd)
    val latestToggle by rememberUpdatedState(toggle)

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
        // 1.25.0：decorFitsSystemWindows = false —— Android 15 强制边到边后，Dialog 里
        // 拿不到系统栏 insets，底部按钮会压在导航栏下面（只露一条蓝边）；关掉后
        // statusBarsPadding / navigationBarsPadding 才真正拿得到高度。
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = scheme.background
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(top = insets.top)
                    .padding(start = 12.dp, end = 12.dp, top = 8.dp)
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
                            text = "① 选楼栋（长按可拖动排序）→ ② 选楼层（可不选）→ ③ 点格子选班（这栋楼的班 + 没设置的班；楼栋设错点「显示全部班」改派）",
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
                                    notice = null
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
                    if (building != null && floors.isEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "「$building」还没在学校预设里配楼层 / 房间号 —— 现在只能按楼栋名「$building」填入；" +
                                "要批量补楼层，先到学校列表「管理 → 预设」里给这栋楼加楼层，或到「逐班编辑」里手写。",
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = scheme.onSurfaceVariant
                        )
                    }
                    if (building != null && floors.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "② 选楼层 / 房间号（「$building」，可不选：不选 = 只按楼栋名填）",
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
                            group == null ->
                                "先点上面一栋楼 / 一个路线；没选楼栋时上下滑动只是滚动列表，不会选班"
                            floor == null && floors.isNotEmpty() ->
                                "将按楼栋名「$group」填入（楼层不是必选；点上面楼层可细化成「楼栋 楼层」）；" +
                                    "点格子选择，长按后拖过连续选"
                            else -> "将填入的分组：「$group」；点格子选择，长按后拖过连续选（上下滑动滚列表）"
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
                        text = when {
                            showAll -> "全部班 ${candidates.size} 个（每格亮出现有分组）· 选好楼栋 / 楼层后点选要改派的班"
                            !selectEnabled -> "还没设置分组的班 ${candidates.size} 个 · 先选楼栋再选班"
                            else -> "「$building」的班 ${candidates.size} 个（含没设置的）· 已选 ${selected.size} 个"
                        },
                        fontSize = 11.sp,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = { selected = candidates.filter { it.id !in unchangedIds }.map { it.id }.toSet() },
                        enabled = candidates.size > unchangedIds.size,
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) { Text("全选", fontSize = 12.sp) }
                    TextButton(
                        onClick = { selected = emptySet() },
                        enabled = selected.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) { Text("清空", fontSize = 12.sp) }
                }
                notice?.let { text ->
                    Text(
                        text = text,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = scheme.primary
                    )
                }
                // 1.33.0：「显示全部班」开关 —— 筛选和写入目标解耦，楼栋设错时能看到
                // 挂在别的楼栋下的班并改派到正确楼栋（写入覆盖现有分组）
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PickChip(
                        label = if (showAll) "正在显示全部班 · 点这收起" else "显示全部班（楼栋设错时改派用）",
                        selected = showAll,
                        onClick = {
                            showAll = !showAll
                            selected = emptySet()
                            notice = null
                        }
                    )
                }
                Spacer(Modifier.height(4.dp))

                if (candidates.isEmpty()) {
                    Box(
                        Modifier.fillMaxWidth().weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = when {
                                showAll -> "班级清单是空的 —— 先到班级管理里加班。"
                                building == null ->
                                    "所有班都已经有楼层 / 路线分组了。\n要改某个班的分组：选中楼栋后批量覆盖，" +
                                        "或到「逐班编辑」里改，或点它分组输入框旁的 × 清掉后再回来批量选。"
                                else ->
                                    "「$building」下没有可设置的班（属于其它楼栋 / 手写路线的班不在格子里）。\n" +
                                        "楼栋设错了？点上面「显示全部班」找到它们改派到正确的楼栋。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant
                        )
                    }
                } else {
                    // 1.25.0：手势整块挂在网格外层（不是每格自己挂 pointerInput ——
                    // 自动滚动时格子被滚出屏幕会连同手势一起销毁，划到一半就断）。
                    // 普通上下滑动不消费事件 → LazyVerticalGrid 照常滚；点一下 = 切选中；
                    // 长按到点后进入划选（消费移动阻止滚动、每格一次、到上下边缘自动滚）。
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .onGloballyPositioned { layout ->
                                gridCoords = layout
                                val bounds = layout.boundsInRoot()
                                gridTop = bounds.top
                                gridBottom = bounds.bottom
                            }
                            .pointerInput(selectEnabled) {
                                if (!selectEnabled) return@pointerInput
                                val slop = viewConfiguration.touchSlop
                                awaitEachGesture {
                                    val down = awaitFirstDown(
                                        requireUnconsumed = false,
                                        pass = PointerEventPass.Initial
                                    )
                                    if (down.isConsumed) return@awaitEachGesture
                                    val coords = gridCoords ?: return@awaitEachGesture
                                    var tapRoot: Offset? = null
                                    // 1 = 抬手（点击）；2 = 在滑动滚列表 / 被别处消费；null = 长按到点
                                    val quick = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                        var outcome = 0
                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (change.isConsumed) {
                                                outcome = 2
                                                break
                                            }
                                            if (!change.pressed) {
                                                tapRoot = coords.localToRoot(change.position)
                                                outcome = 1
                                                break
                                            }
                                            if ((change.position - down.position).getDistance() > slop) {
                                                outcome = 2
                                                break
                                            }
                                        }
                                        outcome
                                    }
                                    if (quick == 1) {
                                        tapRoot?.let { root ->
                                            tileBounds.entries
                                                .firstOrNull { it.value.contains(root) }?.key
                                                ?.let(latestToggle)
                                        }
                                        return@awaitEachGesture
                                    }
                                    if (quick == null) {
                                        down.consume()
                                        latestSwipeStart()
                                        latestSwipeAt(coords.localToRoot(down.position))
                                        try {
                                            while (true) {
                                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                                if (!change.pressed) {
                                                    change.consume()
                                                    break
                                                }
                                                change.consume()
                                                latestSwipeAt(coords.localToRoot(change.position))
                                            }
                                        } finally {
                                            latestSwipeEnd()
                                        }
                                    }
                                }
                            }
                    ) {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(4),
                            state = gridState,
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            contentPadding = PaddingValues(bottom = 8.dp)
                        ) {
                            items(items = candidates, key = { it.id }) { room ->
                                BatchPickTile(
                                    room = room,
                                    selected = room.id in selected,
                                    // 1.32.0：亮出现有分组，一眼看出这个班现在的归属
                                    currentGroup = RoomGroups.normalize(groupMap[room.id]),
                                    // 1.33.0：现有分组已等于写入值 —— 标绿防误覆盖
                                    matchesTarget = room.id in unchangedIds,
                                    onBounds = { id, rect ->
                                        if (rect == null) tileBounds.remove(id) else tileBounds[id] = rect
                                    }
                                )
                            }
                        }
                    }
                }

                // 1.25.0：底部操作区单独让出导航栏；写入成功**不关闭**本页 ——
                // 只清掉已选、由新 groupMap 刷新「还没分组的班」，可以接着分其他班。
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = insets.bottom + 8.dp)
                ) {
                    Button(
                        enabled = group != null && selected.isNotEmpty(),
                        onClick = {
                            val target = group ?: return@Button
                            val targets = selected.filter { id -> candidates.any { it.id == id } }
                            if (targets.isEmpty()) return@Button
                            onApply(
                                RoomMetaPatch(setGroups = targets.associateWith { target }),
                                "已给 ${targets.size} 个班填入分组「$target」"
                            )
                            selected = emptySet()
                            notice = "已填入 ${targets.size} 个班到「$target」，可继续选其它班"
                        },
                        modifier = Modifier.fillMaxWidth().height(46.dp)
                    ) {
                        Text(
                            text = when {
                                group == null -> "先选楼栋 / 路线"
                                selected.isEmpty() -> "点格子选择，长按后可划过连续选"
                                overwriteCount > 0 ->
                                    "覆盖写入 ${selected.size} 个班（${overwriteCount} 个会改动原分组）→「$group」"
                                else -> "给选中的 ${selected.size} 个班填入「$group」"
                            },
                            fontSize = 13.sp
                        )
                    }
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
 * 批量选班的一个格子：只负责画出来 + 上报根坐标（1.24.0 起）。
 *
 * 1.25.0：点选 / 长按划选 / 滚动的手势统一挂在网格外层那块 Box 上 ——
 * 自动滚动时格子被回收也不会把进行中的划选手势一起取消。
 */
@Composable
private fun BatchPickTile(
    room: RoomInfo,
    selected: Boolean,
    /** 1.32.0：该班已有的分组（设过分组的班不为 null），显示在年级旁 */
    currentGroup: String?,
    /** 1.33.0：现有分组已等于本次写入值 —— 标绿提示「已是该值」，防误覆盖 */
    matchesTarget: Boolean,
    onBounds: (String, Rect?) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val latestBounds by rememberUpdatedState(onBounds)
    DisposableEffect(room.id) {
        onDispose { latestBounds(room.id, null) }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    selected -> scheme.primaryContainer
                    matchesTarget -> scheme.tertiaryContainer
                    else -> scheme.surfaceVariant
                }
            )
            .border(
                width = 1.5.dp,
                color = when {
                    selected -> scheme.primary
                    matchesTarget -> scheme.tertiary
                    else -> Color.Transparent
                },
                shape = RoundedCornerShape(8.dp)
            )
            .onGloballyPositioned { layout ->
                latestBounds(room.id, layout.boundsInRoot())
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = room.labelDisplay,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = when {
                selected -> scheme.onPrimaryContainer
                matchesTarget -> scheme.onTertiaryContainer
                else -> scheme.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = if (currentGroup != null) "${room.grade} · $currentGroup" else room.grade,
            fontSize = 9.sp,
            color = when {
                selected -> scheme.onPrimaryContainer.copy(alpha = 0.85f)
                matchesTarget -> scheme.onTertiaryContainer.copy(alpha = 0.85f)
                else -> scheme.onSurfaceVariant
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
