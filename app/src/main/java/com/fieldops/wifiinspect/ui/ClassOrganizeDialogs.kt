package com.fieldops.wifiinspect.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldops.wifiinspect.data.ClassMigration
import com.fieldops.wifiinspect.data.FloorPicker
import com.fieldops.wifiinspect.data.RoomGroups
import com.fieldops.wifiinspect.data.RoomInfo
import com.fieldops.wifiinspect.data.SchoolPresets
import java.time.LocalDate

/**
 * 管理模式的批量整理弹窗（1.20.0）：
 * - [CodeDirectionDialog]：班号格式互转选方向（手写 `1班` ⇄ 编码 `2601`）
 * - [BatchGroupDialog]：把选中的班批量移入 / 移出楼层 · 路线分组（直接用学校预设的楼栋 → 楼层）
 * - [BatchGradeDialog]：把选中的班批量移入某个年级（附带编码 / 班号变化预览）
 * - [BatchActionBar]：多选后浮在底部的操作条
 */

/** 班号格式互转：先选方向，再进入预览（`CodePlanDialog`）。 */
@Composable
internal fun CodeDirectionDialog(
    onToCode: () -> Unit,
    onToLabel: () -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("班号格式互转") },
        text = {
            Column {
                Text(
                    text = "「1班」和「2601」只是同一批班的两种写法，班级 id、已归档截图和历史记录都不受影响。" +
                        "选好方向先看预览，确认了才真的改。",
                    style = MaterialTheme.typography.bodySmall,
                    lineHeight = 18.sp,
                    color = scheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                OrganizeOption(
                    title = "转成班号编码：1班 → 2601",
                    desc = "年级按入学年自动推：高一 2601、高二 2501… 9 月 1 日一过自动升一级，不用手工改。",
                    onClick = onToCode
                )
                Spacer(Modifier.height(8.dp))
                OrganizeOption(
                    title = "转回手写班名：2601 → 1班",
                    desc = "把现在推出来的年级钉成人工年级（仍留在高一 / 高二 / 高三对应分组里，不会掉进未分组），" +
                        "之后不再随学年自动滚。",
                    onClick = onToLabel
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun OrganizeOption(title: String, desc: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(scheme.surfaceVariant.copy(alpha = 0.45f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = scheme.primary
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = desc,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = scheme.onSurfaceVariant
        )
    }
}

/**
 * 批量移入楼层 / 路线分组。
 *
 * 分组值可以是「楼栋 + 楼层 / 房间号」（从学校预设里点，层级同详情页的手动设置）、
 * 已用过的分组，或直接手写；留空确认 = 把选中的班清出分组。
 * 楼栋绑了 SSID 前缀时，可以顺手给还没设 WiFi 的班填上这个前缀（默认勾上）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BatchGroupDialog(
    classes: List<RoomInfo>,
    selected: List<RoomInfo>,
    groupMap: Map<String, String>,
    ssidMap: Map<String, String>,
    presets: SchoolPresets,
    onApply: (RoomMetaPatch, String?) -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var group by remember { mutableStateOf("") }
    var fillPrefix by remember { mutableStateOf(true) }
    val usedGroups = remember(classes, groupMap) {
        RoomGroups.names(classes) { groupMap[it.id] }
    }
    val normalized = RoomGroups.normalize(group)
    val groupError = RoomGroups.validate(group)
    val boundPrefix = if (normalized != null) FloorPicker.boundPrefix(presets, normalized) else null
    val blankSsidRooms = remember(selected, ssidMap) {
        selected.filter { ssidMap[it.id].isNullOrBlank() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        title = { Text("移入楼层 / 路线分组") },
        text = {
            Column {
                Text(
                    text = "给选中的 ${selected.size} 个班设置同一处位置。分组留空确认 = 把这些班移出分组。",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                if (usedGroups.isNotEmpty()) {
                    Text("已有分组（点选）", fontSize = 11.sp, color = scheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        usedGroups.forEach { g ->
                            PickerChip(
                                text = g,
                                selected = normalized != null && normalized.equals(g, ignoreCase = true),
                                onClick = { group = g }
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
                FloorGroupPicker(
                    presets = presets,
                    group = group,
                    onGroupChange = { group = it }
                )
                if (boundPrefix != null && blankSsidRooms.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(scheme.surfaceVariant.copy(alpha = 0.4f))
                            .clickable { fillPrefix = !fillPrefix }
                            .padding(end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = fillPrefix, onCheckedChange = { fillPrefix = it })
                        Text(
                            text = "顺便给 ${blankSsidRooms.size} 个还没设 WiFi 的班填上前缀「$boundPrefix」" +
                                "（之后可用「按规律设 WiFi」补全名）",
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = scheme.onSurface
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = groupError == null,
                onClick = {
                    val value = normalized
                    val clear = if (value == null) selected.map { it.id }.toSet() else emptySet()
                    val setGroups = if (value != null) selected.associate { it.id to value } else emptyMap()
                    val setSsids = if (value != null && fillPrefix && boundPrefix != null) {
                        blankSsidRooms.associate { it.id to boundPrefix }
                    } else {
                        emptyMap()
                    }
                    val patch = RoomMetaPatch(
                        setSsids = setSsids,
                        clearSsids = emptySet(),
                        setGroups = setGroups,
                        clearGroups = clear
                    )
                    val note = if (value == null) {
                        "已清除 ${selected.size} 个班的楼层 / 路线分组"
                    } else {
                        "已把 ${selected.size} 个班移入「$value」" +
                            if (setSsids.isNotEmpty()) "，并给 ${setSsids.size} 个班填了 WiFi 前缀" else ""
                    }
                    onApply(patch, note)
                    onDismiss()
                }
            ) {
                Text(
                    when {
                        normalized == null -> "清除 ${selected.size} 个班的分组"
                        else -> "移入「${normalized}」"
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

/**
 * 批量移入某个年级。
 *
 * 选中年级后即时预览每个班会变成什么：
 * - 编码班号：按目标年级的入学年重算编码（`2601` 移进高二 → `2501`）；
 * - 手写班名：只改人工年级，班名不变；
 * - 目标年级已有同班号的班则标出冲突、不转。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BatchGradeDialog(
    classes: List<RoomInfo>,
    selected: List<RoomInfo>,
    gradeDefs: List<String>,
    onApply: (ClassMigration.Plan, String) -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var target by remember { mutableStateOf<String?>(null) }
    val ids = remember(selected) { selected.map { it.id }.toSet() }
    val today = remember { LocalDate.now() }
    val plan = remember(classes, ids, target, gradeDefs, today) {
        target?.let { ClassMigration.planMoveToGrade(classes, ids, it, today, gradeDefs) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        title = { Text("移入年级") },
        text = {
            Column {
                Text(
                    text = "把选中的 ${selected.size} 个班移进哪个年级？编码班号会按目标年级重算编码，" +
                        "手写班名只改年级；班级 id、截图和历史记录不变。",
                    style = MaterialTheme.typography.bodySmall,
                    lineHeight = 18.sp,
                    color = scheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    gradeDefs.forEach { grade ->
                        PickerChip(
                            text = grade,
                            selected = target == grade,
                            onClick = { target = grade }
                        )
                    }
                }
                if (plan != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "将移入 ${plan.convertible} 个班" +
                            if (plan.kept > 0) "，${plan.kept} 个不动（已经在目标年级 / 冲突）" else "",
                        fontSize = 11.sp,
                        color = if (plan.hasWork) scheme.primary else scheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    LazyColumn(
                        Modifier.fillMaxWidth().heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        items(items = plan.rows, key = { it.id }) { row ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = row.grade,
                                    fontSize = 10.sp,
                                    color = scheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.width(48.dp)
                                )
                                Text(
                                    text = row.from,
                                    fontSize = 12.sp,
                                    color = scheme.onSurface
                                )
                                Spacer(Modifier.width(4.dp))
                                if (row.to != null) {
                                    val changedCode = row.to != row.from
                                    Text(
                                        text = if (changedCode) "→ ${row.to} · $target" else "→ $target",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = scheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                } else {
                                    Text(
                                        text = row.note.orEmpty(),
                                        fontSize = 10.sp,
                                        color = scheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = plan?.hasWork == true,
                onClick = {
                    val p = plan ?: return@TextButton
                    onApply(p, "已把 ${p.convertible} 个班移入「${target.orEmpty()}」")
                    onDismiss()
                }
            ) {
                Text(
                    if (plan?.hasWork == true) "移入 ${plan.convertible} 个" else "移入"
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

/** 管理模式下多选后浮在底部的操作条。 */
@Composable
internal fun BatchActionBar(
    count: Int,
    onGroup: () -> Unit,
    onGrade: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = scheme.inverseSurface,
        contentColor = scheme.inverseOnSurface,
        shadowElevation = 6.dp
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("已选 $count 个班", fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(8.dp))
            BarAction("移入分组", onClick = onGroup)
            Spacer(Modifier.width(4.dp))
            BarAction("移入年级", onClick = onGrade)
            Spacer(Modifier.width(4.dp))
            BarAction("取消选择", onClick = onClear)
        }
    }
}

@Composable
private fun BarAction(text: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Text(
        text = text,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = scheme.inversePrimary,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    )
}
