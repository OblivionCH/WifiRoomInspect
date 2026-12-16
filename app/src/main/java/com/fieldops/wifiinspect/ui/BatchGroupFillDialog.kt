package com.fieldops.wifiinspect.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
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

/**
 * 「批量填入楼层分组」页（1.22.0）—— 从 WiFi 对应表「逐班编辑」顶部的入口打开。
 *
 * 流程对应现场：学校预设里已经有楼栋 / 楼层（没有子项的楼栋本身就是分组值），
 * 先选楼栋（这栋楼有楼层就再选一层），然后把**还没分组**的班在一个 4 列网格里
 * 逐个点选或按住滑过连续选择，最后一次写入 —— 和班级列表管理模式的滑动多选同一套
 * 手势实现（每格 onGloballyPositioned 记根坐标，手指拖到哪格就切换哪格）。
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
    onApply: (RoomMetaPatch, String?) -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val unassigned = remember(classes, groupMap) {
        classes.filter { RoomGroups.normalize(groupMap[it.id]) == null }
    }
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

    // 和班级列表管理模式同一套滑动多选：记每格的根坐标，同一次手势每格只切一次
    val tileBounds = remember { HashMap<String, Rect>() }
    val swipeVisited = remember { HashSet<String>() }
    val toggle: (String) -> Unit = { id ->
        selected = if (id in selected) selected - id else selected + id
    }
    val onSwipeStart: () -> Unit = { swipeVisited.clear() }
    val onSwipeAt: (Offset) -> Unit = { root ->
        val id = tileBounds.entries.firstOrNull { it.value.contains(root) }?.key
        if (id != null && swipeVisited.add(id)) toggle(id)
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
                            text = "选楼栋（有楼层再选楼层）→ 点 / 按住滑过还没分组的班 → 填入",
                            fontSize = 10.sp,
                            color = scheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = onDismiss) { Text("取消") }
                }
                Spacer(Modifier.height(8.dp))

                if (presets.buildings.isEmpty()) {
                    Text(
                        text = "学校预设里还没设楼栋 / 路线。先到学校列表的「预设」里添加楼栋" +
                            "（例如 1号楼），可一键预设 1楼~5楼 或手动加楼层 / 房间号；" +
                            "也可以取消后到「逐班编辑」里手写分组。",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                } else {
                    Text("① 选楼栋 / 路线", fontSize = 11.sp, color = scheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        presets.buildings.forEach { b ->
                            PickChip(
                                label = b,
                                selected = building == b,
                                onClick = {
                                    if (building == b) {
                                        building = null
                                        floor = null
                                    } else {
                                        building = b
                                        floor = null
                                    }
                                }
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
                            group != null -> "将填入的分组：「$group」"
                            building != null && floors.isNotEmpty() -> "再选一层楼层 —— 「$building」下面还没定填哪个分组"
                            else -> "先点上面一栋楼 / 一个路线"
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
                        text = "还没分组的班 ${unassigned.size} 个 · 已选 ${selected.size} 个",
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
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(bottom = 8.dp)
                    ) {
                        items(items = unassigned, key = { it.id }) { room ->
                            BatchPickTile(
                                room = room,
                                selected = room.id in selected,
                                onBounds = { id, rect ->
                                    if (rect == null) tileBounds.remove(id) else tileBounds[id] = rect
                                },
                                onSwipeStart = onSwipeStart,
                                onSwipeAt = onSwipeAt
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
 * 批量选班的一个格子：点一下切换选中，按住滑过也会切换（同一次手势不重复切）。
 * 复刻班级列表 [ClassTile] 在管理模式下的指针处理（已被真机验证过）。
 */
@Composable
private fun BatchPickTile(
    room: RoomInfo,
    selected: Boolean,
    onBounds: (String, Rect?) -> Unit,
    onSwipeStart: () -> Unit,
    onSwipeAt: (Offset) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val coords = remember { mutableStateOf<LayoutCoordinates?>(null) }
    val latestBounds by rememberUpdatedState(onBounds)
    val latestSwipeStart by rememberUpdatedState(onSwipeStart)
    val latestSwipeAt by rememberUpdatedState(onSwipeAt)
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
            .pointerInput(room.id) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (down.isConsumed) return@awaitEachGesture
                    down.consume()
                    latestSwipeStart()
                    coords.value?.localToRoot(down.position)?.let(latestSwipeAt)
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
