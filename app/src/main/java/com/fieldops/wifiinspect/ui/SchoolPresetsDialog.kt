package com.fieldops.wifiinspect.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.fieldops.wifiinspect.data.SchoolPresetRules
import com.fieldops.wifiinspect.data.SchoolPresets

/**
 * 学校预设弹窗（1.16.0；1.20.0 改横排胶囊 + 楼层层级 + 前缀绑定）。
 *
 * 在学校列表「管理」里点某所学校的「预设」打开。三块内容，都是**可选快捷方式**：
 * 1. **楼栋 / 路线预设** —— 横排胶囊（原来一列竖排太占地方）：点一栋楼把它选中，
 *    选中的楼下面会出现「它的楼层 / 房间号」和「点前缀绑定」两块操作；
 * 2. **楼层 / 房间号**（选中楼栋后）—— 这栋楼有哪些楼层或房间号，班级设置位置时
 *    选完楼栋就能直接点；不设也行，楼栋名本身就是分组值；
 * 3. **SSID 前缀预设** —— 横排胶囊。选中某栋楼后点一个前缀胶囊 = 绑定（多数学校一层
 *    只有一个前缀，选楼层时顺手把 SSID 前缀带出来）；再点一次 = 解绑。不绑也可以，
 *    同一层多个前缀的学校照旧手动点前缀；非预设前缀 / 完整 SSID 仍可手打。
 *
 * 全部删空再保存 = 清空预设，界面退回纯手输。弹窗内只改草稿，「保存」才落盘。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SchoolPresetsDialog(
    schoolName: String,
    initial: SchoolPresets,
    onSave: (SchoolPresets) -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var draft by remember(initial) { mutableStateOf(initial) }
    // 1.26.0：打开就默认选中第一栋楼（且新加的楼自动选中）—— 否则「楼层 / 房间号」
    // 录入区藏在「先点一栋楼」后面，用户会以为没有楼层录入的地方
    var activeBuilding by remember(initial) { mutableStateOf(initial.buildings.firstOrNull()) }
    var buildingInput by remember { mutableStateOf("") }
    var prefixInput by remember { mutableStateOf("") }
    var floorInput by remember { mutableStateOf("") }
    var buildingError by remember { mutableStateOf<String?>(null) }
    var prefixError by remember { mutableStateOf<String?>(null) }
    var floorError by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    val active = activeBuilding?.takeIf { name -> draft.buildings.any { it == name } }
    val activeBoundPrefix = active?.let { draft.prefixOf(it) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text("「$schoolName」的预设") },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 470.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                PresetHeading(
                    title = "楼栋 / 路线预设",
                    hint = "横向排列，点一栋楼可给它设楼层 / 房间号或绑定 SSID 前缀。" +
                        "例如：1号楼、2号楼、实验楼、3楼、东楼梯"
                )
                if (draft.buildings.isEmpty()) {
                    Text("还没有预设", fontSize = 11.sp, color = scheme.onSurfaceVariant)
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        draft.buildings.forEach { building ->
                            val bound = draft.prefixOf(building)
                            PresetChip(
                                text = building,
                                suffix = bound,
                                selected = active == building,
                                onClick = {
                                    activeBuilding = if (active == building) null else building
                                    floorInput = ""
                                    floorError = null
                                    notice = null
                                },
                                onRemove = {
                                    draft = SchoolPresetRules.removeBuilding(draft, building)
                                    if (active == building) activeBuilding = null
                                }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                AddRow(
                    input = buildingInput,
                    placeholder = "例如：1号楼",
                    error = buildingError,
                    onInput = {
                        buildingInput = it
                        buildingError = null
                    },
                    buttonLabel = "添加楼栋",
                    onAdd = {
                        val result = SchoolPresetRules.addBuilding(draft.buildings, buildingInput)
                        if (result.error != null) {
                            buildingError = result.error
                        } else {
                            draft = draft.copy(buildings = result.items)
                            // 新加的楼栋直接选中：下面立刻露出它的楼层录入
                            activeBuilding = result.items.lastOrNull()
                            buildingInput = ""
                        }
                    }
                )
                if (active == null && draft.buildings.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "点上方任意一栋楼，下面就会出现「楼层 / 房间号」的录入位置" +
                            "（可一键预设 1楼~5楼，也可手动逐个加）。",
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        color = scheme.primary
                    )
                }

                Spacer(Modifier.height(14.dp))
                if (active != null) {
                    PresetHeading(
                        title = "「$active」的楼层 / 房间号",
                        hint = "班级位置选择器选完「$active」后，这些会作为下一级的选项" +
                            "（例如：3楼、301、实验室）；不设则楼栋名本身就是分组值。" +
                            "可点「一键预设 5 层楼」自动记下 1楼~5楼，也可以手动逐个加 / 删。"
                    )
                    val floors = draft.floorsOf(active)
                    if (floors.isEmpty()) {
                        Text("还没设楼层 / 房间号", fontSize = 11.sp, color = scheme.onSurfaceVariant)
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            floors.forEach { floor ->
                                PresetChip(
                                    text = floor,
                                    selected = false,
                                    onClick = { },
                                    onRemove = {
                                        draft = SchoolPresetRules.removeFloor(draft, active, floor)
                                    }
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TextButton(
                            onClick = {
                                val result = SchoolPresetRules.addPresetFloors(
                                    draft,
                                    active,
                                    SchoolPresetRules.PRESET_FLOOR_COUNT
                                )
                                if (result.error != null) {
                                    floorError = result.error
                                } else {
                                    draft = result.presets
                                    floorError = null
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text("一键预设 5 层楼（1楼~5楼）", fontSize = 11.sp, color = scheme.primary)
                        }
                        if (floors.isNotEmpty()) {
                            Text(
                                text = "已记录 ${floors.size} 个",
                                fontSize = 10.sp,
                                color = scheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    AddRow(
                        input = floorInput,
                        placeholder = "手动增加，例如：3楼 / 301",
                        error = floorError,
                        onInput = {
                            floorInput = it
                            floorError = null
                        },
                        buttonLabel = "添加",
                        onAdd = {
                            val result = SchoolPresetRules.addFloor(draft, active, floorInput)
                            if (result.error != null) {
                                floorError = result.error
                            } else {
                                draft = result.presets
                                floorInput = ""
                            }
                        }
                    )
                    Spacer(Modifier.height(14.dp))
                }

                PresetHeading(
                    title = "SSID 前缀预设",
                    hint = if (active != null) {
                        "已选楼栋「$active」：点一个前缀 = 绑定（这栋楼/层就带这个前缀），" +
                            "再点一次 = 解绑" + if (activeBoundPrefix != null) "；当前绑定「$activeBoundPrefix」" else ""
                    } else {
                        "填本班 WiFi 或「按规律设 WiFi」模板时，点一下前缀就加到最前面；" +
                            "先点上面一栋楼再点前缀，可把这栋楼和唯一前缀绑定起来。例如：HYZ-"
                    }
                )
                if (draft.ssidPrefixes.isEmpty()) {
                    Text("还没有预设", fontSize = 11.sp, color = scheme.onSurfaceVariant)
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        draft.ssidPrefixes.forEach { prefix ->
                            val boundHere = activeBoundPrefix != null &&
                                SchoolPresetRules.normalizePrefix(activeBoundPrefix)
                                    .equals(SchoolPresetRules.normalizePrefix(prefix), ignoreCase = true)
                            PresetChip(
                                text = prefix,
                                selected = boundHere,
                                onClick = {
                                    if (active != null) {
                                        draft = SchoolPresetRules.togglePrefixBinding(draft, active, prefix)
                                        notice = null
                                    } else {
                                        notice = "要绑定到楼栋：先点上面一栋楼，再点这个前缀"
                                    }
                                },
                                onRemove = {
                                    draft = SchoolPresetRules.removePrefix(draft, prefix)
                                }
                            )
                        }
                    }
                }
                notice?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(it, fontSize = 10.sp, color = scheme.primary)
                }
                Spacer(Modifier.height(6.dp))
                AddRow(
                    input = prefixInput,
                    placeholder = "例如：HYZ-",
                    error = prefixError,
                    onInput = {
                        prefixInput = it
                        prefixError = null
                    },
                    buttonLabel = "添加",
                    onAdd = {
                        val result = SchoolPresetRules.addPrefix(draft.ssidPrefixes, prefixInput)
                        if (result.error != null) {
                            prefixError = result.error
                        } else {
                            draft = draft.copy(ssidPrefixes = result.items)
                            prefixInput = ""
                        }
                    }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(draft) }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun PresetHeading(title: String, hint: String) {
    val scheme = MaterialTheme.colorScheme
    Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    Spacer(Modifier.height(2.dp))
    Text(
        text = hint,
        fontSize = 10.sp,
        lineHeight = 14.sp,
        color = scheme.onSurfaceVariant
    )
    Spacer(Modifier.height(6.dp))
}

/** 横排预设胶囊：点本体选中 / 绑定，尾部 × 移除。 */
@Composable
private fun PresetChip(
    text: String,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    suffix: String? = null,
    selected: Boolean = false
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) scheme.primary else scheme.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 2.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = if (selected) scheme.onPrimary else scheme.onSurface,
            maxLines = 1
        )
        if (!suffix.isNullOrBlank()) {
            Spacer(Modifier.width(4.dp))
            Text(
                text = "→$suffix",
                fontSize = 10.sp,
                color = if (selected) scheme.onPrimary.copy(alpha = 0.85f) else scheme.primary,
                maxLines = 1
            )
        }
        Spacer(Modifier.width(4.dp))
        Box(
            Modifier
                .clip(RoundedCornerShape(50))
                .clickable(onClick = onRemove)
                .padding(horizontal = 5.dp, vertical = 2.dp)
        ) {
            Text(
                text = "×",
                fontSize = 12.sp,
                lineHeight = 12.sp,
                fontWeight = FontWeight.Bold,
                color = if (selected) scheme.onPrimary.copy(alpha = 0.85f) else scheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun AddRow(
    input: String,
    placeholder: String,
    error: String?,
    onInput: (String) -> Unit,
    buttonLabel: String,
    onAdd: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = input,
            onValueChange = onInput,
            modifier = Modifier.weight(1f),
            singleLine = true,
            isError = error != null,
            placeholder = { Text(placeholder, style = MaterialTheme.typography.labelSmall) },
            textStyle = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.width(6.dp))
        Button(
            onClick = onAdd,
            enabled = input.isNotBlank(),
            modifier = Modifier.height(44.dp),
            contentPadding = PaddingValues(horizontal = 12.dp)
        ) { Text(buttonLabel, fontSize = 12.sp) }
    }
    if (error != null) {
        Spacer(Modifier.height(2.dp))
        Text(error, fontSize = 10.sp, color = scheme.error)
    }
}

/**
 * 前缀预设胶囊行：点一下把前缀加到 [current] 最前面（替换已有预设前缀）。
 *
 * 手动设置 SSID、逐班编辑（作用于正在编辑的那一行）、按规律设 WiFi 模板三处共用。
 * 没有预设时调用方不画它 —— 不给用户看一排空胶囊。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PrefixChips(
    prefixes: List<String>,
    current: String,
    onPick: (String) -> Unit,
    label: String = "前缀预设（点一下加到最前面）"
) {
    val scheme = MaterialTheme.colorScheme
    val active = remember(current, prefixes) { SchoolPresetRules.activePrefix(current, prefixes) }
    Column {
        Text(label, fontSize = 10.sp, color = scheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        // 1.22.0：横向滚动 Row 改成 FlowRow 自动折行 —— 弹窗里不出现横向滚动容器
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            prefixes.forEach { prefix ->
                val selected = active != null && active.equals(prefix.trim(), ignoreCase = true)
                Text(
                    text = prefix,
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    color = if (selected) scheme.onPrimary else scheme.onSurface,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (selected) scheme.primary else scheme.surfaceVariant)
                        .clickable { onPick(prefix) }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }
    }
}
