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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldops.wifiinspect.data.FloorPicker
import com.fieldops.wifiinspect.data.RoomGroups
import com.fieldops.wifiinspect.data.SchoolPresetRules
import com.fieldops.wifiinspect.data.SchoolPresets

/**
 * 选班级所属位置的层级选择器（1.20.0）：「先选楼栋 → 再选这栋楼的楼层 / 房间号」。
 *
 * 现场学校大多按「几号楼 + 几层 / 几零几」组织，原来的单个下拉把楼栋名和楼层名
 * 混在一列里，长列表要翻半天，还看不出「3楼」是哪栋楼的。现在：
 * 1. 第一排横向胶囊是**楼栋**（学校预设里的 `buildings`）；
 * 2. 点中某栋楼后，它下面出现这栋楼的**楼层 / 房间号**（预设里挂在这栋楼下的子项），
 *    点一下就把分组写成「楼栋 楼层」（如 `1号楼 301`）；
 * 3. 楼栋没配子项时，选中楼栋本身就作为分组值（老学校那种「3楼」「东楼梯」扁平预设照常用）；
 * 4. 底下始终留着可手写的输入框 —— 预设只是快捷方式，不在预设里的路线照样能填。
 *
 * 选择结果仍是一个字符串（`RoomGroups` 的分组名），存 `room-meta.json` 的 `groups`，
 * 列表分组、网络测试卡、飞书都读同一个值。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FloorGroupPicker(
    presets: SchoolPresets,
    group: String,
    onGroupChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** 选中的楼栋变化（null = 清除 / 手写）；用来带出这栋楼绑定的 SSID 前缀。 */
    onBuildingChange: (String?) -> Unit = {},
    label: String = "楼层 / 路线分组（可手写）",
    showField: Boolean = true
) {
    val scheme = MaterialTheme.colorScheme
    val selection = FloorPicker.parse(group, presets)
    val selectedBuilding = selection.building
    val selectedFloor = selection.floor

    Column(modifier) {
        if (presets.buildings.isNotEmpty()) {
            Text(
                text = "所属楼栋",
                fontSize = 11.sp,
                color = scheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                presets.buildings.forEach { building ->
                    val selected = selectedBuilding != null &&
                        SchoolPresetRules.normalizeBuilding(selectedBuilding)
                            .equals(SchoolPresetRules.normalizeBuilding(building), ignoreCase = true)
                    PickerChip(
                        text = building,
                        selected = selected,
                        onClick = {
                            // 点楼栋：选它本身作为分组值（有子项时下一步再点楼层 / 房间号；
                            // 之前选过楼层的，点楼栋等于退回只写楼栋名）
                            onGroupChange(building)
                            onBuildingChange(building)
                        }
                    )
                }
                if (group.isNotBlank()) {
                    PickerChip(
                        text = "清除",
                        selected = false,
                        onClick = {
                            onGroupChange("")
                            onBuildingChange(null)
                        }
                    )
                }
            }
            if (selectedBuilding != null) {
                val floors = FloorPicker.options(presets, selectedBuilding)
                if (floors.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "「$selectedBuilding」的楼层 / 房间号",
                        fontSize = 11.sp,
                        color = scheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        floors.forEach { floor ->
                            val selected = selectedFloor != null &&
                                SchoolPresetRules.normalizeBuilding(selectedFloor)
                                    .equals(SchoolPresetRules.normalizeBuilding(floor), ignoreCase = true)
                            PickerChip(
                                text = floor,
                                selected = selected,
                                onClick = {
                                    // 点已选中的楼层 = 退回只选楼栋（分组只写楼栋名）
                                    val next = if (selected) {
                                        FloorPicker.compose(selectedBuilding, null)
                                    } else {
                                        FloorPicker.compose(selectedBuilding, floor)
                                    }
                                    onGroupChange(next.orEmpty())
                                    onBuildingChange(selectedBuilding)
                                }
                            )
                        }
                    }
                } else {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "这栋楼还没设楼层 / 房间号；可以在学校预设里加，或直接在下面手写",
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        color = scheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        if (showField) {
            val groupError = RoomGroups.validate(group)
            OutlinedTextField(
                value = group,
                onValueChange = { onGroupChange(it) },
                label = { Text(label) },
                singleLine = true,
                isError = groupError != null,
                modifier = Modifier.fillMaxWidth()
            )
            groupError?.let {
                Text(it, color = scheme.error, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** 选择器里的小胶囊：选中 = 主色底白字。 */
@Composable
internal fun PickerChip(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Text(
        text = text,
        fontSize = 12.sp,
        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
        color = if (selected) scheme.onPrimary else scheme.onSurface,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) scheme.primary else scheme.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    )
}

/** 一行浅说明（选择器下面的小字）。 */
@Composable
internal fun PickerHint(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = text,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
