package com.fieldops.wifiinspect.ui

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fieldops.wifiinspect.data.SchoolEntry
import com.fieldops.wifiinspect.data.SchoolPresets
import com.fieldops.wifiinspect.data.SchoolRules
import com.fieldops.wifiinspect.data.SchoolStore
import com.fieldops.wifiinspect.data.SchoolSummary
import com.fieldops.wifiinspect.data.SchoolTemplate
import com.fieldops.wifiinspect.ui.theme.AppStyle

/**
 * 学校列表页：装上 App 的第一屏（也是唯一"不属于某所学校"的页面）。
 *
 * 为什么要有这一屏，而不是"进软件直接显示上次那所学校、换学校去设置里找"：
 * 一台设备常常要跑好几个校区（同一个老师带两所学校、保安室共用一台平板）。
 * 把选择放在第一屏，切错的成本就是退回这一步；藏在设置里的话，切错之后
 * **人会以为数据丢了** —— 对着另一所学校的空列表找自己上午测的班。
 *
 * 增删改走「管理」模式，和班级列表页同一套交互：长按在 Compose 里
 * `onLongPress` 是手指还按着就回调的，紧接着弹出的确认框很容易被抬起的手指误点
 * （这是班级列表当初误删的真正原因）。点「管理」或长按学校卡进入、点「完成」
 * 或点列表空白处退出，两步都是无破坏的，中间点错也没有后果。
 */
@Composable
fun SchoolListScreen(
    /** null = 还在读注册表（首次启动要从老数据复制，可能要几秒）。 */
    schools: List<SchoolSummary>?,
    snackbarHostState: SnackbarHostState,
    /** 在线升级状态与「检查更新」入口（1.17.0）；弹窗本身挂在 AppRoot 最外层。 */
    updateState: UpdateUiState,
    onCheckUpdate: () -> Unit,
    onOpen: (SchoolEntry) -> Unit,
    onAdd: (String, SchoolTemplate) -> Unit,
    onRename: (SchoolEntry, String) -> Unit,
    onRemove: (SchoolEntry) -> Unit,
    /** 保存某所学校的楼栋 / 楼层预设与 SSID 前缀预设（1.16.0）。 */
    onSavePresets: (SchoolEntry, SchoolPresets) -> Unit
) {
    var manageMode by rememberSaveable { mutableStateOf(false) }
    var showAdd by rememberSaveable { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<SchoolEntry?>(null) }
    var removeTarget by remember { mutableStateOf<SchoolEntry?>(null) }
    var presetTarget by remember { mutableStateOf<SchoolEntry?>(null) }

    val loaded = schools
    // 学校被删光时管理模式自动失效：否则「管理」还亮着、却没有可管理的卡片。
    // 用派生值而不是在组合里给 manageMode 赋值 —— 组合期改状态会触发额外重组
    val effectiveManage = manageMode && !loaded.isNullOrEmpty()

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize()) {
            SchoolListHeader(
                manageMode = effectiveManage,
                canManage = !loaded.isNullOrEmpty(),
                updateState = updateState,
                onCheckUpdate = onCheckUpdate,
                onToggleManage = { manageMode = !manageMode }
            )

            when {
                loaded == null -> CenterBox { CircularProgressIndicator() }

                loaded.isEmpty() -> CenterBox {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "还没有学校",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "添加一所学校，进去就是它的班级列表。\n以后每所学校的数据各存一份，互不干扰。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = { showAdd = true }) { Text("＋ 添加学校") }
                    }
                }

                else -> LazyColumn(
                    // 1.21.0：管理状态下点空白处退出（卡片、按钮会先消费自己的点击，
                    // 所以只有卡片之间 / 末尾的真正空白会走到这里）
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(effectiveManage) {
                            if (!effectiveManage) return@pointerInput
                            detectTapGestures { manageMode = false }
                        },
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(loaded, key = { it.entry.id }) { summary ->
                        SchoolCard(
                            summary = summary,
                            manageMode = effectiveManage,
                            onClick = {
                                // 管理模式下的点击是「改名」，不是「进去」——
                                // 管理时会连点好几张卡片，误进学校比误开改名框代价大
                                if (effectiveManage) renameTarget = summary.entry
                                else onOpen(summary.entry)
                            },
                            onLongPress = {
                                // 1.21.0：非管理态长按学校卡 = 进入管理（无破坏，可随时退）
                                if (!effectiveManage) manageMode = true
                            },
                            onPresets = { presetTarget = summary.entry },
                            onRemove = { removeTarget = summary.entry }
                        )
                    }
                    item {
                        OutlinedButton(
                            onClick = { showAdd = true },
                            modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
                        ) {
                            Text("＋ 添加学校")
                        }
                    }
                }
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

    if (showAdd) {
        AddSchoolDialog(
            existingNames = loaded.orEmpty().map { it.entry.name },
            onDismiss = { showAdd = false },
            onConfirm = { name, template ->
                showAdd = false
                onAdd(name, template)
            }
        )
    }

    renameTarget?.let { school ->
        RenameSchoolDialog(
            school = school,
            existingNames = loaded.orEmpty().map { it.entry.name },
            onDismiss = { renameTarget = null },
            onConfirm = { name ->
                renameTarget = null
                onRename(school, name)
            }
        )
    }

    presetTarget?.let { school ->
        val presets = loaded?.firstOrNull { it.entry.id == school.id }?.presets ?: SchoolPresets()
        SchoolPresetsDialog(
            schoolName = school.name,
            initial = presets,
            onSave = { saved ->
                presetTarget = null
                onSavePresets(school, saved)
            },
            onDismiss = { presetTarget = null }
        )
    }

    removeTarget?.let { school ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text("移除「${school.name}」？") },
            text = {
                Text(
                    text = "这所学校的班级清单、巡检记录和已归档的截图会一起移出 App。\n" +
                        "文件不会被真正删除（挪到 schools/_trash 里），但界面上找不回来了。",
                    style = MaterialTheme.typography.bodyMedium,
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemove(school)
                        removeTarget = null
                    }
                ) {
                    Text("移除", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium)
                }
            },
            dismissButton = {
                TextButton(onClick = { removeTarget = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun SchoolListHeader(
    manageMode: Boolean,
    canManage: Boolean,
    updateState: UpdateUiState,
    onCheckUpdate: () -> Unit,
    onToggleManage: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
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
            Text(
                text = "班级巡检",
                color = scheme.onPrimary,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.weight(1f))
            // 1.19.0：和班级列表顶部同一套按钮样式 —— 检查更新用半透明胶囊，
            // 管理保持白字；检查中/下载中置灰避免重复触发，结果由 AppRoot 的升级弹窗展示
            TopBarPill(
                text = when (updateState.stage) {
                    UpdateStage.CHECKING -> "检查中…"
                    UpdateStage.DOWNLOADING -> "下载中…"
                    else -> "检查更新"
                },
                onClick = onCheckUpdate,
                enabled = !updateState.busy
            )
            if (canManage) {
                Spacer(Modifier.width(4.dp))
                TopBarText(
                    text = if (manageMode) "完成" else "管理",
                    onClick = onToggleManage
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        // 版本号从标题旁挪到副标题行右侧，把标题宽度让出来
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (manageMode) {
                    "点卡片改名，点「预设」设楼栋 / 前缀，点 × 移除；点空白处退出"
                } else {
                    "选择学校，或长按学校卡进入管理"
                },
                color = scheme.onPrimary.copy(alpha = 0.8f),
                fontSize = 12.sp,
                modifier = Modifier.weight(1f)
            )
            if (versionName.isNotEmpty()) {
                Text(
                    text = "v$versionName",
                    color = scheme.onPrimary.copy(alpha = 0.6f),
                    fontSize = 11.sp
                )
            }
        }
    }
}

@Composable
private fun SchoolCard(
    summary: SchoolSummary,
    manageMode: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit = {},
    onPresets: () -> Unit,
    onRemove: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    // 1.21.0：长按学校卡进入管理。回调用 rememberUpdatedState 取最新，
    // pointerInput 只按 manageMode 重启 —— 不然每次重组都会把正在按着的手指手势打断。
    val latestOnClick by rememberUpdatedState(onClick)
    val latestOnLongPress by rememberUpdatedState(onLongPress)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(AppStyle.CardShape)
            .background(scheme.surface)
            .border(AppStyle.cardBorder(), AppStyle.CardShape)
            .pointerInput(manageMode) {
                detectTapGestures(
                    onTap = { latestOnClick() },
                    onLongPress = { latestOnLongPress() }
                )
            }
            .padding(start = 12.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 校名首字头像（1.19.0）：两所学校名字前几个字常常一样，首字 + 主色浅底更好区分
        Box(
            Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(scheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = summary.entry.name.trim().take(1).ifEmpty { "校" },
                color = scheme.onPrimaryContainer,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = summary.entry.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp
            )
            Spacer(Modifier.height(5.dp))
            Text(
                text = summary.subtitle(),
                fontSize = 12.sp,
                color = scheme.onSurfaceVariant
            )
        }
        if (manageMode) {
            // 预设：这所学校的楼栋 / 前缀，设置一次全校班共用
            Text(
                text = "预设",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = scheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onPresets)
                    .padding(horizontal = 8.dp, vertical = 8.dp)
            )
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onRemove),
                contentAlignment = Alignment.Center
            ) {
                Text("×", fontSize = 20.sp, color = scheme.error)
            }
        } else {
            Text(
                text = "›",
                fontSize = 20.sp,
                color = scheme.primary,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        }
    }
}

/**
 * 卡片副标题：`3 个年级 · 48 个班 · 从旧版迁移`。
 *
 * 班级数放在这一行是有用的：换学校前一眼能确认"这所是我要的那所"，
 * 而不是靠校名（两所学校名字前几个字常常一样，比如"XX 附属中学"有两个校区）。
 */
private fun SchoolSummary.subtitle(): String {
    if (classes == 0) return "还没有班级，进去点「＋ 添加」"
    val base = "$grades 个年级 · $classes 个班"
    return if (entry.template == SchoolStore.TEMPLATE_LEGACY) {
        "$base · 从旧版迁移"
    } else {
        base
    }
}

/**
 * 建校对话框：校名 + 学段模板。
 *
 * 校名在这里就用 [SchoolRules.checkName] 验一遍，不合法时**确定按钮直接不亮**，
 * 而不是等点下去再弹错 —— 手机上打字本来就慢，能提前说的别拖到最后。
 */
@Composable
private fun AddSchoolDialog(
    existingNames: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (String, SchoolTemplate) -> Unit
) {
    var name by rememberSaveable { mutableStateOf("") }
    var templateKey by rememberSaveable { mutableStateOf(SchoolTemplate.SENIOR.key) }
    val template = SchoolTemplate.of(templateKey)
    val error = remember(name, existingNames) {
        if (name.isBlank()) null else SchoolRules.checkName(name, existingNames)
    }
    val canConfirm = name.isNotBlank() && error == null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加学校") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(SchoolRules.MAX_NAME_LENGTH + 4) },
                    label = { Text("学校名") },
                    placeholder = { Text("例如：弘益高级中学") },
                    singleLine = true,
                    isError = error != null,
                    supportingText = {
                        Text(
                            text = error ?: "会出现在归档截图的标题行和导出文件名里",
                            color = if (error != null) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "班级怎么铺",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(8.dp))
                SchoolTemplate.entries.forEach { option ->
                    TemplateRow(
                        template = option,
                        selected = option == template,
                        onClick = { templateKey = option.key }
                    )
                    Spacer(Modifier.height(6.dp))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name, template) },
                enabled = canConfirm
            ) { Text("添加") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun TemplateRow(
    template: SchoolTemplate,
    selected: Boolean,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(AppStyle.TileShape)
            .background(if (selected) scheme.primary.copy(alpha = 0.10f) else scheme.surfaceVariant.copy(alpha = 0.4f))
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) scheme.primary else AppStyle.cardBorderColor(),
                shape = AppStyle.TileShape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = template.label,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) scheme.primary else scheme.onSurface
            )
            Text(
                text = template.hint,
                fontSize = 11.sp,
                color = scheme.onSurfaceVariant
            )
        }
        if (selected) {
            Text("✓", fontSize = 15.sp, color = scheme.primary)
        }
    }
}

@Composable
private fun RenameSchoolDialog(
    school: SchoolEntry,
    existingNames: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    // key 带上学校 id：这个对话框在同一处组合位置反复复用，不带 key 的话
    // 换一所学校改名，输入框里还留着上一所的名字
    var name by rememberSaveable(school.id) { mutableStateOf(school.name) }
    val error = remember(name, existingNames) {
        SchoolRules.checkName(name, existingNames, self = school.name)
    }
    val canConfirm = error == null && SchoolRules.normalizeName(name) != school.name

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("改校名") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(SchoolRules.MAX_NAME_LENGTH + 4) },
                    label = { Text("学校名") },
                    singleLine = true,
                    isError = error != null,
                    supportingText = {
                        Text(
                            text = error ?: "只改显示名，已经归档的截图和记录不受影响",
                            color = if (error != null) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }, enabled = canConfirm) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
