package com.fieldops.wifiinspect.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.fieldops.wifiinspect.data.SchoolPresetRules
import com.fieldops.wifiinspect.data.SchoolPresets

/**
 * 学校预设弹窗（1.16.0）：在学校列表「管理」里点某所学校的「预设」打开。
 *
 * 两块预设，都是**可选快捷方式**而不是白名单：
 * 1. **楼栋 / 楼层预设** —— 班级详情页「手动设置」里楼层 / 路线分组的下拉选项；
 * 2. **SSID 前缀预设** —— 填 SSID / 按规律设 WiFi 模板时点一下就到最前面。
 *
 * 全部删空再保存 = 清空预设，界面退回纯手输。弹窗内只改草稿，「保存」才落盘。
 */
@Composable
internal fun SchoolPresetsDialog(
    schoolName: String,
    initial: SchoolPresets,
    onSave: (SchoolPresets) -> Unit,
    onDismiss: () -> Unit
) {
    var buildings by remember(initial) { mutableStateOf(initial.buildings) }
    var prefixes by remember(initial) { mutableStateOf(initial.ssidPrefixes) }
    var buildingInput by remember { mutableStateOf("") }
    var prefixInput by remember { mutableStateOf("") }
    var buildingError by remember { mutableStateOf<String?>(null) }
    var prefixError by remember { mutableStateOf<String?>(null) }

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
                    .heightIn(max = 430.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                PresetSection(
                    title = "楼栋 / 楼层预设",
                    hint = "班级「手动设置」里楼层 / 路线分组可从这里的下拉直接选；也能手写不在预设里的值。" +
                        "例如：1号楼、3楼、东楼梯",
                    items = buildings,
                    input = buildingInput,
                    placeholder = "例如：1号楼",
                    error = buildingError,
                    onInput = {
                        buildingInput = it
                        buildingError = null
                    },
                    onAdd = {
                        val result = SchoolPresetRules.addBuilding(buildings, buildingInput)
                        if (result.error != null) {
                            buildingError = result.error
                        } else {
                            buildings = result.items
                            buildingInput = ""
                        }
                    },
                    onRemove = { value -> buildings = buildings.filterNot { it == value } }
                )
                Spacer(Modifier.height(14.dp))
                PresetSection(
                    title = "SSID 前缀预设",
                    hint = "填本班 WiFi 或「按规律设 WiFi」模板时，点一下前缀就加到最前面；" +
                        "非预设的前缀（例外网络）直接手打照样可以。例如：HYZ-",
                    items = prefixes,
                    input = prefixInput,
                    placeholder = "例如：HYZ-",
                    error = prefixError,
                    onInput = {
                        prefixInput = it
                        prefixError = null
                    },
                    onAdd = {
                        val result = SchoolPresetRules.addPrefix(prefixes, prefixInput)
                        if (result.error != null) {
                            prefixError = result.error
                        } else {
                            prefixes = result.items
                            prefixInput = ""
                        }
                    },
                    onRemove = { value -> prefixes = prefixes.filterNot { it == value } }
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(SchoolPresets(buildings = buildings, ssidPrefixes = prefixes)) }
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun PresetSection(
    title: String,
    hint: String,
    items: List<String>,
    input: String,
    placeholder: String,
    error: String?,
    onInput: (String) -> Unit,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Column {
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(2.dp))
        Text(
            text = hint,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = scheme.onSurfaceVariant
        )
        Spacer(Modifier.height(6.dp))
        if (items.isEmpty()) {
            Text("还没有预设", fontSize = 11.sp, color = scheme.onSurfaceVariant)
        } else {
            items.forEach { item ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = item,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "移除",
                        fontSize = 11.sp,
                        color = scheme.error,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onRemove(item) }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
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
            ) { Text("添加", fontSize = 12.sp) }
        }
        if (error != null) {
            Spacer(Modifier.height(2.dp))
            Text(error, fontSize = 10.sp, color = scheme.error)
        }
    }
}

/**
 * 前缀预设胶囊行：点一下把前缀加到 [current] 最前面（替换已有预设前缀）。
 *
 * 手动设置 SSID、逐班编辑（作用于正在编辑的那一行）、按规律设 WiFi 模板三处共用。
 * 没有预设时调用方不画它 —— 不给用户看一排空胶囊。
 */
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
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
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
